package ua.alert.backend.config;

import jakarta.annotation.PostConstruct;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("production")
@ConditionalOnProperty(name = "airalert.env.validation.enabled", havingValue = "true", matchIfMissing = true)
public class ProductionEnvironmentValidator {

    private static final Logger log = LoggerFactory.getLogger(ProductionEnvironmentValidator.class);

    private final String apiToken;
    private final String webhookCallbackUrl;
    private final boolean autoRegisterWebhook;
    private final boolean signatureEnabled;
    private final String webhookPublicKeyPem;
    private final String firebaseCredentialsPath;
    private final boolean emailEnabled;
    private final String alertEmailTo;
    private final String alertEmailSmtpHost;
    private final String alertEmailSmtpUsername;
    private final String alertEmailSmtpPassword;

    public ProductionEnvironmentValidator(
            String apiToken,
            String webhookCallbackUrl,
            boolean autoRegisterWebhook,
            boolean signatureEnabled,
            String webhookPublicKeyPem,
            String firebaseCredentialsPath
    ) {
        this(
                apiToken,
                webhookCallbackUrl,
                autoRegisterWebhook,
                signatureEnabled,
                webhookPublicKeyPem,
                firebaseCredentialsPath,
                false,
                "",
                "",
                "",
                ""
        );
    }

    @Autowired
    public ProductionEnvironmentValidator(
            @Value("${ukrainealarm.api.token:}") String apiToken,
            @Value("${ukrainealarm.webhook.callback-url:}") String webhookCallbackUrl,
            @Value("${ukrainealarm.webhook.auto-register:false}") boolean autoRegisterWebhook,
            @Value("${ukrainealarm.webhook.signature.enabled:true}") boolean signatureEnabled,
            @Value("${ukrainealarm.webhook.signature.public-key-pem:}") String webhookPublicKeyPem,
            @Value("${firebase.credentials-path:}") String firebaseCredentialsPath,
            @Value("${airalert.email.enabled:false}") boolean emailEnabled,
            @Value("${airalert.email.to:}") String alertEmailTo,
            @Value("${airalert.email.smtp.host:smtp.gmail.com}") String alertEmailSmtpHost,
            @Value("${airalert.email.smtp.username:}") String alertEmailSmtpUsername,
            @Value("${airalert.email.smtp.password:}") String alertEmailSmtpPassword
    ) {
        this.apiToken = apiToken != null ? apiToken.trim() : "";
        this.webhookCallbackUrl = webhookCallbackUrl != null ? webhookCallbackUrl.trim() : "";
        this.autoRegisterWebhook = autoRegisterWebhook;
        this.signatureEnabled = signatureEnabled;
        this.webhookPublicKeyPem = webhookPublicKeyPem != null ? webhookPublicKeyPem.trim() : "";
        this.firebaseCredentialsPath = firebaseCredentialsPath != null ? firebaseCredentialsPath.trim() : "";
        this.emailEnabled = emailEnabled;
        this.alertEmailTo = alertEmailTo != null ? alertEmailTo.trim() : "";
        this.alertEmailSmtpHost = alertEmailSmtpHost != null ? alertEmailSmtpHost.trim() : "";
        this.alertEmailSmtpUsername = alertEmailSmtpUsername != null ? alertEmailSmtpUsername.trim() : "";
        this.alertEmailSmtpPassword = alertEmailSmtpPassword != null ? alertEmailSmtpPassword.trim() : "";
    }

    @PostConstruct
    public void validate() {
        List<String> errors = new ArrayList<>();

        if (apiToken.isEmpty() || looksLikePlaceholder(apiToken)) {
            errors.add("UKRAINE_ALARM_API_TOKEN is missing or still uses a placeholder value");
        }

        if (autoRegisterWebhook) {
            if (webhookCallbackUrl.isEmpty()
                    || (!webhookCallbackUrl.startsWith("http://") && !webhookCallbackUrl.startsWith("https://"))) {
                errors.add("WEBHOOK_PUBLIC_URL must be a valid http(s) URL when WEBHOOK_AUTO_REGISTER=true");
            }
        }
        if (!webhookCallbackUrl.isEmpty() && looksLikePlaceholderUrl(webhookCallbackUrl)) {
            errors.add("WEBHOOK_PUBLIC_URL still uses an example/placeholder host");
        }

        if (signatureEnabled) {
            if (webhookPublicKeyPem.isEmpty() || looksLikePlaceholderPem(webhookPublicKeyPem)) {
                errors.add("WEBHOOK_PUBLIC_KEY_PEM is missing or still uses a placeholder value");
            }
        }

        if (firebaseCredentialsPath.isEmpty() || looksLikePlaceholder(firebaseCredentialsPath)) {
            errors.add("FIREBASE_CREDENTIALS_PATH is missing or uses a placeholder value");
        } else {
            File credFile = new File(firebaseCredentialsPath);
            if (!credFile.isFile() || !credFile.canRead()) {
                errors.add("FIREBASE_CREDENTIALS_PATH does not point to a readable file: " + firebaseCredentialsPath);
            }
        }

        if (emailEnabled) {
            if (alertEmailTo.isEmpty() || looksLikePlaceholderEmail(alertEmailTo)) {
                errors.add("ALERT_EMAIL_TO is missing or still uses a placeholder value");
            }
            if (alertEmailSmtpHost.isEmpty() || looksLikePlaceholder(alertEmailSmtpHost)) {
                errors.add("ALERT_EMAIL_SMTP_HOST is missing or still uses a placeholder value");
            }
            if (alertEmailSmtpUsername.isEmpty() || looksLikePlaceholderEmail(alertEmailSmtpUsername)) {
                errors.add("ALERT_EMAIL_SMTP_USERNAME is missing or still uses a placeholder value");
            }
            if (alertEmailSmtpPassword.isEmpty() || looksLikePlaceholder(alertEmailSmtpPassword)) {
                errors.add("ALERT_EMAIL_SMTP_PASSWORD is missing or still uses a placeholder value");
            }
        }

        if (!errors.isEmpty()) {
            String message = "Backend startup aborted due to invalid/missing production .env configuration:\n - "
                    + String.join("\n - ", errors);
            log.error(message);
            throw new IllegalStateException(message);
        }
    }

    private static boolean looksLikePlaceholder(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("your_ukraine_alarm_api_token")
                || normalized.equals("your_api_token")
                || normalized.equals("changeme")
                || normalized.startsWith("your_");
    }

    private static boolean looksLikePlaceholderUrl(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.contains("yourname.duckdns.org")
                || normalized.contains("example.com")
                || normalized.contains("your_");
    }

    private static boolean looksLikePlaceholderPem(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.contains("your_ukraine_alarm_public_key")
                || normalized.contains("your_");
    }

    private static boolean looksLikePlaceholderEmail(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.contains("example.com")
                || normalized.contains("your_email")
                || normalized.contains("your_");
    }
}
