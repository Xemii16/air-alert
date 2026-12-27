package ua.alert.wear.service

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AlertTransitionPolicy
import ua.alert.shared.AppLanguage
import ua.alert.shared.ProtocolConstants
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.ThreatType
import ua.alert.shared.WearServerStatus
import ua.alert.wear.data.AlertHistoryManager
import ua.alert.wear.data.WearStateStore
import ua.alert.wear.sensor.WearOffBodyDetector

class WearAlertListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d(TAG, "onMessageReceived: path=${messageEvent.path}")
        AlertAlarmService.initPersistedState(applicationContext)
        val store = WearStateStore.getInstance(applicationContext)

        when (messageEvent.path) {
            ProtocolConstants.PATH_TRIGGER_ALERT -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                processTriggerPayload(jsonStr, checkFreshTimestampMs = null)
            }

            ProtocolConstants.PATH_STOP_ALERT -> {
                Log.i(TAG, "Received PATH_STOP_ALERT from phone. Stopping alarm service.")
                AlertAlarmService.stopFromPhone(applicationContext)
            }

            ProtocolConstants.PATH_SYNC_SCHEDULE -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                val prefs = getSharedPreferences(WearStateStore.PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString("synced_schedule_json", jsonStr).apply()
            }

            ProtocolConstants.PATH_SYNC_REGION -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                val synced = SelectedRegionConfig.fromJson(jsonStr)
                store.setSelectedRegion(synced)
                if (synced.isEmpty) {
                    Log.i(TAG, "Synced region cleared on phone; stopping alarm & clearing watch alert state.")
                    AlertAlarmService.cancelAlertNotifications(applicationContext)
                    AlertAlarmService.clearPassiveStatus(applicationContext)
                }
            }

            ProtocolConstants.PATH_SYNC_SETUP -> {
                val configured = String(messageEvent.data, Charsets.UTF_8).trim().toBooleanStrictOrNull() ?: false
                store.setPhoneConfigured(configured)
            }

            ProtocolConstants.PATH_SYNC_PREFERENCES -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                store.setPreferences(AlertPreferences.fromJson(jsonStr))
            }

            ProtocolConstants.PATH_SYNC_LANGUAGE -> {
                val code = String(messageEvent.data, Charsets.UTF_8)
                store.setLanguage(AppLanguage.fromCode(code))
            }

            ProtocolConstants.PATH_SYNC_SERVER_STATUS -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                store.setServerStatus(WearServerStatus.fromJson(jsonStr))
            }

            ProtocolConstants.PATH_TEST_VIBRATION -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                if (jsonStr.isNotBlank()) {
                    store.setPreferences(AlertPreferences.fromJson(jsonStr))
                }
                val intent = Intent(this, AlertAlarmService::class.java).apply {
                    action = AlertAlarmService.ACTION_START_TEST_VIBRATION
                }
                startForegroundService(intent)
            }

            ProtocolConstants.PATH_STOP_TEST_VIBRATION -> {
                AlertAlarmService.stopTestVibrationFromWatch(applicationContext, notifyPhone = false)
            }

            ProtocolConstants.PATH_SYNC_STATUS -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                updatePassiveStatusFromJson(jsonStr)
            }
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        AlertAlarmService.initPersistedState(applicationContext)
        val store = WearStateStore.getInstance(applicationContext)

        for (dataEvent in dataEvents) {
            if (dataEvent.type != DataEvent.TYPE_CHANGED) continue
            val path = dataEvent.dataItem.uri.path ?: continue
            val dataMap = DataMapItem.fromDataItem(dataEvent.dataItem).dataMap

            when (path) {
                ProtocolConstants.PATH_DATA_ALERT -> {
                    val jsonStr = dataMap.getString(KEY_ALERT_JSON) ?: continue
                    val actionType = dataMap.getString(KEY_ACTION_TYPE) ?: ACTION_TYPE_STATUS
                    val updatedAt = dataMap.getLong(KEY_UPDATED_AT, 0L)
                    Log.d(TAG, "onDataChanged alert fallback: actionType=$actionType, updatedAt=$updatedAt")

                    val isFreshTrigger = actionType == ACTION_TYPE_TRIGGER &&
                        (System.currentTimeMillis() - updatedAt) <= MAX_DATA_TRIGGER_AGE_MS
                    if (isFreshTrigger) {
                        processTriggerPayload(jsonStr, checkFreshTimestampMs = updatedAt)
                    } else {
                        updatePassiveStatusFromJson(jsonStr)
                    }
                }
                ProtocolConstants.PATH_DATA_STATE -> {
                    dataMap.getString(KEY_PREFERENCES_JSON)?.let {
                        store.setPreferences(AlertPreferences.fromJson(it))
                    }
                    dataMap.getString(KEY_LANGUAGE_CODE)?.let {
                        store.setLanguage(AppLanguage.fromCode(it))
                    }
                    dataMap.getString(KEY_SERVER_STATUS_JSON)?.let {
                        store.setServerStatus(WearServerStatus.fromJson(it))
                    }
                }
            }
        }
    }

    private fun processTriggerPayload(jsonStr: String, checkFreshTimestampMs: Long?) {
        try {
            val event = AlertEvent.fromJson(jsonStr)
            if (AlertTransitionPolicy.isIgnoredAlarmType(event.alarmType) ||
                event.threatType == ThreatType.INFO
            ) {
                return
            }

            if (isEventAlreadyHandled(event.id)) {
                Log.d(TAG, "Skipping duplicate alert delivery for eventId=${event.id}")
                return
            }
            markEventHandled(event.id)

            val store = WearStateStore.getInstance(applicationContext)
            if (!store.preferences.value.watchShowAlerts) {
                Log.i(TAG, "watchShowAlerts disabled; updating passive status only")
                AlertAlarmService.updatePassiveStatus(applicationContext, event)
                return
            }

            val isOnWrist = runBlocking {
                WearOffBodyDetector(applicationContext).isWatchOnWrist()
            }
            if (!isOnWrist) {
                Log.i(TAG, "Watch is off-wrist; suppressing alert notification & vibration for ${event.title}")
                AlertAlarmService.updatePassiveStatus(applicationContext, event)
                AlertAlarmService.syncLiveUpdateNotification(applicationContext, event)
                AlertHistoryManager.getInstance(applicationContext).addAlert(event)
                return
            }

            Log.i(
                TAG,
                "Received alert event (${if (checkFreshTimestampMs != null) "DataClient" else "MessageClient"}): " +
                    "${event.title} [Danger: ${event.dangerLevel}]"
            )

            val intent = Intent(this, AlertAlarmService::class.java).apply {
                putExtra(AlertAlarmService.EXTRA_ALERT_JSON, jsonStr)
                action = if (event.threatType == ThreatType.ALL_CLEAR || !event.isActive) {
                    AlertAlarmService.ACTION_ALL_CLEAR
                } else {
                    AlertAlarmService.ACTION_START_ALERT
                }
            }
            startForegroundService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse AlertEvent from trigger payload: $jsonStr", e)
        }
    }

    private fun updatePassiveStatusFromJson(jsonStr: String) {
        try {
            val event = AlertEvent.fromJson(jsonStr)
            if (AlertTransitionPolicy.isIgnoredAlarmType(event.alarmType) ||
                event.threatType == ThreatType.INFO
            ) {
                return
            }
            markEventHandled(event.id)
            AlertAlarmService.initPersistedState(applicationContext)
            val store = WearStateStore.getInstance(applicationContext)
            store.setPhoneConfigured(true)
            AlertAlarmService.updatePassiveStatus(applicationContext, event)
            if (!event.isActive || store.preferences.value.watchShowAlerts) {
                AlertAlarmService.syncLiveUpdateNotification(applicationContext, event)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse passive alert status: $jsonStr", e)
        }
    }

    private fun isEventAlreadyHandled(eventId: String): Boolean {
        if (eventId.isBlank()) return false
        val prefs = getSharedPreferences(DELIVERY_PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LAST_EVENT_ID, null) == eventId
    }

    private fun markEventHandled(eventId: String) {
        if (eventId.isBlank()) return
        val prefs = getSharedPreferences(DELIVERY_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_EVENT_ID, eventId).apply()
    }

    companion object {
        private const val TAG = "WearAlertListenerService"
        private const val DELIVERY_PREFS = "wear_delivery_prefs"
        private const val KEY_LAST_EVENT_ID = "last_handled_event_id"
        private const val KEY_ALERT_JSON = "alert_json"
        private const val KEY_ACTION_TYPE = "action_type"
        private const val KEY_UPDATED_AT = "updated_at"
        private const val KEY_PREFERENCES_JSON = "preferences_json"
        private const val KEY_LANGUAGE_CODE = "language_code"
        private const val KEY_SERVER_STATUS_JSON = "server_status_json"
        private const val ACTION_TYPE_TRIGGER = "trigger"
        private const val ACTION_TYPE_STATUS = "status"
        private const val MAX_DATA_TRIGGER_AGE_MS = 180_000L
    }
}
