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

    fun endpoint(): String {
        val base = apiBase()
        return if (profile.apiProtocol == "responses") {
            "$base/responses"
        } else {
            "$base/chat/completions"
        }
    }

    fun modelsEndpoint(): String = "${apiBase()}/models"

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
        return requestWithEffortFallback(body)
    }

    suspend fun chatStream(
        messages: List<JsonObject>,
        modelOverride: String? = null,
        onDelta: (String) -> Unit,
        onReset: () -> Unit,
    ): ChatOutput {
        val body = buildChatBody(messages, modelOverride, null, null, stream = true)
        return try {
            val text = sendStreamRequest(body, onDelta)
            ChatOutput(text = text)
        } catch (e: LlmException.Api) {
            if (shouldRetryWithoutEffort(e)) {
                onReset()
                val stripped = LinkedHashMap(body).apply {
                    remove("reasoning_effort")
                    remove("reasoning")
                }
                val text = sendStreamRequest(stripped, onDelta)
                ChatOutput(
                    text = text,
                    warnings = listOf("网关不支持推理强度，本次已按默认强度发送"),
                )
            } else {
                throw e
            }
        }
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
        return requestWithEffortFallback(body)
    }

    suspend fun testConnection(): String {
        val msgs = listOf(
            buildJsonObject {
                put("role", "user")
                put("content", "Reply with exactly: ok")
            }
        )
        return chat(msgs, temperature = 0.0, maxTokens = 16).text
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

    private fun shouldRetryWithoutEffort(e: LlmException.Api): Boolean {
        val effortSet = profile.reasoningEffort.trim().isNotEmpty()
        val is400or422 = e.statusCode == 400 || e.statusCode == 422
        val lower = (e.message ?: "").lowercase()
        return effortSet && is400or422 && (lower.contains("reason") || lower.contains("effort"))
    }

    private suspend fun requestWithEffortFallback(body: MutableMap<String, JsonElement>): ChatOutput {
        return try {
            ChatOutput(text = sendRequest(body))
        } catch (e: LlmException.Api) {
            if (shouldRetryWithoutEffort(e)) {
                val stripped = LinkedHashMap(body).apply {
                    remove("reasoning_effort")
                    remove("reasoning")
                }
                ChatOutput(
                    text = sendRequest(stripped),
                    warnings = listOf("网关不支持推理强度，本次已按默认强度发送"),
                )
            } else {
                throw e
            }
        }
    }

    private suspend fun sendRequest(body: Map<String, JsonElement>): String = withContext(Dispatchers.IO) {
        val conn = openConnection(endpoint(), method = "POST", accept = "application/json")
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

    private suspend fun sendStreamRequest(
        body: Map<String, JsonElement>,
        onDelta: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val conn = openConnection(endpoint(), method = "POST", accept = "text/event-stream")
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
