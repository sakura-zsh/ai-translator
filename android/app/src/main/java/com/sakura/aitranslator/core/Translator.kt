package com.sakura.aitranslator.core

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class TranslateResult(
    val text: String,
    val model: String,
    val mode: String,
    val warnings: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val qualityScore: Double? = null,
    val retried: Boolean = false,
)

class Translator {
    suspend fun translateTextWithJevStream(
        text: String,
        sourceLang: String,
        targetLang: String,
        profile: LlmProfile,
        translationCfg: TranslationConfig,
        jevCfg: JevConfig,
        onDelta: (String) -> Unit,
        onReset: () -> Unit,
    ): TranslateResult {
        val cleaned = text.trim()
        require(cleaned.isNotEmpty()) { "请输入需要翻译的文本" }

        val explicitDict = translationCfg.scene == Presets.DICTIONARY_SCENE_ID
        val dictMode = explicitDict ||
            (translationCfg.autoDictionary && Prompts.isDictionaryQuery(cleaned, sourceLang, targetLang))

        val jevClient = if (jevCfg.enabled) {
            JevClient(jevCfg).takeIf { it.isConfigured() }
        } else {
            null
        }

        var effSource = sourceLang
        var effTarget = targetLang
        var effScene = translationCfg.scene
        val notes = ArrayList<String>()
        if (dictMode) notes.add("词典模式")

        if (jevClient != null) {
            if (jevCfg.detectLanguage && effSource == "auto") {
                try {
                    val code = jevClient.detectLanguage(cleaned, Languages.TARGET_LANGUAGES)
                    if (code != null) {
                        notes.add("Jev 语种 ${Languages.displayName(code)}")
                        effSource = code
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Graceful fallback to auto-detect
                }
            }

            // Dictionary mode: a word detected as already being in the target
            // language must be explained in the counterpart language, otherwise
            // the whole entry comes back in the same language as the input.
            if (dictMode && effSource == effTarget) {
                Languages.counterpartLanguage(effSource)?.let { counter ->
                    effTarget = counter
                    notes.add("反向 ${Languages.displayName(counter)}")
                }
            }

            if (!dictMode && jevCfg.routeScene && effScene == Presets.AUTO_SCENE_ID) {
                try {
                    val scenes = Presets.allScenePresets(translationCfg.customScenes)
                        .filter { it.id != Presets.DICTIONARY_SCENE_ID }
                    val picked = jevClient.routeScene(cleaned, scenes)
                    if (picked != null) {
                        val label = Presets.getScene(picked, translationCfg.customScenes).label
                        notes.add("Jev 场景 $label")
                        effScene = picked
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Graceful fallback
                }
            }
        }

        val extra = Presets.combineExtraPrompt(
            effScene,
            translationCfg.customScenes,
            translationCfg.supplementaryPrompt,
        )
        val glossary = translationCfg.glossary.takeIf { it.isNotEmpty() }

        val model = resolveModel(profile, visionMode = false)
        val qwenMt = isQwenMtModel(model)
        val client = LlmClient(profile)

        val out = if (qwenMt) {
            val opts = buildQwenMtOptions(
                text = cleaned,
                sourceLang = effSource,
                targetLang = targetLang,
                sceneId = effScene,
                supplementary = translationCfg.supplementaryPrompt,
                glossary = glossary,
            )
            val res = client.translateQwenMtStream(
                text = cleaned,
                opts = opts,
                modelOverride = model,
                onDelta = onDelta,
                onReset = onReset,
            )
            if (dictMode) {
                notes.remove("词典模式")
                res.copy(
                    warnings = res.warnings + "当前模型为专用翻译模型（Qwen-MT），不支持词典详解模式，已按普通翻译输出"
                )
            } else {
                res
            }
        } else {
            val systemPrompt = if (dictMode) {
                Prompts.buildDictionaryPrompt(effSource, effTarget, extra, glossary)
            } else {
                Prompts.buildSystemPrompt(effSource, targetLang, extra, vision = false, glossary = glossary)
            }
            client.chatStream(
                messages = listOf(
                    buildJsonObject { put("role", "system"); put("content", systemPrompt) },
                    buildJsonObject { put("role", "user"); put("content", cleaned) },
                ),
                modelOverride = model,
                onDelta = onDelta,
                onReset = onReset,
            )
        }

        val effectiveDict = dictMode && !qwenMt
        var finalText = out.text
        val warnings = out.warnings.toMutableList()
        var qualityScore: Double? = null
        var retriedFlag = false

        if (jevClient != null && !effectiveDict && jevCfg.scoreQuality) {
            try {
                val score = jevClient.scoreQuality(cleaned, finalText)
                if (score != null) {
                    qualityScore = score
                    if (!qwenMt && jevCfg.retryOnLowQuality && score < jevCfg.qualityThreshold) {
                        val retryExtra = if (extra.isEmpty()) {
                            "请特别注意忠实原文、不要漏译或误译，确保译文准确自然。"
                        } else {
                            "$extra\n请特别注意忠实原文、不要漏译或误译，确保译文准确自然。"
                        }
                        onReset()
                        val retrySys = Prompts.buildSystemPrompt(
                            effSource,
                            targetLang,
                            retryExtra,
                            vision = false,
                            glossary = glossary,
                        )
                        val retriedOut = runCatching {
                            client.chatStream(
                                messages = listOf(
                                    buildJsonObject { put("role", "system"); put("content", retrySys) },
                                    buildJsonObject { put("role", "user"); put("content", cleaned) },
                                ),
                                modelOverride = model,
                                onDelta = onDelta,
                                onReset = onReset,
                            )
                        }.getOrNull()

                        if (retriedOut != null) {
                            val newScore = runCatching {
                                jevClient.scoreQuality(cleaned, retriedOut.text)
                            }.getOrNull()
                            if ((newScore ?: score) >= score) {
                                finalText = retriedOut.text
                                warnings.addAll(retriedOut.warnings)
                                qualityScore = newScore ?: score
                                retriedFlag = true
                                notes.add("低分自动重译")
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Scoring failure does not fail translation
            }
        }

        return TranslateResult(
            text = finalText,
            model = model,
            mode = if (effectiveDict) "dict" else "text",
            warnings = warnings,
            notes = notes,
            qualityScore = qualityScore,
            retried = retriedFlag,
        )
    }

    companion object {
        fun isMostlyChinese(text: String): Boolean {
            var han = 0
            var kana = 0
            var hangul = 0
            var asciiAlpha = 0
            for (ch in text) {
                val code = ch.code
                when {
                    code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                    code in 0x3040..0x30FF -> kana++
                    code in 0xAC00..0xD7AF -> hangul++
                    ch in 'a'..'z' || ch in 'A'..'Z' -> asciiAlpha++
                }
            }
            return han > 0 && kana == 0 && hangul == 0 && han * 2 >= asciiAlpha
        }

        fun resolveQwenMtLangs(text: String, sourceLang: String, targetLang: String): Pair<String, String> {
            val (effSrc, effTgt) = when {
                sourceLang != "auto" && sourceLang == targetLang ->
                    sourceLang to if (targetLang == "zh") "en" else "zh"
                sourceLang == "auto" && targetLang == "zh" && isMostlyChinese(text) ->
                    "zh" to "en"
                else -> sourceLang to targetLang
            }
            return Languages.qwenMtLanguageName(effSrc) to Languages.qwenMtLanguageName(effTgt)
        }

        fun qwenMtDomainHint(sceneId: String, supplementary: String): String? {
            val parts = ArrayList<String>()
            when (sceneId) {
                "academic" -> parts.add("Academic paper style: formal scholarly prose, standard terminology.")
                "technical" -> parts.add("Technical documentation style: keep code, commands, API names, and file paths untranslated.")
                "casual" -> parts.add("Natural conversational style.")
                "formal" -> parts.add("Formal written style for news or business.")
            }
            val extra = supplementary.trim()
            if (extra.isNotEmpty() && extra.all { it.code < 128 }) {
                parts.add(extra)
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        fun buildQwenMtOptions(
            text: String,
            sourceLang: String,
            targetLang: String,
            sceneId: String,
            supplementary: String,
            glossary: Map<String, String>?,
        ): QwenMtOptions {
            val (src, tgt) = resolveQwenMtLangs(text, sourceLang, targetLang)
            val terms = glossary?.entries?.take(ConfigConstants.GLOSSARY_MAX)
                ?.map { (k, v) -> k to v }
                ?: emptyList()
            return QwenMtOptions(
                sourceLang = src,
                targetLang = tgt,
                domains = qwenMtDomainHint(sceneId, supplementary),
                terms = terms,
            )
        }
    }

    suspend fun translateImageVision(
        imageBytes: ByteArray,
        sourceLang: String,
        targetLang: String,
        profile: LlmProfile,
        translationCfg: TranslationConfig,
    ): TranslateResult {
        require(imageBytes.isNotEmpty()) { "图片为空" }
        val extra = Presets.combineExtraPrompt(
            translationCfg.scene,
            translationCfg.customScenes,
            translationCfg.supplementaryPrompt,
        )
        val glossary = translationCfg.glossary.takeIf { it.isNotEmpty() }
        val systemPrompt = Prompts.buildSystemPrompt(
            sourceLang = sourceLang,
            targetLang = targetLang,
            supplementary = extra,
            vision = true,
            glossary = glossary,
        )
        val model = resolveModel(profile, visionMode = true)
        val client = LlmClient(profile)
        val payload = Imaging.downscaleForVision(
            rawBytes = imageBytes,
            maxDim = Imaging.VISION_MAX_DIM,
            jpegQuality = Imaging.VISION_JPEG_QUALITY,
        )
        val out = client.chatVision(
            systemPrompt = systemPrompt,
            userText = "Translate the text visible in this image.",
            imageBytes = payload,
            modelOverride = model,
        )
        return TranslateResult(
            text = out.text,
            model = model,
            mode = "vision",
            warnings = out.warnings,
        )
    }
}
