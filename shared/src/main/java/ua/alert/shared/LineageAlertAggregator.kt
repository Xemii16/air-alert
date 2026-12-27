package ua.alert.shared

import org.json.JSONObject

/**
 * Maintains per-region alert snapshots along the user's selected ancestor lineage
 * (e.g. State -> District -> Community) and computes a single aggregated [AlertEvent].
 *
 * This ensures:
 * 1. Alerts activated on a parent District or State notify devices subscribed to a child Community.
 * 2. Deactivating one ancestor (e.g. District) does not emit a false All-Clear if another
 *    ancestor (e.g. State) still has an active threat.
 * 3. Polling snapshots tag levels by owning regionId so subsequent FCM DEACTIVATE messages
 *    remove the exact owning bucket without leaving stale ghost alerts behind.
 */
object LineageAlertAggregator {

    data class AggregationResult(
        val snapshotsByRegion: Map<String, AlertEvent>,
        val aggregatedEvent: AlertEvent
    )

    fun applyFcmSnapshot(
        existingByRegion: Map<String, AlertEvent>,
        incoming: AlertEvent,
        selectedRegion: SelectedRegionConfig
    ): AggregationResult {
        val lineageIds = selectedRegion.allSubscribedIds().toSet()
        val updated = LinkedHashMap<String, AlertEvent>()
        for ((key, value) in existingByRegion) {
            if (lineageIds.isEmpty() || key in lineageIds) {
                updated[key] = value
            }
        }

        val incomingId = incoming.regionId.trim()
        if (incomingId.isNotEmpty() && (lineageIds.isEmpty() || incomingId in lineageIds)) {
            if (incoming.isActive) {
                val normalizedLevels = incoming.activeAlertLevels.map { level ->
                    if (level.regionId.isBlank()) level.copy(regionId = incomingId) else level
                }
                updated[incomingId] = incoming.copy(activeAlertLevels = normalizedLevels)
            } else {
                updated.remove(incomingId)
            }
        }

        val aggregated = aggregate(
            byRegion = updated,
            selectedRegion = selectedRegion,
            fallbackTimestamp = incoming.timestamp,
            eventStatus = incoming.eventStatus,
            eventReason = incoming.eventReason
        )
        return AggregationResult(updated, aggregated)
    }

    fun replaceFromPollSnapshot(
        pollEvent: AlertEvent,
        selectedRegion: SelectedRegionConfig
    ): AggregationResult {
        if (!pollEvent.isActive) {
            return AggregationResult(
                snapshotsByRegion = emptyMap(),
                aggregatedEvent = buildAllClear(selectedRegion, pollEvent.timestamp)
            )
        }

        val pathById = selectedRegion.resolvedPath().associateBy { it.regionId }
        val fallbackOwnerId = pollEvent.regionId.trim().ifBlank { selectedRegion.activeRegionId }
        val newMap = LinkedHashMap<String, AlertEvent>()

        if (pollEvent.activeAlertLevels.isEmpty()) {
            val ownerName = pathById[fallbackOwnerId]?.regionName
                ?: pollEvent.region.ifBlank { selectedRegion.activeRegionName }
            newMap[fallbackOwnerId] = pollEvent.copy(
                regionId = fallbackOwnerId,
                region = ownerName
            )
        } else {
            val grouped = pollEvent.activeAlertLevels.groupBy { level ->
                level.regionId.trim().ifBlank { fallbackOwnerId }
            }
            for ((ownerRegionId, levels) in grouped) {
                val normalizedLevels = levels.map { level ->
                    if (level.regionId.isBlank()) level.copy(regionId = ownerRegionId) else level
                }
                val ownerName = pathById[ownerRegionId]?.regionName
                    ?: pollEvent.region.ifBlank { selectedRegion.activeRegionName }
                val primaryAlarmType = normalizedLevels
                    .firstOrNull { it.alertLevel == DangerLevel.RED }?.alarmType
                    ?: normalizedLevels.firstOrNull()?.alarmType
                    ?: pollEvent.alarmType
                val threat = ThreatType.fromApiType(primaryAlarmType)
                val danger = AlertEvent.computeOverallDangerLevel(true, normalizedLevels, threat)
                newMap[ownerRegionId] = AlertEvent(
                    regionId = ownerRegionId,
                    threatType = threat,
                    dangerLevel = danger,
                    region = ownerName,
                    title = threat.ukrainianLabel,
                    text = threat.instructionText,
                    timestamp = pollEvent.timestamp,
                    isActive = true,
                    alarmType = threat.apiCode,
                    activeAlertLevels = normalizedLevels,
                    eventStatus = pollEvent.eventStatus,
                    eventReason = pollEvent.eventReason
                )
            }
        }

        val aggregated = aggregate(
            byRegion = newMap,
            selectedRegion = selectedRegion,
            fallbackTimestamp = pollEvent.timestamp,
            eventStatus = pollEvent.eventStatus,
            eventReason = pollEvent.eventReason
        )
        return AggregationResult(newMap, aggregated)
    }

    fun aggregate(
        byRegion: Map<String, AlertEvent>,
        selectedRegion: SelectedRegionConfig,
        fallbackTimestamp: Long = System.currentTimeMillis(),
        eventStatus: String = "",
        eventReason: String = ""
    ): AlertEvent {
        val lineageIds = selectedRegion.allSubscribedIds()
        val lineageSet = lineageIds.toSet()
        // Higher index = more specific (Community > District > State)
        val specificityOrder = lineageIds.withIndex().associate { (idx, id) -> id to idx }

        val activeEntries = byRegion.entries
            .filter { (key, event) -> event.isActive && (lineageSet.isEmpty() || key in lineageSet) }
            .sortedByDescending { (key, _) -> specificityOrder[key] ?: -1 }

        if (activeEntries.isEmpty()) {
            return buildAllClear(selectedRegion, fallbackTimestamp)
        }

        val mergedLevels = LinkedHashMap<String, ActiveAlertLevel>()
        for ((ownerKey, event) in activeEntries) {
            for (level in event.activeAlertLevels) {
                val normalized = if (level.regionId.isBlank()) level.copy(regionId = ownerKey) else level
                val key = normalized.identityKey()
                if (!mergedLevels.containsKey(key)) {
                    mergedLevels[key] = normalized
                }
            }
        }

        val levelsList = mergedLevels.values.toList()
        val hasRed = activeEntries.any { (_, event) -> event.dangerLevel == DangerLevel.RED } ||
            levelsList.any { it.alertLevel == DangerLevel.RED }
        val overallDanger = if (hasRed) DangerLevel.RED else DangerLevel.YELLOW

        val primaryEntry = activeEntries.firstOrNull { (_, event) ->
            !hasRed || event.dangerLevel == DangerLevel.RED
        } ?: activeEntries.first()
        val primaryEvent = primaryEntry.value
        val displayRegion = primaryEvent.region.ifBlank { selectedRegion.activeRegionName }
        val latestTimestamp = maxOf(
            fallbackTimestamp,
            activeEntries.maxOfOrNull { (_, event) -> event.timestamp } ?: fallbackTimestamp
        )

        return AlertEvent(
            regionId = selectedRegion.activeRegionId.ifBlank { primaryEvent.regionId },
            threatType = primaryEvent.threatType,
            dangerLevel = overallDanger,
            region = displayRegion,
            title = primaryEvent.threatType.ukrainianLabel,
            text = primaryEvent.threatType.instructionText,
            timestamp = latestTimestamp,
            isActive = true,
            alarmType = primaryEvent.alarmType,
            activeAlertLevels = levelsList,
            eventStatus = eventStatus.ifBlank { primaryEvent.eventStatus },
            eventReason = eventReason.ifBlank { primaryEvent.eventReason }
        )
    }

    fun buildAllClear(selectedRegion: SelectedRegionConfig, timestamp: Long = System.currentTimeMillis()): AlertEvent {
        return AlertEvent(
            regionId = selectedRegion.activeRegionId,
            threatType = ThreatType.ALL_CLEAR,
            dangerLevel = DangerLevel.GREEN,
            region = selectedRegion.activeRegionName,
            title = "Тривоги немає",
            text = "У обраному регіоні наразі безпечно",
            timestamp = timestamp,
            isActive = false,
            alarmType = ThreatType.ALL_CLEAR.apiCode,
            activeAlertLevels = emptyList()
        )
    }

    fun snapshotsMapToJson(map: Map<String, AlertEvent>): String {
        val obj = JSONObject()
        for ((regionId, event) in map) {
            obj.put(regionId, JSONObject(event.toJson()))
        }
        return obj.toString()
    }

    fun snapshotsMapFromJson(raw: String?): Map<String, AlertEvent> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val result = LinkedHashMap<String, AlertEvent>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val child = obj.optJSONObject(key) ?: continue
                result[key] = AlertEvent.fromJson(child.toString())
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
