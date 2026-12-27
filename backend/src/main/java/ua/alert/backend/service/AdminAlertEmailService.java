package ua.alert.backend.service;

import jakarta.annotation.PreDestroy;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;

/**
 * Sends rate-limited asynchronous failure alert emails to administrators via SMTP.
 * Uses a dedicated daemon thread pool so webhook/FCM delivery is never blocked by SMTP latency.
 */
@Service
public class AdminAlertEmailService {

    private static final Logger log = LoggerFactory.getLogger(AdminAlertEmailService.class);
    private static final int MAX_STACK_FRAMES = 15;
    private static final int MAX_LOGGED_ALERTS = 50;
    private static final int SMTP_TIMEOUT_MS = 10_000;

    public record DispatchedEmailRecord(
            String alertKey,
            String subject,
            String body,
            Instant timestamp
    ) {
    }

    private static final class CooldownWindow {
        private Instant lastSentAt;
        private final AtomicInteger suppressedCount = new AtomicInteger(0);

        private CooldownWindow(Instant lastSentAt) {
            this.lastSentAt = lastSentAt;
        }
    }

    private final boolean enabled;
    private final boolean configured;
    private final String fromAddress;
    private final String[] toAddresses;
    private final String subjectPrefix;
    private final Duration cooldown;
    private final Clock clock;
    private final boolean asyncEnabled;
    private final JavaMailSenderImpl mailSender;
    private final ExecutorService executor;
    private final ConcurrentHashMap<String, CooldownWindow> cooldownByKey = new ConcurrentHashMap<>();
    private final List<DispatchedEmailRecord> dispatchedAlertsLog = new CopyOnWriteArrayList<>();

    @Autowired
    public AdminAlertEmailService(
            @Value("${airalert.email.enabled:false}") boolean enabled,
            @Value("${airalert.email.from:}") String fromAddress,
            @Value("${airalert.email.to:}") String toAddressesRaw,
            @Value("${airalert.email.subject-prefix:[Air Alert Backend]}") String subjectPrefix,
            @Value("${airalert.email.cooldown-minutes:15}") long cooldownMinutes,
            @Value("${airalert.email.smtp.host:smtp.gmail.com}") String smtpHost,
            @Value("${airalert.email.smtp.port:587}") int smtpPort,
            @Value("${airalert.email.smtp.username:}") String smtpUsername,
            @Value("${airalert.email.smtp.password:}") String smtpPassword,
            @Value("${airalert.email.smtp.starttls:true}") boolean smtpStartTls,
            @Value("${airalert.email.smtp.ssl:false}") boolean smtpSsl
    ) {
        this(
                enabled,
                fromAddress,
                toAddressesRaw,
                subjectPrefix,
                Duration.ofMinutes(Math.max(1L, cooldownMinutes)),
                smtpHost,
                smtpPort,
                smtpUsername,
                smtpPassword,
                smtpStartTls,
                smtpSsl,
                Clock.systemUTC(),
                true
        );
    }

    public AdminAlertEmailService(
            boolean enabled,
            String fromAddress,
            String toAddressesRaw,
            String subjectPrefix,
            Duration cooldown,
            String smtpHost,
            int smtpPort,
            String smtpUsername,
            String smtpPassword,
            boolean smtpStartTls,
            boolean smtpSsl,
            Clock clock,
            boolean asyncEnabled
    ) {
        this.enabled = enabled;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.asyncEnabled = asyncEnabled;
        this.cooldown = (cooldown != null && !cooldown.isNegative() && !cooldown.isZero())
                ? cooldown
                : Duration.ofMinutes(15);
        this.subjectPrefix = (subjectPrefix != null && !subjectPrefix.isBlank())
                ? subjectPrefix.trim()
                : "[Air Alert Backend]";

        String cleanHost = trim(smtpHost);
        String cleanUser = trim(smtpUsername);
        String cleanPass = smtpPassword != null ? smtpPassword.trim() : "";
        String cleanFrom = trim(fromAddress);
        this.fromAddress = cleanFrom.isEmpty() ? cleanUser : cleanFrom;
        this.toAddresses = parseRecipients(toAddressesRaw);

        this.configured = this.toAddresses.length > 0
                && !this.fromAddress.isEmpty()
                && !cleanHost.isEmpty()
                && !cleanUser.isEmpty()
                && !cleanPass.isEmpty();

        if (enabled && this.configured) {
            this.mailSender = buildMailSender(cleanHost, smtpPort, cleanUser, cleanPass, smtpStartTls, smtpSsl);
            log.info(
                    "Admin failure email alerts ENABLED (host={}:{}, to={}, cooldown={}m)",
                    cleanHost,
                    smtpPort,
                    String.join(", ", this.toAddresses),
                    this.cooldown.toMinutes()
            );
        } else {
            this.mailSender = null;
            if (enabled) {
                log.warn("ALERT_EMAIL_ENABLED=true, but SMTP/recipient configuration is incomplete; email alerts remain inactive.");
            }
        }

        this.executor = asyncEnabled
                ? Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "admin-alert-email");
                    t.setDaemon(true);
                    return t;
                })
                : null;
    }

    @PreDestroy
    public void shutdown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    public boolean isEnabled() {
        return enabled && configured;
    }

    public boolean notifyFailure(String alertKey, String title, String details, Throwable cause) {
        if (!isEnabled()) {
            return false;
        }
        String key = (alertKey != null && !alertKey.isBlank()) ? alertKey.trim() : "general_failure";
        Instant now = Instant.now(clock);
        int[] suppressedBeforeSend = {0};
        boolean[] allowed = {false};

        cooldownByKey.compute(key, (k, existing) -> {
            if (existing == null) {
                allowed[0] = true;
                return new CooldownWindow(now);
            }
            if (Duration.between(existing.lastSentAt, now).compareTo(cooldown) < 0) {
                existing.suppressedCount.incrementAndGet();
                allowed[0] = false;
                return existing;
            }
            suppressedBeforeSend[0] = existing.suppressedCount.getAndSet(0);
            existing.lastSentAt = now;
            allowed[0] = true;
            return existing;
        });

        if (!allowed[0]) {
            return false;
        }

        String subject = subjectPrefix + " " + (title != null && !title.isBlank() ? title.trim() : "Backend failure");
        String body = formatAlertBody(key, now, suppressedBeforeSend[0], details, cause);
        SimpleMailMessage message = buildMessage(subject, body);

        dispatchedAlertsLog.add(new DispatchedEmailRecord(key, subject, body, now));
        while (dispatchedAlertsLog.size() > MAX_LOGGED_ALERTS) {
            dispatchedAlertsLog.remove(0);
        }

        Runnable sendTask = () -> {
            try {
                dispatchMessage(message);
                log.info("Sent admin failure alert email [key={}]: {}", key, subject);
            } catch (Exception e) {
                log.error("Failed to send admin failure alert email [key={}]: {}", key, e.getMessage());
            }
        };

        if (asyncEnabled && executor != null) {
            executor.execute(sendTask);
        } else {
            sendTask.run();
        }
        return true;
    }

    public void sendTestEmail() {
        if (!isEnabled()) {
            throw new IllegalStateException(
                    "Admin email alerts are disabled or incomplete. Set ALERT_EMAIL_ENABLED=true and configure ALERT_EMAIL_TO, ALERT_EMAIL_SMTP_HOST, ALERT_EMAIL_SMTP_USERNAME, ALERT_EMAIL_SMTP_PASSWORD."
            );
        }
        Instant now = Instant.now(clock);
        String subject = subjectPrefix + " Test alert email";
        String body = formatAlertBody(
                "test_email",
                now,
                0,
                "This is a test notification verifying SMTP failure alerting from air-alert-backend.",
                null
        );
        SimpleMailMessage message = buildMessage(subject, body);
        dispatchMessage(message);
        dispatchedAlertsLog.add(new DispatchedEmailRecord("test_email", subject, body, now));
        while (dispatchedAlertsLog.size() > MAX_LOGGED_ALERTS) {
            dispatchedAlertsLog.remove(0);
        }
    }

    protected void dispatchMessage(SimpleMailMessage message) {
        if (mailSender == null) {
            throw new IllegalStateException("SMTP mail sender is not initialized");
        }
        mailSender.send(message);
    }

    public List<DispatchedEmailRecord> getDispatchedAlertsLog() {
        return List.copyOf(dispatchedAlertsLog);
    }

    public void clearDispatchedAlertsLog() {
        dispatchedAlertsLog.clear();
    }

    /**
     * Used by [ua.alert.backend.config.StartupFailureEmailListener] when Spring Boot fails
     * before beans are created.
     */
    public static void sendStartupFailureEmailFromEnv(Throwable failure) {
        String enabledEnv = trim(System.getenv("ALERT_EMAIL_ENABLED"));
        if (!"true".equalsIgnoreCase(enabledEnv)) {
            return;
        }
        String to = trim(System.getenv("ALERT_EMAIL_TO"));
        String host = envOrDefault("ALERT_EMAIL_SMTP_HOST", "smtp.gmail.com");
        int port = parseIntOrDefault(System.getenv("ALERT_EMAIL_SMTP_PORT"), 587);
        String username = trim(System.getenv("ALERT_EMAIL_SMTP_USERNAME"));
        String password = System.getenv("ALERT_EMAIL_SMTP_PASSWORD") != null
                ? System.getenv("ALERT_EMAIL_SMTP_PASSWORD").trim()
                : "";
        String from = envOrDefault("ALERT_EMAIL_FROM", username);
        String prefix = envOrDefault("ALERT_EMAIL_SUBJECT_PREFIX", "[Air Alert Backend]");
        boolean startTls = parseBoolOrDefault(System.getenv("ALERT_EMAIL_SMTP_STARTTLS"), true);
        boolean ssl = parseBoolOrDefault(System.getenv("ALERT_EMAIL_SMTP_SSL"), false);

        if (to.isEmpty() || host.isEmpty() || username.isEmpty() || password.isEmpty() || from.isEmpty()) {
            log.warn("Startup failed, and ALERT_EMAIL_ENABLED=true, but SMTP env vars are incomplete; cannot send startup failure email.");
            return;
        }

        try {
            AdminAlertEmailService emergencySender = new AdminAlertEmailService(
                    true,
                    from,
                    to,
                    prefix,
                    Duration.ofMinutes(15),
                    host,
                    port,
                    username,
                    password,
                    startTls,
                    ssl,
                    Clock.systemUTC(),
                    false
            );
            emergencySender.notifyFailure(
                    "backend_startup_failed",
                    "Backend failed to start",
                    "Spring Boot ApplicationFailedEvent fired before the backend became ready.",
                    failure
            );
        } catch (Exception e) {
            log.error("Failed to dispatch startup failure alert email: {}", e.getMessage());
        }
    }

    private SimpleMailMessage buildMessage(String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(toAddresses);
        message.setSubject(subject);
        message.setText(body);
        return message;
    }

    private static JavaMailSenderImpl buildMailSender(
            String host,
            int port,
            String username,
            String password,
            boolean startTls,
            boolean ssl
    ) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(username);
        sender.setPassword(password);
        sender.setDefaultEncoding("UTF-8");

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.connectiontimeout", String.valueOf(SMTP_TIMEOUT_MS));
        props.put("mail.smtp.timeout", String.valueOf(SMTP_TIMEOUT_MS));
        props.put("mail.smtp.writetimeout", String.valueOf(SMTP_TIMEOUT_MS));
        props.put("mail.smtp.starttls.enable", String.valueOf(startTls));
        props.put("mail.smtp.ssl.enable", String.valueOf(ssl));
        if (ssl) {
            props.put("mail.smtp.socketFactory.port", String.valueOf(port));
            props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
        }
        return sender;
    }

    private static String formatAlertBody(
            String alertKey,
            Instant timestamp,
            int suppressedCount,
            String details,
            Throwable cause
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Air Alert Backend Failure Notification\n");
        sb.append("--------------------------------------\n");
        sb.append("Time (UTC): ").append(timestamp).append('\n');
        sb.append("Host: ").append(resolveHostname()).append('\n');
        sb.append("Alert Key: ").append(alertKey).append('\n');
        if (suppressedCount > 0) {
            sb.append("Suppressed duplicates since last alert: ").append(suppressedCount).append('\n');
        }
        sb.append('\n');
        sb.append("Details:\n");
        sb.append((details != null && !details.isBlank()) ? details.trim() : "(no additional details)").append('\n');

        if (cause != null) {
            sb.append('\n');
            sb.append("Exception: ").append(cause.getClass().getName()).append(": ").append(cause.getMessage()).append('\n');
            Throwable root = rootCauseOf(cause);
            if (root != cause) {
                sb.append("Root Cause: ").append(root.getClass().getName()).append(": ").append(root.getMessage()).append('\n');
            }
            sb.append('\n');
            sb.append("Stack Trace (top ").append(MAX_STACK_FRAMES).append(" frames):\n");
            sb.append(formatStackTrace(cause));
        }
        return sb.toString();
    }

    private static String formatStackTrace(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        String[] lines = sw.toString().split("\\R");
        int limit = Math.min(lines.length, MAX_STACK_FRAMES + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            sb.append(lines[i]).append('\n');
        }
        if (lines.length > limit) {
            sb.append("... (").append(lines.length - limit).append(" more lines)\n");
        }
        return sb.toString();
    }

    private static Throwable rootCauseOf(Throwable t) {
        Throwable current = t;
        int depth = 0;
        while (current.getCause() != null && current.getCause() != current && depth < 20) {
            current = current.getCause();
            depth++;
        }
        return current;
    }

    private static String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return envOrDefault("HOSTNAME", "unknown-host");
        }
    }

    private static String[] parseRecipients(String raw) {
        if (raw == null || raw.isBlank()) {
            return new String[0];
        }
        List<String> recipients = new ArrayList<>();
        Arrays.stream(raw.split("[,;\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(recipients::add);
        return recipients.toArray(new String[0]);
    }

    private static String trim(String value) {
        return value != null ? value.trim() : "";
    }

    private static String envOrDefault(String name, String defaultValue) {
        String v = trim(System.getenv(name));
        return v.isEmpty() ? defaultValue : v;
    }

    private static int parseIntOrDefault(String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private static boolean parseBoolOrDefault(String raw, boolean defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized) || "1".equals(normalized) || "yes".equals(normalized)) {
            return true;
        }
        if ("false".equals(normalized) || "0".equals(normalized) || "no".equals(normalized)) {
            return false;
        }
        return defaultValue;
    }
}
