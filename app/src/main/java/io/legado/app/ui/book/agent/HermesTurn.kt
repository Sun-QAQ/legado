package io.legado.app.ui.book.agent

import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import java.io.IOException

internal data class HermesResult(val status: String, val text: String, val responseId: String? = null)

internal suspend fun HermesClient.awaitRun(
    runId: String,
    onEvent: (HermesEvent) -> Unit
): HermesResult {
    var cursor: Long? = null
    repeat(2) {
        val terminal = try {
            runEvents(runId, cursor).onEach { event ->
                val sequence = event.sequence
                if (sequence == null || cursor?.let { sequence > it } != false) {
                    if (sequence != null) cursor = sequence
                    onEvent(event)
                }
            }.firstOrNull { it.type.removePrefix("run.") in terminalStates && it.type.startsWith("run.") }
        } catch (_: IOException) {
            null
        }
        if (terminal != null) {
            return HermesResult(terminal.type.removePrefix("run."), terminal.data.string("output").orEmpty())
        }
        runStatus(runId).runResult()?.let { return it }
    }
    // Some versions only retain a limited event buffer. Status is authoritative after it expires.
    while (true) {
        delay(1500)
        runStatus(runId).runResult()?.let { return it }
    }
}

internal suspend fun HermesClient.awaitResponse(
    conversation: HermesConversation,
    turn: HermesPendingTurn,
    input: String,
    onId: suspend (String) -> Unit,
    onDelta: (String) -> Unit
): HermesResult {
    var responseId = turn.remoteId
    if (responseId == null) {
        val terminal = try {
            responseEvents(conversation, turn, input).onEach { event ->
                when (event.type) {
                    "response.created" -> event.data.getAsJsonObject("response")?.string("id")?.let {
                        responseId = it
                        onId(it)
                    }
                    "response.output_text.delta" -> event.data.string("delta")?.let(onDelta)
                }
            }.firstOrNull { it.type.startsWith("response.") && it.type.removePrefix("response.") in terminalStates }
        } catch (e: IOException) {
            if (responseId == null) throw e
            null
        }
        if (terminal != null) {
            val status = terminal.type.removePrefix("response.")
            val response = terminal.data.getAsJsonObject("response")
            return HermesResult(status, response?.responseText().orEmpty(), response?.string("id") ?: responseId)
        }
    }
    val id = responseId ?: throw IOException("Hermes 未返回响应 ID")
    val response = response(id)
    val status = response.string("status") ?: throw IOException("Hermes 未返回响应状态")
    if (status !in terminalStates) throw IOException("Hermes 响应尚未完成")
    return HermesResult(status, response.responseText(), id)
}

private fun JsonObject.runResult(): HermesResult? {
    val status = string("status")
    if (status == "unknown") throw IOException("Hermes 无法确认任务结果，请检查服务器上的会话")
    return status?.takeIf { it in terminalStates }?.let {
        HermesResult(it, string("output").orEmpty())
    }
}

private val terminalStates = setOf("completed", "failed", "cancelled", "interrupted", "incomplete")
