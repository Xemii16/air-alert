package ua.alert.phone.service

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.phone.network.BackendClient
import ua.alert.shared.ProtocolConstants

class PhoneWearListenerService : WearableListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)

        when (messageEvent.path) {
            ProtocolConstants.PATH_DISMISS_ALERT -> {
                val syncDismiss = AppPreferencesRepository
                    .getInstance(applicationContext)
                    .preferences
                    .value
                    .watchSyncDismiss
                if (syncDismiss) {
                    Log.d(TAG, "Received dismiss acknowledgement from watch; stopping phone vibration & notification.")
                    PhoneAlertAlarmService.stopFromWatchDismiss(applicationContext)
                } else {
                    Log.d(TAG, "Received dismiss from watch, but watchSyncDismiss is disabled.")
                }
            }
            ProtocolConstants.PATH_STOP_TEST_VIBRATION -> {
                Log.d(TAG, "Received stop test vibration acknowledgement from watch.")
                setWatchTestingVibration(false)
            }
            ProtocolConstants.PATH_REQUEST_REFRESH -> {
                Log.d(TAG, "Received status refresh request from watch.")
                serviceScope.launch {
                    val client = BackendClient.getInstance(applicationContext)
                    client.fetchCurrentAlertStatus(forceRefresh = true)
                    AirAlertFirebaseMessagingService.initPersistedState(applicationContext)
                    AirAlertFirebaseMessagingService.currentAlertState.value?.let { current ->
                        PhoneWearMessageSender(applicationContext).syncAlertStatus(current)
                    }
                }
            }
            else -> {
                Log.d(TAG, "Received message from watch: ${messageEvent.path}")
            }
        }
    }

    companion object {
        private const val TAG = "PhoneWearListener"

        private val _isWatchTestingVibration = MutableStateFlow(false)
        val isWatchTestingVibration: StateFlow<Boolean> = _isWatchTestingVibration.asStateFlow()

        fun setWatchTestingVibration(testing: Boolean) {
            _isWatchTestingVibration.value = testing
        }
    }
}
