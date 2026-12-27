package ua.alert.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.firebase.messaging.Message;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import ua.alert.backend.client.UkraineAlarmApiClient;
import ua.alert.backend.config.ProductionEnvironmentValidator;
import ua.alert.backend.controller.MobileApiController;
import ua.alert.backend.model.ActiveAlertLevelDto;
import ua.alert.backend.model.AlertDto;
import ua.alert.backend.model.AlertRegionModel;
import ua.alert.backend.model.RegionsViewModel;
import ua.alert.backend.model.WebHookMessageModel;
import ua.alert.backend.service.AdminAlertEmailService;
import ua.alert.backend.service.AlertStateService;
import ua.alert.backend.service.FcmPushService;
import ua.alert.backend.service.RegionHierarchyService;
import ua.alert.backend.service.WebhookSignatureVerifier;

@SpringBootTest
@AutoConfigureMockMvc
class WebhookControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MobileApiController mobileApiController;

    @Autowired
    private AlertStateService alertStateService;

    @Autowired
    private FcmPushService fcmPushService;

    @Autowired
    private UkraineAlarmApiClient ukraineAlarmApiClient;

    @Autowired
    private Environment environment;

    @BeforeEach
    void setUp() {
        fcmPushService.clearDispatchedPayloadsLog();
        alertStateService.clearAll();
    }

    @Test
    void testRegionsTreeEndpointReturnsHierarchy() {
        ResponseEntity<RegionsViewModel> response = mobileApiController.getRegions(false);
        assertNotNull(response.getBody());
        assertFalse(response.getBody().getStates().isEmpty());
    }

    @Test
    void testSnapshotMultiLevelPartialDeactivateAndFinalAllClearLifecycle() throws Exception {
        // 1. Activate with Yellow + two Red items (official WebHookMessageModel example)
        String activateJson = """
                {
                  "status": "Activate",
                  "regionId": 14,
                  "alarmType": "AIR",
                  "createdAt": "2026-09-07T12:05:00Z",
                  "alertLevel": "Red",
                  "reason": "Ballistic missile threat",
                  "activeAlertLevels": [
                    { "alertLevel": "Yellow", "reason": "UAV activity", "createdAt": "2026-09-07T11:42:00Z" },
                    { "alertLevel": "Red", "reason": "Missile threat", "createdAt": "2026-09-07T11:55:00Z" },
                    { "alertLevel": "Red", "reason": "Ballistic missile threat", "createdAt": "2026-09-07T12:05:00Z" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activateJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true))
                .andExpect(jsonPath("$.dangerLevel").value("RED"))
                .andExpect(jsonPath("$.alertType").value("AIR"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(3));

        // Lineage status checks: oblast 14 is RED so child 669 inherits RED, while unrelated Kyiv city 31 is false
        Map<String, Object> pollStateAfterActivate = mobileApiController.getAlertStatus("14").getBody();
        assertNotNull(pollStateAfterActivate);
        assertEquals(true, pollStateAfterActivate.get("isActive"));
        assertEquals("RED", pollStateAfterActivate.get("dangerLevel"));

        Map<String, Object> pollChildInherited = mobileApiController.getAlertStatus("669").getBody();
        assertNotNull(pollChildInherited);
        assertEquals(true, pollChildInherited.get("isActive"));
        assertEquals("RED", pollChildInherited.get("dangerLevel"));

        Map<String, Object> pollUnrelated = mobileApiController.getAlertStatus("31").getBody();
        assertNotNull(pollUnrelated);
        assertEquals(false, pollUnrelated.get("isActive"));

        // 2. Partial DEACTIVATE removes "Missile threat", leaving Yellow + one Red
        String partialDeactivateJson = """
                {
                  "status": "DEACTIVATE",
                  "regionId": 14,
                  "alarmType": "AIR",
                  "createdAt": "2026-09-07T12:18:00Z",
                  "alertLevel": "Red",
                  "reason": "Missile threat",
                  "activeAlertLevels": [
                    { "alertLevel": "Yellow", "reason": "UAV activity", "createdAt": "2026-09-07T11:42:00Z" },
                    { "alertLevel": "Red", "reason": "Ballistic missile threat", "createdAt": "2026-09-07T12:05:00Z" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(partialDeactivateJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true))
                .andExpect(jsonPath("$.dangerLevel").value("RED"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(2));

        // 3. Partial DEACTIVATE removes last Red, downgrading snapshot to Yellow only (STILL active)
        String downgradeToYellowJson = """
                {
                  "status": "DEACTIVATE",
                  "regionId": 14,
                  "alarmType": "AIR",
                  "createdAt": "2026-09-07T12:25:00Z",
                  "alertLevel": "Red",
                  "reason": "Ballistic missile threat",
                  "activeAlertLevels": [
                    { "alertLevel": "Yellow", "reason": "UAV activity", "createdAt": "2026-09-07T11:42:00Z" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(downgradeToYellowJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true))
                .andExpect(jsonPath("$.dangerLevel").value("YELLOW"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(1));

        // 4. Final DEACTIVATE leaves empty activeAlertLevels -> ALL_CLEAR / GREEN
        String finalDeactivateJson = """
                {
                  "status": "DEACTIVATE",
                  "regionId": 14,
                  "alarmType": "AIR",
                  "createdAt": "2026-09-07T12:32:00Z",
                  "alertLevel": "Yellow",
                  "reason": "UAV activity",
                  "activeAlertLevels": []
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(finalDeactivateJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false))
                .andExpect(jsonPath("$.dangerLevel").value("GREEN"))
                .andExpect(jsonPath("$.alertType").value("ALL_CLEAR"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(0));

        assertFalse(alertStateService.hasActiveAlertForRegion("669"));

        List<Map<String, String>> dispatched = fcmPushService.getDispatchedPayloadsLog();
        assertEquals(4, dispatched.size());
        assertEquals("true", dispatched.get(1).get("isActive")); // partial deactivate did NOT send all-clear
        assertEquals("RED", dispatched.get(1).get("dangerLevel"));
        assertEquals("YELLOW", dispatched.get(2).get("dangerLevel"));
        assertEquals("ALL_CLEAR", dispatched.get(3).get("alertType"));
        assertEquals("false", dispatched.get(3).get("isActive"));
    }

    @Test
    void testInfoAlarmTypeIsCompletelyIgnoredAndMultipleAlarmTypesStayIsolated() throws Exception {
        // 1. INFO webhook should be ignored without updating state or dispatching FCM
        String infoJson = """
                {
                  "status": "Activate",
                  "regionId": 14,
                  "alarmType": "INFO",
                  "createdAt": "2026-09-07T12:00:00Z",
                  "alertLevel": "Yellow",
                  "reason": "Test message",
                  "activeAlertLevels": [
                    { "alertLevel": "Yellow", "reason": "Test message", "createdAt": "2026-09-07T12:00:00Z" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(infoJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ignored"))
                .andExpect(jsonPath("$.dispatchedCount").value(0));

        assertEquals(0, fcmPushService.getDispatchedPayloadsLog().size());
        assertFalse(alertStateService.hasActiveAlertForRegion("14"));

        // 2. AIR active + ARTILLERY active -> deactivating ARTILLERY preserves active AIR
        String airActivate = """
                {
                  "status": "Activate",
                  "regionId": 14,
                  "alarmType": "AIR",
                  "createdAt": "2026-09-07T12:01:00Z",
                  "alertLevel": "Yellow",
                  "reason": "UAV activity",
                  "activeAlertLevels": [
                    { "alertLevel": "Yellow", "reason": "UAV activity", "createdAt": "2026-09-07T12:01:00Z" }
                  ]
                }
                """;
        String artilleryActivate = """
                {
                  "status": "Activate",
                  "regionId": 14,
                  "alarmType": "ARTILLERY",
                  "createdAt": "2026-09-07T12:02:00Z",
                  "alertLevel": "Red",
                  "reason": "Shelling risk",
                  "activeAlertLevels": [
                    { "alertLevel": "Red", "reason": "Shelling risk", "createdAt": "2026-09-07T12:02:00Z" }
                  ]
                }
                """;
        String artilleryClear = """
                {
                  "status": "DEACTIVATE",
                  "regionId": 14,
                  "alarmType": "ARTILLERY",
                  "createdAt": "2026-09-07T12:10:00Z",
                  "alertLevel": "Red",
                  "reason": "Shelling risk",
                  "activeAlertLevels": []
                }
                """;

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm").contentType(MediaType.APPLICATION_JSON).content(airActivate))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dangerLevel").value("YELLOW"));

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm").contentType(MediaType.APPLICATION_JSON).content(artilleryActivate))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dangerLevel").value("RED"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(2));

        mockMvc.perform(post("/api/v1/webhook/ukrainealarm").contentType(MediaType.APPLICATION_JSON).content(artilleryClear))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true))
                .andExpect(jsonPath("$.dangerLevel").value("YELLOW"))
                .andExpect(jsonPath("$.alertType").value("AIR"))
                .andExpect(jsonPath("$.activeAlertLevels.length()").value(1));
    }

    @Test
    void testPublicKeyResourceLoadingAndFailClosedWhenMissing() {
        if (new ClassPathResource("ukraine-alert-webhook-public.pem").exists()) {
            WebhookSignatureVerifier resourceVerifier = new WebhookSignatureVerifier(
                    true,
                    300,
                    WebhookSignatureVerifier.DEFAULT_PUBLIC_KEY_LOCATION,
                    "",
                    new DefaultResourceLoader(),
                    Clock.systemUTC()
            );
            assertTrue(resourceVerifier.isPublicKeyLoaded());
            assertEquals(2048, resourceVerifier.getPublicKey().getModulus().bitLength());
        }

        WebhookSignatureVerifier missingKeyVerifier = new WebhookSignatureVerifier(
                true,
                300,
                "classpath:missing-webhook-public.pem",
                "",
                new DefaultResourceLoader(),
                Clock.systemUTC()
        );
        assertFalse(missingKeyVerifier.isPublicKeyLoaded());
        assertFalse(missingKeyVerifier.verify("sig", "123", null, null, new byte[]{1}).valid());
    }

    @Test
    void testPingEndpointVerifiesBackendIdentityAndEchoesChallenge() {
        ResponseEntity<Map<String, Object>> resp = mobileApiController.ping("setup-nonce-123");
        assertNotNull(resp.getBody());
        assertEquals("air-alert-backend", resp.getBody().get("service"));
        assertEquals("ok", resp.getBody().get("status"));
        assertEquals(1, resp.getBody().get("apiVersion"));
        assertEquals("setup-nonce-123", resp.getBody().get("challenge"));
        assertTrue(((Integer) resp.getBody().get("regionsCount")) > 0);
    }

    @Test
    void testDefaultProfileIsDevelopmentAndSkipsWebhookRegistration() {
        assertTrue(environment.acceptsProfiles(Profiles.of(UkraineAlarmApiClient.PROFILE_DEVELOPMENT)));
        assertFalse(ukraineAlarmApiClient.isProduction());

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setDefaultProfiles(UkraineAlarmApiClient.PROFILE_DEVELOPMENT);
        UkraineAlarmApiClient devClient = new UkraineAlarmApiClient(
                "https://api.ukrainealarm.com",
                "dummy-token",
                "https://alerts.example.com/api/v1/webhook/ukrainealarm",
                true,
                devEnv
        );
        assertFalse(devClient.isProduction());
        assertFalse(devClient.registerWebhook("https://alerts.example.com/api/v1/webhook/ukrainealarm"));
        assertFalse(devClient.updateWebhook("https://alerts.example.com/api/v1/webhook/ukrainealarm"));

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles(UkraineAlarmApiClient.PROFILE_PRODUCTION);
        UkraineAlarmApiClient prodClient = new UkraineAlarmApiClient(
                "https://api.ukrainealarm.com",
                "dummy-token",
                "https://alerts.example.com/api/v1/webhook/ukrainealarm",
                true,
                prodEnv
        );
        assertTrue(prodClient.isProduction());
    }

    @Test
    void testApiClientStopsSpammingOn401And429AndRejectsPlaceholderToken() throws Exception {
        AtomicInteger hits = new AtomicInteger(0);
        AtomicInteger statusCodeToServe = new AtomicInteger(401);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            int code = statusCodeToServe.get();
            byte[] body = code == 429
                    ? "The number of requests in 1 minute has been exceeded. Please wait 45 seconds and try again".getBytes(StandardCharsets.UTF_8)
                    : new byte[0];
            exchange.sendResponseHeaders(code, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        try {
            // 1. Placeholder token must not make any outbound requests
            UkraineAlarmApiClient placeholderClient = new UkraineAlarmApiClient(
                    baseUrl,
                    "your_ukraine_alarm_api_token",
                    "",
                    false
            );
            assertFalse(placeholderClient.isConfigured());
            assertNull(placeholderClient.fetchRegions());
            assertEquals(0, hits.get());

            // 2. HTTP 401 circuit-breaks further outbound calls
            UkraineAlarmApiClient authFailClient = new UkraineAlarmApiClient(
                    baseUrl,
                    "bad-token",
                    "",
                    false
            );
            assertNull(authFailClient.fetchRegions());
            assertTrue(authFailClient.isAuthRejected());
            assertFalse(authFailClient.canMakeRequest());
            assertTrue(authFailClient.fetchAlertsForRegion("31").isEmpty());
            assertNull(authFailClient.fetchRegions());
            assertEquals(1, hits.get());

            // 3. HTTP 429 triggers backoff window and stops subsequent requests
            hits.set(0);
            statusCodeToServe.set(429);
            UkraineAlarmApiClient rateLimitClient = new UkraineAlarmApiClient(
                    baseUrl,
                    "valid-token-rate-limited",
                    "",
                    false
            );
            assertTrue(rateLimitClient.fetchAlertsForRegion("31").isEmpty());
            assertTrue(rateLimitClient.isRateLimited());
            assertTrue(rateLimitClient.getRateLimitRemainingSeconds() > 0);
            assertFalse(rateLimitClient.canMakeRequest());
            assertTrue(rateLimitClient.fetchAlertsForRegion("31").isEmpty());
            assertEquals(1, hits.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testProductionEnvironmentValidatorRejectsPlaceholdersAndMissingFiles() throws Exception {
        Path tempCreds = Files.createTempFile("firebase-test", ".json");
        try {
            Files.writeString(tempCreds, "{}");

            ProductionEnvironmentValidator invalidPlaceholder = new ProductionEnvironmentValidator(
                    "your_ukraine_alarm_api_token",
                    "https://yourname.duckdns.org/api/v1/webhook/ukrainealarm",
                    true,
                    true,
                    "-----BEGIN PUBLIC KEY----- YOUR_UKRAINE_ALARM_PUBLIC_KEY -----END PUBLIC KEY-----",
                    "/nonexistent/firebase.json"
            );
            IllegalStateException ex = assertThrows(IllegalStateException.class, invalidPlaceholder::validate);
            assertTrue(ex.getMessage().contains("UKRAINE_ALARM_API_TOKEN"));
            assertTrue(ex.getMessage().contains("WEBHOOK_PUBLIC_URL"));
            assertTrue(ex.getMessage().contains("WEBHOOK_PUBLIC_KEY_PEM"));
            assertTrue(ex.getMessage().contains("FIREBASE_CREDENTIALS_PATH"));

            ProductionEnvironmentValidator valid = new ProductionEnvironmentValidator(
                    "real-secret-token-123",
                    "https://alerts.my-real-host.org/api/v1/webhook/ukrainealarm",
                    true,
                    true,
                    "-----BEGIN PUBLIC KEY----- MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A -----END PUBLIC KEY-----",
                    tempCreds.toAbsolutePath().toString()
            );
            valid.validate();
        } finally {
            Files.deleteIfExists(tempCreds);
        }
    }

    @Test
    void testFcmPushServiceRetriesTransientErrorsAndSucceedsOnThirdAttempt() {
        AtomicInteger attempts = new AtomicInteger(0);
        FcmPushService retryingService = new FcmPushService(true) {
            @Override
            protected String sendFcmMessage(Message message) {
                if (attempts.incrementAndGet() < 3) {
                    throw new IllegalStateException("Transient network timeout");
                }
                return "projects/test/messages/42";
            }

            @Override
            protected void sleepBackoff(long delayMs) {
                // Skip waiting during unit test
            }
        };

        AlertStateService.RegionAlertSnapshot snapshot = new AlertStateService.RegionAlertSnapshot(
                "31",
                "м. Київ",
                true,
                "RED",
                "AIR",
                List.of(new ActiveAlertLevelDto("Red", "Missile threat", ""))
        );
        int sent = retryingService.sendAlertPush(snapshot, null);
        assertEquals(1, sent);
        assertEquals(3, attempts.get());
    }

    @Test
    void testRegionHierarchyPersistsToFileAndRefreshesWeekly() throws Exception {
        AtomicInteger hits = new AtomicInteger(0);
        String apiPayload = """
                {
                  "states": [
                    {
                      "regionId": "8",
                      "regionName": "Волинська область",
                      "regionType": "State",
                      "regionChildIds": [
                        {
                          "regionId": "44",
                          "regionName": "Луцький район",
                          "regionType": "District",
                          "regionChildIds": []
                        }
                      ]
                    }
                  ]
                }
                """;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/regions", exchange -> {
            hits.incrementAndGet();
            byte[] body = apiPayload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        Path tempDir = Files.createTempDirectory("regions-cache-test");
        Path cacheFile = tempDir.resolve("regions-cache.json");

        try {
            Clock dayZeroClock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
            UkraineAlarmApiClient apiClient = new UkraineAlarmApiClient(baseUrl, "real-token-123", "", false);

            // 1. Initial sync fetches live regions and persists them to disk
            RegionHierarchyService initialService = new RegionHierarchyService(
                    apiClient,
                    new ObjectMapper(),
                    cacheFile,
                    Duration.ofDays(7),
                    dayZeroClock
            );
            initialService.initDefaultHierarchy();
            assertFalse(initialService.isLiveFromApi());
            assertTrue(initialService.isCacheExpired());
            assertTrue(initialService.refreshHierarchy());
            assertEquals(1, hits.get());
            assertTrue(Files.isRegularFile(cacheFile));
            assertTrue(initialService.isLiveFromApi());
            assertFalse(initialService.isCacheExpired());
            assertEquals("Луцький район", initialService.getRegionName("44", null));

            // 2. Restart 3 days later: loads from file cache and skips API refresh
            Clock dayThreeClock = Clock.offset(dayZeroClock, Duration.ofDays(3));
            RegionHierarchyService cachedService = new RegionHierarchyService(
                    apiClient,
                    new ObjectMapper(),
                    cacheFile,
                    Duration.ofDays(7),
                    dayThreeClock
            );
            cachedService.initDefaultHierarchy();
            assertTrue(cachedService.isLiveFromApi());
            assertFalse(cachedService.isCacheExpired());
            cachedService.onApplicationReady();
            assertEquals(1, hits.get());
            assertEquals("Луцький район", cachedService.getRegionName("44", null));

            // 3. Restart after 7 days + 1 minute: loads cached tree immediately, marks expired, and refreshes
            Clock daySevenPlusClock = Clock.offset(dayZeroClock, Duration.ofDays(7).plusMinutes(1));
            RegionHierarchyService expiredService = new RegionHierarchyService(
                    apiClient,
                    new ObjectMapper(),
                    cacheFile,
                    Duration.ofDays(7),
                    daySevenPlusClock
            );
            expiredService.initDefaultHierarchy();
            assertTrue(expiredService.isLiveFromApi());
            assertTrue(expiredService.isCacheExpired());
            assertTrue(expiredService.refreshHierarchy());
            assertEquals(2, hits.get());
            assertFalse(expiredService.isCacheExpired());
            assertEquals(daySevenPlusClock.instant(), expiredService.getLastSyncedAt());
        } finally {
            server.stop(0);
            Files.deleteIfExists(cacheFile);
            Files.deleteIfExists(tempDir.resolve("regions-cache.json.tmp"));
            Files.deleteIfExists(tempDir);
        }
    }

    @Test
    void testParentDistrictAlertInheritsToCommunityAndRestReconciliationClearsStaleAlert() throws Exception {
        AtomicReference<String> apiResponse = new AtomicReference<>("""
                [
                  {
                    "regionId": "669",
                    "regionName": "Ірпінська територіальна громада",
                    "activeAlerts": [
                      {
                        "regionId": "64",
                        "type": "AIR",
                        "alertLevel": "Red",
                        "reason": "Missile threat",
                        "lastUpdate": "2026-12-21T17:00:00Z"
                      }
                    ]
                  }
                ]
                """);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/alerts/669", exchange -> {
            byte[] body = apiResponse.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        try {
            UkraineAlarmApiClient apiClient = new UkraineAlarmApiClient(baseUrl, "real-token-123", "", false);
            RegionHierarchyService hierarchy = new RegionHierarchyService(apiClient);
            hierarchy.initDefaultHierarchy();
            AlertStateService stateService = new AlertStateService(hierarchy);
            MobileApiController controller = new MobileApiController(hierarchy, stateService, apiClient, null);

            // 1. REST poll on community 669 returns alert owned by parent district 64 -> stored under 64 (not orphaned under 669)
            AlertDto parentDto = new AlertDto("64", "AIR", "2026-12-21T17:00:00Z", null);
            parentDto.setAlertLevel("Red");
            parentDto.setReason("Missile threat");
            AlertRegionModel restModel = new AlertRegionModel();
            restModel.setRegionId("669");
            restModel.setActiveAlerts(List.of(parentDto));
            stateService.applyRestApiAlerts("669", List.of(restModel));

            assertTrue(stateService.getAggregatedSnapshotForLineage("669", "Ірпінь").isActive());
            assertFalse(stateService.getAggregatedSnapshotForLineage("62", "Білоцерківський район").isActive());
            assertFalse(stateService.getSnapshotForRegion("669", "Ірпінь").isActive());
            assertTrue(stateService.getSnapshotForRegion("64", "Бучанський район").isActive());

            // 2. DEACTIVATE webhook on owning district 64 clears community 669 completely (no stale ghost alert)
            WebHookMessageModel deactivateDistrict = new WebHookMessageModel();
            deactivateDistrict.setRegionId("64");
            deactivateDistrict.setStatus("DEACTIVATE");
            deactivateDistrict.setAlarmType("AIR");
            deactivateDistrict.setActiveAlertLevels(List.of());
            stateService.applyWebhookSnapshot(deactivateDistrict, "Бучанський район");

            assertFalse(stateService.getAggregatedSnapshotForLineage("669", "Ірпінь").isActive());

            // 3. Stale active alert in RAM is cleared when API returns [] on force-refresh reconciliation
            WebHookMessageModel staleActivate = new WebHookMessageModel();
            staleActivate.setRegionId("64");
            staleActivate.setStatus("Activate");
            staleActivate.setAlarmType("AIR");
            staleActivate.setActiveAlertLevels(List.of(new ActiveAlertLevelDto("Red", "Stale threat", "")));
            stateService.applyWebhookSnapshot(staleActivate, "Бучанський район");
            assertTrue(stateService.getAggregatedSnapshotForLineage("669", "Ірпінь").isActive());

            apiResponse.set("[]");
            Map<String, Object> reconciled = controller.getAlertStatus("669", true).getBody();
            assertNotNull(reconciled);
            assertEquals(false, reconciled.get("isActive"));
            assertFalse(stateService.getSnapshotForRegion("64", "Бучанський район").isActive());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testAdminAlertEmailServiceCooldownAndFailureIntegrations() throws Exception {
        AtomicReference<Instant> nowRef = new AtomicReference<>(Instant.parse("2026-12-21T20:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return nowRef.get();
            }
        };

        AtomicInteger smtpCalls = new AtomicInteger(0);
        AdminAlertEmailService emailService = new AdminAlertEmailService(
                true,
                "alerts-bot@gmail.com",
                "admin@gmail.com",
                "[Air Alert Test]",
                Duration.ofMinutes(15),
                "smtp.gmail.com",
                587,
                "alerts-bot@gmail.com",
                "app-password-secret",
                true,
                false,
                mutableClock,
                false
        ) {
            @Override
            protected void dispatchMessage(SimpleMailMessage message) {
                smtpCalls.incrementAndGet();
            }
        };

        // 1. Cooldown suppresses duplicates and reports suppressed count on the next alert
        assertTrue(emailService.notifyFailure("fcm_send_failed", "FCM failed", "First failure", new RuntimeException("boom")));
        assertFalse(emailService.notifyFailure("fcm_send_failed", "FCM failed", "Duplicate 1", null));
        assertFalse(emailService.notifyFailure("fcm_send_failed", "FCM failed", "Duplicate 2", null));
        assertEquals(1, smtpCalls.get());

        nowRef.set(nowRef.get().plus(Duration.ofMinutes(16)));
        assertTrue(emailService.notifyFailure("fcm_send_failed", "FCM failed", "After cooldown", null));
        assertEquals(2, smtpCalls.get());
        assertTrue(emailService.getDispatchedAlertsLog().get(1).body().contains("Suppressed duplicates since last alert: 2"));

        // 2. FcmPushService alerts admin email when all retries fail
        nowRef.set(nowRef.get().plus(Duration.ofMinutes(16)));
        FcmPushService failingFcm = new FcmPushService(true, emailService) {
            @Override
            protected String sendFcmMessage(Message message) {
                throw new IllegalStateException("FCM unavailable");
            }

            @Override
            protected void sleepBackoff(long delayMs) {
                // Skip waiting in unit test
            }
        };
        AlertStateService.RegionAlertSnapshot snapshot = new AlertStateService.RegionAlertSnapshot(
                "31",
                "м. Київ",
                true,
                "RED",
                "AIR",
                List.of(new ActiveAlertLevelDto("Red", "Missile threat", ""))
        );
        assertEquals(0, failingFcm.sendAlertPush(snapshot, null));
        assertEquals(3, smtpCalls.get());

        // 3. UkraineAlarmApiClient alerts admin email on 401 Unauthorized
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(401, 0);
            exchange.getResponseBody().close();
        });
        server.start();
        try {
            UkraineAlarmApiClient authClient = new UkraineAlarmApiClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "bad-token",
                    "",
                    false,
                    null,
                    mutableClock,
                    emailService
            );
            assertNull(authClient.fetchRegions());
            assertTrue(authClient.isAuthRejected());
            assertEquals(4, smtpCalls.get());
            assertEquals("ukrainealarm_auth_rejected", emailService.getDispatchedAlertsLog().get(3).alertKey());
        } finally {
            server.stop(0);
        }

        // 4. ProductionEnvironmentValidator validates SMTP fields only when ALERT_EMAIL_ENABLED=true
        Path tempCreds = Files.createTempFile("firebase-email-test", ".json");
        try {
            Files.writeString(tempCreds, "{}");
            ProductionEnvironmentValidator badEmailValidator = new ProductionEnvironmentValidator(
                    "real-token-123",
                    "https://alerts.my-real-host.org/api/v1/webhook/ukrainealarm",
                    true,
                    true,
                    "-----BEGIN PUBLIC KEY----- MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A -----END PUBLIC KEY-----",
                    tempCreds.toAbsolutePath().toString(),
                    true,
                    "your_email@domain.com",
                    "smtp.gmail.com",
                    "your_email@domain.com",
                    "your_smtp_app_password"
            );
            IllegalStateException ex = assertThrows(IllegalStateException.class, badEmailValidator::validate);
            assertTrue(ex.getMessage().contains("ALERT_EMAIL_TO"));
            assertTrue(ex.getMessage().contains("ALERT_EMAIL_SMTP_USERNAME"));
            assertTrue(ex.getMessage().contains("ALERT_EMAIL_SMTP_PASSWORD"));

            ProductionEnvironmentValidator disabledEmailValidator = new ProductionEnvironmentValidator(
                    "real-token-123",
                    "https://alerts.my-real-host.org/api/v1/webhook/ukrainealarm",
                    true,
                    true,
                    "-----BEGIN PUBLIC KEY----- MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A -----END PUBLIC KEY-----",
                    tempCreds.toAbsolutePath().toString(),
                    false,
                    "",
                    "",
                    "",
                    ""
            );
            disabledEmailValidator.validate();
        } finally {
            Files.deleteIfExists(tempCreds);
        }

        // 5. ALERT_EMAIL_TEST_ENDPOINT_ENABLED controls POST /api/v1/test/email availability
        MobileApiController disabledTestEndpoint = new MobileApiController(null, null, null, null, emailService, false);
        assertEquals(403, disabledTestEndpoint.sendTestAlertEmail().getStatusCode().value());

        MobileApiController enabledTestEndpoint = new MobileApiController(null, null, null, null, emailService, true);
        ResponseEntity<Map<String, Object>> testResp = enabledTestEndpoint.sendTestAlertEmail();
        assertEquals(200, testResp.getStatusCode().value());
        assertNotNull(testResp.getBody());
        assertEquals(true, testResp.getBody().get("sent"));
        assertEquals(5, smtpCalls.get());
    }
}
