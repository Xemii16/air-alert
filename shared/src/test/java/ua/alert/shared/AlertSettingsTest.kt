package ua.alert.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertSettingsTest {

    @Test
    fun alertPreferences_roundTripSerialization() {
        val original = AlertPreferences(
            vibrationDuration = VibrationDuration.SEC_30,
            vibrationIntensity = VibrationIntensity.SOFT,
            notifyRocketThreat = true,
            notifyDroneThreat = false,
            notifyAllClear = false,
            bypassDnd = false,
            repeatReminderEnabled = false,
            serverOfflineAlertEnabled = false,
            watchShowAlerts = false,
            watchOnlyVibration = true,
            watchSyncDismiss = false,
            language = AppLanguage.EN
        )

        val parsed = AlertPreferences.fromJson(original.toJson())
        assertEquals(original, parsed)
    }

    @Test
    fun alertPreferences_malformedJsonFallsBackToDefaults() {
        val parsed = AlertPreferences.fromJson("{not valid json")
        assertEquals(AlertPreferences(), parsed)
        assertEquals(AlertPreferences(), AlertPreferences.fromJson(null))
        assertEquals(AlertPreferences(), AlertPreferences.fromJson(""))
    }

    @Test
    fun wearServerStatus_roundTripAndFallback() {
        val status = WearServerStatus(
            isAvailable = false,
            isRefreshing = true,
            lastSyncMs = 1_750_000_000_000L
        )
        val parsed = WearServerStatus.fromJson(status.toJson())
        assertEquals(status, parsed)
        assertFalse(parsed.isAvailable)
        assertTrue(parsed.isRefreshing)
        assertEquals(1_750_000_000_000L, parsed.lastSyncMs)

        assertEquals(WearServerStatus(), WearServerStatus.fromJson("invalid"))
    }

    @Test
    fun vibrationDuration_fromStepIndex() {
        assertEquals(VibrationDuration.SEC_15, VibrationDuration.fromStepIndex(0))
        assertEquals(VibrationDuration.SEC_30, VibrationDuration.fromStepIndex(1))
        assertEquals(VibrationDuration.MIN_1, VibrationDuration.fromStepIndex(2))
        assertEquals(VibrationDuration.MIN_2, VibrationDuration.fromStepIndex(3))
        assertEquals(VibrationDuration.MIN_5, VibrationDuration.fromStepIndex(4))
        assertEquals(VibrationDuration.UNTIL_DISMISSED, VibrationDuration.fromStepIndex(5))
        assertEquals(VibrationDuration.MIN_1, VibrationDuration.fromStepIndex(99))
    }

    @Test
    fun appLanguage_fromCode() {
        assertEquals(AppLanguage.EN, AppLanguage.fromCode("en"))
        assertEquals(AppLanguage.EN, AppLanguage.fromCode(" EN "))
        assertEquals(AppLanguage.UK, AppLanguage.fromCode("uk"))
        assertEquals(AppLanguage.UK, AppLanguage.fromCode("ua"))
        assertEquals(AppLanguage.UK, AppLanguage.fromCode(null))
        assertEquals(AppLanguage.UK, AppLanguage.fromCode("de"))
    }
}
