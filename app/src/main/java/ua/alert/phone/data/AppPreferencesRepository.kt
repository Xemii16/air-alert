package ua.alert.phone.data

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AppLanguage

class AppPreferencesRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyBackendPrefs: SharedPreferences =
        appContext.getSharedPreferences(LEGACY_BACKEND_PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(loadPreferences())
    val preferences: StateFlow<AlertPreferences> = _preferences.asStateFlow()

    private val _isOnboardingCompleted = MutableStateFlow(loadOnboardingCompleted())
    val isOnboardingCompleted: StateFlow<Boolean> = _isOnboardingCompleted.asStateFlow()

    private fun loadPreferences(): AlertPreferences {
        val raw = prefs.getString(KEY_PREFERENCES_JSON, null)
        if (!raw.isNullOrBlank()) {
            return AlertPreferences.fromJson(raw)
        }
        val initialLanguage = if (Locale.getDefault().language.equals("en", ignoreCase = true)) {
            AppLanguage.EN
        } else {
            AppLanguage.UK
        }
        return AlertPreferences(language = initialLanguage)
    }

    private fun loadOnboardingCompleted(): Boolean {
        if (prefs.contains(KEY_ONBOARDING_COMPLETED)) {
            return prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        }
        // Upgrade compatibility: users who already finished server setup before this redesign
        // skip the new permissions step on launch.
        val alreadyConfigured = legacyBackendPrefs.getBoolean(KEY_LEGACY_SERVER_CONFIGURED, false)
        if (alreadyConfigured) {
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, true).apply()
            return true
        }
        return false
    }

    fun update(transform: (AlertPreferences) -> AlertPreferences): AlertPreferences {
        val next = transform(_preferences.value)
        prefs.edit()
            .putString(KEY_PREFERENCES_JSON, next.toJson())
            .putString(KEY_LANGUAGE_CODE, next.language.code)
            .apply()
        _preferences.value = next
        return next
    }

    fun setLanguage(language: AppLanguage): AlertPreferences {
        return update { it.copy(language = language) }
    }

    fun markOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, completed).apply()
        _isOnboardingCompleted.value = completed
    }

    companion object {
        const val PREFS_NAME = "air_alert_preferences"
        const val KEY_PREFERENCES_JSON = "alert_preferences_json"
        const val KEY_LANGUAGE_CODE = "app_language_code"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val LEGACY_BACKEND_PREFS_NAME = "air_alert_backend_prefs"
        private const val KEY_LEGACY_SERVER_CONFIGURED = "is_server_configured"

        @Volatile
        private var INSTANCE: AppPreferencesRepository? = null

        fun getInstance(context: Context): AppPreferencesRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppPreferencesRepository(context).also { INSTANCE = it }
            }
        }
    }
}
