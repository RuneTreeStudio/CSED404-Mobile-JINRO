package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * The languages of the UI. English unless the user picks French in the settings, whatever the phone's language.
 *
 * @property tag how it is saved
 * @property label its name in itself, as the settings offer it
 * @property locale for numbers and dates: British English, with a decimal point; French, with a comma
 */
enum class Language(val tag: String, val label: String, val locale: Locale) {
    EN("en", "English", Locale.UK),
    FR("fr", "Français", Locale.FRANCE);

    companion object {
        fun of(tag: String?): Language = entries.find { it.tag == tag } ?: EN
    }
}

/**
 * The language the UI is shown in, saved by [LanguagePrefs]. A Compose state: whatever text a composable reads through
 * [tr] is shown again in the other language as soon as it changes, without restarting anything.
 */
object AppLanguage {
    var current: Language by mutableStateOf(Language.EN)
}

val isFrench: Boolean get() = AppLanguage.current == Language.FR

/** For numbers and dates in the language of the UI. */
val uiLocale: Locale get() = AppLanguage.current.locale

/** The text in the language of the UI. Each one is written in both, side by side, so that neither is forgotten. */
fun tr(en: String, fr: String): String = if (isFrench) fr else en

/** e.g. "1 log", "3 logs". In English only one is singular; in French zero is too. */
fun count(n: Int, one: String, many: String) = "$n ${if (n == 1 || (isFrench && n == 0)) one else many}"

// Words found on many screens.

fun cancelLabel() = tr("Cancel", "Annuler")

fun deleteLabel() = tr("Delete", "Supprimer")

fun confirmLabel() = tr("Confirm", "Valider")

fun stopLabel() = tr("Stop", "Arrêter")

fun backToListLabel() = tr("Back to the list", "Revenir à la liste")

fun backLabel() = tr("Back", "Retour")
