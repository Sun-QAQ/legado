package io.legado.app.ui.book.agent

import android.content.Context
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString

internal object AgentModelPreferences {
    private data class Choice(
        @SerializedName("supplierId") val supplierId: Long,
        @SerializedName("model") val model: String
    )

    private fun key(personaId: Long) = "${PreferKey.aiPersonaModel}.$personaId"

    fun select(context: Context, personaId: Long, supplierId: Long, model: String) {
        context.putPrefString(key(personaId), GSON.toJson(Choice(supplierId, model)))
    }

    fun resolve(context: Context, personaId: Long?, suppliers: List<AiSource>): AiSource? {
        val enabled = suppliers.filter { it.enabled }
        val choice = personaId?.let {
            GSON.fromJsonObject<Choice>(context.getPrefString(key(it))).getOrNull()
        }
        val chosen = enabled.firstOrNull { it.id == choice?.supplierId }
        if (chosen != null) {
            return choice?.model?.takeIf { it.isNotBlank() }?.let { chosen.copy(model = it) } ?: chosen
        }
        val defaultId = context.getPrefLong(PreferKey.aiSupplierId)
        return enabled.firstOrNull { it.id == defaultId }
            ?: enabled.firstOrNull { it.model.isNotBlank() }
            ?: enabled.firstOrNull()
    }
}
