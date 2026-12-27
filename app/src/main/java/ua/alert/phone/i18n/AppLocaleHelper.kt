package ua.alert.phone.i18n

import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.shared.AlertPreferences
import ua.alert.shared.AppLanguage

object AppLocaleHelper {

    fun readSavedLanguage(context: Context): AppLanguage {
        val prefs = context.getSharedPreferences(
            AppPreferencesRepository.PREFS_NAME,
            Context.MODE_PRIVATE
        )
        val savedCode = prefs.getString(AppPreferencesRepository.KEY_LANGUAGE_CODE, null)
        if (!savedCode.isNullOrBlank()) {
            return AppLanguage.fromCode(savedCode)
        }
        val json = prefs.getString(AppPreferencesRepository.KEY_PREFERENCES_JSON, null)
        if (!json.isNullOrBlank()) {
            return AlertPreferences.fromJson(json).language
        }
        return if (Locale.getDefault().language.equals("en", ignoreCase = true)) {
            AppLanguage.EN
        } else {
            AppLanguage.UK
        }
    }

    fun wrapContext(
        base: Context,
        language: AppLanguage = readSavedLanguage(base)
    ): Context {
        val locale = Locale.forLanguageTag(language.code)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
