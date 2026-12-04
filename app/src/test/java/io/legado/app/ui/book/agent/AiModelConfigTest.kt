package io.legado.app.ui.book.agent

import io.legado.app.api.controller.AiChatPayload
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.AiSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AiModelConfigTest {
    private val legacy = AiSource(id = 1L, model = "manual", models = """["cached"]""")

    @Test
    fun `全部取消后刷新仍未勾选，全部勾选覆盖当前模型列表`() {
        val draft = AiModelConfigDraft(legacy)
        val thinking = AiModelThinking("enabled", "high", "qwen")
        draft.setThinking("manual", thinking)
        draft.setAllChecked(false)
        assertEquals(emptyList<String>(), draft.applyTo(legacy).getConversationModels())

        draft.replaceCatalog(listOf("cached", "new"))
        assertEquals(emptyList<String>(), draft.applyTo(legacy).getConversationModels())
        draft.setAllChecked(true)
        val saved = draft.applyTo(legacy)
        assertEquals(listOf("manual", "cached", "new"), saved.getConversationModels())
        assertEquals(thinking, saved.getModelThinking("manual"))
    }

    @Test
    fun `现有供应商沿用原列表并可从新目录配置模型`() {
        assertEquals(listOf("manual", "cached"), legacy.getConversationModels())
        val draft = AiModelConfigDraft(legacy)
        draft.replaceCatalog(listOf("first", "second", "first"))
        draft.setChecked("manual", false)
        draft.setChecked("second", false)
        val saved = draft.applyTo(legacy)
        assertEquals(listOf("first", "second"), saved.getModelList())
        assertEquals(listOf("first"), saved.getConversationModels())
        assertEquals("first", saved.resolveModel())
    }

    @Test
    fun `刷新保留已勾选模型并合并独立的思考配置`() {
        val source = legacy.copy(enabledModels = """["cached"]""")
        val draft = AiModelConfigDraft(source)
        draft.replaceCatalog(listOf("new"))
        assertEquals(listOf("manual", "new", "cached"), draft.models)
        assertFalse(draft.isChecked("new"))
        val configured = AiModelThinking("enabled", "high", "qwen")
        draft.setThinking("cached", configured)
        val saved = draft.applyTo(source.copy(
            apiKey = "changed", modelThinking = """{"new":{"mode":"disabled"}}"""
        ))
        assertEquals("changed", saved.apiKey)
        assertEquals(listOf("cached"), saved.getConversationModels())
        assertEquals(configured, saved.getModelThinking("cached"))
        assertEquals("disabled", saved.getModelThinking("new").mode)
    }

    @Test
    fun `无勾选时切换供应商且网页不会恢复未勾选模型`() {
        val none = legacy.copy(enabledModels = "[]")
        val other = AiSource(id = 2L, model = "other")
        val filtered = legacy.copy(enabledModels = """["cached"]""")
        assertEquals("cached", AgentModelPreferences.resolve(listOf(filtered), 1L, 1L, "manual")?.model)
        assertEquals(other, AgentModelPreferences.resolve(listOf(none, other), 1L, 1L, "manual"))
        val payload = AiChatPayload.supplier(filtered, listOf("remote", "manual"))
        assertEquals(listOf("cached"), payload["models"])
        assertEquals("cached", payload["model"])
        assertEquals(emptyList<String>(), AiChatPayload.supplier(none)["models"])
        assertEquals("", AiChatPayload.supplier(none)["model"])
    }
}
