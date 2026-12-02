package io.legado.app.ui.book.agent

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPreset

class AiPresetManageViewModel(application: Application) : BaseViewModel(application) {
    fun resolveCurrent(personaId: Long, presets: List<AiPreset>): Long {
        val id = AgentPresetPreferences.currentId(context, personaId)
        return id.takeIf { presets.any { preset -> preset.id == id } } ?: 0L
    }

    fun select(preset: AiPreset) {
        AgentPresetPreferences.select(context, preset.personaId, preset.id)
    }

    fun delete(preset: AiPreset) {
        execute {
            appDb.aiPresetDao.delete(preset.personaId, preset.id)
        }.onSuccess {
            if (AgentPresetPreferences.currentId(context, preset.personaId) == preset.id) {
                AgentPresetPreferences.select(context, preset.personaId, 0L)
            }
        }
    }
}
