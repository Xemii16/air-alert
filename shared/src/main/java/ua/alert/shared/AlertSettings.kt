package ua.alert.shared

import org.json.JSONObject

enum class AppLanguage(val code: String) {
    UK("uk"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage {
            return when (code?.trim()?.lowercase()) {
                "en" -> EN
                "uk", "ua" -> UK
                else -> UK
            }
        }
    }
}

enum class VibrationIntensity(val amplitude: Int) {
    SOFT(90),
    MEDIUM(175),
    MAX(255);

    companion object {
        fun fromName(name: String?): VibrationIntensity {
            return entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: MAX
        }
    }
}

enum class VibrationDuration(val seconds: Int, val stepIndex: Int) {
    SEC_15(15, 0),
    SEC_30(30, 1),
    MIN_1(60, 2),
    MIN_2(120, 3),
    MIN_5(300, 4),
    UNTIL_DISMISSED(0, 5);

    companion object {
        fun fromStepIndex(index: Int): VibrationDuration {
            return entries.firstOrNull { it.stepIndex == index } ?: MIN_1
        }

        fun fromName(name: String?): VibrationDuration {
            return entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: MIN_1
        }
    }
}

data class AlertPreferences(
    val vibrationDuration: VibrationDuration = VibrationDuration.MIN_1,
    val vibrationIntensity: VibrationIntensity = VibrationIntensity.MAX,
    val notifyRocketThreat: Boolean = true,
    val notifyDroneThreat: Boolean = true,
    val notifyAllClear: Boolean = true,
    val bypassDnd: Boolean = true,
    val repeatReminderEnabled: Boolean = true,
    val serverOfflineAlertEnabled: Boolean = true,
    val watchShowAlerts: Boolean = true,
    val watchOnlyVibration: Boolean = false,
    val watchSyncDismiss: Boolean = true,
    val language: AppLanguage = AppLanguage.UK
) {
    fun toJson(): String {
        return JSONObject().apply {
            put("vibrationDuration", vibrationDuration.name)
            put("vibrationIntensity", vibrationIntensity.name)
            put("notifyRocketThreat", notifyRocketThreat)
            put("notifyDroneThreat", notifyDroneThreat)
            put("notifyAllClear", notifyAllClear)
            put("bypassDnd", bypassDnd)
            put("repeatReminderEnabled", repeatReminderEnabled)
            put("serverOfflineAlertEnabled", serverOfflineAlertEnabled)
            put("watchShowAlerts", watchShowAlerts)
            put("watchOnlyVibration", watchOnlyVibration)
            put("watchSyncDismiss", watchSyncDismiss)
            put("language", language.code)
        }.toString()
    }

    companion object {
        fun fromJson(jsonStr: String?): AlertPreferences {
            if (jsonStr.isNullOrBlank()) return AlertPreferences()
            return try {
                val obj = JSONObject(jsonStr)
                AlertPreferences(
                    vibrationDuration = VibrationDuration.fromName(obj.optString("vibrationDuration", "")),
                    vibrationIntensity = VibrationIntensity.fromName(obj.optString("vibrationIntensity", "")),
                    notifyRocketThreat = obj.optBoolean("notifyRocketThreat", true),
                    notifyDroneThreat = obj.optBoolean("notifyDroneThreat", true),
                    notifyAllClear = obj.optBoolean("notifyAllClear", true),
                    bypassDnd = obj.optBoolean("bypassDnd", true),
                    repeatReminderEnabled = obj.optBoolean("repeatReminderEnabled", true),
                    serverOfflineAlertEnabled = obj.optBoolean("serverOfflineAlertEnabled", true),
                    watchShowAlerts = obj.optBoolean("watchShowAlerts", true),
                    watchOnlyVibration = obj.optBoolean("watchOnlyVibration", false),
                    watchSyncDismiss = obj.optBoolean("watchSyncDismiss", true),
                    language = AppLanguage.fromCode(obj.optString("language", AppLanguage.UK.code))
                )
            } catch (_: Exception) {
                AlertPreferences()
            }
        }
    }
}

data class WearServerStatus(
    val isAvailable: Boolean = true,
    val isRefreshing: Boolean = false,
    val lastSyncMs: Long = 0L
) {
    fun toJson(): String {
        return JSONObject().apply {
            put("isAvailable", isAvailable)
            put("isRefreshing", isRefreshing)
            put("lastSyncMs", lastSyncMs)
        }.toString()
    }

    companion object {
        fun fromJson(jsonStr: String?): WearServerStatus {
            if (jsonStr.isNullOrBlank()) return WearServerStatus()
            return try {
                val obj = JSONObject(jsonStr)
                WearServerStatus(
                    isAvailable = obj.optBoolean("isAvailable", true),
                    isRefreshing = obj.optBoolean("isRefreshing", false),
                    lastSyncMs = obj.optLong("lastSyncMs", 0L)
                )
            } catch (_: Exception) {
                WearServerStatus()
            }
        }
    }
}
