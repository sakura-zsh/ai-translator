package com.sakura.aitranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptsAndPresetsTest {
    @Test
    fun dictionaryHeuristicMatchesShortWordsOnly() {
        assertTrue(Prompts.isDictionaryQuery("ephemeral", "auto", "zh"))
        assertTrue(Prompts.isDictionaryQuery("take off", "en", "zh"))
        assertTrue(Prompts.isDictionaryQuery("state-of-the-art", "auto", "zh"))
        assertFalse(Prompts.isDictionaryQuery("Hello, world!", "auto", "zh"))
        assertFalse(Prompts.isDictionaryQuery("This is a complete sentence.", "auto", "zh"))
        assertFalse(Prompts.isDictionaryQuery("https://example.com", "auto", "zh"))
        assertFalse(Prompts.isDictionaryQuery("你好世界", "auto", "en"))
    }

    @Test
    fun systemPromptIncludesTagsAndGlossary() {
        val glossary = linkedMapOf("Rust" to "Rust")
        val prompt = Prompts.buildSystemPrompt("auto", "zh", "保持简洁", vision = false, glossary = glossary)
        assertTrue(prompt.contains("<final_translation>"))
        assertTrue(prompt.contains("Simplified Chinese"))
        assertTrue(prompt.contains("保持简洁"))
        assertTrue(prompt.contains("Rust → Rust"))
    }

    @Test
    fun glossaryParseAndFormat() {
        val input = "API -> 接口\nToken = 令牌\nPrompt → 提示词\nCLI\t命令行\ninvalid line\n"
        val g = Presets.parseGlossary(input)
        assertEquals(4, g.size)
        assertEquals("接口", g["API"])
        assertEquals("令牌", g["Token"])
        assertEquals("提示词", g["Prompt"])
        assertEquals("命令行", g["CLI"])
        assertTrue(Presets.formatGlossary(g).contains("API = 接口"))
    }

    @Test
    fun unknownSceneFallsBackToGeneral() {
        val s = Presets.getScene("nonexistent", emptyList())
        assertEquals("general", s.id)
        assertEquals("dictionary", Presets.DICTIONARY_SCENE_ID)
        assertEquals("词典模式", Presets.getScene(Presets.DICTIONARY_SCENE_ID, emptyList()).label)
    }

    @Test
    fun dictionaryPromptUsesMarkdownAndMarkdownParserWorks() {
        val p = Prompts.buildDictionaryPrompt("auto", "zh", "", null)
        assertTrue(p.contains("Markdown"))
        assertTrue(p.contains("## <Headword>"))
        assertTrue(p.contains("do NOT explain it"))

        val md = "## chinese `/ˈtʃaɪniːz/`\n\n### 释义\n- **n.** 汉语；中文\n\n### 例句\n- She speaks fluent Chinese.\n  她中文说得很流利。"
        assertTrue(MarkdownParser.hasRichFormatting(md))
        val blocks = MarkdownParser.parseResultBlocks(md, isDict = true)
        assertEquals(ResultBlock.Heading(2, "chinese", "/ˈtʃaɪniːz/"), blocks[0])
        assertEquals(ResultBlock.Heading(3, "释义"), blocks[1])
        val defs = blocks[2] as ResultBlock.ListBlock
        assertEquals("n.", defs.items[0].pos)
        assertEquals("汉语；中文", defs.items[0].text)

        assertEquals(
            "Chinese" to "English",
            Translator.resolveQwenMtLangs("中文", "auto", "zh"),
        )
        assertEquals(
            "auto" to "Chinese",
            Translator.resolveQwenMtLangs("chinese", "auto", "zh"),
        )
    }

    @Test
    fun dictionaryPromptReversesWhenInputIsAlreadyTarget() {
        // auto source + English target: an English word must not be explained in English
        val autoEn = Prompts.buildDictionaryPrompt("auto", "en", "", null)
        assertTrue(autoEn.contains("do NOT explain it"))
        assertTrue(autoEn.contains("Simplified Chinese if the word"))

        // detected source == target (Jev language detection)
        assertTrue(Prompts.buildDictionaryPrompt("en", "en", "", null).contains("Simplified Chinese"))
        val zhZh = Prompts.buildDictionaryPrompt("zh", "zh", "", null)
        assertTrue(zhZh.contains("reverse the direction"))
        assertTrue(zhZh.contains("English"))

        // genuine cross-language direction keeps the plain "explain in X"
        assertFalse(Prompts.buildDictionaryPrompt("en", "zh", "", null).contains("do NOT explain it"))
    }

    @Test
    fun systemPromptSwapClauseHandlesSameLanguage() {
        val p = Prompts.buildSystemPrompt("en", "en", "", vision = false, glossary = null)
        assertTrue(p.contains("Simplified Chinese"))
        assertFalse(p.contains("translate it into English instead"))
    }
}
