package com.sakura.aitranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigSchemaTest {
    @Test
    fun legacySingleModelMigrationAndSanitize() {
        val raw = """
            {
              "version": 1,
              "active_profile_id": "p1",
              "profiles": [{
                "id": "p1",
                "name": "DeepSeek",
                "base_url": "https://api.deepseek.com/v1",
                "api_key": "sk-test",
                "model": "deepseek-chat",
                "vision_model": "deepseek-chat"
              }],
              "history_limit": 200,
              "tts": { "voice": " ", "rate": -999, "auto_pronounce": true }
            }
        """.trimIndent()
        val cfg = parseAppConfigFromJson(raw)
        assertEquals(listOf("deepseek-chat"), cfg.profiles[0].models)
        assertEquals("", cfg.profiles[0].visionModel)
        assertEquals(ConfigConstants.HISTORY_LIMIT_MAX, cfg.historyLimit)
        assertEquals("zh-CN-XiaoxiaoNeural", cfg.tts.voice)
        assertEquals(ConfigConstants.TTS_RATE_MIN, cfg.tts.rate)
        assertTrue(cfg.tts.autoPronounce)
        assertFalse(cfg.needsSetup())
    }

    @Test
    fun roundTripPreservesDesktopFields() {
        val raw = """
            {
              "version": 1,
              "active_profile_id": "p1",
              "profiles": [{
                "id": "p1",
                "name": "OpenAI",
                "base_url": "https://api.openai.com/v1",
                "api_key": "sk-123",
                "api_protocol": "responses",
                "model": "gpt-4o-mini",
                "models": ["gpt-4o-mini", "o3-mini"],
                "reasoning_effort": "xhigh"
              }],
              "translation": {
                "source_lang": "en",
                "target_lang": "zh",
                "glossary": { "API": "接口", "Token": "令牌" },
                "quick_profile_id": "p1",
                "quick_reasoning_effort": "__follow__"
              },
              "ui": {
                "theme": "light",
                "hotkeys": { "summon": "Ctrl+Alt+Z" }
              }
            }
        """.trimIndent()
        val parsed = parseAppConfigFromJson(raw)
        val reEncoded = encodeAppConfigToJson(parsed)
        val reparsed = parseAppConfigFromJson(reEncoded)

        assertEquals("responses", reparsed.profiles[0].apiProtocol)
        assertEquals("xhigh", reparsed.profiles[0].reasoningEffort)
        assertEquals("接口", reparsed.translation.glossary["API"])
        assertEquals("__follow__", reparsed.translation.quickReasoningEffort)
        assertEquals("light", reparsed.ui.theme)
        assertEquals("Ctrl+Alt+Z", reparsed.ui.hotkeys.summon)
    }

    @Test
    fun autoResolveSkipsReasoningModels() {
        val p = LlmProfile(
            models = listOf("deepseek-r1", "o3-mini", "gpt-4o-mini"),
            model = ConfigConstants.MODEL_AUTO,
            visionModel = "qwen-vl-max",
        )
        assertEquals("gpt-4o-mini", resolveModel(p, false))
        assertEquals("qwen-vl-max", resolveModel(p, true))
    }

    @Test
    fun historyDedupAndLimit() {
        var cfg = AppConfig(historyLimit = 2)
        cfg = cfg.withPushedHistory("en", "zh", "text", "hi", "你好", "m1", ts = 1.0)
        cfg = cfg.withPushedHistory("en", "zh", "text", "hi", "你好", "m1", ts = 2.0)
        assertEquals(1, cfg.history.size)
        assertEquals(2.0, cfg.history[0].ts, 0.001)
        cfg = cfg.withPushedHistory("en", "zh", "text", "a", "甲", "m1", ts = 3.0)
        cfg = cfg.withPushedHistory("en", "zh", "text", "b", "乙", "m1", ts = 4.0)
        assertEquals(2, cfg.history.size)
        assertEquals("b", cfg.history[0].sourceText)
    }

    @Test
    fun toggleFavoriteAndExport() {
        var cfg = AppConfig()
        val (added, c1) = cfg.withToggledFavorite("en", "zh", "dict", "ephemeral", "短暂的", "gpt-4o-mini")
        assertTrue(added)
        cfg = c1
        assertTrue(cfg.isFavorited("ephemeral", "zh"))
        assertTrue(cfg.exportFavoritesMarkdown().contains("## ephemeral"))
        assertEquals("ephemeral\t短暂的", cfg.exportFavoritesAnkiTsv())

        val (removed, c2) = cfg.withToggledFavorite("en", "zh", "dict", "ephemeral", "短暂的", "gpt-4o-mini")
        assertFalse(removed)
        assertEquals(0, c2.favorites.size)
    }

    @Test
    fun reasoningEffortSanitization() {
        assertEquals("xhigh", sanitizeReasoningEffort("xhigh"))
        assertEquals("max", sanitizeReasoningEffort("MAX"))
        assertEquals("low", sanitizeReasoningEffort("minimal"))
        assertEquals("", sanitizeReasoningEffort("unknown"))
    }

    @Test
    fun qwenMtDetectionAndV1Migration() {
        assertTrue(isQwenMtModel("qwen-mt-flash"))
        assertTrue(isQwenMtModel("qwen-mt-plus"))
        assertTrue(isQwenMtModel("qwen/qwen-mt-turbo"))
        assertFalse(isQwenMtModel("qwen-plus"))
        assertFalse(isQwenMtModel("qwen-mt-image"))
        assertTrue(likelyReasoningModel("qvq-max"))

        val v1 = parseAppConfigFromJson("""{"version":1,"translation":{"auto_dictionary":true}}""")
        assertEquals(ConfigConstants.CURRENT_CONFIG_VERSION, v1.version)
        assertFalse(v1.translation.autoDictionary)

        val v2 = parseAppConfigFromJson("""{"version":2,"translation":{"auto_dictionary":true}}""")
        assertEquals(2, v2.version)
        assertTrue(v2.translation.autoDictionary)
    }
}
