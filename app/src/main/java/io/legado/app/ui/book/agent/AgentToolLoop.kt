package io.legado.app.ui.book.agent

import com.google.gson.JsonArray
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ExecutedAgentTool(val text: String, val readingContext: ChapterContext? = null)

internal object AgentToolLoop {
    data class Result(
        val text: String,
        val reasoningContent: String? = null,
        val reachedRoundLimit: Boolean = false
    )

    suspend fun run(
        maxRounds: Int,
        request: suspend (round: Int) -> AgentChatTurn,
        execute: suspend (name: String, arguments: String) -> ExecutedAgentTool,
        record: (List<AgentChatTurn>) -> Unit,
        invalidResponse: () -> Exception
    ): Result {
        var finalText = ""
        repeat(maxRounds) { round ->
            currentCoroutineContext().ensureActive()
            val reply = request(round)
            currentCoroutineContext().ensureActive()
            if (reply.content.isNotBlank()) finalText = reply.content
            val calls = reply.toolCalls?.asJsonArray
            if (calls == null || calls.size() == 0) return Result(finalText, reply.reasoningContent)

            val completedCalls = JsonArray()
            val toolResults = mutableListOf<AgentChatTurn>()
            try {
                for (call in calls) {
                    currentCoroutineContext().ensureActive()
                    val obj = call.takeIf { it.isJsonObject }?.asJsonObject ?: throw invalidResponse()
                    val function = obj.get("function")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: throw invalidResponse()
                    val id = obj.get("id")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val name = function.get("name")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val arguments = function.get("arguments")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val result = execute(name, arguments)
                    when (name) {
                        "create_book_source", "edit_book_source", AgentTools.CREATE_PERSONA -> finalText = result.text
                    }
                    completedCalls.add(call)
                    toolResults.add(AgentChatTurn(
                        "tool", result.text, toolCallId = id,
                        readingContext = result.readingContext, messageId = reply.messageId
                    ))
                }
            } finally {
                // Keep returned tool results even if a later call in this round is interrupted.
                if (toolResults.isNotEmpty()) {
                    record(listOf(reply.copy(toolCalls = completedCalls)) + toolResults)
                }
            }
            currentCoroutineContext().ensureActive()
        }
        return Result(finalText, reachedRoundLimit = true)
    }
}
