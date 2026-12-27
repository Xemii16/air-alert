package ua.alert.phone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ua.alert.phone.data.AppPreferencesRepository

class PhoneAlertDismissReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DISMISS_ALERT) return

        val appContext = context.applicationContext
        Log.i(TAG, "Phone alert notification dismissed; stopping phone vibration")
        PhoneAlertAlarmService.stopFromPhoneDismiss(appContext)

        val syncDismiss = AppPreferencesRepository.getInstance(appContext).preferences.value.watchSyncDismiss
        if (!syncDismiss) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(4_000L) {
                    PhoneWearMessageSender(appContext).sendStopAlert()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to forward alert dismiss stop signal to watch", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "PhoneAlertDismissRx"
        const val ACTION_DISMISS_ALERT = "ua.alert.phone.ACTION_DISMISS_ALERT"
    }
}
