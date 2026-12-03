package com.sakura.aitranslator.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.util.UUID

object ConfigConstants {
    const val CURRENT_CONFIG_VERSION = 2
    const val MODEL_AUTO = "__auto__"
    const val MODEL_VISION = "__vision__"

    val REASONING_EFFORTS = listOf("", "low", "medium", "high", "xhigh", "max")
    val EFFORT_LABELS = mapOf(
        "" to "default",
        "low" to "low",
        "medium" to "medium",
        "high" to "high",
        "xhigh" to "xhigh",
        "max" to "max",
    )
    val EFFORT_SHORT_LABELS = mapOf(
        "" to "default",
        "low" to "low",
        "medium" to "medium",
        "high" to "high",
        "xhigh" to "xhigh",
        "max" to "max",
    )

    const val MODEL_OPTIONS_MAX = 500
    const val MODEL_CANDIDATES_MAX = 50
    const val CUSTOM_SCENES_MAX = 20
    const val GLOSSARY_MAX = 100
    const val JEV_QUALITY_THRESHOLD_DEFAULT = 0.6
    const val TTS_RATE_MIN = -50
    const val TTS_RATE_MAX = 100
    const val HISTORY_LIMIT_DEFAULT = 10
    const val HISTORY_LIMIT_MAX = 100
    const val HISTORY_TEXT_MAX = 4000
    const val FAVORITES_MAX = 500
}

private val REASONING_MODEL_REGEX = Regex(
    "(?i)reasoner|[-_]r1\\b|qwq|qvq|o[134](-|$|\\b)|thinking|deepseek-r\\d"
)

fun newShortId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

fun isSentinelModel(model: String): Boolean =
    model == ConfigConstants.MODEL_AUTO || model == ConfigConstants.MODEL_VISION

fun isQwenMtModel(name: String): Boolean {
    val lower = name.trim().lowercase()
    val bare = lower.substringAfterLast('/')
    return bare.startsWith("qwen-mt") && !bare.contains("image")
}

fun likelyReasoningModel(name: String): Boolean = REASONING_MODEL_REGEX.containsMatchIn(name)

fun displayModelLabel(model: String): String = when (model) {
    ConfigConstants.MODEL_AUTO -> "自动选择"
    ConfigConstants.MODEL_VISION -> "跟随视觉模型"
    else -> model.ifBlank { "未选择" }
}

fun sanitizeReasoningEffort(raw: String): String {
    val valTrimmed = raw.trim().lowercase()
    val normalized = if (valTrimmed == "minimal") "low" else valTrimmed
    return if (normalized in ConfigConstants.REASONING_EFFORTS) normalized else ""
}

fun sanitizeModelOptions(raw: List<String>): List<String> {
    val out = ArrayList<String>()
    val seen = HashSet<String>()
    for (item in raw.take(ConfigConstants.MODEL_OPTIONS_MAX)) {
        val name = item.trim()
        if (name.isNotEmpty() && seen.add(name)) {
            out.add(name)
        }
    }
    return out
}

fun sanitizeModelCandidates(raw: List<String>, current: String): List<String> {
    val out = ArrayList<String>()
    val seen = HashSet<String>()
    for (item in raw.take(ConfigConstants.MODEL_CANDIDATES_MAX)) {
        val name = item.trim()
        if (name.isNotEmpty() && seen.add(name)) {
            out.add(name)
        }
    }
    val cur = current.trim()
    if (cur.isNotEmpty() && !seen.contains(cur)) {
        out.add(0, cur)
    }
    return out
}

private fun autoPick(profile: LlmProfile): String {
    val candidates = profile.models.filter { it.isNotEmpty() && !isSentinelModel(it) }
    if (candidates.isEmpty()) return ""
    for (name in candidates) {
        if (!likelyReasoningModel(name)) return name
    }
    return candidates[0]
}

fun resolveModel(profile: LlmProfile, visionMode: Boolean): String {
    val model = profile.model.trim()
    if (model == ConfigConstants.MODEL_VISION) {
        return profile.visionModelEffective()
    }
    if (model.isNotEmpty() && model != ConfigConstants.MODEL_AUTO) {
        return model
    }
    val dedicated = profile.visionModel.trim()
    if (visionMode && dedicated.isNotEmpty() && !isSentinelModel(dedicated)) {
        return dedicated
    }
    val picked = autoPick(profile)
    if (picked.isNotEmpty()) return picked
    val eff = profile.visionModelEffective()
    if (eff.isNotEmpty()) return eff
    return model
}

@Serializable
data class LlmProfile(
    val id: String = newShortId(),
    val name: String = "OpenAI-compatible",
    @SerialName("base_url") val baseUrl: String = "https://api.openai.com/v1",
    @SerialName("api_key") val apiKey: String = "",
    @SerialName("api_protocol") val apiProtocol: String = "chat_completions",
    val model: String = "gpt-4o-mini",
    val models: List<String> = listOf("gpt-4o-mini"),
    @SerialName("vision_model") val visionModel: String = "",
    val temperature: Double = 0.2,
    @SerialName("timeout_s") val timeoutS: Double = 60.0,
    @SerialName("max_tokens") val maxTokens: Int = 4096,
    @SerialName("reasoning_effort") val reasoningEffort: String = "",
    @SerialName("model_options") val modelOptions: List<String> = emptyList(),
) {
    fun sanitized(): LlmProfile {
        val cleanId = id.trim().ifEmpty { newShortId() }
        val cleanProtocol = if (apiProtocol == "responses") "responses" else "chat_completions"
        val cleanEffort = sanitizeReasoningEffort(reasoningEffort)
        val cleanOptions = sanitizeModelOptions(modelOptions)
        var cleanModel = model.trim()
        val cleanVision = visionModel.trim()
        val cleanModels = sanitizeModelCandidates(models, cleanModel)
        if (cleanModel.isEmpty()) {
            cleanModel = cleanModels.firstOrNull() ?: "gpt-4o-mini"
        }
        val cleanTimeout = if (!timeoutS.isFinite() || timeoutS <= 0.0) 60.0 else timeoutS
        val cleanMaxTokens = if (maxTokens <= 0) 4096 else maxTokens
        return copy(
            id = cleanId,
            apiProtocol = cleanProtocol,
            reasoningEffort = cleanEffort,
            modelOptions = cleanOptions,
            model = cleanModel,
            visionModel = cleanVision,
            models = cleanModels,
            timeoutS = cleanTimeout,
            maxTokens = cleanMaxTokens,
        )
    }

    fun visionModelEffective(): String {
        val vision = visionModel.trim()
        if (vision.isNotEmpty() && !isSentinelModel(vision)) return vision
        val auto = autoPick(this)
        return auto.ifEmpty { ConfigConstants.MODEL_AUTO }
    }

    fun withAddedModel(name: String): LlmProfile {
        val clean = name.trim()
        if (clean.isEmpty() || clean in models || models.size >= ConfigConstants.MODEL_CANDIDATES_MAX) {
            return this
        }
        return copy(models = models + clean)
    }

    fun withRemovedModel(name: String): LlmProfile {
        if (models.size <= 1 || name !in models) return this
        val nextModels = models.filter { it != name }
        return copy(
            models = nextModels,
            model = if (model == name) nextModels[0] else model,
            visionModel = if (visionModel == name) "" else visionModel,
        )
    }

    companion object {
        fun defaultNamed(): LlmProfile = LlmProfile(id = "default")

        fun fromJsonObject(obj: JsonObject): LlmProfile {
            val id = obj.str("id") ?: newShortId()
            val name = obj.str("name") ?: "OpenAI-compatible"
            val baseUrl = obj.str("base_url") ?: "https://api.openai.com/v1"
            val apiKey = obj.str("api_key") ?: ""
            val apiProtocol = if (obj.str("api_protocol") == "responses") "responses" else "chat_completions"
            val modelRaw = obj.str("model")?.trim() ?: "gpt-4o-mini"
            val modelsArr = obj["models"] as? JsonArray
            val models = if (modelsArr != null) {
                modelsArr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            } else {
                if (modelRaw.isEmpty()) emptyList() else listOf(modelRaw)
            }
            val visionRaw = obj.str("vision_model")?.trim() ?: ""
            val vision = if (visionRaw.isNotEmpty() && modelRaw.isNotEmpty() && visionRaw == modelRaw) {
                ""
            } else {
                visionRaw
            }
            val temperature = obj.dbl("temperature") ?: 0.2
            val timeoutS = obj.dbl("timeout_s") ?: 60.0
            val maxTokens = obj.numInt("max_tokens") ?: 4096
            val effort = obj.str("reasoning_effort") ?: ""
            val modelOptions = (obj["model_options"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?: emptyList()

            return LlmProfile(
                id = id,
                name = name,
                baseUrl = baseUrl,
                apiKey = apiKey,
                apiProtocol = apiProtocol,
                model = modelRaw,
                models = models,
                visionModel = vision,
                temperature = temperature,
                timeoutS = timeoutS,
                maxTokens = maxTokens,
                reasoningEffort = effort,
                modelOptions = modelOptions,
            ).sanitized()
        }
    }
}

@Serializable
data class JevConfig(
    val enabled: Boolean = false,
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("api_key") val apiKey: String = "",
    val model: String = "jev-latest",
    @SerialName("api_protocol") val apiProtocol: String = "auto",
    @SerialName("timeout_s") val timeoutS: Double = 30.0,
    @SerialName("route_scene") val routeScene: Boolean = true,
    @SerialName("detect_language") val detectLanguage: Boolean = true,
    @SerialName("score_quality") val scoreQuality: Boolean = false,
    @SerialName("quality_threshold") val qualityThreshold: Double = ConfigConstants.JEV_QUALITY_THRESHOLD_DEFAULT,
    @SerialName("retry_on_low_quality") val retryOnLowQuality: Boolean = false,
) {
    fun sanitized(): JevConfig {
        val cleanProto = when (apiProtocol) {
            "native", "openai" -> apiProtocol
            else -> "auto"
        }
        val cleanModel = model.trim().ifEmpty { "jev-latest" }
        val cleanTimeout = (if (timeoutS.isFinite()) timeoutS else 30.0).coerceIn(5.0, 600.0)
        val cleanThresh = (if (qualityThreshold.isFinite()) qualityThreshold else ConfigConstants.JEV_QUALITY_THRESHOLD_DEFAULT)
            .coerceIn(0.0, 1.0)
        return copy(
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            model = cleanModel,
            apiProtocol = cleanProto,
            timeoutS = cleanTimeout,
            qualityThreshold = cleanThresh,
        )
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): JevConfig = JevConfig(
            enabled = obj.bool("enabled") ?: false,
            baseUrl = obj.str("base_url") ?: "",
            apiKey = obj.str("api_key") ?: "",
            model = obj.str("model") ?: "jev-latest",
            apiProtocol = obj.str("api_protocol") ?: "auto",
            timeoutS = obj.dbl("timeout_s") ?: 30.0,
            routeScene = obj.bool("route_scene") ?: true,
            detectLanguage = obj.bool("detect_language") ?: true,
            scoreQuality = obj.bool("score_quality") ?: false,
            qualityThreshold = obj.dbl("quality_threshold") ?: ConfigConstants.JEV_QUALITY_THRESHOLD_DEFAULT,
            retryOnLowQuality = obj.bool("retry_on_low_quality") ?: false,
        ).sanitized()
    }
}

@Serializable
data class CustomScene(
    val id: String,
    val label: String,
    val prompt: String = "",
)

fun sanitizeCustomScenes(raw: List<CustomScene>): List<CustomScene> {
    val out = ArrayList<CustomScene>()
    val seen = HashSet<String>()
    for (item in raw.take(ConfigConstants.CUSTOM_SCENES_MAX)) {
        val id = item.id.trim()
        val label = item.label.trim()
        if (id.isNotEmpty() && label.isNotEmpty() && seen.add(id)) {
            out.add(CustomScene(id = id, label = label, prompt = item.prompt))
        }
    }
    return out
}

@Serializable
data class TranslationConfig(
    @SerialName("source_lang") val sourceLang: String = "auto",
    @SerialName("target_lang") val targetLang: String = "zh",
    @SerialName("image_mode") val imageMode: String = "vision",
    @SerialName("supplementary_prompt") val supplementaryPrompt: String = "",
    @SerialName("ocr_langs") val ocrLangs: String = "eng+chi_sim",
    @SerialName("auto_copy_result") val autoCopyResult: Boolean = false,
    @SerialName("auto_dictionary") val autoDictionary: Boolean = false,
    val scene: String = "general",
    val glossary: Map<String, String> = emptyMap(),
    @SerialName("tesseract_path") val tesseractPath: String = "",
    @SerialName("custom_scenes") val customScenes: List<CustomScene> = emptyList(),
    @SerialName("quick_profile_id") val quickProfileId: String = "",
    @SerialName("quick_model") val quickModel: String = "",
    @SerialName("quick_reasoning_effort") val quickReasoningEffort: String = "",
) {
    fun sanitized(): TranslationConfig {
        val cleanImageMode = if (imageMode == "ocr") "ocr" else "vision"
        val qEff = quickReasoningEffort.trim()
        val cleanQuickEffort = if (qEff == "__follow__") "__follow__" else sanitizeReasoningEffort(qEff)
        val cleanGlossary = LinkedHashMap<String, String>()
        for ((k, v) in glossary) {
            if (cleanGlossary.size >= ConfigConstants.GLOSSARY_MAX) break
            val ks = k.trim()
            val vs = v.trim()
            if (ks.isNotEmpty() && vs.isNotEmpty()) {
                cleanGlossary[ks] = vs
            }
        }
        return copy(
            imageMode = cleanImageMode,
            customScenes = sanitizeCustomScenes(customScenes),
            quickProfileId = quickProfileId.trim(),
            quickModel = quickModel.trim(),
            quickReasoningEffort = cleanQuickEffort,
            glossary = cleanGlossary,
        )
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): TranslationConfig {
            val glossaryMap = LinkedHashMap<String, String>()
            (obj["glossary"] as? JsonObject)?.entries?.take(ConfigConstants.GLOSSARY_MAX)?.forEach { (k, v) ->
                val ks = k.trim()
                val vs = (v as? JsonPrimitive)?.content?.trim() ?: v.toString().trim()
                if (ks.isNotEmpty() && vs.isNotEmpty()) {
                    glossaryMap[ks] = vs
                }
            }
            val scenesList = (obj["custom_scenes"] as? JsonArray)?.mapNotNull { elem ->
                val m = elem as? JsonObject ?: return@mapNotNull null
                CustomScene(
                    id = m.str("id") ?: "",
                    label = m.str("label") ?: "",
                    prompt = m.str("prompt") ?: "",
                )
            } ?: emptyList()

            return TranslationConfig(
                sourceLang = obj.str("source_lang") ?: "auto",
                targetLang = obj.str("target_lang") ?: "zh",
                imageMode = obj.str("image_mode") ?: "vision",
                supplementaryPrompt = obj.str("supplementary_prompt") ?: "",
                ocrLangs = obj.str("ocr_langs") ?: "eng+chi_sim",
                autoCopyResult = obj.bool("auto_copy_result") ?: false,
                autoDictionary = obj.bool("auto_dictionary") ?: false,
                scene = obj.str("scene") ?: "general",
                glossary = glossaryMap,
                tesseractPath = obj.str("tesseract_path") ?: "",
                customScenes = scenesList,
                quickProfileId = obj.str("quick_profile_id") ?: "",
                quickModel = obj.str("quick_model") ?: "",
                quickReasoningEffort = obj.str("quick_reasoning_effort") ?: "",
            ).sanitized()
        }
    }
}

@Serializable
data class HotkeysConfig(
    val translate: String = "Ctrl+Return",
    val screenshot: String = "Ctrl+Shift+S",
    @SerialName("paste_image") val pasteImage: String = "Ctrl+Shift+V",
    @SerialName("swap_langs") val swapLangs: String = "Ctrl+Shift+X",
    @SerialName("copy_result") val copyResult: String = "Ctrl+Shift+C",
    @SerialName("extract_text") val extractText: String = "Ctrl+Shift+T",
    val summon: String = "Ctrl+Alt+T",
    @SerialName("quick_translate") val quickTranslate: String = "Ctrl+Alt+Q",
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): HotkeysConfig = HotkeysConfig(
            translate = obj.str("translate") ?: "Ctrl+Return",
            screenshot = obj.str("screenshot") ?: "Ctrl+Shift+S",
            pasteImage = obj.str("paste_image") ?: "Ctrl+Shift+V",
            swapLangs = obj.str("swap_langs") ?: "Ctrl+Shift+X",
            copyResult = obj.str("copy_result") ?: "Ctrl+Shift+C",
            extractText = obj.str("extract_text") ?: "Ctrl+Shift+T",
            summon = obj.str("summon") ?: "Ctrl+Alt+T",
            quickTranslate = obj.str("quick_translate") ?: "Ctrl+Alt+Q",
        )
    }
}

@Serializable
data class TtsConfig(
    val voice: String = "zh-CN-XiaoxiaoNeural",
    val rate: Int = 0,
    @SerialName("auto_pronounce") val autoPronounce: Boolean = false,
) {
    fun sanitized(): TtsConfig = copy(
        voice = voice.trim().ifEmpty { "zh-CN-XiaoxiaoNeural" },
        rate = rate.coerceIn(ConfigConstants.TTS_RATE_MIN, ConfigConstants.TTS_RATE_MAX),
    )

    companion object {
        fun fromJsonObject(obj: JsonObject): TtsConfig = TtsConfig(
            voice = obj.str("voice") ?: "zh-CN-XiaoxiaoNeural",
            rate = obj.numInt("rate") ?: 0,
            autoPronounce = obj.bool("auto_pronounce") ?: false,
        ).sanitized()
    }
}

@Serializable
data class UiConfig(
    val theme: String = "dark",
    @SerialName("window_width") val windowWidth: Int = 920,
    @SerialName("window_height") val windowHeight: Int = 640,
    @SerialName("window_maximized") val windowMaximized: Boolean = false,
    @SerialName("splitter_sizes") val splitterSizes: List<Int> = emptyList(),
    @SerialName("close_to_tray") val closeToTray: Boolean = true,
    @SerialName("auto_start") val autoStart: Boolean = false,
    val hotkeys: HotkeysConfig = HotkeysConfig(),
) {
    fun sanitized(): UiConfig = copy(
        theme = if (theme == "light") "light" else "dark",
    )

    companion object {
        fun fromJsonObject(obj: JsonObject): UiConfig = UiConfig(
            theme = if (obj.str("theme") == "light") "light" else "dark",
            windowWidth = (obj.numInt("window_width") ?: 920).coerceAtLeast(400),
            windowHeight = (obj.numInt("window_height") ?: 640).coerceAtLeast(320),
            windowMaximized = obj.bool("window_maximized") ?: false,
            splitterSizes = (obj["splitter_sizes"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toInt() }
                ?: emptyList(),
            closeToTray = obj.bool("close_to_tray") ?: true,
            autoStart = obj.bool("auto_start") ?: false,
            hotkeys = (obj["hotkeys"] as? JsonObject)?.let { HotkeysConfig.fromJsonObject(it) }
                ?: HotkeysConfig(),
        )
    }
}

@Serializable
data class HistoryEntry(
    val id: String = newShortId(),
    val ts: Double = 0.0,
    @SerialName("source_lang") val sourceLang: String = "auto",
    @SerialName("target_lang") val targetLang: String = "zh",
    val mode: String = "text",
    @SerialName("source_text") val sourceText: String = "",
    @SerialName("result_text") val resultText: String = "",
    val model: String = "",
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): HistoryEntry = HistoryEntry(
            id = obj.str("id")?.takeIf { it.isNotEmpty() } ?: newShortId(),
            ts = obj.dbl("ts") ?: 0.0,
            sourceLang = obj.str("source_lang") ?: "auto",
            targetLang = obj.str("target_lang") ?: "zh",
            mode = obj.str("mode") ?: "text",
            sourceText = obj.str("source_text") ?: "",
            resultText = obj.str("result_text") ?: "",
            model = obj.str("model") ?: "",
        )
    }
}

@Serializable
data class FavoriteEntry(
    val id: String = newShortId(),
    val ts: Double = 0.0,
    @SerialName("source_lang") val sourceLang: String = "auto",
    @SerialName("target_lang") val targetLang: String = "zh",
    val mode: String = "text",
    @SerialName("source_text") val sourceText: String = "",
    @SerialName("result_text") val resultText: String = "",
    val model: String = "",
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): FavoriteEntry? {
            val sourceText = obj.str("source_text")?.trim() ?: ""
            val resultText = obj.str("result_text")?.trim() ?: ""
            if (sourceText.isEmpty() || resultText.isEmpty()) return null
            return FavoriteEntry(
                id = obj.str("id")?.takeIf { it.isNotEmpty() } ?: newShortId(),
                ts = obj.dbl("ts") ?: 0.0,
                sourceLang = obj.str("source_lang") ?: "auto",
                targetLang = obj.str("target_lang") ?: "zh",
                mode = obj.str("mode") ?: "text",
                sourceText = sourceText,
                resultText = resultText,
                model = obj.str("model") ?: "",
            )
        }
    }
}

@Serializable
data class AppConfig(
    val version: Int = ConfigConstants.CURRENT_CONFIG_VERSION,
    @SerialName("active_profile_id") val activeProfileId: String = "default",
    val profiles: List<LlmProfile> = listOf(LlmProfile.defaultNamed()),
    val translation: TranslationConfig = TranslationConfig(),
    val ui: UiConfig = UiConfig(),
    val tts: TtsConfig = TtsConfig(),
    val jev: JevConfig = JevConfig(),
    val history: List<HistoryEntry> = emptyList(),
    @SerialName("history_limit") val historyLimit: Int = ConfigConstants.HISTORY_LIMIT_DEFAULT,
    val favorites: List<FavoriteEntry> = emptyList(),
    @SerialName("last_run_version") val lastRunVersion: String = "",
) {
    fun sanitized(): AppConfig {
        val nextProfiles = (if (profiles.isEmpty()) listOf(LlmProfile.defaultNamed()) else profiles)
            .map { it.sanitized() }
        val nextActiveId = if (nextProfiles.any { it.id == activeProfileId }) {
            activeProfileId
        } else {
            nextProfiles[0].id
        }
        val limit = historyLimit.coerceIn(0, ConfigConstants.HISTORY_LIMIT_MAX)
        return copy(
            activeProfileId = nextActiveId,
            profiles = nextProfiles,
            translation = translation.sanitized(),
            ui = ui.sanitized(),
            tts = tts.sanitized(),
            jev = jev.sanitized(),
            historyLimit = limit,
            history = history.take(limit),
            favorites = favorites.take(ConfigConstants.FAVORITES_MAX),
        )
    }

    fun needsSetup(): Boolean {
        if (profiles.size != 1) return false
        val p = profiles[0]
        val def = LlmProfile.defaultNamed()
        return p.id == "default" &&
            p.apiKey.isEmpty() &&
            p.baseUrl == def.baseUrl &&
            p.model == def.model
    }

    fun getActiveProfile(): LlmProfile =
        profiles.find { it.id == activeProfileId } ?: profiles[0]

    fun getProfile(id: String): LlmProfile? = profiles.find { it.id == id }

    fun withUpsertedProfile(profile: LlmProfile): AppConfig {
        val clean = profile.sanitized()
        val idx = profiles.indexOfFirst { it.id == clean.id }
        val next = if (idx >= 0) {
            profiles.toMutableList().apply { set(idx, clean) }
        } else {
            profiles + clean
        }
        return copy(profiles = next)
    }

    fun withRemovedProfile(id: String): AppConfig {
        if (profiles.size <= 1) return this
        val next = profiles.filter { it.id != id }
        if (next.size == profiles.size) return this
        val nextActive = if (activeProfileId == id) next[0].id else activeProfileId
        return copy(profiles = next, activeProfileId = nextActive)
    }

    fun withPushedHistory(
        sourceLang: String,
        targetLang: String,
        mode: String,
        sourceText: String,
        resultText: String,
        model: String,
        ts: Double? = null,
    ): AppConfig {
        val now = ts ?: (System.currentTimeMillis() / 1000.0)
        val entry = HistoryEntry(
            id = newShortId(),
            ts = now,
            sourceLang = sourceLang.ifEmpty { "auto" },
            targetLang = targetLang.ifEmpty { "zh" },
            mode = mode.ifEmpty { "text" },
            sourceText = sourceText.take(ConfigConstants.HISTORY_TEXT_MAX),
            resultText = resultText.take(ConfigConstants.HISTORY_TEXT_MAX),
            model = model,
        )
        val nextHistory = history.toMutableList()
        val first = nextHistory.firstOrNull()
        if (first != null &&
            first.sourceText == entry.sourceText &&
            first.resultText == entry.resultText &&
            first.sourceLang == entry.sourceLang &&
            first.targetLang == entry.targetLang
        ) {
            nextHistory[0] = entry
        } else {
            nextHistory.add(0, entry)
        }
        return copy(history = nextHistory.take(historyLimit))
    }

    fun withClearedHistory(): AppConfig = copy(history = emptyList())

    fun withToggledFavorite(
        sourceLang: String,
        targetLang: String,
        mode: String,
        sourceText: String,
        resultText: String,
        model: String,
    ): Pair<Boolean, AppConfig> {
        val src = sourceText.trim()
        val dst = resultText.trim()
        if (src.isEmpty() || dst.isEmpty()) return false to this
        val effTarget = targetLang.ifEmpty { "zh" }
        val existingIdx = favorites.indexOfFirst {
            it.sourceText == src && it.targetLang == effTarget
        }
        if (existingIdx >= 0) {
            val next = favorites.toMutableList().apply { removeAt(existingIdx) }
            return false to copy(favorites = next)
        }
        val entry = FavoriteEntry(
            id = newShortId(),
            ts = System.currentTimeMillis() / 1000.0,
            sourceLang = sourceLang.ifEmpty { "auto" },
            targetLang = effTarget,
            mode = mode.ifEmpty { "text" },
            sourceText = src.take(ConfigConstants.HISTORY_TEXT_MAX),
            resultText = dst.take(ConfigConstants.HISTORY_TEXT_MAX),
            model = model,
        )
        val next = (listOf(entry) + favorites).take(ConfigConstants.FAVORITES_MAX)
        return true to copy(favorites = next)
    }

    fun withRemovedFavorite(id: String): AppConfig =
        copy(favorites = favorites.filter { it.id != id })

    fun isFavorited(sourceText: String, targetLang: String): Boolean {
        val src = sourceText.trim()
        if (src.isEmpty()) return false
        return favorites.any { it.sourceText == src && it.targetLang == targetLang }
    }

    fun exportFavoritesMarkdown(): String {
        val sb = StringBuilder("# AI Translator 生词本 / 收藏夹\n\n")
        for (item in favorites) {
            sb.append("## ").append(item.sourceText.replace("\n", " ")).append("\n\n")
                .append("- 方向：`").append(item.sourceLang).append(" → ").append(item.targetLang)
                .append("`（").append(item.mode).append("）\n\n")
                .append(item.resultText).append("\n\n---\n\n")
        }
        return sb.toString()
    }

    fun exportFavoritesAnkiTsv(): String = favorites.joinToString("\n") { f ->
        val front = f.sourceText.replace('\t', ' ').replace('\r', ' ').replace("\n", "<br>")
        val back = f.resultText.replace('\t', ' ').replace('\r', ' ').replace("\n", "<br>")
        "$front\t$back"
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): AppConfig {
            val profiles = (obj["profiles"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(LlmProfile::fromJsonObject) }
                ?.ifEmpty { listOf(LlmProfile.defaultNamed()) }
                ?: listOf(LlmProfile.defaultNamed())

            var active = obj.str("active_profile_id") ?: ""
            if (profiles.none { it.id == active }) {
                active = profiles[0].id
            }
            val historyLimit = (obj.numInt("history_limit") ?: ConfigConstants.HISTORY_LIMIT_DEFAULT)
                .coerceIn(0, ConfigConstants.HISTORY_LIMIT_MAX)

            val history = (obj["history"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(HistoryEntry::fromJsonObject) }
                ?.take(historyLimit)
                ?: emptyList()

            val favorites = (obj["favorites"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(FavoriteEntry::fromJsonObject) }
                ?.take(ConfigConstants.FAVORITES_MAX)
                ?: emptyList()

            val loadedVersion = obj.numInt("version") ?: 1
            val rawTranslation = (obj["translation"] as? JsonObject)
                ?.let(TranslationConfig::fromJsonObject)
                ?: TranslationConfig()
            val translation = if (loadedVersion < 2) {
                rawTranslation.copy(autoDictionary = false)
            } else {
                rawTranslation
            }

            return AppConfig(
                version = maxOf(loadedVersion, ConfigConstants.CURRENT_CONFIG_VERSION),
                activeProfileId = active,
                profiles = profiles,
                translation = translation,
                ui = (obj["ui"] as? JsonObject)?.let(UiConfig::fromJsonObject) ?: UiConfig(),
                tts = (obj["tts"] as? JsonObject)?.let(TtsConfig::fromJsonObject) ?: TtsConfig(),
                jev = (obj["jev"] as? JsonObject)?.let(JevConfig::fromJsonObject) ?: JevConfig(),
                history = history,
                historyLimit = historyLimit,
                favorites = favorites,
                lastRunVersion = obj.str("last_run_version") ?: "",
            ).sanitized()
        }
    }
}

val CONFIG_JSON = Json {
    prettyPrint = true
    encodeDefaults = true
    ignoreUnknownKeys = true
    isLenient = true
}

fun parseAppConfigFromJson(raw: String): AppConfig {
    val root = CONFIG_JSON.parseToJsonElement(raw).jsonObject
    return AppConfig.fromJsonObject(root)
}

fun encodeAppConfigToJson(config: AppConfig): String =
    CONFIG_JSON.encodeToString(config.sanitized())

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.dbl(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.numInt(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull ?: (this[key] as? JsonPrimitive)?.doubleOrNull?.toInt()
