package io.legado.app.ui.book.agent

import androidx.annotation.Keep
import io.legado.app.data.entities.SearchBook

/**
 * 对话消息
 */
data class AgentMessage(
    val isUser: Boolean = false,
    val text: String = "",
    val books: List<SearchBook> = emptyList(),
    val steps: List<AgentStep> = emptyList(),
    val placeholder: Boolean = false,
    val canLoadMore: Boolean = false,
    val streaming: Boolean = false,
    val repositorySources: List<SourceRepositoryItem> = emptyList(),
    val generatedImages: List<AgentGeneratedImage> = emptyList(),
    val attachments: List<AgentAttachment> = emptyList(),
    val id: String? = null,
    @Transient val awaitingText: Boolean = false,
    val voice: AgentVoiceMessage? = null
)

@Keep
data class AgentVoiceMessage(
    val transcript: String,
    val durationMs: Long = 0L,
    val parts: Int = 0,
    val replyId: String? = null
)

internal val AgentMessage.voiceReplyId: String?
    get() = voice?.let { it.replyId ?: id }
