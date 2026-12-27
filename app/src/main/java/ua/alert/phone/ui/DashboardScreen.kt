package ua.alert.phone.ui

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.alert.phone.R
import ua.alert.phone.audio.PhoneAlertVibrator
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.phone.i18n.localizedActiveLevelLabel
import ua.alert.phone.i18n.localizedThreatCopy
import ua.alert.phone.network.BackendClient
import ua.alert.phone.service.AirAlertFirebaseMessagingService
import ua.alert.phone.service.PhoneWearListenerService
import ua.alert.phone.service.PhoneWearMessageSender
import ua.alert.phone.ui.settings.AboutSettingsScreen
import ua.alert.phone.ui.settings.AlertNotificationsSettingsScreen
import ua.alert.phone.ui.settings.LanguageSettingsScreen
import ua.alert.phone.ui.settings.LicensesSettingsScreen
import ua.alert.phone.ui.settings.PermissionsSettingsScreen
import ua.alert.phone.ui.settings.ServerSettingsScreen
import ua.alert.phone.ui.settings.SettingsHubScreen
import ua.alert.phone.ui.settings.SettingsRoute
import ua.alert.phone.ui.settings.WatchSettingsScreen
import ua.alert.phone.ui.theme.AirAlertIcons
import ua.alert.phone.ui.theme.HomeCanvasPalette
import ua.alert.phone.ui.theme.HomeCanvasVisualState
import ua.alert.phone.ui.theme.rememberHomeCanvasPalette
import ua.alert.phone.ui.theme.rememberSettingsSemanticColors
import ua.alert.shared.ActiveAlertLevel
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertPreferences
import ua.alert.shared.DangerLevel
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.ThreatType

private const val MIN_REFRESH_ANIMATION_MS = 2_000L

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DashboardScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val backendClient = remember { BackendClient.getInstance(context) }
    val prefsRepo = remember { AppPreferencesRepository.getInstance(context) }
    val wearSender = remember { PhoneWearMessageSender(context) }
    val phoneVibrator = remember { PhoneAlertVibrator(context) }

    val isServerConfigured by backendClient.isServerConfigured.collectAsState()
    val isOnboardingCompleted by prefsRepo.isOnboardingCompleted.collectAsState()
    val selectedRegion by backendClient.selectedRegion.collectAsState()
    val backendUrl by backendClient.backendUrl.collectAsState()
    val regionsTree by backendClient.regionsTree.collectAsState()
    val regionsSource by backendClient.regionsSourceState.collectAsState()
    val currentAlert by AirAlertFirebaseMessagingService.currentAlertState.collectAsState()
    val preferences by prefsRepo.preferences.collectAsState()
    val isWatchTestingVibration by PhoneWearListenerService.isWatchTestingVibration.collectAsState()

    LaunchedEffect(isServerConfigured) {
        wearSender.syncSetupState(isServerConfigured)
    }

    if (!isServerConfigured || !isOnboardingCompleted) {
        val startStep = if (isServerConfigured && !isOnboardingCompleted) {
            OnboardingStep.PERMISSIONS
        } else {
            OnboardingStep.SERVER_URL
        }
        ServerSetupScreen(
            initialUrl = backendUrl,
            initialStep = startStep,
            onVerifyAndConnect = { rawUrl ->
                backendClient.verifyAndSaveServer(rawUrl)
            },
            onCompleteOnboarding = {
                prefsRepo.markOnboardingCompleted(true)
            }
        )
        return
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var settingsRouteName by rememberSaveable { mutableStateOf(SettingsRoute.HUB.name) }
    val settingsRoute = remember(settingsRouteName) {
        SettingsRoute.entries.firstOrNull { it.name == settingsRouteName } ?: SettingsRoute.HUB
    }

    var showRegionSheet by remember { mutableStateOf(false) }
    var isRefreshingStatus by remember { mutableStateOf(false) }
    var isVerifyingSettingsUrl by remember { mutableStateOf(false) }
    var settingsVerifyMessage by remember { mutableStateOf<String?>(null) }
    var settingsVerifySuccess by remember { mutableStateOf<Boolean?>(null) }
    var lastStatusSyncMs by remember { mutableStateOf<Long?>(null) }
    var connectedWatchName by remember { mutableStateOf<String?>(null) }
    var isPhoneTestingVibration by remember { mutableStateOf(false) }
    var showServerUnavailableDialog by remember { mutableStateOf(false) }
    var hasDismissedUnavailableDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedTab == 1 && settingsRoute != SettingsRoute.HUB) {
        settingsRouteName = when (settingsRoute) {
            SettingsRoute.PERMISSIONS, SettingsRoute.LICENSES -> SettingsRoute.ABOUT.name
            else -> SettingsRoute.HUB.name
        }
    }

    fun showFeedback(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun updatePreferences(transform: (AlertPreferences) -> AlertPreferences) {
        val updated = prefsRepo.update(transform)
        scope.launch {
            wearSender.syncPreferences(updated)
        }
    }

    suspend fun refreshWatchNode() {
        val nodes = wearSender.getConnectedNodes()
        connectedWatchName = nodes.firstOrNull()?.displayName
    }

    suspend fun refreshRegionStatus(
        forceDialog: Boolean = false,
        forceRefresh: Boolean = false,
        showRefreshAnimation: Boolean = true
    ) {
        if (selectedRegion.isEmpty) return
        if (showRefreshAnimation && isRefreshingStatus) return
        val startedAtMs = SystemClock.elapsedRealtime()
        if (showRefreshAnimation) {
            isRefreshingStatus = true
        }
        val res = backendClient.fetchCurrentAlertStatus(selectedRegion, forceRefresh = forceRefresh)
        if (showRefreshAnimation) {
            val remaining = MIN_REFRESH_ANIMATION_MS - (SystemClock.elapsedRealtime() - startedAtMs)
            if (remaining > 0L) {
                delay(remaining)
            }
            isRefreshingStatus = false
        }
        res.fold(
            onSuccess = {
                lastStatusSyncMs = System.currentTimeMillis()
                showServerUnavailableDialog = false
                hasDismissedUnavailableDialog = false
            },
            onFailure = {
                if (forceDialog || !hasDismissedUnavailableDialog) {
                    showServerUnavailableDialog = true
                }
            }
        )
    }

    LaunchedEffect(selectedRegion.activeRegionId, backendUrl) {
        backendClient.ensureTopicSubscriptions(selectedRegion)
        backendClient.fetchRegionsFromBackend(forceRefresh = false)
        wearSender.syncSelectedRegion(selectedRegion)
        wearSender.syncPreferences(preferences)
        refreshWatchNode()
        if (!selectedRegion.isEmpty) {
            refreshRegionStatus(forceDialog = false, showRefreshAnimation = true)
        }
    }

    // Periodic status polling + pending FCM topic sync every 30s (silent, no blue refresh flash)
    LaunchedEffect(selectedRegion.activeRegionId, backendUrl) {
        while (true) {
            delay(30_000L)
            backendClient.syncPendingTopicSubscriptionsIfNeeded()
            refreshWatchNode()
            if (!selectedRegion.isEmpty) {
                refreshRegionStatus(forceDialog = false, showRefreshAnimation = false)
            }
        }
    }

    val isNoRegion = selectedRegion.isEmpty
    val activeAlert = if (isNoRegion) null else currentAlert?.takeIf { it.isActive }
    val activeDangerLevel = activeAlert?.dangerLevel ?: DangerLevel.GREEN

    val homeVisualState = when {
        isNoRegion -> HomeCanvasVisualState.NO_REGION
        isRefreshingStatus -> HomeCanvasVisualState.REFRESHING
        activeAlert?.dangerLevel == DangerLevel.RED -> HomeCanvasVisualState.RED
        activeAlert?.dangerLevel == DangerLevel.YELLOW -> HomeCanvasVisualState.YELLOW
        else -> HomeCanvasVisualState.SAFE
    }
    val homePalette = rememberHomeCanvasPalette(state = homeVisualState)

    val showBottomNav = selectedTab == 0 || settingsRoute == SettingsRoute.HUB
    val isOnHome = selectedTab == 0

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = if (isOnHome) Color.Transparent else MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (showBottomNav) 4.dp else 16.dp)
            )
        },
        floatingActionButton = {
            if (isOnHome) {
                FloatingActionButton(
                    onClick = {
                        showRegionSheet = true
                        scope.launch { backendClient.fetchRegionsFromBackend(forceRefresh = false) }
                    },
                    shape = RoundedCornerShape(20.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                    modifier = Modifier.size(80.dp)
                ) {
                    Icon(
                        imageVector = AirAlertIcons.EditLocationAlt,
                        contentDescription = stringResource(R.string.home_change_region_cd),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        },
        bottomBar = {
            if (showBottomNav) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Home,
                                contentDescription = stringResource(R.string.nav_home)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_home)) }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            scope.launch { refreshWatchNode() }
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.nav_settings)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_settings)) }
                    )
                }
            }
        }
    ) { innerPadding ->
        if (isOnHome) {
            AnimatedHomeBackground(
                palette = homePalette,
                isRefreshing = isRefreshingStatus,
                modifier = Modifier.fillMaxSize()
            ) {
                HomeCanvasContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                    visualState = homeVisualState,
                    palette = homePalette,
                    selectedRegion = selectedRegion,
                    activeAlert = activeAlert,
                    lastSyncMs = lastStatusSyncMs,
                    isRefreshing = isRefreshingStatus,
                    onRefreshClick = {
                        scope.launch {
                            refreshRegionStatus(
                                forceDialog = true,
                                forceRefresh = true,
                                showRefreshAnimation = true
                            )
                        }
                    },
                    onRegionChipClick = {
                        showRegionSheet = true
                        scope.launch { backendClient.fetchRegionsFromBackend(forceRefresh = false) }
                    }
                )
            }
        } else {
            val settingsModifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .statusBarsPadding()
                .then(
                    if (showBottomNav) {
                        Modifier.padding(bottom = innerPadding.calculateBottomPadding())
                    } else {
                        Modifier.navigationBarsPadding()
                    }
                )

            when (settingsRoute) {
                SettingsRoute.HUB -> SettingsHubScreen(
                    modifier = settingsModifier,
                    preferences = preferences,
                    backendUrl = backendUrl,
                    connectedWatchName = connectedWatchName,
                    isPhoneTestingVibration = isPhoneTestingVibration,
                    onTogglePhoneTestVibration = {
                        if (isPhoneTestingVibration) {
                            phoneVibrator.stop()
                            isPhoneTestingVibration = false
                        } else {
                            phoneVibrator.startTestVibration(preferences.vibrationIntensity)
                            isPhoneTestingVibration = true
                        }
                    },
                    onUpdatePreferences = ::updatePreferences,
                    onNavigate = { route ->
                        settingsVerifyMessage = null
                        settingsVerifySuccess = null
                        settingsRouteName = route.name
                        if (route == SettingsRoute.WATCH) {
                            scope.launch { refreshWatchNode() }
                        }
                    }
                )

                SettingsRoute.NOTIFICATIONS -> AlertNotificationsSettingsScreen(
                    modifier = settingsModifier,
                    preferences = preferences,
                    onUpdatePreferences = ::updatePreferences,
                    onBack = { settingsRouteName = SettingsRoute.HUB.name }
                )

                SettingsRoute.WATCH -> WatchSettingsScreen(
                    modifier = settingsModifier,
                    preferences = preferences,
                    connectedWatchName = connectedWatchName,
                    activeDangerLevel = activeDangerLevel,
                    isWatchTestingVibration = isWatchTestingVibration,
                    onToggleWatchTestVibration = {
                        scope.launch {
                            if (isWatchTestingVibration) {
                                PhoneWearListenerService.setWatchTestingVibration(false)
                                wearSender.sendStopTestVibration()
                            } else {
                                PhoneWearListenerService.setWatchTestingVibration(true)
                                val ok = wearSender.sendTestVibration(preferences)
                                if (!ok) {
                                    PhoneWearListenerService.setWatchTestingVibration(false)
                                }
                            }
                        }
                    },
                    onUpdatePreferences = ::updatePreferences,
                    onBack = { settingsRouteName = SettingsRoute.HUB.name }
                )

                SettingsRoute.SERVER -> ServerSettingsScreen(
                    modifier = settingsModifier,
                    savedUrl = backendUrl,
                    isVerifying = isVerifyingSettingsUrl,
                    verifyMessage = settingsVerifyMessage,
                    verifySuccess = settingsVerifySuccess,
                    onSaveAndVerify = { newUrl ->
                        scope.launch {
                            isVerifyingSettingsUrl = true
                            settingsVerifyMessage = null
                            val res = backendClient.verifyAndSaveServer(newUrl)
                            isVerifyingSettingsUrl = false
                            res.fold(
                                onSuccess = { info ->
                                    settingsVerifySuccess = true
                                    settingsVerifyMessage = context.getString(
                                        R.string.server_verified_format,
                                        info.latencyMs,
                                        info.regionsCount
                                    )
                                    refreshWatchNode()
                                    if (!selectedRegion.isEmpty) {
                                        refreshRegionStatus(forceDialog = false)
                                    }
                                    showFeedback(context.getString(R.string.server_saved_feedback))
                                },
                                onFailure = { err ->
                                    settingsVerifySuccess = false
                                    val msg = err.localizedMessage
                                        ?: context.getString(R.string.server_verify_failed)
                                    settingsVerifyMessage = msg
                                    showFeedback(msg)
                                }
                            )
                        }
                    },
                    onBack = { settingsRouteName = SettingsRoute.HUB.name }
                )

                SettingsRoute.ABOUT -> AboutSettingsScreen(
                    modifier = settingsModifier,
                    backendUrl = backendUrl,
                    connectedWatchName = connectedWatchName,
                    onNavigate = { route -> settingsRouteName = route.name },
                    onBack = { settingsRouteName = SettingsRoute.HUB.name }
                )

                SettingsRoute.PERMISSIONS -> PermissionsSettingsScreen(
                    modifier = settingsModifier,
                    onBack = { settingsRouteName = SettingsRoute.ABOUT.name }
                )

                SettingsRoute.LICENSES -> LicensesSettingsScreen(
                    modifier = settingsModifier,
                    onBack = { settingsRouteName = SettingsRoute.ABOUT.name }
                )

                SettingsRoute.LANGUAGE -> LanguageSettingsScreen(
                    modifier = settingsModifier,
                    currentLanguage = preferences.language,
                    onSelectLanguage = { newLang ->
                        if (newLang != preferences.language) {
                            val updated = prefsRepo.setLanguage(newLang)
                            scope.launch {
                                wearSender.syncLanguage(newLang)
                                wearSender.syncPreferences(updated)
                            }
                            (context as? Activity)?.recreate()
                        }
                    },
                    onBack = { settingsRouteName = SettingsRoute.HUB.name }
                )
            }
        }
    }

    if (showServerUnavailableDialog) {
        AlertDialog(
            onDismissRequest = {
                showServerUnavailableDialog = false
                hasDismissedUnavailableDialog = true
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(28.dp),
            icon = {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.dialog_server_unavailable_title),
                    style = MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_server_unavailable_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showServerUnavailableDialog = false
                        hasDismissedUnavailableDialog = false
                        prefsRepo.markOnboardingCompleted(false)
                        backendClient.resetServerSetup()
                    }
                ) {
                    Text(stringResource(R.string.action_choose_another_server))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showServerUnavailableDialog = false
                        hasDismissedUnavailableDialog = false
                        scope.launch { refreshRegionStatus(forceDialog = true, forceRefresh = true) }
                    }
                ) {
                    Text(stringResource(R.string.action_retry))
                }
            }
        )
    }

    if (showRegionSheet) {
        RegionPickerDialog(
            currentRegion = selectedRegion,
            regionsTree = regionsTree,
            regionsSource = regionsSource,
            onRetryLoadRegions = {
                scope.launch { backendClient.fetchRegionsFromBackend(forceRefresh = true) }
            },
            onClearRegion = {
                showRegionSheet = false
                scope.launch {
                    backendClient.clearSelectedRegion()
                    showFeedback(context.getString(R.string.home_region_cleared))
                }
            },
            onDismiss = { showRegionSheet = false },
            onRegionSelected = { newConfig ->
                showRegionSheet = false
                scope.launch {
                    val startedAtMs = SystemClock.elapsedRealtime()
                    isRefreshingStatus = true
                    backendClient.updateSelectedRegion(newConfig)
                    val remaining = MIN_REFRESH_ANIMATION_MS - (SystemClock.elapsedRealtime() - startedAtMs)
                    if (remaining > 0L) {
                        delay(remaining)
                    }
                    isRefreshingStatus = false
                    lastStatusSyncMs = System.currentTimeMillis()
                    showFeedback(
                        context.getString(R.string.home_region_selected, newConfig.activeRegionName)
                    )
                }
            }
        )
    }
}

@Composable
private fun AnimatedHomeBackground(
    palette: HomeCanvasPalette,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val colorSpec = tween<Color>(durationMillis = 850, easing = FastOutSlowInEasing)
    val animTop by animateColorAsState(palette.gradientTop, colorSpec, label = "homeGradTop")
    val animMid by animateColorAsState(palette.gradientMid, colorSpec, label = "homeGradMid")
    val animBottom by animateColorAsState(palette.gradientBottom, colorSpec, label = "homeGradBottom")
    val animBlurAccent by animateColorAsState(palette.shapeColor, colorSpec, label = "homeBlurAccent")

    val infiniteTransition = rememberInfiniteTransition(label = "home_bg_blur")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRefreshing) 1500 else 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "home_bg_pulse"
    )

    Box(
        modifier = modifier.drawBehind {
            // 1. Full-bleed smooth vertical tonal gradient
            drawRect(
                brush = Brush.verticalGradient(
                    0f to animTop,
                    0.62f to animMid,
                    1f to animBottom
                )
            )
            // 2. Primary blooming radial blur wash behind the expressive emblem
            val primaryCenter = Offset(size.width * 0.5f, size.height * 0.30f)
            val primaryRadius = size.width * (0.85f + 0.12f * pulse)
            drawRect(
                brush = Brush.radialGradient(
                    0f to animBlurAccent.copy(alpha = 0.28f + 0.08f * pulse),
                    0.50f to animTop.copy(alpha = 0.16f + 0.05f * pulse),
                    1f to Color.Transparent,
                    center = primaryCenter,
                    radius = primaryRadius
                )
            )
            // 3. Subtle secondary ambient upper-corner blur wash
            val secondaryCenter = Offset(size.width * (0.18f + 0.08f * pulse), size.height * 0.08f)
            val secondaryRadius = size.width * 0.75f
            drawRect(
                brush = Brush.radialGradient(
                    0f to animBlurAccent.copy(alpha = 0.14f + 0.04f * (1f - pulse)),
                    1f to Color.Transparent,
                    center = secondaryCenter,
                    radius = secondaryRadius
                )
            )
        }
    ) {
        content()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun HomeCanvasContent(
    modifier: Modifier,
    visualState: HomeCanvasVisualState,
    palette: HomeCanvasPalette,
    selectedRegion: SelectedRegionConfig,
    activeAlert: AlertEvent?,
    lastSyncMs: Long?,
    isRefreshing: Boolean,
    onRefreshClick: () -> Unit,
    onRegionChipClick: () -> Unit
) {
    val context = LocalContext.current
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val colorSpec = tween<Color>(durationMillis = 700, easing = FastOutSlowInEasing)
    val animTitleColor by animateColorAsState(palette.titleColor, colorSpec, label = "homeTitleColor")
    val animBodyColor by animateColorAsState(palette.bodyColor, colorSpec, label = "homeBodyColor")
    val animChipBg by animateColorAsState(palette.chipContainer, colorSpec, label = "homeChipBg")
    val animChipFg by animateColorAsState(palette.chipContent, colorSpec, label = "homeChipFg")
    val animShapeColor by animateColorAsState(palette.shapeColor, colorSpec, label = "homeShapeColor")
    val animIconColor by animateColorAsState(palette.iconColor, colorSpec, label = "homeIconColor")
    val animTopBarTitle by animateColorAsState(palette.topBarTitle, colorSpec, label = "homeTopBarTitle")
    val animTopBarSubtitle by animateColorAsState(palette.topBarSubtitle, colorSpec, label = "homeTopBarSubtitle")

    val refreshTransition = rememberInfiniteTransition(label = "home_refresh_spin")
    val refreshIconRotation by refreshTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "refresh_icon_rot"
    )
    val refreshEmblemScale by refreshTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "refresh_emblem_scale"
    )

    val showSubtitle = visualState != HomeCanvasVisualState.NO_REGION &&
        visualState != HomeCanvasVisualState.REFRESHING &&
        lastSyncMs != null

    val showRefreshIcon = visualState != HomeCanvasVisualState.NO_REGION

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Transparent Top Bar (Figma 05, 08, 09, 10, 12-14)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 8.dp)
        ) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.home_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = animTopBarTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AnimatedVisibility(
                    visible = showSubtitle,
                    enter = fadeIn(tween(300)) + expandVertically(),
                    exit = fadeOut(tween(200)) + shrinkVertically()
                ) {
                    lastSyncMs?.let { syncMs ->
                        Text(
                            text = stringResource(
                                R.string.home_updated_at,
                                timeFormatter.format(Date(syncMs))
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = animTopBarSubtitle
                        )
                    }
                }
            }

            if (showRefreshIcon) {
                IconButton(
                    onClick = onRefreshClick,
                    enabled = !isRefreshing,
                    modifier = Modifier.align(Alignment.CenterEnd)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.home_refresh_cd),
                        tint = if (isRefreshing) {
                            animTopBarTitle.copy(alpha = 0.65f)
                        } else {
                            animTopBarTitle
                        },
                        modifier = Modifier.graphicsLayer {
                            rotationZ = if (isRefreshing) refreshIconRotation else 0f
                        }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(if (visualState == HomeCanvasVisualState.NO_REGION) 86.dp else 26.dp))

            // Region pill chip (hidden on No Region)
            if (visualState != HomeCanvasVisualState.NO_REGION) {
                Surface(
                    shape = CircleShape,
                    color = animChipBg,
                    contentColor = animChipFg,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onRegionChipClick)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = selectedRegion.activeRegionName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }

            // Expressive 220dp Shape Emblem with smooth AnimatedContent transition
            Box(
                modifier = Modifier.size(220.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = visualState,
                    transitionSpec = {
                        (fadeIn(tween(420, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.86f,
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 260f)
                            )) togetherWith
                            (fadeOut(tween(300, easing = FastOutSlowInEasing)) +
                                scaleOut(targetScale = 0.90f, animationSpec = tween(300)))
                    },
                    label = "home_emblem_state"
                ) { targetState ->
                    when (targetState) {
                        HomeCanvasVisualState.REFRESHING -> {
                            LoadingIndicator(
                                modifier = Modifier
                                    .size(220.dp)
                                    .graphicsLayer {
                                        scaleX = refreshEmblemScale
                                        scaleY = refreshEmblemScale
                                    },
                                color = animShapeColor,
                                polygons = listOf(
                                    MaterialShapes.SoftBurst,
                                    MaterialShapes.Cookie7Sided,
                                    MaterialShapes.Clover4Leaf
                                )
                            )
                        }
                        HomeCanvasVisualState.NO_REGION -> {
                            ExpressivePolygonBadge(
                                polygon = MaterialShapes.Circle,
                                badgeColor = animShapeColor,
                                modifier = Modifier.size(220.dp)
                            ) {
                                Icon(
                                    imageVector = AirAlertIcons.NotListedLocation,
                                    contentDescription = null,
                                    tint = animIconColor,
                                    modifier = Modifier.size(92.dp)
                                )
                            }
                        }
                        HomeCanvasVisualState.SAFE -> {
                            ExpressivePolygonBadge(
                                polygon = MaterialShapes.Sunny,
                                badgeColor = animShapeColor,
                                modifier = Modifier.size(220.dp)
                            ) {
                                Icon(
                                    imageVector = AirAlertIcons.Shield,
                                    contentDescription = null,
                                    tint = animIconColor,
                                    modifier = Modifier.size(92.dp)
                                )
                            }
                        }
                        HomeCanvasVisualState.RED -> {
                            ExpressivePolygonBadge(
                                polygon = MaterialShapes.SoftBurst,
                                badgeColor = animShapeColor,
                                modifier = Modifier.size(220.dp)
                            ) {
                                Icon(
                                    imageVector = AirAlertIcons.RocketLaunch,
                                    contentDescription = null,
                                    tint = animIconColor,
                                    modifier = Modifier.size(92.dp)
                                )
                            }
                        }
                        HomeCanvasVisualState.YELLOW -> {
                            ExpressivePolygonBadge(
                                polygon = MaterialShapes.Cookie9Sided,
                                badgeColor = animShapeColor,
                                modifier = Modifier.size(220.dp)
                            ) {
                                Icon(
                                    imageVector = AirAlertIcons.Drone2,
                                    contentDescription = null,
                                    tint = animIconColor,
                                    modifier = Modifier.size(92.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            val threatCopy = activeAlert?.let { localizedThreatCopy(context, it) }
            val headlineText = when (visualState) {
                HomeCanvasVisualState.NO_REGION -> stringResource(R.string.home_no_region_title)
                HomeCanvasVisualState.REFRESHING -> stringResource(R.string.home_refreshing_title)
                HomeCanvasVisualState.SAFE -> stringResource(R.string.home_safe_title)
                HomeCanvasVisualState.RED, HomeCanvasVisualState.YELLOW ->
                    threatCopy?.title ?: stringResource(R.string.home_safe_title)
            }
            val bodyText = when (visualState) {
                HomeCanvasVisualState.NO_REGION -> stringResource(R.string.home_no_region_body)
                HomeCanvasVisualState.REFRESHING -> stringResource(R.string.home_refreshing_body)
                HomeCanvasVisualState.SAFE -> stringResource(R.string.home_safe_body)
                HomeCanvasVisualState.RED, HomeCanvasVisualState.YELLOW ->
                    threatCopy?.body ?: stringResource(R.string.home_safe_body)
            }

            AnimatedContent(
                targetState = Triple(visualState, headlineText, bodyText),
                transitionSpec = {
                    (fadeIn(tween(380, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(380, easing = FastOutSlowInEasing)) { it / 10 }) togetherWith
                        fadeOut(tween(220, easing = FastOutSlowInEasing))
                },
                label = "home_status_copy"
            ) { (_, title, body) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Medium,
                        color = animTitleColor,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyLarge,
                        color = animBodyColor,
                        textAlign = TextAlign.Center
                    )
                }
            }

            val levels = activeAlert?.activeAlertLevels.orEmpty()
            if (levels.size > 1 && (visualState == HomeCanvasVisualState.RED || visualState == HomeCanvasVisualState.YELLOW)) {
                Spacer(modifier = Modifier.height(18.dp))
                ActiveLevelsChipRow(levels = levels, palette = palette)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveLevelsChipRow(
    levels: List<ActiveAlertLevel>,
    palette: HomeCanvasPalette
) {
    val context = LocalContext.current
    val semanticColors = rememberSettingsSemanticColors()
    val ordered = remember(levels) {
        levels.sortedByDescending { it.alertLevel == DangerLevel.RED }
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        ordered.forEach { level ->
            val dotColor = if (level.alertLevel == DangerLevel.RED) {
                semanticColors.redDot
            } else {
                semanticColors.yellowDot
            }
            Surface(
                shape = CircleShape,
                color = palette.chipContainer,
                contentColor = palette.chipContent
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = localizedActiveLevelLabel(context, level),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
