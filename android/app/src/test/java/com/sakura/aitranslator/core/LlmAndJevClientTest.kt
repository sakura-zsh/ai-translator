package com.sakura.aitranslator.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class LlmAndJevClientTest {
    @Test
    fun extractsTagsAndStripsReasoning() {
        val raw = "<think>let me analyze</think>\n<final_translation>你好世界</final_translation>"
        assertEquals("你好世界", LlmParsing.extractTaggedFinal(raw))
        assertEquals("Hello", LlmParsing.stripReasoning("<think>abc</think> Hello"))
        assertEquals("Hello", LlmParsing.stripReasoning("Hello <reasoning>unclosed..."))
    }

    @Test
    fun streamSanitizerHidesReasoningAndTags() {
        val sf = LlmParsing.StreamSanitizer()
        val collected = StringBuilder()
        for (piece in listOf(
            "<think>plan",
            "</think><final_",
            "translation>你",
            "好世界</final_trans",
            "lation>",
        )) {
            sf.push(piece)?.let(collected::append)
        }
        assertEquals("你好世界", collected.toString())
    }

    @Test
    fun parsesOpenaiAndOllamaModelLists() {
        val openai = Json.parseToJsonElement("""{"data":[{"id":"b"},{"id":"a"},{"id":"a"}]}""")
        assertEquals(listOf("a", "b"), LlmParsing.extractModelIds(openai))
        val ollama = Json.parseToJsonElement("""{"models":[{"name":"qwen2.5"}]}""")
        assertEquals(listOf("qwen2.5"), LlmParsing.extractModelIds(ollama))
    }

    @Test
    fun extractsResponsesAndChatCompletionsText() {
        val chatJson = Json.parseToJsonElement("""{"choices":[{"message":{"content":"你好"}}]}""")
        assertEquals("你好", LlmParsing.extractResponseText(chatJson))

        val respJson = Json.parseToJsonElement("""{"output_text":"Hello"}""")
        assertEquals("Hello", LlmParsing.extractResponseText(respJson))

        val sseDelta = Json.parseToJsonElement("""{"choices":[{"delta":{"content":"abc"}}]}""").jsonObject
        assertEquals("abc", LlmParsing.extractSseDelta(sseDelta))
    }

    @Test
    fun jevBaseRootAndFencedJsonExtraction() {
        assertEquals("https://api.typesafe.ai", JevParsing.baseRoot("https://api.typesafe.ai/v1/systemone/"))
        assertEquals("https://relay.example.com", JevParsing.baseRoot("https://relay.example.com/v1/chat/completions"))

        val obj = JevParsing.extractJsonObject("```json\n{\"scene\": \"technical\"}\n```")
        assertNotNull(obj)
        assertEquals("technical", (obj?.get("scene") as? JsonPrimitive)?.content)
    }

    @Test
    fun buildsResponsesBodyWithInstructions() {
        val msgs = listOf(
            buildJsonObject { put("role", "system"); put("content", "Translate") },
            buildJsonObject { put("role", "user"); put("content", "Hi") },
        )
        val body = LlmParsing.buildResponsesBody(msgs, "gpt-4o-mini", 0.2, 1024, false, true)
        assertEquals("Translate", (body["instructions"] as? JsonPrimitive)?.content)
        assertEquals("gpt-4o-mini", (body["model"] as? JsonPrimitive)?.content)
    }

    private fun readHttpRequestBody(socket: java.net.Socket): String {
        val inp = socket.getInputStream()
        val headerBuf = StringBuilder()
        var prev4 = ""
        while (true) {
            val b = inp.read()
            if (b == -1) break
            val ch = b.toChar()
            headerBuf.append(ch)
            prev4 = (prev4 + ch).takeLast(4)
            if (prev4 == "\r\n\r\n") break
        }
        val contentLength = Regex("(?im)^Content-Length:\\s*(\\d+)")
            .find(headerBuf.toString())?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val n = inp.read(bodyBytes, read, contentLength - read)
            if (n <= 0) break
            read += n
        }
        return String(bodyBytes, 0, read, Charsets.UTF_8)
    }

    @Test
    fun qwenMtRequestUsesTranslationOptionsWithoutSystemRole() = runBlocking {
        ServerSocket(0).use { server ->
            val port = server.localPort
            val worker = thread {
                server.accept().use { sock ->
                    val bodyStr = readHttpRequestBody(sock)
                    val parsed = Json.parseToJsonElement(bodyStr).jsonObject
                    assertEquals("qwen-mt-flash", parsed["model"]?.jsonPrimitive?.content)
                    val msgs = parsed["messages"]!!.jsonArray
                    assertEquals(1, msgs.size)
                    assertEquals("user", msgs[0].jsonObject["role"]?.jsonPrimitive?.content)
                    assertFalse(parsed.containsKey("temperature"))
                    assertFalse(parsed.containsKey("max_tokens"))
                    assertFalse(parsed.containsKey("reasoning_effort"))
                    val opts = parsed["translation_options"]!!.jsonObject
                    assertEquals("Chinese", opts["source_lang"]?.jsonPrimitive?.content)
                    assertEquals("English", opts["target_lang"]?.jsonPrimitive?.content)

                    val respBody = """{"choices":[{"message":{"content":"Chinese"}}]}"""
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respBody.toByteArray().size}\r\nConnection: close\r\n\r\n$respBody"
                    sock.getOutputStream().write(resp.toByteArray())
                }
            }
            val client = LlmClient(
                LlmProfile(
                    baseUrl = "http://127.0.0.1:$port/v1",
                    apiProtocol = "responses",
                    reasoningEffort = "high",
                )
            )
            val out = client.translateQwenMt(
                text = "中文",
                opts = QwenMtOptions(sourceLang = "Chinese", targetLang = "English"),
                modelOverride = "qwen-mt-flash",
            )
            assertEquals("Chinese", out.text)
            worker.join(3000)
        }
    }

    @Test
    fun systemRoleErrorFoldsSystemIntoUserAndRetries() = runBlocking {
        ServerSocket(0).use { server ->
            val port = server.localPort
            val worker = thread {
                for (attempt in 0 until 2) {
                    server.accept().use { sock ->
                        val bodyStr = readHttpRequestBody(sock)
                        val parsed = Json.parseToJsonElement(bodyStr).jsonObject
                        if (attempt == 0) {
                            assertEquals("system", parsed["messages"]!!.jsonArray[0].jsonObject["role"]?.jsonPrimitive?.content)
                            val err = """{"error":{"message":"Role must be in [user, assistant].","code":"invalid_parameter_error"}}"""
                            val resp = "HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\nContent-Length: ${err.toByteArray().size}\r\nConnection: close\r\n\r\n$err"
                            sock.getOutputStream().write(resp.toByteArray())
                        } else {
                            val msgs = parsed["messages"]!!.jsonArray
                            assertEquals(1, msgs.size)
                            assertEquals("user", msgs[0].jsonObject["role"]?.jsonPrimitive?.content)
                            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Chinese\"}}]}\n\ndata: [DONE]\n\n"
                            val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${sse.toByteArray().size}\r\nConnection: close\r\n\r\n$sse"
                            sock.getOutputStream().write(resp.toByteArray())
                        }
                    }
                }
            }
            val client = LlmClient(LlmProfile(baseUrl = "http://127.0.0.1:$port/v1"))
            val streamed = StringBuilder()
            val out = client.chatStream(
                messages = listOf(
                    buildJsonObject { put("role", "system"); put("content", "Translate") },
                    buildJsonObject { put("role", "user"); put("content", "中文") },
                ),
                onDelta = { streamed.append(it) },
                onReset = { streamed.clear() },
            )
            assertEquals("Chinese", streamed.toString())
            assertEquals("Chinese", out.text)
            worker.join(3000)
        }
    }
}
