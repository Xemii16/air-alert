package ua.alert.backend.client;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import ua.alert.backend.model.AlertRegionModel;
import ua.alert.backend.model.RegionsViewModel;
import ua.alert.backend.model.WebHookModel;
import ua.alert.backend.service.AdminAlertEmailService;

@Component
public class UkraineAlarmApiClient {

    public static final String PROFILE_DEVELOPMENT = "development";
    public static final String PROFILE_PRODUCTION = "production";

    private static final Logger log = LoggerFactory.getLogger(UkraineAlarmApiClient.class);
    private static final Pattern WAIT_SECONDS_PATTERN =
            Pattern.compile("wait\\s+(\\d+)\\s+seconds?", Pattern.CASE_INSENSITIVE);

    private final RestClient restClient;
    private final String apiToken;
    private final String callbackUrl;
    private final boolean autoRegisterWebhook;
    private final Environment environment;
    private final Clock clock;
    private final AdminAlertEmailService adminAlertEmailService;
    private final AtomicBoolean authRejected = new AtomicBoolean(false);
    private volatile Instant rateLimitedUntil = Instant.EPOCH;
    private final ScheduledExecutorService retryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ukrainealarm-webhook-retry");
        t.setDaemon(true);
        return t;
    });

    public UkraineAlarmApiClient(
            String baseUrl,
            String apiToken,
            String callbackUrl,
            boolean autoRegisterWebhook
    ) {
        this(baseUrl, apiToken, callbackUrl, autoRegisterWebhook, null, Clock.systemUTC(), null);
    }

    public UkraineAlarmApiClient(
            String baseUrl,
            String apiToken,
            String callbackUrl,
            boolean autoRegisterWebhook,
            Environment environment
    ) {
        this(baseUrl, apiToken, callbackUrl, autoRegisterWebhook, environment, Clock.systemUTC(), null);
    }

    @Autowired
    public UkraineAlarmApiClient(
            @Value("${ukrainealarm.api.base-url:https://api.ukrainealarm.com}") String baseUrl,
            @Value("${ukrainealarm.api.token:}") String apiToken,
            @Value("${ukrainealarm.webhook.callback-url:}") String callbackUrl,
            @Value("${ukrainealarm.webhook.auto-register:false}") boolean autoRegisterWebhook,
            Environment environment,
            AdminAlertEmailService adminAlertEmailService
    ) {
        this(baseUrl, apiToken, callbackUrl, autoRegisterWebhook, environment, Clock.systemUTC(), adminAlertEmailService);
    }

    public UkraineAlarmApiClient(
            String baseUrl,
            String apiToken,
            String callbackUrl,
            boolean autoRegisterWebhook,
            Environment environment,
            Clock clock
    ) {
        this(baseUrl, apiToken, callbackUrl, autoRegisterWebhook, environment, clock, null);
    }

    public UkraineAlarmApiClient(
            String baseUrl,
            String apiToken,
            String callbackUrl,
            boolean autoRegisterWebhook,
            Environment environment,
            Clock clock,
            AdminAlertEmailService adminAlertEmailService
    ) {
        this.apiToken = apiToken != null ? apiToken.trim() : "";
        this.callbackUrl = callbackUrl != null ? callbackUrl.trim() : "";
        this.autoRegisterWebhook = autoRegisterWebhook;
        this.environment = environment;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.adminAlertEmailService = adminAlertEmailService;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(15));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @PreDestroy
    public void shutdown() {
        retryScheduler.shutdownNow();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!isProduction()) {
            log.info("Spring profile is not '{}'; skipping automatic webhook registration with api.ukrainealarm.com.", PROFILE_PRODUCTION);
            return;
        }
        if (!autoRegisterWebhook || !isConfigured() || callbackUrl.isEmpty()) {
            return;
        }
        if (callbackUrl.contains("yourname.duckdns.org")) {
            log.warn("WEBHOOK_PUBLIC_URL still points to placeholder '{}'; skipping automatic webhook registration.", callbackUrl);
            return;
        }
        // Stagger webhook registration after startup region sync to avoid hitting api.ukrainealarm.com's 1-minute limit
        retryScheduler.schedule(() -> attemptStartupWebhookRegistration(1, 3), 5, TimeUnit.SECONDS);
    }

    private void attemptStartupWebhookRegistration(int attempt, int maxAttempts) {
        if (authRejected.get()) {
            return;
        }
        if (isRateLimited()) {
            if (attempt <= maxAttempts) {
                long delaySec = getRateLimitRemainingSeconds() + 2L;
                retryScheduler.schedule(
                        () -> attemptStartupWebhookRegistration(attempt, maxAttempts),
                        delaySec,
                        TimeUnit.SECONDS
                );
            }
            return;
        }

        boolean ok = registerWebhook(callbackUrl);
        if (!ok && !authRejected.get()) {
            if (attempt < maxAttempts) {
                long delaySec = Math.max(15L, getRateLimitRemainingSeconds() + 2L);
                retryScheduler.schedule(
                        () -> attemptStartupWebhookRegistration(attempt + 1, maxAttempts),
                        delaySec,
                        TimeUnit.SECONDS
                );
            } else {
                notifyEmail(
                        "ukrainealarm_webhook_register_failed",
                        "UkraineAlarm webhook registration failed",
                        "Failed to register callback URL '" + callbackUrl + "' with api.ukrainealarm.com after "
                                + maxAttempts + " startup attempts.",
                        null
                );
            }
        }
    }

    public boolean isProduction() {
        return environment != null && environment.acceptsProfiles(Profiles.of(PROFILE_PRODUCTION));
    }

    public boolean isConfigured() {
        return !apiToken.isEmpty() && !isPlaceholderToken(apiToken);
    }

    public boolean isAuthRejected() {
        return authRejected.get();
    }

    public boolean isRateLimited() {
        return Instant.now(clock).isBefore(rateLimitedUntil);
    }

    public long getRateLimitRemainingSeconds() {
        long secs = Duration.between(Instant.now(clock), rateLimitedUntil).getSeconds();
        return Math.max(0L, secs);
    }

    public boolean canMakeRequest() {
        return isConfigured() && !isAuthRejected() && !isRateLimited();
    }

    public RegionsViewModel fetchRegions() {
        if (!canMakeRequest()) {
            if (!isConfigured()) {
                log.info("UkraineAlarm API token is not set or is a placeholder; using built-in fallback regions hierarchy.");
            }
            return null;
        }
        try {
            return restClient.get()
                    .uri("/api/v3/regions")
                    .header(HttpHeaders.AUTHORIZATION, apiToken)
                    .retrieve()
                    .body(RegionsViewModel.class);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            handleAuthError(e.getStatusCode().value(), "GET /api/v3/regions");
            return null;
        } catch (HttpClientErrorException.TooManyRequests e) {
            handleRateLimit(e, "GET /api/v3/regions");
            return null;
        } catch (Exception e) {
            log.warn("Failed to fetch /api/v3/regions from api.ukrainealarm.com: {}", e.getMessage());
            notifyEmail("ukrainealarm_api_error:GET /api/v3/regions", "UkraineAlarm API error (GET /api/v3/regions)", "Failed to fetch /api/v3/regions.", e);
            return null;
        }
    }

    public Optional<List<AlertRegionModel>> fetchAlertsForRegionResult(String regionId) {
        if (!canMakeRequest()) {
            return Optional.empty();
        }
        try {
            List<AlertRegionModel> result = restClient.get()
                    .uri("/api/v3/alerts/{regionId}", regionId)
                    .header(HttpHeaders.AUTHORIZATION, apiToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<AlertRegionModel>>() {});
            return Optional.of(result != null ? result : Collections.emptyList());
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            handleAuthError(e.getStatusCode().value(), "GET /api/v3/alerts/" + regionId);
            return Optional.empty();
        } catch (HttpClientErrorException.TooManyRequests e) {
            handleRateLimit(e, "GET /api/v3/alerts/" + regionId);
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Failed to fetch /api/v3/alerts/{} from api.ukrainealarm.com: {}", regionId, e.getMessage());
            notifyEmail("ukrainealarm_api_error:GET /api/v3/alerts", "UkraineAlarm API error (GET /api/v3/alerts/" + regionId + ")", "Failed to fetch active alerts for regionId=" + regionId + ".", e);
            return Optional.empty();
        }
    }

    public List<AlertRegionModel> fetchAlertsForRegion(String regionId) {
        return fetchAlertsForRegionResult(regionId).orElse(Collections.emptyList());
    }

    public boolean registerWebhook(String targetWebhookUrl) {
        if (!isProduction()) {
            log.info("Skipping webhook registration because '{}' Spring profile is not active.", PROFILE_PRODUCTION);
            return false;
        }
        if (!canMakeRequest()) {
            if (!isConfigured()) {
                log.warn("Cannot register webhook on api.ukrainealarm.com: API token is empty or placeholder.");
            }
            return false;
        }
        try {
            restClient.post()
                    .uri("/api/v3/webhook")
                    .header(HttpHeaders.AUTHORIZATION, apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new WebHookModel(targetWebhookUrl))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Successfully registered webhook URL with api.ukrainealarm.com: {}", targetWebhookUrl);
            return true;
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            handleAuthError(e.getStatusCode().value(), "POST /api/v3/webhook");
            return false;
        } catch (HttpClientErrorException.TooManyRequests e) {
            handleRateLimit(e, "POST /api/v3/webhook");
            return false;
        } catch (Exception e) {
            log.warn("Failed to register webhook with api.ukrainealarm.com: {}", e.getMessage());
            notifyEmail("ukrainealarm_api_error:POST /api/v3/webhook", "UkraineAlarm API error (POST /api/v3/webhook)", "Failed to register webhook URL: " + targetWebhookUrl, e);
            return false;
        }
    }

    public boolean updateWebhook(String targetWebhookUrl) {
        if (!isProduction()) {
            log.info("Skipping webhook update because '{}' Spring profile is not active.", PROFILE_PRODUCTION);
            return false;
        }
        if (!canMakeRequest()) {
            return false;
        }
        try {
            restClient.patch()
                    .uri("/api/v3/webhook")
                    .header(HttpHeaders.AUTHORIZATION, apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new WebHookModel(targetWebhookUrl))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Successfully updated webhook URL with api.ukrainealarm.com: {}", targetWebhookUrl);
            return true;
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            handleAuthError(e.getStatusCode().value(), "PATCH /api/v3/webhook");
            return false;
        } catch (HttpClientErrorException.TooManyRequests e) {
            handleRateLimit(e, "PATCH /api/v3/webhook");
            return false;
        } catch (Exception e) {
            log.warn("Failed to update webhook with api.ukrainealarm.com: {}", e.getMessage());
            notifyEmail("ukrainealarm_api_error:PATCH /api/v3/webhook", "UkraineAlarm API error (PATCH /api/v3/webhook)", "Failed to update webhook URL: " + targetWebhookUrl, e);
            return false;
        }
    }

    public boolean deleteWebhook(String targetWebhookUrl) {
        if (!canMakeRequest()) {
            return false;
        }
        try {
            restClient.method(HttpMethod.DELETE)
                    .uri("/api/v3/webhook")
                    .header(HttpHeaders.AUTHORIZATION, apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new WebHookModel(targetWebhookUrl))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Successfully deleted webhook URL from api.ukrainealarm.com: {}", targetWebhookUrl);
            return true;
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            handleAuthError(e.getStatusCode().value(), "DELETE /api/v3/webhook");
            return false;
        } catch (HttpClientErrorException.TooManyRequests e) {
            handleRateLimit(e, "DELETE /api/v3/webhook");
            return false;
        } catch (Exception e) {
            log.warn("Failed to delete webhook from api.ukrainealarm.com: {}", e.getMessage());
            notifyEmail("ukrainealarm_api_error:DELETE /api/v3/webhook", "UkraineAlarm API error (DELETE /api/v3/webhook)", "Failed to delete webhook URL: " + targetWebhookUrl, e);
            return false;
        }
    }

    private void handleAuthError(int statusCode, String operation) {
        if (authRejected.compareAndSet(false, true)) {
            log.error(
                    "UkraineAlarm API returned HTTP {} during {}; disabling further outbound UkraineAlarm API requests until restart with a valid UKRAINE_ALARM_API_TOKEN.",
                    statusCode,
                    operation
            );
            notifyEmail(
                    "ukrainealarm_auth_rejected",
                    "UkraineAlarm API authentication rejected (HTTP " + statusCode + ")",
                    "Operation: " + operation
                            + "\nOutbound UkraineAlarm API requests have been disabled until restart with a valid UKRAINE_ALARM_API_TOKEN.",
                    null
            );
        }
    }

    private void notifyEmail(String key, String title, String details, Throwable cause) {
        if (adminAlertEmailService != null) {
            adminAlertEmailService.notifyFailure(key, title, details, cause);
        }
    }

    private void handleRateLimit(HttpClientErrorException.TooManyRequests e, String operation) {
        long parsedSeconds = 65L;
        HttpHeaders headers = e.getResponseHeaders();
        String retryAfter = headers != null ? headers.getFirst(HttpHeaders.RETRY_AFTER) : null;
        if (retryAfter != null && !retryAfter.isBlank()) {
            try {
                parsedSeconds = Long.parseLong(retryAfter.trim());
            } catch (NumberFormatException ignored) {
                parsedSeconds = 65L;
            }
        } else {
            String body = e.getResponseBodyAsString();
            if (body != null && !body.isBlank()) {
                Matcher matcher = WAIT_SECONDS_PATTERN.matcher(body);
                if (matcher.find()) {
                    try {
                        parsedSeconds = Long.parseLong(matcher.group(1));
                    } catch (NumberFormatException ignored) {
                        parsedSeconds = 65L;
                    }
                }
            }
        }
        long clamped = Math.max(15L, Math.min(180L, parsedSeconds));
        long waitSeconds = clamped + 2L;
        rateLimitedUntil = Instant.now(clock).plusSeconds(waitSeconds);
        log.warn("UkraineAlarm API rate limit (429) during {}; backing off outbound calls for {}s.", operation, waitSeconds);
    }

    private static boolean isPlaceholderToken(String token) {
        String normalized = token.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("your_ukraine_alarm_api_token")
                || normalized.equals("your_api_token")
                || normalized.equals("changeme")
                || normalized.startsWith("your_");
    }
}
