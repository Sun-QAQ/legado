package io.legado.app.ui.book.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.AiChatController
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiConversation
import io.legado.app.data.entities.AiPersona
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.GSON
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AgentPersonaModelRequestTest {
    @Test
    fun restoredConversationsSendRequestsWithTheirPersonasModels() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val webKey = "webAiConversationId"
        val previousHistory = prefs.getString(webKey, null)
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val previousSupplier = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val now = System.currentTimeMillis() + 120000
        val first = AiPersona(now, "模型测试甲", "合成测试甲")
        val second = AiPersona(now + 1, "模型测试乙", "合成测试乙")
        val server = ModelServer()
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val url = "http://127.0.0.1:${server.listeningPort}"
        val supplier = AiSource(now, "共享供应商", url, model = "model-default",
            models = GSON.toJson(listOf("model-a", "model-b")))
        val otherSupplier = AiSource(now + 1, "备用供应商", url, model = "model-other")
        val firstHistory = conversation(first, otherSupplier.id, now)
        val secondHistory = conversation(second, supplier.id, now + 1)
        val controller = AiChatController()

        fun ReturnData.state(): Map<*, *> {
            assertTrue(errorMsg, isSuccess)
            return data as Map<*, *>
        }
        suspend fun sendAndCheckModel(expected: String) {
            controller.action("""{"action":"send","text":"合成模型验证"}""").state()
            assertEquals(expected, server.models.poll(5, TimeUnit.SECONDS))
            withTimeout(5000) {
                while (controller.state().state()["waiting"] == true) delay(20)
            }
        }

        try {
            appDb.aiPersonaDao.insert(first, second)
            appDb.aiSourceDao.insert(supplier, otherSupplier)
            appDb.aiConversationDao.insert(firstHistory)
            appDb.aiConversationDao.insert(secondHistory)
            prefs.edit().putString(webKey, firstHistory.id).putLong(PreferKey.aiSupplierId, supplier.id).apply()
            AgentModelPreferences.select(context, first.id, supplier.id, "model-a")

            val restored = controller.state().state()
            assertEquals(first.id.toString(), restored["personaId"])
            assertEquals(supplier.id.toString(), restored["supplierId"])
            assertEquals("model-a", restored["model"])
            sendAndCheckModel("model-a")

            val opened = controller.action("""{"action":"open","id":"${secondHistory.id}"}""").state()
            assertEquals("model-default", opened["model"])
            val choice = controller.action("""{"action":"supplier","id":"${supplier.id}","model":"model-b"}""").state()
            assertEquals("model-b", choice["model"])
            sendAndCheckModel("model-b")
            assertEquals("model-default", appDb.aiSourceDao.get(supplier.id)?.model)
            assertEquals(supplier.id, prefs.getLong(PreferKey.aiSupplierId, 0L))

            val reopened = controller.action("""{"action":"open","id":"${firstHistory.id}"}""").state()
            assertEquals("model-a", reopened["model"])
            assertEquals("model-a", controller.action("""{"action":"new"}""").state()["model"])
        } finally {
            withContext(Dispatchers.Main) { controller.close() }
            listOf(firstHistory, secondHistory).forEach { appDb.aiConversationDao.delete(it.id) }
            appDb.aiPersonaDao.delete(first.id)
            appDb.aiPersonaDao.delete(second.id)
            appDb.aiSourceDao.delete(supplier, otherSupplier)
            prefs.edit().putString(webKey, previousHistory)
                .putLong(PreferKey.aiPersonaId, previousPersona).putLong(PreferKey.aiSupplierId, previousSupplier)
                .remove("${PreferKey.aiPersonaModel}.${first.id}").remove("${PreferKey.aiPersonaModel}.${second.id}")
                .apply()
            server.stop()
        }
    }

    private fun conversation(persona: AiPersona, supplierId: Long, time: Long) = AiConversation(
        UUID.randomUUID().toString(), "模型验证",
        AgentConversationCodec.encodeMessages(listOf(AgentMessage(true, "合成旧消息"))),
        "[]", supplierId, persona.id, persona.name, persona.prompt, time, time
    )

    private class ModelServer : NanoHTTPD("127.0.0.1", 0) {
        val models = LinkedBlockingQueue<String>()

        override fun serve(session: IHTTPSession): Response {
            val files = hashMapOf<String, String>()
            session.parseBody(files)
            models.add(JsonParser.parseString(files.getValue("postData")).asJsonObject.get("model").asString)
            val chunk = """{"choices":[{"delta":{"content":"合成模型回复"}}]}"""
            return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: $chunk\n\ndata: [DONE]\n\n")
        }
    }
}
