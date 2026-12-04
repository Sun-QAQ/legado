package io.legado.app.ui.book.agent

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.android.material.bottomnavigation.BottomNavigationView
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPersona
import io.legado.app.data.entities.AiSource
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AgentVoiceReplyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aiMenuCanChooseFishPresetAndSaveAProfile() = runBlocking {
        val prefs = context.defaultSharedPreferences
        val previousTts = prefs.getString("aiTtsSourceId", null)
        val previousShowAi = prefs.getBoolean(PreferKey.showAi, true)
        val profileName = "Fish TTS menu test"
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.findViewById<BottomNavigationView>(R.id.bottom_navigation_view).selectedItemId = R.id.menu_ai
                }
                onView(withId(R.id.contact_search)).check(matches(isDisplayed()))
                scenario.onActivity {
                    val contacts = it.supportFragmentManager.fragments.filterIsInstance<AgentFragment>().single()
                    assertTrue(requireNotNull(contacts.supportToolbar).showOverflowMenu())
                }
                onView(withText(context.getString(R.string.ai_tts_config))).inRoot(isPlatformPopup()).perform(click())
                onView(withText(context.getString(R.string.add))).perform(click())
                onView(withText(context.getString(R.string.ai_tts_custom))).check(matches(isDisplayed()))
                onView(withText(context.getString(R.string.ai_tts_fish))).perform(click())
                onView(withId(R.id.tts_name)).perform(replaceText(profileName), closeSoftKeyboard())
                onView(withId(R.id.tts_key)).perform(replaceText("mock-key"), closeSoftKeyboard())
                onView(withText(context.getString(R.string.action_save))).perform(click())
                withTimeout(5000) {
                    while (appDb.aiTtsSourceDao.all().none { it.name == profileName }) delay(25)
                }
                val source = appDb.aiTtsSourceDao.all().single { it.name == profileName }
                assertTrue(source.isFish)
                assertEquals("s3-pro", source.model)
                val label = context.getString(R.string.ai_tts_source_label, profileName, context.getString(R.string.ai_tts_fish))
                onView(withText(label)).perform(click())
                assertEquals(source, AiTtsPreferences.active(context))
            }
        } finally {
            appDb.aiTtsSourceDao.all().filter { it.name == profileName }.forEach { appDb.aiTtsSourceDao.delete(it) }
            prefs.edit().putString("aiTtsSourceId", previousTts).putBoolean(PreferKey.showAi, previousShowAi).apply()
        }
    }

    @Test
    fun customProviderPlaysFinalReplyFromChatAndCanBeTurnedOff() = runBlocking {
        val prefs = context.defaultSharedPreferences
        val previousTts = prefs.getString("aiTtsSourceId", null)
        val previousShowAi = prefs.getBoolean(PreferKey.showAi, true)
        val server = VoiceServer()
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val origin = "http://127.0.0.1:" + server.listeningPort
        val persona = AiPersona(name = "TTS contact test", prompt = "Synthetic test")
        val key = AgentContactKey(persona.id)
        val supplier = AiSource(name = "TTS model test", baseUrl = origin, model = "mock-tts-chat")
        val source = AiTtsSource(name = "TTS API test", type = AiTtsSource.TYPE_CUSTOM, url = origin + "/tts")
        val fish = AiTtsSource(name = "Fish prompt test", apiKey = "mock-key")
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            appDb.aiSourceDao.insert(supplier)
            appDb.aiPersonaDao.insert(persona)
            appDb.aiTtsSourceDao.save(source)
            AiTtsPreferences.select(context, source)
            AgentModelPreferences.select(context, persona.id, supplier.id, supplier.model)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var agent: AgentViewModel
                scenario.onActivity {
                    it.openAgentChat(AgentContact(key, persona.name))
                    val chat = requireNotNull(it.supportFragmentManager.findFragmentByTag(key.tag))
                    agent = ViewModelProvider(chat)[AgentViewModel::class.java]
                }
                withTimeout(5000) {
                    while (!agent.contactReady.value) delay(25)
                }
                onView(withId(R.id.agent_chat_options)).perform(click())
                onView(withText(context.getString(R.string.ai_voice_reply))).perform(click())
                withTimeout(5000) {
                    while (!agent.voiceRepliesEnabled) delay(25)
                }
                scenario.onActivity { agent.send("first question") }
                assertEquals("模拟语音回复。", server.spoken.poll(10, TimeUnit.SECONDS))
                withTimeout(5000) {
                    while (agent.waiting.value) delay(25)
                }
                assertTrue(agent.messages.value.last().text.startsWith("**模拟语音回复。**"))
                assertFalse(server.chatRequests.poll(3, TimeUnit.SECONDS).toString().contains("[whisper]"))

                onView(withId(R.id.agent_chat_options)).perform(click())
                onView(withText(context.getString(R.string.ai_voice_reply))).perform(click())
                scenario.onActivity {
                    assertFalse(agent.voiceRepliesEnabled)
                    agent.send("second question")
                }
                checkNotNull(server.chatRequests.poll(5, TimeUnit.SECONDS))
                withTimeout(5000) {
                    while (agent.waiting.value) delay(25)
                }
                assertTrue(server.spoken.isEmpty())

                appDb.aiTtsSourceDao.save(fish)
                AiTtsPreferences.select(context, fish)
                scenario.onActivity {
                    agent.setVoicePlaybackAvailable(false)
                    agent.setVoiceRepliesEnabled(true)
                    agent.send("Fish prompt test")
                }
                val fishRequest = checkNotNull(server.chatRequests.poll(5, TimeUnit.SECONDS))
                assertTrue(fishRequest["messages"].asJsonArray[0].asJsonObject["content"].asString
                    .contains(AgentSpeechText.fishInstructions))
                withTimeout(5000) {
                    while (agent.waiting.value) delay(25)
                }
                assertTrue(agent.messages.value.last().text.startsWith("**模拟语音回复。**"))
                assertFalse(agent.messages.value.last().text.contains("[whisper]"))
            }
            withContext(Dispatchers.Main) {
                withTimeout(5000) {
                    AgentSpeechPlayer.play(context, AgentVoiceReply(source, "播放器验证"))
                }
            }
            assertEquals("播放器验证", server.spoken.poll(3, TimeUnit.SECONDS))
        } finally {
            server.stop()
            appDb.aiTtsSourceDao.delete(source)
            appDb.aiTtsSourceDao.delete(fish)
            appDb.aiConversationDao.allSummaries().filter { it.personaId == persona.id }
                .forEach { appDb.aiConversationDao.delete(it.id) }
            appDb.aiPersonaDao.delete(persona.id)
            appDb.aiSourceDao.delete(supplier)
            prefs.edit().putString("aiTtsSourceId", previousTts).putBoolean(PreferKey.showAi, previousShowAi)
                .remove("aiVoiceReply." + key.tag).remove("${PreferKey.aiPersonaModel}.${persona.id}")
                .remove(PreferKey.aiContactConversationId + "." + key.tag).apply()
        }
    }

    private class VoiceServer : NanoHTTPD("127.0.0.1", 0) {
        val spoken = LinkedBlockingQueue<String>()
        val chatRequests = LinkedBlockingQueue<JsonObject>()

        override fun serve(session: IHTTPSession): Response {
            val files = hashMapOf<String, String>()
            session.parseBody(files)
            val body = JsonParser.parseString(files.getValue("postData")).asJsonObject
            if (session.uri == "/tts") {
                spoken.add(body["input"].asString)
                val audio = wav()
                return newFixedLengthResponse(Response.Status.OK, "audio/wav", audio.inputStream(), audio.size.toLong())
            }
            chatRequests.add(body)
            val tag = if (body.toString().contains("[whisper]")) "[whisper]" else ""
            val delta = """{"choices":[{"delta":{"content":"${tag}**模拟语音回复。**\n\n~~~\nignored code\n~~~"}}]}"""
            return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: " + delta + "\n\ndata: [DONE]\n\n")
        }

        private fun wav(): ByteArray {
            val samples = 1600
            return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray())
                putInt(capacity() - 8)
                put("WAVEfmt ".toByteArray())
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(16000)
                putInt(32000)
                putShort(2)
                putShort(16)
                put("data".toByteArray())
                putInt(samples * 2)
            }.array()
        }
    }
}
