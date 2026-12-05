package io.legado.app.ui.book.agent

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.Visibility.GONE
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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
import io.legado.app.data.entities.AiTtsVoice
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.dpToPx
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.hamcrest.Matchers.containsString
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AgentVoiceReplyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aiMenuCanChooseFishPresetAndSaveAProfile() = runBlocking<Unit> {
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
                onView(withId(R.id.menu_add_ai_tts_source)).check(matches(isDisplayed())).perform(click())
                onView(withText(context.getString(R.string.ai_tts_custom))).check(matches(isDisplayed()))
                onView(withText(context.getString(R.string.ai_tts_fish))).perform(click())
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val settings = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<AiTtsManageActivity>().single()
                    val form = settings.supportFragmentManager.fragments.filterIsInstance<AiTtsEditDialog>().single()
                    assertRoundedWindow(form.requireDialog())
                }
                onView(withId(R.id.tts_name)).perform(replaceText(profileName), closeSoftKeyboard())
                onView(withId(R.id.tts_key)).perform(replaceText("mock-key"), closeSoftKeyboard())
                onView(withId(R.id.tts_model)).check(matches(withText(AiTtsSource.FISH_DEFAULT_MODEL)))
                    .perform(click(), replaceText("custom-fish-model"), closeSoftKeyboard())
                addFishVoice("旁白测试", "reference-narrator")
                addFishVoice("角色测试", "reference-character")
                onView(withText("旁白测试")).perform(scrollTo(), click())
                onView(withText(context.getString(R.string.action_save))).perform(click())
                withTimeout(5000) {
                    while (appDb.aiTtsSourceDao.all().none { it.name == profileName }) delay(25)
                }
                val source = appDb.aiTtsSourceDao.all().single { it.name == profileName }
                assertTrue(source.isFish)
                assertEquals("custom-fish-model", source.model)
                assertEquals(listOf("旁白测试", "角色测试"), source.fishVoices().map { it.name })
                assertEquals("reference-narrator", source.referenceId)
                val label = context.getString(R.string.ai_tts_source_label, profileName, context.getString(R.string.ai_tts_fish))
                onView(withText(label)).perform(click()).check(matches(isChecked()))
                assertEquals(source, AiTtsPreferences.active(context))
                onView(withContentDescription(context.getString(R.string.ai_tts_source_options, profileName)))
                    .perform(click())
                onView(withText(context.getString(R.string.edit))).inRoot(isPlatformPopup()).perform(click())
                onView(withId(R.id.tts_model)).check(matches(withText("custom-fish-model")))
                onView(withText(context.getString(R.string.cancel))).perform(click())
                pressBack()
                onView(withId(R.id.contact_search)).check(matches(isDisplayed()))
            }
        } finally {
            appDb.aiTtsSourceDao.all().filter { it.name == profileName }.forEach { appDb.aiTtsSourceDao.delete(it) }
            prefs.edit().putString("aiTtsSourceId", previousTts).putBoolean(PreferKey.showAi, previousShowAi).apply()
        }
    }

    private fun assertRoundedWindow(dialog: Dialog) {
        val background = requireNotNull(dialog.window).decorView.background as InsetDrawable
        assertEquals(24f.dpToPx(), (background.drawable as GradientDrawable).cornerRadius, 0f)
    }

    private fun addFishVoice(name: String, referenceId: String) {
        onView(withId(R.id.tts_add_voice)).perform(scrollTo(), click())
        onView(withId(R.id.tts_voice_name)).perform(replaceText(name), closeSoftKeyboard())
        onView(withId(R.id.tts_voice_reference)).perform(replaceText(referenceId), closeSoftKeyboard())
        onView(withText(context.getString(R.string.action_save))).perform(click())
    }

    @Test
    fun assistantVoiceConfigButtonsFollowThemeAccent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val originalAccent = ThemeStore.accentColor(context)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (accent in listOf(Color.rgb(156, 57, 86), Color.rgb(21, 111, 90))) {
                    lateinit var fragment: AgentTtsConfigDialog
                    scenario.onActivity { activity ->
                        ThemeStore.editTheme(activity).accentColor(accent).apply()
                        fragment = AgentTtsConfigDialog().apply {
                            arguments = bundleOf("personaId" to Long.MAX_VALUE)
                            showNow(activity.supportFragmentManager, null)
                        }
                    }
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        val dialog = fragment.requireDialog() as AlertDialog
                        assertRoundedWindow(dialog)
                        for (id in listOf(
                            AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE
                        )) {
                            assertEquals(accent, dialog.getButton(id).textColors.defaultColor)
                        }
                        fragment.dismissNow()
                    }
                }
            }
        } finally {
            ThemeStore.editTheme(context).accentColor(originalAccent).apply()
        }
    }

    @Test
    fun assistantsCanSaveDifferentTtsProvidersAndVoices() = runBlocking<Unit> {
        val preferences = context.defaultSharedPreferences
        val original = preferences.getString("aiTtsSourceId", null)
        val showAi = preferences.getBoolean(PreferKey.showAi, true)
        val defaultProvider = AiTtsSource(name = "Default TTS test", type = AiTtsSource.TYPE_CUSTOM)
        val firstVoice = AiTtsVoice("test-a", "测试音色甲", "reference-a")
        val secondVoice = AiTtsVoice("test-b", "测试音色乙", "reference-b")
        val fish = AiTtsSource(name = "Named Fish test", referenceId = firstVoice.referenceId,
            voices = listOf(firstVoice, secondVoice))
        val now = System.currentTimeMillis()
        val first = AiPersona(id = now, name = "助手语音测试甲", prompt = "Synthetic test")
        val second = AiPersona(id = now + 1, name = "助手语音测试乙", prompt = "Synthetic test")
        val firstKey = AgentContactKey(first.id)
        val secondKey = AgentContactKey(second.id)

        suspend fun configure(persona: AiPersona, provider: AiTtsSource, voice: AiTtsVoice?) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val key = AgentContactKey(persona.id)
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
                onView(withText(context.getString(R.string.ai_voice_config))).perform(click())
                onView(withId(R.id.contact_tts_source)).perform(click())
                onView(withText(provider.name)).perform(click())
                if (voice != null) {
                    onView(withId(R.id.contact_tts_voice)).perform(click())
                    onView(withText(voice.name)).perform(click())
                } else {
                    onView(withId(R.id.contact_tts_voice_field)).check(matches(withEffectiveVisibility(GONE)))
                }
                onView(withText(context.getString(R.string.action_save))).perform(click())
            }
        }
        try {
            preferences.edit().putBoolean(PreferKey.showAi, true).apply()
            appDb.aiTtsSourceDao.save(defaultProvider)
            appDb.aiTtsSourceDao.save(fish)
            appDb.aiPersonaDao.insert(first, second)
            AiTtsPreferences.select(context, defaultProvider)
            configure(first, fish, secondVoice)
            configure(second, defaultProvider, null)
            assertEquals(fish.id, AiTtsPreferences.active(context, firstKey)?.id)
            assertEquals(secondVoice.referenceId, AiTtsPreferences.active(context, firstKey)?.referenceId)
            assertEquals(defaultProvider.id, AiTtsPreferences.active(context, secondKey)?.id)
            configure(second, fish, firstVoice)
            assertEquals(firstVoice.referenceId, AiTtsPreferences.active(context, secondKey)?.referenceId)
            assertEquals(secondVoice.referenceId, AiTtsPreferences.active(context, firstKey)?.referenceId)
            assertEquals(defaultProvider.id, AiTtsPreferences.active(context)?.id)
        } finally {
            AiTtsPreferences.saveContact(context, firstKey, null)
            AiTtsPreferences.saveContact(context, secondKey, null)
            listOf(first, second).forEach { appDb.aiPersonaDao.delete(it.id) }
            listOf(defaultProvider, fish).forEach { appDb.aiTtsSourceDao.delete(it) }
            preferences.edit().putString("aiTtsSourceId", original).putBoolean(PreferKey.showAi, showAi).apply()
        }
    }

    @Test
    fun chatStoresAPlayableVoiceBubbleAndOnlyShowsTranscriptOnRequest() = runBlocking {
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
        // A blank key exercises Fish prompting without allowing a request to the public service.
        val fish = AiTtsSource(name = "Fish prompt test")
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            appDb.aiSourceDao.insert(supplier)
            appDb.aiPersonaDao.insert(persona)
            appDb.aiTtsSourceDao.save(source)
            appDb.aiTtsSourceDao.save(fish)
            AiTtsPreferences.select(context, fish)
            AiTtsPreferences.saveContact(context, key, AiTtsContactChoice(source.id))
            AgentModelPreferences.select(context, persona.id, supplier.id, supplier.model)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var agent: AgentViewModel
                suspend fun openChat() {
                    scenario.onActivity {
                        if (it.supportFragmentManager.findFragmentByTag(key.tag) == null) {
                            it.openAgentChat(AgentContact(key, persona.name))
                        }
                        val chat = requireNotNull(it.supportFragmentManager.findFragmentByTag(key.tag))
                        agent = ViewModelProvider(chat)[AgentViewModel::class.java]
                    }
                    withTimeout(5000) {
                        while (!agent.contactReady.value) delay(25)
                    }
                }
                openChat()
                onView(withId(R.id.agent_chat_options)).perform(click())
                onView(withText(context.getString(R.string.ai_voice_reply))).perform(click())
                withTimeout(5000) {
                    while (!agent.voiceRepliesEnabled) delay(25)
                }
                scenario.onActivity { agent.send("first question") }
                assertEquals("模拟语音回复。", server.spoken.poll(10, TimeUnit.SECONDS))
                try {
                    onView(withId(R.id.reply_indicator)).check(matches(isDisplayed()))
                    onView(withId(R.id.voice_bubble)).check(matches(withEffectiveVisibility(GONE)))
                } finally {
                    server.finishSynthesis.countDown()
                }
                withTimeout(5000) {
                    while (agent.waiting.value) delay(25)
                }
                assertEquals(2, agent.messages.value.size)
                val message = agent.messages.value.last()
                val voice = checkNotNull(message.voice)
                val conversationId = checkNotNull(agent.currentConversationId.value)
                val messageId = checkNotNull(message.id)
                assertEquals("", message.text)
                assertEquals(4000L, voice.durationMs)
                assertEquals(1, voice.parts)
                assertFalse(server.chatRequests.poll(3, TimeUnit.SECONDS).toString().contains("[whisper]"))
                onView(withId(R.id.reply_indicator)).check(matches(withEffectiveVisibility(GONE)))

                val length = context.getString(R.string.agent_voice_seconds, 4)
                val play = onView(withContentDescription(context.getString(R.string.agent_voice_play, length)))
                val pause = onView(withContentDescription(context.getString(R.string.agent_voice_pause, length)))
                onView(withId(R.id.voice_transcript)).check { view, error ->
                    if (error != null) throw error
                    val button = requireNotNull(view)
                    val bubble = button.parent as ViewGroup
                    assertEquals(R.id.voice_bubble, bubble.id)
                    assertEquals(button, bubble.getChildAt(bubble.childCount - 1))
                }
                val transcript = onView(withText(containsString("模拟语音回复。")))
                transcript.check(doesNotExist())
                onView(withContentDescription(R.string.agent_voice_show_transcript)).perform(click())
                transcript.check(matches(isDisplayed()))
                onView(withId(R.id.voice_transcript)).check { view, error ->
                    if (error != null) throw error
                    val button = requireNotNull(view)
                    val bitmap = Bitmap.createBitmap(button.width, button.height, Bitmap.Config.ARGB_8888)
                    try {
                        button.background.draw(Canvas(bitmap))
                        assertTrue(Color.alpha(bitmap.getPixel(button.width / 2, button.height / 2)) > 0)
                        assertEquals(0, Color.alpha(bitmap.getPixel(button.width / 6, button.height / 6)))
                    } finally {
                        bitmap.recycle()
                    }
                }
                play.check(matches(isDisplayed()))
                onView(withContentDescription(R.string.agent_voice_hide_transcript)).perform(click())
                transcript.check(doesNotExist())

                play.perform(click())
                pause.perform(click())
                play.perform(click())
                pause.check(matches(isDisplayed()))

                withTimeout(5000) {
                    while (AgentConversationCodec.decodeMessages(appDb.aiConversationDao.readMessages(conversationId))
                            .lastOrNull()?.voice != voice) delay(25)
                }
                scenario.recreate()
                openChat()
                assertEquals(voice, agent.messages.value.last().voice)
                transcript.check(doesNotExist())
                play.perform(click())
                pause.perform(click())
                assertTrue(server.spoken.isEmpty())

                scenario.onActivity { assertTrue(agent.deleteMessage(messageId)) }
                withTimeout(5000) {
                    while (AgentVoiceStorage.clips(context, conversationId, messageId, voice.parts).isNotEmpty()) delay(25)
                }

                verifySegmentedVoice(scenario, agent, server)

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
                assertNull(agent.messages.value.last().voice)
                assertTrue(agent.messages.value.last().text.startsWith("**模拟语音回复。**"))
                assertTrue(server.spoken.isEmpty())

                AiTtsPreferences.saveContact(context, key, AiTtsContactChoice(fish.id))
                scenario.onActivity {
                    agent.setVoiceRepliesEnabled(true)
                    agent.send("Fish prompt test")
                }
                val fishRequest = checkNotNull(server.chatRequests.poll(5, TimeUnit.SECONDS))
                assertTrue(fishRequest["messages"].asJsonArray[0].asJsonObject["content"].asString
                    .contains(AgentSpeechText.fishInstructions))
                withTimeout(5000) {
                    while (agent.waiting.value) delay(25)
                }
                val fishMessage = agent.messages.value.last()
                val fishVoice = checkNotNull(fishMessage.voice)
                assertEquals("", fishMessage.text)
                assertEquals(0, fishVoice.parts)
                assertTrue(fishVoice.transcript.startsWith("**模拟语音回复。**"))
                assertFalse(fishVoice.transcript.contains("[whisper]"))
            }
        } finally {
            server.stop()
            AiTtsPreferences.saveContact(context, key, null)
            appDb.aiTtsSourceDao.delete(source)
            appDb.aiTtsSourceDao.delete(fish)
            appDb.aiConversationDao.allSummaries().filter { it.personaId == persona.id }
                .forEach {
                    appDb.aiConversationDao.delete(it.id)
                    AgentVoiceStorage.deleteConversation(context, it.id)
                }
            appDb.aiPersonaDao.delete(persona.id)
            appDb.aiSourceDao.delete(supplier)
            prefs.edit().putString("aiTtsSourceId", previousTts).putBoolean(PreferKey.showAi, previousShowAi)
                .remove("aiVoiceReply." + key.tag).remove("${PreferKey.aiPersonaModel}.${persona.id}")
                .remove(PreferKey.aiContactConversationId + "." + key.tag).apply()
        }
    }

    private suspend fun verifySegmentedVoice(
        scenario: ActivityScenario<MainActivity>, agent: AgentViewModel, server: VoiceServer
    ) {
        val shortDuration = context.getString(R.string.agent_voice_seconds, 1)
        val longDuration = context.getString(R.string.agent_voice_seconds, 4)
        val firstPlay = context.getString(R.string.agent_voice_play, shortDuration)
        val secondPause = context.getString(R.string.agent_voice_pause, longDuration)
        scenario.onActivity { agent.send(VoiceServer.LONG_QUESTION) }
        checkNotNull(server.chatRequests.poll(5, TimeUnit.SECONDS))
        assertEquals(VoiceServer.FIRST_SEGMENT, server.spoken.poll(5, TimeUnit.SECONDS))
        assertEquals(VoiceServer.SECOND_SEGMENT, server.spoken.poll(5, TimeUnit.SECONDS))

        var shortWidth = 0
        try {
            assertTrue(agent.waiting.value)
            assertEquals(1, agent.messages.value.count { it.voice?.parts == 1 })
            onView(withContentDescription(firstPlay)).check { view, error ->
                if (error != null) throw error
                shortWidth = (requireNotNull(view).parent as ViewGroup).width
            }.perform(click())
            onView(withContentDescription(context.getString(R.string.agent_voice_pause, shortDuration)))
                .check(matches(isDisplayed()))
            delay(1800)
        } finally {
            server.finishSecondSegment.countDown()
        }

        withTimeout(5000) {
            while (agent.waiting.value) delay(25)
            while (true) {
                try {
                    onView(withContentDescription(secondPause)).check(matches(isDisplayed()))
                    break
                } catch (_: NoMatchingViewException) {
                    delay(40)
                }
            }
        }
        onView(withContentDescription(secondPause)).check { view, error ->
            if (error != null) throw error
            assertTrue((requireNotNull(view).parent as ViewGroup).width > shortWidth)
        }.perform(click())
        val clips = agent.messages.value.filter { it.voice?.parts == 1 }
        assertEquals(listOf(VoiceServer.FIRST_SEGMENT, VoiceServer.SECOND_SEGMENT), clips.map { it.voice?.transcript })
        assertEquals(listOf(1000L, 4000L), clips.map { it.voice?.durationMs })
        assertEquals(listOf(clips.last().id, clips.last().id), clips.map { it.voiceReplyId })
        scenario.onActivity { clips.forEach { assertTrue(agent.deleteMessage(requireNotNull(it.id))) } }
    }

    private class VoiceServer : NanoHTTPD("127.0.0.1", 0) {
        companion object {
            const val LONG_QUESTION = "长回复连播测试"
            val FIRST_SEGMENT = "甲".repeat(1799) + "。"
            const val SECOND_SEGMENT = "第二段语音。"
        }
        val spoken = LinkedBlockingQueue<String>()
        val chatRequests = LinkedBlockingQueue<JsonObject>()
        val finishSynthesis = CountDownLatch(1)
        val finishSecondSegment = CountDownLatch(1)

        override fun serve(session: IHTTPSession): Response {
            val files = hashMapOf<String, String>()
            session.parseBody(files)
            val body = JsonParser.parseString(files.getValue("postData")).asJsonObject
            if (session.uri == "/tts") {
                val text = body["input"].asString
                spoken.add(text)
                check(finishSynthesis.await(10, TimeUnit.SECONDS))
                if (text == SECOND_SEGMENT) check(finishSecondSegment.await(15, TimeUnit.SECONDS))
                val audio = wav(if (text == FIRST_SEGMENT) 1 else 4)
                return newFixedLengthResponse(Response.Status.OK, "audio/wav", audio.inputStream(), audio.size.toLong())
            }
            chatRequests.add(body)
            val input = body.getAsJsonArray("messages").last().asJsonObject["content"].asString
            val tag = if (body.toString().contains("[whisper]")) "[whisper]" else ""
            val text = if (input == LONG_QUESTION) FIRST_SEGMENT + SECOND_SEGMENT else tag + "**模拟语音回复。**\n\n~~~\nignored code\n~~~"
            val delta = """{"choices":[{"delta":{"content":${io.legado.app.utils.GSON.toJson(text)}}}]}"""
            return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: " + delta + "\n\ndata: [DONE]\n\n")
        }

        private fun wav(seconds: Int): ByteArray {
            val samples = 16000 * seconds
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
