package ua.alert.backend.controller;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ua.alert.backend.client.UkraineAlarmApiClient;
import ua.alert.backend.model.ActiveAlertLevelDto;
import ua.alert.backend.model.AlertRegionModel;
import ua.alert.backend.model.RegionsViewModel;
import ua.alert.backend.model.TestWebhookRequest;
import ua.alert.backend.model.WebHookMessageModel;
import ua.alert.backend.model.WebHookModel;
import ua.alert.backend.service.AdminAlertEmailService;
import ua.alert.backend.service.AlertStateService;
import ua.alert.backend.service.AlertStateService.RegionAlertSnapshot;
import ua.alert.backend.service.RegionHierarchyService;

@RestController
@RequestMapping("/api/v1")
public class MobileApiController {

    private static final Duration ALERT_REST_FALLBACK_COOLDOWN = Duration.ofMinutes(3);
    private static final Duration MANUAL_REFRESH_REST_COOLDOWN = Duration.ofSeconds(30);
    private static final Duration RECENT_WEBHOOK_GRACE = Duration.ofMinutes(2);

    private final RegionHierarchyService hierarchyService;
    private final AlertStateService alertStateService;
    private final UkraineAlarmApiClient apiClient;
    private final WebhookController webhookController;
    private final AdminAlertEmailService adminAlertEmailService;
    private final boolean testEmailEndpointEnabled;
    private final ConcurrentHashMap<String, Instant> lastAlertRestPollByRegion = new ConcurrentHashMap<>();

    public MobileApiController(
            RegionHierarchyService hierarchyService,
            AlertStateService alertStateService,
            UkraineAlarmApiClient apiClient,
            WebhookController webhookController
    ) {
        this(hierarchyService, alertStateService, apiClient, webhookController, null, false);
    }

    public MobileApiController(
            RegionHierarchyService hierarchyService,
            AlertStateService alertStateService,
            UkraineAlarmApiClient apiClient,
            WebhookController webhookController,
            AdminAlertEmailService adminAlertEmailService
    ) {
        this(hierarchyService, alertStateService, apiClient, webhookController, adminAlertEmailService, false);
    }

    @Autowired
    public MobileApiController(
            RegionHierarchyService hierarchyService,
            AlertStateService alertStateService,
            UkraineAlarmApiClient apiClient,
            WebhookController webhookController,
            AdminAlertEmailService adminAlertEmailService,
            @Value("${airalert.email.test-endpoint-enabled:false}") boolean testEmailEndpointEnabled
    ) {
        this.hierarchyService = hierarchyService;
        this.alertStateService = alertStateService;
        this.apiClient = apiClient;
        this.webhookController = webhookController;
        this.adminAlertEmailService = adminAlertEmailService;
        this.testEmailEndpointEnabled = testEmailEndpointEnabled;
    }

    @GetMapping("/ping")
    public ResponseEntity<Map<String, Object>> ping(
            @org.springframework.web.bind.annotation.RequestParam(name = "challenge", required = false) String challenge
    ) {
        RegionsViewModel regions = hierarchyService.getRegionsTree();
        int statesCount = (regions != null && regions.getStates() != null) ? regions.getStates().size() : 0;

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("service", "air-alert-backend");
        response.put("status", "ok");
        response.put("apiVersion", 1);
        response.put("ukraineAlarmConfigured", apiClient.isConfigured());
        response.put("ukraineAlarmAuthRejected", apiClient.isAuthRejected());
        response.put("ukraineAlarmRateLimited", apiClient.isRateLimited());
        response.put("regionsLiveFromApi", hierarchyService.isLiveFromApi());
        response.put("emailAlertsEnabled", adminAlertEmailService != null && adminAlertEmailService.isEnabled());
        if (hierarchyService.getLastSyncedAt() != null) {
            response.put("regionsCachedAt", hierarchyService.getLastSyncedAt().toString());
        }
        response.put("regionsCount", statesCount);
        response.put("timestamp", Instant.now().toString());
        if (challenge != null && !challenge.isBlank()) {
            response.put("challenge", challenge.trim());
        }
        return ResponseEntity.ok(response);
    }

    @GetMapping("/regions")
    public ResponseEntity<RegionsViewModel> getRegions(
            @org.springframework.web.bind.annotation.RequestParam(name = "refresh", defaultValue = "false") boolean refresh
    ) {
        if ((refresh || hierarchyService.isCacheExpired()) && apiClient.canMakeRequest()) {
            hierarchyService.refreshHierarchy();
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header("X-Regions-Source", hierarchyService.isLiveFromApi() ? "live" : "fallback");
        if (hierarchyService.getLastSyncedAt() != null) {
            builder.header("X-Regions-Cached-At", hierarchyService.getLastSyncedAt().toString());
        }
        if (!hierarchyService.isLiveFromApi() && hierarchyService.getLastSyncError() != null) {
            builder.header("X-Regions-Error", hierarchyService.getLastSyncError());
        }
        return builder.body(hierarchyService.getRegionsTree());
    }

    public ResponseEntity<Map<String, Object>> getAlertStatus(String regionId) {
        return getAlertStatus(regionId, false);
    }

    @GetMapping("/alerts/{regionId}")
    public ResponseEntity<Map<String, Object>> getAlertStatus(
            @PathVariable String regionId,
            @org.springframework.web.bind.annotation.RequestParam(name = "refresh", defaultValue = "false") boolean refresh
    ) {
        String regionName = hierarchyService.getRegionName(regionId, null);
        RegionAlertSnapshot snapshot = alertStateService.getAggregatedSnapshotForLineage(regionId, regionName);

        if (apiClient.canMakeRequest() && shouldPollRestReconciliation(regionId, refresh)) {
            lastAlertRestPollByRegion.put(regionId, Instant.now());
            Optional<List<AlertRegionModel>> live = apiClient.fetchAlertsForRegionResult(regionId);
            if (live.isPresent()) {
                alertStateService.applyRestApiAlerts(regionId, live.get());
                snapshot = alertStateService.getAggregatedSnapshotForLineage(regionId, regionName);
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("regionId", snapshot.regionId());
        body.put("regionName", snapshot.regionName());
        body.put("isActive", snapshot.isActive());
        body.put("alertType", snapshot.primaryAlarmType());
        body.put("alarmType", snapshot.primaryAlarmType());
        body.put("dangerLevel", snapshot.dangerLevel());
        body.put("activeAlertLevels", snapshot.activeAlertLevels());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/webhook/register")
    public ResponseEntity<Map<String, Object>> registerRemoteWebhook(@RequestBody WebHookModel model) {
        boolean ok = apiClient.registerWebhook(model.getWebHookUrl());
        return ResponseEntity.ok(Map.of("registered", ok, "webHookUrl", model.getWebHookUrl()));
    }

    @DeleteMapping("/webhook")
    public ResponseEntity<Map<String, Object>> deleteRemoteWebhook(@RequestBody WebHookModel model) {
        boolean ok = apiClient.deleteWebhook(model.getWebHookUrl());
        return ResponseEntity.ok(Map.of("deleted", ok, "webHookUrl", model.getWebHookUrl()));
    }

    @PostMapping("/test/webhook")
    public ResponseEntity<Map<String, Object>> triggerTestWebhook(@RequestBody TestWebhookRequest testReq) {
        String now = (testReq.getCreatedAt() != null && !testReq.getCreatedAt().isBlank())
                ? testReq.getCreatedAt()
                : Instant.now().toString();
        String alarmType = (testReq.getAlarmType() != null && !testReq.getAlarmType().isBlank())
                ? testReq.getAlarmType()
                : testReq.getAlertType();
        String status = (testReq.getStatus() != null && !testReq.getStatus().isBlank())
                ? testReq.getStatus()
                : (testReq.isActive() && !"ALL_CLEAR".equalsIgnoreCase(alarmType) ? "Activate" : "DEACTIVATE");
        String alertLevel = ActiveAlertLevelDto.normalizeAlertLevel(testReq.getAlertLevel());
        String reason = testReq.getReason() != null ? testReq.getReason() : "";

        WebHookMessageModel simulated = new WebHookMessageModel();
        simulated.setRegionId(testReq.getRegionId());
        simulated.setStatus(status);
        simulated.setAlarmType("ALL_CLEAR".equalsIgnoreCase(alarmType) ? "AIR" : alarmType);
        simulated.setCreatedAt(now);
        simulated.setAlertLevel(alertLevel);
        simulated.setReason(reason);

        if (testReq.getActiveAlertLevels() != null) {
            simulated.setActiveAlertLevels(testReq.getActiveAlertLevels());
        } else if ("Activate".equalsIgnoreCase(status) && !"ALL_CLEAR".equalsIgnoreCase(alarmType)) {
            simulated.setActiveAlertLevels(List.of(new ActiveAlertLevelDto(alertLevel, reason, now)));
        } else {
            simulated.setActiveAlertLevels(Collections.emptyList());
        }

        return webhookController.processValidatedPayload(simulated);
    }

    @PostMapping("/test/email")
    public ResponseEntity<Map<String, Object>> sendTestAlertEmail() {
        if (!testEmailEndpointEnabled) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Test email endpoint is disabled"));
        }
        if (adminAlertEmailService == null || !adminAlertEmailService.isEnabled()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of(
                            "sent", false,
                            "error", "Email alerts are disabled or incomplete. Set ALERT_EMAIL_ENABLED=true and SMTP vars in backend.env."
                    ));
        }
        try {
            adminAlertEmailService.sendTestEmail();
            return ResponseEntity.ok(Map.of("sent", true));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("sent", false, "error", e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }
    }

    private boolean shouldPollRestReconciliation(String regionId, boolean forceRefresh) {
        Instant now = Instant.now();
        Instant lastPoll = lastAlertRestPollByRegion.get(regionId);
        Duration minPollCooldown = forceRefresh ? MANUAL_REFRESH_REST_COOLDOWN : ALERT_REST_FALLBACK_COOLDOWN;
        if (lastPoll != null && Duration.between(lastPoll, now).compareTo(minPollCooldown) < 0) {
            return false;
        }
        if (!forceRefresh) {
            Instant lastWebhook = alertStateService.getLatestWebhookTimeForLineage(regionId);
            if (lastWebhook != null && Duration.between(lastWebhook, now).compareTo(RECENT_WEBHOOK_GRACE) < 0) {
                return false;
            }
        }
        return true;
    }
}
