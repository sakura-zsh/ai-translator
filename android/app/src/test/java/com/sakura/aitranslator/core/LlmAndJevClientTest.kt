package com.sakura.aitranslator.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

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
}
