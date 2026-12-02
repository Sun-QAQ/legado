package io.legado.app.ui.book.agent

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPreset

/**
 * AI 预设编辑
 */
class AiPresetEditViewModel(app: Application) : BaseViewModel(app) {

    fun initData(personaId: Long, presetId: Long, success: (aiPreset: AiPreset) -> Unit) {
        if (presetId == 0L) return
        execute {
            appDb.aiPresetDao.get(personaId, presetId)
        }.onSuccess {
            it?.let(success)
        }
    }

    fun save(aiPreset: AiPreset, success: (() -> Unit)? = null) {
        execute {
            appDb.aiPresetDao.insert(aiPreset)
        }.onSuccess {
            success?.invoke()
        }
    }

}
