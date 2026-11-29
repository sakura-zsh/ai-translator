package com.sakura.aitranslator.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object JevParsing {
    private val NATIVE_PATHS = listOf(
        "/v1/systemone",
        "/api/v1/decide",
        "/v1/decide",
        "/api/v1/systemone",
    )

    private val STRIPPABLE = listOf(
        "/chat/completions",
        "/responses",
        "/v1/systemone",
        "/api/v1/decide",
        "/v1/decide",
        "/api/v1/systemone",
        "/v1",
    )

    private val FENCE_RE = Regex("(?is)```(?:json)?\\s*(.*?)\\s*```")
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    fun baseRoot(baseUrl: String): String {
        var raw = baseUrl.trim().trimEnd('/')
        var changed = true
        while (changed) {
            changed = false
            for (suffix in STRIPPABLE) {
                if (raw.endsWith(suffix)) {
                    raw = raw.removeSuffix(suffix).trimEnd('/')
                    changed = true
                    break
                }
            }
        }
        return raw
    }

    fun nativeCandidates(baseUrl: String): List<String> {
        val raw = baseUrl.trim().trimEnd('/')
        if (raw.endsWith("/systemone") || raw.endsWith("/decide")) {
            return listOf(raw)
        }
        val root = baseRoot(raw)
        if (root.isEmpty()) return emptyList()
        return NATIVE_PATHS.map { "$root$it" }
    }

    fun openaiEndpoint(baseUrl: String): String {
        val root = baseRoot(baseUrl)
        return if (root.isEmpty()) "" else "$root/v1/chat/completions"
    }

    fun extractJsonObject(text: String): JsonObject? {
        var cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        FENCE_RE.find(cleaned)?.let { match ->
            cleaned = match.groupValues[1].trim()
        }
        runCatching { JSON.parseToJsonElement(cleaned) as? JsonObject }.getOrNull()?.let { return it }
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val slice = cleaned.substring(start, end + 1)
            runCatching { JSON.parseToJsonElement(slice) as? JsonObject }.getOrNull()?.let { return it }
        }
        return null
    }

    fun coerceAnswer(raw: JsonElement, qtype: String): JsonObject {
        if (raw is JsonObject) return raw
        val prim = raw as? JsonPrimitive
        return when (qtype) {
            "choice" -> buildJsonObject {
                put("choice", prim?.contentOrNull ?: raw.toString())
            }
            "noul" -> {
                val num = prim?.doubleOrNull
                    ?: prim?.contentOrNull?.trim()?.toDoubleOrNull()
                    ?: run {
                        val s = (prim?.contentOrNull ?: "").trim().lowercase()
                        if (s == "yes" || s == "true") 1.0 else 0.0
                    }
                buildJsonObject { put("noul", num) }
            }
            "score" -> {
                val num = prim?.doubleOrNull ?: prim?.contentOrNull?.trim()?.toDoubleOrNull()
                if (num != null) buildJsonObject { put("score", num) } else JsonObject(emptyMap())
            }
            else -> buildJsonObject { put("value", raw) }
        }
    }

    fun extractNativeAnswers(data: JsonElement): Map<String, JsonObject>? {
        val obj = data as? JsonObject ?: return null
        val direct = obj["answers"] as? JsonObject
        val answers = direct ?: listOf("result", "data", "output").firstNotNullOfOrNull { key ->
            (obj[key] as? JsonObject)?.get("answers") as? JsonObject
        } ?: return null
        val out = LinkedHashMap<String, JsonObject>()
        for ((k, v) in answers) {
            if (v is JsonObject) out[k] = v
        }
        return out
    }

    fun openaiContent(data: JsonElement): String? {
        val obj = data as? JsonObject ?: return null
        val first = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val msg = first?.get("message") as? JsonObject
        if (msg != null) {
            val content = msg["content"]
            if (content is JsonPrimitive && content.isString) return content.content
            if (content is JsonArray) {
                return content.mapNotNull { part ->
                    ((part as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                }.joinToString("")
            }
        }
        return (obj["output_text"] as? JsonPrimitive)?.contentOrNull
    }

    fun answersFromTextEnvelope(
        data: JsonElement,
        questions: Map<String, JsonObject>,
    ): Map<String, JsonObject>? {
        val content = openaiContent(data) ?: return null
        val parsed = extractJsonObject(content) ?: return null
        val answersRaw = (parsed["answers"] as? JsonObject) ?: parsed
        val out = LinkedHashMap<String, JsonObject>()
        for ((qid, spec) in questions) {
            val rawVal = answersRaw[qid] ?: continue
            val qtype = (spec["type"] as? JsonPrimitive)?.contentOrNull ?: ""
            out[qid] = coerceAnswer(rawVal, qtype)
        }
        return out
    }
}

class JevClient(private val config: JevConfig) {
    private enum class RouteKind { Native, Openai }
    private data class Route(val kind: RouteKind, val url: String)

    private sealed class RouteAttempt {
        data class Success(val answers: Map<String, JsonObject>) : RouteAttempt()
        data class Retryable(val reason: String) : RouteAttempt()
    }

    companion object {
        private const val MAX_STATE_CHARS = 24_000
        private val QUALITY_LEVELS = listOf(
            "严重错误：漏译、错译或与原文语义不符",
            "多处错误：基本意思可辨，但存在明显误译或生硬表达",
            "基本正确：意思准确，但有少量不自然或不够地道之处",
            "准确流畅：忠实原文且表达自然",
            "准确且地道：完全忠实原文，表达如同母语者撰写",
        )
        private val routeCache = ConcurrentHashMap<String, Route>()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun isConfigured(): Boolean = config.baseUrl.trim().isNotEmpty()

    private fun cacheKey(): String =
        "${config.apiProtocol}|${config.baseUrl.trim().trimEnd('/')}"

    private fun routes(): List<Route> {
        val base = config.baseUrl
        return when (config.apiProtocol) {
            "native" -> JevParsing.nativeCandidates(base).map { Route(RouteKind.Native, it) }
            "openai" -> JevParsing.openaiEndpoint(base).takeIf { it.isNotEmpty() }
                ?.let { listOf(Route(RouteKind.Openai, it)) } ?: emptyList()
            else -> {
                val list = JevParsing.nativeCandidates(base).map { Route(RouteKind.Native, it) }.toMutableList()
                JevParsing.openaiEndpoint(base).takeIf { it.isNotEmpty() }
                    ?.let { list.add(Route(RouteKind.Openai, it)) }
                list
            }
        }
    }

    private fun candidateRoutes(): List<Route> {
        val all = routes()
        val cached = routeCache[cacheKey()]
        if (cached != null && cached in all) {
            return listOf(cached) + all.filter { it != cached }
        }
        return all
    }

    suspend fun decide(state: String, questions: Map<String, JsonObject>): Map<String, JsonObject> {
        if (questions.isEmpty()) return emptyMap()
        val stateTrimmed = if (state.length > MAX_STATE_CHARS) {
            state.take(MAX_STATE_CHARS) + "…[truncated]"
        } else {
            state
        }
        val modelName = config.model.trim().ifEmpty { "jev-latest" }
        val candidates = candidateRoutes()
        if (candidates.isEmpty()) {
            throw LlmException.Api("Jev Base URL 未配置")
        }

        val errors = ArrayList<String>()
        for (route in candidates) {
            val attempt = when (route.kind) {
                RouteKind.Native -> decideNative(route.url, stateTrimmed, questions, modelName)
                RouteKind.Openai -> decideOpenai(route.url, stateTrimmed, questions, modelName)
            }
            when (attempt) {
                is RouteAttempt.Success -> {
                    routeCache[cacheKey()] = route
                    return attempt.answers
                }
                is RouteAttempt.Retryable -> errors.add("${route.url} → ${attempt.reason}")
            }
        }
        val detail = if (errors.isEmpty()) "无可用端点" else errors.joinToString("；")
        throw LlmException.Api("Jev 无可用的接口地址：$detail")
    }

    private suspend fun postJson(urlStr: String, body: JsonObject): Result<JsonElement> =
        withContext(Dispatchers.IO) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                val timeoutMs = (config.timeoutS * 1000.0).toInt().coerceAtLeast(1000)
                connectTimeout = minOf(15_000, timeoutMs)
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                val key = config.apiKey.trim()
                if (key.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $key")
                }
                doOutput = true
            }
            val handle = currentCoroutineContext().job.invokeOnCompletion { conn.disconnect() }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                val stream = (if (status >= 400) conn.errorStream else conn.inputStream)
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (status == 401 || status == 403) {
                    throw LlmException.Auth(status, text.take(200))
                }
                if (status == 429) {
                    throw LlmException.RateLimit(text.take(200))
                }
                if (status in listOf(400, 404, 405, 422)) {
                    return@withContext Result.failure(
                        LlmException.Api("Jev 接口错误 $status：${text.take(300)}", status)
                    )
                }
                if (status >= 400) {
                    throw LlmException.Api("Jev 接口错误 $status：${text.take(300)}", status)
                }
                val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull()
                    ?: throw LlmException.Api("Jev 返回的不是合法 JSON", status)
                Result.success(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw LlmException.Timeout(config.timeoutS)
            } catch (e: Exception) {
                throw LlmException.Api("Jev 网络错误：${e.message ?: e}")
            } finally {
                handle.dispose()
                conn.disconnect()
            }
        }

    private suspend fun decideNative(
        url: String,
        state: String,
        questions: Map<String, JsonObject>,
        model: String,
    ): RouteAttempt {
        val reqBody = buildJsonObject {
            put("state", state)
            put("model", model)
            put("questions", JsonObject(questions))
        }
        val res = postJson(url, reqBody)
        val data = res.getOrElse { return RouteAttempt.Retryable(it.message ?: "HTTP error") }
        JevParsing.extractNativeAnswers(data)?.let { return RouteAttempt.Success(it) }
        JevParsing.answersFromTextEnvelope(data, questions)?.let { return RouteAttempt.Success(it) }
        return RouteAttempt.Retryable("Jev 响应缺少 answers：${data.toString().take(200)}")
    }

    private suspend fun decideOpenai(
        url: String,
        state: String,
        questions: Map<String, JsonObject>,
        model: String,
    ): RouteAttempt {
        val system = "You are a structured decision engine. You never write prose or " +
            "explain yourself. Given a state and a map of typed questions, " +
            "reply with ONLY a JSON object that maps each question id to its " +
            "answer: choice → {\"choice\": \"<one of the criteria keys>\"}, " +
            "score → {\"score\": <number>}, " +
            "noul → {\"noul\": <probability between 0 and 1>}. " +
            "Use exactly the question ids given. No markdown, no code fences, no commentary."
        val user = buildJsonObject {
            put("state", state)
            put("questions", JsonObject(questions))
        }.toString()
        val reqBody = buildJsonObject {
            put("model", model)
            put("messages", JsonArray(listOf(
                buildJsonObject { put("role", "system"); put("content", system) },
                buildJsonObject { put("role", "user"); put("content", user) },
            )))
            put("temperature", 0)
            put("stream", false)
        }
        val res = postJson(url, reqBody)
        val data = res.getOrElse { return RouteAttempt.Retryable(it.message ?: "HTTP error") }
        JevParsing.extractNativeAnswers(data)?.let { return RouteAttempt.Success(it) }
        JevParsing.answersFromTextEnvelope(data, questions)?.let { return RouteAttempt.Success(it) }
        return RouteAttempt.Retryable("Jev 未返回可解析的答案：${data.toString().take(200)}")
    }

    suspend fun detectLanguage(text: String, languages: List<LanguageItem>): String? {
        val snippet = text.trim()
        if (snippet.isEmpty() || languages.isEmpty()) return null
        val criteria = buildJsonObject {
            for (lang in languages) put(lang.code, lang.label)
        }
        val questions = mapOf(
            "source_language" to buildJsonObject {
                put("type", "choice")
                put(
                    "instructions",
                    "Which language is this text written in? Choose the single best match. Ignore code, URLs and numbers when deciding."
                )
                put("criteria", criteria)
            }
        )
        val answers = decide(snippet, questions)
        val picked = (answers["source_language"]?.get("choice") as? JsonPrimitive)?.contentOrNull?.trim()
            ?: return null
        languages.find { it.code == picked }?.let { return it.code }
        languages.find { picked.isNotEmpty() && picked == it.label }?.let { return it.code }
        return null
    }

    suspend fun routeScene(text: String, scenes: List<ScenePreset>): String? {
        val snippet = text.trim()
        if (snippet.isEmpty() || scenes.isEmpty()) return null
        val criteria = buildJsonObject {
            for (scene in scenes) {
                val desc = if (scene.prompt.trim().isEmpty()) {
                    scene.label
                } else {
                    "${scene.label}：${scene.prompt.trim()}"
                }
                put(scene.id, desc)
            }
        }
        val questions = mapOf(
            "scene" to buildJsonObject {
                put("type", "choice")
                put(
                    "instructions",
                    "Which translation style fits this text best? Judge by the domain, register and intended audience."
                )
                put("criteria", criteria)
            }
        )
        val answers = decide(snippet, questions)
        val picked = (answers["scene"]?.get("choice") as? JsonPrimitive)?.contentOrNull?.trim()
            ?: return null
        return scenes.find { it.id == picked }?.id
    }

    suspend fun scoreQuality(source: String, translation: String): Double? {
        val src = source.trim()
        val dst = translation.trim()
        if (src.isEmpty() || dst.isEmpty()) return null
        val state = buildJsonObject {
            put("source", src.take(12_000))
            put("translation", dst.take(12_000))
        }.toString()
        val questions = mapOf(
            "quality" to buildJsonObject {
                put("type", "score")
                put(
                    "instructions",
                    "Rate the translation against the source. Consider faithfulness, completeness, fluency and naturalness."
                )
                put("criteria", JsonArray(QUALITY_LEVELS.map(::JsonPrimitive)))
            }
        )
        val answers = decide(state, questions)
        val rawScore = answers["quality"]?.get("score") as? JsonPrimitive ?: return null
        val score = rawScore.doubleOrNull ?: rawScore.contentOrNull?.trim()?.toDoubleOrNull() ?: return null
        val top = (QUALITY_LEVELS.size - 1).toDouble()
        return (score / top).coerceIn(0.0, 1.0)
    }

    suspend fun testConnection(): String {
        val questions = mapOf(
            "english" to buildJsonObject {
                put("type", "noul")
                put("instructions", "Is this text written in English?")
            }
        )
        val answers = decide("Hello, world.", questions)
        val raw = answers["english"]?.get("noul") as? JsonPrimitive
        val prob = raw?.doubleOrNull ?: raw?.contentOrNull?.trim()?.toDoubleOrNull()
            ?: throw LlmException.Api("Jev 已响应，但未返回预期字段")
        return String.format(Locale.US, "Jev 连接正常 · 模型 %s · 置信度 %.2f", config.model, prob)
    }

    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val root = JevParsing.baseRoot(config.baseUrl)
        if (root.isEmpty()) throw LlmException.Api("Jev Base URL 未配置")
        var lastErr: LlmException? = null
        for (urlStr in listOf("$root/v1/models", "$root/models")) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                val timeoutMs = (config.timeoutS * 1000.0).toInt().coerceAtLeast(1000)
                connectTimeout = minOf(15_000, timeoutMs)
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                val key = config.apiKey.trim()
                if (key.isNotEmpty()) setRequestProperty("Authorization", "Bearer $key")
            }
            val handle = currentCoroutineContext().job.invokeOnCompletion { conn.disconnect() }
            try {
                val status = conn.responseCode
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (status == 401 || status == 403) {
                    throw LlmException.Auth(status, text.take(200))
                }
                if (status >= 400) {
                    lastErr = LlmException.Api("Jev 接口错误 $status：${text.take(200)}", status)
                    continue
                }
                val data = runCatching { json.parseToJsonElement(text) }.getOrNull()
                    ?: throw LlmException.Api("Jev 返回的不是合法 JSON", status)
                val models = LlmParsing.extractModelIds(data)
                if (models.isNotEmpty()) return@withContext models
                lastErr = LlmException.Api("Jev 模型列表为空", status)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw LlmException.Timeout(config.timeoutS)
            } catch (e: Exception) {
                throw LlmException.Api("Jev 网络错误：${e.message ?: e}")
            } finally {
                handle.dispose()
                conn.disconnect()
            }
        }
        throw lastErr ?: LlmException.Api("Jev 模型列表不可用")
    }
}
