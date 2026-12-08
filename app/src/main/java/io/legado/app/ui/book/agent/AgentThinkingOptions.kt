package io.legado.app.ui.book.agent

import android.content.res.Resources
import io.legado.app.R
import io.legado.app.data.entities.AiModelThinking

/** 对话与问书共用的模型思考强度快捷选项及选中态判断。 */
internal object AgentThinkingOptions {
    val efforts = listOf("", "minimal", "low", "medium", "high", "xhigh", "max")

    fun options(config: AiModelThinking): List<AiModelThinking> =
        listOf(config.copy(mode = "disabled"), config.copy(mode = "default")) +
            efforts.drop(1).map { config.copy(mode = "enabled", effort = it) }

    fun selectedIndex(config: AiModelThinking): Int {
        val list = options(config)
        val index = list.indexOfFirst { isSelected(config, it) }
        return if (index >= 0) index else 1
    }

    fun isSelected(current: AiModelThinking, option: AiModelThinking): Boolean =
        // 旧配置中仅开启、未指定等级的情况，显示为默认，不改写已保存设置。
        if (current.mode == "enabled" && current.effort.isBlank()) {
            option.mode == "default"
        } else {
            option.mode == current.mode &&
                (option.mode != "enabled" || option.effort == current.effort)
        }

    fun label(resources: Resources, config: AiModelThinking): String = when (config.mode) {
        "disabled" -> resources.getStringArray(R.array.ai_thinking_modes)[2]
        "enabled" -> {
            val index = efforts.indexOf(config.effort)
            if (index > 0) resources.getStringArray(R.array.ai_thinking_efforts)[index]
            else resources.getString(R.string.ai_thinking_default_short)
        }
        else -> resources.getString(R.string.ai_thinking_default_short)
    }
}
