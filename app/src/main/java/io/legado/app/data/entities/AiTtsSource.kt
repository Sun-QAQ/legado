package io.legado.app.data.entities

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import java.util.UUID

@Entity(tableName = "aiTtsSources")
@TypeConverters(AiTtsSource.VoiceConverters::class)
data class AiTtsSource(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: String = TYPE_FISH,
    val apiKey: String = "",
    val model: String = FISH_DEFAULT_MODEL,
    val referenceId: String = "",
    val url: String = "",
    val headers: String = "",
    val body: String = CUSTOM_BODY,
    val voices: List<AiTtsVoice>? = null
) {
    val isFish get() = type == TYPE_FISH

    fun fishVoices(): List<AiTtsVoice> {
        if (!isFish) return emptyList()
        val options = voices.orEmpty()
        if (referenceId.isBlank() || options.any { it.referenceId == referenceId }) return options
        return options + AiTtsVoice(id = referenceId, name = "", referenceId = referenceId)
    }

    class VoiceConverters {
        @TypeConverter
        fun read(json: String?): List<AiTtsVoice>? =
            json?.let { GSON.fromJsonArray<AiTtsVoice>(it).getOrNull() }

        @TypeConverter
        fun write(voices: List<AiTtsVoice>?): String? = voices?.let { GSON.toJson(it) }
    }

    companion object {
        const val TYPE_FISH = "fish"
        const val TYPE_CUSTOM = "custom"
        const val FISH_DEFAULT_MODEL = "s3-pro"
        const val FISH_URL = "https://api.fish.audio/v1/tts"
        const val TEXT_PLACEHOLDER = "{{text}}"
        const val CUSTOM_BODY = """{"model":"tts-1","voice":"alloy","input":"{{text}}","response_format":"mp3"}"""
    }
}

@Keep
data class AiTtsVoice(val id: String, val name: String, val referenceId: String)
