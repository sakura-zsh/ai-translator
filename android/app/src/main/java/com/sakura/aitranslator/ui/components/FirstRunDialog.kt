package com.sakura.aitranslator.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sakura.aitranslator.core.AppConfig
import com.sakura.aitranslator.core.LlmProfile
import com.sakura.aitranslator.core.Providers
import com.sakura.aitranslator.core.newShortId
import com.sakura.aitranslator.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch

@Composable
fun FirstRunDialog(
    config: AppConfig,
    onTestConnection: suspend (LlmProfile) -> String,
    onFetchModels: suspend (LlmProfile) -> List<String>,
    onImportConfigFile: () -> Unit,
    onComplete: (AppConfig) -> Unit,
    onSkip: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = Providers.TEMPLATES.first()
    var selectedId by remember { mutableStateOf(initial.id) }
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var apiProtocol by remember { mutableStateOf(initial.apiProtocol) }
    var model by remember { mutableStateOf(initial.textModel.ifEmpty { "gpt-4o-mini" }) }
    var visionModel by remember { mutableStateOf(initial.visionModel) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showKey by remember { mutableStateOf(false) }
    var busyFetch by remember { mutableStateOf(false) }
    var busyTest by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    var statusOk by remember { mutableStateOf<Boolean?>(null) }

    val activeTemplate = Providers.getTemplate(selectedId)

    fun buildDraftProfile(): LlmProfile {
        val existing = config.profiles.firstOrNull()
        val cleanModel = model.trim().ifEmpty { "gpt-4o-mini" }
        val candidates = linkedSetOf(cleanModel).apply {
            if (visionModel.trim().isNotEmpty()) add(visionModel.trim())
        }.toList()
        return (existing ?: LlmProfile()).copy(
            id = existing?.id ?: newShortId(),
            name = name.trim().ifEmpty { "OpenAI-compatible" },
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            apiProtocol = apiProtocol,
            model = cleanModel,
            models = candidates,
            visionModel = if (visionModel.trim() == cleanModel) "" else visionModel.trim(),
            modelOptions = fetchedModels,
        ).sanitized()
    }

    Dialog(
        onDismissRequest = onSkip,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .imePadding()
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp,
        ) {
            Column {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(9.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "欢迎使用 AI Translator",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "选择服务商模板填入 API Key，或直接导入桌面端 config.json。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onImportConfigFile,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("从桌面端导入 config.json")
                    }

                    Text(
                        text = "服务商模板",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Providers.TEMPLATES.forEach { tpl ->
                            FilterChip(
                                selected = tpl.id == selectedId,
                                onClick = {
                                    selectedId = tpl.id
                                    name = tpl.name
                                    baseUrl = tpl.baseUrl
                                    apiProtocol = tpl.apiProtocol
                                    model = tpl.textModel
                                    visionModel = tpl.visionModel
                                    fetchedModels = emptyList()
                                    statusMsg = ""
                                    statusOk = null
                                },
                                label = { Text(tpl.name) },
                            )
                        }
                    }

                    if (!activeTemplate?.hint.isNullOrEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Text(
                                text = activeTemplate!!.hint,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("配置名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            val suffix = if (activeTemplate != null && !activeTemplate.keyRequired) "（本地可留空）" else ""
                            Text("API Key$suffix")
                        },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "显示/隐藏 Key",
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
                            value = model,
                            onValueChange = { model = it },
                            label = { Text("默认模型") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    busyFetch = true
                                    statusMsg = ""
                                    statusOk = null
                                    runCatching { onFetchModels(buildDraftProfile()) }
                                        .onSuccess { ids ->
                                            fetchedModels = ids
                                            if (ids.isNotEmpty() && model.trim() !in ids) {
                                                model = ids[0]
                                            }
                                            statusMsg = "已获取 ${ids.size} 个模型"
                                            statusOk = true
                                        }
                                        .onFailure { e ->
                                            statusMsg = e.message ?: e.toString()
                                            statusOk = false
                                        }
                                    busyFetch = false
                                }
                            },
                            enabled = !busyFetch,
                        ) {
                            if (busyFetch) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = "拉取模型列表", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = apiProtocol == "chat_completions",
                            onClick = { apiProtocol = "chat_completions" },
                            label = { Text("Chat Completions") },
                        )
                        FilterChip(
                            selected = apiProtocol == "responses",
                            onClick = { apiProtocol = "responses" },
                            label = { Text("Responses API") },
                        )
                    }

                    if (statusMsg.isNotEmpty()) {
                        val ext = LocalExtendedColors.current
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (statusOk == true) ext.successContainer else MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Text(
                                text = statusMsg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (statusOk == true) ext.success else MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busyTest = true
                                statusMsg = ""
                                statusOk = null
                                runCatching { onTestConnection(buildDraftProfile()) }
                                    .onSuccess { reply ->
                                        statusMsg = "连接成功：$reply"
                                        statusOk = true
                                    }
                                    .onFailure { e ->
                                        statusMsg = e.message ?: e.toString()
                                        statusOk = false
                                    }
                                busyTest = false
                            }
                        },
                        enabled = !busyTest,
                    ) {
                        if (busyTest) {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("测试")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = onSkip) { Text("跳过") }
                        Button(
                            onClick = {
                                val draft = buildDraftProfile()
                                val next = config.copy(
                                    activeProfileId = draft.id,
                                    profiles = listOf(draft) + config.profiles.drop(1),
                                )
                                onComplete(next)
                            },
                        ) {
                            Text("保存并开始")
                        }
                    }
                }
            }
        }
    }
}
