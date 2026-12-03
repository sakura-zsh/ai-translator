package com.sakura.aitranslator.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Base64
import java.util.TreeSet

sealed class LlmException(message: String, val statusCode: Int? = null) : Exception(message) {
    class Auth(val status: Int, val detail: String) :
        LlmException("Authentication failed ($status): $detail", status)

    class RateLimit(val detail: String) :
        LlmException("Rate limited: $detail", 429)

    class Timeout(val timeoutS: Double) :
        LlmException("Request timed out after ${timeoutS}s")

    class Api(message: String, statusCode: Int? = null) :
        LlmException(message, statusCode)
}

data class ChatOutput(
    val text: String,
    val warnings: List<String> = emptyList(),
)

data class QwenMtOptions(
    val sourceLang: String = "auto",
    val targetLang: String = "Chinese",
    val domains: String? = null,
    val terms: List<Pair<String, String>> = emptyList(),
)

private data class CompatRetryState(
    var strippedEffort: Boolean = false,
    var foldedSystem: Boolean = false,
    var switchedToStream: Boolean = false,
    var strippedTemperature: Boolean = false,
    var adjustedMaxTokens: Boolean = false,
)

object LlmParsing {
    private val PAIR_RE = Regex("(?is)<final_translation>\\s*(.*?)\\s*</final_translation>")
    private val UNCLOSED_FINAL_RE = Regex("(?is)<final_translation>\\s*(.+)$")
    private val THINK_PAIR = Regex("(?is)<think\\b[^>]*>.*?</think\\s*>")
    private val THINKING_PAIR = Regex("(?is)<thinking\\b[^>]*>.*?</thinking\\s*>")
    private val REASONING_PAIR = Regex("(?is)<reasoning\\b[^>]*>.*?</reasoning\\s*>")
    private val UNCLOSED_THINK = Regex("(?is)<(?:think|thinking|reasoning)\\b[^>]*>.*$")

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    fun extractTaggedFinal(text: String): String {
        for (match in PAIR_RE.findAll(text)) {
            val trimmed = match.groupValues[1].trim()
            if (trimmed.isNotEmpty()) return trimmed
        }
        val unclosed = UNCLOSED_FINAL_RE.find(text)
        if (unclosed != null) {
            val trimmed = unclosed.groupValues[1].trim()
            if (trimmed.isNotEmpty()) return trimmed
        }
        return ""
    }

    fun stripReasoning(text: String): String {
        var s = THINK_PAIR.replace(text, "")
        s = THINKING_PAIR.replace(s, "")
        s = REASONING_PAIR.replace(s, "")
        s = UNCLOSED_THINK.replace(s, "")
        return s.trim()
    }

    class StreamSanitizer {
        private val raw = StringBuilder()
        private var emitted = ""

        fun push(chunk: String): String? {
            raw.append(chunk)
            val visible = computeVisible()
            if (visible.length > emitted.length && visible.startsWith(emitted)) {
                val delta = visible.substring(emitted.length)
                emitted = visible
                return delta.ifEmpty { null }
            }
            return null
        }

        private fun computeVisible(): String {
            var s = stripReasoning(raw.toString())
            val startIdx = s.indexOf("<final_translation>")
            if (startIdx >= 0) {
                s = s.substring(startIdx + "<final_translation>".length)
            }
            val endIdx = s.indexOf("</final_translation>")
            if (endIdx >= 0) {
                s = s.substring(0, endIdx)
            }
            val lt = s.lastIndexOf('<')
            if (lt >= 0 && !s.substring(lt).contains('>') && s.length - lt <= 24) {
                s = s.substring(0, lt)
            }
            return s.trimStart()
        }
    }

    fun extractModelIds(data: JsonElement): List<String> {
        val items: JsonArray? = when (data) {
            is JsonObject -> (data["data"] as? JsonArray) ?: (data["models"] as? JsonArray)
            is JsonArray -> data
            else -> null
        }
        val ids = TreeSet<String>()
        items?.forEach { item ->
            when (item) {
                is JsonObject -> {
                    val mid = (item["id"] ?: item["name"] ?: item["model"])
                        ?.let { it as? JsonPrimitive }
                        ?.takeIf { it.isString }
                        ?.content
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    if (mid != null) ids.add(mid)
                }
                is JsonPrimitive -> {
                    val s = item.takeIf { it.isString }?.content?.trim()
                    if (!s.isNullOrEmpty()) ids.add(s)
                }
                else -> {}
            }
        }
        return ids.toList()
    }

    fun buildResponsesBody(
        messages: List<JsonObject>,
        model: String,
        temperature: Double,
        maxTokens: Int,
        alreadyResponsesContent: Boolean,
        stream: Boolean,
    ): MutableMap<String, JsonElement> {
        val instructionsParts = ArrayList<String>()
        val inputItems = ArrayList<JsonElement>()

        for (msg in messages) {
            val role = (msg["role"] as? JsonPrimitive)?.contentOrNull ?: "user"
            val content = msg["content"] ?: JsonPrimitive("")

            if (role == "system") {
                when (content) {
                    is JsonPrimitive -> {
                        val s = content.contentOrNull ?: ""
                        if (s.trim().isNotEmpty()) instructionsParts.add(s)
                    }
                    is JsonArray -> {
                        for (part in content) {
                            when (part) {
                                is JsonObject -> (part["text"] as? JsonPrimitive)?.contentOrNull?.let(instructionsParts::add)
                                is JsonPrimitive -> part.contentOrNull?.let(instructionsParts::add)
                                else -> {}
                            }
                        }
                    }
                    else -> {}
                }
                continue
            }

            if (alreadyResponsesContent && content is JsonArray) {
                inputItems.add(buildJsonObject {
                    put("role", role)
                    put("content", content)
                })
                continue
            }

            inputItems.add(buildJsonObject {
                put("role", role)
                put("content", toResponsesContent(content))
            })
        }

        val body = LinkedHashMap<String, JsonElement>()
        body["model"] = JsonPrimitive(model)
        body["input"] = JsonArray(inputItems)
        body["temperature"] = JsonPrimitive(temperature)
        body["max_output_tokens"] = JsonPrimitive(maxTokens)
        body["stream"] = JsonPrimitive(stream)
        if (instructionsParts.isNotEmpty()) {
            body["instructions"] = JsonPrimitive(instructionsParts.joinToString("\n\n"))
        }
        return body
    }

    private fun toResponsesContent(content: JsonElement): JsonElement {
        if (content is JsonPrimitive && content.isString) return content
        val arr = content as? JsonArray ?: return JsonPrimitive(content.toString())
        val parts = arr.mapNotNull { part ->
            when {
                part is JsonObject -> {
                    val ptype = (part["type"] as? JsonPrimitive)?.contentOrNull ?: ""
                    when {
                        ptype == "text" || ptype == "input_text" -> {
                            val text = (part["text"] as? JsonPrimitive)?.contentOrNull ?: ""
                            buildJsonObject {
                                put("type", "input_text")
                                put("text", text)
                            }
                        }
                        ptype == "image_url" || ptype == "input_image" -> {
                            val imgUrlElem = part["image_url"]
                            val url = when (imgUrlElem) {
                                is JsonObject -> (imgUrlElem["url"] as? JsonPrimitive)?.contentOrNull
                                is JsonPrimitive -> imgUrlElem.contentOrNull
                                else -> null
                            } ?: (part["url"] as? JsonPrimitive)?.contentOrNull ?: ""
                            buildJsonObject {
                                put("type", "input_image")
                                put("image_url", url)
                            }
                        }
                        part["text"] is JsonPrimitive -> {
                            val t = (part["text"] as JsonPrimitive).contentOrNull ?: ""
                            buildJsonObject {
                                put("type", "input_text")
                                put("text", t)
                            }
                        }
                        else -> part
                    }
                }
                part !is JsonNull -> buildJsonObject {
                    put("type", "input_text")
                    put("text", part.toString())
                }
                else -> null
            }
        }
        return JsonArray(parts)
    }

    fun extractResponseText(data: JsonElement): String? {
        val obj = data as? JsonObject ?: return null

        (obj["output_text"] as? JsonPrimitive)?.contentOrNull?.let { s ->
            if (s.trim().isNotEmpty()) return s.trim()
        }

        (obj["output"] as? JsonArray)?.let { output ->
            val texts = StringBuilder()
            for (item in output) {
                val itemObj = item as? JsonObject ?: continue
                val content = itemObj["content"]
                when (content) {
                    is JsonPrimitive -> content.contentOrNull?.let(texts::append)
                    is JsonArray -> {
                        for (part in content) {
                            when (part) {
                                is JsonObject -> (part["text"] as? JsonPrimitive)?.contentOrNull?.let(texts::append)
                                is JsonPrimitive -> part.contentOrNull?.let(texts::append)
                                else -> {}
                            }
                        }
                    }
                    else -> {
                        (itemObj["text"] as? JsonPrimitive)?.contentOrNull?.let(texts::append)
                    }
                }
            }
            val joined = texts.toString()
            if (joined.trim().isNotEmpty()) return joined.trim()
        }

        val first = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val messageObj = first["message"] as? JsonObject
        val content = messageObj?.get("content") ?: first["text"] ?: return null

        return when (content) {
            is JsonNull -> null
            is JsonPrimitive -> content.contentOrNull
            is JsonArray -> {
                val out = StringBuilder()
                for (part in content) {
                    when (part) {
                        is JsonObject -> {
                            val pt = (part["type"] as? JsonPrimitive)?.contentOrNull ?: ""
                            if (pt == "text" || pt == "output_text") {
                                (part["text"] as? JsonPrimitive)?.contentOrNull?.let(out::append)
                            }
                        }
                        is JsonPrimitive -> part.contentOrNull?.let(out::append)
                        else -> {}
                    }
                }
                out.toString()
            }
            else -> content.toString()
        }
    }

    fun extractSseDelta(obj: JsonObject): String? {
        val deltaContent = ((obj["choices"] as? JsonArray)
            ?.firstOrNull() as? JsonObject)
            ?.let { it["delta"] as? JsonObject }
            ?.get("content") as? JsonPrimitive
        if (deltaContent != null && deltaContent.isString) {
            return deltaContent.content
        }
        val evType = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: ""
        if (evType == "response.output_text.delta") {
            val d = obj["delta"] as? JsonPrimitive
            if (d != null && d.isString) return d.content
        }
        return null
    }

    fun extractSseCompletedText(obj: JsonObject): String? {
        val evType = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: ""
        if (evType == "response.output_text.done") {
            return (obj["text"] as? JsonPrimitive)?.contentOrNull
        }
        if (evType == "response.completed") {
            val resp = obj["response"] ?: return null
            return extractResponseText(resp)
        }
        return null
    }

    fun finalizeReply(raw: String, status: Int): String {
        val tagged = extractTaggedFinal(raw)
        val cleaned = if (tagged.isNotEmpty()) stripReasoning(tagged) else stripReasoning(raw)
        if (cleaned.isEmpty()) {
            throw LlmException.Api(
                "Model returned only reasoning/thinking with no final answer. A non-reasoning model is recommended for translation.",
                status,
            )
        }
        return cleaned
    }

    fun parseJsonResponseBody(bodyText: String, status: Int): String {
        val data = runCatching { JSON.parseToJsonElement(bodyText) }.getOrNull()
            ?: throw LlmException.Api("Invalid JSON in API response", status)
        val content = extractResponseText(data)
            ?: throw LlmException.Api("Unexpected response shape: ${bodyText.take(300)}", status)
        return finalizeReply(content, status)
    }

    fun checkHttpStatus(status: Int, body: String) {
        if (status == 401 || status == 403) {
            throw LlmException.Auth(status, body.take(300))
        }
        if (status == 429) {
            throw LlmException.RateLimit(body.take(300))
        }
        if (status >= 400) {
            throw LlmException.Api("API error $status: ${body.take(500)}", status)
        }
    }
}

class LlmClient(private val profile: LlmProfile) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun apiBase(): String {
        var base = profile.baseUrl.trim().trimEnd('/')
        for (suffix in listOf("/chat/completions", "/responses")) {
            if (base.endsWith(suffix)) {
                base = base.removeSuffix(suffix)
            }
        }
        return base
    }

    fun chatCompletionsEndpoint(): String = "${apiBase()}/chat/completions"

    fun endpoint(): String {
        val base = apiBase()
        return if (profile.apiProtocol == "responses") {
            "$base/responses"
        } else {
            "$base/chat/completions"
        }
    }

    fun modelsEndpoint(): String = "${apiBase()}/models"

    private fun buildQwenMtBody(
        text: String,
        model: String,
        opts: QwenMtOptions,
        stream: Boolean,
    ): MutableMap<String, JsonElement> {
        val transOpts = buildJsonObject {
            put("source_lang", opts.sourceLang.trim().ifEmpty { "auto" })
            put("target_lang", opts.targetLang.trim().ifEmpty { "Chinese" })
            val cleanDomains = opts.domains?.trim().orEmpty()
            if (cleanDomains.isNotEmpty()) {
                put("domains", cleanDomains)
            }
            val validTerms = opts.terms.filter { (s, t) -> s.trim().isNotEmpty() && t.trim().isNotEmpty() }
            if (validTerms.isNotEmpty()) {
                put("terms", buildJsonArray {
                    for ((s, t) in validTerms) {
                        add(buildJsonObject {
                            put("source", s.trim())
                            put("target", t.trim())
                        })
                    }
                })
            }
        }
        val msg = buildJsonObject {
            put("role", "user")
            put("content", text)
        }
        return linkedMapOf(
            "model" to JsonPrimitive(model),
            "messages" to JsonArray(listOf(msg)),
            "stream" to JsonPrimitive(stream),
            "translation_options" to transOpts,
        )
    }

    suspend fun translateQwenMt(
        text: String,
        opts: QwenMtOptions,
        modelOverride: String? = null,
    ): ChatOutput {
        val modelName = modelOverride ?: resolveModel(profile, false)
        val url = chatCompletionsEndpoint()
        val body = buildQwenMtBody(text, modelName, opts, stream = false)
        return try {
            ChatOutput(text = sendRequestTo(url, body))
        } catch (e: LlmException.Api) {
            val lower = (e.message ?: "").lowercase()
            val is400or422 = e.statusCode == 400 || e.statusCode == 422
            if (is400or422 && lower.contains("domain") && stripQwenMtDomains(body)) {
                return ChatOutput(
                    text = sendRequestTo(url, body),
                    warnings = listOf("当前 Qwen-MT 模型不支持 domains 提示，已忽略提示重试"),
                )
            }
            if (is400or422 && (lower.contains("only support stream") || lower.contains("stream mode"))) {
                body["stream"] = JsonPrimitive(true)
                return ChatOutput(
                    text = sendStreamRequestTo(url, body, allowCumulativeSse = true) {},
                )
            }
            throw e
        }
    }

    suspend fun translateQwenMtStream(
        text: String,
        opts: QwenMtOptions,
        modelOverride: String? = null,
        onDelta: (String) -> Unit,
        onReset: () -> Unit,
    ): ChatOutput {
        val modelName = modelOverride ?: resolveModel(profile, false)
        val url = chatCompletionsEndpoint()
        val body = buildQwenMtBody(text, modelName, opts, stream = true)
        return try {
            ChatOutput(text = sendStreamRequestTo(url, body, allowCumulativeSse = true, onDelta))
        } catch (e: LlmException.Api) {
            val lower = (e.message ?: "").lowercase()
            val is400or422 = e.statusCode == 400 || e.statusCode == 422
            if (is400or422 && lower.contains("domain") && stripQwenMtDomains(body)) {
                onReset()
                return ChatOutput(
                    text = sendStreamRequestTo(url, body, allowCumulativeSse = true, onDelta),
                    warnings = listOf("当前 Qwen-MT 模型不支持 domains 提示，已忽略提示重试"),
                )
            }
            throw e
        }
    }

    private fun buildChatBody(
        messages: List<JsonObject>,
        modelOverride: String?,
        temperature: Double?,
        maxTokens: Int?,
        stream: Boolean,
    ): MutableMap<String, JsonElement> {
        val modelName = modelOverride ?: resolveModel(profile, false)
        val temp = temperature ?: profile.temperature
        val tokens = maxTokens ?: profile.maxTokens

        val body = if (profile.apiProtocol == "responses") {
            LlmParsing.buildResponsesBody(messages, modelName, temp, tokens, false, stream)
        } else {
            linkedMapOf<String, JsonElement>(
                "model" to JsonPrimitive(modelName),
                "messages" to JsonArray(messages),
                "temperature" to JsonPrimitive(temp),
                "max_tokens" to JsonPrimitive(tokens),
                "stream" to JsonPrimitive(stream),
            )
        }
        applyReasoningEffort(body)
        return body
    }

    private fun applyReasoningEffort(body: MutableMap<String, JsonElement>) {
        val effort = profile.reasoningEffort.trim()
        if (effort.isEmpty()) return
        if (profile.apiProtocol == "responses") {
            body["reasoning"] = buildJsonObject { put("effort", effort) }
        } else {
            body["reasoning_effort"] = JsonPrimitive(effort)
        }
    }

    suspend fun chat(
        messages: List<JsonObject>,
        modelOverride: String? = null,
        temperature: Double? = null,
        maxTokens: Int? = null,
    ): ChatOutput {
        val body = buildChatBody(messages, modelOverride, temperature, maxTokens, stream = false)
        return requestWithCompatFallback(body)
    }

    suspend fun chatStream(
        messages: List<JsonObject>,
        modelOverride: String? = null,
        onDelta: (String) -> Unit,
        onReset: () -> Unit,
    ): ChatOutput {
        val url = endpoint()
        val body = buildChatBody(messages, modelOverride, null, null, stream = true)
        val state = CompatRetryState()
        val warnings = ArrayList<String>()

        for (attempt in 0 until 5) {
            if (attempt > 0) onReset()
            try {
                val text = sendStreamRequestTo(url, body, allowCumulativeSse = false, onDelta)
                return ChatOutput(text = text, warnings = warnings)
            } catch (e: LlmException.Api) {
                val applied = applyCompatFallback(
                    body = body,
                    statusCode = e.statusCode,
                    message = e.message ?: "",
                    allowStreamFallback = false,
                    state = state,
                    warnings = warnings,
                )
                if (applied != null) continue
                throw e
            }
        }
        error("compat retry loop exhausted")
    }

    suspend fun chatVision(
        systemPrompt: String,
        userText: String,
        imageBytes: ByteArray,
        modelOverride: String? = null,
    ): ChatOutput {
        val mime = Imaging.sniffImageMime(imageBytes)
        val b64 = Base64.getEncoder().encodeToString(imageBytes)
        val dataUrl = "data:$mime;base64,$b64"
        val modelName = modelOverride ?: resolveModel(profile, true)
        val temp = profile.temperature
        val tokens = profile.maxTokens

        val body = if (profile.apiProtocol == "responses") {
            val messages = listOf(
                buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                },
                buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "input_text")
                            put("text", userText)
                        })
                        add(buildJsonObject {
                            put("type", "input_image")
                            put("image_url", dataUrl)
                        })
                    })
                },
            )
            LlmParsing.buildResponsesBody(messages, modelName, temp, tokens, true, false)
        } else {
            val messages = listOf(
                buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                },
                buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", userText)
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject { put("url", dataUrl) })
                        })
                    })
                },
            )
            linkedMapOf<String, JsonElement>(
                "model" to JsonPrimitive(modelName),
                "messages" to JsonArray(messages),
                "temperature" to JsonPrimitive(temp),
                "max_tokens" to JsonPrimitive(tokens),
                "stream" to JsonPrimitive(false),
            )
        }
        applyReasoningEffort(body)
        return requestWithCompatFallback(body)
    }

    suspend fun testConnection(): String {
        val model = resolveModel(profile, false)
        if (isQwenMtModel(model)) {
            return translateQwenMt(
                text = "Hello",
                opts = QwenMtOptions(sourceLang = "auto", targetLang = "Chinese"),
                modelOverride = model,
            ).text
        }
        val msgs = listOf(
            buildJsonObject {
                put("role", "user")
                put("content", "Reply with exactly: ok")
            }
        )
        return chat(msgs, modelOverride = model, temperature = 0.0, maxTokens = 16).text
    }

    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val conn = openConnection(modelsEndpoint(), method = "GET", accept = "application/json")
        val handle = currentCoroutineContext().job.invokeOnCompletion { conn.disconnect() }
        try {
            val status = conn.responseCode
            val bodyText = readAllStream(conn, status >= 400)
            LlmParsing.checkHttpStatus(status, bodyText)
            val data = runCatching { json.parseToJsonElement(bodyText) }.getOrNull()
                ?: throw LlmException.Api("Invalid JSON in models response", status)
            val models = LlmParsing.extractModelIds(data)
            if (models.isEmpty()) {
                throw LlmException.Api("Model list is empty or has an unexpected shape", status)
            }
            models
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw LlmException.Timeout(profile.timeoutS)
        } catch (e: Exception) {
            throw LlmException.Api("Network error: ${e.message ?: e}")
        } finally {
            handle.dispose()
            conn.disconnect()
        }
    }

    private suspend fun requestWithCompatFallback(body: MutableMap<String, JsonElement>): ChatOutput {
        val url = endpoint()
        val state = CompatRetryState()
        val warnings = ArrayList<String>()
        var useStream = false

        for (attempt in 0 until 5) {
            try {
                val text = if (useStream) {
                    sendStreamRequestTo(url, body, allowCumulativeSse = false) {}
                } else {
                    sendRequestTo(url, body)
                }
                return ChatOutput(text = text, warnings = warnings)
            } catch (e: LlmException.Api) {
                val switchedStream = applyCompatFallback(
                    body = body,
                    statusCode = e.statusCode,
                    message = e.message ?: "",
                    allowStreamFallback = true,
                    state = state,
                    warnings = warnings,
                ) ?: throw e
                if (switchedStream) useStream = true
            }
        }
        error("compat retry loop exhausted")
    }

    private fun stripQwenMtDomains(body: MutableMap<String, JsonElement>): Boolean {
        val opts = body["translation_options"] as? JsonObject ?: return false
        if (!opts.containsKey("domains")) return false
        body["translation_options"] = buildJsonObject {
            for ((k, v) in opts) {
                if (k != "domains") put(k, v)
            }
        }
        return true
    }

    private fun extractMessageText(content: JsonElement): String = when (content) {
        is JsonPrimitive -> content.contentOrNull ?: ""
        is JsonArray -> content.mapNotNull { part ->
            when (part) {
                is JsonObject -> (part["text"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> part.contentOrNull
                else -> null
            }
        }.joinToString("\n")
        else -> ""
    }

    private fun prependTextToContent(content: JsonElement, prefix: String, textType: String): JsonElement = when (content) {
        is JsonPrimitive -> {
            val existing = content.contentOrNull ?: ""
            JsonPrimitive(if (existing.isEmpty()) prefix else "$prefix\n\n$existing")
        }
        is JsonArray -> {
            val list = content.toMutableList()
            val firstObj = list.firstOrNull() as? JsonObject
            val firstType = (firstObj?.get("type") as? JsonPrimitive)?.contentOrNull ?: ""
            val firstText = (firstObj?.get("text") as? JsonPrimitive)?.contentOrNull
            if (firstObj != null && (firstType == "text" || firstType == "input_text") && firstText != null) {
                list[0] = buildJsonObject {
                    for ((k, v) in firstObj) {
                        if (k == "text") put("text", "$prefix\n\n$firstText") else put(k, v)
                    }
                }
            } else {
                list.add(0, buildJsonObject {
                    put("type", textType)
                    put("text", "$prefix\n\n")
                })
            }
            JsonArray(list)
        }
        else -> JsonPrimitive(prefix)
    }

    private fun foldSystemIntoUser(body: MutableMap<String, JsonElement>): Boolean {
        val messagesArr = body["messages"] as? JsonArray
        if (messagesArr != null) {
            val sysParts = ArrayList<String>()
            val kept = ArrayList<JsonElement>(messagesArr.size)
            var removedAny = false
            for (elem in messagesArr) {
                val obj = elem as? JsonObject
                val role = (obj?.get("role") as? JsonPrimitive)?.contentOrNull ?: ""
                if (role == "system") {
                    removedAny = true
                    val text = obj?.get("content")?.let(::extractMessageText)?.trim().orEmpty()
                    if (text.isNotEmpty()) sysParts.add(text)
                } else {
                    kept.add(elem)
                }
            }
            if (!removedAny) return false
            val sysJoined = sysParts.joinToString("\n\n")
            if (sysJoined.isNotEmpty()) {
                val userIdx = kept.indexOfFirst {
                    ((it as? JsonObject)?.get("role") as? JsonPrimitive)?.contentOrNull == "user"
                }
                if (userIdx >= 0) {
                    val userObj = kept[userIdx] as JsonObject
                    val oldContent = userObj["content"] ?: JsonPrimitive("")
                    val newContent = prependTextToContent(oldContent, sysJoined, "text")
                    kept[userIdx] = buildJsonObject {
                        for ((k, v) in userObj) {
                            if (k == "content") put("content", newContent) else put(k, v)
                        }
                        if (!userObj.containsKey("content")) put("content", newContent)
                    }
                } else {
                    kept.add(0, buildJsonObject {
                        put("role", "user")
                        put("content", sysJoined)
                    })
                }
            }
            body["messages"] = JsonArray(kept)
            return true
        }

        val instrVal = body.remove("instructions")
        if (instrVal != null) {
            val instr = (instrVal as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val inputArr = body["input"] as? JsonArray
            if (instr.isNotEmpty() && inputArr != null) {
                val list = inputArr.toMutableList()
                val userIdx = list.indexOfFirst {
                    ((it as? JsonObject)?.get("role") as? JsonPrimitive)?.contentOrNull == "user"
                }
                if (userIdx >= 0) {
                    val userObj = list[userIdx] as JsonObject
                    val oldContent = userObj["content"] ?: JsonPrimitive("")
                    val newContent = prependTextToContent(oldContent, instr, "input_text")
                    list[userIdx] = buildJsonObject {
                        for ((k, v) in userObj) {
                            if (k == "content") put("content", newContent) else put(k, v)
                        }
                        if (!userObj.containsKey("content")) put("content", newContent)
                    }
                } else {
                    list.add(0, buildJsonObject {
                        put("role", "user")
                        put("content", instr)
                    })
                }
                body["input"] = JsonArray(list)
            }
            return true
        }

        return false
    }

    private fun applyCompatFallback(
        body: MutableMap<String, JsonElement>,
        statusCode: Int?,
        message: String,
        allowStreamFallback: Boolean,
        state: CompatRetryState,
        warnings: MutableList<String>,
    ): Boolean? {
        if (statusCode != 400 && statusCode != 422) return null
        val lower = message.lowercase()

        if (!state.strippedEffort &&
            (body.containsKey("reasoning_effort") || body.containsKey("reasoning")) &&
            (lower.contains("reason") || lower.contains("effort"))
        ) {
            body.remove("reasoning_effort")
            body.remove("reasoning")
            state.strippedEffort = true
            warnings.add("网关不支持推理强度，本次已按默认强度发送")
            return false
        }

        if (!state.foldedSystem &&
            lower.contains("role") &&
            (lower.contains("[user, assistant]") ||
                lower.contains("user, assistant") ||
                lower.contains("system") ||
                lower.contains("not support") ||
                lower.contains("invalid")) &&
            foldSystemIntoUser(body)
        ) {
            state.foldedSystem = true
            return false
        }

        val streamVal = (body["stream"] as? JsonPrimitive)?.booleanOrNull
        if (allowStreamFallback &&
            !state.switchedToStream &&
            streamVal == false &&
            (lower.contains("only support stream") ||
                lower.contains("stream mode") ||
                lower.contains("enable_thinking"))
        ) {
            body["stream"] = JsonPrimitive(true)
            state.switchedToStream = true
            return true
        }

        if (!state.strippedTemperature &&
            body.containsKey("temperature") &&
            lower.contains("temperature")
        ) {
            body.remove("temperature")
            state.strippedTemperature = true
            return false
        }

        if (!state.adjustedMaxTokens &&
            body.containsKey("max_tokens") &&
            lower.contains("max_tokens")
        ) {
            state.adjustedMaxTokens = true
            val v = body.remove("max_tokens")
            if (v != null && lower.contains("max_completion_tokens")) {
                body["max_completion_tokens"] = v
            }
            return false
        }

        return null
    }

    private suspend fun sendRequestTo(urlStr: String, body: Map<String, JsonElement>): String = withContext(Dispatchers.IO) {
        val conn = openConnection(urlStr, method = "POST", accept = "application/json")
        val handle = currentCoroutineContext().job.invokeOnCompletion { conn.disconnect() }
        try {
            val payloadBytes = JsonObject(body).toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(payloadBytes) }
            val status = conn.responseCode
            val bodyText = readAllStream(conn, status >= 400)
            LlmParsing.checkHttpStatus(status, bodyText)
            LlmParsing.parseJsonResponseBody(bodyText, status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw LlmException.Timeout(profile.timeoutS)
        } catch (e: Exception) {
            throw LlmException.Api("Network error: ${e.message ?: e}")
        } finally {
            handle.dispose()
            conn.disconnect()
        }
    }

    private suspend fun sendStreamRequestTo(
        urlStr: String,
        body: Map<String, JsonElement>,
        allowCumulativeSse: Boolean,
        onDelta: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val conn = openConnection(urlStr, method = "POST", accept = "text/event-stream")
        val handle = currentCoroutineContext().job.invokeOnCompletion { conn.disconnect() }
        try {
            val payloadBytes = JsonObject(body).toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(payloadBytes) }
            val status = conn.responseCode
            if (status >= 400) {
                val errBody = readAllStream(conn, isError = true)
                LlmParsing.checkHttpStatus(status, errBody)
                throw LlmException.Api("API error $status", status)
            }

            val contentType = (conn.contentType ?: "").lowercase()
            if (contentType.contains("application/json")) {
                val text = readAllStream(conn, isError = false)
                val cleaned = LlmParsing.parseJsonResponseBody(text, status)
                onDelta(cleaned)
                return@withContext cleaned
            }

            val rawFull = StringBuilder()
            val sanitizer = LlmParsing.StreamSanitizer()
            val fullBodyFallback = StringBuilder()

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (fullBodyFallback.length < 16384) {
                        fullBodyFallback.append(line).append('\n')
                    }
                    val trimmed = line.trim()
                    if (trimmed.startsWith("data:")) {
                        val payload = trimmed.removePrefix("data:").trim()
                        if (payload.isEmpty() || payload == "[DONE]") continue
                        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()
                            ?: continue
                        val delta = LlmParsing.extractSseDelta(obj)
                        if (delta != null) {
                            val currentRaw = rawFull.toString()
                            if (allowCumulativeSse && currentRaw.isNotEmpty()) {
                                if (delta == currentRaw) continue
                                if (delta.length > currentRaw.length && delta.startsWith(currentRaw)) {
                                    val suffix = delta.substring(currentRaw.length)
                                    rawFull.append(suffix)
                                    sanitizer.push(suffix)?.let(onDelta)
                                    continue
                                }
                            }
                            rawFull.append(delta)
                            sanitizer.push(delta)?.let(onDelta)
                        } else if (rawFull.isEmpty()) {
                            val doneText = LlmParsing.extractSseCompletedText(obj)
                            if (doneText != null) {
                                rawFull.append(doneText)
                                sanitizer.push(doneText)?.let(onDelta)
                            }
                        }
                    }
                }
            }

            if (rawFull.isEmpty() && fullBodyFallback.isNotBlank()) {
                val cleaned = runCatching {
                    LlmParsing.parseJsonResponseBody(fullBodyFallback.toString(), status)
                }.getOrNull()
                if (cleaned != null) {
                    onDelta(cleaned)
                    return@withContext cleaned
                }
            }

            LlmParsing.finalizeReply(rawFull.toString(), status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw LlmException.Timeout(profile.timeoutS)
        } catch (e: Exception) {
            throw LlmException.Api("Network error: ${e.message ?: e}")
        } finally {
            handle.dispose()
            conn.disconnect()
        }
    }

    private fun openConnection(urlStr: String, method: String, accept: String): HttpURLConnection {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            val timeoutMs = (profile.timeoutS * 1000.0).toInt().coerceAtLeast(1000)
            connectTimeout = minOf(15_000, timeoutMs)
            readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", accept)
            val key = profile.apiKey.trim()
            if (key.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $key")
            }
            if (method == "POST") {
                doOutput = true
            }
        }
        return conn
    }

    private fun readAllStream(conn: HttpURLConnection, isError: Boolean): String {
        val stream = (if (isError) conn.errorStream else conn.inputStream) ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
