package ua.alert.phone.i18n

import android.content.Context
import ua.alert.phone.R
import ua.alert.shared.ActiveAlertLevel
import ua.alert.shared.AlertEvent
import ua.alert.shared.DangerLevel
import ua.alert.shared.ThreatType
import ua.alert.shared.VibrationDuration
import ua.alert.shared.VibrationIntensity

data class LocalizedThreatCopy(
    val title: String,
    val body: String
)

fun localizedThreatCopy(context: Context, alert: AlertEvent): LocalizedThreatCopy {
    if (!alert.isActive || alert.threatType == ThreatType.ALL_CLEAR) {
        return if (alert.threatType == ThreatType.ALL_CLEAR) {
            LocalizedThreatCopy(
                title = context.getString(R.string.threat_all_clear_title),
                body = context.getString(R.string.threat_all_clear_body)
            )
        } else {
            LocalizedThreatCopy(
                title = context.getString(R.string.home_safe_title),
                body = context.getString(R.string.home_safe_body)
            )
        }
    }

    return when (alert.threatType) {
        ThreatType.AIR_RAID -> {
            if (alert.dangerLevel == DangerLevel.YELLOW || isDroneAlert(alert)) {
                LocalizedThreatCopy(
                    title = context.getString(R.string.threat_drone_title),
                    body = context.getString(R.string.threat_drone_body)
                )
            } else {
                LocalizedThreatCopy(
                    title = context.getString(R.string.threat_missile_title),
                    body = context.getString(R.string.threat_missile_body)
                )
            }
        }
        ThreatType.ARTILLERY -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_artillery_title),
            body = context.getString(R.string.threat_artillery_body)
        )
        ThreatType.URBAN_FIGHTS -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_urban_title),
            body = context.getString(R.string.threat_urban_body)
        )
        ThreatType.CHEMICAL -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_chemical_title),
            body = context.getString(R.string.threat_chemical_body)
        )
        ThreatType.NUCLEAR -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_nuclear_title),
            body = context.getString(R.string.threat_nuclear_body)
        )
        ThreatType.ALL_CLEAR -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_all_clear_title),
            body = context.getString(R.string.threat_all_clear_body)
        )
        ThreatType.INFO, ThreatType.UNKNOWN -> LocalizedThreatCopy(
            title = context.getString(R.string.threat_unknown_title),
            body = context.getString(R.string.threat_unknown_body)
        )
    }
}

fun isDroneAlert(alert: AlertEvent): Boolean {
    if (alert.dangerLevel == DangerLevel.YELLOW && alert.threatType == ThreatType.AIR_RAID) {
        return true
    }
    val reasons = alert.displayReasons().joinToString(" ").lowercase()
    return reasons.contains("uav") || reasons.contains("drone") || reasons.contains("бпла") ||
        reasons.contains("дрон") || reasons.contains("шахед")
}

fun localizedActiveLevelLabel(context: Context, level: ActiveAlertLevel): String {
    val trimmed = level.reason.trim()
    if (trimmed.isNotEmpty()) return trimmed
    return localizedThreatTitleForType(
        context = context,
        threatType = ThreatType.fromApiType(level.alarmType),
        dangerLevel = level.alertLevel
    )
}

fun localizedThreatTitleForType(
    context: Context,
    threatType: ThreatType,
    dangerLevel: DangerLevel
): String {
    return when (threatType) {
        ThreatType.AIR_RAID -> if (dangerLevel == DangerLevel.YELLOW) {
            context.getString(R.string.threat_drone_title)
        } else {
            context.getString(R.string.threat_missile_title)
        }
        ThreatType.ARTILLERY -> context.getString(R.string.threat_artillery_title)
        ThreatType.URBAN_FIGHTS -> context.getString(R.string.threat_urban_title)
        ThreatType.CHEMICAL -> context.getString(R.string.threat_chemical_title)
        ThreatType.NUCLEAR -> context.getString(R.string.threat_nuclear_title)
        ThreatType.ALL_CLEAR -> context.getString(R.string.threat_all_clear_title)
        ThreatType.INFO, ThreatType.UNKNOWN -> context.getString(R.string.threat_unknown_title)
    }
}

fun localizedRegionTypeLabel(context: Context, regionType: String): String {
    return when (regionType.trim().uppercase()) {
        "STATE" -> context.getString(R.string.region_type_state)
        "DISTRICT" -> context.getString(R.string.region_type_district)
        "COMMUNITY" -> context.getString(R.string.region_type_community)
        "CITYORVILLAGE" -> context.getString(R.string.region_type_settlement)
        "CITYDISTRICT" -> context.getString(R.string.region_type_city_district)
        else -> context.getString(R.string.region_type_generic)
    }
}

fun localizedDurationLabel(context: Context, duration: VibrationDuration): String {
    return when (duration) {
        VibrationDuration.SEC_15 -> context.getString(R.string.settings_duration_15s)
        VibrationDuration.SEC_30 -> context.getString(R.string.settings_duration_30s)
        VibrationDuration.MIN_1 -> context.getString(R.string.settings_duration_1m)
        VibrationDuration.MIN_2 -> context.getString(R.string.settings_duration_2m)
        VibrationDuration.MIN_5 -> context.getString(R.string.settings_duration_5m)
        VibrationDuration.UNTIL_DISMISSED -> context.getString(R.string.settings_duration_until_dismiss)
    }
}

fun localizedIntensityLabel(context: Context, intensity: VibrationIntensity): String {
    return when (intensity) {
        VibrationIntensity.SOFT -> context.getString(R.string.settings_intensity_soft)
        VibrationIntensity.MEDIUM -> context.getString(R.string.settings_intensity_medium)
        VibrationIntensity.MAX -> context.getString(R.string.settings_intensity_max)
    }
}
