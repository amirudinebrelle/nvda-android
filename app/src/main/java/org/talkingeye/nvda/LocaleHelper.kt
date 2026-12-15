package org.talkingeye.nvda

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * Keeps Talking Eye's Android UI resources, AccessibilityService announcements, and
 * Android TextToSpeech synchronized with NVDA's selected language (default: English).
 */
internal object LocaleHelper {

    private const val PREFS_NAME = "talkingeye_locale"
    private const val KEY_NVDA_LANGUAGE = "nvda_language"
    private const val DEFAULT_LANGUAGE = "en"

    fun savedLanguage(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NVDA_LANGUAGE, DEFAULT_LANGUAGE)
            .orEmpty()
            .ifBlank { DEFAULT_LANGUAGE }

    fun saveLanguage(context: Context, nvdaLang: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NVDA_LANGUAGE, nvdaLang.ifBlank { DEFAULT_LANGUAGE })
            .apply()
    }

    fun toBcp47Tag(nvdaLang: String): String {
        val raw = nvdaLang.trim()
        if (raw.isEmpty() || raw.equals("Windows", ignoreCase = true) || raw.equals("system", ignoreCase = true)) {
            return ""
        }
        return raw.replace('_', '-')
    }

    fun toLocale(context: Context, nvdaLang: String = savedLanguage(context)): Locale {
        val tag = toBcp47Tag(nvdaLang)
        if (tag.isEmpty()) {
            return Locale.getDefault()
        }
        val parsed = Locale.forLanguageTag(tag)
        return if (parsed.language.isNullOrBlank()) Locale.ENGLISH else parsed
    }

    fun isArabic(context: Context): Boolean {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val active = if (!appLocales.isEmpty) {
            appLocales[0]
        } else {
            toLocale(context)
        }
        return (active?.language ?: "").equals("ar", ignoreCase = true)
    }

    fun applyLanguage(context: Context, nvdaLang: String) {
        val normalized = if (nvdaLang.equals("system", ignoreCase = true)) "Windows" else nvdaLang
        saveLanguage(context, normalized)
        val tag = toBcp47Tag(normalized)
        val locales = if (tag.isEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        if (AppCompatDelegate.getApplicationLocales().toLanguageTags() != locales.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    /** Ensure English default on first launch before the user chooses System default or another language. */
    fun ensureInitialLocale(context: Context) {
        val saved = savedLanguage(context)
        if (!saved.equals("Windows", ignoreCase = true) && AppCompatDelegate.getApplicationLocales().isEmpty) {
            applyLanguage(context, saved)
        }
    }

    /**
     * Wrap [context] (for services or non-recreated callers) so `getString` reflects
     * the chosen app locale immediately even before Android recreates the service.
     */
    fun localizedContext(context: Context): Context {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val desired = if (!appLocales.isEmpty) {
            appLocales[0] ?: toLocale(context)
        } else {
            toLocale(context)
        }
        val current = context.resources.configuration.locales.get(0)
        if (current != null && current.toLanguageTag() == desired.toLanguageTag()) {
            return context
        }
        val config = Configuration(context.resources.configuration)
        config.setLocale(desired)
        return context.createConfigurationContext(config)
    }
}
