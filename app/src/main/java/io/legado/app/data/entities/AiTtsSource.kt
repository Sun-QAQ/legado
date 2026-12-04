package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "aiTtsSources")
data class AiTtsSource(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: String = TYPE_FISH,
    val apiKey: String = "",
    val model: String = FISH_DEFAULT_MODEL,
    val referenceId: String = "",
    val url: String = "",
    val headers: String = "",
    val body: String = CUSTOM_BODY
) {
    val isFish get() = type == TYPE_FISH

    companion object {
        const val TYPE_FISH = "fish"
        const val TYPE_CUSTOM = "custom"
        const val FISH_DEFAULT_MODEL = "s3-pro"
        const val FISH_URL = "https://api.fish.audio/v1/tts"
        const val TEXT_PLACEHOLDER = "{{text}}"
        const val CUSTOM_BODY = """{"model":"tts-1","voice":"alloy","input":"{{text}}","response_format":"mp3"}"""
    }
}
