package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSttProfilesTest {
    @Test
    fun `legacy configuration keeps all its fields and becomes selected`() {
        val legacy = """{"url":"wss://speech.example/realtime","model":"speech-model","key":"legacy-key"}"""
        val settings = AgentSttProfiles.decode(legacy, "Existing configuration")
        val profile = requireNotNull(settings.active)

        assertEquals(1, settings.profiles.size)
        assertEquals("Existing configuration", profile.name)
        assertEquals("wss://speech.example/realtime", profile.config.url)
        assertEquals("speech-model", profile.config.model)
        assertEquals("legacy-key", profile.config.key)
        assertEquals(profile.id, AgentSttProfiles.decode(settings.encode(), "Unused").active?.id)
    }

    @Test
    fun `adding a backup does not switch providers and changes survive reopening`() {
        val first = AgentSttProfiles().save(null, "Main", AgentCallTranscriptionConfig(key = "main-key"))
        val settings = first.save(null, "Backup", AgentCallTranscriptionConfig(key = "backup-key"))
        assertEquals(first.active?.id, settings.active?.id)
        val backupId = settings.profiles[1].id

        val restored = AgentSttProfiles.decode(settings.select(backupId).encode(), "Legacy")
        assertEquals("Backup", restored.active?.name)
        assertEquals("backup-key", restored.active?.config?.key)
        assertEquals("main-key", restored.profiles.first().config.key)

        val edited = restored.save(backupId, "Backup renamed", AgentCallTranscriptionConfig(key = "edited-key"))
        assertEquals(backupId, edited.active?.id)
        assertEquals("Backup renamed", edited.active?.name)
        assertEquals("edited-key", edited.active?.config?.key)
    }

    @Test
    fun `deleting the selected profile falls back to the first remaining profile`() {
        val settings = AgentSttProfiles()
            .save(null, "First", AgentCallTranscriptionConfig(key = "first-key"))
            .save(null, "Second", AgentCallTranscriptionConfig(key = "second-key"))
        val selected = settings.select(settings.profiles[1].id)
        val remaining = selected.delete(requireNotNull(selected.active).id)
        assertEquals("First", remaining.active?.name)

        val empty = remaining.delete(requireNotNull(remaining.active).id)
        val restored = AgentSttProfiles.decode(empty.encode(), "Legacy")
        assertNull(restored.active)
        assertTrue(restored.profiles.isEmpty())
    }

    @Test
    fun `built-in presets are valid transcription configs and custom is last`() {
        val presets = AgentSttPresets.list("阿里云百炼", "自定义")
        assertTrue(presets.size >= 4)
        assertEquals("自定义", presets.last().displayName)
        assertEquals("", presets.last().url)
        assertEquals("", presets.last().apiKeyUrl)

        presets.dropLast(1).forEach { preset ->
            val config = AgentCallTranscriptionConfig(preset.url, preset.model, "test-api-key")
            assertTrue("Preset ${preset.displayName} should be valid", config.valid())
            assertTrue("Preset ${preset.displayName} should provide https apiKeyUrl", preset.apiKeyUrl.startsWith("https://"))
        }
    }

    @Test
    fun `preset detection matches provider by host or name and falls back to custom`() {
        val presets = AgentSttPresets.list("阿里云百炼", "自定义")

        val openAiIndex = AgentSttPresets.detectIndex(
            presets,
            AgentCallTranscriptionConfig(key = "key"),
            "OpenAI 备用"
        )
        assertEquals("OpenAI", presets[openAiIndex].name)

        val dashScopeIndex = AgentSttPresets.detectIndex(
            presets,
            AgentCallTranscriptionConfig("wss://dashscope.aliyuncs.com/api-ws/v1/realtime?model=qwen3-asr-flash-realtime", "qwen3-asr-flash-realtime", "key"),
            "自定义名"
        )
        assertEquals("阿里云百炼", presets[dashScopeIndex].name)

        val cohereConfig = AgentCallTranscriptionConfig(
            "https://api.cohere.com/v2/audio/transcriptions",
            "cohere-transcribe-03-2026",
            "cohere-key"
        )
        assertTrue(cohereConfig.isHttp)
        assertTrue(cohereConfig.valid())
        val cohereIndex = AgentSttPresets.detectIndex(presets, cohereConfig, "自定义 Cohere")
        assertEquals("Cohere Transcribe", presets[cohereIndex].name)

        val customIndex = AgentSttPresets.detectIndex(
            presets,
            AgentCallTranscriptionConfig("wss://speech.example/v1/realtime", "custom-asr", "key"),
            "自建服务"
        )
        assertEquals(presets.lastIndex, customIndex)
    }

    @Test
    fun `wav encoding wraps pcm bytes with valid riff header`() {
        val pcm = ByteArray(16) { it.toByte() }
        val wav = AgentCallTranscriber.encodeWav(pcm, sampleRate = 24_000)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
    }

    @Test
    fun `model fetcher resolves provider list models endpoints`() {
        assertEquals(
            "https://api.cohere.com/v1/models?page_size=1000",
            AgentSttModelFetcher.modelsUrl("https://api.cohere.com/v2/audio/transcriptions")
        )
        assertEquals(
            "https://api.openai.com/v1/models",
            AgentSttModelFetcher.modelsUrl("wss://api.openai.com/v1/realtime?intent=transcription")
        )
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/models",
            AgentSttModelFetcher.modelsUrl("wss://dashscope.aliyuncs.com/api-ws/v1/realtime?model=qwen3-asr-flash-realtime")
        )
        assertEquals(
            "https://api.together.ai/v1/models",
            AgentSttModelFetcher.modelsUrl("wss://api.together.ai/v1/realtime?intent=transcription")
        )
        assertEquals(
            "https://api.vultrinference.com/v1/models",
            AgentSttModelFetcher.modelsUrl("wss://api.vultrinference.com/v1/realtime?intent=transcription")
        )
    }

    @Test
    fun `model fetcher parses cohere and openai compatible responses preferring speech models`() {
        val cohereResponse = """
            {
              "models": [
                {"name": "command-a-03-2025", "endpoints": ["chat"], "is_deprecated": false},
                {"name": "cohere-transcribe-03-2026", "endpoints": ["audio/transcriptions"], "is_deprecated": false},
                {"name": "cohere-transcribe-2.0", "endpoints": ["audio"], "is_deprecated": false}
              ]
            }
        """.trimIndent()
        assertEquals(
            listOf("cohere-transcribe-03-2026", "cohere-transcribe-2.0"),
            AgentSttModelFetcher.parseModels(cohereResponse, cohere = true)
        )

        val openAiResponse = """
            {
              "data": [
                {"id": "gpt-4o"},
                {"id": "whisper-1"},
                {"id": "gpt-4o-mini-transcribe"}
              ]
            }
        """.trimIndent()
        assertEquals(
            listOf("gpt-4o-mini-transcribe", "whisper-1"),
            AgentSttModelFetcher.parseModels(openAiResponse)
        )

        val togetherArrayResponse = """
            [
              {"id": "meta-llama/Llama-3.3-70B-Instruct-Turbo"},
              {"id": "openai/whisper-large-v3"}
            ]
        """.trimIndent()
        assertEquals(
            listOf("openai/whisper-large-v3"),
            AgentSttModelFetcher.parseModels(togetherArrayResponse)
        )
    }

    @Test
    fun `model fetcher formats json and html 403 errors clearly`() {
        assertEquals(
            "HTTP 401: invalid api token",
            AgentSttModelFetcher.formatHttpError(401, "application/json", """{"message":"invalid api token"}""")
        )
        assertEquals(
            "HTTP 403: quota exceeded",
            AgentSttModelFetcher.formatHttpError(403, "application/json", """{"error":{"message":"quota exceeded"}}""")
        )
        assertTrue(
            AgentSttModelFetcher.formatHttpError(
                403,
                "text/html; charset=UTF-8",
                "<!doctype html><title>403</title>403 Forbidden"
            ).contains("地区限制")
        )
    }
}
