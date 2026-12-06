package com.sakura.aitranslator.core

object Prompts {
    private val DISQUALIFY_PUNCT = setOf(
        '.', ',', '!', '?', ';', ':', '"', '(', ')', '[', ']', '{', '}', '。', '，', '！', '？'
    )

    fun isDictionaryQuery(text: String, sourceLang: String, targetLang: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.contains('\n') || trimmed.length > 42) {
            return false
        }
        if (targetLang == sourceLang) return false
        if (trimmed.contains("://") || trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('=')) {
            return false
        }
        if (trimmed.any { it in DISQUALIFY_PUNCT }) {
            return false
        }
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 3) return false
        val hasAsciiAlpha = trimmed.any { it in 'a'..'z' || it in 'A'..'Z' }
        val allWordLike = words.all { word ->
            word.all { ch ->
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '\''
            }
        }
        return hasAsciiAlpha && allWordLike
    }

    fun buildDictionaryPrompt(
        sourceLang: String,
        targetLang: String,
        supplementary: String,
        glossary: Map<String, String>?,
    ): String {
        val source = Languages.languageNameForPrompt(sourceLang)
        val target = Languages.languageNameForPrompt(targetLang)
        val sourceClause = if (sourceLang == "auto") {
            "Auto-detect the source language of the word/phrase."
        } else {
            "The source language is $source."
        }
        val swapClause = dictionarySwapClause(sourceLang, targetLang)

        val sb = StringBuilder(
            "You are a concise, authoritative bilingual dictionary assistant. " +
                "$sourceClause Explain the user's word or short phrase in $target. " +
                swapClause +
                "Format the answer cleanly in Markdown using this structure:\n" +
                "## <Headword> `/IPA or phonetic/`\n" +
                "(omit the phonetic part if not applicable)\n\n" +
                "### <Definitions heading in the explanation language, e.g. 释义 or Definitions>\n" +
                "- **pos.** concise definitions (one bullet per part of speech, e.g. `- **n.** 汉语；中文`)\n\n" +
                "### <Examples heading in the explanation language, e.g. 例句 or Examples>\n" +
                "- Natural example sentence\n" +
                "  Translation in the explanation language\n\n" +
                "### <Collocations heading in the explanation language, e.g. 常用搭配 or Collocations> (omit section if not helpful)\n" +
                "- `collocation` — brief meaning\n\n" +
                "Output only the final dictionary entry wrapped in <final_translation> and </final_translation> tags. " +
                "Keep any reasoning outside those tags."
        )

        val extra = supplementary.trim()
        if (extra.isNotEmpty()) {
            sb.append("\n\nAdditional instructions from the user:\n").append(extra)
        }
        if (!glossary.isNullOrEmpty()) {
            val pairs = glossary.entries.take(ConfigConstants.GLOSSARY_MAX)
                .joinToString("; ") { (k, v) -> "$k → $v" }
            sb.append("\n\nGlossary — honor these fixed translations:\n").append(pairs)
        }
        return sb.toString()
    }

    fun buildSystemPrompt(
        sourceLang: String,
        targetLang: String,
        supplementary: String,
        vision: Boolean,
        glossary: Map<String, String>?,
    ): String {
        val source = Languages.languageNameForPrompt(sourceLang)
        val target = Languages.languageNameForPrompt(targetLang)
        val swapClause = directionSwapClause(sourceLang, targetLang, source, target)

        val sb = StringBuilder(
            if (vision) {
                val srcPart = if (sourceLang != "auto") {
                    " (expected source language: $source)"
                } else {
                    ", auto-detect the source language"
                }
                "You are a professional translator with vision capabilities. " +
                    "Read all readable text in the provided image$srcPart, then translate it into $target. " +
                    "$swapClause " +
                    "Output only the final translation text, never your reasoning, " +
                    "analysis, or thinking process. " +
                    "Wrap the final translation in <final_translation> and " +
                    "</final_translation> tags. Only the text between these tags is " +
                    "delivered to the user; keep any reasoning outside them. " +
                    "Preserve structure, line breaks, numbers, code, URLs, and proper nouns when appropriate. " +
                    "Do not add explanations, notes, quotes, or labels."
            } else {
                val sourceClause = if (sourceLang == "auto") {
                    "Auto-detect the source language of the input."
                } else {
                    "The source language is $source."
                }
                "You are a professional translator. " +
                    "$sourceClause Translate the user's text into $target. " +
                    "$swapClause " +
                    "Output only the final translation text, never your reasoning, " +
                    "analysis, or thinking process. " +
                    "Wrap the final translation in <final_translation> and " +
                    "</final_translation> tags. Only the text between these tags is " +
                    "delivered to the user; keep any reasoning outside them. " +
                    "Preserve meaning, tone, formatting, code blocks, URLs, and placeholders. " +
                    "Do not add explanations, notes, quotes, or labels."
            }
        )

        val extra = supplementary.trim()
        if (extra.isNotEmpty()) {
            sb.append("\n\nAdditional instructions from the user:\n").append(extra)
        }
        if (!glossary.isNullOrEmpty()) {
            val pairs = glossary.entries.take(ConfigConstants.GLOSSARY_MAX)
                .joinToString("; ") { (k, v) -> "$k → $v" }
            sb.append(
                "\n\nGlossary — always render these terms exactly as given " +
                    "(never translate them differently):\n"
            ).append(pairs)
        }
        return sb.toString()
    }

    private fun directionSwapClause(sourceLang: String, targetLang: String, source: String, target: String): String {
        val reverseTo = when {
            sourceLang == "auto" -> "the most likely intended language " +
                "(English if the text is Chinese; Simplified Chinese if the text is English; " +
                "otherwise a natural counterpart of $target)"
            // Detected source equals the target: reversing "into itself" would be
            // self-contradictory, so point at the counterpart language instead.
            sourceLang == targetLang -> Languages.counterpartLanguage(sourceLang)
                ?.let { Languages.languageNameForPrompt(it) }
                ?: "a natural counterpart of $target"
            else -> source
        }
        return "If the input is already written in $target, automatically reverse " +
            "the direction and translate it into $reverseTo instead. " +
            "If the input contains no translatable natural language (only code, " +
            "shell commands, file paths, numbers, or identifiers), return it " +
            "unchanged without commentary."
    }

    /**
     * Dictionary mode must never explain a word in the very language it is
     * written in — otherwise "English → English" yields an all-English entry
     * instead of a translation. Mirrors [directionSwapClause] for words.
     */
    private fun dictionarySwapClause(sourceLang: String, targetLang: String): String {
        // Nothing to reverse when the declared source differs from the target.
        if (sourceLang != "auto" && sourceLang != targetLang) return ""

        val target = Languages.languageNameForPrompt(targetLang)
        val reverseTo = when {
            sourceLang != "auto" && targetLang == "en" -> "Simplified Chinese"
            sourceLang != "auto" && targetLang == "zh" -> "English"
            else -> "the most likely intended language (Simplified Chinese if the word or " +
                "phrase is English; English if the word or phrase is Chinese; otherwise a " +
                "natural counterpart of $target)"
        }
        return "If the word or phrase is already written in $target, do NOT explain it " +
            "in $target; reverse the direction instead and write the entire dictionary " +
            "entry (headword, IPA, parts of speech, definitions, example sentences and " +
            "their translations, collocations) in $reverseTo. "
    }
}
