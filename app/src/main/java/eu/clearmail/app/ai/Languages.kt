package eu.clearmail.app.ai

import java.util.Locale

/** To translate into, as tags: the languages of the clear apps. */
val languages = listOf("ar", "de", "en", "es", "fr", "hi", "id", "it", "nl", "pl", "pt", "ru", "sl", "tr", "uk", "zh-Hans", "zh-Hant")

private val traditional = setOf("TW", "HK", "MO")

/** In the language itself, so that everybody finds their own. */
fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
}

/** Before the user has chosen a language to write in: English, for others German. */
fun firstLanguageToWrite(locale: Locale): String = if (languageOfApp(locale) == "en") "de" else "en"

/** For the request to the AI. */
internal fun englishName(tag: String): String = Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH)

/** The entry of [languages] that fits, else English. */
fun languageOfApp(locale: Locale): String {
    val language = Locale.forLanguageTag(locale.toLanguageTag()).toLanguageTag().substringBefore('-') // "id", not the old "in"
    val tag = when {
        language != "zh" -> language
        locale.script == "Hant" || (locale.script.isEmpty() && locale.country in traditional) -> "zh-Hant"
        else -> "zh-Hans"
    }
    return tag.takeIf { it in languages } ?: "en"
}
