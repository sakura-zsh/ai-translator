package com.sakura.aitranslator.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sakura.aitranslator.BuildConfig
import com.sakura.aitranslator.core.AppConfig
import com.sakura.aitranslator.core.ConfigConstants
import com.sakura.aitranslator.core.ConfigStore
import com.sakura.aitranslator.core.HistoryEntry
import com.sakura.aitranslator.core.JevClient
import com.sakura.aitranslator.core.JevConfig
import com.sakura.aitranslator.core.LlmClient
import com.sakura.aitranslator.core.LlmProfile
import com.sakura.aitranslator.core.Presets
import com.sakura.aitranslator.core.Translator
import com.sakura.aitranslator.core.encodeAppConfigToJson
import com.sakura.aitranslator.core.parseAppConfigFromJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class AppScreen {
    Translate,
    History,
    Settings,
}

enum class SettingsTab(val label: String) {
    LLM("LLM 配置"),
    TRANSLATION("翻译设置"),
    JEV("Jev 判断"),
    APPEARANCE("外观与备份"),
}

data class MainUiState(
    val loaded: Boolean = false,
    val config: AppConfig = AppConfig(),
    val sourceText: String = "",
    val resultText: String = "",
    val pendingImageBytes: ByteArray? = null,
    val busy: Boolean = false,
    val status: String = "就绪",
    val lastResultMode: String = "text",
    val lastResultModel: String = "",
    val activeScreen: AppScreen = AppScreen.Translate,
    val settingsTab: SettingsTab = SettingsTab.LLM,
    val settingsProfileId: String? = null,
    val modelPickerOpen: Boolean = false,
    val firstRunOpen: Boolean = false,
    val snackbarMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = ConfigStore(application)
    private val translator = Translator()
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeTranslateJob: Job? = null
    private var pendingIncomingAction: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            var cfg = store.load()
            val prevVersion = cfg.lastRunVersion
            val needsSetup = cfg.needsSetup()
            if (cfg.lastRunVersion != BuildConfig.VERSION_NAME) {
                cfg = store.save(cfg.copy(lastRunVersion = BuildConfig.VERSION_NAME))
            }
            val initialStatus = if (prevVersion.isNotEmpty() && prevVersion != BuildConfig.VERSION_NAME) {
                "已更新到 v${BuildConfig.VERSION_NAME}"
            } else {
                "就绪"
            }
            _uiState.update {
                it.copy(
                    loaded = true,
                    config = cfg,
                    status = initialStatus,
                    firstRunOpen = needsSetup,
                )
            }
            pendingIncomingAction?.invoke()
            pendingIncomingAction = null
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun setSourceText(text: String) {
        _uiState.update { it.copy(sourceText = text) }
    }

    fun clearSource() {
        _uiState.update {
            it.copy(sourceText = "", pendingImageBytes = null)
        }
    }

    fun attachImage(bytes: ByteArray) {
        _uiState.update {
            it.copy(
                pendingImageBytes = bytes,
                activeScreen = AppScreen.Translate,
                status = "已附带图片，点击「翻译」开始视觉识别翻译",
            )
        }
    }

    fun clearImage() {
        _uiState.update { it.copy(pendingImageBytes = null) }
    }

    fun openScreen(screen: AppScreen) {
        _uiState.update { it.copy(activeScreen = screen) }
    }

    fun openSettings(tab: SettingsTab = SettingsTab.LLM, profileId: String? = null) {
        _uiState.update {
            it.copy(
                activeScreen = AppScreen.Settings,
                settingsTab = tab,
                settingsProfileId = profileId,
                modelPickerOpen = false,
            )
        }
    }

    fun setModelPickerOpen(open: Boolean) {
        _uiState.update { it.copy(modelPickerOpen = open) }
    }

    fun dismissFirstRun() {
        _uiState.update { it.copy(firstRunOpen = false) }
    }

    fun completeFirstRun(nextConfig: AppConfig) {
        viewModelScope.launch {
            val saved = store.save(nextConfig.copy(lastRunVersion = BuildConfig.VERSION_NAME))
            _uiState.update {
                it.copy(
                    config = saved,
                    firstRunOpen = false,
                    status = "已完成初始配置",
                )
            }
        }
    }

    fun saveConfig(nextConfig: AppConfig, statusMessage: String = "设置已保存") {
        viewModelScope.launch {
            val saved = store.save(nextConfig)
            _uiState.update {
                it.copy(
                    config = saved,
                    status = statusMessage,
                    snackbarMessage = statusMessage,
                )
            }
        }
    }

    fun toggleTheme() {
        val cur = _uiState.value.config
        val nextTheme = if (cur.ui.theme == "dark") "light" else "dark"
        val updated = cur.copy(ui = cur.ui.copy(theme = nextTheme))
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved) }
        }
    }

    fun setSourceLang(code: String) {
        val cur = _uiState.value.config
        val updated = cur.copy(translation = cur.translation.copy(sourceLang = code))
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved) }
        }
    }

    fun setTargetLang(code: String) {
        val cur = _uiState.value.config
        val updated = cur.copy(translation = cur.translation.copy(targetLang = code))
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved) }
        }
    }

    fun setScene(sceneId: String) {
        val cur = _uiState.value.config
        val updated = cur.copy(translation = cur.translation.copy(scene = sceneId))
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved) }
        }
    }

    fun swapLanguages() {
        val st = _uiState.value
        val cur = st.config
        if (cur.translation.sourceLang == "auto") return
        val nextSource = cur.translation.targetLang
        val nextTarget = cur.translation.sourceLang
        val updated = cur.copy(
            translation = cur.translation.copy(
                sourceLang = nextSource,
                targetLang = nextTarget,
            )
        )
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { prev ->
                if (prev.resultText.isNotBlank()) {
                    prev.copy(
                        config = saved,
                        sourceText = prev.resultText,
                        resultText = "",
                        pendingImageBytes = null,
                    )
                } else {
                    prev.copy(config = saved)
                }
            }
        }
    }

    fun selectProvider(profileId: String) {
        val cur = _uiState.value.config
        if (cur.profiles.none { it.id == profileId }) return
        val updated = cur.copy(activeProfileId = profileId)
        viewModelScope.launch {
            val saved = store.save(updated)
            val prof = saved.getActiveProfile()
            val msg = if (prof.models.isEmpty()) {
                "已切换到 ${prof.name}（暂无候选模型，请点「管理候选模型…」添加）"
            } else {
                "已切换服务商：${prof.name} · ${prof.model}"
            }
            _uiState.update { it.copy(config = saved, status = msg) }
        }
    }

    fun selectModel(profileId: String, model: String) {
        val cur = _uiState.value.config
        val prevVision = cur.getProfile(profileId)?.visionModel ?: ""
        val nextProfiles = cur.profiles.map { p ->
            if (p.id == profileId) {
                val clean = model.trim()
                val nextModels = if (clean.isNotEmpty() && clean != ConfigConstants.MODEL_AUTO && clean !in p.models) {
                    (listOf(clean) + p.models).take(ConfigConstants.MODEL_CANDIDATES_MAX)
                } else {
                    p.models
                }
                p.copy(model = clean, models = nextModels)
            } else {
                p
            }
        }
        val updated = cur.copy(profiles = nextProfiles)
        viewModelScope.launch {
            val saved = store.save(updated)
            val msg = if (prevVision.isNotEmpty()) {
                "已切换模型：$model（图片翻译仍用 $prevVision）"
            } else {
                "已切换模型：$model"
            }
            _uiState.update { it.copy(config = saved, status = msg) }
        }
    }

    fun changeEffort(profileId: String, effort: String) {
        val cur = _uiState.value.config
        val nextProfiles = cur.profiles.map { p ->
            if (p.id == profileId) p.copy(reasoningEffort = effort) else p
        }
        val updated = cur.copy(profiles = nextProfiles)
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved) }
        }
    }

    fun cancelTranslate() {
        activeTranslateJob?.cancel()
        activeTranslateJob = null
        _uiState.update { it.copy(busy = false, status = "已停止翻译") }
    }

    fun translate() {
        val st = _uiState.value
        if (st.busy) return
        val cfg = st.config
        val profile = cfg.getActiveProfile()
        val imgBytes = st.pendingImageBytes

        if (imgBytes != null) {
            activeTranslateJob = viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        busy = true,
                        resultText = "",
                        status = "正在调用视觉模型翻译图片…",
                    )
                }
                try {
                    val res = translator.translateImageVision(
                        imageBytes = imgBytes,
                        sourceLang = cfg.translation.sourceLang,
                        targetLang = cfg.translation.targetLang,
                        profile = profile,
                        translationCfg = cfg.translation,
                    )
                    val latestCfg = _uiState.value.config
                    val withHistory = latestCfg.withPushedHistory(
                        sourceLang = cfg.translation.sourceLang,
                        targetLang = cfg.translation.targetLang,
                        mode = res.mode,
                        sourceText = "[图片视觉翻译]",
                        resultText = res.text,
                        model = res.model,
                    )
                    val saved = store.save(withHistory)
                    if (saved.translation.autoCopyResult && res.text.isNotBlank()) {
                        copyTextToClipboard(res.text, showSnackbar = false)
                    }
                    val statusParts = buildList {
                        add("完成 · ${res.model} (${res.mode})")
                        res.qualityScore?.let { add("评分 ${(it * 100).roundToInt()}%") }
                        addAll(res.notes)
                        addAll(res.warnings)
                    }
                    _uiState.update {
                        it.copy(
                            config = saved,
                            resultText = res.text,
                            lastResultMode = res.mode,
                            lastResultModel = res.model,
                            status = statusParts.joinToString(" · "),
                        )
                    }
                } catch (e: CancellationException) {
                    _uiState.update { it.copy(status = "已停止翻译") }
                } catch (e: Exception) {
                    _uiState.update { it.copy(status = "图片翻译失败：${e.message ?: e}") }
                } finally {
                    _uiState.update { it.copy(busy = false) }
                    activeTranslateJob = null
                }
            }
            return
        }

        val cleaned = st.sourceText.trim()
        if (cleaned.isEmpty()) {
            _uiState.update { it.copy(status = "请输入需要翻译的文本或选择图片") }
            return
        }

        activeTranslateJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    resultText = "",
                    lastResultMode = if (cfg.translation.scene == Presets.DICTIONARY_SCENE_ID) "dict" else "text",
                    status = "正在翻译…",
                )
            }
            try {
                val res = translator.translateTextWithJevStream(
                    text = cleaned,
                    sourceLang = cfg.translation.sourceLang,
                    targetLang = cfg.translation.targetLang,
                    profile = profile,
                    translationCfg = cfg.translation,
                    jevCfg = cfg.jev,
                    onDelta = { delta ->
                        _uiState.update { prev -> prev.copy(resultText = prev.resultText + delta) }
                    },
                    onReset = {
                        _uiState.update { prev -> prev.copy(resultText = "") }
                    },
                )
                val latestCfg = _uiState.value.config
                val withHistory = latestCfg.withPushedHistory(
                    sourceLang = cfg.translation.sourceLang,
                    targetLang = cfg.translation.targetLang,
                    mode = res.mode,
                    sourceText = cleaned,
                    resultText = res.text,
                    model = res.model,
                )
                val saved = store.save(withHistory)
                if (saved.translation.autoCopyResult && res.text.isNotBlank()) {
                    copyTextToClipboard(res.text, showSnackbar = false)
                }
                val eff = profile.reasoningEffort.takeIf { it.isNotEmpty() }
                    ?.let { ConfigConstants.EFFORT_SHORT_LABELS[it] ?: it }
                val statusParts = buildList {
                    add("完成 · ${res.model}")
                    if (eff != null) add("effort: $eff")
                    res.qualityScore?.let { add("评分 ${(it * 100).roundToInt()}%") }
                    addAll(res.notes)
                    addAll(res.warnings)
                }
                _uiState.update {
                    it.copy(
                        config = saved,
                        resultText = res.text,
                        lastResultMode = res.mode,
                        lastResultModel = res.model,
                        status = statusParts.joinToString(" · "),
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(status = "已停止翻译") }
            } catch (e: Exception) {
                _uiState.update { it.copy(status = "翻译失败：${e.message ?: e}") }
            } finally {
                _uiState.update { it.copy(busy = false) }
                activeTranslateJob = null
            }
        }
    }

    fun toggleCurrentFavorite() {
        val st = _uiState.value
        val src = st.sourceText.trim()
        val dst = st.resultText.trim()
        if (src.isEmpty() || dst.isEmpty()) return
        val (favorited, updated) = st.config.withToggledFavorite(
            sourceLang = st.config.translation.sourceLang,
            targetLang = st.config.translation.targetLang,
            mode = st.lastResultMode,
            sourceText = src,
            resultText = dst,
            model = st.lastResultModel,
        )
        viewModelScope.launch {
            val saved = store.save(updated)
            val msg = if (favorited) "已收藏到生词本" else "已从生词本移除"
            _uiState.update { it.copy(config = saved, status = msg, snackbarMessage = msg) }
        }
    }

    fun toggleHistoryEntryFavorite(entry: HistoryEntry) {
        val cur = _uiState.value.config
        val (favorited, updated) = cur.withToggledFavorite(
            sourceLang = entry.sourceLang,
            targetLang = entry.targetLang,
            mode = entry.mode,
            sourceText = entry.sourceText,
            resultText = entry.resultText,
            model = entry.model,
        )
        viewModelScope.launch {
            val saved = store.save(updated)
            val msg = if (favorited) "已收藏到生词本" else "已从生词本移除"
            _uiState.update { it.copy(config = saved, snackbarMessage = msg) }
        }
    }

    fun removeFavorite(id: String) {
        val updated = _uiState.value.config.withRemovedFavorite(id)
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved, snackbarMessage = "已移出生词本") }
        }
    }

    fun clearHistory() {
        val updated = _uiState.value.config.withClearedHistory()
        viewModelScope.launch {
            val saved = store.save(updated)
            _uiState.update { it.copy(config = saved, snackbarMessage = "已清空历史记录") }
        }
    }

    fun loadHistoryEntry(entry: HistoryEntry) {
        _uiState.update {
            it.copy(
                pendingImageBytes = null,
                sourceText = entry.sourceText,
                resultText = entry.resultText,
                lastResultMode = entry.mode,
                lastResultModel = entry.model,
                activeScreen = AppScreen.Translate,
                status = "已载入记录（${entry.model.ifEmpty { entry.mode }}）",
            )
        }
    }

    fun copyTextToClipboard(text: String, showSnackbar: Boolean = true, label: String = "已复制译文到剪贴板") {
        if (text.isBlank()) return
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Translator", text))
        _uiState.update {
            it.copy(
                status = label,
                snackbarMessage = if (showSnackbar) label else it.snackbarMessage,
            )
        }
    }

    fun readClipboardText(): String? {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(getApplication())?.toString()
    }

    fun exportConfigJson(): String = encodeAppConfigToJson(_uiState.value.config)

    suspend fun importConfigJson(rawJson: String): Result<AppConfig> = runCatching {
        val parsed = parseAppConfigFromJson(rawJson)
        val saved = store.save(parsed.copy(lastRunVersion = BuildConfig.VERSION_NAME))
        _uiState.update {
            it.copy(
                config = saved,
                firstRunOpen = false,
                status = "已导入配置，共 ${saved.profiles.size} 个服务商",
                snackbarMessage = "已导入配置，共 ${saved.profiles.size} 个服务商",
            )
        }
        saved
    }

    fun handleIncomingShareText(text: String, autoTranslate: Boolean = true) {
        val action = {
            _uiState.update {
                it.copy(
                    pendingImageBytes = null,
                    sourceText = text,
                    activeScreen = AppScreen.Translate,
                )
            }
            if (autoTranslate && text.isNotBlank() && !_uiState.value.firstRunOpen) {
                translate()
            }
        }
        if (_uiState.value.loaded) action() else pendingIncomingAction = action
    }

    fun handleIncomingShareImage(bytes: ByteArray) {
        val action = {
            attachImage(bytes)
            if (!_uiState.value.firstRunOpen) {
                translate()
            }
        }
        if (_uiState.value.loaded) action() else pendingIncomingAction = action
    }

    suspend fun testProfileConnection(profile: LlmProfile): String =
        LlmClient(profile).testConnection()

    suspend fun fetchProfileModels(profile: LlmProfile): List<String> =
        LlmClient(profile).listModels()

    suspend fun testJevConnection(jev: JevConfig): String =
        JevClient(jev).testConnection()

    suspend fun fetchJevModels(jev: JevConfig): List<String> =
        JevClient(jev).listModels()
}
