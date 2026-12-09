package io.legado.app.ui.book.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * 首轮对话完成后自动生成简洁对话标题的请求构造与结果清洗工具。
 */
internal object AgentConversationTitleGenerator {
    const val MAX_GENERATED_TITLE_LENGTH = 24
    private const val MIN_GENERATED_TITLE_LENGTH = 2
    private const val MAX_USER_CONTEXT_LENGTH = 300
    private const val MAX_ASSISTANT_CONTEXT_LENGTH = 400

    private val thinkBlockRegex = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val prefixRegex = Regex("^(?:对话标题|标题|title)\\s*[:：\\-—]\\s*", RegexOption.IGNORE_CASE)
    private val whitespaceRegex = Regex("[\\s\\p{Z}]+")
    private val leadingDecorations = setOf('"', '\'', '`', '“', '”', '‘', '’', '「', '」', '『', '』', '#', '*', '-', '•')
    private val trailingDecorations = setOf(
        '"', '\'', '`', '“', '”', '‘', '’', '「', '」', '『', '』',
        '。', '.', '！', '!', '？', '?', '，', ',', '；', ';', '：', ':'
    )

    private const val SYSTEM_PROMPT =
        "请根据用户和助手的首轮对话生成一个简洁准确的标题（中文对话用中文，英文对话用英文）。" +
            "要求：不超过18个字，不要包含引号、前缀（如“标题：”）或句末标点，只输出标题本身。"

    /** 仅在首轮用户与助手完成一问一答且存在有效文本时触发自动命名。 */
    fun shouldGenerate(messages: List<AgentMessage>): Boolean {
        val settled = messages.filterNot { it.placeholder || it.streaming }
        val userMessages = settled.filter { it.isUser }
        val assistantMessages = settled.filterNot { it.isUser }
        if (userMessages.size != 1 || assistantMessages.size != 1) return false
        val userText = userMessages.first().text.trim()
        val assistantText = assistantMessages.first().text.trim()
        return userText.isNotEmpty() || assistantText.isNotEmpty()
    }

    fun buildRequest(model: String, userMessage: String, assistantReply: String): JsonObject {
        val userSnippet = userMessage.trim().take(MAX_USER_CONTEXT_LENGTH)
        val assistantSnippet = assistantReply.trim().take(MAX_ASSISTANT_CONTEXT_LENGTH)
        val messages = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", SYSTEM_PROMPT)
            })
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", "用户：$userSnippet\n助手：$assistantSnippet")
            })
        }
        return JsonObject().apply {
            addProperty("model", model)
            addProperty("temperature", 0.3)
            addProperty("max_tokens", 48)
            add("messages", messages)
        }
    }

    /** 清洗模型输出：移除思考标签、常见前缀、引号、句末标点并限制长度。 */
    fun sanitize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val withoutThink = thinkBlockRegex.replace(raw, "").trim()
        val firstLine = withoutThink
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null
        var cleaned = prefixRegex.replace(firstLine, "").trim()
        cleaned = whitespaceRegex.replace(cleaned, " ")
        cleaned = cleaned.trimStart { it in leadingDecorations || it.isWhitespace() }
        cleaned = cleaned.trimEnd { it in trailingDecorations || it.isWhitespace() }
        cleaned = cleaned.trimStart { it in leadingDecorations || it.isWhitespace() }
        if (cleaned.length < MIN_GENERATED_TITLE_LENGTH) return null
        return cleaned.take(MAX_GENERATED_TITLE_LENGTH)
    }
}
