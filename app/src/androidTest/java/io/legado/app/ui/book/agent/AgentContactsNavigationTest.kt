package io.legado.app.ui.book.agent

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.ActionMenuView
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.CoordinatesProvider
import androidx.test.espresso.action.GeneralSwipeAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Swipe
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.gson.JsonObject
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiConversation
import io.legado.app.data.entities.AiPersona
import io.legado.app.data.entities.AiSource
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.widget.TitleBar
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.dpToPx
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgentContactsNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun searchesAndOpensTheRightContactAndKeepsHistoriesSeparate() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val showAi = prefs.getBoolean(PreferKey.showAi, true)
        val previousSupplier = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val now = System.currentTimeMillis() + 60000
        val first = AiPersona(now, "星河 · 测试联系人甲", "联系人的独立提示词甲", now)
        val second = AiPersona(now + 1, "松枝 · 测试联系人乙", "联系人的独立提示词乙", now + 1)
        val supplier = AiSource(id = now, name = "演示模型", model = "demo-chat")
        val older = conversation(first, "甲的较早会话", now)
        val newest = conversation(first, "甲的最近会话", now + 1)
        val other = conversation(second, "乙的独立会话", now + 2).let {
            it.copy(messagesJson = AgentConversationCodec.encodeMessages(listOf(AgentMessage(true, it.title))))
        }
        val configurationTitles = listOf(
            R.string.ai_source_manage, R.string.ai_image_source_manage, R.string.ai_search_source_manage,
            R.string.agent_call_settings
        )
        lateinit var activity: MainActivity
        val contactsOverflowBounds = Rect()
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true)
                .putLong(PreferKey.aiSupplierId, supplier.id).putLong(PreferKey.aiPersonaId, second.id).apply()
            appDb.aiPersonaDao.insert(first, second)
            appDb.aiSourceDao.insert(supplier)
            listOf(older, newest, other).forEach(appDb.aiConversationDao::insert)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    activity = it
                    it.findViewById<BottomNavigationView>(R.id.bottom_navigation_view).selectedItemId = R.id.menu_ai
                }
                instrumentation.runOnMainSync {
                    activity.findViewById<EditText>(R.id.contact_search).setText("测试联系人")
                }
                await {
                    activity.findViewById<RecyclerView>(R.id.contacts).adapter?.itemCount == 2 &&
                        preview(activity, first.name) == "${newest.title}的回复" &&
                        preview(activity, second.name) == other.title
                }
                await {
                    val contacts = activity.supportFragmentManager.fragments.filterIsInstance<AgentFragment>().single()
                    val toolbar = contacts.requireView().findViewById<TitleBar>(R.id.title_bar).toolbar
                    val menu = toolbar.children.filterIsInstance<ActionMenuView>().firstOrNull()
                    val overflow = menu?.children?.firstOrNull {
                        (it.layoutParams as ActionMenuView.LayoutParams).isOverflowButton
                    }
                    overflow?.getGlobalVisibleRect(contactsOverflowBounds) == true
                }
                for (title in configurationTitles) {
                    instrumentation.runOnMainSync {
                        val contacts = activity.supportFragmentManager.fragments.filterIsInstance<AgentFragment>().single()
                        val toolbar = contacts.requireView().findViewById<TitleBar>(R.id.title_bar).toolbar
                        assertTrue(toolbar.showOverflowMenu())
                    }
                    awaitPopupItem(title)
                    onView(withText(title)).inRoot(isPlatformPopup()).perform(click())
                    onView(withText(title)).check(matches(isDisplayed()))
                    if (title == R.string.agent_call_settings) {
                        onView(withId(R.id.menu_add_stt_profile)).perform(click())
                        onView(withId(R.id.stt_name)).check(matches(isDisplayed()))
                        onView(withId(R.id.stt_endpoint)).check(matches(isDisplayed()))
                        onView(withId(R.id.stt_model)).check(matches(isDisplayed()))
                        onView(withId(R.id.stt_key)).check(matches(isDisplayed()))
                        onView(withId(R.id.menu_save)).check(matches(isDisplayed()))
                        pressBack()
                    }
                    pressBack()
                }
                instrumentation.runOnMainSync {
                    capture(activity, "agent_contacts_preview.png")
                    activity.findViewById<EditText>(R.id.contact_search).setText("联系人甲")
                }
                await { activity.findViewById<RecyclerView>(R.id.contacts).adapter?.itemCount == 1 }
                instrumentation.runOnMainSync { assertTrue(row(activity, first.name)!!.performClick()) }
                val firstKey = AgentContactKey(first.id)
                await {
                    val agent = chatModel(activity, firstKey)
                    val messages = agentView(activity, firstKey)?.findViewById<RecyclerView>(R.id.recycler_view)
                    agent?.currentConversationId?.value == newest.id && agent.contactReady.value &&
                        !activity.findViewById<View>(R.id.view_pager_main).isVisible &&
                        messages?.findViewHolderForAdapterPosition(1)?.itemView
                            ?.findViewById<TextView>(R.id.tv_message)?.text.toString() == "${newest.title}的回复"
                }
                instrumentation.runOnMainSync {
                    val agent = checkNotNull(chatModel(activity, firstKey))
                    val chat = checkNotNull(agentView(activity, firstKey))
                    val name = chat.findViewById<TextView>(R.id.tv_agent_persona)
                    val overflow = chat.findViewById<View>(R.id.agent_chat_options)
                    val overflowBounds = Rect()
                    assertEquals(first.name, name.text.toString())
                    assertTrue(overflow.getGlobalVisibleRect(overflowBounds))
                    assertEquals(contactsOverflowBounds, overflowBounds)
                    assertShortChatAtBottom(chat.findViewById(R.id.recycler_view))
                    assertFalse(activity.findViewById<View>(R.id.bottom_navigation_container).isVisible)
                    assertTrue(systemPrompt(agent).contains(first.prompt))
                    assertFalse(systemPrompt(agent).contains(second.prompt))
                    assertFalse(agent.canSelectPersona(second.id))
                    agent.selectPersona(second.id, second.name, second.prompt)
                    agent.selectDefaultPersona()
                    agent.restorePersona(listOf(first, second))
                    agent.updateContactPersona(second)
                    assertEquals(first.id, agent.currentPersonaId.value)
                    assertTrue(systemPrompt(agent).contains(first.prompt))
                    assertFalse(systemPrompt(agent).contains(second.prompt))
                    assertTrue(agent.matchesContact(appDb.aiConversationDao.summary(older.id)!!))
                    assertFalse(agent.matchesContact(appDb.aiConversationDao.summary(other.id)!!))
                    activity.findViewById<EditText>(R.id.et_input).setText("保留甲的草稿")
                    capture(activity, "agent_chat_preview.png")
                    assertTrue(overflow.performClick())
                }
                awaitPopupItem(R.string.agent_chat_history)
                for (title in configurationTitles) {
                    onView(withText(title)).inRoot(isPlatformPopup()).check(doesNotExist())
                }
                onView(withText(R.string.agent_hermes_connection)).inRoot(isPlatformPopup())
                    .check(doesNotExist())
                onView(withText(R.string.agent_tools)).inRoot(isPlatformPopup()).perform(click())
                onView(withId(R.id.title_bar)).check { view, error ->
                    if (error != null) throw error
                    assertEquals(first.name, (view as TitleBar).subtitle.toString())
                }
                pressBack()
                instrumentation.runOnMainSync {
                    assertTrue(chatModel(activity, firstKey)?.openConversation(older.id) != null)
                }
                await { chatModel(activity, firstKey)?.currentConversationId?.value == older.id }
                instrumentation.runOnMainSync {
                    assertTrue(agentView(activity, firstKey)!!.findViewById<View>(R.id.agent_chat_options).performClick())
                }
                awaitPopupItem(R.string.agent_chat_history)
                onView(withText(R.string.agent_presets)).inRoot(isPlatformPopup()).perform(click())
                onView(withId(R.id.title_bar)).check { view, error ->
                    if (error != null) throw error
                    assertEquals(first.name, (view as TitleBar).subtitle.toString())
                }
                pressBack()
                instrumentation.runOnMainSync {
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                await { chatIsClosed(activity) && bottomNavigationIsDisplayed(activity) }
                instrumentation.runOnMainSync {
                    assertEquals("联系人甲", activity.findViewById<EditText>(R.id.contact_search).text.toString())
                    assertTrue(activity.findViewById<View>(R.id.clear_search).performClick())
                    assertTrue(activity.findViewById<EditText>(R.id.contact_search).text.isEmpty())
                }
                await {
                    chatIsClosed(activity) && preview(activity, first.name) == "${older.title}的回复" &&
                        row(activity, second.name) != null
                }
                assertEquals(older.id, AgentContactPreferences.currentId(context, firstKey))
                instrumentation.runOnMainSync { assertTrue(row(activity, second.name)!!.performClick()) }
                val secondKey = AgentContactKey(second.id)
                await {
                    val list = agentView(activity, secondKey)?.findViewById<RecyclerView>(R.id.recycler_view)
                    chatModel(activity, secondKey)?.currentConversationId?.value == other.id &&
                        !activity.findViewById<View>(R.id.view_pager_main).isVisible &&
                        list?.findViewHolderForAdapterPosition(0)?.itemView
                            ?.findViewById<TextView>(R.id.tv_message)?.text.toString() == other.title
                }
                instrumentation.runOnMainSync {
                    assertEquals(second.name, activity.findViewById<TextView>(R.id.tv_agent_persona).text.toString())
                    assertTrue(activity.findViewById<EditText>(R.id.et_input).text.isEmpty())
                    val chat = checkNotNull(agentView(activity, secondKey))
                    assertShortChatAtBottom(chat.findViewById(R.id.recycler_view))
                    capture(activity, "agent_chat_single_message_preview.png")
                    activity.closeAgentChat()
                }
                await { chatIsClosed(activity) && row(activity, first.name) != null }
                instrumentation.runOnMainSync {
                    assertTrue(row(activity, first.name)!!.performClick())
                    assertEquals("保留甲的草稿", activity.findViewById<EditText>(R.id.et_input).text.toString())
                    assertEquals(older.id, chatModel(activity, firstKey)?.currentConversationId?.value)
                    checkNotNull(chatModel(activity, firstKey)).newConversation()
                }
                await { chatModel(activity, firstKey)?.currentConversationId?.value == null }
                instrumentation.runOnMainSync { activity.closeAgentChat() }
                await {
                    chatIsClosed(activity) &&
                        preview(activity, first.name) == context.getString(R.string.agent_contact_no_messages)
                }
                assertEquals("", AgentContactPreferences.currentId(context, firstKey))
                instrumentation.runOnMainSync {
                    assertTrue(row(activity, first.name)!!.performClick())
                    val agent = checkNotNull(chatModel(activity, firstKey))
                    agent.selectPersona(second.id, second.name, second.prompt)
                    assertEquals(first.id, agent.currentPersonaId.value)
                    assertFalse(agent.canSelectPersona(second.id))
                    assertTrue(systemPrompt(agent).contains(first.prompt))
                    agent.deleteAllConversations()
                }
                await { !appDb.aiConversationDao.exists(older.id) && !appDb.aiConversationDao.exists(newest.id) }
                assertFalse(appDb.aiConversationDao.exists(older.id))
                assertFalse(appDb.aiConversationDao.exists(newest.id))
                assertTrue(appDb.aiConversationDao.exists(other.id))
            }
        } finally {
            listOf(older, newest, other).forEach { appDb.aiConversationDao.delete(it.id) }
            appDb.aiPersonaDao.delete(first.id)
            appDb.aiPersonaDao.delete(second.id)
            appDb.aiSourceDao.delete(supplier)
            prefs.edit().putBoolean(PreferKey.showAi, showAi)
                .putLong(PreferKey.aiSupplierId, previousSupplier).putLong(PreferKey.aiPersonaId, previousPersona)
                .remove("${PreferKey.aiContactConversationId}.${AgentContactKey(first.id).tag}")
                .remove("${PreferKey.aiContactConversationId}.${AgentContactKey(second.id).tag}")
                .commit()
        }
    }

    private fun assertShortChatAtBottom(list: RecyclerView) {
        val first = checkNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        val lastPosition = checkNotNull(list.adapter).itemCount - 1
        val last = checkNotNull(list.findViewHolderForAdapterPosition(lastPosition)).itemView
        assertTrue(first.top > list.paddingTop)
        assertEquals(list.height - list.paddingBottom, last.bottom)
    }

    @Test
    fun switchingConversationsBlocksSendingAndKeepsTheDraftUntilReady() = runBlocking {
        val context = instrumentation.targetContext
        val persona = AiPersona(name = "切换会话测试", prompt = "合成测试人格")
        val key = AgentContactKey(persona.id)
        val latest = conversation(persona, "当前会话", persona.id)
        val older = conversation(persona, "历史会话", persona.id - 1)
        val supplier = AiSource(id = persona.id, name = "合成模型", model = "fixture", baseUrl = "http://127.0.0.1:9")
        val draft = "切换时保留的草稿"
        lateinit var agent: AgentViewModel
        lateinit var send: View
        lateinit var input: EditText
        try {
            appDb.aiPersonaDao.insert(persona)
            appDb.aiSourceDao.insert(supplier)
            AgentModelPreferences.select(context, persona.id, supplier.id, supplier.model)
            appDb.aiConversationDao.insert(older)
            appDb.aiConversationDao.insert(latest)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.openAgentChat(AgentContact(key, persona.name))
                    agent = checkNotNull(chatModel(activity, key))
                    val chat = checkNotNull(agentView(activity, key))
                    send = chat.findViewById(R.id.btn_send)
                    input = chat.findViewById(R.id.et_input)
                }
                await { agent.currentConversationId.value == latest.id && send.isEnabled }
                scenario.onActivity { input.setText(draft) }

                val transitions: List<Pair<String?, () -> Job?>> = listOf(
                    older.id to { agent.openConversation(older.id) },
                    null to { agent.newConversation() }
                )
                for ((targetId, start) in transitions) {
                    val originalId = agent.currentConversationId.value
                    val originalMessages = agent.messages.value
                    lateinit var transition: Job
                    whileDatabaseWriteIsBlocked {
                        scenario.onActivity { transition = checkNotNull(start()) }
                        await { agent.changingConversation.value && !send.isEnabled }
                        scenario.onActivity {
                            assertTrue(transition.isActive)
                            assertEquals(originalId, agent.currentConversationId.value)
                            send.callOnClick()
                            input.onEditorAction(EditorInfo.IME_ACTION_SEND)
                            agent.send("切换期间的直接请求")
                            assertEquals(draft, input.text.toString())
                            assertEquals(originalMessages, agent.messages.value)
                            assertFalse(agent.waiting.value)
                        }
                    }
                    withTimeout(10000) { transition.join() }
                    await { !agent.changingConversation.value && send.isEnabled }
                    scenario.onActivity {
                        assertEquals(targetId, agent.currentConversationId.value)
                        assertEquals(draft, input.text.toString())
                    }
                }
            }
        } finally {
            appDb.aiConversationDao.delete(latest.id)
            appDb.aiConversationDao.delete(older.id)
            appDb.aiSourceDao.delete(supplier.id)
            appDb.aiPersonaDao.delete(persona.id)
            context.defaultSharedPreferences.edit()
                .remove("${PreferKey.aiContactConversationId}.${key.tag}")
                .remove("${PreferKey.aiPersonaModel}.${persona.id}")
                .apply()
        }
    }

    private suspend fun whileDatabaseWriteIsBlocked(block: () -> Unit) = coroutineScope {
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val transaction = launch(Dispatchers.IO) {
            appDb.withTransaction {
                ready.complete(Unit)
                release.await()
            }
        }
        try {
            withTimeout(10000) { ready.await() }
            block()
        } finally {
            release.complete(Unit)
            transaction.join()
        }
    }

    @Test
    fun messagesScrollBehindTheFixedTransparentChatHeaderAndFade() {
        val persona = AiPersona(name = "消息渐隐测试", prompt = "合成测试人格")
        val key = AgentContactKey(persona.id)
        val messages = List(20) { index ->
            val text = "第 ${index + 1} 条消息\n\n" + "滑动聊天记录时，消息在列表顶部逐渐淡出。\n\n".repeat(4)
            AgentMessage(index % 2 == 0, text.trimEnd())
        }
        val history = conversation(persona, "渐隐测试", persona.id).copy(
            messagesJson = AgentConversationCodec.encodeMessages(messages)
        )
        lateinit var activity: MainActivity
        lateinit var list: RecyclerView
        lateinit var header: View
        val initialBounds = Rect()
        val samplePosition = messages.size / 2
        try {
            appDb.aiPersonaDao.insert(persona)
            appDb.aiConversationDao.insert(history)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    activity = it
                    it.openAgentChat(AgentContact(key, persona.name))
                }
                await {
                    val view = agentView(activity, key)
                    val recycler = view?.findViewById<RecyclerView>(R.id.recycler_view)
                    recycler?.adapter?.itemCount == messages.size &&
                        recycler.canScrollVertically(-1) && !recycler.canScrollVertically(1) &&
                        !activity.findViewById<View>(R.id.view_pager_main).isVisible
                }
                scenario.onActivity {
                    val chat = checkNotNull(agentView(it, key))
                    assertEquals(ThemePalette(it).background, (chat.background as ColorDrawable).color)
                    list = chat.findViewById(R.id.recycler_view)
                    header = chat.findViewById(R.id.agent_chat_header)
                    assertTrue(header.getGlobalVisibleRect(initialBounds))
                }
                val start = CoordinatesProvider { view ->
                    val location = IntArray(2).also(view::getLocationOnScreen)
                    floatArrayOf(location[0] + view.width / 4f, location[1] + view.height * 0.75f)
                }
                onView(withId(R.id.agent_chat_header)).perform(GeneralSwipeAction(Swipe.SLOW, start, { view ->
                    start.calculateCoordinates(view).also { it[1] += 180.dpToPx() }
                }, Press.FINGER))
                await { list.scrollState == RecyclerView.SCROLL_STATE_IDLE && list.canScrollVertically(1) }
                scenario.onActivity {
                    val bounds = Rect()
                    assertTrue(header.getGlobalVisibleRect(bounds))
                    assertEquals(initialBounds, bounds)
                    assertEquals(1f, header.alpha, 0f)
                    assertNull(header.background)
                    assertEquals(0f, header.elevation, 0f)
                    assertEquals(header.top, list.top)
                    assertTrue(list.top + list.paddingTop >= header.bottom)
                    assertEquals(header.height, list.verticalFadingEdgeLength)
                    val manager = list.layoutManager as LinearLayoutManager
                    manager.scrollToPositionWithOffset(samplePosition, 0)
                }
                await {
                    val item = list.findViewHolderForAdapterPosition(samplePosition)?.itemView ?: return@await false
                    if (item.top != list.paddingTop) return@await false
                    val bubble = item.findViewById<View>(R.id.tv_message)
                    list.scrollBy(0, item.top + bubble.top + list.verticalFadingEdgeLength / 2)
                    assertTopMessageFade(list, bubble)
                    true
                }
                instrumentation.waitForIdleSync()
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                try {
                    val directory = instrumentation.targetContext.getExternalFilesDir(null)
                    File(directory, "agent_chat_message_fade.png").outputStream().use {
                        screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    screenshot.recycle()
                }
                onView(withId(R.id.agent_back_to_contacts)).perform(click())
                await { chatIsClosed(activity) }
            }
        } finally {
            appDb.aiConversationDao.delete(history.id)
            appDb.aiPersonaDao.delete(persona.id)
            instrumentation.targetContext.defaultSharedPreferences.edit()
                .remove("${PreferKey.aiContactConversationId}.${key.tag}").apply()
        }
    }

    private fun assertTopMessageFade(list: RecyclerView, bubble: View) {
        val bubbleBounds = Rect(0, 0, bubble.width, bubble.height)
        list.offsetDescendantRectToMyCoords(bubble, bubbleBounds)
        val x = bubbleBounds.centerX()
        val fadeLength = list.verticalFadingEdgeLength
        assertTrue(bubbleBounds.top < 0 && bubbleBounds.bottom > fadeLength)
        val faded = list.drawToBitmap()
        list.isVerticalFadingEdgeEnabled = false
        try {
            val normal = list.drawToBitmap()
            try {
                val firstPixel = Color.alpha(faded.getPixel(x, 1))
                val middlePixel = Color.alpha(faded.getPixel(x, fadeLength / 2))
                assertTrue(firstPixel < middlePixel)
                assertTrue(middlePixel < Color.alpha(normal.getPixel(x, fadeLength / 2)))
                assertEquals(normal.getPixel(x, fadeLength), faded.getPixel(x, fadeLength))
                val bottom = list.height - fadeLength / 2
                assertEquals(normal.getPixel(x, bottom), faded.getPixel(x, bottom))
            } finally {
                normal.recycle()
            }
        } finally {
            list.isVerticalFadingEdgeEnabled = true
            faded.recycle()
        }
    }

    @Test
    fun chatTransitionsKeepTheBackdropAndSettleAcrossRecreation() {
        val persona = AiPersona(name = "动画测试联系人", prompt = "合成转场测试")
        val contact = AgentContact(AgentContactKey(persona.id), persona.name)
        val animated = !AppConfig.isEInkMode &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())
        lateinit var activity: MainActivity
        try {
            appDb.aiPersonaDao.insert(persona)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity = it }
                await { activity.findViewById<View>(R.id.view_pager_main).isLaidOut }
                scenario.onActivity {
                    activity.openAgentChat(contact)
                    val chat = checkNotNull(agentView(activity, contact.key))
                    assertFalse("Bottom navigation is visible on chat entry", bottomNavigationIsVisible(activity))
                    if (animated) {
                        assertTrue(chat.alpha < 1f && chat.translationX != 0f)
                        assertTrue(activity.findViewById<View>(R.id.view_pager_main).isVisible)
                    }
                }
                await {
                    val chat = agentView(activity, contact.key)
                    chat?.alpha == 1f && chat.translationX == 0f &&
                        !activity.findViewById<View>(R.id.view_pager_main).isVisible &&
                        !bottomNavigationIsVisible(activity)
                }

                scenario.onActivity {
                    activity.onBackPressedDispatcher.onBackPressed()
                    if (animated) {
                        assertFalse(chatIsClosed(activity))
                        assertTrue("Bottom navigation has not returned with the contact list", bottomNavigationIsVisible(activity))
                        assertTrue(activity.findViewById<View>(R.id.view_pager_main).isVisible)
                        activity.closeAgentChat()
                    }
                }
                await { chatIsClosed(activity) && bottomNavigationIsDisplayed(activity) }

                scenario.onActivity { it.openAgentChat(contact) }
                await {
                    agentView(activity, contact.key)?.alpha == 1f &&
                        !activity.findViewById<View>(R.id.view_pager_main).isVisible
                }
                scenario.onActivity {
                    val back = checkNotNull(agentView(it, contact.key))
                        .findViewById<View>(R.id.agent_back_to_contacts)
                    assertTrue(back.performClick())
                    assertTrue(bottomNavigationIsVisible(activity))
                }
                scenario.recreate()
                scenario.onActivity { activity = it }
                await {
                    chatIsClosed(activity) && bottomNavigationIsDisplayed(activity) &&
                        activity.findViewById<View>(R.id.view_pager_main).isVisible
                }
                scenario.onActivity { it.openAgentChat(contact) }
                await { agentView(activity, contact.key)?.alpha == 1f }
            }
        } finally {
            appDb.aiPersonaDao.delete(persona.id)
        }
    }

    @Test
    fun longPressPinsAndUnpinsAPersonaAcrossActivityRecreation() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val showAi = prefs.getBoolean(PreferKey.showAi, true)
        val previousPins = prefs.getString(PreferKey.aiPinnedPersonas, null)
        val now = System.currentTimeMillis() + 60000
        val older = AiPersona(now, "置顶测试联系人甲", "合成甲", now)
        val newer = AiPersona(now + 1, "置顶测试联系人乙", "合成乙", now + 1)
        lateinit var activity: MainActivity
        try {
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()
            appDb.aiPersonaDao.insert(older, newer)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun showTestContacts() {
                    scenario.onActivity {
                        activity = it
                        it.findViewById<BottomNavigationView>(R.id.bottom_navigation_view).selectedItemId = R.id.menu_ai
                    }
                    await { activity.findViewById<EditText>(R.id.contact_search) != null }
                    instrumentation.runOnMainSync {
                        activity.findViewById<EditText>(R.id.contact_search).setText("置顶测试联系人")
                    }
                }
                fun isFirst(persona: AiPersona, pinned: Boolean): Boolean {
                    val contacts = activity.findViewById<RecyclerView>(R.id.contacts)
                    val item = contacts.findViewHolderForAdapterPosition(0)?.itemView
                    return contacts.adapter?.itemCount == 2 &&
                        item?.findViewById<TextView>(R.id.contact_name)?.text.toString() == persona.name &&
                        item?.findViewById<View>(R.id.contact_pin)?.isVisible == pinned
                }

                showTestContacts()
                await { isFirst(newer, pinned = false) && row(activity, older.name) != null }
                onView(withText(older.name)).perform(longClick())
                awaitPopupItem(R.string.agent_contact_pin)
                onView(withText(R.string.agent_contact_pin)).inRoot(isPlatformPopup()).perform(click())
                await { isFirst(older, pinned = true) }

                scenario.recreate()
                showTestContacts()
                await { isFirst(older, pinned = true) }
                onView(withText(older.name)).perform(longClick())
                awaitPopupItem(R.string.agent_contact_unpin)
                onView(withText(R.string.agent_contact_unpin)).inRoot(isPlatformPopup()).perform(click())
                await { isFirst(newer, pinned = false) }
            }
        } finally {
            appDb.aiPersonaDao.delete(older.id)
            appDb.aiPersonaDao.delete(newer.id)
            assertTrue(prefs.edit().putBoolean(PreferKey.showAi, showAi)
                .putString(PreferKey.aiPinnedPersonas, previousPins).commit())
        }
    }

    private fun conversation(persona: AiPersona, text: String, time: Long) = AiConversation(
        UUID.randomUUID().toString(), text,
        AgentConversationCodec.encodeMessages(listOf(AgentMessage(true, text), AgentMessage(text = "${text}的回复"))),
        "[]", 0, persona.id, persona.name, persona.prompt, time, time
    )

    private fun row(activity: MainActivity, name: String): View? =
        activity.findViewById<RecyclerView>(R.id.contacts)?.children?.firstOrNull {
            it.findViewById<TextView>(R.id.contact_name)?.text.toString() == name
        }

    private fun preview(activity: MainActivity, name: String) =
        row(activity, name)?.findViewById<TextView>(R.id.contact_preview)?.text?.toString()

    private fun chatIsClosed(activity: MainActivity) =
        !activity.findViewById<View>(R.id.agent_chat_container).isVisible

    private fun bottomNavigationIsVisible(activity: MainActivity) =
        activity.findViewById<View>(R.id.bottom_navigation_container).isVisible

    private fun bottomNavigationIsDisplayed(activity: MainActivity): Boolean {
        val navigation = activity.findViewById<View>(R.id.bottom_navigation_view)
        val bounds = Rect()
        return navigation.isShown && navigation.height > 0 &&
            navigation.getGlobalVisibleRect(bounds) && bounds.height() == navigation.height
    }

    private fun chatModel(activity: MainActivity, key: AgentContactKey): AgentViewModel? =
        activity.supportFragmentManager.findFragmentByTag(key.tag)?.let {
            ViewModelProvider(it)[AgentViewModel::class.java]
        }

    private fun agentView(activity: MainActivity, key: AgentContactKey): View? =
        activity.supportFragmentManager.findFragmentByTag(key.tag)?.view

    private fun systemPrompt(agent: AgentViewModel): String {
        val build = AgentViewModel::class.java.getDeclaredMethod(
            "buildChatRequest", AiSource::class.java, List::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val body = build.invoke(agent, AiSource(model = "synthetic"), emptyList<AgentChatTurn>(), false) as JsonObject
        return body.getAsJsonArray("messages")[0].asJsonObject.get("content").asString
    }

    private fun capture(activity: MainActivity, name: String) {
        activity.cacheDir.resolve(name).outputStream().use {
            activity.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun awaitPopupItem(title: Int) {
        val item = onView(withText(title)).inRoot(isPlatformPopup())
        val deadline = SystemClock.uptimeMillis() + 3000
        while (true) {
            try {
                item.check(matches(isDisplayingAtLeast(90)))
                return
            } catch (e: AssertionError) {
                if (SystemClock.uptimeMillis() >= deadline) throw e
                SystemClock.sleep(50)
            }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("等待 AI 联系人或会话超时")
    }
}
