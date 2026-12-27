package ua.alert.phone.service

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
import ua.alert.phone.R
import ua.alert.phone.audio.PhoneAlertVibrator
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.phone.i18n.AppLocaleHelper
import ua.alert.phone.i18n.localizedThreatCopy
import ua.alert.phone.ui.MainActivity
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertPreferences
import ua.alert.shared.DangerLevel
import ua.alert.shared.ThreatType
import ua.alert.shared.VibrationDuration

class PhoneAlertAlarmService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var vibrator: PhoneAlertVibrator
    private var autoDismissJob: Job? = null
    private var vibrationStopJob: Job? = null
    private var reminderJob: Job? = null
    private var currentActiveEvent: AlertEvent? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        vibrator = PhoneAlertVibrator(this)
        ensureNotificationChannels(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START_ALERT -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                val silentOnly = intent.getBooleanExtra(EXTRA_SILENT_NOTIFICATION_ONLY, false)
                if (eventJson != null) {
                    val event = AlertEvent.fromJson(eventJson)
                    handleStartAlert(event, silentOnly)
                }
            }
            ACTION_ALL_CLEAR -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                val silentOnly = intent.getBooleanExtra(EXTRA_SILENT_NOTIFICATION_ONLY, false)
                val localized = AppLocaleHelper.wrapContext(this)
                val event = if (eventJson != null) {
                    AlertEvent.fromJson(eventJson)
                } else {
                    AlertEvent(
                        threatType = ThreatType.ALL_CLEAR,
                        dangerLevel = DangerLevel.GREEN,
                        region = "",
                        title = localized.getString(R.string.threat_all_clear_title),
                        isActive = false
                    )
                }
                handleAllClear(event, silentOnly)
            }
            ACTION_UPDATE_NOTIFICATION -> {
                val eventJson = intent.getStringExtra(EXTRA_ALERT_JSON)
                if (eventJson != null && instance != null) {
                    val event = AlertEvent.fromJson(eventJson)
                    currentActiveEvent = event
                    val prefs = AppPreferencesRepository.getInstance(this).preferences.value
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(
                        NOTIFICATION_ID,
                        buildAlarmNotification(this, event, prefs, showStopAction = _isVibrating.value)
                    )
                }
            }
            ACTION_STOP_ALARM -> {
                handleStopAlarm()
            }
            ACTION_CANCEL_ALL -> {
                handleCancelAll()
            }
        }

        return START_NOT_STICKY
    }

    private fun handleStartAlert(event: AlertEvent, silentNotificationOnly: Boolean) {
        val prefs = AppPreferencesRepository.getInstance(this).preferences.value
        Log.i(
            TAG,
            "Starting phone alert [Danger=${event.dangerLevel}, region=${event.region}, " +
                "silentOnly=$silentNotificationOnly, duration=${prefs.vibrationDuration}, " +
                "intensity=${prefs.vibrationIntensity}, bypassDnd=${prefs.bypassDnd}]"
        )
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        currentActiveEvent = event

        ensureNotificationChannels(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
        startForegroundWithSpecialUse(
            buildAlarmNotification(this, event, prefs, showStopAction = !silentNotificationOnly)
        )

        if (silentNotificationOnly) {
            _isVibrating.value = false
            vibrator.stop()
            detachForegroundAndStop()
            return
        }

        playConfiguredVibrationBurst(prefs, event)

        if (prefs.repeatReminderEnabled && prefs.vibrationDuration != VibrationDuration.UNTIL_DISMISSED) {
            reminderJob = serviceScope.launch {
                while (true) {
                    delay(REMINDER_INTERVAL_MS)
                    val latestEvent = currentActiveEvent ?: break
                    if (!latestEvent.isActive) break
                    val latestPrefs = AppPreferencesRepository.getInstance(this@PhoneAlertAlarmService).preferences.value
                    if (!latestPrefs.repeatReminderEnabled) break
                    playConfiguredVibrationBurst(latestPrefs, latestEvent)
                }
            }
        }
    }

    private fun playConfiguredVibrationBurst(prefs: AlertPreferences, event: AlertEvent) {
        vibrationStopJob?.cancel()
        _isVibrating.value = true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, event, prefs, showStopAction = true))
        vibrator.startRepeatingAlarm(
            intensity = prefs.vibrationIntensity,
            bypassDnd = prefs.bypassDnd
        )
        val durationSec = prefs.vibrationDuration.seconds
        if (durationSec > 0) {
            vibrationStopJob = serviceScope.launch {
                delay(durationSec * 1000L)
                vibrator.stop()
                _isVibrating.value = false
                val active = currentActiveEvent
                if (active != null && active.isActive) {
                    val latestPrefs = AppPreferencesRepository.getInstance(this@PhoneAlertAlarmService).preferences.value
                    nm.notify(NOTIFICATION_ID, buildAlarmNotification(this@PhoneAlertAlarmService, active, latestPrefs, showStopAction = false))
                    if (!latestPrefs.repeatReminderEnabled) {
                        detachForegroundAndStop()
                    }
                }
            }
        }
    }

    private fun handleAllClear(event: AlertEvent, silentNotificationOnly: Boolean) {
        val prefs = AppPreferencesRepository.getInstance(this).preferences.value
        Log.i(TAG, "Handling phone All Clear: ${event.region}, silentOnly=$silentNotificationOnly")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        currentActiveEvent = null
        _isVibrating.value = false

        vibrator.stop()
        if (!silentNotificationOnly) {
            vibrator.playAllClearPulse(
                intensity = prefs.vibrationIntensity,
                bypassDnd = prefs.bypassDnd
            )
        }
        ensureNotificationChannels(this)
        clearAlertStartTimestamp(this)
        dismissForegroundAndNotification()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(ALL_CLEAR_NOTIFICATION_ID, buildAllClearNotification(this, event, prefs))
        stopSelf()
    }

    private fun handleStopAlarm() {
        Log.i(TAG, "Stopping phone alert vibration; keeping Live Update if alert is active")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        _isVibrating.value = false
        vibrator.stop()

        AirAlertFirebaseMessagingService.initPersistedState(this)
        val activeEvent = currentActiveEvent ?: AirAlertFirebaseMessagingService.currentAlertState.value
        if (activeEvent != null && activeEvent.isActive) {
            val prefs = AppPreferencesRepository.getInstance(this).preferences.value
            ensureNotificationChannels(this)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, activeEvent, prefs, showStopAction = false))
            detachForegroundAndStop()
        } else {
            currentActiveEvent = null
            dismissForegroundAndNotification()
            stopSelf()
        }
    }

    private fun handleCancelAll() {
        Log.i(TAG, "Cancelling phone alert vibration and all alert notifications")
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        currentActiveEvent = null
        _isVibrating.value = false
        vibrator.stop()
        clearAlertStartTimestamp(this)
        dismissForegroundAndNotification()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
        stopSelf()
    }

    private fun detachForegroundAndStop() {
        stopForeground(STOP_FOREGROUND_DETACH)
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
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        vibrator.stop()
        AirAlertFirebaseMessagingService.initPersistedState(this)
        val activeEvent = currentActiveEvent ?: AirAlertFirebaseMessagingService.currentAlertState.value
        if (activeEvent != null && activeEvent.isActive) {
            val prefs = AppPreferencesRepository.getInstance(this).preferences.value
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildAlarmNotification(this, activeEvent, prefs, showStopAction = false))
            detachForegroundAndStop()
        } else {
            dismissForegroundAndNotification()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        _isVibrating.value = false
        autoDismissJob?.cancel()
        vibrationStopJob?.cancel()
        reminderJob?.cancel()
        vibrator.stop()
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "PhoneAlertAlarmService"
        const val CHANNEL_ID_ALARM = "air_alert_phone_alarm_channel_v1"
        const val CHANNEL_ID_NORMAL = "air_alert_phone_normal_channel_v1"
        const val CHANNEL_ID_STATUS = "air_alert_phone_status_channel_v1"
        const val NOTIFICATION_ID = 2001
        const val OFFLINE_NOTIFICATION_ID = 2002
        const val ALL_CLEAR_NOTIFICATION_ID = 2004
        private const val REMINDER_INTERVAL_MS = 5 * 60_000L
        private const val NOTIF_PREFS_NAME = "air_alert_notif_prefs"
        private const val KEY_ACTIVE_ALERT_STARTED_AT_MS = "active_alert_started_at_ms"

        const val ACTION_START_ALERT = "ua.alert.phone.START_ALERT"
        const val ACTION_ALL_CLEAR = "ua.alert.phone.ALL_CLEAR"
        const val ACTION_UPDATE_NOTIFICATION = "ua.alert.phone.UPDATE_NOTIFICATION"
        const val ACTION_STOP_ALARM = "ua.alert.phone.STOP_ALARM"
        const val ACTION_CANCEL_ALL = "ua.alert.phone.CANCEL_ALL"

        const val EXTRA_ALERT_JSON = "extra_alert_json"
        const val EXTRA_SILENT_NOTIFICATION_ONLY = "extra_silent_notification_only"

        @Volatile
        var instance: PhoneAlertAlarmService? = null
            private set

        private val _isVibrating = MutableStateFlow(false)
        val isVibrating: StateFlow<Boolean> = _isVibrating.asStateFlow()

        fun startAlert(
            context: Context,
            event: AlertEvent,
            silentNotificationOnly: Boolean = false
        ) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                action = ACTION_START_ALERT
                putExtra(EXTRA_ALERT_JSON, event.toJson())
                putExtra(EXTRA_SILENT_NOTIFICATION_ONLY, silentNotificationOnly)
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service start blocked; posting notification fallback: ${e.message}")
                val prefs = AppPreferencesRepository.getInstance(appContext).preferences.value
                ensureNotificationChannels(appContext)
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
                nm.notify(
                    NOTIFICATION_ID,
                    buildAlarmNotification(appContext, event, prefs, showStopAction = !silentNotificationOnly)
                )
                if (!silentNotificationOnly) {
                    _isVibrating.value = true
                    PhoneAlertVibrator(appContext).startRepeatingAlarm(
                        intensity = prefs.vibrationIntensity,
                        bypassDnd = prefs.bypassDnd
                    )
                }
            }
        }

        fun showAllClear(
            context: Context,
            event: AlertEvent,
            silentNotificationOnly: Boolean = false
        ) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                action = ACTION_ALL_CLEAR
                putExtra(EXTRA_ALERT_JSON, event.toJson())
                putExtra(EXTRA_SILENT_NOTIFICATION_ONLY, silentNotificationOnly)
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service all-clear start blocked; using fallback: ${e.message}")
                val prefs = AppPreferencesRepository.getInstance(appContext).preferences.value
                ensureNotificationChannels(appContext)
                clearAlertStartTimestamp(appContext)
                _isVibrating.value = false
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIFICATION_ID)
                nm.notify(ALL_CLEAR_NOTIFICATION_ID, buildAllClearNotification(appContext, event, prefs))
                if (!silentNotificationOnly) {
                    PhoneAlertVibrator(appContext).playAllClearPulse(
                        intensity = prefs.vibrationIntensity,
                        bypassDnd = prefs.bypassDnd
                    )
                }
            }
        }

        fun showServerOfflineNotification(context: Context) {
            val appContext = context.applicationContext
            ensureNotificationChannels(appContext)
            val localized = AppLocaleHelper.wrapContext(appContext)
            val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val contentPendingIntent = PendingIntent.getActivity(
                appContext,
                200,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID_STATUS)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(localized.getString(R.string.notif_server_offline_title))
                .setContentText(localized.getString(R.string.notif_server_offline_body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(contentPendingIntent)
                .setAutoCancel(true)
                .build()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(OFFLINE_NOTIFICATION_ID, notification)
        }

        fun cancelServerOfflineNotification(context: Context) {
            val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(OFFLINE_NOTIFICATION_ID)
        }

        fun syncLiveUpdateNotification(context: Context, event: AlertEvent) {
            val appContext = context.applicationContext
            if (!event.isActive) {
                cancelAlertNotifications(appContext)
                return
            }
            if (instance != null) {
                val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                    action = ACTION_UPDATE_NOTIFICATION
                    putExtra(EXTRA_ALERT_JSON, event.toJson())
                }
                try {
                    appContext.startService(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "Could not update running PhoneAlertAlarmService: ${e.message}")
                }
            }
            val prefs = AppPreferencesRepository.getInstance(appContext).preferences.value
            ensureNotificationChannels(appContext)
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
            nm.notify(
                NOTIFICATION_ID,
                buildAlarmNotification(appContext, event, prefs, showStopAction = _isVibrating.value)
            )
        }

        fun cancelAlertNotifications(context: Context) {
            val appContext = context.applicationContext
            _isVibrating.value = false
            clearAlertStartTimestamp(appContext)
            PhoneAlertVibrator(appContext).stop()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            nm.cancel(ALL_CLEAR_NOTIFICATION_ID)
            if (instance != null) {
                val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                    action = ACTION_CANCEL_ALL
                }
                try {
                    appContext.startService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver CANCEL_ALL to PhoneAlertAlarmService: ${e.message}")
                }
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
            if (instance != null) {
                val intent = Intent(appContext, PhoneAlertAlarmService::class.java).apply {
                    action = ACTION_STOP_ALARM
                }
                try {
                    appContext.startService(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "Could not deliver STOP_ALARM to PhoneAlertAlarmService: ${e.message}")
                }
            }
            AirAlertFirebaseMessagingService.initPersistedState(appContext)
            val activeEvent = AirAlertFirebaseMessagingService.currentAlertState.value
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (activeEvent != null && activeEvent.isActive) {
                val prefs = AppPreferencesRepository.getInstance(appContext).preferences.value
                ensureNotificationChannels(appContext)
                nm.notify(
                    NOTIFICATION_ID,
                    buildAlarmNotification(appContext, activeEvent, prefs, showStopAction = false)
                )
            } else {
                nm.cancel(NOTIFICATION_ID)
            }
        }

        fun ensureNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val localized = AppLocaleHelper.wrapContext(context)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                val alarmChannel = NotificationChannel(
                    CHANNEL_ID_ALARM,
                    localized.getString(R.string.notif_channel_alarm_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = localized.getString(R.string.notif_channel_alarm_desc)
                    setBypassDnd(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                }

                val normalChannel = NotificationChannel(
                    CHANNEL_ID_NORMAL,
                    localized.getString(R.string.notif_channel_normal_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = localized.getString(R.string.notif_channel_normal_desc)
                    setBypassDnd(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                }

                val statusChannel = NotificationChannel(
                    CHANNEL_ID_STATUS,
                    localized.getString(R.string.notif_channel_status_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = localized.getString(R.string.notif_channel_status_desc)
                }

                nm.createNotificationChannel(alarmChannel)
                nm.createNotificationChannel(normalChannel)
                nm.createNotificationChannel(statusChannel)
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
            prefs: AlertPreferences,
            showStopAction: Boolean
        ): Notification {
            val localized = AppLocaleHelper.wrapContext(context)
            val copy = localizedThreatCopy(localized, event)
            val channelId = if (prefs.bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                100,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val repostIntent = Intent(context, PhoneAlertDismissReceiver::class.java).apply {
                action = PhoneAlertDismissReceiver.ACTION_REPOST_ACTIVE_ALERT
            }
            val repostPendingIntent = PendingIntent.getBroadcast(
                context,
                104,
                repostIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val reasons = event.displayReasons()
            val contentSummary = if (reasons.isNotEmpty()) {
                "${event.region} • ${reasons.joinToString(", ")}"
            } else {
                event.region.ifBlank { copy.body }
            }

            val startTimestampMs = resolveAlertStartTimestampMs(context, event)

            val builder = Notification.Builder(context, channelId)
                .setSmallIcon(notificationSmallIconFor(event.dangerLevel))
                .setLargeIcon(createAlertLargeIcon(context, event.dangerLevel))
                .setColor(notificationAccentColorFor(event.dangerLevel))
                .setContentTitle(copy.title)
                .setContentText(contentSummary)
                .setStyle(Notification.BigTextStyle().bigText(contentSummary))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(contentPendingIntent)
                .setDeleteIntent(repostPendingIntent)
                .setLocalOnly(true)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(startTimestampMs)
                .setUsesChronometer(true)

            if (Build.VERSION.SDK_INT >= 36) {
                builder.setRequestPromotedOngoing(true)
            }

            if (showStopAction) {
                val dismissIntent = Intent(context, PhoneAlertDismissReceiver::class.java).apply {
                    action = PhoneAlertDismissReceiver.ACTION_DISMISS_ALERT
                }
                val dismissPendingIntent = PendingIntent.getBroadcast(
                    context,
                    101,
                    dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        localized.getString(R.string.action_stop),
                        dismissPendingIntent
                    ).build()
                )
            }

            val notification = builder.build()
            notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            return notification
        }

        private fun buildAllClearNotification(
            context: Context,
            event: AlertEvent,
            prefs: AlertPreferences
        ): Notification {
            val localized = AppLocaleHelper.wrapContext(context)
            val channelId = if (prefs.bypassDnd) CHANNEL_ID_ALARM else CHANNEL_ID_NORMAL

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                102,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notif_shield)
                .setLargeIcon(createAlertLargeIcon(context, DangerLevel.GREEN))
                .setColor(notificationAccentColorFor(DangerLevel.GREEN))
                .setContentTitle(localized.getString(R.string.threat_all_clear_title))
                .setContentText(event.region.ifBlank { localized.getString(R.string.threat_all_clear_body) })
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentPendingIntent)
                .setLocalOnly(true)
                .setOngoing(false)
                .setAutoCancel(true)
                .setSilent(true)
                .build()
        }
    }
}
