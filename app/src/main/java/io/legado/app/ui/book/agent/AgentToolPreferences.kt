package io.legado.app.ui.book.agent

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.putPrefString

internal object AgentToolPreferences {

    private fun key(personaId: Long) = "${PreferKey.aiPersonaDisabledTools}.$personaId"

    fun disabled(context: Context, personaId: Long): Set<String> {
        val saved = context.getPrefString(key(personaId))
        return saved?.let { GSON.fromJsonArray<String>(it).getOrNull()?.toSet() }
            ?: context.getPrefStringSet(PreferKey.aiDisabledTools).orEmpty().toSet()
    }

    fun setEnabled(context: Context, personaId: Long, name: String, enabled: Boolean) =
        setEnabled(context, personaId, listOf(name), enabled)

    fun setAllEnabled(context: Context, personaId: Long, enabled: Boolean) =
        setEnabled(context, personaId, AgentTools.names, enabled)

    fun setGroupEnabled(context: Context, personaId: Long, group: AgentToolGroup, enabled: Boolean) =
        setEnabled(context, personaId, AgentTools.infos().filter { it.group == group }.map { it.name }, enabled)

    private fun setEnabled(context: Context, personaId: Long, names: Collection<String>, enabled: Boolean) {
        val disabled = disabled(context, personaId).toMutableSet()
        if (enabled) disabled.removeAll(names) else disabled.addAll(names)
        context.putPrefString(key(personaId), GSON.toJson(disabled))
    }
}
