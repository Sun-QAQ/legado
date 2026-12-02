package io.legado.app.ui.book.agent

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.putPrefLong

internal object AgentPresetPreferences {
    private fun key(personaId: Long) = "${PreferKey.aiPersonaPresetId}.$personaId"

    fun currentId(context: Context, personaId: Long): Long =
        context.getPrefLong(key(personaId), context.getPrefLong(PreferKey.aiPresetId))

    fun select(context: Context, personaId: Long, id: Long) {
        context.putPrefLong(key(personaId), id)
    }

    fun selectedPrompt(context: Context, personaId: Long): String {
        val id = currentId(context, personaId)
        if (id == 0L) return ""
        // 每次请求读取最新内容，已选预设的编辑无需重新选择。
        return appDb.aiPresetDao.get(personaId, id)?.prompt.orEmpty()
    }
}
