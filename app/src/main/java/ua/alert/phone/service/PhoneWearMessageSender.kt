package ua.alert.phone.service

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import ua.alert.shared.AlertEvent
import ua.alert.shared.ProtocolConstants
import ua.alert.shared.ScheduleConfig
import ua.alert.shared.SelectedRegionConfig

class PhoneWearMessageSender(private val context: Context) {

    private val messageClient by lazy { Wearable.getMessageClient(context) }
    private val nodeClient by lazy { Wearable.getNodeClient(context) }
    private val dataClient by lazy { Wearable.getDataClient(context) }

    suspend fun getConnectedNodes(): List<Node> = withContext(Dispatchers.IO) {
        try {
            nodeClient.connectedNodes.await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get connected nodes", e)
            emptyList()
        }
    }

    suspend fun sendAlertTrigger(event: AlertEvent): Boolean = withContext(Dispatchers.IO) {
        val dataPublished = publishAlertDataItem(event, ACTION_TRIGGER)
        val payload = event.toJson().toByteArray(Charsets.UTF_8)
        val messageSent = sendMessageWithRetry(
            path = ProtocolConstants.PATH_TRIGGER_ALERT,
            payload = payload,
            retryDelaysMs = longArrayOf(500L, 1_200L),
            label = "alert trigger"
        )
        messageSent || dataPublished
    }

    suspend fun sendStopAlert(): Boolean = withContext(Dispatchers.IO) {
        sendMessageWithRetry(
            path = ProtocolConstants.PATH_STOP_ALERT,
            payload = ByteArray(0),
            retryDelaysMs = longArrayOf(400L),
            label = "stop alert"
        )
    }

    suspend fun syncSchedule(schedule: ScheduleConfig): Boolean = withContext(Dispatchers.IO) {
        val nodes = getConnectedNodes()
        if (nodes.isEmpty()) return@withContext false

        val payload = schedule.toJson().toByteArray(Charsets.UTF_8)
        var anySuccess = false

        for (node in nodes) {
            try {
                messageClient.sendMessage(node.id, ProtocolConstants.PATH_SYNC_SCHEDULE, payload).await()
                Log.d(TAG, "Synced schedule to node: ${node.displayName}")
                anySuccess = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync schedule to node: ${node.id}", e)
            }
        }
        anySuccess
    }

    suspend fun syncSelectedRegion(region: SelectedRegionConfig): Boolean = withContext(Dispatchers.IO) {
        val nodes = getConnectedNodes()
        if (nodes.isEmpty()) return@withContext false

        val payload = region.toJson().toByteArray(Charsets.UTF_8)
        var anySuccess = false

        for (node in nodes) {
            try {
                messageClient.sendMessage(node.id, ProtocolConstants.PATH_SYNC_REGION, payload).await()
                Log.d(TAG, "Synced selected region (${region.activeRegionName}) to node: ${node.displayName}")
                anySuccess = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync region to node: ${node.id}", e)
            }
        }
        anySuccess
    }

    suspend fun syncAlertStatus(event: AlertEvent): Boolean = withContext(Dispatchers.IO) {
        val dataPublished = publishAlertDataItem(event, ACTION_STATUS)
        val nodes = getConnectedNodes()
        if (nodes.isEmpty()) return@withContext dataPublished

        val payload = event.toJson().toByteArray(Charsets.UTF_8)
        var anySuccess = false

        for (node in nodes) {
            try {
                messageClient.sendMessage(node.id, ProtocolConstants.PATH_SYNC_STATUS, payload).await()
                anySuccess = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync alert status to node: ${node.id}", e)
            }
        }
        anySuccess || dataPublished
    }

    suspend fun syncSetupState(isConfigured: Boolean): Boolean = withContext(Dispatchers.IO) {
        val nodes = getConnectedNodes()
        if (nodes.isEmpty()) return@withContext false

        val payload = isConfigured.toString().toByteArray(Charsets.UTF_8)
        var anySuccess = false

        for (node in nodes) {
            try {
                messageClient.sendMessage(node.id, ProtocolConstants.PATH_SYNC_SETUP, payload).await()
                anySuccess = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync setup state to node: ${node.id}", e)
            }
        }
        anySuccess
    }

    private suspend fun sendMessageWithRetry(
        path: String,
        payload: ByteArray,
        retryDelaysMs: LongArray,
        label: String
    ): Boolean {
        val maxAttempts = retryDelaysMs.size + 1
        for (attempt in 1..maxAttempts) {
            val nodes = getConnectedNodes()
            var anySuccess = false
            for (node in nodes) {
                try {
                    messageClient.sendMessage(node.id, path, payload).await()
                    Log.d(TAG, "Sent $label to node: ${node.displayName} (${node.id})")
                    anySuccess = true
                } catch (e: Exception) {
                    Log.w(TAG, "Failed sending $label to node ${node.id} (attempt $attempt/$maxAttempts): ${e.message}")
                }
            }
            if (anySuccess) return true
            if (attempt < maxAttempts) {
                delay(retryDelaysMs[attempt - 1])
            }
        }
        Log.w(TAG, "No connected Wear OS nodes received $label after $maxAttempts attempts")
        return false
    }

    private suspend fun publishAlertDataItem(event: AlertEvent, actionType: String): Boolean {
        return try {
            val putRequest = PutDataMapRequest.create(ProtocolConstants.PATH_DATA_ALERT).apply {
                dataMap.putString(KEY_ALERT_JSON, event.toJson())
                dataMap.putString(KEY_ACTION_TYPE, actionType)
                dataMap.putString(KEY_EVENT_ID, event.id)
                dataMap.putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()

            dataClient.putDataItem(putRequest).await()
            Log.d(TAG, "Published urgent DataItem ($actionType) for event=${event.id}")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to publish DataItem fallback for $actionType: ${e.message}")
            false
        }
    }

    companion object {
        private const val TAG = "PhoneWearMessageSender"
        const val KEY_ALERT_JSON = "alert_json"
        const val KEY_ACTION_TYPE = "action_type"
        const val KEY_EVENT_ID = "event_id"
        const val KEY_UPDATED_AT = "updated_at"
        const val ACTION_TRIGGER = "trigger"
        const val ACTION_STATUS = "status"
    }
}
