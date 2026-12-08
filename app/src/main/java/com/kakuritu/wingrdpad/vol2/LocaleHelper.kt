package com.kakuritu.wingrdpad.vol2

import android.content.Context
import android.os.LocaleList

/** Applies the UI language received from WingRDP Display. */
object LocaleHelper {

    const val FOLLOW_SYSTEM = ""
    const val LANGUAGE_JAPANESE = "ja"
    const val LANGUAGE_ENGLISH = "en"
    const val KEY_UI_LANGUAGE = "ui_language"

    private const val PREFS = "settings"

    fun uiLanguage(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_UI_LANGUAGE, FOLLOW_SYSTEM) ?: FOLLOW_SYSTEM

    fun setUiLanguage(context: Context, language: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_LANGUAGE, normalize(language))
            .apply()
    }

    fun normalize(language: String): String {
        val tag = language.trim().lowercase()
        return when {
            tag.startsWith(LANGUAGE_JAPANESE) -> LANGUAGE_JAPANESE
            tag.startsWith(LANGUAGE_ENGLISH) -> LANGUAGE_ENGLISH
            else -> FOLLOW_SYSTEM
        }
    }

    fun wrap(context: Context): Context {
        val language = uiLanguage(context)
        if (language == FOLLOW_SYSTEM) return context
        val config = context.resources.configuration
        config.setLocales(LocaleList.forLanguageTags(language))
        return context.createConfigurationContext(config)
    }
}
