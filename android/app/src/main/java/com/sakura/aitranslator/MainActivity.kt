package com.sakura.aitranslator

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.sakura.aitranslator.ui.AppScreen
import com.sakura.aitranslator.ui.MainViewModel
import com.sakura.aitranslator.ui.SettingsTab
import com.sakura.aitranslator.ui.components.FirstRunDialog
import com.sakura.aitranslator.ui.components.ModelPickerSheet
import com.sakura.aitranslator.ui.screens.HistoryScreen
import com.sakura.aitranslator.ui.screens.SettingsScreen
import com.sakura.aitranslator.ui.screens.TranslateScreen
import com.sakura.aitranslator.ui.theme.AiTranslatorTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsState()
            val darkTheme = state.config.ui.theme != "light"
            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            LaunchedEffect(darkTheme) {
                val transparent = Color.Transparent.toArgb()
                if (darkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(transparent),
                        navigationBarStyle = SystemBarStyle.dark(transparent),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(transparent, transparent),
                        navigationBarStyle = SystemBarStyle.light(transparent, transparent),
                    )
                }
            }

            LaunchedEffect(state.snackbarMessage) {
                val msg = state.snackbarMessage ?: return@LaunchedEffect
                snackbarHostState.showSnackbar(msg)
                viewModel.consumeSnackbar()
            }

            // Media & File launchers
            val pickMediaLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.PickVisualMedia()
            ) { uri: Uri? ->
                if (uri != null) {
                    scope.launch {
                        readUriBytes(uri)?.let { viewModel.attachImage(it) }
                    }
                }
            }

            var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
            val takePictureLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.TakePicture()
            ) { ok ->
                val uri = pendingCameraUri
                if (ok && uri != null) {
                    scope.launch {
                        readUriBytes(uri)?.let { viewModel.attachImage(it) }
                    }
                }
            }

            val exportConfigLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri: Uri? ->
                if (uri != null) {
                    scope.launch {
                        val ok = writeUriText(uri, viewModel.exportConfigJson())
                        val msg = if (ok) "已导出 config.json" else "导出 config.json 失败"
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }

            val importConfigLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    scope.launch {
                        val raw = readUriText(uri)
                        if (raw == null) {
                            snackbarHostState.showSnackbar("读取配置文件失败")
                        } else {
                            viewModel.importConfigJson(raw)
                                .onFailure { e ->
                                    snackbarHostState.showSnackbar("导入失败：${e.message ?: e}")
                                }
                        }
                    }
                }
            }

            var pendingExportContent by remember { mutableStateOf("") }
            val exportFavoritesLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("text/plain")
            ) { uri: Uri? ->
                if (uri != null) {
                    scope.launch {
                        val ok = writeUriText(uri, pendingExportContent)
                        snackbarHostState.showSnackbar(if (ok) "已导出词本文件" else "导出失败")
                    }
                }
            }

            AiTranslatorTheme(darkTheme = darkTheme) {
                if (!state.loaded) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    BackHandler(enabled = state.activeScreen != AppScreen.Translate) {
                        viewModel.openScreen(AppScreen.Translate)
                    }

                    when (state.activeScreen) {
                        AppScreen.Translate -> {
                            TranslateScreen(
                                state = state,
                                snackbarHostState = snackbarHostState,
                                onSourceChange = viewModel::setSourceText,
                                onClearSource = viewModel::clearSource,
                                onClearImage = viewModel::clearImage,
                                onPasteText = {
                                    val pasted = viewModel.readClipboardText()
                                    if (!pasted.isNullOrEmpty()) {
                                        viewModel.setSourceText(pasted)
                                    }
                                },
                                onPickImage = {
                                    pickMediaLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onTakePhoto = {
                                    val photoFile = File(cacheDir, "camera_${System.currentTimeMillis()}.jpg")
                                    val uri = FileProvider.getUriForFile(
                                        this@MainActivity,
                                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                                        photoFile,
                                    )
                                    pendingCameraUri = uri
                                    takePictureLauncher.launch(uri)
                                },
                                onSelectSourceLang = viewModel::setSourceLang,
                                onSelectTargetLang = viewModel::setTargetLang,
                                onSwapLangs = viewModel::swapLanguages,
                                onSelectScene = viewModel::setScene,
                                onToggleTheme = viewModel::toggleTheme,
                                onOpenHistory = { viewModel.openScreen(AppScreen.History) },
                                onOpenSettings = { viewModel.openSettings(SettingsTab.LLM, null) },
                                onOpenModelPicker = { viewModel.setModelPickerOpen(true) },
                                onTranslate = viewModel::translate,
                                onCancelTranslate = viewModel::cancelTranslate,
                                onToggleFavorite = viewModel::toggleCurrentFavorite,
                                onCopyResult = { viewModel.copyTextToClipboard(state.resultText) },
                            )
                        }

                        AppScreen.History -> {
                            HistoryScreen(
                                config = state.config,
                                onBack = { viewModel.openScreen(AppScreen.Translate) },
                                onSelectEntry = viewModel::loadHistoryEntry,
                                onCopyResult = { entry ->
                                    viewModel.copyTextToClipboard(entry.resultText)
                                },
                                onToggleFavorite = viewModel::toggleHistoryEntryFavorite,
                                onRemoveFavorite = viewModel::removeFavorite,
                                onExportFavorites = { format ->
                                    val isAnki = format == "anki_tsv"
                                    pendingExportContent = if (isAnki) {
                                        state.config.exportFavoritesAnkiTsv()
                                    } else {
                                        state.config.exportFavoritesMarkdown()
                                    }
                                    val fileName = if (isAnki) {
                                        "ai-translator-favorites.tsv"
                                    } else {
                                        "ai-translator-favorites.md"
                                    }
                                    exportFavoritesLauncher.launch(fileName)
                                },
                                onClearHistory = viewModel::clearHistory,
                            )
                        }

                        AppScreen.Settings -> {
                            SettingsScreen(
                                config = state.config,
                                initialTab = state.settingsTab,
                                initialProfileId = state.settingsProfileId,
                                onBack = { viewModel.openScreen(AppScreen.Translate) },
                                onSave = { nextCfg -> viewModel.saveConfig(nextCfg) },
                                onTestLlm = viewModel::testProfileConnection,
                                onFetchLlmModels = viewModel::fetchProfileModels,
                                onTestJev = viewModel::testJevConnection,
                                onFetchJevModels = viewModel::fetchJevModels,
                                onExportConfigFile = {
                                    exportConfigLauncher.launch("ai-translator-config.json")
                                },
                                onCopyConfigJson = {
                                    viewModel.copyTextToClipboard(
                                        viewModel.exportConfigJson(),
                                        label = "已复制完整配置 JSON 到剪贴板",
                                    )
                                },
                                onImportConfigFile = {
                                    importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                },
                                onImportConfigJsonText = viewModel::importConfigJson,
                            )
                        }
                    }

                    if (state.modelPickerOpen) {
                        ModelPickerSheet(
                            profiles = state.config.profiles,
                            activeProfile = state.config.getActiveProfile(),
                            onDismiss = { viewModel.setModelPickerOpen(false) },
                            onSelectProvider = viewModel::selectProvider,
                            onSelectModel = viewModel::selectModel,
                            onChangeEffort = viewModel::changeEffort,
                            onOpenSettingsForProfile = { pid ->
                                viewModel.openSettings(SettingsTab.LLM, pid)
                            },
                        )
                    }

                    if (state.firstRunOpen) {
                        FirstRunDialog(
                            config = state.config,
                            onTestConnection = viewModel::testProfileConnection,
                            onFetchModels = viewModel::fetchProfileModels,
                            onImportConfigFile = {
                                importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            },
                            onComplete = viewModel::completeFirstRun,
                            onSkip = viewModel::dismissFirstRun,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val type = intent.type ?: return
        if (type.startsWith("text/")) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleIncomingShareText(sharedText, autoTranslate = true)
            }
        } else if (type.startsWith("image/")) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                val bytes = runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    viewModel.handleIncomingShareImage(bytes)
                }
            }
        }
    }

    private suspend fun readUriBytes(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
    }

    private suspend fun readUriText(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
    }

    private suspend fun writeUriText(uri: Uri, content: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(content)
            }
            true
        }.getOrDefault(false)
    }
}
