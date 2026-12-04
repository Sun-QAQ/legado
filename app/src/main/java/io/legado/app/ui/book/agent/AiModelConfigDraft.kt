package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.GSON

internal class AiModelConfigDraft(private val source: AiSource) {
    private var catalog = source.getModelList()
    private var refreshed = false
    private var explicitSelection = source.enabledModels != null
    private val checked = source.getConversationModels().toMutableSet()
    private val retained = linkedSetOf(source.model).apply {
        if (explicitSelection) addAll(checked)
    }
    private val thinkingChanges = mutableMapOf<String, AiModelThinking>()

    val models: List<String> get() = (listOf(source.model) + catalog + retained)
        .filter { it.isNotBlank() }.distinct()

    fun isChecked(model: String): Boolean = model in checked

    fun setChecked(model: String, enabled: Boolean) {
        explicitSelection = true
        if (enabled) checked.add(model) else checked.remove(model)
    }

    fun setAllChecked(enabled: Boolean) {
        explicitSelection = true
        checked.clear()
        if (enabled) checked.addAll(models)
    }

    fun replaceCatalog(models: List<String>) {
        if (explicitSelection) retained.addAll(checked)
        catalog = models.filter { it.isNotBlank() }.distinct()
        refreshed = true
        if (!explicitSelection) {
            checked.clear()
            checked.addAll(this.models)
        }
    }

    fun thinking(model: String): AiModelThinking = thinkingChanges[model] ?: source.getModelThinking(model)

    fun setThinking(model: String, config: AiModelThinking) {
        thinkingChanges[model] = config
    }

    fun applyTo(latest: AiSource): AiSource = latest.copy(
        models = if (refreshed) GSON.toJson(catalog) else latest.models,
        enabledModels = GSON.toJson(models.filter(::isChecked)),
        modelThinking = if (thinkingChanges.isEmpty()) latest.modelThinking else {
            GSON.toJson(latest.getModelThinkingMap() + thinkingChanges)
        },
        lastUpdateTime = System.currentTimeMillis()
    )
}
