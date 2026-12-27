package ua.alert.wear.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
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
            ACTION_UPDATE_NOTIFICATION -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                if (eventJson != null) {
                    val event = AlertEvent.fromJson(eventJson)
                    _activeAlert.value = event
                    stateStore.setCurrentAlert(event)
                    val prefs = stateStore.preferences.value
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(
                        NOTIFICATION_ID,
                        buildAlarmNotification(this, event, prefs.bypassDnd, showStopAction = _isRinging.value)
                    )
                }
            }
            ACTION_CANCEL_ALL -> {
                handleCancelAll()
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
        stateStore.setCurrentAlert(event)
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
                val active = _activeAlert.value
                if (active != null && active.isActive) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildAlarmNotification(this@AlertAlarmService, active, prefs.bypassDnd, showStopAction = false))
                    detachForegroundAndStop()
                }
            }
        }

        createNotificationChannels()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
        startForegroundWithSpecialUse(
            buildAlarmNotification(this, event, prefs.bypassDnd, showStopAction = true)
        )
        startOffBodyObservation()

        launchFullScreenActivity(eventJson = event.toJson(), isTestVibration = false)
    }

    private fun handleAllClear(event: AlertEvent) {
        val prefs = stateStore.preferences.value
        Log.i(TAG, "Handling All Clear: ${event.title}")
        vibrationStopJob?.cancel()
        stateStore.setTestingVibration(false)
        _activeAlert.value = event
        stateStore.setCurrentAlert(event)
        _isRinging.value = false

        historyManager.addAlert(event)
        acquireWakeLock()

        vibrator.stop()
        vibrator.playAllClearPulse(
            intensity = prefs.vibrationIntensity,
            bypassDnd = prefs.bypassDnd
        )

        createNotificationChannels()
        clearAlertStartTimestamp(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        stopForeground(STOP_FOREGROUND_REMOVE)
        nm.cancel(NOTIFICATION_ID)
        nm.notify(ALL_CLEAR_NOTIFICATION_ID, buildAllClearNotification(this, event, prefs.bypassDnd))
        startOffBodyObservation()

        launchFullScreenActivity(eventJson = event.toJson(), isTestVibration = false)

        autoDismissJob?.cancel()
        autoDismissJob = serviceScope.launch {
            delay(15_000L)
            releaseWakeLock()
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

    private fun detachForegroundAndStop() {
        releaseWakeLock()
        stopOffBodyObservation()
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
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
        _closeFullScreenSignal.tryEmit(Unit)
        val active = _activeAlert.value
        val shouldKeepLiveUpdate = active != null && active.isActive && stateStore.preferences.value.watchShowAlerts
        if (shouldKeepLiveUpdate) {
            val prefs = stateStore.preferences.value
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, active, prefs.bypassDnd, showStopAction = false))
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            dismissForegroundAndNotification()
        }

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
        _closeFullScreenSignal.tryEmit(Unit)
        val active = _activeAlert.value
        val shouldKeepLiveUpdate = active != null && active.isActive && stateStore.preferences.value.watchShowAlerts
        if (shouldKeepLiveUpdate) {
            val prefs = stateStore.preferences.value
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, active, prefs.bypassDnd, showStopAction = false))
            detachForegroundAndStop()
        } else {
            dismissForegroundAndNotification()
            stopSelf()
        }
    }

    private fun handleCancelAll() {
        Log.i(TAG, "Cancelling watch vibration and all alert notifications")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        _isRinging.value = false
        stateStore.setTestingVibration(false)
        vibrator.stop()
        stopOffBodyObservation()
        clearAlertStartTimestamp(this)
        dismissForegroundAndNotification()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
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
        ensureNotificationChannels(this)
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
                _closeFullScreenSignal.tryEmit(Unit)
                stopOffBodyObservation()
                val active = _activeAlert.value
                val shouldKeepLiveUpdate = active != null && active.isActive && stateStore.preferences.value.watchShowAlerts
                if (shouldKeepLiveUpdate) {
                    val prefs = stateStore.preferences.value
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, active, prefs.bypassDnd, showStopAction = false))
                    detachForegroundAndStop()
                } else {
                    dismissForegroundAndNotification()
                    stopSelf()
                }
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
        val active = _activeAlert.value
        val shouldKeepLiveUpdate = active != null && active.isActive && stateStore.preferences.value.watchShowAlerts
        if (shouldKeepLiveUpdate) {
            val prefs = stateStore.preferences.value
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, active, prefs.bypassDnd, showStopAction = false))
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            dismissForegroundAndNotification()
        }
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
        const val ALL_CLEAR_NOTIFICATION_ID = 1004
        private const val NOTIF_PREFS_NAME = "wear_alert_notif_prefs"
        private const val KEY_ACTIVE_ALERT_STARTED_AT_MS = "active_alert_started_at_ms"

        const val ACTION_START_ALERT = "ua.alert.wear.START_ALERT"
        const val ACTION_ALL_CLEAR = "ua.alert.wear.ALL_CLEAR"
        const val ACTION_START_TEST_VIBRATION = "ua.alert.wear.START_TEST_VIBRATION"
        const val ACTION_STOP_TEST_VIBRATION = "ua.alert.wear.STOP_TEST_VIBRATION"
        const val ACTION_DISMISS_FROM_USER = "ua.alert.wear.DISMISS_USER"
        const val ACTION_STOP_FROM_PHONE = "ua.alert.wear.STOP_PHONE"
        const val ACTION_UPDATE_NOTIFICATION = "ua.alert.wear.UPDATE_NOTIFICATION"
        const val ACTION_CANCEL_ALL = "ua.alert.wear.CANCEL_ALL"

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

        fun initPersistedState(context: Context) {
            if (_activeAlert.value != null) return
            val stored = WearStateStore.getInstance(context.applicationContext).currentAlert.value
            if (stored != null && _activeAlert.value == null) {
                _activeAlert.value = stored
            }
        }

        fun updatePassiveStatus(context: Context, event: AlertEvent) {
            if (event.threatType == ThreatType.INFO) return
            _activeAlert.value = event
            WearStateStore.getInstance(context.applicationContext).setCurrentAlert(event)
        }

        fun updatePassiveStatus(event: AlertEvent) {
            if (event.threatType == ThreatType.INFO) return
            _activeAlert.value = event
        }

        fun clearPassiveStatus(context: Context) {
            _activeAlert.value = null
            WearStateStore.getInstance(context.applicationContext).setCurrentAlert(null)
        }

        fun clearPassiveStatus() {
            _activeAlert.value = null
        }

        fun syncLiveUpdateNotification(context: Context, event: AlertEvent) {
            val appContext = context.applicationContext
            if (!event.isActive) {
                cancelAlertNotifications(appContext)
                return
            }
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_UPDATE_NOTIFICATION
                    putExtra(EXTRA_ALERT_JSON, event.toJson())
                }
                try {
                    appContext.startService(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "Could not update running AlertAlarmService: ${e.message}")
                }
            }
            val prefs = WearStateStore.getInstance(appContext).preferences.value
            ensureNotificationChannels(appContext)
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
            nm.notify(
                NOTIFICATION_ID,
                buildAlarmNotification(appContext, event, prefs.bypassDnd, showStopAction = _isRinging.value)
            )
        }

        fun cancelAlertNotifications(context: Context) {
            val appContext = context.applicationContext
            val shouldCloseUi = _isRinging.value || instance != null || FullScreenAlertActivity.isActive
            _isRinging.value = false
            clearAlertStartTimestamp(appContext)
            WearStateStore.getInstance(appContext).setTestingVibration(false)
            AlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
            if (shouldCloseUi) {
                _closeFullScreenSignal.tryEmit(Unit)
            }
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_CANCEL_ALL
                }
                try {
                    appContext.startService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver ACTION_CANCEL_ALL to service: ${e.message}")
                }
            }
        }

        fun stopRingingFromWatch(context: Context) {
            val appContext = context.applicationContext
            _isRinging.value = false
            AlertVibrator(appContext).stop()
            _closeFullScreenSignal.tryEmit(Unit)
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_DISMISS_FROM_USER
                }
                appContext.startService(intent)
                return
            }
            val active = _activeAlert.value
            val store = WearStateStore.getInstance(appContext)
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (active != null && active.isActive && store.preferences.value.watchShowAlerts) {
                ensureNotificationChannels(appContext)
                nm.notify(
                    NOTIFICATION_ID,
                    buildAlarmNotification(appContext, active, store.preferences.value.bypassDnd, showStopAction = false)
                )
            } else {
                nm.cancel(NOTIFICATION_ID)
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
            if (shouldCloseUi) {
                _closeFullScreenSignal.tryEmit(Unit)
            }
            if (instance != null) {
                val intent = Intent(appContext, AlertAlarmService::class.java).apply {
                    action = ACTION_STOP_FROM_PHONE
                }
                try {
                    appContext.startService(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver ACTION_STOP_FROM_PHONE to service: ${e.message}")
                }
            }
            val active = _activeAlert.value
            val store = WearStateStore.getInstance(appContext)
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (active != null && active.isActive && store.preferences.value.watchShowAlerts) {
                ensureNotificationChannels(appContext)
                nm.notify(
                    NOTIFICATION_ID,
                    buildAlarmNotification(appContext, active, store.preferences.value.bypassDnd, showStopAction = false)
                )
            } else {
                nm.cancel(NOTIFICATION_ID)
            }
        }

        fun ensureNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val localized = WearLocaleHelper.wrapContext(context)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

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

        private fun notificationSmallIconFor(dangerLevel: DangerLevel): Int = when (dangerLevel) {
            DangerLevel.RED -> R.drawable.ic_notif_rocket_launch
            DangerLevel.YELLOW -> R.drawable.ic_notif_drone
            DangerLevel.GREEN -> R.drawable.ic_notif_shield
        }

        private fun notificationAccentColorFor(dangerLevel: DangerLevel): Int = when (dangerLevel) {
            DangerLevel.RED -> 0xFFB3261E.toInt()
            DangerLevel.YELLOW -> 0xFF795A0C.toInt()
            DangerLevel.GREEN -> 0xFF376A3E.toInt()
        }

        private fun resolveAlertStartTimestampMs(context: Context, event: AlertEvent): Long {
            val prefs = context.applicationContext.getSharedPreferences(NOTIF_PREFS_NAME, Context.MODE_PRIVATE)
            val earliest = event.earliestActiveCreatedAtMs()
            if (earliest != null && earliest > 0L) {
                prefs.edit().putLong(KEY_ACTIVE_ALERT_STARTED_AT_MS, earliest).apply()
                return earliest
            }
            val persisted = prefs.getLong(KEY_ACTIVE_ALERT_STARTED_AT_MS, 0L)
            if (persisted > 0L) {
                return persisted
            }
            val fallback = if (event.timestamp > 0L) event.timestamp else System.currentTimeMillis()
            prefs.edit().putLong(KEY_ACTIVE_ALERT_STARTED_AT_MS, fallback).apply()
            return fallback
        }

        private fun clearAlertStartTimestamp(context: Context) {
            context.applicationContext
                .getSharedPreferences(NOTIF_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_ACTIVE_ALERT_STARTED_AT_MS)
                .apply()
        }

        private fun createAlertLargeIcon(context: Context, dangerLevel: DangerLevel): Bitmap {
            val sizePx = (48f * context.resources.displayMetrics.density).toInt().coerceAtLeast(96)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = notificationAccentColorFor(dangerLevel)
                style = Paint.Style.FILL
            }
            val radius = sizePx / 2f
            canvas.drawCircle(radius, radius, radius, paint)

            val drawable = ContextCompat.getDrawable(context, notificationSmallIconFor(dangerLevel))?.mutate()
            if (drawable != null) {
                drawable.setTint(Color.WHITE)
                val inset = (sizePx * 0.22f).toInt()
                drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
                drawable.draw(canvas)
            }
            return bitmap
        }

        private fun buildAlarmNotification(
            context: Context,
            event: AlertEvent,
            bypassDnd: Boolean,
            showStopAction: Boolean
        ): Notification {
            val localized = WearLocaleHelper.wrapContext(context)
            val channelId = if (bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

            val openIntent = Intent(context, FullScreenAlertActivity::class.java).apply {
                putExtra(EXTRA_ALERT_JSON, event.toJson())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val levelTitle = wearThreatTitle(localized, event)
            val reasons = event.displayReasons()
            val contentSummary = if (reasons.isNotEmpty()) {
                "${event.region} • ${reasons.joinToString(", ")}"
            } else {
                event.region
            }

            val startTimestampMs = resolveAlertStartTimestampMs(context, event)
            val elapsedStartMs = SystemClock.elapsedRealtime() -
                (System.currentTimeMillis() - startTimestampMs).coerceAtLeast(0L)

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(notificationSmallIconFor(event.dangerLevel))
                .setLargeIcon(createAlertLargeIcon(context, event.dangerLevel))
                .setColor(notificationAccentColorFor(event.dangerLevel))
                .setContentTitle(levelTitle)
                .setContentText(contentSummary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentSummary))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(startTimestampMs)
                .setUsesChronometer(true)

            if (Build.VERSION.SDK_INT >= 36) {
                builder.extras.putBoolean("android.requestPromotedOngoing", true)
            }

            if (showStopAction) {
                builder.setFullScreenIntent(pendingIntent, true)
                val dismissIntent = Intent(context, AlertAlarmService::class.java).apply {
                    action = ACTION_DISMISS_FROM_USER
                }
                val dismissPendingIntent = PendingIntent.getService(
                    context,
                    1,
                    dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    0,
                    localized.getString(R.string.wear_action_stop),
                    dismissPendingIntent
                )
            }

            try {
                val ongoingStatus = Status.Builder()
                    .addTemplate("#time#")
                    .addPart("time", Status.StopwatchPart(elapsedStartMs))
                    .build()
                OngoingActivity.Builder(context, NOTIFICATION_ID, builder)
                    .setStaticIcon(notificationSmallIconFor(event.dangerLevel))
                    .setTouchIntent(pendingIntent)
                    .setStatus(ongoingStatus)
                    .build()
                    .apply(context)
            } catch (e: Exception) {
                Log.w(TAG, "Could not attach OngoingActivity metadata: ${e.message}")
            }

            val notification = builder.build()
            notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            return notification
        }

        private fun buildAllClearNotification(
            context: Context,
            event: AlertEvent,
            bypassDnd: Boolean
        ): Notification {
            val localized = WearLocaleHelper.wrapContext(context)
            val channelId = if (bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

            val fullScreenIntent = Intent(context, FullScreenAlertActivity::class.java).apply {
                putExtra(EXTRA_ALERT_JSON, event.toJson())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                2,
                fullScreenIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notif_shield)
                .setLargeIcon(createAlertLargeIcon(context, DangerLevel.GREEN))
                .setColor(notificationAccentColorFor(DangerLevel.GREEN))
                .setContentTitle(localized.getString(R.string.wear_all_clear_title))
                .setContentText(event.region)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(pendingIntent, true)
                .setOngoing(false)
                .setAutoCancel(true)
                .build()
        }
    }
}
