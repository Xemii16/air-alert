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
import ua.alert.shared.AlertTransitionPolicy
import ua.alert.shared.ProtocolConstants
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.ThreatType
import ua.alert.wear.data.AlertHistoryManager
import ua.alert.wear.sensor.WearOffBodyDetector

class WearAlertListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d(TAG, "onMessageReceived: path=${messageEvent.path}")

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
                val prefs = getSharedPreferences("wear_schedule_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("synced_schedule_json", jsonStr).apply()
                Log.d(TAG, "Synced schedule saved locally: $jsonStr")
            }

            ProtocolConstants.PATH_SYNC_REGION -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                val prefs = getSharedPreferences("wear_schedule_prefs", Context.MODE_PRIVATE)
                prefs.edit()
                    .putString("synced_region_json", jsonStr)
                    .putBoolean("is_phone_configured", true)
                    .apply()
                val synced = SelectedRegionConfig.fromJson(jsonStr)
                if (synced.isEmpty) {
                    Log.i(TAG, "Synced region cleared on phone; stopping alarm & clearing watch alert state.")
                    AlertAlarmService.stopFromPhone(applicationContext)
                    AlertAlarmService.clearPassiveStatus()
                }
                Log.d(TAG, "Synced region saved locally: $jsonStr")
            }

            ProtocolConstants.PATH_SYNC_SETUP -> {
                val configured = String(messageEvent.data, Charsets.UTF_8).trim().toBooleanStrictOrNull() ?: false
                val prefs = getSharedPreferences("wear_schedule_prefs", Context.MODE_PRIVATE)
                prefs.edit().putBoolean("is_phone_configured", configured).apply()
                Log.d(TAG, "Synced phone setup state: $configured")
            }

            ProtocolConstants.PATH_SYNC_STATUS -> {
                val jsonStr = String(messageEvent.data, Charsets.UTF_8)
                updatePassiveStatusFromJson(jsonStr)
            }
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        for (dataEvent in dataEvents) {
            if (dataEvent.type != DataEvent.TYPE_CHANGED) continue
            val path = dataEvent.dataItem.uri.path ?: continue
            if (path == ProtocolConstants.PATH_DATA_ALERT) {
                val dataMap = DataMapItem.fromDataItem(dataEvent.dataItem).dataMap
                val jsonStr = dataMap.getString(KEY_ALERT_JSON) ?: continue
                val actionType = dataMap.getString(KEY_ACTION_TYPE) ?: ACTION_TYPE_STATUS
                val updatedAt = dataMap.getLong(KEY_UPDATED_AT, 0L)
                Log.d(TAG, "onDataChanged fallback received: actionType=$actionType, updatedAt=$updatedAt")

                val isFreshTrigger = actionType == ACTION_TYPE_TRIGGER &&
                    (System.currentTimeMillis() - updatedAt) <= MAX_DATA_TRIGGER_AGE_MS
                if (isFreshTrigger) {
                    processTriggerPayload(jsonStr, checkFreshTimestampMs = updatedAt)
                } else {
                    updatePassiveStatusFromJson(jsonStr)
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
                Log.d(TAG, "Skipping duplicate alert delivery for eventId=${event.id} (DataClient/MessageClient dedup)")
                return
            }
            markEventHandled(event.id)

            val isOnWrist = runBlocking {
                WearOffBodyDetector(applicationContext).isWatchOnWrist()
            }
            if (!isOnWrist) {
                Log.i(TAG, "Watch is off-wrist; suppressing alert notification & vibration for ${event.title}")
                AlertAlarmService.updatePassiveStatus(event)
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
            val prefs = getSharedPreferences("wear_schedule_prefs", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("is_phone_configured", true).apply()
            AlertAlarmService.updatePassiveStatus(event)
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
        private const val ACTION_TYPE_TRIGGER = "trigger"
        private const val ACTION_TYPE_STATUS = "status"
        private const val MAX_DATA_TRIGGER_AGE_MS = 180_000L
    }
}
