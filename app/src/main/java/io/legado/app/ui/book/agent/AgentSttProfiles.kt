package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AtomicFile
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal class AgentCallTranscriptionConfig(
    val url: String = DEFAULT_URL,
    val model: String = DEFAULT_MODEL,
    val key: String = ""
) {
    val isHttp: Boolean
        get() = url.startsWith("https://", ignoreCase = true)

    fun valid(): Boolean {
        if ((!url.startsWith("wss://", ignoreCase = true) && !isHttp) || model.isBlank() || key.isBlank()) return false
        val normalized = if (isHttp) url else "https://" + url.substring(6)
        val address = normalized.toHttpUrlOrNull() ?: return false
        return address.username.isEmpty() && address.password.isEmpty() && address.fragment == null &&
            key.all { it.code in 33..126 }
    }

    companion object {
        const val DEFAULT_URL = "wss://api.openai.com/v1/realtime?intent=transcription"
        const val DEFAULT_MODEL = "gpt-live-transcribe"
    }
}

internal class AgentSttProfile(val id: String, val name: String, val config: AgentCallTranscriptionConfig)

internal data class AgentSttPreset(
    val name: String,
    val url: String,
    val model: String,
    val displayName: String = name,
    val apiKeyUrl: String = ""
)

internal object AgentSttPresets {
    private const val OPENAI_KEY_URL = "https://platform.openai.com/api-keys"
    private const val COHERE_URL = "https://api.cohere.com/v2/audio/transcriptions"
    private const val COHERE_MODEL = "cohere-transcribe-03-2026"
    private const val COHERE_KEY_URL = "https://dashboard.cohere.com/api-keys"
    private const val DASHSCOPE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime?model=qwen3-asr-flash-realtime"
    private const val DASHSCOPE_MODEL = "qwen3-asr-flash-realtime"
    private const val DASHSCOPE_KEY_URL = "https://bailian.console.aliyun.com/#/api-key"
    private const val TOGETHER_URL = "wss://api.together.ai/v1/realtime?intent=transcription"
    private const val TOGETHER_MODEL = "openai/whisper-large-v3"
    private const val TOGETHER_KEY_URL = "https://api.together.ai/settings/api-keys"
    private const val VULTR_URL = "wss://api.vultrinference.com/v1/realtime?intent=transcription"
    private const val VULTR_MODEL = "voxtral-mini-4b-realtime"
    private const val VULTR_KEY_URL = "https://console.vultr.com"

    fun list(dashScopeLabel: String, customLabel: String): List<AgentSttPreset> = listOf(
        AgentSttPreset("OpenAI", AgentCallTranscriptionConfig.DEFAULT_URL, AgentCallTranscriptionConfig.DEFAULT_MODEL, apiKeyUrl = OPENAI_KEY_URL),
        AgentSttPreset("Cohere Transcribe", COHERE_URL, COHERE_MODEL, apiKeyUrl = COHERE_KEY_URL),
        AgentSttPreset(dashScopeLabel, DASHSCOPE_URL, DASHSCOPE_MODEL, apiKeyUrl = DASHSCOPE_KEY_URL),
        AgentSttPreset("Together AI", TOGETHER_URL, TOGETHER_MODEL, apiKeyUrl = TOGETHER_KEY_URL),
        AgentSttPreset("Vultr", VULTR_URL, VULTR_MODEL, apiKeyUrl = VULTR_KEY_URL),
        AgentSttPreset("", "", "", customLabel)
    )

    fun detectIndex(presets: List<AgentSttPreset>, config: AgentCallTranscriptionConfig, profileName: String): Int {
        val targetHost = hostOf(config.url)
        val index = presets.indexOfFirst { preset ->
            if (preset.url.isEmpty()) return@indexOfFirst false
            val presetHost = hostOf(preset.url)
            (targetHost != null && targetHost.equals(presetHost, ignoreCase = true)) ||
                profileName.equals(preset.name, ignoreCase = true)
        }
        return if (index >= 0) index else presets.lastIndex
    }

    private fun hostOf(url: String): String? {
        val normalized = when {
            url.startsWith("https://", ignoreCase = true) -> url
            url.startsWith("wss://", ignoreCase = true) -> "https://" + url.substring(6)
            else -> return null
        }
        return normalized.toHttpUrlOrNull()?.host
    }
}

internal data class AgentSttProfiles(
    val profiles: List<AgentSttProfile> = emptyList(),
    val selectedId: String? = null
) {
    val active: AgentSttProfile?
        get() = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()

    fun save(id: String?, name: String, config: AgentCallTranscriptionConfig): AgentSttProfiles {
        require(name.isNotBlank() && config.valid())
        if (id == null) {
            val profile = AgentSttProfile(UUID.randomUUID().toString(), name, config)
            return AgentSttProfiles(profiles + profile, active?.id ?: profile.id)
        }
        require(profiles.any { it.id == id })
        return copy(profiles = profiles.map { if (it.id == id) AgentSttProfile(id, name, config) else it })
    }

    fun select(id: String): AgentSttProfiles {
        require(profiles.any { it.id == id })
        return copy(selectedId = id)
    }

    fun delete(id: String): AgentSttProfiles {
        val remaining = profiles.filterNot { it.id == id }
        val nextId = active?.id?.takeUnless { it == id } ?: remaining.firstOrNull()?.id
        return AgentSttProfiles(remaining, nextId)
    }

    fun encode(): String = JsonObject().apply {
        addProperty("selectedId", active?.id)
        add("profiles", JsonArray().also { list ->
            profiles.forEach { profile ->
                list.add(JsonObject().apply {
                    addProperty("id", profile.id)
                    addProperty("name", profile.name)
                    addProperty("url", profile.config.url)
                    addProperty("model", profile.config.model)
                    addProperty("key", profile.config.key)
                })
            }
        })
    }.toString()

    companion object {
        fun decode(json: String, legacyName: String): AgentSttProfiles {
            val data = JsonParser.parseString(json).asJsonObject
            if (!data.has("profiles")) {
                require(data.has("url") && data.has("model") && data.has("key"))
                val profile = AgentSttProfile("legacy", legacyName, data.readConfig())
                return AgentSttProfiles(listOf(profile), profile.id)
            }
            val profiles = data.getAsJsonArray("profiles").map { entry ->
                val profile = entry.asJsonObject
                AgentSttProfile(profile.get("id").asString, profile.get("name").asString, profile.readConfig())
            }
            val selected = data.get("selectedId")?.takeUnless { it.isJsonNull }?.asString
            return AgentSttProfiles(profiles, selected)
        }

        private fun JsonObject.readConfig() = AgentCallTranscriptionConfig(
            get("url").asString.ifBlank { AgentCallTranscriptionConfig.DEFAULT_URL },
            get("model").asString.ifBlank { AgentCallTranscriptionConfig.DEFAULT_MODEL },
            get("key").asString
        )
    }
}

internal object AgentSttStore {
    @Synchronized
    fun read(context: Context): AgentSttProfiles = read(context, file(context))

    @Synchronized
    fun update(context: Context, change: (AgentSttProfiles) -> AgentSttProfiles): AgentSttProfiles {
        val file = file(context)
        val updated = change(read(context, file))
        val bytes = updated.encode().toByteArray()
        val stream = file.startWrite()
        try {
            stream.write(bytes)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        file.finishWrite(stream)
        return updated
    }

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "agent-call-asr.json"))

    private fun read(context: Context, file: AtomicFile): AgentSttProfiles {
        val content = try {
            file.readFully().decodeToString()
        } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return AgentSttProfiles()
        }
        return AgentSttProfiles.decode(content, context.getString(R.string.agent_stt_default_profile))
    }
}
