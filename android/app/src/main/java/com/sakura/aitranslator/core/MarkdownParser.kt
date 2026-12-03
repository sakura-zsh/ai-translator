package com.sakura.aitranslator.core

data class ResultListItem(
    val pos: String? = null,
    val text: String,
    val subLines: List<String> = emptyList(),
)

sealed interface ResultBlock {
    data class Heading(val level: Int, val text: String, val ipa: String? = null) : ResultBlock
    data class Code(val lang: String, val code: String) : ResultBlock
    data class ListBlock(val ordered: Boolean, val items: List<ResultListItem>) : ResultBlock
    data class Blockquote(val lines: List<String>) : ResultBlock
    data object Divider : ResultBlock
    data class Paragraph(val lines: List<String>) : ResultBlock
}

sealed interface InlineToken {
    data class Text(val value: String) : InlineToken
    data class Bold(val value: String) : InlineToken
    data class Italic(val value: String) : InlineToken
    data class Code(val value: String) : InlineToken
    data class Ipa(val value: String) : InlineToken
}

object MarkdownParser {
    private val HEADING_CHECK_RE = Regex("^#{1,4}\\s+\\S", RegexOption.MULTILINE)
    private val LIST_CHECK_RE = Regex("^(?:[-*+]|\\d+\\.)\\s+\\S", RegexOption.MULTILINE)
    private val BOLD_CHECK_RE = Regex("\\*\\*[^*\\n]+\\*\\*")
    private val CODE_CHECK_RE = Regex("`[^`\\n]+`")
    private val QUOTE_CHECK_RE = Regex("^>\\s+\\S", RegexOption.MULTILINE)

    private val POS_PREFIX_RE = Regex(
        "^\\*\\*([a-zA-Z]{1,6}\\.(?:\\s*/\\s*[a-zA-Z]{1,6}\\.)?)\\*\\*\\s*(.+)$|^([a-zA-Z]{1,6}\\.(?:\\s*/\\s*[a-zA-Z]{1,6}\\.)?)\\s+(.+)$"
    )
    private val KNOWN_POS_RE = Regex(
        "^(?:n|v|vt|vi|adj|adv|prep|conj|pron|det|art|int|interj|aux|num|phr|abbr|pl|pref|suff)\\.?$",
        RegexOption.IGNORE_CASE,
    )
    private val LEGACY_SECTION_RE = Regex(
        "^(例句|常用搭配|常见搭配|用法说明|用法|释义|词义|同义词|反义词|Examples?|Collocations?|Usage(?:\\s+notes?)?|Definitions?)\\s*[:：]\\s*(.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_IPA_RE = Regex("^`?(/[^/\\n]{1,80}/)`?$")
    private val HEADING_IPA_RE = Regex("^(.*?)\\s+`?(/[^/\\n]{1,80}/)`?\\s*$")
    private val DIVIDER_RE = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")
    private val HEADING_RE = Regex("^(#{1,4})\\s+(.*)$")
    private val UL_RE = Regex("^\\s*[-*+]\\s+(.+)$")
    private val OL_RE = Regex("^\\s*\\d+\\.\\s+(.+)$")
    private val INDENT_RE = Regex("^\\s{2,}|\\t")
    private val INLINE_DICT_RE = Regex("(`[^`\\n]+`|\\*\\*[^*\\n]+\\*\\*|\\*[^*\\n]+\\*|(?<!\\S)/[^/\\s\\n][^/\\n]{0,60}/(?!\\S))")
    private val INLINE_PLAIN_RE = Regex("(`[^`\\n]+`|\\*\\*[^*\\n]+\\*\\*|\\*[^*\\n]+\\*)")

    fun hasRichFormatting(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        return HEADING_CHECK_RE.containsMatchIn(t) ||
            LIST_CHECK_RE.containsMatchIn(t) ||
            BOLD_CHECK_RE.containsMatchIn(t) ||
            CODE_CHECK_RE.containsMatchIn(t) ||
            t.contains("```") ||
            QUOTE_CHECK_RE.containsMatchIn(t)
    }

    fun stripMarkdownPreview(text: String): String = text
        .replace(Regex("```[^\\n]*\\n?"), "")
        .replace(Regex("^#{1,6}\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("^>\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("\\*\\*([^*\\n]+)\\*\\*"), "$1")
        .replace(Regex("\\*([^*\\n]+)\\*"), "$1")
        .replace(Regex("`([^`\\n]+)`"), "$1")
        .replace(Regex("\\n{2,}"), " · ")
        .replace(Regex("\\s*\\n\\s*"), " ")
        .trim()

    fun parseInlineTokens(text: String, isDict: Boolean): List<InlineToken> {
        val tokens = ArrayList<InlineToken>()
        val pattern = if (isDict) INLINE_DICT_RE else INLINE_PLAIN_RE
        var lastIdx = 0
        for (match in pattern.findAll(text)) {
            if (match.range.first > lastIdx) {
                tokens.add(InlineToken.Text(text.substring(lastIdx, match.range.first)))
            }
            val raw = match.value
            when {
                raw.startsWith("`") && raw.endsWith("`") && raw.length >= 2 -> {
                    val inner = raw.substring(1, raw.length - 1)
                    if (isDict && STANDALONE_IPA_RE.matches(inner)) {
                        tokens.add(InlineToken.Ipa(inner))
                    } else {
                        tokens.add(InlineToken.Code(inner))
                    }
                }
                raw.startsWith("**") && raw.endsWith("**") && raw.length >= 4 ->
                    tokens.add(InlineToken.Bold(raw.substring(2, raw.length - 2)))
                raw.startsWith("*") && raw.endsWith("*") && raw.length >= 2 ->
                    tokens.add(InlineToken.Italic(raw.substring(1, raw.length - 1)))
                isDict && raw.startsWith("/") && raw.endsWith("/") ->
                    tokens.add(InlineToken.Ipa(raw))
                else -> tokens.add(InlineToken.Text(raw))
            }
            lastIdx = match.range.last + 1
        }
        if (lastIdx < text.length) {
            tokens.add(InlineToken.Text(text.substring(lastIdx)))
        }
        return tokens
    }

    private fun isKnownPos(candidate: String): Boolean {
        val parts = candidate.split("/").map { it.trim() }
        return parts.isNotEmpty() && parts.all { KNOWN_POS_RE.matches(it) }
    }

    private fun extractPosFromText(raw: String): Pair<String?, String> {
        val m = POS_PREFIX_RE.matchEntire(raw) ?: return null to raw
        val pos = (m.groupValues[1].ifEmpty { m.groupValues[3] }).trim()
        val rest = (m.groupValues[2].ifEmpty { m.groupValues[4] }).trim()
        if (pos.isEmpty() || rest.isEmpty() || !isKnownPos(pos)) return null to raw
        return pos to rest
    }

    private fun isBlockStart(line: String, isDict: Boolean): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("```")) return true
        if (HEADING_RE.matches(trimmed)) return true
        if (DIVIDER_RE.matches(trimmed)) return true
        if (trimmed.startsWith(">")) return true
        if (UL_RE.matches(line) || OL_RE.matches(line)) return true
        if (isDict) {
            if (STANDALONE_IPA_RE.matches(trimmed)) return true
            if (LEGACY_SECTION_RE.matches(trimmed)) return true
            if (extractPosFromText(trimmed).first != null) return true
        }
        return false
    }

    fun parseResultBlocks(text: String, isDict: Boolean): List<ResultBlock> {
        val lines = text.replace("\r\n", "\n").split("\n")
        val blocks = ArrayList<ResultBlock>()
        var i = 0

        while (i < lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }

            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size && lines[i].trim().startsWith("```")) {
                    i++
                }
                blocks.add(ResultBlock.Code(lang, codeLines.joinToString("\n")))
                continue
            }

            val headingMatch = HEADING_RE.matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val rawTitle = headingMatch.groupValues[2].trim()
                val ipaMatch = if (isDict && level <= 2) HEADING_IPA_RE.matchEntire(rawTitle) else null
                if (ipaMatch != null) {
                    blocks.add(
                        ResultBlock.Heading(
                            level = level,
                            text = ipaMatch.groupValues[1].trim(),
                            ipa = ipaMatch.groupValues[2].trim(),
                        )
                    )
                } else {
                    blocks.add(ResultBlock.Heading(level = level, text = rawTitle))
                }
                i++
                continue
            }

            if (DIVIDER_RE.matches(trimmed)) {
                blocks.add(ResultBlock.Divider)
                i++
                continue
            }

            if (isDict) {
                val ipaOnly = STANDALONE_IPA_RE.matchEntire(trimmed)
                if (ipaOnly != null) {
                    blocks.add(ResultBlock.Heading(level = 2, text = "", ipa = ipaOnly.groupValues[1]))
                    i++
                    continue
                }

                val secMatch = LEGACY_SECTION_RE.matchEntire(trimmed)
                if (secMatch != null) {
                    val label = secMatch.groupValues[1].trim()
                    val rest = secMatch.groupValues[2].trim()
                    blocks.add(ResultBlock.Heading(level = 3, text = label))
                    if (rest.isNotEmpty()) {
                        blocks.add(ResultBlock.Paragraph(listOf(rest)))
                    }
                    i++
                    continue
                }

                val posCheck = extractPosFromText(trimmed)
                if (posCheck.first != null) {
                    val items = ArrayList<ResultListItem>()
                    while (i < lines.size) {
                        val cur = lines[i].trim()
                        if (cur.isEmpty()) break
                        val (pos, body) = extractPosFromText(cur)
                        if (pos == null) break
                        val subLines = ArrayList<String>()
                        i++
                        while (i < lines.size) {
                            val subTrimmed = lines[i].trim()
                            if (subTrimmed.isEmpty() || isBlockStart(lines[i], true)) break
                            subLines.add(subTrimmed)
                            i++
                        }
                        items.add(ResultListItem(pos = pos, text = body, subLines = subLines))
                    }
                    blocks.add(ResultBlock.ListBlock(ordered = false, items = items))
                    continue
                }
            }

            if (trimmed.startsWith(">")) {
                val quoteLines = ArrayList<String>()
                while (i < lines.size) {
                    val cur = lines[i].trim()
                    if (cur.isEmpty() || !cur.startsWith(">")) break
                    quoteLines.add(cur.removePrefix(">").trimStart())
                    i++
                }
                blocks.add(ResultBlock.Blockquote(quoteLines))
                continue
            }

            val ulMatch = UL_RE.matchEntire(rawLine)
            val olMatch = OL_RE.matchEntire(rawLine)
            if (ulMatch != null || olMatch != null) {
                val ordered = olMatch != null
                val items = ArrayList<ResultListItem>()
                while (i < lines.size) {
                    val curRaw = lines[i]
                    val m = (if (ordered) OL_RE else UL_RE).matchEntire(curRaw) ?: break
                    val body = m.groupValues[1].trim()
                    val (pos, cleanText) = if (isDict) extractPosFromText(body) else (null to body)
                    val subLines = ArrayList<String>()
                    i++
                    while (i < lines.size) {
                        val nextRaw = lines[i]
                        val nextTrimmed = nextRaw.trim()
                        if (nextTrimmed.isEmpty()) break
                        if ((if (ordered) OL_RE else UL_RE).matches(nextRaw)) break
                        if (INDENT_RE.containsMatchIn(nextRaw) || (isDict && !isBlockStart(nextRaw, true))) {
                            subLines.add(nextTrimmed)
                            i++
                            continue
                        }
                        break
                    }
                    items.add(ResultListItem(pos = pos, text = cleanText, subLines = subLines))
                }
                blocks.add(ResultBlock.ListBlock(ordered = ordered, items = items))
                continue
            }

            val paraLines = ArrayList<String>()
            while (i < lines.size) {
                val curRaw = lines[i]
                if (curRaw.trim().isEmpty()) break
                if (paraLines.isNotEmpty() && isBlockStart(curRaw, isDict)) break
                paraLines.add(curRaw)
                i++
            }
            if (paraLines.isNotEmpty()) {
                blocks.add(ResultBlock.Paragraph(paraLines))
            }
        }
        return blocks
    }
}
