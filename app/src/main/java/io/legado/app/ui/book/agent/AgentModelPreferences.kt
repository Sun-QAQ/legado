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

    private fun key(personaId: Long?) =
        personaId?.let { "${PreferKey.aiPersonaModel}.$it" } ?: PreferKey.aiBookQuestionModel

    fun select(context: Context, personaId: Long?, supplierId: Long, model: String) {
        context.putPrefString(key(personaId), GSON.toJson(Choice(supplierId, model)))
    }

    fun resolve(context: Context, personaId: Long?, suppliers: List<AiSource>): AiSource? {
        val choice = GSON.fromJsonObject<Choice>(context.getPrefString(key(personaId))).getOrNull()
        return resolve(suppliers, context.getPrefLong(PreferKey.aiSupplierId), choice?.supplierId, choice?.model)
    }

    fun resolve(suppliers: List<AiSource>, defaultId: Long, preferredId: Long?, preferredModel: String?): AiSource? {
        val enabled = suppliers.filter { it.enabled }
        val usable = enabled.filter { it.enabledModels == null || it.getConversationModels().isNotEmpty() }
        val chosen = usable.firstOrNull { it.id == preferredId }
        if (chosen != null) {
            return chosen.copy(model = chosen.resolveModel(preferredModel))
        }
        val fallback = usable.firstOrNull { it.id == defaultId }
            ?: usable.firstOrNull { it.resolveModel().isNotBlank() }
            ?: usable.firstOrNull()
        return fallback?.copy(model = fallback.resolveModel())
    }
}
