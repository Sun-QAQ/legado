package io.legado.app.ui.book.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolLoopTest {

    @Test
    fun `a plain reply ends the turn without calling a tool`() = runBlocking {
        val result = AgentToolLoop.run(
            maxRounds = 3,
            request = { round ->
                assertEquals(0, round)
                AgentChatTurn("assistant", "你好", reasoningContent = "reasoning")
            },
            execute = { _, _ -> error("unexpected tool") },
            record = { error("unexpected tool history") },
            invalidResponse = { IllegalStateException("invalid response") }
        )

        assertEquals("你好", result.text)
        assertEquals("reasoning", result.reasoningContent)
        assertFalse(result.reachedRoundLimit)
    }

    @Test
    fun `tool results are linked and ready before the next model request`() = runBlocking {
        val history = mutableListOf<AgentChatTurn>()
        val context = ChapterContext("book", "小说", "作者", emptyList(), false, "hash")
        val result = AgentToolLoop.run(
            maxRounds = 3,
            request = { round ->
                if (round == 0) {
                    toolReply("chapter", "read_book_content")
                } else {
                    assertEquals(1, round)
                    assertEquals(listOf("assistant", "tool"), history.map { it.role })
                    assertEquals(listOf("reply", "reply"), history.map { it.messageId })
                    assertEquals("chapter", history.last().toolCallId)
                    assertEquals(context, history.last().readingContext)
                    AgentChatTurn("assistant", "读完了")
                }
            },
            execute = { name, arguments ->
                assertEquals("read_book_content", name)
                assertEquals("{}", arguments)
                ExecutedAgentTool("章节正文", context)
            },
            record = { history.addAll(it) },
            invalidResponse = { IllegalStateException("invalid response") }
        )

        assertEquals("读完了", result.text)
        assertFalse(result.reachedRoundLimit)
    }

    @Test
    fun `the last tool round can return a saved result and does not request a fourth round`() = runBlocking {
        val rounds = mutableListOf<Int>()
        val result = AgentToolLoop.run(
            maxRounds = 3,
            request = { round ->
                rounds.add(round)
                toolReply("tool-$round", if (round == 2) AgentTools.CREATE_PERSONA else "search_books")
            },
            execute = { name, _ ->
                ExecutedAgentTool(if (name == AgentTools.CREATE_PERSONA) "已创建角色" else "搜索结果")
            },
            record = {},
            invalidResponse = { IllegalStateException("invalid response") }
        )

        assertEquals(listOf(0, 1, 2), rounds)
        assertEquals("已创建角色", result.text)
        assertTrue(result.reachedRoundLimit)
    }

    @Test
    fun `cancelling a tool round records only calls with results`() = runBlocking {
        val secondToolStarted = CompletableDeferred<Unit>()
        val history = mutableListOf<AgentChatTurn>()
        val job = launch {
            AgentToolLoop.run(
                maxRounds = 3,
                request = { round ->
                    assertEquals(0, round)
                    toolReply("first", "first_tool").also {
                        it.toolCalls!!.asJsonArray.add(toolCall("second", "second_tool"))
                    }
                },
                execute = { name, _ ->
                    if (name == "second_tool") {
                        secondToolStarted.complete(Unit)
                        awaitCancellation()
                    }
                    ExecutedAgentTool("first result")
                },
                record = { history.addAll(it) },
                invalidResponse = { IllegalStateException("invalid response") }
            )
        }
        withTimeout(5000) { secondToolStarted.await() }
        job.cancelAndJoin()

        val calls = history.first().toolCalls!!.asJsonArray
        assertEquals(1, calls.size())
        assertEquals("first", calls[0].asJsonObject.get("id").asString)
        assertEquals(listOf("first"), history.drop(1).map { it.toolCallId })
    }

    private fun toolReply(id: String, name: String) = AgentChatTurn(
        "assistant", "", messageId = "reply", toolCalls = JsonArray().apply { add(toolCall(id, name)) }
    )

    private fun toolCall(id: String, name: String) = JsonObject().apply {
        addProperty("id", id)
        add("function", JsonObject().apply {
            addProperty("name", name)
            addProperty("arguments", "{}")
        })
    }
}
