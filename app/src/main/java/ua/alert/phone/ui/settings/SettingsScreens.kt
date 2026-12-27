package ua.alert.phone.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import ua.alert.phone.R
import ua.alert.phone.i18n.localizedDurationLabel
import ua.alert.phone.i18n.localizedIntensityLabel
import ua.alert.phone.ui.hasDndAccess
import ua.alert.phone.ui.hasNotificationPermission
import ua.alert.phone.ui.isIgnoringBatteryOptimizations
import ua.alert.phone.ui.openAppDetailsSettings
import ua.alert.phone.ui.openBatteryOptimizationSettings
import ua.alert.phone.ui.openDndPolicySettings
import ua.alert.phone.ui.openNotificationSettings
import ua.alert.phone.ui.theme.AirAlertIcons
import ua.alert.phone.ui.theme.rememberSettingsSemanticColors
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AppLanguage
import ua.alert.shared.DangerLevel
import ua.alert.shared.VibrationDuration
import ua.alert.shared.VibrationIntensity

private fun extractHostLabel(rawUrl: String, fallback: String): String {
    if (rawUrl.isBlank()) return fallback
    return try {
        val uri = Uri.parse(rawUrl)
        uri.host?.takeIf { it.isNotBlank() } ?: rawUrl
    } catch (_: Exception) {
        rawUrl
    }
}

private fun readAppVersion(context: Context): Pair<String, Long> {
    return try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val name = info.versionName ?: "2.0.0"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        name to code
    } catch (_: Exception) {
        "2.0.0" to 2L
    }
}

/**
 * Screen 15: Settings Hub
 */
@Composable
fun SettingsHubScreen(
    modifier: Modifier = Modifier,
    preferences: AlertPreferences,
    backendUrl: String,
    connectedWatchName: String?,
    isPhoneTestingVibration: Boolean,
    onTogglePhoneTestVibration: () -> Unit,
    onUpdatePreferences: ((AlertPreferences) -> AlertPreferences) -> Unit,
    onNavigate: (SettingsRoute) -> Unit
) {
    val context = LocalContext.current
    val semanticColors = rememberSettingsSemanticColors()
    val (versionName, _) = remember(context) { readAppVersion(context) }
    val hostLabel = extractHostLabel(backendUrl, stringResource(R.string.settings_server_not_set))
    val isWatchConnected = !connectedWatchName.isNullOrBlank()
    val watchDisplayName = connectedWatchName ?: stringResource(R.string.settings_watch_fallback_name)
    val languageLabel = when (preferences.language) {
        AppLanguage.UK -> stringResource(R.string.language_uk_primary)
        AppLanguage.EN -> stringResource(R.string.language_en_primary)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )

        // Section 1: Vibration & notifications
        Column {
            SettingsSectionHeader(stringResource(R.string.settings_section_vibration))
            SettingsSegmentedContainer {
                // Vibration card (top item)
                Surface(
                    shape = settingsSegmentedShape(0, 2),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SettingsIconCircle(
                                icon = AirAlertIcons.Vibration,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.settings_vibration_title),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = CircleShape,
                                color = if (isPhoneTestingVibration) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                                contentColor = if (isPhoneTestingVibration) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onTogglePhoneTestVibration)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPhoneTestingVibration) {
                                            Icons.Rounded.Stop
                                        } else {
                                            AirAlertIcons.Vibration
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (isPhoneTestingVibration) {
                                            stringResource(R.string.action_stop)
                                        } else {
                                            stringResource(R.string.action_test)
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // 6-stop discrete duration Slider (15s, 30s, 1m, 2m, 5m, Until dismissed)
                        Slider(
                            value = preferences.vibrationDuration.stepIndex.toFloat(),
                            onValueChange = { value ->
                                val next = VibrationDuration.fromStepIndex(value.roundToInt())
                                if (next != preferences.vibrationDuration) {
                                    onUpdatePreferences { it.copy(vibrationDuration = next) }
                                }
                            },
                            valueRange = 0f..5f,
                            steps = 4,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            VibrationDuration.entries.forEach { stop ->
                                val isActive = stop == preferences.vibrationDuration
                                Text(
                                    text = localizedDurationLabel(context, stop),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    },
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.settings_intensity_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )

                        // Connected 3-segment button group for Intensity (Figma 15)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            VibrationIntensity.entries.forEachIndexed { idx, intensity ->
                                val isSelected = preferences.vibrationIntensity == intensity
                                val segShape = when {
                                    isSelected -> RoundedCornerShape(24.dp)
                                    idx == 0 -> RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp)
                                    idx == VibrationIntensity.entries.lastIndex -> RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp)
                                    else -> RoundedCornerShape(6.dp)
                                }
                                Surface(
                                    shape = segShape,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    contentColor = if (isSelected) {
                                        MaterialTheme.colorScheme.onSecondary
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .clip(segShape)
                                        .clickable {
                                            onUpdatePreferences { it.copy(vibrationIntensity = intensity) }
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = localizedIntensityLabel(context, intensity),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Alert notifications sub-screen row
                SettingsNavigationRow(
                    title = stringResource(R.string.settings_alert_notifications_title),
                    icon = Icons.Rounded.NotificationsActive,
                    iconBg = semanticColors.redTileBg,
                    iconTint = semanticColors.redTileFg,
                    shape = settingsSegmentedShape(1, 2),
                    onClick = { onNavigate(SettingsRoute.NOTIFICATIONS) }
                )
            }
        }

        // Section 2: Watches
        Column {
            SettingsSectionHeader(stringResource(R.string.settings_section_watches))
            SettingsNavigationRow(
                title = watchDisplayName,
                subtitle = if (isWatchConnected) null else stringResource(R.string.settings_watch_not_connected),
                icon = Icons.Rounded.Watch,
                iconBg = semanticColors.greenTileBg,
                iconTint = semanticColors.greenTileFg,
                shape = RoundedCornerShape(24.dp),
                trailingExtra = {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (isWatchConnected) {
                                    semanticColors.statusGreen
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            )
                    )
                },
                onClick = { onNavigate(SettingsRoute.WATCH) }
            )
        }

        // Section 3: Server & app
        Column {
            SettingsSectionHeader(stringResource(R.string.settings_section_server_app))
            SettingsSegmentedContainer {
                SettingsNavigationRow(
                    title = stringResource(R.string.settings_server_title),
                    subtitle = hostLabel,
                    icon = Icons.Rounded.Dns,
                    iconBg = semanticColors.greenTileBg,
                    iconTint = semanticColors.greenTileFg,
                    shape = settingsSegmentedShape(0, 4),
                    onClick = { onNavigate(SettingsRoute.SERVER) }
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.settings_server_offline_title),
                    subtitle = stringResource(R.string.settings_server_offline_subtitle),
                    icon = Icons.Rounded.ErrorOutline,
                    iconBg = semanticColors.yellowTileBg,
                    iconTint = semanticColors.yellowTileFg,
                    checked = preferences.serverOfflineAlertEnabled,
                    shape = settingsSegmentedShape(1, 4),
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(serverOfflineAlertEnabled = checked) }
                    }
                )
                SettingsNavigationRow(
                    title = stringResource(R.string.settings_language_title),
                    subtitle = languageLabel,
                    icon = Icons.Rounded.Language,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = settingsSegmentedShape(2, 4),
                    onClick = { onNavigate(SettingsRoute.LANGUAGE) }
                )
                SettingsNavigationRow(
                    title = stringResource(R.string.settings_about_title),
                    subtitle = stringResource(R.string.settings_version_short, versionName),
                    icon = Icons.Rounded.Info,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = settingsSegmentedShape(3, 4),
                    onClick = { onNavigate(SettingsRoute.ABOUT) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Screen 16: Alert Notifications Settings
 */
@Composable
fun AlertNotificationsSettingsScreen(
    modifier: Modifier = Modifier,
    preferences: AlertPreferences,
    onUpdatePreferences: ((AlertPreferences) -> AlertPreferences) -> Unit,
    onBack: () -> Unit
) {
    val semanticColors = rememberSettingsSemanticColors()

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(
            title = stringResource(R.string.settings_alert_notifications_title),
            onBack = onBack
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                SettingsSectionHeader(stringResource(R.string.notif_section_threat_types))
                SettingsSegmentedContainer {
                    SettingsSwitchRow(
                        title = stringResource(R.string.threat_missile_title),
                        icon = AirAlertIcons.RocketLaunch,
                        iconBg = semanticColors.redTileBg,
                        iconTint = semanticColors.redTileFg,
                        checked = preferences.notifyRocketThreat,
                        shape = settingsSegmentedShape(0, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(notifyRocketThreat = checked) }
                        }
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.threat_drone_title),
                        icon = AirAlertIcons.Drone2,
                        iconBg = semanticColors.yellowTileBg,
                        iconTint = semanticColors.yellowTileFg,
                        checked = preferences.notifyDroneThreat,
                        shape = settingsSegmentedShape(1, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(notifyDroneThreat = checked) }
                        }
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.threat_all_clear_title),
                        icon = AirAlertIcons.Shield,
                        iconBg = semanticColors.greenTileBg,
                        iconTint = semanticColors.greenTileFg,
                        checked = preferences.notifyAllClear,
                        shape = settingsSegmentedShape(2, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(notifyAllClear = checked) }
                        }
                    )
                }
            }

            Column {
                SettingsSectionHeader(stringResource(R.string.notif_section_behavior))
                SettingsSegmentedContainer {
                    SettingsSwitchRow(
                        title = stringResource(R.string.perm_dnd_title),
                        subtitle = stringResource(R.string.perm_dnd_subtitle),
                        icon = Icons.Rounded.DoNotDisturbOn,
                        iconBg = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        checked = preferences.bypassDnd,
                        shape = settingsSegmentedShape(0, 2),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(bypassDnd = checked) }
                        }
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.notif_repeat_reminder_title),
                        subtitle = stringResource(R.string.notif_repeat_reminder_subtitle),
                        icon = Icons.Rounded.Schedule,
                        iconBg = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        checked = preferences.repeatReminderEnabled,
                        shape = settingsSegmentedShape(1, 2),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(repeatReminderEnabled = checked) }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Screen 17: Watch Settings
 */
@Composable
fun WatchSettingsScreen(
    modifier: Modifier = Modifier,
    preferences: AlertPreferences,
    connectedWatchName: String?,
    activeDangerLevel: DangerLevel,
    isWatchTestingVibration: Boolean,
    onToggleWatchTestVibration: () -> Unit,
    onUpdatePreferences: ((AlertPreferences) -> AlertPreferences) -> Unit,
    onBack: () -> Unit
) {
    val semanticColors = rememberSettingsSemanticColors()
    val isConnected = !connectedWatchName.isNullOrBlank()
    val watchTitle = connectedWatchName ?: stringResource(R.string.settings_watch_fallback_name)
    val timeLabel = remember { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }

    val dialIcon = when (activeDangerLevel) {
        DangerLevel.RED -> AirAlertIcons.RocketLaunch
        DangerLevel.YELLOW -> AirAlertIcons.Drone2
        DangerLevel.GREEN -> AirAlertIcons.Shield
    }
    val dialIconTint = when (activeDangerLevel) {
        DangerLevel.RED -> Color(0xFFF2B8B5)
        DangerLevel.YELLOW -> Color(0xFFE9C16C)
        DangerLevel.GREEN -> Color(0xFF9CD49F)
    }

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(title = watchTitle, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Live OLED Hardware Watch Hero Card (Figma 17)
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = timeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFEADDFF)
                                )
                                Icon(
                                    imageVector = dialIcon,
                                    contentDescription = null,
                                    tint = dialIconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = watchTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isConnected) semanticColors.statusGreen
                                            else MaterialTheme.colorScheme.outline
                                        )
                                )
                                Text(
                                    text = if (isConnected) {
                                        stringResource(R.string.watch_status_synced)
                                    } else {
                                        stringResource(R.string.watch_status_disconnected)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Button(
                        onClick = onToggleWatchTestVibration,
                        enabled = isConnected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            imageVector = if (isWatchTestingVibration) {
                                Icons.Rounded.Stop
                            } else {
                                AirAlertIcons.Vibration
                            },
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isWatchTestingVibration) {
                                stringResource(R.string.watch_stop_vibration)
                            } else {
                                stringResource(R.string.watch_test_vibration)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Section: Alerts on watch
            Column {
                SettingsSectionHeader(stringResource(R.string.watch_section_alerts))
                SettingsSegmentedContainer {
                    SettingsSwitchRow(
                        title = stringResource(R.string.watch_show_alerts_title),
                        subtitle = stringResource(R.string.watch_show_alerts_subtitle),
                        icon = Icons.Rounded.NotificationsActive,
                        iconBg = semanticColors.redTileBg,
                        iconTint = semanticColors.redTileFg,
                        checked = preferences.watchShowAlerts,
                        shape = settingsSegmentedShape(0, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(watchShowAlerts = checked) }
                        }
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.watch_only_vibration_title),
                        subtitle = stringResource(R.string.watch_only_vibration_subtitle),
                        icon = AirAlertIcons.Vibration,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        checked = preferences.watchOnlyVibration,
                        shape = settingsSegmentedShape(1, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(watchOnlyVibration = checked) }
                        }
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.watch_sync_dismiss_title),
                        subtitle = stringResource(R.string.watch_sync_dismiss_subtitle),
                        icon = Icons.Rounded.CheckCircle,
                        iconBg = semanticColors.greenTileBg,
                        iconTint = semanticColors.greenTileFg,
                        checked = preferences.watchSyncDismiss,
                        shape = settingsSegmentedShape(2, 3),
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(watchSyncDismiss = checked) }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Screens 18 & 19: Alert Server Settings
 */
@Composable
fun ServerSettingsScreen(
    modifier: Modifier = Modifier,
    savedUrl: String,
    isVerifying: Boolean,
    verifyMessage: String?,
    verifySuccess: Boolean?,
    onSaveAndVerify: (String) -> Unit,
    onBack: () -> Unit
) {
    var urlDraft by remember(savedUrl) { mutableStateOf(savedUrl) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        SettingsSubTopBar(
            title = stringResource(R.string.settings_server_title),
            onBack = onBack
        )

        if (isVerifying) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(4.dp),
                strokeCap = StrokeCap.Round,
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = urlDraft,
                onValueChange = { urlDraft = it },
                enabled = !isVerifying,
                label = { Text(stringResource(R.string.server_url_label)) },
                placeholder = { Text(stringResource(R.string.server_url_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!isVerifying && urlDraft.isNotBlank()) onSaveAndVerify(urlDraft)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )

            AnimatedVisibility(visible = verifyMessage != null && !isVerifying) {
                val isOk = verifySuccess == true
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isOk) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    contentColor = if (isOk) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = verifyMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))

            Button(
                onClick = { onSaveAndVerify(urlDraft) },
                enabled = !isVerifying && urlDraft.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                )
            ) {
                Text(
                    text = stringResource(R.string.action_verify_and_save),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Screen 20: About
 */
@Composable
fun AboutSettingsScreen(
    modifier: Modifier = Modifier,
    backendUrl: String,
    connectedWatchName: String?,
    onNavigate: (SettingsRoute) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val semanticColors = rememberSettingsSemanticColors()
    val (versionName, versionCode) = remember(context) { readAppVersion(context) }
    val watchName = connectedWatchName ?: stringResource(R.string.settings_watch_fallback_name)
    val hostLabel = extractHostLabel(backendUrl, stringResource(R.string.settings_server_not_set))

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(
            title = stringResource(R.string.settings_about_title),
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                SettingsSectionHeader(stringResource(R.string.about_section_info))
                SettingsSegmentedContainer {
                    SettingsNavigationRow(
                        title = stringResource(R.string.about_watch_app_title),
                        subtitle = stringResource(R.string.about_watch_app_subtitle, watchName, versionName),
                        icon = Icons.Rounded.Watch,
                        iconBg = semanticColors.greenTileBg,
                        iconTint = semanticColors.greenTileFg,
                        shape = settingsSegmentedShape(0, 4),
                        showChevron = false
                    )
                    SettingsNavigationRow(
                        title = stringResource(R.string.permissions_title),
                        subtitle = stringResource(R.string.about_permissions_subtitle),
                        icon = AirAlertIcons.Shield,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = settingsSegmentedShape(1, 4),
                        onClick = { onNavigate(SettingsRoute.PERMISSIONS) }
                    )
                    SettingsNavigationRow(
                        title = stringResource(R.string.about_alert_source_title),
                        subtitle = hostLabel,
                        icon = Icons.Rounded.Dns,
                        iconBg = semanticColors.greenTileBg,
                        iconTint = semanticColors.greenTileFg,
                        shape = settingsSegmentedShape(2, 4),
                        showChevron = false
                    )
                    SettingsNavigationRow(
                        title = stringResource(R.string.about_licenses_title),
                        icon = Icons.Rounded.Info,
                        iconBg = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = settingsSegmentedShape(3, 4),
                        onClick = { onNavigate(SettingsRoute.LICENSES) }
                    )
                }
            }

            Text(
                text = stringResource(R.string.settings_version_full, versionName, versionCode),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }
    }
}

/**
 * Screen 21: Permissions & Battery (from About)
 */
@Composable
fun PermissionsSettingsScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val semanticColors = rememberSettingsSemanticColors()

    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var dndAccessGranted by remember { mutableStateOf(hasDndAccess(context)) }
    var batteryUnrestricted by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }

    fun refresh() {
        notificationsGranted = hasNotificationPermission(context)
        dndAccessGranted = hasDndAccess(context)
        batteryUnrestricted = isIgnoringBatteryOptimizations(context)
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { refresh() }
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(
            title = stringResource(R.string.permissions_title),
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                SettingsSectionHeader(stringResource(R.string.perm_system_section))
                SettingsSegmentedContainer {
                    PermissionStatusRow(
                        title = stringResource(R.string.perm_notifications_title),
                        icon = Icons.Rounded.NotificationsActive,
                        granted = notificationsGranted,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(0, 2),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings(context)
                            }
                        }
                    )
                    PermissionStatusRow(
                        title = stringResource(R.string.perm_dnd_title),
                        icon = Icons.Rounded.DoNotDisturbOn,
                        granted = dndAccessGranted,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(1, 2),
                        onClick = { openDndPolicySettings(context) }
                    )
                }
            }

            Column {
                SettingsSectionHeader(stringResource(R.string.perm_battery_section))
                SettingsSegmentedContainer {
                    PermissionStatusRow(
                        title = stringResource(R.string.perm_battery_title),
                        icon = AirAlertIcons.Shield,
                        granted = batteryUnrestricted,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(0, 2),
                        onClick = { openBatteryOptimizationSettings(context) }
                    )
                    PermissionStatusRow(
                        title = stringResource(R.string.perm_autostart_title),
                        icon = Icons.Rounded.Refresh,
                        granted = batteryUnrestricted,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(1, 2),
                        onClick = { openAppDetailsSettings(context) }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Button(
                onClick = { openAppDetailsSettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(
                    text = stringResource(R.string.action_open_system_settings),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    granted: Boolean,
    checkColor: Color,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    SettingsNavigationRow(
        title = title,
        icon = icon,
        iconBg = MaterialTheme.colorScheme.secondaryContainer,
        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = shape,
        showChevron = !granted,
        trailingExtra = if (granted) {
            {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = checkColor,
                    modifier = Modifier.size(22.dp)
                )
            }
        } else {
            null
        },
        onClick = onClick
    )
}

private data class OpenSourceLibrary(
    val name: String,
    val licenseResId: Int,
    val summaryResId: Int
)

/**
 * Screen 22: Open Source Licenses
 */
@Composable
fun LicensesSettingsScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val libraries = remember {
        listOf(
            OpenSourceLibrary(
                "Jetpack Compose & Material 3",
                R.string.license_apache_2,
                R.string.license_apache_summary
            ),
            OpenSourceLibrary(
                "Kotlin Coroutines & Serialization",
                R.string.license_apache_2,
                R.string.license_apache_summary
            ),
            OpenSourceLibrary(
                "OkHttp & Retrofit",
                R.string.license_apache_2,
                R.string.license_apache_summary
            ),
            OpenSourceLibrary(
                "Google Play Services Wearable",
                R.string.license_android_sdk,
                R.string.license_sdk_summary
            ),
            OpenSourceLibrary(
                "Material Symbols",
                R.string.license_apache_2,
                R.string.license_apache_summary
            )
        )
    }
    var selectedLib by remember { mutableStateOf<OpenSourceLibrary?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(
            title = stringResource(R.string.about_licenses_title),
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SettingsSectionHeader(stringResource(R.string.licenses_section_android))
            SettingsSegmentedContainer {
                libraries.forEachIndexed { idx, lib ->
                    SettingsNavigationRow(
                        title = lib.name,
                        subtitle = stringResource(lib.licenseResId),
                        shape = settingsSegmentedShape(idx, libraries.size),
                        onClick = { selectedLib = lib }
                    )
                }
            }
        }
    }

    selectedLib?.let { lib ->
        AlertDialog(
            onDismissRequest = { selectedLib = null },
            title = { Text(lib.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(lib.licenseResId),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(lib.summaryResId),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedLib = null }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
}

/**
 * Screen 23: Language Selection (Ukrainian / English)
 */
@Composable
fun LanguageSettingsScreen(
    modifier: Modifier = Modifier,
    currentLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
    onBack: () -> Unit
) {
    val semanticColors = rememberSettingsSemanticColors()

    Column(modifier = modifier.fillMaxSize()) {
        SettingsSubTopBar(
            title = stringResource(R.string.settings_language_title),
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column {
                SettingsSectionHeader(stringResource(R.string.language_section_title))
                SettingsSegmentedContainer {
                    LanguageOptionRow(
                        code = "UA",
                        primaryTitle = stringResource(R.string.language_uk_primary),
                        secondaryTitle = stringResource(R.string.language_uk_secondary),
                        selected = currentLanguage == AppLanguage.UK,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(0, 2),
                        onClick = { onSelectLanguage(AppLanguage.UK) }
                    )
                    LanguageOptionRow(
                        code = "EN",
                        primaryTitle = stringResource(R.string.language_en_primary),
                        secondaryTitle = stringResource(R.string.language_en_secondary),
                        selected = currentLanguage == AppLanguage.EN,
                        checkColor = semanticColors.statusGreen,
                        shape = settingsSegmentedShape(1, 2),
                        onClick = { onSelectLanguage(AppLanguage.EN) }
                    )
                }
            }

            Text(
                text = stringResource(R.string.language_supporting_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }
    }
}

@Composable
private fun LanguageOptionRow(
    code: String,
    primaryTitle: String,
    secondaryTitle: String,
    selected: Boolean,
    checkColor: Color,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val rowBg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val rowFg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val badgeBg = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val badgeFg = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        shape = shape,
        color = rowBg,
        contentColor = rowFg,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeFg
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primaryTitle,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
                Text(
                    text = secondaryTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = rowFg.copy(alpha = if (selected) 0.85f else 0.72f)
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = checkColor,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
