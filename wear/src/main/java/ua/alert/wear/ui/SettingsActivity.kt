package ua.alert.wear.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AlertTransitionPolicy
import ua.alert.shared.AppLanguage
import ua.alert.shared.DangerLevel
import ua.alert.shared.ProtocolConstants
import ua.alert.shared.ThreatType
import ua.alert.shared.WearServerStatus
import ua.alert.wear.R
import ua.alert.wear.data.WearStateStore
import ua.alert.wear.i18n.WearLocaleHelper
import ua.alert.wear.i18n.wearThreatTitle
import ua.alert.wear.service.AlertAlarmService
import ua.alert.wear.ui.theme.AirAlertWearTheme
import ua.alert.wear.ui.theme.WearEmblemShape
import ua.alert.wear.ui.theme.WearExpressivePolygonBadge
import ua.alert.wear.ui.theme.WearIcons
import ua.alert.wear.ui.theme.WearMorphingRefreshEmblem
import ua.alert.wear.ui.theme.WearPalettes

private const val WEAR_MIN_REFRESH_MS = 2_000L

private enum class WearScreenState {
    SETUP,
    NO_REGION,
    REFRESHING,
    SERVER_UNAVAILABLE,
    STATUS
}

class SettingsActivity : ComponentActivity() {

    private var initialLanguage: AppLanguage = AppLanguage.UK

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val active = AlertAlarmService.activeAlert.value
            if (active != null && active.isActive && WearStateStore.getInstance(applicationContext).preferences.value.watchShowAlerts) {
                AlertAlarmService.syncLiveUpdateNotification(applicationContext, active)
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        initialLanguage = WearLocaleHelper.readSavedLanguage(newBase)
        super.attachBaseContext(WearLocaleHelper.wrapContext(newBase, initialLanguage))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlertAlarmService.initPersistedState(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val stateStore = remember { WearStateStore.getInstance(applicationContext) }
            val currentLang by stateStore.language.collectAsState()

            LaunchedEffect(currentLang) {
                if (currentLang != initialLanguage) {
                    recreate()
                }
            }

            AirAlertWearTheme {
                WearAlertStatusScreen(stateStore = stateStore)
            }
        }
    }
}

/**
 * Wear OS M3 Expressive v2 screen covering all 9 Figma states with a persistent
 * animated radial background blur and a minimum 2-second smooth refresh animation.
 */
@Composable
fun WearAlertStatusScreen(stateStore: WearStateStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLargeWatch = LocalConfiguration.current.screenWidthDp >= 225

    val isRinging by AlertAlarmService.isRinging.collectAsState()
    val activeAlert by AlertAlarmService.activeAlert.collectAsState()
    val isPhoneConfigured by stateStore.isPhoneConfigured.collectAsState()
    val selectedRegion by stateStore.selectedRegion.collectAsState()
    val serverStatus by stateStore.serverStatus.collectAsState()
    val isTestingVibration by stateStore.isTestingVibration.collectAsState()

    var showRefreshingUi by remember { mutableStateOf(false) }
    var refreshStartMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(serverStatus.isRefreshing) {
        if (serverStatus.isRefreshing) {
            if (!showRefreshingUi) {
                refreshStartMs = SystemClock.elapsedRealtime()
            }
            showRefreshingUi = true
        } else if (showRefreshingUi) {
            val elapsed = SystemClock.elapsedRealtime() - refreshStartMs
            val remaining = WEAR_MIN_REFRESH_MS - elapsed
            if (remaining > 0L) {
                delay(remaining)
            }
            showRefreshingUi = false
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                val dataItems = Wearable.getDataClient(context).dataItems.await()
                try {
                    for (item in dataItems) {
                        val path = item.uri.path ?: continue
                        val dataMap = DataMapItem.fromDataItem(item).dataMap
                        when (path) {
                            ProtocolConstants.PATH_DATA_STATE -> {
                                dataMap.getString("preferences_json")?.let {
                                    stateStore.setPreferences(AlertPreferences.fromJson(it))
                                }
                                dataMap.getString("language_code")?.let {
                                    stateStore.setLanguage(AppLanguage.fromCode(it))
                                }
                                dataMap.getString("server_status_json")?.let {
                                    stateStore.setServerStatus(WearServerStatus.fromJson(it))
                                }
                            }
                            ProtocolConstants.PATH_DATA_ALERT -> {
                                val jsonStr = dataMap.getString("alert_json") ?: continue
                                val event = AlertEvent.fromJson(jsonStr)
                                if (AlertTransitionPolicy.isIgnoredAlarmType(event.alarmType) ||
                                    event.threatType == ThreatType.INFO
                                ) {
                                    continue
                                }
                                stateStore.setPhoneConfigured(true)
                                AlertAlarmService.updatePassiveStatus(context, event)
                                if (!event.isActive || stateStore.preferences.value.watchShowAlerts) {
                                    AlertAlarmService.syncLiveUpdateNotification(context, event)
                                }
                            }
                        }
                    }
                } finally {
                    dataItems.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun requestPhoneRefresh() {
        val current = stateStore.serverStatus.value
        refreshStartMs = SystemClock.elapsedRealtime()
        showRefreshingUi = true
        stateStore.setServerStatus(current.copy(isRefreshing = true))
        scope.launch {
            try {
                val nodes = Wearable.getNodeClient(context).connectedNodes.await()
                val msgClient = Wearable.getMessageClient(context)
                for (node in nodes) {
                    msgClient.sendMessage(node.id, ProtocolConstants.PATH_REQUEST_REFRESH, ByteArray(0)).await()
                }
            } catch (_: Exception) {
            }
            delay(8_000L)
            val latest = stateStore.serverStatus.value
            if (latest.isRefreshing) {
                stateStore.setServerStatus(
                    WearServerStatus(
                        isAvailable = false,
                        isRefreshing = false,
                        lastSyncMs = latest.lastSyncMs
                    )
                )
            }
        }
    }

    // 08 / Vibration Test — always bypasses refresh UI immediately
    if (isTestingVibration) {
        WearTestVibrationScreen(
            onStop = {
                AlertAlarmService.stopTestVibrationFromWatch(context, notifyPhone = true)
            }
        )
        return
    }

    val isNoRegion = selectedRegion.isEmpty
    val isAlertActive = !isNoRegion && activeAlert?.isActive == true
    val effectiveRefreshing = showRefreshingUi && !isRinging

    val screenState = when {
        !isPhoneConfigured && !isRinging && !isAlertActive -> WearScreenState.SETUP
        isNoRegion && !isRinging -> WearScreenState.NO_REGION
        effectiveRefreshing -> WearScreenState.REFRESHING
        !serverStatus.isAvailable && !isRinging && !isAlertActive -> WearScreenState.SERVER_UNAVAILABLE
        else -> WearScreenState.STATUS
    }

    val statusDanger = if (isAlertActive) {
        activeAlert?.dangerLevel ?: DangerLevel.RED
    } else {
        DangerLevel.GREEN
    }
    val statusPalette = when (statusDanger) {
        DangerLevel.RED -> WearPalettes.Red
        DangerLevel.YELLOW -> WearPalettes.Yellow
        DangerLevel.GREEN -> WearPalettes.Green
    }

    val activeCenterGlow = when (screenState) {
        WearScreenState.SETUP -> WearPalettes.Setup.centerGlow
        WearScreenState.NO_REGION, WearScreenState.REFRESHING -> WearPalettes.BlueStatus.centerGlow
        WearScreenState.SERVER_UNAVAILABLE -> WearPalettes.ServerUnavailable.centerGlow
        WearScreenState.STATUS -> statusPalette.centerGlow
    }

    WearRadialShell(
        centerGlow = activeCenterGlow,
        isRefreshing = screenState == WearScreenState.REFRESHING
    ) { topPad, bottomPad ->
        AnimatedContent(
            targetState = screenState,
            transitionSpec = {
                (fadeIn(tween(360, easing = FastOutSlowInEasing)) +
                    scaleIn(initialScale = 0.90f, animationSpec = tween(360, easing = FastOutSlowInEasing))) togetherWith
                    fadeOut(tween(240, easing = FastOutSlowInEasing))
            },
            label = "wear_screen_state"
        ) { target ->
            when (target) {
                WearScreenState.SETUP -> {
                    val palette = WearPalettes.Setup
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = topPad + 6.dp,
                                bottom = bottomPad + 6.dp,
                                start = if (isLargeWatch) 20.dp else 14.dp,
                                end = if (isLargeWatch) 20.dp else 14.dp
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        WearExpressivePolygonBadge(
                            shape = WearEmblemShape.COOKIE_9,
                            color = palette.badgeColor,
                            modifier = Modifier.size(if (isLargeWatch) 62.dp else 52.dp)
                        ) {
                            Icon(
                                imageVector = WearIcons.PhoneSetup,
                                contentDescription = null,
                                tint = palette.onBadge,
                                modifier = Modifier.size(if (isLargeWatch) 26.dp else 22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.wear_setup_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = palette.titleColor,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.wear_setup_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                WearScreenState.NO_REGION -> {
                    val palette = WearPalettes.BlueStatus
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = topPad + 6.dp,
                                bottom = bottomPad + 6.dp,
                                start = if (isLargeWatch) 20.dp else 14.dp,
                                end = if (isLargeWatch) 20.dp else 14.dp
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        WearExpressivePolygonBadge(
                            shape = WearEmblemShape.CIRCLE,
                            color = palette.badgeColor,
                            modifier = Modifier.size(if (isLargeWatch) 64.dp else 54.dp)
                        ) {
                            Icon(
                                imageVector = WearIcons.NotListedLocation,
                                contentDescription = null,
                                tint = palette.onBadge,
                                modifier = Modifier.size(if (isLargeWatch) 28.dp else 24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.wear_no_region_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.wear_no_region_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                WearScreenState.REFRESHING -> {
                    val palette = WearPalettes.BlueStatus
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = topPad + 6.dp,
                                bottom = bottomPad + 6.dp,
                                start = if (isLargeWatch) 20.dp else 14.dp,
                                end = if (isLargeWatch) 20.dp else 14.dp
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        WearMorphingRefreshEmblem(
                            color = palette.badgeColor,
                            modifier = Modifier.size(if (isLargeWatch) 72.dp else 60.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.wear_refreshing_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = palette.titleColor,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = selectedRegion.activeRegionName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                WearScreenState.SERVER_UNAVAILABLE -> {
                    val palette = WearPalettes.ServerUnavailable
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(
                                    top = topPad + 4.dp,
                                    bottom = 4.dp,
                                    start = if (isLargeWatch) 18.dp else 14.dp,
                                    end = if (isLargeWatch) 18.dp else 14.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            WearExpressivePolygonBadge(
                                shape = WearEmblemShape.CIRCLE,
                                color = palette.badgeColor,
                                modifier = Modifier.size(if (isLargeWatch) 58.dp else 48.dp)
                            ) {
                                Icon(
                                    imageVector = WearIcons.ErrorOutline,
                                    contentDescription = null,
                                    tint = palette.onBadge,
                                    modifier = Modifier.size(if (isLargeWatch) 26.dp else 22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.wear_server_unavailable_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.titleColor,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.wear_server_unavailable_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        WearActionEdgeButton(
                            palette = palette,
                            label = stringResource(R.string.wear_action_retry),
                            onClick = ::requestPhoneRefresh,
                            isLargeWatch = isLargeWatch,
                            gestureId = "retry_server_refresh"
                        )
                    }
                }

                WearScreenState.STATUS -> {
                    val shape = when {
                        isAlertActive && statusDanger == DangerLevel.RED -> WearEmblemShape.SOFT_BURST
                        isAlertActive && statusDanger == DangerLevel.YELLOW -> WearEmblemShape.COOKIE_9
                        else -> WearEmblemShape.SUNNY
                    }
                    val icon = when {
                        isAlertActive && statusDanger == DangerLevel.RED -> WearIcons.RocketLaunch
                        isAlertActive && statusDanger == DangerLevel.YELLOW -> WearIcons.Drone2
                        else -> WearIcons.Shield
                    }
                    val titleText = if (isAlertActive && activeAlert != null) {
                        wearThreatTitle(context, activeAlert!!)
                    } else {
                        stringResource(R.string.wear_safe_title)
                    }
                    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                    val displayRegion = resolveDisplayRegion(activeAlert, selectedRegion.activeRegionName)
                    val subtitleText = if (!isAlertActive && serverStatus.lastSyncMs > 0L) {
                        "$displayRegion • ${timeFormatter.format(Date(serverStatus.lastSyncMs))}"
                    } else {
                        displayRegion
                    }

                    val animBadgeColor by animateColorAsState(
                        targetValue = statusPalette.badgeColor,
                        animationSpec = tween(700, easing = FastOutSlowInEasing),
                        label = "wearBadgeColor"
                    )
                    val animTitleColor by animateColorAsState(
                        targetValue = statusPalette.titleColor,
                        animationSpec = tween(700, easing = FastOutSlowInEasing),
                        label = "wearTitleColor"
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(enabled = !isRinging, onClick = ::requestPhoneRefresh),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(
                                    top = topPad + 6.dp,
                                    bottom = if (isRinging) 4.dp else bottomPad + 6.dp,
                                    start = if (isLargeWatch) 20.dp else 14.dp,
                                    end = if (isLargeWatch) 20.dp else 14.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            WearExpressivePolygonBadge(
                                shape = shape,
                                color = animBadgeColor,
                                modifier = Modifier.size(if (isLargeWatch) 68.dp else 56.dp)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = statusPalette.onBadge,
                                    modifier = Modifier.size(if (isLargeWatch) 30.dp else 24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = animTitleColor,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isRinging) {
                            WearDismissEdgeButton(
                                palette = statusPalette,
                                onClick = {
                                    AlertAlarmService.dismissNotificationFromWatch(context)
                                    (context as? Activity)?.takeIf { !it.isFinishing }?.finishAndRemoveTask()
                                },
                                isLargeWatch = isLargeWatch,
                                gestureId = "dismiss_status_alert"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WearRadialShell(
    centerGlow: Color,
    isRefreshing: Boolean = false,
    content: @Composable (topPad: Dp, bottomPad: Dp) -> Unit
) {
    val animatedGlowState = animateColorAsState(
        targetValue = centerGlow,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "wear_bg_glow"
    )
    val transition = rememberInfiniteTransition(label = "wear_bg_blur")
    val pulseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wear_glow_pulse"
    )

    AppScaffold(timeText = { TimeText() }) {
        ScreenScaffold { contentPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                WearGlowBackground(
                    glowColorState = animatedGlowState,
                    pulseState = pulseState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier.fillMaxSize()
                )
                content(contentPadding.calculateTopPadding(), contentPadding.calculateBottomPadding())
            }
        }
    }
}

@Composable
private fun WearGlowBackground(
    glowColorState: State<Color>,
    pulseState: State<Float>,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val baseRadius = maxOf(size.width, size.height) * 0.9f
            var lastGlow = Color.Unspecified
            var cachedBrush = Brush.radialGradient(
                colors = listOf(Color.Transparent, Color.Transparent),
                radius = baseRadius
            )
            onDrawBehind {
                drawRect(color = Color.Black)
                val glow = glowColorState.value
                if (glow != lastGlow) {
                    lastGlow = glow
                    cachedBrush = Brush.radialGradient(
                        colors = listOf(glow, Color.Transparent),
                        radius = baseRadius
                    )
                }
                val pulse = pulseState.value
                val alpha = if (isRefreshing) 0.70f + 0.30f * pulse else 0.85f + 0.15f * pulse
                drawRect(brush = cachedBrush, alpha = alpha)
            }
        }
    )
}

private fun resolveDisplayRegion(activeAlert: AlertEvent?, fallbackRegion: String): String {
    val alertRegion = activeAlert?.region?.takeIf { it.isNotBlank() }
    return if (activeAlert?.isActive == true && alertRegion != null) {
        alertRegion
    } else {
        fallbackRegion
    }
}
