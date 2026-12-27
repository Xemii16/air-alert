package ua.alert.backend.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import ua.alert.backend.model.ActiveAlertLevelDto;
import ua.alert.backend.model.AlertDto;
import ua.alert.backend.model.AlertRegionModel;
import ua.alert.backend.model.WebHookMessageModel;

/**
 * Maintains snapshot-based alert state keyed by (regionId, alarmType).
 * activeAlertLevels from each WebHookMessageModel replaces the stored snapshot
 * for that (regionId, alarmType) rather than relying on status strings alone.
 */
@Service
public class AlertStateService {

    public static final String ALARM_TYPE_INFO = "INFO";
    public static final String ALARM_TYPE_ALL_CLEAR = "ALL_CLEAR";

    public record RegionAlertSnapshot(
            String regionId,
            String regionName,
            boolean isActive,
            String dangerLevel,
            String primaryAlarmType,
            List<ActiveAlertLevelDto> activeAlertLevels
    ) {
    }

    private final RegionHierarchyService hierarchyService;
    private final Map<String, ConcurrentHashMap<String, List<ActiveAlertLevelDto>>> snapshotsByRegionAndType =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> lastWebhookByRegion = new ConcurrentHashMap<>();

    public AlertStateService(RegionHierarchyService hierarchyService) {
        this.hierarchyService = hierarchyService;
    }

    public static boolean isIgnoredAlarmType(String alarmType) {
        return alarmType != null && ALARM_TYPE_INFO.equalsIgnoreCase(alarmType.trim());
    }

    public static String normalizeAlarmType(String alarmType) {
        if (alarmType == null || alarmType.isBlank()) {
            return "AIR";
        }
        return alarmType.trim().toUpperCase();
    }

    /**
     * Replaces the stored snapshot for (regionId, alarmType) using msg.activeAlertLevels
     * and returns the combined snapshot across all remaining active alarmTypes for regionId.
     * Returns null when the message is invalid or uses an ignored alarmType (INFO).
     */
    public RegionAlertSnapshot applyWebhookSnapshot(WebHookMessageModel msg, String resolvedRegionName) {
        if (msg == null || msg.getRegionId() == null || msg.getRegionId().isBlank()) {
            return null;
        }

        String regionId = msg.getRegionId().trim();
        String alarmType = normalizeAlarmType(msg.getAlarmType());
        if (isIgnoredAlarmType(alarmType)) {
            return null;
        }

        List<ActiveAlertLevelDto> incoming = sanitizeLevels(msg.getActiveAlertLevels(), regionId, alarmType);

        snapshotsByRegionAndType.compute(regionId, (id, byType) -> {
            if (incoming.isEmpty()) {
                if (byType == null) {
                    return null;
                }
                byType.remove(alarmType);
                return byType.isEmpty() ? null : byType;
            }
            ConcurrentHashMap<String, List<ActiveAlertLevelDto>> updated =
                    byType != null ? byType : new ConcurrentHashMap<>();
            updated.put(alarmType, incoming);
            return updated;
        });
        lastWebhookByRegion.put(regionId, Instant.now());

        return buildRegionSnapshot(regionId, resolvedRegionName, alarmType);
    }

    public Instant getLatestWebhookTimeForLineage(String regionId) {
        Set<String> lineage = resolveLineage(regionId);
        Instant latest = null;
        for (String id : lineage) {
            Instant ts = lastWebhookByRegion.get(id);
            if (ts != null && (latest == null || ts.isAfter(latest))) {
                latest = ts;
            }
        }
        return latest;
    }

    /**
     * Reconciles alert state for [requestedRegionId] and its ancestor lineage from
     * UkraineAlarm REST /api/v3/alerts/{regionId}.
     * Passing null leaves existing state untouched (failed HTTP call); passing an empty list
     * clears stale active alerts across the lineage.
     */
    public void applyRestApiAlerts(String requestedRegionId, List<AlertRegionModel> models) {
        if (models == null) {
            return;
        }

        String normalizedRequested = requestedRegionId != null ? requestedRegionId.trim() : "";
        Set<String> lineage = resolveLineage(normalizedRequested);
        Map<String, Map<String, List<ActiveAlertLevelDto>>> groupedByRegion = new LinkedHashMap<>();

        for (AlertRegionModel model : models) {
            if (model == null) {
                continue;
            }
            String modelRegionId = (model.getRegionId() != null && !model.getRegionId().isBlank())
                    ? model.getRegionId().trim()
                    : normalizedRequested;
            if (model.getActiveAlerts() == null) {
                continue;
            }

            for (AlertDto dto : model.getActiveAlerts()) {
                if (dto == null) {
                    continue;
                }
                if (dto.getEndDate() != null && !dto.getEndDate().isBlank()) {
                    continue;
                }
                String alarmType = normalizeAlarmType(dto.getAlertType());
                if (isIgnoredAlarmType(alarmType)) {
                    continue;
                }
                String alertOwnerId = (dto.getRegionId() != null && !dto.getRegionId().isBlank())
                        ? dto.getRegionId().trim()
                        : modelRegionId;
                String targetRegionId = (alertOwnerId != null && !alertOwnerId.isBlank() && lineage.contains(alertOwnerId))
                        ? alertOwnerId
                        : (!normalizedRequested.isBlank() ? normalizedRequested : modelRegionId);
                if (targetRegionId == null || targetRegionId.isBlank()) {
                    continue;
                }

                Map<String, List<ActiveAlertLevelDto>> groupedByType =
                        groupedByRegion.computeIfAbsent(targetRegionId, k -> new LinkedHashMap<>());

                if (dto.getActiveAlertLevels() != null && !dto.getActiveAlertLevels().isEmpty()) {
                    for (ActiveAlertLevelDto item : dto.getActiveAlertLevels()) {
                        if (item == null) {
                            continue;
                        }
                        ActiveAlertLevelDto contextual = item.withContext(targetRegionId, alarmType);
                        if (!isIgnoredAlarmType(contextual.getAlarmType())) {
                            groupedByType.computeIfAbsent(alarmType, k -> new ArrayList<>()).add(contextual);
                        }
                    }
                } else {
                    String level = (dto.getAlertLevel() != null && !dto.getAlertLevel().isBlank())
                            ? ActiveAlertLevelDto.normalizeAlertLevel(dto.getAlertLevel())
                            : (("CHEMICAL".equals(alarmType) || "NUCLEAR".equals(alarmType)) ? "Yellow" : "Red");
                    String reason = dto.getReason() != null ? dto.getReason().trim() : "";
                    String created = dto.getLastUpdate() != null ? dto.getLastUpdate()
                            : (dto.getStartDate() != null ? dto.getStartDate() : "");
                    groupedByType.computeIfAbsent(alarmType, k -> new ArrayList<>())
                            .add(new ActiveAlertLevelDto(level, reason, created, alarmType, targetRegionId));
                }
            }
        }

        // Reconcile every region in the queried lineage so stale alerts cleared on the API are removed.
        for (String id : lineage) {
            Map<String, List<ActiveAlertLevelDto>> grouped = groupedByRegion.get(id);
            if (grouped == null || grouped.isEmpty()) {
                snapshotsByRegionAndType.remove(id);
            } else {
                ConcurrentHashMap<String, List<ActiveAlertLevelDto>> map = new ConcurrentHashMap<>();
                grouped.forEach((type, items) -> map.put(type, List.copyOf(items)));
                snapshotsByRegionAndType.put(id, map);
            }
        }

        // Store any extra owning region outside the queried lineage if returned by the API.
        for (Map.Entry<String, Map<String, List<ActiveAlertLevelDto>>> entry : groupedByRegion.entrySet()) {
            String targetId = entry.getKey();
            if (lineage.contains(targetId)) {
                continue;
            }
            Map<String, List<ActiveAlertLevelDto>> grouped = entry.getValue();
            if (grouped != null && !grouped.isEmpty()) {
                ConcurrentHashMap<String, List<ActiveAlertLevelDto>> map = new ConcurrentHashMap<>();
                grouped.forEach((type, items) -> map.put(type, List.copyOf(items)));
                snapshotsByRegionAndType.put(targetId, map);
            }
        }
    }

    public RegionAlertSnapshot getSnapshotForRegion(String regionId, String resolvedRegionName) {
        return buildRegionSnapshot(regionId, resolvedRegionName, null);
    }

    public RegionAlertSnapshot getAggregatedSnapshotForLineage(String regionId, String resolvedRegionName) {
        Set<String> lineage = resolveLineage(regionId);
        List<ActiveAlertLevelDto> combined = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (String id : lineage) {
            Map<String, List<ActiveAlertLevelDto>> byType = snapshotsByRegionAndType.get(id);
            if (byType != null) {
                for (List<ActiveAlertLevelDto> items : byType.values()) {
                    for (ActiveAlertLevelDto item : items) {
                        if (item == null) {
                            continue;
                        }
                        String key = (item.getRegionId() != null ? item.getRegionId() : id)
                                + "|" + (item.getAlarmType() != null ? item.getAlarmType() : "")
                                + "|" + (item.getAlertLevel() != null ? item.getAlertLevel() : "")
                                + "|" + (item.getReason() != null ? item.getReason() : "");
                        if (seenKeys.add(key)) {
                            combined.add(item);
                        }
                    }
                }
            }
        }
        return summarizeSnapshot(regionId, resolvedRegionName, combined, null);
    }

    public boolean hasActiveAlertForRegion(String regionId) {
        return getAggregatedSnapshotForLineage(regionId, "").isActive();
    }

    public void clearAll() {
        snapshotsByRegionAndType.clear();
        lastWebhookByRegion.clear();
    }

    private Set<String> resolveLineage(String regionId) {
        if (regionId == null || regionId.isBlank()) {
            return Set.of();
        }
        String trimmed = regionId.trim();
        Set<String> lineage = hierarchyService.getLineageIds(trimmed);
        return (lineage != null && !lineage.isEmpty()) ? lineage : Set.of(trimmed);
    }

    private RegionAlertSnapshot buildRegionSnapshot(
            String regionId,
            String resolvedRegionName,
            String preferredAlarmType
    ) {
        Map<String, List<ActiveAlertLevelDto>> byType = snapshotsByRegionAndType.get(regionId);
        List<ActiveAlertLevelDto> combined = new ArrayList<>();
        if (byType != null) {
            for (List<ActiveAlertLevelDto> items : byType.values()) {
                combined.addAll(items);
            }
        }
        return summarizeSnapshot(regionId, resolvedRegionName, combined, preferredAlarmType);
    }

    private RegionAlertSnapshot summarizeSnapshot(
            String regionId,
            String resolvedRegionName,
            List<ActiveAlertLevelDto> items,
            String preferredAlarmType
    ) {
        if (items.isEmpty()) {
            return new RegionAlertSnapshot(
                    regionId,
                    resolvedRegionName,
                    false,
                    "GREEN",
                    ALARM_TYPE_ALL_CLEAR,
                    List.of()
            );
        }

        boolean hasRed = items.stream().anyMatch(ActiveAlertLevelDto::isRed);
        String dangerLevel = hasRed ? "RED" : "YELLOW";

        String primaryAlarmType = null;
        if (preferredAlarmType != null) {
            boolean preferredHasHighestSeverity = items.stream()
                    .anyMatch(item -> preferredAlarmType.equalsIgnoreCase(item.getAlarmType())
                            && (!hasRed || item.isRed()));
            if (preferredHasHighestSeverity) {
                primaryAlarmType = preferredAlarmType;
            }
        }
        if (primaryAlarmType == null) {
            primaryAlarmType = items.stream()
                    .filter(item -> !hasRed || item.isRed())
                    .map(ActiveAlertLevelDto::getAlarmType)
                    .filter(t -> t != null && !t.isBlank())
                    .findFirst()
                    .orElse("AIR");
        }

        return new RegionAlertSnapshot(
                regionId,
                resolvedRegionName,
                true,
                dangerLevel,
                primaryAlarmType,
                List.copyOf(items)
        );
    }

    private List<ActiveAlertLevelDto> sanitizeLevels(
            List<ActiveAlertLevelDto> rawList,
            String regionId,
            String alarmType
    ) {
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }
        List<ActiveAlertLevelDto> cleaned = new ArrayList<>(rawList.size());
        for (ActiveAlertLevelDto item : rawList) {
            if (item == null) {
                continue;
            }
            ActiveAlertLevelDto contextual = item.withContext(regionId, alarmType);
            if (!isIgnoredAlarmType(contextual.getAlarmType())) {
                cleaned.add(contextual);
            }
        }
        return List.copyOf(cleaned);
    }
}
