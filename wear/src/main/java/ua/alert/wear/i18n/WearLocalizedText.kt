package ua.alert.wear.i18n

import android.content.Context
import ua.alert.shared.AlertEvent
import ua.alert.shared.DangerLevel
import ua.alert.shared.ThreatType
import ua.alert.wear.R

fun wearThreatTitle(context: Context, alert: AlertEvent): String {
    if (!alert.isActive || alert.threatType == ThreatType.ALL_CLEAR) {
        return if (alert.threatType == ThreatType.ALL_CLEAR) {
            context.getString(R.string.wear_all_clear_title)
        } else {
            context.getString(R.string.wear_safe_title)
        }
    }

    return when (alert.threatType) {
        ThreatType.AIR_RAID -> if (alert.dangerLevel == DangerLevel.YELLOW) {
            context.getString(R.string.wear_drone_title)
        } else {
            context.getString(R.string.wear_missile_title)
        }
        ThreatType.ARTILLERY -> context.getString(R.string.wear_artillery_title)
        ThreatType.URBAN_FIGHTS -> context.getString(R.string.wear_urban_title)
        ThreatType.CHEMICAL -> context.getString(R.string.wear_chemical_title)
        ThreatType.NUCLEAR -> context.getString(R.string.wear_nuclear_title)
        ThreatType.ALL_CLEAR -> context.getString(R.string.wear_all_clear_title)
        ThreatType.INFO, ThreatType.UNKNOWN -> context.getString(R.string.wear_unknown_title)
    }
}
