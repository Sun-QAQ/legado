package io.legado.app.ui.book.agent

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref

/**
 * 纯内存/可测的人格独立 Skill 启停状态管理器。
 * 所有人格默认禁用全部 Skill，仅启用显式开启的 Skill ID。
 */
internal class PersonaSkillStateStore(
    private val readRaw: (Long) -> String?,
    private val writeRaw: (Long, String) -> Unit,
    private val removeRaw: (Long) -> Unit
) {

    fun enabledIds(personaId: Long): Set<String> {
        val saved = readRaw(personaId) ?: return emptySet()
        return GSON.fromJsonArray<String>(saved).getOrNull()?.toSet().orEmpty()
    }

    fun setEnabled(personaId: Long, skillId: String, enabled: Boolean) {
        setEnabled(personaId, listOf(skillId), enabled)
    }

    fun setAllEnabled(personaId: Long, skillIds: Collection<String>, enabled: Boolean) {
        setEnabled(personaId, skillIds, enabled)
    }

    private fun setEnabled(personaId: Long, skillIds: Collection<String>, enabled: Boolean) {
        val current = enabledIds(personaId).toMutableSet()
        if (enabled) current.addAll(skillIds) else current.removeAll(skillIds.toSet())
        writeRaw(personaId, GSON.toJson(current))
    }

    fun clearPersona(personaId: Long) {
        removeRaw(personaId)
    }
}

/**
 * 按人格 ID 独立保存 Skill 启用状态；未显式启用的 Skill 默认禁用。
 */
internal object AgentSkillPreferences {

    private fun key(personaId: Long) = "${PreferKey.aiPersonaEnabledSkills}.$personaId"

    private fun store(context: Context) = PersonaSkillStateStore(
        readRaw = { personaId -> context.getPrefString(key(personaId)) },
        writeRaw = { personaId, json -> context.putPrefString(key(personaId), json) },
        removeRaw = { personaId -> context.removePref(key(personaId)) }
    )

    fun enabledIds(context: Context, personaId: Long): Set<String> =
        store(context).enabledIds(personaId)

    fun setEnabled(context: Context, personaId: Long, skillId: String, enabled: Boolean) =
        store(context).setEnabled(personaId, skillId, enabled)

    fun setAllEnabled(context: Context, personaId: Long, skillIds: Collection<String>, enabled: Boolean) =
        store(context).setAllEnabled(personaId, skillIds, enabled)

    fun clearPersona(context: Context, personaId: Long) =
        store(context).clearPersona(personaId)
}
