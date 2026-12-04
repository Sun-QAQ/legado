package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeGoTest {

    @Test
    fun `Go 聊天预设使用独立的官方模型目录`() {
        assertEquals("https://opencode.ai/inference/go/openai/v1", OpenCodeGo.BASE_URL)
        assertEquals("https://opencode.ai/inference/go/v1/models", AiSourceHelper.modelListUrl(OpenCodeGo.BASE_URL))
        assertEquals(OpenCodeGo.MODELS_URL, AiSourceHelper.modelListUrl("https://opencode.ai/zen/go/v1/"))
        assertEquals("https://api.deepseek.com/v1/models", AiSourceHelper.modelListUrl("https://api.deepseek.com/v1/"))
        assertFalse(OpenCodeGo.matches("https://opencode.ai.example.com/inference/go/openai/v1"))
        assertFalse(OpenCodeGo.matches("https://opencode.ai/inference/openai/v1"))
    }

    @Test
    fun `向 Go 发送客户端标识与当前会话 ID`() {
        val source = AiSource(baseUrl = OpenCodeGo.BASE_URL, apiKey = "test-key")
        val first = AiSourceHelper.requestHeaders(source, "conversation-a")
        assertEquals("Bearer test-key", first["Authorization"])
        assertTrue(first.getValue("User-Agent").startsWith("Legado/"))
        assertEquals("conversation-a", first["x-opencode-session"])
        assertEquals(first, AiSourceHelper.requestHeaders(source, "conversation-a"))
        assertEquals("conversation-b", AiSourceHelper.requestHeaders(source, "conversation-b")["x-opencode-session"])
        assertNull(AiSourceHelper.requestHeaders(source)["x-opencode-session"])
        assertEquals(
            mapOf("Authorization" to "Bearer test-key"),
            AiSourceHelper.requestHeaders(source.copy(baseUrl = "https://example.test/v1"), "conversation-a")
        )
    }

    @Test
    fun `预设填入请求头并在每段对话中解析会话占位符`() {
        val savedHeaders = OpenCodeGo.updatePresetHeaders("", selected = true)
        val source = AiSource(baseUrl = OpenCodeGo.BASE_URL, headers = savedHeaders)
        val defaults = source.getHeaderMap()
        assertTrue(defaults.getValue("User-Agent").startsWith("Legado/"))
        assertEquals("{{conversationId}}", defaults["x-opencode-session"])
        assertEquals(defaults["User-Agent"], AiSourceHelper.requestHeaders(source, "first")["User-Agent"])
        assertEquals("first", AiSourceHelper.requestHeaders(source, "first")["x-opencode-session"])
        assertEquals("second", AiSourceHelper.requestHeaders(source, "second")["x-opencode-session"])
        assertNull(AiSourceHelper.requestHeaders(source)["x-opencode-session"])
    }

    @Test
    fun `切换预设仅移除自动填入的请求头`() {
        val initial = """{"user-agent":"CustomClient/1.0","X-Client":"reader"}"""
        val selected = OpenCodeGo.updatePresetHeaders(initial, selected = true)
        val source = AiSource(baseUrl = OpenCodeGo.BASE_URL, headers = selected)
        val effective = AiSourceHelper.requestHeaders(source, "conversation-a")
        assertEquals("CustomClient/1.0", effective["user-agent"])
        assertNull(effective["User-Agent"])
        val cleared = OpenCodeGo.updatePresetHeaders(selected, selected = false)
        assertEquals(AiSource(headers = initial).getHeaderMap(), source.copy(headers = cleared).getHeaderMap())
    }

    @Test
    fun `Go 模型目录支持普通 OpenAI 条目并排除非聊天模型`() {
        val body = """{"data":[
            {"id":"${OpenCodeGo.DEFAULT_MODEL}","type":"chat"},
            {"id":"embedding","type":"embedding"},
            {"id":"decision","type":"decision"},
            {"id":"chat-without-metadata"},
            {"id":"chat-without-metadata"}
        ]}"""
        assertEquals(
            listOf("chat-without-metadata", OpenCodeGo.DEFAULT_MODEL),
            AiSourceHelper.parseModelList(body, openCodeGo = true)
        )
        assertEquals(
            listOf("chat-without-metadata", "decision", "embedding", OpenCodeGo.DEFAULT_MODEL),
            AiSourceHelper.parseModelList(body, openCodeGo = false)
        )
    }
}
