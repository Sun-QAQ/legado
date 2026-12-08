package io.legado.app

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.GSON
import io.legado.app.ui.book.agent.AgentModelAdapter
import io.legado.app.ui.book.agent.AgentModelItem
import io.legado.app.ui.book.agent.BookQuestionDialog
import io.legado.app.ui.book.read.ReadMenu
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.dpToPx
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.hamcrest.Matcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BookQuestionDialogTest {
    @Test
    fun choosingModelFromQuestionHeaderChangesRequestAndRemembersSelection() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val previousDefault = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val previousChoice = prefs.getString(PreferKey.aiBookQuestionModel, null)
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                val files = hashMapOf<String, String>()
                session.parseBody(files)
                val model = JsonParser.parseString(files.getValue("postData")).asJsonObject["model"].asString
                requests.add(session.uri to model)
                val reply = """{"choices":[{"delta":{"content":"合成问书回复"}}]}"""
                return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: $reply\n\ndata: [DONE]\n\n")
            }
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val now = System.currentTimeMillis() + 120000
        val origin = "http://127.0.0.1:${server.listeningPort}"
        val defaultSource = AiSource(now, "问书默认供应商", "$origin/default", model = "question-default",
            lastUpdateTime = now + 1)
        val selectedSource = AiSource(now + 1, "问书备选供应商", "$origin/selected", model = "question-other",
            lastUpdateTime = now, enabledModels = """["question-other","question-selected"]""")
        val uncheckedSource = AiSource(now + 2, "问书未勾选供应商", model = "question-unchecked",
            lastUpdateTime = now + 2, enabledModels = "[]")
        val selectedModel = "question-selected"

        fun openQuestion(scenario: ActivityScenario<SearchActivity>) {
            scenario.onActivity { activity ->
                BookQuestionDialog.newInstance("模型测试书籍", "测试作者", "local://model-test", "章节", "摘录", 0)
                    .showNow(activity.supportFragmentManager, "modelQuestionTest")
            }
        }

        try {
            appDb.aiSourceDao.insert(defaultSource, selectedSource, uncheckedSource)
            prefs.edit().putLong(PreferKey.aiSupplierId, defaultSource.id).remove(PreferKey.aiBookQuestionModel).apply()
            ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
                openQuestion(scenario)
                onView(withId(R.id.btn_model)).perform(click())
                awaitVisible(withText(selectedModel))
                onView(withId(R.id.model_list)).check { view, exception ->
                    if (exception != null) throw exception
                    val adapter = (view as RecyclerView).adapter as AgentModelAdapter
                    val suppliers = (0 until adapter.itemCount)
                        .mapNotNull { (adapter.getItem(it) as? AgentModelItem.Supplier)?.source?.id }
                    assertTrue(selectedSource.id in suppliers)
                    assertFalse(uncheckedSource.id in suppliers)
                }
                onView(withText(selectedModel)).perform(click())
                awaitVisible(withContentDescription("$selectedModel, ${context.getString(R.string.ai_source_current)}"))
                onView(withText(R.string.ok)).perform(click())
                onView(withId(R.id.btn_close)).perform(click())

                openQuestion(scenario)
                onView(withId(R.id.btn_model)).perform(click())
                awaitVisible(withContentDescription("$selectedModel, ${context.getString(R.string.ai_source_current)}"))
                onView(withText(R.string.ok)).perform(click())
                onView(withId(R.id.et_input)).perform(replaceText("这章讲了什么？"), closeSoftKeyboard())
                onView(withId(R.id.btn_send)).perform(click())

                assertEquals("/selected/chat/completions" to selectedModel, requests.poll(8, TimeUnit.SECONDS))
                assertEquals(defaultSource.id, prefs.getLong(PreferKey.aiSupplierId, 0L))
                assertEquals(defaultSource.model, appDb.aiSourceDao.get(defaultSource.id)?.model)
                assertEquals(selectedSource.model, appDb.aiSourceDao.get(selectedSource.id)?.model)
            }
        } finally {
            appDb.aiSourceDao.delete(defaultSource, selectedSource, uncheckedSource)
            prefs.edit().putLong(PreferKey.aiSupplierId, previousDefault)
                .putString(PreferKey.aiBookQuestionModel, previousChoice).apply()
            server.stop()
        }
    }

    @Test
    fun configuringThinkingEffortInQuestionModelDialogUpdatesRequestAndPreservesFormat() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val previousDefault = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val previousChoice = prefs.getString(PreferKey.aiBookQuestionModel, null)
        val bodies = LinkedBlockingQueue<String>()
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                val files = hashMapOf<String, String>()
                session.parseBody(files)
                bodies.add(files.getValue("postData"))
                val reply = """{"choices":[{"delta":{"content":"思考强度测试回复"}}]}"""
                return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: $reply\n\ndata: [DONE]\n\n")
            }
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val now = System.currentTimeMillis() + 180000
        val model = "thinking-model"
        val initialThinking = GSON.toJson(mapOf(model to AiModelThinking(mode = "default", effort = "", format = "openai")))
        val source = AiSource(
            id = now,
            name = "问书思考测试供应商",
            baseUrl = "http://127.0.0.1:${server.listeningPort}/v1",
            model = model,
            modelThinking = initialThinking,
            lastUpdateTime = now
        )
        val highLabel = context.resources.getStringArray(R.array.ai_thinking_efforts)[4]
        try {
            appDb.aiSourceDao.insert(source)
            prefs.edit().putLong(PreferKey.aiSupplierId, source.id).remove(PreferKey.aiBookQuestionModel).apply()
            ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    BookQuestionDialog.newInstance("思考测试书籍", "测试作者", "local://thinking-test", "章节", "摘录", 0)
                        .showNow(activity.supportFragmentManager, "thinkingQuestionTest")
                }
                onView(withId(R.id.btn_model)).perform(click())
                awaitVisible(withId(R.id.thinking_section))
                onView(withId(R.id.tv_thinking_value)).check(matches(withText(R.string.ai_thinking_default_short)))
                onView(withId(R.id.seek_thinking)).perform(setSeekBarProgress(5))
                awaitVisible(withText(highLabel))
                onView(withText(R.string.ok)).perform(click())

                onView(withId(R.id.et_input)).perform(replaceText("分析这一章"), closeSoftKeyboard())
                onView(withId(R.id.btn_send)).perform(click())

                val body = JsonParser.parseString(bodies.poll(8, TimeUnit.SECONDS)).asJsonObject
                assertEquals(model, body["model"].asString)
                assertEquals("high", body["reasoning_effort"].asString)
                val saved = appDb.aiSourceDao.get(source.id)!!.getModelThinking(model)
                assertEquals(AiModelThinking(mode = "enabled", effort = "high", format = "openai"), saved)
            }
        } finally {
            appDb.aiSourceDao.delete(source)
            prefs.edit().putLong(PreferKey.aiSupplierId, previousDefault)
                .putString(PreferKey.aiBookQuestionModel, previousChoice).apply()
            server.stop()
        }
    }

    private fun setSeekBarProgress(progress: Int): ViewAction = object : ViewAction {
        override fun getConstraints(): Matcher<View> = isAssignableFrom(SeekBar::class.java)
        override fun getDescription(): String = "set SeekBar progress to $progress"
        override fun perform(uiController: UiController, view: View) {
            val seekBar = view as SeekBar
            seekBar.progress = progress
            val field = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener").apply { isAccessible = true }
            val listener = field.get(seekBar) as? SeekBar.OnSeekBarChangeListener
            listener?.onStartTrackingTouch(seekBar)
            listener?.onProgressChanged(seekBar, progress, true)
            listener?.onStopTrackingTouch(seekBar)
        }
    }

    @Test
    fun unauthorizedQuestionShowsAccessErrorWithoutResending() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val previousDefault = prefs.getLong(PreferKey.aiSupplierId, 0L)
        val previousChoice = prefs.getString(PreferKey.aiBookQuestionModel, null)
        val authorization = LinkedBlockingQueue<String>()
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                authorization.add(session.headers["authorization"].orEmpty())
                return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json",
                    """{"error":{"message":"synthetic provider error"}}""")
            }
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val source = AiSource(name = "问书鉴权测试", baseUrl = "http://127.0.0.1:${server.listeningPort}",
            apiKey = "synthetic-key", model = "question-test")
        try {
            appDb.aiSourceDao.insert(source)
            prefs.edit().putLong(PreferKey.aiSupplierId, source.id).remove(PreferKey.aiBookQuestionModel).apply()
            ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    BookQuestionDialog.newInstance("鉴权测试书籍", "测试作者", "local://auth-test", "章节", "摘录", 0)
                        .showNow(activity.supportFragmentManager, "authQuestionTest")
                }
                onView(withId(R.id.et_input)).perform(replaceText("这章讲了什么？"), closeSoftKeyboard())
                onView(withId(R.id.btn_send)).perform(click())
                awaitVisible(withText("${source.name}: ${context.getString(R.string.agent_api_access_error, 401)}"))
                assertEquals("Bearer synthetic-key", authorization.poll(2, TimeUnit.SECONDS))
                assertTrue(authorization.isEmpty())
            }
        } finally {
            appDb.aiSourceDao.delete(source)
            prefs.edit().putLong(PreferKey.aiSupplierId, previousDefault)
                .putString(PreferKey.aiBookQuestionModel, previousChoice).apply()
            server.stop()
        }
    }

    private suspend fun awaitVisible(matcher: Matcher<View>) = withTimeout(5000) {
        while (true) {
            try {
                onView(matcher).check(matches(isDisplayed()))
                return@withTimeout
            } catch (_: NoMatchingViewException) {
                delay(25)
            }
        }
    }

    @Test
    fun fiveReadingButtonsFitOnNarrowScreensWithAiOnTheRight() {
        ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val menu = ReadMenu(activity)
                val width = 320.dpToPx()
                menu.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640.dpToPx(), View.MeasureSpec.EXACTLY))
                menu.layout(0, 0, width, menu.measuredHeight)
                val row = menu.findViewById<ViewGroup>(R.id.ll_floating_button)
                val buttons = listOf(R.id.fabSearch, R.id.fabAutoPage, R.id.fabReplaceRule, R.id.fabNightTheme, R.id.fabAi)
                    .map { row.findViewById<View>(it) }
                buttons.forEach {
                    assertTrue(it.measuredWidth > 0)
                    assertTrue(it.left >= 0 && it.right <= row.width)
                    assertEquals(View.VISIBLE, it.visibility)
                }
                buttons.zipWithNext().forEach { (left, right) -> assertTrue(left.right <= right.left) }
                assertEquals(activity.getString(R.string.book_question_title), buttons.last().contentDescription)
            }
        }
    }

    @Test
    fun questionDialogKeepsBookAndDraftAfterRecreationAndAvoidsKeyboard() {
        ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                BookQuestionDialog.newInstance("界面测试书籍", "测试作者", "local://ui-test", "重逢", "已读正文", 17)
                    .showNow(activity.supportFragmentManager, "questionTest")
                activity.supportFragmentManager.executePendingTransactions()
                val root = activity.supportFragmentManager.findFragmentByTag("questionTest")!!.requireView()
                assertEquals("《界面测试书籍》", root.findViewById<TextView>(R.id.tv_book).text.toString())
                assertEquals(3, root.findViewById<ViewGroup>(R.id.suggestions).childCount)
                assertEquals(3, root.findViewById<ViewGroup>(R.id.quick_actions).childCount)
                root.findViewById<EditText>(R.id.et_input).setText("尚未发送的问题")
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentByTag("questionTest") as BookQuestionDialog
                assertEquals(17, fragment.requireArguments().getInt("chapterIndex", -1))
                val root = fragment.requireView()
                assertEquals("《界面测试书籍》", root.findViewById<TextView>(R.id.tv_book).text.toString())
                assertEquals("尚未发送的问题", root.findViewById<EditText>(R.id.et_input).text.toString())
                ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
                    .setVisible(WindowInsetsCompat.Type.ime(), true).build())
                assertEquals(300, root.paddingBottom)
                assertEquals(View.GONE, root.findViewById<View>(R.id.welcome).visibility)
                root.findViewById<View>(R.id.btn_close).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                assertTrue(activity.supportFragmentManager.findFragmentByTag("questionTest") == null)
            }
        }
    }
}
