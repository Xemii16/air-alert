package ua.alert.wear.data

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AppLanguage
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.WearServerStatus

class WearStateStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _isPhoneConfigured = MutableStateFlow(loadIsPhoneConfigured())
    val isPhoneConfigured: StateFlow<Boolean> = _isPhoneConfigured.asStateFlow()

    private val _selectedRegion = MutableStateFlow(loadSelectedRegion())
    val selectedRegion: StateFlow<SelectedRegionConfig> = _selectedRegion.asStateFlow()

    private val _preferences = MutableStateFlow(loadPreferences())
    val preferences: StateFlow<AlertPreferences> = _preferences.asStateFlow()

    private val _language = MutableStateFlow(loadLanguage())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _serverStatus = MutableStateFlow(loadServerStatus())
    val serverStatus: StateFlow<WearServerStatus> = _serverStatus.asStateFlow()

    private val _currentAlert = MutableStateFlow(loadCurrentAlert())
    val currentAlert: StateFlow<AlertEvent?> = _currentAlert.asStateFlow()

    private val _isTestingVibration = MutableStateFlow(false)
    val isTestingVibration: StateFlow<Boolean> = _isTestingVibration.asStateFlow()

    private fun loadIsPhoneConfigured(): Boolean {
        return if (prefs.contains(KEY_PHONE_CONFIGURED)) {
            prefs.getBoolean(KEY_PHONE_CONFIGURED, false)
        } else {
            prefs.contains(KEY_SYNCED_REGION)
        }
    }

    private fun loadSelectedRegion(): SelectedRegionConfig {
        val raw = prefs.getString(KEY_SYNCED_REGION, null) ?: return SelectedRegionConfig()
        return SelectedRegionConfig.fromJson(raw)
    }

    private fun loadPreferences(): AlertPreferences {
        val raw = prefs.getString(KEY_SYNCED_PREFERENCES, null)
        return AlertPreferences.fromJson(raw)
    }

    private fun loadLanguage(): AppLanguage {
        val code = prefs.getString(KEY_SYNCED_LANGUAGE, null)
        if (!code.isNullOrBlank()) return AppLanguage.fromCode(code)
        val rawPrefs = prefs.getString(KEY_SYNCED_PREFERENCES, null)
        if (!rawPrefs.isNullOrBlank()) return AlertPreferences.fromJson(rawPrefs).language
        return if (Locale.getDefault().language.equals("en", ignoreCase = true)) {
            AppLanguage.EN
        } else {
            AppLanguage.UK
        }
    }

    private fun loadServerStatus(): WearServerStatus {
        val raw = prefs.getString(KEY_SERVER_STATUS, null)
        return WearServerStatus.fromJson(raw)
    }

    private fun loadCurrentAlert(): AlertEvent? {
        val raw = prefs.getString(KEY_CURRENT_ALERT, null) ?: return null
        return try {
            AlertEvent.fromJson(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun setPhoneConfigured(configured: Boolean) {
        prefs.edit().putBoolean(KEY_PHONE_CONFIGURED, configured).apply()
        _isPhoneConfigured.value = configured
    }

    fun setSelectedRegion(region: SelectedRegionConfig) {
        prefs.edit()
            .putString(KEY_SYNCED_REGION, region.toJson())
            .putBoolean(KEY_PHONE_CONFIGURED, true)
            .apply()
        _selectedRegion.value = region
        _isPhoneConfigured.value = true
    }

    fun setPreferences(alertPreferences: AlertPreferences) {
        prefs.edit()
            .putString(KEY_SYNCED_PREFERENCES, alertPreferences.toJson())
            .putString(KEY_SYNCED_LANGUAGE, alertPreferences.language.code)
            .apply()
        _preferences.value = alertPreferences
        _language.value = alertPreferences.language
    }

    fun setLanguage(appLanguage: AppLanguage) {
        val updatedPrefs = _preferences.value.copy(language = appLanguage)
        prefs.edit()
            .putString(KEY_SYNCED_LANGUAGE, appLanguage.code)
            .putString(KEY_SYNCED_PREFERENCES, updatedPrefs.toJson())
            .apply()
        _preferences.value = updatedPrefs
        _language.value = appLanguage
    }

    fun setServerStatus(status: WearServerStatus) {
        prefs.edit().putString(KEY_SERVER_STATUS, status.toJson()).apply()
        _serverStatus.value = status
    }

    fun setCurrentAlert(event: AlertEvent?) {
        if (event == null) {
            prefs.edit().remove(KEY_CURRENT_ALERT).apply()
        } else {
            prefs.edit().putString(KEY_CURRENT_ALERT, event.toJson()).apply()
        }
        _currentAlert.value = event
    }

    fun setTestingVibration(testing: Boolean) {
        _isTestingVibration.value = testing
    }

    companion object {
        const val PREFS_NAME = "wear_schedule_prefs"
        const val KEY_SYNCED_REGION = "synced_region_json"
        const val KEY_PHONE_CONFIGURED = "is_phone_configured"
        const val KEY_SYNCED_PREFERENCES = "synced_preferences_json"
        const val KEY_SYNCED_LANGUAGE = "synced_language_code"
        const val KEY_SERVER_STATUS = "synced_server_status_json"
        const val KEY_CURRENT_ALERT = "current_alert_event_json"

        @Volatile
        private var INSTANCE: WearStateStore? = null

        fun getInstance(context: Context): WearStateStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: WearStateStore(context).also { INSTANCE = it }
            }
        }
    }
}
