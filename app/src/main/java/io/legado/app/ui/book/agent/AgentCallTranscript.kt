package io.legado.app.ui.book.agent

/** 单条通话字幕记录，区分发言角色与是否仍在实时更新中。 */
internal data class AgentCallCaptionItem(
    val id: Long,
    val role: Role,
    val text: String,
    val live: Boolean = false
) {
    enum class Role { USER, ASSISTANT }
}

/**
 * 维护一次语音通话的完整字幕历史：
 * - 用户流式识别时原地更新末尾草稿，识别完成后定稿；
 * - AI 同轮多句播报合并追加到同一条字幕气泡；
 * - 历史轮次全程保留，供用户在界面上下翻阅。
 */
internal class AgentCallTranscript {
    private val entries = mutableListOf<Entry>()
    private var nextId = 1L

    private data class Entry(
        val id: Long,
        val role: AgentCallCaptionItem.Role,
        val turnId: Long,
        var text: String,
        var live: Boolean
    ) {
        fun toItem() = AgentCallCaptionItem(id = id, role = role, text = text, live = live)
    }

    fun snapshot(): List<AgentCallCaptionItem> = entries.map(Entry::toItem)

    fun onUserSpeechStarted(): List<AgentCallCaptionItem> {
        settleAllAssistantEntries()
        return snapshot()
    }

    fun updateUserPartial(text: String): List<AgentCallCaptionItem> {
        val trimmed = text.trim()
        val last = entries.lastOrNull()
        if (trimmed.isEmpty()) {
            if (last != null && last.role == AgentCallCaptionItem.Role.USER && last.live) {
                entries.removeAt(entries.lastIndex)
            }
            return snapshot()
        }
        if (last != null && last.role == AgentCallCaptionItem.Role.USER && last.live) {
            last.text = trimmed
        } else {
            settleAllEntries()
            entries.add(Entry(nextId++, AgentCallCaptionItem.Role.USER, 0L, trimmed, live = true))
        }
        return snapshot()
    }

    fun commitUser(text: String): List<AgentCallCaptionItem> {
        val trimmed = text.trim()
        val last = entries.lastOrNull()
        if (trimmed.isEmpty()) {
            if (last != null && last.role == AgentCallCaptionItem.Role.USER && last.live) {
                entries.removeAt(entries.lastIndex)
            }
            return snapshot()
        }
        if (last != null && last.role == AgentCallCaptionItem.Role.USER && last.live) {
            last.text = trimmed
            last.live = false
        } else {
            settleAllEntries()
            entries.add(Entry(nextId++, AgentCallCaptionItem.Role.USER, 0L, trimmed, live = false))
        }
        return snapshot()
    }

    fun cancelUserDraft(): List<AgentCallCaptionItem> {
        val last = entries.lastOrNull()
        if (last != null && last.role == AgentCallCaptionItem.Role.USER && last.live) {
            entries.removeAt(entries.lastIndex)
        }
        return snapshot()
    }

    fun appendAssistantSentence(turnId: Long, sentence: String): List<AgentCallCaptionItem> {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty()) return snapshot()
        val last = entries.lastOrNull()
        if (last != null && last.role == AgentCallCaptionItem.Role.ASSISTANT && last.turnId == turnId) {
            last.text = joinSentence(last.text, trimmed)
            last.live = true
        } else {
            settleAllEntries()
            entries.add(Entry(nextId++, AgentCallCaptionItem.Role.ASSISTANT, turnId, trimmed, live = true))
        }
        return snapshot()
    }

    fun finishAssistant(turnId: Long): List<AgentCallCaptionItem> {
        for (entry in entries) {
            if (entry.role == AgentCallCaptionItem.Role.ASSISTANT && entry.turnId == turnId) {
                entry.live = false
            }
        }
        return snapshot()
    }

    private fun settleAllEntries() {
        for (entry in entries) entry.live = false
    }

    private fun settleAllAssistantEntries() {
        for (entry in entries) {
            if (entry.role == AgentCallCaptionItem.Role.ASSISTANT) entry.live = false
        }
    }

    companion object {
        internal fun joinSentence(existing: String, next: String): String {
            if (existing.isEmpty()) return next
            val prevChar = existing.last()
            val nextChar = next.first()
            val needSpace = prevChar.code < 128 && nextChar.code < 128 &&
                !prevChar.isWhitespace() && !nextChar.isWhitespace()
            return if (needSpace) "$existing $next" else "$existing$next"
        }
    }
}
