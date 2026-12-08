package io.legado.app.ui.book.agent

import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class AgentCallReplyTest {
    @Test
    fun `short Chinese answer can start playing after the first sentence`() {
        assertEquals(listOf("先看短篇。", "通勤时可以读完。"),
            AgentCallReply.sentences("先看短篇。通勤时可以读完。", fish = false))
    }

    @Test
    fun `code blocks and urls stay out of synthesized segments`() {
        assertEquals(listOf("Try this.", "Then continue."),
            AgentCallReply.sentences("Try this.\n\n```kt\nprintln(1)\n```\n\nThen continue. https://example.org", fish = false))
    }

    @Test
    fun `interrupting playback keeps only sentences that finished`() = runBlocking {
        val secondStarted = CompletableDeferred<Unit>()
        val reply = AgentCallReply(AiTtsSource(), play = { _, caption ->
            if (caption == "第二句。") {
                secondStarted.complete(Unit)
                awaitCancellation()
            }
        }, onFailure = { error("Unexpected compound playback failure") }, synthesize = { byteArrayOf(1) })

        val playback = launch { reply.speak("第一句。第二句。第三句。") }
        withTimeout(2_000) { secondStarted.await() }
        playback.cancelAndJoin()

        assertEquals("第一句。", reply.heard)
    }

    @Test
    fun `synthesis failure preserves the words already played`() = runBlocking {
        val failures = mutableListOf<Int>()
        val reply = AgentCallReply(AiTtsSource(), play = { _, _ -> }, onFailure = { failures.add(it) },
            synthesize = {
                if (it == "第二句。") throw IOException("synthetic failure") else byteArrayOf(1)
            })

        assertFalse(reply.speak("第一句。第二句。"))
        assertEquals("第一句。", reply.heard)
        assertEquals(listOf(R.string.agent_call_playback_failed), failures)
    }
}
