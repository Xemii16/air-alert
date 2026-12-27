package ua.alert.phone.service

import android.content.Context
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.phone.network.BackendClient
import ua.alert.shared.ActiveAlertLevel
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertTransitionPolicy
import ua.alert.shared.DangerLevel
import ua.alert.shared.LineageAlertAggregator
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.ThreatType
import ua.alert.shared.WatchAction

class AirAlertFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.i(TAG, "Refreshed FCM token; re-syncing FCM topic subscriptions")
        runBlocking {
            withTimeoutOrNull(15_000L) {
                val client = BackendClient.getInstance(applicationContext)
                client.ensureTopicSubscriptions(forceResubscribe = true)
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val data = remoteMessage.data
        if (data.isEmpty()) return

        initPersistedState(applicationContext)

        val rawAlarmType = data["alarmType"]?.takeIf { it.isNotBlank() }
            ?: data["alertType"]
            ?: "AIR"
        if (AlertTransitionPolicy.isIgnoredAlarmType(rawAlarmType)) {
            Log.d(TAG, "Ignoring INFO FCM message")
            return
        }

        val regionId = data["regionId"]?.trim()?.takeIf { it.isNotEmpty() } ?: "31"
        val selectedRegion = BackendClient.getInstance(applicationContext).selectedRegion.value
        val subscribedIds = selectedRegion.allSubscribedIds().toSet()
        if (regionId !in subscribedIds) {
            Log.i(
                TAG,
                "Ignoring FCM push for unsubscribed regionId=$regionId (subscribed=$subscribedIds); auto-unsubscribing from topic 'region_$regionId'"
            )
            try {
                FirebaseMessaging.getInstance().unsubscribeFromTopic("region_$regionId")
            } catch (_: Exception) {
            }
            return
        }

        val regionName = data["regionName"] ?: selectedRegion.activeRegionName
        val hasSnapshotField = data.containsKey("activeAlertLevels")
        val parsedLevels = ActiveAlertLevel.fromJsonArray(data["activeAlertLevels"], rawAlarmType)

        // Core WebHookMessageModel rule: activeAlertLevels.length > 0 determines active state
        val isActive = if (hasSnapshotField) {
            parsedLevels.isNotEmpty()
        } else {
            data["isActive"]?.toBooleanStrictOrNull() ?: (rawAlarmType != "ALL_CLEAR")
        }

        val threatType = if (!isActive) ThreatType.ALL_CLEAR else ThreatType.fromApiType(rawAlarmType)
        if (threatType == ThreatType.INFO) {
            return
        }

        val dangerLevel = data["dangerLevel"]?.takeIf { it.isNotBlank() }?.let {
            if (!isActive) ua.alert.shared.DangerLevel.GREEN else ActiveAlertLevel.parseDangerLevel(it)
        } ?: AlertEvent.computeOverallDangerLevel(isActive, parsedLevels, threatType)

        val eventStatus = data["eventStatus"] ?: ""
        val eventReason = data["eventReason"] ?: ""
        val timestamp = data["timestamp"]?.toLongOrNull() ?: System.currentTimeMillis()
        val taggedLevels = if (isActive) {
            parsedLevels.map { if (it.regionId.isBlank()) it.copy(regionId = regionId) else it }
        } else {
            emptyList()
        }

        val incomingEvent = AlertEvent(
            regionId = regionId,
            threatType = threatType,
            dangerLevel = dangerLevel,
            region = regionName,
            title = threatType.ukrainianLabel,
            text = threatType.instructionText,
            timestamp = timestamp,
            isActive = isActive,
            alarmType = threatType.apiCode,
            activeAlertLevels = taggedLevels,
            eventStatus = eventStatus,
            eventReason = eventReason
        )

        val (previous, aggregatedEvent) = applyFcmToLineage(
            context = applicationContext,
            selectedRegion = selectedRegion,
            incoming = incomingEvent
        )
        val watchAction = AlertTransitionPolicy.evaluate(previous, aggregatedEvent)

        Log.i(
            TAG,
            "FCM snapshot received: incoming=$regionName ($regionId), active=$isActive, " +
                "aggregatedRegion=${aggregatedEvent.region}, aggregatedActive=${aggregatedEvent.isActive}, " +
                "danger=${aggregatedEvent.dangerLevel}, levels=${aggregatedEvent.activeAlertLevels.size}, " +
                "eventReason='$eventReason', watchAction=$watchAction"
        )

        if (watchAction == WatchAction.NONE) {
            return
        }

        // Block on FCM's background worker thread until Wear OS delivery completes,
        // preventing FirebaseMessagingService.onDestroy() from cancelling the send mid-flight.
        runBlocking {
            val sent = withTimeoutOrNull(10_000L) {
                dispatchAlertAction(applicationContext, watchAction, aggregatedEvent)
            } ?: false
            if (!sent) {
                Log.w(TAG, "Timed out or failed dispatching $watchAction to Wear OS watch")
            }
        }
    }

    companion object {
        private const val TAG = "AirAlertFcmService"
        private const val PREFS_NAME = "air_alert_state_prefs"
        private const val KEY_CURRENT_ALERT_JSON = "current_alert_event_json"
        private const val KEY_LINEAGE_SNAPSHOTS_JSON = "lineage_alert_snapshots_json"

        /**
         * Shared alert dispatcher used by both FCM push and status polling.
         * Applies user preferences (threat-type filtering, watch-only vibration, show on watch).
         */
        suspend fun dispatchAlertAction(
            context: Context,
            watchAction: WatchAction,
            aggregatedEvent: AlertEvent
        ): Boolean {
            val appContext = context.applicationContext
            val prefs = AppPreferencesRepository.getInstance(appContext).preferences.value
            val wearSender = PhoneWearMessageSender(appContext)

            if (watchAction == WatchAction.NONE) {
                val allowedForLiveUpdate = !aggregatedEvent.isActive || when (aggregatedEvent.dangerLevel) {
                    DangerLevel.RED -> prefs.notifyRocketThreat
                    DangerLevel.YELLOW -> prefs.notifyDroneThreat
                    DangerLevel.GREEN -> true
                }
                if (allowedForLiveUpdate) {
                    PhoneAlertAlarmService.syncLiveUpdateNotification(appContext, aggregatedEvent)
                }
                return wearSender.syncAlertStatus(aggregatedEvent)
            }

            if (watchAction == WatchAction.SYNC_PASSIVE) {
                val allowedForLiveUpdate = !aggregatedEvent.isActive || when (aggregatedEvent.dangerLevel) {
                    DangerLevel.RED -> prefs.notifyRocketThreat
                    DangerLevel.YELLOW -> prefs.notifyDroneThreat
                    DangerLevel.GREEN -> true
                }
                if (allowedForLiveUpdate) {
                    PhoneAlertAlarmService.syncLiveUpdateNotification(appContext, aggregatedEvent)
                }
                return wearSender.syncAlertStatus(aggregatedEvent)
            }

            val isAllowedByThreatFilter = when (watchAction) {
                WatchAction.TRIGGER_CLEAR -> prefs.notifyAllClear
                WatchAction.TRIGGER_ALARM -> when (aggregatedEvent.dangerLevel) {
                    DangerLevel.RED -> prefs.notifyRocketThreat
                    DangerLevel.YELLOW -> prefs.notifyDroneThreat
                    DangerLevel.GREEN -> prefs.notifyAllClear
                }
                else -> false
            }

            if (!isAllowedByThreatFilter) {
                Log.i(TAG, "Alert filtered out by user preference ($watchAction, danger=${aggregatedEvent.dangerLevel})")
                return wearSender.syncAlertStatus(aggregatedEvent)
            }

            val watchDelivered = if (prefs.watchShowAlerts) {
                wearSender.sendAlertTrigger(aggregatedEvent)
            } else {
                wearSender.syncAlertStatus(aggregatedEvent)
                false
            }

            val silentPhoneOnly = prefs.watchOnlyVibration && prefs.watchShowAlerts && watchDelivered

            when (watchAction) {
                WatchAction.TRIGGER_ALARM -> PhoneAlertAlarmService.startAlert(
                    context = appContext,
                    event = aggregatedEvent,
                    silentNotificationOnly = silentPhoneOnly
                )
                WatchAction.TRIGGER_CLEAR -> PhoneAlertAlarmService.showAllClear(
                    context = appContext,
                    event = aggregatedEvent,
                    silentNotificationOnly = silentPhoneOnly
                )
                else -> Unit
            }

            return !prefs.watchShowAlerts || watchDelivered
        }

        @Volatile
        private var persistedInitialized = false

        private var lineageSnapshots: Map<String, AlertEvent> = emptyMap()

        private val _currentAlertState = MutableStateFlow<AlertEvent?>(null)
        val currentAlertState: StateFlow<AlertEvent?> = _currentAlertState.asStateFlow()

        fun initPersistedState(context: Context) {
            if (persistedInitialized) return
            synchronized(this) {
                if (persistedInitialized) return
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val raw = prefs.getString(KEY_CURRENT_ALERT_JSON, null)
                if (_currentAlertState.value == null && !raw.isNullOrBlank()) {
                    try {
                        _currentAlertState.value = AlertEvent.fromJson(raw)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to restore persisted AlertEvent: ${e.message}")
                    }
                }
                val rawMap = prefs.getString(KEY_LINEAGE_SNAPSHOTS_JSON, null)
                if (lineageSnapshots.isEmpty() && !rawMap.isNullOrBlank()) {
                    lineageSnapshots = LineageAlertAggregator.snapshotsMapFromJson(rawMap)
                }
                persistedInitialized = true
            }
        }

        fun applyFcmToLineage(
            context: Context,
            selectedRegion: SelectedRegionConfig,
            incoming: AlertEvent
        ): Pair<AlertEvent?, AlertEvent> {
            initPersistedState(context)
            synchronized(this) {
                val previous = _currentAlertState.value
                val result = LineageAlertAggregator.applyFcmSnapshot(
                    existingByRegion = lineageSnapshots,
                    incoming = incoming,
                    selectedRegion = selectedRegion
                )
                persistLineageState(context, result.snapshotsByRegion, result.aggregatedEvent)
                return previous to result.aggregatedEvent
            }
        }

        fun replaceStateFromPoll(
            context: Context,
            selectedRegion: SelectedRegionConfig,
            pollEvent: AlertEvent
        ): Pair<AlertEvent?, AlertEvent> {
            initPersistedState(context)
            synchronized(this) {
                val previous = _currentAlertState.value
                val result = LineageAlertAggregator.replaceFromPollSnapshot(
                    pollEvent = pollEvent,
                    selectedRegion = selectedRegion
                )
                persistLineageState(context, result.snapshotsByRegion, result.aggregatedEvent)
                return previous to result.aggregatedEvent
            }
        }

        fun clearAlertState(context: Context) {
            synchronized(this) {
                persistedInitialized = true
                lineageSnapshots = emptyMap()
                _currentAlertState.value = null
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit()
                    .remove(KEY_CURRENT_ALERT_JSON)
                    .remove(KEY_LINEAGE_SNAPSHOTS_JSON)
                    .apply()
            }
        }

        private fun persistLineageState(
            context: Context,
            snapshots: Map<String, AlertEvent>,
            aggregated: AlertEvent
        ) {
            persistedInitialized = true
            lineageSnapshots = snapshots
            _currentAlertState.value = aggregated
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_CURRENT_ALERT_JSON, aggregated.toJson())
                .putString(KEY_LINEAGE_SNAPSHOTS_JSON, LineageAlertAggregator.snapshotsMapToJson(snapshots))
                .apply()
        }

        fun updateCurrentAlertState(event: AlertEvent?) {
            _currentAlertState.value = event
        }

        fun updateCurrentAlertState(context: Context, event: AlertEvent?) {
            if (event == null) {
                clearAlertState(context)
                return
            }
            synchronized(this) {
                persistedInitialized = true
                _currentAlertState.value = event
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_CURRENT_ALERT_JSON, event.toJson()).apply()
            }
        }
    }
}
