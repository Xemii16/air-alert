package ua.alert.wear.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import ua.alert.shared.AlertEvent
import ua.alert.shared.DangerLevel
import ua.alert.shared.ProtocolConstants
import ua.alert.shared.ThreatType
import ua.alert.wear.R
import ua.alert.wear.audio.AlertVibrator
import ua.alert.wear.data.AlertHistoryManager
import ua.alert.wear.data.WearStateStore
import ua.alert.wear.i18n.WearLocaleHelper
import ua.alert.wear.i18n.wearThreatTitle
import ua.alert.wear.sensor.WearOffBodyDetector
import ua.alert.wear.ui.FullScreenAlertActivity

class AlertAlarmService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var vibrator: AlertVibrator
    private lateinit var historyManager: AlertHistoryManager
    private lateinit var offBodyDetector: WearOffBodyDetector
    private lateinit var stateStore: WearStateStore

    private var wakeLock: PowerManager.WakeLock? = null
    private var autoDismissJob: Job? = null
    private var vibrationStopJob: Job? = null
    private var offBodyObserverHandle: AutoCloseable? = null
    @Volatile
    private var isSendingSyncToPhone: Boolean = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        vibrator = AlertVibrator(this)
        historyManager = AlertHistoryManager.getInstance(this)
        offBodyDetector = WearOffBodyDetector(this)
        stateStore = WearStateStore.getInstance(this)
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START_ALERT -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                if (eventJson != null) {
                    val event = AlertEvent.fromJson(eventJson)
                    handleStartAlert(event)
                }
            }
            ACTION_ALL_CLEAR -> {
                val localized = WearLocaleHelper.wrapContext(this)
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                val event = if (eventJson != null) {
                    AlertEvent.fromJson(eventJson)
                } else {
                    AlertEvent(
                        threatType = ThreatType.ALL_CLEAR,
                        dangerLevel = DangerLevel.GREEN,
                        region = _activeAlert.value?.region.orEmpty(),
                        title = localized.getString(R.string.wear_all_clear_title),
                        isActive = false
                    )
                }
                handleAllClear(event)
            }
            ACTION_START_TEST_VIBRATION -> {
                handleStartTestVibration()
            }
            ACTION_STOP_TEST_VIBRATION -> {
                val notifyPhone = intent.getBooleanExtra(EXTRA_NOTIFY_PHONE, false)
                handleStopTestVibration(notifyPhone)
            }
            ACTION_DISMISS_FROM_USER -> {
                handleUserDismiss()
            }
            ACTION_STOP_FROM_PHONE -> {
                handleStopFromPhone()
            }
        }

        return START_NOT_STICKY
    }

    private fun handleStartAlert(event: AlertEvent) {
        val prefs = stateStore.preferences.value
        Log.i(TAG, "Starting active alert: ${event.title} [Danger=${event.dangerLevel}, intensity=${prefs.vibrationIntensity}, duration=${prefs.vibrationDuration}]")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        stateStore.setTestingVibration(false)
        _activeAlert.value = event
        _isRinging.value = true

        historyManager.addAlert(event)
        acquireWakeLock()

        vibrator.startRepeatingAlarm(
            intensity = prefs.vibrationIntensity,
            bypassDnd = prefs.bypassDnd
        )
        val durationSec = prefs.vibrationDuration.seconds
        if (durationSec > 0) {
            vibrationStopJob = serviceScope.launch {
                delay(durationSec * 1000L)
                vibrator.stop()
                _isRinging.value = false
            }
        }

        createNotificationChannels()
        startForegroundWithSpecialUse(buildAlarmNotification(event, prefs.bypassDnd))
        startOffBodyObservation()

        launchFullScreenActivity(eventJson = event.toJson(), isTestVibration = false)
    }

    private fun handleAllClear(event: AlertEvent) {
        val prefs = stateStore.preferences.value
        Log.i(TAG, "Handling All Clear: ${event.title}")
        vibrationStopJob?.cancel()
        stateStore.setTestingVibration(false)
        _activeAlert.value = event
        _isRinging.value = false

        historyManager.addAlert(event)
        acquireWakeLock()

        vibrator.stop()
        vibrator.playAllClearPulse(
            intensity = prefs.vibrationIntensity,
            bypassDnd = prefs.bypassDnd
        )

        createNotificationChannels()
        startForegroundWithSpecialUse(buildAllClearNotification(event, prefs.bypassDnd))
        startOffBodyObservation()

        launchFullScreenActivity(eventJson = event.toJson(), isTestVibration = false)

        autoDismissJob?.cancel()
        autoDismissJob = serviceScope.launch {
            delay(15_000L)
            dismissForegroundAndNotification()
            _closeFullScreenSignal.tryEmit(Unit)
            stopSelf()
        }
    }

    private fun handleStartTestVibration() {
        val prefs = stateStore.preferences.value
        Log.i(TAG, "Starting watch test vibration (intensity=${prefs.vibrationIntensity})")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        _isRinging.value = false
        stateStore.setTestingVibration(true)
        acquireWakeLock()

        vibrator.startTestVibration(prefs.vibrationIntensity)
        createNotificationChannels()
        startForegroundWithSpecialUse(buildTestVibrationNotification())
        launchFullScreenActivity(eventJson = null, isTestVibration = true)
    }

    private fun handleStopTestVibration(notifyPhone: Boolean) {
        Log.i(TAG, "Stopping watch test vibration (notifyPhone=$notifyPhone)")
        stateStore.setTestingVibration(false)
        vibrator.stop()
        dismissForegroundAndNotification()
        _closeFullScreenSignal.tryEmit(Unit)

        if (notifyPhone) {
            isSendingSyncToPhone = true
            serviceScope.launch {
                try {
                    sendMessageToPhone(ProtocolConstants.PATH_STOP_TEST_VIBRATION)
                } finally {
                    isSendingSyncToPhone = false
                    stopSelf()
                }
            }
        } else {
            stopSelf()
        }
    }

    private fun launchFullScreenActivity(eventJson: String?, isTestVibration: Boolean) {
        try {
            val activityIntent = Intent(this, FullScreenAlertActivity::class.java).apply {
                if (eventJson != null) putExtra(EXTRA_ALERT_JSON, eventJson)
                putExtra(EXTRA_TEST_VIBRATION, isTestVibration)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(activityIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Direct activity launch blocked (relying on fullScreenIntent): ${e.message}")
        }
    }

    private fun dismissForegroundAndNotification() {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    private fun startForegroundWithSpecialUse(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun handleUserDismiss() {
        val syncDismiss = stateStore.preferences.value.watchSyncDismiss
        Log.i(TAG, "User discarded alert from watch UI (syncDismiss=$syncDismiss)")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        _isRinging.value = false
        stateStore.setTestingVibration(false)
        vibrator.stop()
        stopOffBodyObservation()
        dismissForegroundAndNotification()
        _closeFullScreenSignal.tryEmit(Unit)

        if (syncDismiss) {
            isSendingSyncToPhone = true
            serviceScope.launch {
                try {
                    sendMessageToPhone(ProtocolConstants.PATH_DISMISS_ALERT)
                } finally {
                    isSendingSyncToPhone = false
                    stopSelf()
                }
            }
        } else {
            stopSelf()
        }
    }

    private suspend fun sendMessageToPhone(path: String) {
        try {
            withTimeoutOrNull(2_000L) {
                val nodeClient = Wearable.getNodeClient(applicationContext)
                val messageClient = Wearable.getMessageClient(applicationContext)
                val nodes = nodeClient.connectedNodes.await()
                for (node in nodes) {
                    messageClient.sendMessage(node.id, path, ByteArray(0)).await()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send $path to phone", e)
        }
    }

    private fun handleStopFromPhone() {
        Log.i(TAG, "Stop command received from phone companion")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        _isRinging.value = false
        stateStore.setTestingVibration(false)
        vibrator.stop()
        stopOffBodyObservation()
        dismissForegroundAndNotification()
        _closeFullScreenSignal.tryEmit(Unit)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            wakeLock = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "AirAlertWear:ScreenWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(10 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing wake lock", e)
        }
        wakeLock = null
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val localized = WearLocaleHelper.wrapContext(this)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val alarmChannel = NotificationChannel(
                CHANNEL_ID_ALARM,
                localized.getString(R.string.wear_channel_alarm_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = localized.getString(R.string.wear_channel_alarm_desc)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(true)
            }

            val normalChannel = NotificationChannel(
                CHANNEL_ID_NORMAL,
                localized.getString(R.string.wear_channel_normal_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = localized.getString(R.string.wear_channel_normal_desc)
                setBypassDnd(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(true)
            }

            nm.createNotificationChannel(alarmChannel)
            nm.createNotificationChannel(normalChannel)
        }
    }

    private fun buildAlarmNotification(event: AlertEvent, bypassDnd: Boolean): Notification {
        val localized = WearLocaleHelper.wrapContext(this)
        val channelId = if (bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

        val fullScreenIntent = Intent(this, FullScreenAlertActivity::class.java).apply {
            putExtra(EXTRA_ALERT_JSON, event.toJson())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(this, AlertAlarmService::class.java).apply {
            action = ACTION_DISMISS_FROM_USER
        }
        val dismissPendingIntent = PendingIntent.getService(
            this,
            1,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val levelTitle = wearThreatTitle(localized, event)
        val reasons = event.displayReasons()
        val contentSummary = if (reasons.isNotEmpty()) {
            "${event.region} • ${reasons.joinToString(", ")}"
        } else {
            event.region
        }

        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(levelTitle)
            .setContentText(contentSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentSummary))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pendingIntent, true)
            .setOngoing(true)
            .setDeleteIntent(dismissPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                localized.getString(R.string.wear_action_close),
                dismissPendingIntent
            )
            .build()
    }

    private fun buildAllClearNotification(event: AlertEvent, bypassDnd: Boolean): Notification {
        val localized = WearLocaleHelper.wrapContext(this)
        val channelId = if (bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

        val fullScreenIntent = Intent(this, FullScreenAlertActivity::class.java).apply {
            putExtra(EXTRA_ALERT_JSON, event.toJson())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            2,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(this, AlertAlarmService::class.java).apply {
            action = ACTION_DISMISS_FROM_USER
        }
        val dismissPendingIntent = PendingIntent.getService(
            this,
            3,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(localized.getString(R.string.wear_all_clear_title))
            .setContentText(event.region)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pendingIntent, true)
            .setAutoCancel(true)
            .setDeleteIntent(dismissPendingIntent)
            .build()
    }

    private fun buildTestVibrationNotification(): Notification {
        val localized = WearLocaleHelper.wrapContext(this)
        val fullScreenIntent = Intent(this, FullScreenAlertActivity::class.java).apply {
            putExtra(EXTRA_TEST_VIBRATION, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            4,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, AlertAlarmService::class.java).apply {
            action = ACTION_STOP_TEST_VIBRATION
            putExtra(EXTRA_NOTIFY_PHONE, true)
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            5,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID_ALARM)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(localized.getString(R.string.wear_test_vibration_title))
            .setContentText(localized.getString(R.string.wear_test_vibration_subtitle))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pendingIntent, true)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                localized.getString(R.string.wear_action_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun startOffBodyObservation() {
        stopOffBodyObservation()
        offBodyObserverHandle = offBodyDetector.observeWhileActive { isOnWrist ->
            if (!isOnWrist) {
                Log.i(TAG, "Watch removed from wrist during active alert; stopping vibration")
                autoDismissJob?.cancel()
                vibrationStopJob?.cancel()
                _isRinging.value = false
                vibrator.stop()
                dismissForegroundAndNotification()
                _closeFullScreenSignal.tryEmit(Unit)
                stopOffBodyObservation()
                stopSelf()
            }
        }
    }

    private fun stopOffBodyObservation() {
        try {
            offBodyObserverHandle?.close()
        } catch (_: Exception) {
        }
        offBodyObserverHandle = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        _isRinging.value = false
        stateStore.setTestingVibration(false)
        vibrator.stop()
        stopOffBodyObservation()
        dismissForegroundAndNotification()
        if (!isSendingSyncToPhone) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        vibrator.stop()
        stopOffBodyObservation()
        releaseWakeLock()
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "AlertAlarmService"
        const val CHANNEL_ID_ALARM = "air_alert_alarm_channel_v2"
        const val CHANNEL_ID_NORMAL = "air_alert_normal_channel_v2"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_ALERT = "ua.alert.wear.START_ALERT"
        const val ACTION_ALL_CLEAR = "ua.alert.wear.ALL_CLEAR"
        const val ACTION_START_TEST_VIBRATION = "ua.alert.wear.START_TEST_VIBRATION"
        const val ACTION_STOP_TEST_VIBRATION = "ua.alert.wear.STOP_TEST_VIBRATION"
        const val ACTION_DISMISS_FROM_USER = "ua.alert.wear.DISMISS_USER"
        const val ACTION_STOP_FROM_PHONE = "ua.alert.wear.STOP_PHONE"

        const val EXTRA_ALERT_JSON = "extra_alert_json"
        const val EXTRA_TEST_VIBRATION = "extra_test_vibration"
        const val EXTRA_NOTIFY_PHONE = "extra_notify_phone"

        @Volatile
        var instance: AlertAlarmService? = null
            private set

        private val _activeAlert = MutableStateFlow<AlertEvent?>(null)
        val activeAlert: StateFlow<AlertEvent?> = _activeAlert.asStateFlow()

        private val _isRinging = MutableStateFlow(false)
        val isRinging: StateFlow<Boolean> = _isRinging.asStateFlow()

        private val _closeFullScreenSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val closeFullScreenSignal: SharedFlow<Unit> = _closeFullScreenSignal.asSharedFlow()

        fun updatePassiveStatus(event: AlertEvent) {
            if (event.threatType == ThreatType.INFO) return
            _activeAlert.value = event
        }

        fun clearPassiveStatus() {
            _activeAlert.value = null
        }

        fun stopRingingFromWatch(context: Context) {
            val appContext = context.applicationContext
            _isRinging.value = false
            AlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            _closeFullScreenSignal.tryEmit(Unit)
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_DISMISS_FROM_USER
                }
                appContext.startService(intent)
            }
        }

        fun dismissNotificationFromWatch(context: Context) {
            stopRingingFromWatch(context)
        }

        fun stopTestVibrationFromWatch(context: Context, notifyPhone: Boolean = true) {
            val appContext = context.applicationContext
            WearStateStore.getInstance(appContext).setTestingVibration(false)
            AlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            _closeFullScreenSignal.tryEmit(Unit)
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_STOP_TEST_VIBRATION
                    putExtra(EXTRA_NOTIFY_PHONE, notifyPhone)
                }
                appContext.startService(intent)
            } else if (notifyPhone) {
                // Best effort direct message if service wasn't alive
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val nodes = Wearable.getNodeClient(appContext).connectedNodes.await()
                        val msgClient = Wearable.getMessageClient(appContext)
                        for (node in nodes) {
                            msgClient.sendMessage(node.id, ProtocolConstants.PATH_STOP_TEST_VIBRATION, ByteArray(0)).await()
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }

        fun stopFromPhone(context: Context) {
            val appContext = context.applicationContext
            val shouldCloseUi = _isRinging.value || instance != null || FullScreenAlertActivity.isActive
            _isRinging.value = false
            WearStateStore.getInstance(appContext).setTestingVibration(false)
            AlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            if (shouldCloseUi) {
                _closeFullScreenSignal.tryEmit(Unit)
            }
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_STOP_FROM_PHONE
                }
                try {
                    appContext.startService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver ACTION_STOP_FROM_PHONE to service: ${e.message}")
                }
            }
        }
    }
}
