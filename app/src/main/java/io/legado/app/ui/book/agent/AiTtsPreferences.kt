package io.legado.app.ui.book.agent

import android.content.Context
import androidx.annotation.Keep
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsVoice
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString

@Keep
internal data class AiTtsContactChoice(val sourceId: String, val voiceId: String? = null)

internal object AiTtsPreferences {
    private const val KEY = "aiTtsSourceId"
    private const val CONTACT_PREFIX = "aiTtsContact."

    fun selectedId(context: Context) = context.getPrefString(KEY).orEmpty()

    fun select(context: Context, source: AiTtsSource) = context.putPrefString(KEY, source.id)

    fun readContact(context: Context, key: AgentContactKey): AiTtsContactChoice? =
        GSON.fromJsonObject<AiTtsContactChoice>(context.getPrefString(CONTACT_PREFIX + key.tag)).getOrNull()

    fun saveContact(context: Context, key: AgentContactKey, choice: AiTtsContactChoice?) =
        context.putPrefString(CONTACT_PREFIX + key.tag, choice?.let { GSON.toJson(it) })

    suspend fun active(context: Context, key: AgentContactKey? = null): AiTtsSource? {
        val dao = appDb.aiTtsSourceDao
        val choice = key?.let { readContact(context, it) }
        if (choice != null) {
            dao.get(choice.sourceId)?.let { return applyVoice(it, choice.voiceId) }
        }
        return dao.active(selectedId(context))
    }

    fun applyVoice(source: AiTtsSource, voiceId: String?): AiTtsSource {
        if (!source.isFish || voiceId == null) return source
        val referenceId = if (voiceId.isEmpty()) "" else {
            source.fishVoices().firstOrNull { it.id == voiceId }?.referenceId ?: return source
        }
        return source.copy(referenceId = referenceId)
    }
}

internal fun Context.ttsVoiceName(voice: AiTtsVoice): String =
    voice.name.ifBlank { getString(R.string.ai_tts_legacy_voice) }
