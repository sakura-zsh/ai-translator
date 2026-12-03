package com.sakura.aitranslator.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakura.aitranslator.core.ConfigConstants
import com.sakura.aitranslator.core.Languages
import com.sakura.aitranslator.core.MarkdownParser
import com.sakura.aitranslator.core.Presets
import com.sakura.aitranslator.core.displayModelLabel
import com.sakura.aitranslator.core.sanitizeReasoningEffort
import com.sakura.aitranslator.ui.MainUiState
import com.sakura.aitranslator.ui.components.ResultView
import com.sakura.aitranslator.ui.theme.LocalExtendedColors

@Composable
fun TranslateScreen(
    state: MainUiState,
    snackbarHostState: SnackbarHostState,
    onSourceChange: (String) -> Unit,
    onClearSource: () -> Unit,
    onClearImage: () -> Unit,
    onPasteText: () -> Unit,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onSelectSourceLang: (String) -> Unit,
    onSelectTargetLang: (String) -> Unit,
    onSwapLangs: () -> Unit,
    onSelectScene: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onTranslate: () -> Unit,
    onCancelTranslate: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCopyResult: () -> Unit,
) {
    val cfg = state.config
    val activeProfile = cfg.getActiveProfile()
    val ext = LocalExtendedColors.current
    var showRawResult by remember { mutableStateOf(false) }

    val allScenes = remember(cfg.translation.customScenes) {
        Presets.allScenePresets(cfg.translation.customScenes)
    }
    val currentSceneLabel = remember(cfg.translation.scene, allScenes) {
        if (cfg.translation.scene == Presets.AUTO_SCENE_ID) {
            "Jev 自动"
        } else {
            Presets.getScene(cfg.translation.scene, cfg.translation.customScenes).label
        }
    }

    val isFavorited = remember(cfg.favorites, state.sourceText, state.resultText, cfg.translation.targetLang) {
        state.sourceText.isNotBlank() &&
            state.resultText.isNotBlank() &&
            cfg.isFavorited(state.sourceText, cfg.translation.targetLang)
    }

    val pendingImageBitmap = remember(state.pendingImageBytes) {
        state.pendingImageBytes?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > 512) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(7.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "AI Translator",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onToggleTheme) {
                        Icon(
                            imageVector = if (cfg.ui.theme == "dark") Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "切换深浅主题",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onOpenHistory) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "历史与生词本",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "设置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val effort = sanitizeReasoningEffort(activeProfile.reasoningEffort)
                        val effortShort = ConfigConstants.EFFORT_SHORT_LABELS[effort] ?: effort
                        val modelLabel = "${displayModelLabel(activeProfile.model)} · $effortShort"

                        Surface(
                            onClick = { if (!state.busy) onOpenModelPicker() },
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = modelLabel,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }

                        if (state.busy) {
                            Button(
                                onClick = onCancelTranslate,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                                modifier = Modifier.height(46.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("停止", fontWeight = FontWeight.Medium)
                            }
                        } else {
                            Button(
                                onClick = onTranslate,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.height(46.dp),
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("翻译", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Language + Scene selector bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                var srcMenuOpen by remember { mutableStateOf(false) }
                Box {
                    LangPill(
                        label = Languages.displayName(cfg.translation.sourceLang),
                        enabled = !state.busy,
                        onClick = { srcMenuOpen = true },
                    )
                    DropdownMenu(
                        expanded = srcMenuOpen,
                        onDismissRequest = { srcMenuOpen = false },
                    ) {
                        Languages.SOURCE_LANGUAGES.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text(lang.label) },
                                onClick = {
                                    srcMenuOpen = false
                                    onSelectSourceLang(lang.code)
                                },
                            )
                        }
                    }
                }

                Surface(
                    onClick = { if (!state.busy && cfg.translation.sourceLang != "auto") onSwapLangs() },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(
                        alpha = if (cfg.translation.sourceLang == "auto") 0.35f else 1f
                    ),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Rounded.SwapHoriz,
                        contentDescription = "交换语言",
                        tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(
                            alpha = if (cfg.translation.sourceLang == "auto") 0.4f else 1f
                        ),
                        modifier = Modifier.padding(7.dp),
                    )
                }

                var dstMenuOpen by remember { mutableStateOf(false) }
                Box {
                    LangPill(
                        label = Languages.displayName(cfg.translation.targetLang),
                        enabled = !state.busy,
                        onClick = { dstMenuOpen = true },
                    )
                    DropdownMenu(
                        expanded = dstMenuOpen,
                        onDismissRequest = { dstMenuOpen = false },
                    ) {
                        Languages.TARGET_LANGUAGES.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text(lang.label) },
                                onClick = {
                                    dstMenuOpen = false
                                    onSelectTargetLang(lang.code)
                                },
                            )
                        }
                    }
                }

                var sceneMenuOpen by remember { mutableStateOf(false) }
                Box {
                    Surface(
                        onClick = { if (!state.busy) sceneMenuOpen = true },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = currentSceneLabel,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "选择场景",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = sceneMenuOpen,
                        onDismissRequest = { sceneMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(Presets.AUTO_SCENE_LABEL) },
                            onClick = {
                                sceneMenuOpen = false
                                onSelectScene(Presets.AUTO_SCENE_ID)
                            },
                        )
                        allScenes.forEach { scene ->
                            DropdownMenuItem(
                                text = { Text(scene.label) },
                                onClick = {
                                    sceneMenuOpen = false
                                    onSelectScene(scene.id)
                                },
                            )
                        }
                    }
                }
            }

            // Source Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "原文",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.sourceText.trim().isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${state.sourceText.trim().length} 字",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = onPasteText, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.ContentPaste,
                                contentDescription = "粘贴文本",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        var imgMenuOpen by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { if (!state.busy) imgMenuOpen = true },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = "图片视觉翻译",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = imgMenuOpen,
                                onDismissRequest = { imgMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
                                    text = { Text("从相册选择图片 (Vision)") },
                                    onClick = {
                                        imgMenuOpen = false
                                        onPickImage()
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.CameraAlt, contentDescription = null) },
                                    text = { Text("拍照翻译 (Vision)") },
                                    onClick = {
                                        imgMenuOpen = false
                                        onTakePhoto()
                                    },
                                )
                            }
                        }
                        if (state.sourceText.isNotEmpty() || state.pendingImageBytes != null) {
                            IconButton(onClick = onClearSource, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.Rounded.Clear,
                                    contentDescription = "清空",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    if (state.pendingImageBytes != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (pendingImageBitmap != null) {
                                Image(
                                    bitmap = pendingImageBitmap,
                                    contentDescription = "待翻译图片",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                text = "已附带图片（Vision 视觉翻译）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onClearImage, modifier = Modifier.size(30.dp)) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "移除图片",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                    ) {
                        val minFieldHeight = maxHeight
                        BasicTextField(
                            value = state.sourceText,
                            onValueChange = onSourceChange,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 15.5.sp,
                                lineHeight = 25.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = minFieldHeight),
                            decorationBox = { innerTextField ->
                                Box {
                                    if (state.sourceText.isEmpty()) {
                                        Text(
                                            text = "输入要翻译的文本，或点右上角图片图标使用 Vision 识别翻译…",
                                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                        )
                    }
                }
            }

            // Result Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "译文",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.lastResultMode == "dict" && state.resultText.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                            ) {
                                Text(
                                    text = "词典",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (state.resultText.isNotBlank() &&
                            (state.lastResultMode == "dict" || MarkdownParser.hasRichFormatting(state.resultText))
                        ) {
                            Surface(
                                onClick = { showRawResult = !showRawResult },
                                shape = CircleShape,
                                color = if (showRawResult) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            ) {
                                Text(
                                    text = if (showRawResult) "排版" else "纯文本",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (showRawResult) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            onClick = onToggleFavorite,
                            enabled = state.sourceText.isNotBlank() && state.resultText.isNotBlank(),
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (isFavorited) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                contentDescription = if (isFavorited) "取消收藏" else "收藏到生词本",
                                modifier = Modifier.size(19.dp),
                                tint = if (isFavorited) ext.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            onClick = onCopyResult,
                            enabled = state.resultText.isNotBlank(),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "复制译文",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "复制",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        ResultView(
                            text = state.resultText,
                            mode = state.lastResultMode,
                            busy = state.busy,
                            rawMode = showRawResult,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Compact status line
            Text(
                text = state.status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun LangPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.widthIn(min = 72.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
