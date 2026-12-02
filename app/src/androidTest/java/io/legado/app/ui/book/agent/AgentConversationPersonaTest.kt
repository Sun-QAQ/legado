package io.legado.app.ui.book.agent

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.api.controller.AiChatController
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiConversation
import io.legado.app.data.entities.AiPersona
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgentConversationPersonaTest {

    @Test
    fun sharedHistoryKeepsItsPersonaUntilANewConversationIsStarted() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val webKey = "webAiConversationId"
        val previousWebId = prefs.getString(webKey, null)
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val previousSupplier = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val now = System.currentTimeMillis()
        val original = AiPersona(now, "First test persona", "Current prompt")
        val other = AiPersona(now + 1, "Second test persona", "Other prompt")
        val id = UUID.randomUUID().toString()
        val history = AiConversation(
            id, "Persona test", AgentConversationCodec.encodeMessages(listOf(AgentMessage(true, "Hello"))),
            "[]", 0, original.id, original.name, "Stored prompt", now, now
        )
        val controller = AiChatController()
        val store = ViewModelStore()
        try {
            appDb.aiPersonaDao.insert(original, other)
            appDb.aiConversationDao.insert(history)
            prefs.edit().putString(webKey, id).putLong(PreferKey.aiPersonaId, other.id).apply()

            val restored = controller.state()
            assertTrue(restored.isSuccess)
            assertEquals(original.id.toString(), (restored.data as Map<*, *>)["personaId"])

            withContext(Dispatchers.Main) {
                val agent = AgentViewModel(
                    context.applicationContext as Application, webKey, restoreLatestConversation = false
                ).also { store.put("persona-test", it) }
                agent.startConversationHistory()?.join()
                prefs.edit().putLong(PreferKey.aiPersonaId, other.id).apply()
                agent.restorePersona(listOf(original, other))
                assertEquals(original.id, agent.currentPersonaId.value)
                agent.restorePersona(listOf(other))
                assertEquals(original.id, agent.currentPersonaId.value)
            }

            val denied = controller.action("""{"action":"persona","id":"${other.id}"}""")
            assertFalse(denied.isSuccess)
            assertEquals(context.getString(R.string.agent_persona_requires_new_chat), denied.errorMsg)
            assertFalse(controller.action("""{"action":"persona","id":"0"}""").isSuccess)

            assertTrue(controller.action("""{"action":"new"}""").isSuccess)
            val selected = controller.action("""{"action":"persona","id":"${other.id}"}""")
            assertTrue(selected.isSuccess)
            assertEquals(other.id.toString(), (selected.data as Map<*, *>)["personaId"])
            assertEquals(original.id, appDb.aiConversationDao.summary(id)?.personaId)
        } finally {
            withContext(Dispatchers.Main) {
                controller.close()
                store.clear()
            }
            appDb.aiConversationDao.delete(id)
            appDb.aiPersonaDao.delete(original.id)
            appDb.aiPersonaDao.delete(other.id)
            prefs.edit().putString(webKey, previousWebId).putLong(PreferKey.aiPersonaId, previousPersona)
                .putLong(PreferKey.aiSupplierId, previousSupplier).apply()
        }
    }
}
