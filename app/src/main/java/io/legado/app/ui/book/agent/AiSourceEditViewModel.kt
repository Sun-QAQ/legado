package io.legado.app.ui.book.agent

import android.app.Application
import android.os.Bundle
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.utils.GSON

/**
 * AI 供应商编辑
 */
class AiSourceEditViewModel(app: Application) : BaseViewModel(app) {

    var id: Long? = null
    private var fetchedModelsJson: String? = null

    fun initData(arguments: Bundle?, success: (aiSource: AiSource) -> Unit) {
        execute {
            if (id == null) {
                val argumentId = arguments?.getLong("id")
                if (argumentId != null && argumentId != 0L) {
                    id = argumentId
                    return@execute appDb.aiSourceDao.get(argumentId)
                }
            }
            null
        }.onSuccess {
            it?.let(success)
        }
    }

    fun save(aiSource: AiSource, success: (() -> Unit)? = null) {
        id = aiSource.id
        val fetchedModels = fetchedModelsJson
        execute {
            appDb.runInTransaction {
                val current = appDb.aiSourceDao.get(aiSource.id)
                appDb.aiSourceDao.insert(if (current == null) aiSource else aiSource.copy(
                    models = fetchedModels ?: current.models,
                    modelThinking = current.modelThinking,
                    enabledModels = current.enabledModels
                ))
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun saveModelThinking(
        sourceId: Long,
        model: String,
        config: AiModelThinking,
        success: () -> Unit,
        error: (Throwable) -> Unit
    ) {
        executeLazy {
            appDb.runInTransaction {
                val source = appDb.aiSourceDao.get(sourceId) ?: throw IllegalStateException("供应商不存在")
                val configs = source.getModelThinkingMap().toMutableMap()
                configs[model] = config
                appDb.aiSourceDao.update(source.copy(
                    modelThinking = GSON.toJson(configs),
                    lastUpdateTime = System.currentTimeMillis()
                ))
            }
        }.onSuccess { success() }.onError { error(it) }.start()
    }

    /**
     * 获取 OpenAI 兼容的模型列表
     */
    fun fetchModels(
        aiSource: AiSource,
        success: (List<String>) -> Unit,
        error: (Throwable) -> Unit
    ) {
        execute {
            AiSourceHelper.fetchModels(aiSource)
        }.onSuccess {
            fetchedModelsJson = GSON.toJson(it)
            success.invoke(it)
        }.onError {
            error.invoke(it)
        }
    }

}
