package io.legado.app.data.entities

import androidx.room.Entity

/** 放在 AI 对话系统提示词最前面的预设。 */
@Entity(tableName = "aiPresets", primaryKeys = ["personaId", "id"])
data class AiPreset(
    val id: Long = System.currentTimeMillis(),
    val name: String = "",
    val prompt: String = "",
    val lastUpdateTime: Long = System.currentTimeMillis(),
    val personaId: Long = AiPersona.DEFAULT_ID
)
