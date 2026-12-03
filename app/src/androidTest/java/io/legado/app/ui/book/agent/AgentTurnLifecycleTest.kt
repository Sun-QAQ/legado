package io.legado.app.ui.book.agent

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.SequenceInputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AgentTurnLifecycleTest {

    @Test
    fun stopBeforeContentAndSwitchDuringStreamingFinalizeOnlyTheOldReply() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val historyKey = "agent-turn-test-${UUID.randomUUID()}"
        val personaId = System.currentTimeMillis()
        val server = TurnServer()
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val supplier = AiSource(name = "合成供应商", model = "fixture", baseUrl = "http://127.0.0.1:${server.listeningPort}")
        val store = ViewModelStore()
        val agent = AgentViewModel(context.applicationContext as Application, historyKey, false)
        store.put("turn-test", agent)
        val conversationIds = mutableSetOf<String>()

        try {
            appDb.aiSourceDao.insert(supplier)
            withContext(Dispatchers.Main) {
                agent.startConversationHistory()?.join()
                agent.selectPersona(personaId, "合成角色", "合成角色提示词")
                agent.selectModel(supplier, supplier.model)
                agent.send("停止前无正文")
            }
            assertTrue(server.firstRequest.await(5, TimeUnit.SECONDS))
            assertTrue(agent.messages.value.last().awaitingText)
            val stoppedId = agent.messages.value.last().id
            conversationIds.add(checkNotNull(agent.currentConversationId.value))
            withContext(Dispatchers.Main) { agent.cancel() }
            withTimeout(5000) { agent.waiting.first { !it } }
            assertEquals(stoppedId, agent.messages.value.last().id)
            assertEquals(context.getString(R.string.agent_interrupted), agent.messages.value.last().text)
            assertFalse(agent.messages.value.last().awaitingText)
            server.releaseFirst.countDown()

            withContext(Dispatchers.Main) { agent.send("停止前有正文") }
            withTimeout(5000) { agent.streamingText.first { it == "partial reply" } }
            withTimeout(5000) { agent.messages.first { !it.last().awaitingText } }
            val streamingId = agent.messages.value.last().id
            val previousConversation = checkNotNull(agent.currentConversationId.value)
            withContext(Dispatchers.Main) { withTimeout(5000) { agent.newConversation().join() } }
            assertTrue(agent.messages.value.isEmpty())

            withContext(Dispatchers.Main) { agent.send("新会话") }
            conversationIds.add(checkNotNull(agent.currentConversationId.value))
            server.releaseSecond.countDown()
            assertTrue(server.followupRequest.await(5, TimeUnit.SECONDS))
            assertEquals("checking", agent.messages.value.last().text)
            assertTrue(agent.messages.value.last().awaitingText)
            server.releaseFollowup.countDown()
            withTimeout(5000) { agent.waiting.first { !it } }
            assertEquals(listOf("新会话", "new reply"), agent.messages.value.map { it.text })
            assertFalse(agent.messages.value.any { it.streaming })
            assertFalse(agent.messages.value.last().awaitingText)

            val stored = checkNotNull(appDb.aiConversationDao.get(previousConversation))
            val previousMessages = AgentConversationCodec.decodeMessages(stored.messagesJson)
            assertEquals(4, previousMessages.size)
            assertEquals(stoppedId, previousMessages[1].id)
            assertEquals(streamingId, previousMessages.last().id)
            assertEquals("partial reply", previousMessages.last().text)
            assertEquals(AgentStepState.FAILED, previousMessages.last().steps.single().state)
            assertFalse(previousMessages.any { it.streaming })
        } finally {
            server.releaseFirst.countDown()
            server.releaseSecond.countDown()
            server.releaseFollowup.countDown()
            agent.currentConversationId.value?.let(conversationIds::add)
            withContext(Dispatchers.Main) { store.clear() }
            server.stop()
            conversationIds.forEach { appDb.aiConversationDao.delete(it) }
            appDb.aiSourceDao.delete(supplier)
            prefs.edit().putLong(PreferKey.aiPersonaId, previousPersona)
                .remove(historyKey).remove("${PreferKey.aiPersonaModel}.$personaId").apply()
        }
    }

    private class TurnServer : NanoHTTPD("127.0.0.1", 0) {
        private val requests = AtomicInteger()
        val firstRequest = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val followupRequest = CountDownLatch(1)
        val releaseFollowup = CountDownLatch(1)

        // NanoHTTPD's gzip stream buffers short chunks until the response ends.
        override fun useGzipWhenAccepted(response: Response) = false

        override fun serve(session: IHTTPSession): Response {
            session.parseBody(mutableMapOf())
            return when (requests.incrementAndGet()) {
                1 -> {
                    firstRequest.countDown()
                    releaseFirst.await(15, TimeUnit.SECONDS)
                    newFixedLengthResponse(Response.Status.OK, "text/event-stream", delta("old reply") + DONE)
                }
                2 -> {
                    val partial = ByteArrayInputStream((delta("partial") + delta(" ") + delta("reply")).toByteArray())
                    val late = object : ByteArrayInputStream((delta(" late") + DONE).toByteArray()) {
                        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                            releaseSecond.await(15, TimeUnit.SECONDS)
                            return super.read(bytes, offset, length)
                        }
                    }
                    newChunkedResponse(Response.Status.OK, "text/event-stream", SequenceInputStream(partial, late))
                }
                3 -> newFixedLengthResponse(Response.Status.OK, "text/event-stream", delta("checking") + TOOL_CALL + DONE)
                else -> {
                    followupRequest.countDown()
                    releaseFollowup.await(15, TimeUnit.SECONDS)
                    newFixedLengthResponse(Response.Status.OK, "text/event-stream", delta("new reply") + DONE)
                }
            }
        }

        private fun delta(text: String) = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\n"

        private companion object {
            const val DONE = "data: [DONE]\n\n"
            const val TOOL_CALL = """data: {"choices":[{"delta":{"tool_calls":[{"id":"fixture","function":{"name":"fixture_tool","arguments":"{}"}}]}}]}""" + "\n\n"
        }
    }
}
