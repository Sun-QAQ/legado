package io.legado.app.ui.book.agent

import com.google.gson.JsonElement
import com.google.gson.reflect.TypeToken
import io.legado.app.data.entities.AiConversationPreview
import io.legado.app.data.entities.AiConversationPreview.Kind
import io.legado.app.utils.GSON

data class AgentChatTurn(
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val toolCalls: JsonElement? = null,
    val reasoningContent: String? = null,
    val attachments: List<AgentAttachment>? = null,
    val readingContext: ChapterContext? = null,
    val internalPrompt: Boolean? = null,
    val messageId: String? = null
)

internal object AgentConversationCodec {
    const val MAX_CUSTOM_TITLE_LENGTH = 80

    private val messageListType = object : TypeToken<List<AgentMessage>>() {}.type
    private val turnListType = object : TypeToken<List<AgentChatTurn>>() {}.type

    fun encodeMessages(messages: List<AgentMessage>): String = GSON.toJson(messages)

    fun decodeMessages(json: String): List<AgentMessage> = runCatching {
        GSON.fromJson<List<AgentMessage>>(json, messageListType).orEmpty().map {
            it.copy(
                text = it.text.orEmpty(),
                books = it.books.orEmpty(),
                steps = it.steps.orEmpty(),
                repositorySources = it.repositorySources.orEmpty(),
                generatedImages = it.generatedImages.orEmpty(),
                attachments = it.attachments.orEmpty(),
                voice = it.voice?.let { voice -> voice.copy(transcript = voice.transcript.orEmpty()) }
            )
        }
    }.getOrDefault(emptyList())

    fun encodeTurns(turns: List<AgentChatTurn>): String = GSON.toJson(turns)

    fun decodeTurns(json: String): List<AgentChatTurn> = runCatching {
        GSON.fromJson<List<AgentChatTurn>>(json, turnListType).orEmpty()
    }.getOrDefault(emptyList())

    fun preview(messages: List<AgentMessage>): AiConversationPreview? =
        messages.asReversed().firstNotNullOfOrNull { message ->
            if (message.placeholder || message.streaming) return@firstNotNullOfOrNull null
            if (message.voice != null) return@firstNotNullOfOrNull AiConversationPreview(Kind.VOICE)
            val text = previewWhitespace.replace(message.text.orEmpty(), " ").trim()
            val kind = when {
                text.isNotEmpty() -> Kind.TEXT
                message.generatedImages.orEmpty().isNotEmpty() ||
                    message.attachments.orEmpty().any { it.mimeType.orEmpty().startsWith("image/") } -> Kind.IMAGE
                message.attachments.orEmpty().isNotEmpty() -> Kind.ATTACHMENT
                message.books.orEmpty().isNotEmpty() -> Kind.BOOKS
                message.repositorySources.orEmpty().isNotEmpty() -> Kind.SOURCES
                else -> return@firstNotNullOfOrNull null
            }
            val snippet = text.takeIf { it.isNotEmpty() }?.let {
                val length = it.codePointCount(0, it.length).coerceAtMost(MAX_PREVIEW_LENGTH)
                it.substring(0, it.offsetByCodePoints(0, length))
            }
            AiConversationPreview(kind, snippet)
        }

    fun titleFrom(text: String, fallback: String): String {
        val normalized = text.trim().replace(Regex("\\s+"), " ")
        return normalized.ifBlank { fallback }.take(MAX_TITLE_LENGTH)
    }

    fun customTitle(text: String): String? = text.trim().replace(Regex("\\s+"), " ")
        .takeIf { it.isNotBlank() && it.length <= MAX_CUSTOM_TITLE_LENGTH }

    private const val MAX_TITLE_LENGTH = 40
    private const val MAX_PREVIEW_LENGTH = 160
    private val previewWhitespace = Regex("[\\s\\p{Z}]+")
}
