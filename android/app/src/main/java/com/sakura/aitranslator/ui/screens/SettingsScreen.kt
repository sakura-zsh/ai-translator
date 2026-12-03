package com.sakura.aitranslator.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sakura.aitranslator.BuildConfig
import com.sakura.aitranslator.core.AppConfig
import com.sakura.aitranslator.core.ConfigConstants
import com.sakura.aitranslator.core.CustomScene
import com.sakura.aitranslator.core.JevConfig
import com.sakura.aitranslator.core.Languages
import com.sakura.aitranslator.core.LlmProfile
import com.sakura.aitranslator.core.Presets
import com.sakura.aitranslator.core.Providers
import com.sakura.aitranslator.core.likelyReasoningModel
import com.sakura.aitranslator.core.newShortId
import com.sakura.aitranslator.ui.SettingsTab
import com.sakura.aitranslator.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    config: AppConfig,
    initialTab: SettingsTab,
    initialProfileId: String?,
    onBack: () -> Unit,
    onSave: (AppConfig) -> Unit,
    onTestLlm: suspend (LlmProfile) -> String,
    onFetchLlmModels: suspend (LlmProfile) -> List<String>,
    onTestJev: suspend (JevConfig) -> String,
    onFetchJevModels: suspend (JevConfig) -> List<String>,
    onExportConfigFile: () -> Unit,
    onCopyConfigJson: () -> Unit,
    onImportConfigFile: () -> Unit,
    onImportConfigJsonText: suspend (String) -> Result<AppConfig>,
) {
    val scope = rememberCoroutineScope()
    var tab by remember(initialTab) { mutableStateOf(initialTab) }
    var draft by remember { mutableStateOf(config) }
    var selectedPid by remember {
        mutableStateOf(
            if (initialProfileId != null && config.profiles.any { it.id == initialProfileId }) {
                initialProfileId
            } else {
                config.activeProfileId
            }
        )
    }
    var glossaryText by remember { mutableStateOf(Presets.formatGlossary(config.translation.glossary)) }

    LaunchedEffect(config) {
        draft = config
        glossaryText = Presets.formatGlossary(config.translation.glossary)
        if (draft.profiles.none { it.id == selectedPid }) {
            selectedPid = draft.activeProfileId
        }
    }

    val activeProfile = remember(draft.profiles, selectedPid) {
        draft.profiles.find { it.id == selectedPid } ?: draft.profiles[0]
    }

    val allScenes = remember(draft.translation.customScenes) {
        Presets.allScenePresets(draft.translation.customScenes)
    }

    var catalogOpen by remember { mutableStateOf(false) }
    var sceneManagerOpen by remember { mutableStateOf(false) }
    var pasteJsonOpen by remember { mutableStateOf(false) }

    fun updateActiveProfile(updater: (LlmProfile) -> LlmProfile) {
        draft = draft.copy(
            profiles = draft.profiles.map { p -> if (p.id == activeProfile.id) updater(p) else p }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                        Text(
                            text = "设置",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val parsedGlossary = Presets.parseGlossary(glossaryText)
                                val limit = draft.historyLimit.coerceIn(0, ConfigConstants.HISTORY_LIMIT_MAX)
                                val next = draft.copy(
                                    historyLimit = limit,
                                    history = draft.history.take(limit),
                                    translation = draft.translation.copy(glossary = parsedGlossary),
                                ).sanitized()
                                onSave(next)
                                onBack()
                            },
                            shape = CircleShape,
                        ) {
                            Text("保存")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SettingsTab.entries.forEach { t ->
                            val selected = t == tab
                            Surface(
                                onClick = { tab = t },
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = t.label,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (tab) {
                SettingsTab.LLM -> LlmSettingsSection(
                    profiles = draft.profiles,
                    activeProfile = activeProfile,
                    onSelectProfile = { selectedPid = it },
                    onAddProfile = {
                        val p = LlmProfile(
                            id = newShortId(),
                            name = "新配置 ${draft.profiles.size + 1}",
                        )
                        draft = draft.copy(profiles = draft.profiles + p)
                        selectedPid = p.id
                    },
                    onDeleteProfile = {
                        if (draft.profiles.size > 1) {
                            val remaining = draft.profiles.filter { it.id != activeProfile.id }
                            draft = draft.copy(
                                profiles = remaining,
                                activeProfileId = if (draft.activeProfileId == activeProfile.id) {
                                    remaining[0].id
                                } else {
                                    draft.activeProfileId
                                },
                            )
                            selectedPid = remaining[0].id
                        }
                    },
                    onUpdateProfile = ::updateActiveProfile,
                    onOpenCatalog = { catalogOpen = true },
                    onTestLlm = onTestLlm,
                )

                SettingsTab.TRANSLATION -> TranslationSettingsSection(
                    draft = draft,
                    glossaryText = glossaryText,
                    allScenes = allScenes.map { it.id to it.label },
                    onUpdateTranslation = { updater ->
                        draft = draft.copy(translation = updater(draft.translation))
                    },
                    onGlossaryTextChange = { glossaryText = it },
                    onOpenSceneManager = { sceneManagerOpen = true },
                )

                SettingsTab.JEV -> JevSettingsSection(
                    jev = draft.jev,
                    onUpdateJev = { updater -> draft = draft.copy(jev = updater(draft.jev)) },
                    onTestJev = onTestJev,
                    onFetchJevModels = onFetchJevModels,
                )

                SettingsTab.APPEARANCE -> AppearanceBackupSection(
                    draft = draft,
                    onThemeChange = { theme ->
                        draft = draft.copy(ui = draft.ui.copy(theme = theme))
                    },
                    onHistoryLimitChange = { limit ->
                        draft = draft.copy(historyLimit = limit.coerceIn(0, ConfigConstants.HISTORY_LIMIT_MAX))
                    },
                    onExportConfigFile = onExportConfigFile,
                    onCopyConfigJson = onCopyConfigJson,
                    onImportConfigFile = onImportConfigFile,
                    onOpenPasteJson = { pasteJsonOpen = true },
                )
            }
        }
    }

    if (catalogOpen) {
        ModelCatalogDialog(
            profile = activeProfile,
            onFetchModels = onFetchLlmModels,
            onCacheOptions = { list ->
                updateActiveProfile { it.copy(modelOptions = list.take(ConfigConstants.MODEL_OPTIONS_MAX)) }
            },
            onConfirm = { checkedIds ->
                updateActiveProfile { p ->
                    val merged = p.models.toMutableList()
                    for (id in checkedIds) {
                        if (id !in merged && merged.size < ConfigConstants.MODEL_CANDIDATES_MAX) {
                            merged.add(id)
                        }
                    }
                    p.copy(models = merged)
                }
                catalogOpen = false
            },
            onDismiss = { catalogOpen = false },
        )
    }

    if (sceneManagerOpen) {
        CustomScenesDialog(
            customScenes = draft.translation.customScenes,
            onUpdateScenes = { nextScenes, fallbackToGeneral ->
                draft = draft.copy(
                    translation = draft.translation.copy(
                        customScenes = nextScenes,
                        scene = if (fallbackToGeneral) "general" else draft.translation.scene,
                    )
                )
            },
            onDismiss = { sceneManagerOpen = false },
        )
    }

    if (pasteJsonOpen) {
        var jsonInput by remember { mutableStateOf("") }
        var errMsg by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pasteJsonOpen = false },
            title = { Text("粘贴配置 JSON 导入") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "粘贴从桌面端或其它设备导出的 config.json 内容：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = jsonInput,
                        onValueChange = {
                            jsonInput = it
                            errMsg = null
                        },
                        minLines = 6,
                        maxLines = 10,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (errMsg != null) {
                        Text(
                            text = errMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            onImportConfigJsonText(jsonInput)
                                .onSuccess { pasteJsonOpen = false }
                                .onFailure { errMsg = "解析失败：${it.message ?: it}" }
                        }
                    },
                    enabled = jsonInput.isNotBlank(),
                ) {
                    Text("导入")
                }
            },
            dismissButton = {
                TextButton(onClick = { pasteJsonOpen = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun LlmSettingsSection(
    profiles: List<LlmProfile>,
    activeProfile: LlmProfile,
    onSelectProfile: (String) -> Unit,
    onAddProfile: () -> Unit,
    onDeleteProfile: () -> Unit,
    onUpdateProfile: ((LlmProfile) -> LlmProfile) -> Unit,
    onOpenCatalog: () -> Unit,
    onTestLlm: suspend (LlmProfile) -> String,
) {
    val scope = rememberCoroutineScope()
    val ext = LocalExtendedColors.current
    var showKey by remember(activeProfile.id) { mutableStateOf(false) }
    var newModelInput by remember(activeProfile.id) { mutableStateOf("") }
    var testStatus by remember(activeProfile.id) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }

    // Profile chips row
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "服务商配置",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = onAddProfile, shape = CircleShape) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("新增")
            }
            IconButton(
                onClick = onDeleteProfile,
                enabled = profiles.size > 1,
            ) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "删除配置",
                    tint = if (profiles.size > 1) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        profiles.forEach { p ->
            FilterChip(
                selected = p.id == activeProfile.id,
                onClick = { onSelectProfile(p.id) },
                label = { Text("${p.name} (${p.models.size})") },
            )
        }
    }

    // Template dropdown
    var tplMenuOpen by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { tplMenuOpen = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("套用服务商模板…", modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = tplMenuOpen,
            onDismissRequest = { tplMenuOpen = false },
        ) {
            Providers.TEMPLATES.forEach { tpl ->
                DropdownMenuItem(
                    text = { Text(tpl.name) },
                    onClick = {
                        tplMenuOpen = false
                        onUpdateProfile { p ->
                            val models = p.models.toMutableList()
                            listOf(tpl.textModel, tpl.visionModel).forEach { m ->
                                if (m.isNotEmpty() && m !in models && models.size < ConfigConstants.MODEL_CANDIDATES_MAX) {
                                    models.add(m)
                                }
                            }
                            p.copy(
                                name = tpl.name,
                                baseUrl = tpl.baseUrl,
                                apiProtocol = tpl.apiProtocol,
                                models = models,
                                model = tpl.textModel.ifEmpty { p.model },
                                visionModel = if (tpl.visionModel.isNotEmpty() && tpl.visionModel != tpl.textModel) {
                                    tpl.visionModel
                                } else {
                                    ""
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    OutlinedTextField(
        value = activeProfile.name,
        onValueChange = { v -> onUpdateProfile { it.copy(name = v) } },
        label = { Text("配置名称") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = activeProfile.baseUrl,
        onValueChange = { v -> onUpdateProfile { it.copy(baseUrl = v) } },
        label = { Text("Base URL") },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = activeProfile.apiKey,
        onValueChange = { v -> onUpdateProfile { it.copy(apiKey = v) } },
        label = { Text("API Key") },
        placeholder = { Text("sk-...") },
        singleLine = true,
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = "显示/隐藏",
                )
            }
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )

    // Protocol selector
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = activeProfile.apiProtocol == "chat_completions",
            onClick = { onUpdateProfile { it.copy(apiProtocol = "chat_completions") } },
            label = { Text("Chat Completions") },
        )
        FilterChip(
            selected = activeProfile.apiProtocol == "responses",
            onClick = { onUpdateProfile { it.copy(apiProtocol = "responses") } },
            label = { Text("Responses API") },
        )
    }

    // Temperature + Timeout + Max Tokens
    var tempText by remember(activeProfile.id, activeProfile.temperature) {
        mutableStateOf(activeProfile.temperature.toString())
    }
    var timeoutText by remember(activeProfile.id, activeProfile.timeoutS) {
        mutableStateOf(activeProfile.timeoutS.toInt().toString())
    }
    var maxTokText by remember(activeProfile.id, activeProfile.maxTokens) {
        mutableStateOf(activeProfile.maxTokens.toString())
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = tempText,
            onValueChange = { s ->
                tempText = s
                s.toDoubleOrNull()?.let { d ->
                    onUpdateProfile { it.copy(temperature = d.coerceIn(0.0, 2.0)) }
                }
            },
            label = { Text("Temp") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = timeoutText,
            onValueChange = { s ->
                timeoutText = s
                s.toDoubleOrNull()?.let { d ->
                    onUpdateProfile { it.copy(timeoutS = d.coerceAtLeast(5.0)) }
                }
            },
            label = { Text("超时(s)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = maxTokText,
            onValueChange = { s ->
                maxTokText = s
                s.toIntOrNull()?.let { n ->
                    if (n > 0) onUpdateProfile { it.copy(maxTokens = n) }
                }
            },
            label = { Text("Max Tokens") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1.2f),
        )
    }

    // Candidate models card
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "候选模型（${activeProfile.models.size}/${ConfigConstants.MODEL_CANDIDATES_MAX}）",
                    style = MaterialTheme.typography.titleSmall,
                )
                OutlinedButton(onClick = onOpenCatalog, shape = CircleShape) {
                    Icon(Icons.AutoMirrored.Rounded.ListAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("拉取列表…", fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newModelInput,
                    onValueChange = { newModelInput = it },
                    placeholder = { Text("输入模型 ID…") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val clean = newModelInput.trim()
                        if (clean.isNotEmpty()) {
                            onUpdateProfile { it.withAddedModel(clean) }
                            newModelInput = ""
                        }
                    },
                    shape = CircleShape,
                ) {
                    Text("添加")
                }
            }

            val autoCur = activeProfile.model == ConfigConstants.MODEL_AUTO
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(
                        if (autoCur) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                    .clickable { onUpdateProfile { it.copy(model = ConfigConstants.MODEL_AUTO) } }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (autoCur) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = "自动选择（优先非推理模型）",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (autoCur) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                )
            }

            activeProfile.models.forEach { m ->
                val isCur = activeProfile.model == m
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(
                            if (isCur) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow
                        )
                        .clickable { onUpdateProfile { it.copy(model = m) } }
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isCur) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = m,
                        modifier = Modifier.weight(1f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = if (isCur) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (likelyReasoningModel(m)) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                        ) {
                            Text(
                                text = "推理",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                    IconButton(
                        onClick = { onUpdateProfile { it.withRemovedModel(m) } },
                        enabled = activeProfile.models.size > 1,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "移除",
                            modifier = Modifier.size(16.dp),
                            tint = if (activeProfile.models.size > 1) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }
    }

    // Vision model selector
    var visionMenuOpen by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { visionMenuOpen = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                text = "专用视觉模型：${activeProfile.visionModel.ifEmpty { "跟随当前模型" }}",
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = visionMenuOpen,
            onDismissRequest = { visionMenuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text("跟随当前模型") },
                onClick = {
                    visionMenuOpen = false
                    onUpdateProfile { it.copy(visionModel = "") }
                },
            )
            activeProfile.models.forEach { m ->
                DropdownMenuItem(
                    text = { Text(m, fontFamily = FontFamily.Monospace) },
                    onClick = {
                        visionMenuOpen = false
                        onUpdateProfile { it.copy(visionModel = m) }
                    },
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = {
                scope.launch {
                    testing = true
                    testStatus = null
                    runCatching { onTestLlm(activeProfile) }
                        .onSuccess { reply -> testStatus = true to "连接成功：$reply" }
                        .onFailure { e -> testStatus = false to (e.message ?: e.toString()) }
                    testing = false
                }
            },
            enabled = !testing,
            shape = CircleShape,
        ) {
            if (testing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text("测试连接")
        }
    }

    testStatus?.let { (ok, msg) ->
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (ok) ext.successContainer else MaterialTheme.colorScheme.errorContainer,
        ) {
            Text(
                text = msg,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) ext.success else MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun TranslationSettingsSection(
    draft: AppConfig,
    glossaryText: String,
    allScenes: List<Pair<String, String>>,
    onUpdateTranslation: ((com.sakura.aitranslator.core.TranslationConfig) -> com.sakura.aitranslator.core.TranslationConfig) -> Unit,
    onGlossaryTextChange: (String) -> Unit,
    onOpenSceneManager: () -> Unit,
) {
    var targetMenuOpen by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { targetMenuOpen = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                text = "默认目标语言：${Languages.displayName(draft.translation.targetLang)}",
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = targetMenuOpen,
            onDismissRequest = { targetMenuOpen = false },
        ) {
            Languages.TARGET_LANGUAGES.forEach { lang ->
                DropdownMenuItem(
                    text = { Text(lang.label) },
                    onClick = {
                        targetMenuOpen = false
                        onUpdateTranslation { it.copy(targetLang = lang.code) }
                    },
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        var sceneMenuOpen by remember { mutableStateOf(false) }
        val curSceneLabel = if (draft.translation.scene == Presets.AUTO_SCENE_ID) {
            Presets.AUTO_SCENE_LABEL
        } else {
            allScenes.find { it.first == draft.translation.scene }?.second ?: "通用"
        }
        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { sceneMenuOpen = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = "翻译场景：$curSceneLabel",
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null)
            }
            DropdownMenu(
                expanded = sceneMenuOpen,
                onDismissRequest = { sceneMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(Presets.AUTO_SCENE_LABEL) },
                    onClick = {
                        sceneMenuOpen = false
                        onUpdateTranslation { it.copy(scene = Presets.AUTO_SCENE_ID) }
                    },
                )
                allScenes.forEach { (id, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            sceneMenuOpen = false
                            onUpdateTranslation { it.copy(scene = id) }
                        },
                    )
                }
            }
        }
        OutlinedButton(onClick = onOpenSceneManager, shape = CircleShape) {
            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("管理")
        }
    }

    OutlinedTextField(
        value = draft.translation.supplementaryPrompt,
        onValueChange = { v -> onUpdateTranslation { it.copy(supplementaryPrompt = v) } },
        label = { Text("个人补充提示词（与场景叠加生效）") },
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = glossaryText,
        onValueChange = onGlossaryTextChange,
        label = { Text("术语表（每行 `术语 = 译文`，上限 100 条）") },
        placeholder = { Text("API = 接口\nToken -> 令牌") },
        minLines = 4,
        maxLines = 7,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )

    SettingsSwitchRow(
        label = "翻译完成后自动复制译文到剪贴板",
        checked = draft.translation.autoCopyResult,
        onCheckedChange = { v -> onUpdateTranslation { it.copy(autoCopyResult = v) } },
    )

    SettingsSwitchRow(
        label = "通用模式下，英文单词 / 短语自动切换词典模式（默认关闭，也可直接在顶部选择「词典模式」）",
        checked = draft.translation.autoDictionary,
        onCheckedChange = { v -> onUpdateTranslation { it.copy(autoDictionary = v) } },
    )
}

@Composable
private fun JevSettingsSection(
    jev: JevConfig,
    onUpdateJev: ((JevConfig) -> JevConfig) -> Unit,
    onTestJev: suspend (JevConfig) -> String,
    onFetchJevModels: suspend (JevConfig) -> List<String>,
) {
    val scope = rememberCoroutineScope()
    val ext = LocalExtendedColors.current
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            text = "Jev（TypeSafe System One）是辅助决策裁判模型：只做场景自动路由、语种检测与译文质量评分，永远不会参与生成译文；调用失败时自动回退默认行为。",
            modifier = Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SettingsSwitchRow(
        label = "启用 Jev 智能判断",
        checked = jev.enabled,
        onCheckedChange = { v -> onUpdateJev { it.copy(enabled = v) } },
    )

    OutlinedTextField(
        value = jev.baseUrl,
        onValueChange = { v -> onUpdateJev { it.copy(baseUrl = v) } },
        label = { Text("Jev Base URL（留空则不生效）") },
        placeholder = { Text("https://api.typesafe.ai") },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = jev.apiKey,
        onValueChange = { v -> onUpdateJev { it.copy(apiKey = v) } },
        label = { Text("API Key") },
        singleLine = true,
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = "显示/隐藏",
                )
            }
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = jev.model,
            onValueChange = { v -> onUpdateJev { it.copy(model = v) } },
            label = { Text("Jev 模型") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = {
                scope.launch {
                    fetching = true
                    status = null
                    runCatching { onFetchJevModels(jev) }
                        .onSuccess { list ->
                            if (list.isNotEmpty() && jev.model !in list) {
                                onUpdateJev { it.copy(model = list[0]) }
                            }
                            status = true to "已获取 ${list.size} 个 Jev 模型：${list.take(5).joinToString(", ")}"
                        }
                        .onFailure { e -> status = false to (e.message ?: e.toString()) }
                    fetching = false
                }
            },
            enabled = !fetching,
            shape = CircleShape,
        ) {
            Text(if (fetching) "拉取中…" else "拉取")
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("auto" to "自动探测", "native" to "原生", "openai" to "OpenAI").forEach { (p, label) ->
            FilterChip(
                selected = jev.apiProtocol == p,
                onClick = { onUpdateJev { it.copy(apiProtocol = p) } },
                label = { Text(label) },
            )
        }
    }

    var timeoutText by remember(jev.timeoutS) { mutableStateOf(jev.timeoutS.toInt().toString()) }
    var threshText by remember(jev.qualityThreshold) { mutableStateOf(jev.qualityThreshold.toString()) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = timeoutText,
            onValueChange = { s ->
                timeoutText = s
                s.toDoubleOrNull()?.let { d -> onUpdateJev { it.copy(timeoutS = d.coerceIn(5.0, 600.0)) } }
            },
            label = { Text("超时 (s)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = threshText,
            onValueChange = { s ->
                threshText = s
                s.toDoubleOrNull()?.let { d -> onUpdateJev { it.copy(qualityThreshold = d.coerceIn(0.0, 1.0)) } }
            },
            label = { Text("低分阈值 (0~1)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
    }

    SettingsSwitchRow(
        label = "场景自动路由（场景选「自动判断（Jev）」时生效）",
        checked = jev.routeScene,
        onCheckedChange = { v -> onUpdateJev { it.copy(routeScene = v) } },
    )
    SettingsSwitchRow(
        label = "语种自动检测（源语言选「自动检测」时由 Jev 判定）",
        checked = jev.detectLanguage,
        onCheckedChange = { v -> onUpdateJev { it.copy(detectLanguage = v) } },
    )
    SettingsSwitchRow(
        label = "译文质量评分",
        checked = jev.scoreQuality,
        onCheckedChange = { v -> onUpdateJev { it.copy(scoreQuality = v) } },
    )
    SettingsSwitchRow(
        label = "低于阈值自动重译一次",
        checked = jev.retryOnLowQuality,
        onCheckedChange = { v -> onUpdateJev { it.copy(retryOnLowQuality = v) } },
    )

    OutlinedButton(
        onClick = {
            scope.launch {
                testing = true
                status = null
                runCatching { onTestJev(jev) }
                    .onSuccess { msg -> status = true to msg }
                    .onFailure { e -> status = false to (e.message ?: e.toString()) }
                testing = false
            }
        },
        enabled = !testing,
        shape = CircleShape,
    ) {
        if (testing) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text("测试 Jev 连接")
    }

    status?.let { (ok, msg) ->
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (ok) ext.successContainer else MaterialTheme.colorScheme.errorContainer,
        ) {
            Text(
                text = msg,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) ext.success else MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun AppearanceBackupSection(
    draft: AppConfig,
    onThemeChange: (String) -> Unit,
    onHistoryLimitChange: (Int) -> Unit,
    onExportConfigFile: () -> Unit,
    onCopyConfigJson: () -> Unit,
    onImportConfigFile: () -> Unit,
    onOpenPasteJson: () -> Unit,
) {
    Text(
        text = "Material 3 主题外观",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = draft.ui.theme == "dark",
            onClick = { onThemeChange("dark") },
            label = { Text("深色（Material 3 Dark）") },
        )
        FilterChip(
            selected = draft.ui.theme == "light",
            onClick = { onThemeChange("light") },
            label = { Text("浅色（Material 3 Light）") },
        )
    }

    var limitText by remember(draft.historyLimit) { mutableStateOf(draft.historyLimit.toString()) }
    OutlinedTextField(
        value = limitText,
        onValueChange = { s ->
            limitText = s
            s.toIntOrNull()?.let(onHistoryLimitChange)
        },
        label = { Text("历史记录保留条数（0–100）") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "配置备份与桌面端迁移（config.json）",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "与桌面版 config.json 完全兼容（含多服务商、场景、术语表、生词本）。导出后可直接用于迁移，导入后立即生效。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onExportConfigFile,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("导出文件", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onCopyConfigJson,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("复制 JSON", fontSize = 13.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onImportConfigFile,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("导入文件", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onOpenPasteJson,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("粘贴 JSON", fontSize = 13.sp)
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            text = "AI Translator Android v${BuildConfig.VERSION_NAME}",
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = { onCheckedChange(!checked) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            )
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }
    }
}

@Composable
private fun ModelCatalogDialog(
    profile: LlmProfile,
    onFetchModels: suspend (LlmProfile) -> List<String>,
    onCacheOptions: (List<String>) -> Unit,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var models by remember { mutableStateOf(profile.modelOptions) }
    var search by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(profile.models.toSet()) }
    var loading by remember { mutableStateOf(true) }
    var errMsg by remember { mutableStateOf("") }

    LaunchedEffect(profile.id) {
        loading = true
        errMsg = ""
        runCatching { onFetchModels(profile) }
            .onSuccess { list ->
                models = list
                onCacheOptions(list)
            }
            .onFailure { e -> errMsg = e.message ?: e.toString() }
        loading = false
    }

    val filtered = remember(models, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) models else models.filter { it.lowercase().contains(q) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 600.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "从服务商拉取模型 (${checked.size} 已选)",
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("搜索模型 ID…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在拉取 /models…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (errMsg.isNotEmpty()) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 360.dp),
                ) {
                    items(filtered, key = { it }) { m ->
                        val isChecked = m in checked
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    checked = if (isChecked) checked - m else checked + m
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { next ->
                                    checked = if (next) checked + m else checked - m
                                },
                            )
                            Text(
                                text = m,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onConfirm(checked) }) { Text("添加到候选") }
                }
            }
        }
    }
}

@Composable
private fun CustomScenesDialog(
    customScenes: List<CustomScene>,
    onUpdateScenes: (List<CustomScene>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var list by remember(customScenes) { mutableStateOf(customScenes) }
    var selectedId by remember { mutableStateOf(customScenes.firstOrNull()?.id ?: "") }
    val selected = list.find { it.id == selectedId }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 580.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "自定义场景（${list.size}/${ConfigConstants.CUSTOM_SCENES_MAX}）",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    OutlinedButton(
                        onClick = {
                            if (list.size < ConfigConstants.CUSTOM_SCENES_MAX) {
                                val item = CustomScene(
                                    id = "custom_${newShortId()}",
                                    label = "自定义场景 ${list.size + 1}",
                                    prompt = "",
                                )
                                list = list + item
                                selectedId = item.id
                                onUpdateScenes(list, false)
                            }
                        },
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新增")
                    }
                }

                if (list.isEmpty()) {
                    Text(
                        text = "暂无自定义场景，点击右上角「新增」创建。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        list.forEach { s ->
                            FilterChip(
                                selected = s.id == selectedId,
                                onClick = { selectedId = s.id },
                                label = { Text(s.label) },
                            )
                        }
                    }

                    selected?.let { cur ->
                        OutlinedTextField(
                            value = cur.label,
                            onValueChange = { v ->
                                list = list.map { if (it.id == cur.id) it.copy(label = v) else it }
                                onUpdateScenes(list, false)
                            },
                            label = { Text("场景名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = cur.prompt,
                            onValueChange = { v ->
                                list = list.map { if (it.id == cur.id) it.copy(prompt = v) else it }
                                onUpdateScenes(list, false)
                            },
                            label = { Text("场景提示词") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = {
                                val next = list.filter { it.id != cur.id }
                                list = next
                                selectedId = next.firstOrNull()?.id ?: ""
                                onUpdateScenes(next, true)
                            },
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("删除此场景", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Button(onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
}
