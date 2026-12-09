package ua.alert.phone.service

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ua.alert.phone.audio.PhoneAlertVibrator
import ua.alert.phone.ui.MainActivity
import ua.alert.shared.AlertEvent
import ua.alert.shared.DangerLevel
import ua.alert.shared.ThreatType

class PhoneAlertAlarmService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var vibrator: PhoneAlertVibrator
    private var autoDismissJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        vibrator = PhoneAlertVibrator(this)
        ensureNotificationChannel(this)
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
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                val event = if (eventJson != null) {
                    AlertEvent.fromJson(eventJson)
                } else {
                    AlertEvent(
                        threatType = ThreatType.ALL_CLEAR,
                        dangerLevel = DangerLevel.GREEN,
                        region = "Україна",
                        title = "Відбій тривоги",
                        isActive = false
                    )
                }
                handleAllClear(event)
            }
            ACTION_UPDATE_NOTIFICATION -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                if (eventJson != null && instance != null) {
                    val event = AlertEvent.fromJson(eventJson)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, event))
                }
            }
            ACTION_STOP_ALARM -> {
                handleStopAlarm()
            }
        }

        return START_NOT_STICKY
    }

    private fun handleStartAlert(event: AlertEvent) {
        Log.i(TAG, "Starting phone alert vibration & notification [Danger: ${event.dangerLevel}, region=${event.region}]")
        autoDismissJob?.cancel()
        _isVibrating.value = true

        startForegroundWithSpecialUse(buildAlarmNotification(this, event))
        vibrator.startRepeatingAlarm()
    }

    private fun handleAllClear(event: AlertEvent) {
        Log.i(TAG, "Handling phone All Clear: ${event.region}")
        autoDismissJob?.cancel()
        _isVibrating.value = false

        vibrator.stop()
        vibrator.playAllClearPulse()
        startForegroundWithSpecialUse(buildAllClearNotification(this, event))

        autoDismissJob = serviceScope.launch {
            delay(15_000L)
            dismissForegroundAndNotification()
            stopSelf()
        }
    }

    private fun handleStopAlarm() {
        Log.i(TAG, "Stopping phone alert vibration and cancelling notification")
        autoDismissJob?.cancel()
        _isVibrating.value = false
        vibrator.stop()
        dismissForegroundAndNotification()
        stopSelf()
    }

    private fun dismissForegroundAndNotification() {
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

    override fun onTaskRemoved(rootIntent: Intent?) {
        _isVibrating.value = false
        autoDismissJob?.cancel()
        vibrator.stop()
        dismissForegroundAndNotification()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        _isVibrating.value = false
        autoDismissJob?.cancel()
        vibrator.stop()
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "PhoneAlertAlarmService"
        const val CHANNEL_ID = "air_alert_phone_alarm_channel_v1"
        const val NOTIFICATION_ID = 2001

        const val ACTION_START_ALERT = "ua.alert.phone.START_ALERT"
        const val ACTION_ALL_CLEAR = "ua.alert.phone.ALL_CLEAR"
        const val ACTION_UPDATE_NOTIFICATION = "ua.alert.phone.UPDATE_NOTIFICATION"
        const val ACTION_STOP_ALARM = "ua.alert.phone.STOP_ALARM"

        const val EXTRA_ALERT_JSON = "extra_alert_json"

        @Volatile
        var instance: PhoneAlertAlarmService? = null
            private set

        private val _isVibrating = MutableStateFlow(false)
        val isVibrating: StateFlow<Boolean> = _isVibrating.asStateFlow()

        fun startAlert(context: Context, event: AlertEvent) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                action = ACTION_START_ALERT
                putExtra(EXTRA_ALERT_JSON, event.toJson())
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service start blocked; posting notification & fallback vibrate: ${e.message}")
                ensureNotificationChannel(appContext)
                _isVibrating.value = true
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildAlarmNotification(appContext, event))
                PhoneAlertVibrator(appContext).startRepeatingAlarm()
            }
        }

        fun showAllClear(context: Context, event: AlertEvent) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                action = ACTION_ALL_CLEAR
                putExtra(EXTRA_ALERT_JSON, event.toJson())
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service all-clear start blocked; using fallback: ${e.message}")
                ensureNotificationChannel(appContext)
                _isVibrating.value = false
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildAllClearNotification(appContext, event))
                PhoneAlertVibrator(appContext).playAllClearPulse()
            }
        }

        fun updateActiveNotificationIfRunning(context: Context, event: AlertEvent) {
            if (instance == null) return
            val appContext = context.applicationContext
            val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                action = ACTION_UPDATE_NOTIFICATION
                putExtra(EXTRA_ALERT_JSON, event.toJson())
            }
            try {
                appContext.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Could not update phone alert notification: ${e.message}")
            }
        }

        fun stopFromPhoneDismiss(context: Context) {
            stopLocally(context)
        }

        fun stopFromWatchDismiss(context: Context) {
            stopLocally(context)
        }

        private fun stopLocally(context: Context) {
            val appContext = context.applicationContext
            _isVibrating.value = false
            PhoneAlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            if (instance != null) {
                val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                    action = ACTION_STOP_ALARM
                }
                try {
                    appContext.startService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver STOP_ALARM to PhoneAlertAlarmService: ${e.message}")
                }
            }
        }

        private fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Air Alert Phone Alarms",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "High-priority phone vibration alerts for air raid notifications"
                    setBypassDnd(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            }
        }

        private fun buildAlarmNotification(context: Context, event: AlertEvent): Notification {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                100,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val dismissIntent = Intent(context, PhoneAlertDismissReceiver::class.java).apply {
                action = PhoneAlertDismissReceiver.ACTION_DISMISS_ALERT
            }
            val dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                101,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val levelTitle = when (event.dangerLevel) {
                DangerLevel.YELLOW -> "Жовтий рівень"
                DangerLevel.RED -> "Червоний рівень"
                DangerLevel.GREEN -> event.title
            }
            val reasons = event.displayReasons()
            val contentSummary = if (reasons.isNotEmpty()) {
                "${event.region} • ${reasons.joinToString(", ")}"
            } else {
                event.region
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(levelTitle)
                .setContentText(contentSummary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentSummary))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentPendingIntent)
                .setLocalOnly(true)
                .setOngoing(false)
                .setSilent(true)
                .setDeleteIntent(dismissPendingIntent)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Скинути", dismissPendingIntent)
                .build()
        }

        private fun buildAllClearNotification(context: Context, event: AlertEvent): Notification {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                102,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val dismissIntent = Intent(context, PhoneAlertDismissReceiver::class.java).apply {
                action = PhoneAlertDismissReceiver.ACTION_DISMISS_ALERT
            }
            val dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                103,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Відбій тривоги")
                .setContentText(event.region)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentPendingIntent)
                .setLocalOnly(true)
                .setAutoCancel(true)
                .setSilent(true)
                .setDeleteIntent(dismissPendingIntent)
                .build()
        }
    }
}
