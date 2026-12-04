package io.legado.app.ui.book.agent

import androidx.recyclerview.widget.DiffUtil

internal enum class AgentMessagePayload { TEXT, VOICE }

/** 用稳定 ID 跟踪编辑、删除和流式更新，兼容没有 ID 的旧调用。 */
internal class AgentMessageDiff(
    private val oldItems: List<AgentMessage>,
    private val newItems: List<AgentMessage>
) : DiffUtil.Callback() {
    override fun getOldListSize() = oldItems.size
    override fun getNewListSize() = newItems.size

    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        val old = oldItems[oldItemPosition]
        val new = newItems[newItemPosition]
        return old.isUser == new.isUser && if (old.id != null && new.id != null) {
            old.id == new.id
        } else oldItemPosition == newItemPosition
    }

    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        val old = oldItems[oldItemPosition]
        val new = newItems[newItemPosition]
        return old == new || old.copy(steps = new.steps) == new
    }

    override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
        val old = oldItems[oldItemPosition]
        val new = newItems[newItemPosition]
        return when {
            old.isUser -> null
            old.copy(text = new.text, streaming = new.streaming, steps = new.steps, awaitingText = new.awaitingText) == new ->
                AgentMessagePayload.TEXT
            else -> null
        }
    }
}
