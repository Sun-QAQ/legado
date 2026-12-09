package io.legado.app.ui.book.agent

import com.google.gson.JsonObject
import io.legado.app.data.entities.AiModelThinking
import org.junit.Assert.*
import org.junit.Test

class AiModelThinkingTest {
    @Test fun defaultKeepsExistingRequest() {
        val body = JsonObject().apply { addProperty("model", "gpt-5") }
        AiModelThinking().applyTo(body, "https://api.openai.com/v1", "gpt-5")
        assertEquals(1, body.size())
    }

    @Test fun nativeDisabledOmitsEffort() {
        val body = JsonObject()
        AiModelThinking("disabled", "high").applyTo(body, "https://api.deepseek.com/v1", "deepseek-chat")
        assertEquals("disabled", body.getAsJsonObject("thinking").get("type").asString)
        assertFalse(body.has("reasoning_effort"))
    }

    @Test fun openAiUsesSelectedEffortAndSupportsDisable() {
        val body = JsonObject()
        AiModelThinking("enabled", "high").applyTo(body, "https://opencode.ai/zen/go/v1", "glm-5.2")
        assertEquals("high", body.get("reasoning_effort").asString)
        assertFalse(body.has("thinking"))
        AiModelThinking("disabled").applyTo(body, "https://api.openai.com/v1", "gpt-5")
        assertEquals("none", body.get("reasoning_effort").asString)
    }

    @Test fun qwenMapsEffortToBudget() {
        val body = JsonObject()
        AiModelThinking("enabled", "high").applyTo(body, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3")
        assertTrue(body.get("enable_thinking").asBoolean)
        assertEquals(8192, body.get("thinking_budget").asInt)
        assertFalse(body.has("reasoning_effort"))
    }

    @Test fun explicitFormatOverridesAutoDetection() {
        val body = JsonObject()
        AiModelThinking("enabled", "low", "thinking").applyTo(body, "https://gateway.example/v1", "custom")
        assertEquals("enabled", body.getAsJsonObject("thinking").get("type").asString)
        assertEquals("low", body.get("reasoning_effort").asString)
    }

    @Test fun quickOptionsPreserveFormatAndMatchSelection() {
        val current = AiModelThinking(mode = "enabled", effort = "high", format = "qwen")
        val options = AgentThinkingOptions.options(current)
        assertEquals(8, options.size)
        assertTrue(options.all { it.format == "qwen" })
        assertEquals(listOf("disabled", "default"), options.take(2).map { it.mode })
        assertEquals(
            listOf("minimal", "low", "medium", "high", "xhigh", "max"),
            options.drop(2).map { it.effort }
        )
        val selected = options.filter { AgentThinkingOptions.isSelected(current, it) }
        assertEquals(listOf(current), selected)
        assertEquals(5, AgentThinkingOptions.selectedIndex(current))
        assertEquals(0, AgentThinkingOptions.selectedIndex(AiModelThinking(mode = "disabled")))
        assertEquals(1, AgentThinkingOptions.selectedIndex(AiModelThinking(mode = "default")))
    }

    @Test fun legacyEnabledWithoutEffortMatchesDefaultOption() {
        val legacy = AiModelThinking(mode = "enabled", effort = "", format = "auto")
        val options = AgentThinkingOptions.options(legacy)
        val selected = options.filter { AgentThinkingOptions.isSelected(legacy, it) }
        assertEquals(listOf("default"), selected.map { it.mode })
        assertEquals(1, AgentThinkingOptions.selectedIndex(legacy))
    }

    @Test fun voiceCallDisablesThinkingWhenEnabledOrNative() {
        val enabledOpenAi = AiModelThinking(mode = "enabled", effort = "high")
            .forVoiceCall("https://api.openai.com/v1", "gpt-5")
        val openAiBody = JsonObject()
        enabledOpenAi.applyTo(openAiBody, "https://api.openai.com/v1", "gpt-5")
        assertEquals("none", openAiBody.get("reasoning_effort").asString)

        val defaultQwen = AiModelThinking()
            .forVoiceCall("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3")
        val qwenBody = JsonObject()
        defaultQwen.applyTo(qwenBody, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3")
        assertFalse(qwenBody.get("enable_thinking").asBoolean)

        val defaultDeepSeek = AiModelThinking()
            .forVoiceCall("https://api.deepseek.com/v1", "deepseek-chat")
        val deepSeekBody = JsonObject()
        defaultDeepSeek.applyTo(deepSeekBody, "https://api.deepseek.com/v1", "deepseek-chat")
        assertEquals("disabled", deepSeekBody.getAsJsonObject("thinking").get("type").asString)

        val defaultGeneric = AiModelThinking()
            .forVoiceCall("https://custom.example/v1", "custom-model")
        val genericBody = JsonObject()
        defaultGeneric.applyTo(genericBody, "https://custom.example/v1", "custom-model")
        assertEquals(0, genericBody.size())
    }
}
