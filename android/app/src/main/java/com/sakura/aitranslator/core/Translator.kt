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

        val dictMode = translationCfg.autoDictionary &&
            Prompts.isDictionaryQuery(cleaned, sourceLang, targetLang)

        val jevClient = if (jevCfg.enabled) {
            JevClient(jevCfg).takeIf { it.isConfigured() }
        } else {
            null
        }

        var effSource = sourceLang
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

            if (!dictMode && jevCfg.routeScene && effScene == Presets.AUTO_SCENE_ID) {
                try {
                    val scenes = Presets.allScenePresets(translationCfg.customScenes)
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

        val systemPrompt = if (dictMode) {
            Prompts.buildDictionaryPrompt(effSource, targetLang, extra, glossary)
        } else {
            Prompts.buildSystemPrompt(effSource, targetLang, extra, vision = false, glossary = glossary)
        }

        val model = resolveModel(profile, visionMode = false)
        val client = LlmClient(profile)
        val out = client.chatStream(
            messages = listOf(
                buildJsonObject { put("role", "system"); put("content", systemPrompt) },
                buildJsonObject { put("role", "user"); put("content", cleaned) },
            ),
            modelOverride = model,
            onDelta = onDelta,
            onReset = onReset,
        )

        var finalText = out.text
        val warnings = out.warnings.toMutableList()
        var qualityScore: Double? = null
        var retriedFlag = false

        if (jevClient != null && !dictMode && jevCfg.scoreQuality) {
            try {
                val score = jevClient.scoreQuality(cleaned, finalText)
                if (score != null) {
                    qualityScore = score
                    if (jevCfg.retryOnLowQuality && score < jevCfg.qualityThreshold) {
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
            mode = if (dictMode) "dict" else "text",
            warnings = warnings,
            notes = notes,
            qualityScore = qualityScore,
            retried = retriedFlag,
        )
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
