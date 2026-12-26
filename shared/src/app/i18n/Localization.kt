package app.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.intl.Locale
import cafe.adriel.lyricist.Lyricist

/**
 * Holds the app's display language in one place.
 *
 * Composables read [strings]. Code outside a composable reads [Localization.strings]. Both come
 * from the same [Lyricist], so a language change updates the whole app at once, with no restart.
 *
 * The layout stays left to right in every language, Arabic included. Only the words change.
 * This is a deliberate choice.
 */
object Localization {

    /** The only instance. Composables get it through [ProvideAppStrings] at the root. */
    val lyricist: Lyricist<AppStrings> = Lyricist(Locales.En, offeredStrings)

    /** Strings for code that is not a composable: the protocol, the engines, notifications. */
    val strings: AppStrings get() = lyricist.strings

    /**
     * The language tag of the device. [Lyricist] shows English when the app does not offer that
     * language.
     */
    fun deviceLanguage(): String = Locale.current.toLanguageTag()

    /**
     * Applies a saved language preference. A blank value means "follow the device", whose language
     * is [device]. The language setting stores a blank value when nothing is chosen.
     */
    fun apply(saved: String, device: String = deviceLanguage()) {
        lyricist.languageTag = saved.ifBlank { device }
    }
}

/**
 * The strings of every language that the app offers, by language code. The list is `language_codes`
 * in `strings_untranslatable.xml`. A language folder that is not on the list is still unfinished, so
 * no user sees it.
 */
internal val offeredStrings: Map<String, AppStrings> = appStrings.filterKeys { it in EnAppStrings.languageCodes }

/** The strings of the current language. The whole subtree re-reads them when it changes. */
val strings: AppStrings
    @Composable @ReadOnlyComposable get() = LocalAppStrings.current
