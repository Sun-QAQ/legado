package io.legado.app.ui.book.agent

import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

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

    @Test
    fun `streaming plays first sentence before generation completes`() = runBlocking {
        val firstPlayed = CompletableDeferred<String>()
        val reply = AgentCallReply(
            AiTtsSource(),
            play = { _, caption ->
                if (!firstPlayed.isCompleted) firstPlayed.complete(caption)
            },
            onFailure = { error("Unexpected failure") },
            synthesize = { byteArrayOf(1) }
        )

        supervisorScope {
            reply.startStreaming(this)
            reply.appendDelta("你好，我现在马上")
            reply.appendDelta("回复你。")
            val playedBeforeFinish = withTimeout(2_000) { firstPlayed.await() }
            assertEquals("你好，我现在马上回复你。", playedBeforeFinish)

            reply.appendDelta("后面还有一句。")
            assertTrue(reply.finishStreaming())
        }
        assertEquals("你好，我现在马上回复你。\n后面还有一句。", reply.heard)
    }

    @Test
    fun `streaming cuts long opening clause early and skips fenced code blocks`() {
        val splitter = AgentCallReply.StreamSplitter(fish = false)
        assertEquals(emptyList<String>(), splitter.append("我已经帮你查好了"))
        assertEquals(listOf("我已经帮你查好了，"), splitter.append("，接下来"))
        assertEquals(listOf("接下来直接看结论。"), splitter.append("直接看结论。\n`"))
        assertEquals(emptyList<String>(), splitter.append("``kt\nval x = 1\n``"))
        assertEquals(listOf("讲完了。"), splitter.append("`\n讲完了。"))
        assertEquals(emptyList<String>(), splitter.flush())
    }

    @Test
    fun `streaming prefetches next two sentences while playing first`() = runBlocking {
        val releaseFirstPlay = CompletableDeferred<Unit>()
        val thirdSynthesizing = CompletableDeferred<Unit>()
        val synthesized = Collections.synchronizedList(mutableListOf<String>())
        val reply = AgentCallReply(
            AiTtsSource(),
            play = { _, caption ->
                if (caption == "第一句。") releaseFirstPlay.await()
            },
            onFailure = { error("Unexpected failure") },
            synthesize = { sentence ->
                synthesized.add(sentence)
                if (sentence == "第三句。") thirdSynthesizing.complete(Unit)
                byteArrayOf(1)
            }
        )

        supervisorScope {
            reply.startStreaming(this)
            reply.appendDelta("第一句。第二句。第三句。")
            withTimeout(2_000) { thirdSynthesizing.await() }
            assertEquals(listOf("第一句。", "第二句。", "第三句。"), synthesized.toList())
            releaseFirstPlay.complete(Unit)
            assertTrue(reply.finishStreaming())
        }
    }

    @Test
    fun `streaming falls back to full markdown when no deltas arrived`() = runBlocking {
        val played = mutableListOf<String>()
        val reply = AgentCallReply(
            AiTtsSource(),
            play = { _, caption -> played.add(caption) },
            onFailure = { error("Unexpected failure") },
            synthesize = { byteArrayOf(1) }
        )

        supervisorScope {
            reply.startStreaming(this)
            assertTrue(reply.finishStreaming("非流式回退。"))
        }
        assertEquals(listOf("非流式回退。"), played)
    }
}
