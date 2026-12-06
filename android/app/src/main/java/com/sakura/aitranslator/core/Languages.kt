package com.sakura.aitranslator.core

data class LanguageItem(
    val code: String,
    val label: String,
)

object Languages {
    val SOURCE_LANGUAGES: List<LanguageItem> = listOf(
        LanguageItem("auto", "自动检测"),
        LanguageItem("zh", "中文"),
        LanguageItem("en", "English"),
        LanguageItem("ja", "日本語"),
        LanguageItem("ko", "한국어"),
        LanguageItem("fr", "Français"),
        LanguageItem("de", "Deutsch"),
        LanguageItem("es", "Español"),
        LanguageItem("ru", "Русский"),
        LanguageItem("pt", "Português"),
        LanguageItem("it", "Italiano"),
        LanguageItem("vi", "Tiếng Việt"),
        LanguageItem("th", "ไทย"),
        LanguageItem("ar", "العربية"),
        LanguageItem("hi", "हिन्दी"),
        LanguageItem("id", "Bahasa Indonesia"),
        LanguageItem("tr", "Türkçe"),
        LanguageItem("nl", "Nederlands"),
        LanguageItem("pl", "Polski"),
        LanguageItem("uk", "Українська"),
    )

    val TARGET_LANGUAGES: List<LanguageItem> = SOURCE_LANGUAGES.filter { it.code != "auto" }

    fun displayName(code: String): String =
        SOURCE_LANGUAGES.find { it.code == code }?.label ?: code

    /**
     * The language a text already written in [code] should most naturally be
     * rendered into. Used to reverse the direction when a dictionary query turns
     * out to be already in the target language. `null` = no unambiguous pair.
     */
    fun counterpartLanguage(code: String): String? = when (code) {
        "en" -> "zh"
        "zh" -> "en"
        else -> null
    }

    fun languageNameForPrompt(code: String): String = when (code) {
        "auto" -> "the language automatically detected from the text"
        "zh" -> "Simplified Chinese"
        "en" -> "English"
        "ja" -> "Japanese"
        "ko" -> "Korean"
        "fr" -> "French"
        "de" -> "German"
        "es" -> "Spanish"
        "ru" -> "Russian"
        "pt" -> "Portuguese"
        "it" -> "Italian"
        "vi" -> "Vietnamese"
        "th" -> "Thai"
        "ar" -> "Arabic"
        "hi" -> "Hindi"
        "id" -> "Indonesian"
        "tr" -> "Turkish"
        "nl" -> "Dutch"
        "pl" -> "Polish"
        "uk" -> "Ukrainian"
        else -> code
    }

    fun qwenMtLanguageName(code: String): String = when (code) {
        "auto" -> "auto"
        "zh" -> "Chinese"
        "en" -> "English"
        "ja" -> "Japanese"
        "ko" -> "Korean"
        "fr" -> "French"
        "de" -> "German"
        "es" -> "Spanish"
        "ru" -> "Russian"
        "pt" -> "Portuguese"
        "it" -> "Italian"
        "vi" -> "Vietnamese"
        "th" -> "Thai"
        "ar" -> "Arabic"
        "hi" -> "Hindi"
        "id" -> "Indonesian"
        "tr" -> "Turkish"
        "nl" -> "Dutch"
        "pl" -> "Polish"
        "uk" -> "Ukrainian"
        else -> code
    }
}
