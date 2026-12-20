package com.mobilecomputing.manual_data_logger.ui

import android.content.Context
import androidx.core.content.edit

/** Keeps the language chosen in the settings. Read before the first screen is drawn, so it is synchronous. */
object LanguagePrefs {
    private const val FILE = "ui"
    private const val KEY = "language"

    fun load(context: Context) {
        AppLanguage.current = Language.of(prefs(context).getString(KEY, null))
    }

    fun save(context: Context, language: Language) {
        AppLanguage.current = language
        prefs(context).edit { putString(KEY, language.tag) }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
