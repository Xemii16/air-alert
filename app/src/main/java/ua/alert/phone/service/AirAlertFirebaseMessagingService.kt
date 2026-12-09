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
import ua.alert.phone.network.BackendClient
import ua.alert.shared.ActiveAlertLevel
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertTransitionPolicy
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
        val subscribedIds = BackendClient.getInstance(applicationContext)
            .selectedRegion
            .value
            .allSubscribedIds()
            .toSet()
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

        val regionName = data["regionName"] ?: BackendClient.getInstance(this).selectedRegion.value.activeRegionName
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

        val alertEvent = AlertEvent(
            regionId = regionId,
            threatType = threatType,
            dangerLevel = dangerLevel,
            region = regionName,
            title = threatType.ukrainianLabel,
            text = threatType.instructionText,
            timestamp = timestamp,
            isActive = isActive,
            alarmType = threatType.apiCode,
            activeAlertLevels = if (isActive) parsedLevels else emptyList(),
            eventStatus = eventStatus,
            eventReason = eventReason
        )

        val previous = currentAlertState.value
        val watchAction = AlertTransitionPolicy.evaluate(previous, alertEvent)

        Log.i(
            TAG,
            "FCM snapshot received: region=$regionName ($regionId), active=$isActive, " +
                "danger=$dangerLevel, levels=${alertEvent.activeAlertLevels.size}, " +
                "eventReason='$eventReason', watchAction=$watchAction"
        )
        updateCurrentAlertState(applicationContext, alertEvent)

        if (watchAction == WatchAction.NONE) {
            return
        }

        when (watchAction) {
            WatchAction.TRIGGER_ALARM -> PhoneAlertAlarmService.startAlert(applicationContext, alertEvent)
            WatchAction.TRIGGER_CLEAR -> PhoneAlertAlarmService.showAllClear(applicationContext, alertEvent)
            WatchAction.SYNC_PASSIVE -> PhoneAlertAlarmService.updateActiveNotificationIfRunning(applicationContext, alertEvent)
            WatchAction.NONE -> Unit
        }

        // Block on FCM's background worker thread until Wear OS delivery completes,
        // preventing FirebaseMessagingService.onDestroy() from cancelling the send mid-flight.
        runBlocking {
            val sent = withTimeoutOrNull(10_000L) {
                val wearSender = PhoneWearMessageSender(applicationContext)
                when (watchAction) {
                    WatchAction.TRIGGER_ALARM, WatchAction.TRIGGER_CLEAR -> wearSender.sendAlertTrigger(alertEvent)
                    WatchAction.SYNC_PASSIVE -> wearSender.syncAlertStatus(alertEvent)
                    WatchAction.NONE -> true
                }
            } ?: false
            if (!sent) {
                Log.w(TAG, "Timed out or failed sending $watchAction to Wear OS watch")
            }
        }
    }

    companion object {
        private const val TAG = "AirAlertFcmService"
        private const val PREFS_NAME = "air_alert_state_prefs"
        private const val KEY_CURRENT_ALERT_JSON = "current_alert_event_json"

        @Volatile
        private var persistedInitialized = false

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
                persistedInitialized = true
            }
        }

        fun updateCurrentAlertState(event: AlertEvent?) {
            _currentAlertState.value = event
        }

        fun updateCurrentAlertState(context: Context, event: AlertEvent?) {
            persistedInitialized = true
            _currentAlertState.value = event
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (event == null) {
                prefs.edit().remove(KEY_CURRENT_ALERT_JSON).apply()
            } else {
                prefs.edit().putString(KEY_CURRENT_ALERT_JSON, event.toJson()).apply()
            }
        }
    }
}
