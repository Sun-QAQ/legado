package io.legado.app.ui.book.agent

import android.os.SystemClock
import androidx.appcompat.widget.Toolbar
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import org.hamcrest.Matchers.not
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiModelConfigDialogTest {
    @Test
    fun fetchCheckAndConfigureThinkingFromSupplierManagement() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response = newFixedLengthResponse(
                Response.Status.OK, "application/json", """{"data":[{"id":"new-model"}]}"""
            )
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val source = AiSource(name = "Model configuration test", model = "old-model", enabled = false,
            baseUrl = "http://127.0.0.1:${server.listeningPort}")
        try {
            appDb.aiSourceDao.insert(source)
            ActivityScenario.launch(AiSourceManageActivity::class.java).use { scenario ->
                lateinit var dialog: AiModelConfigDialog
                scenario.onActivity { activity ->
                    activity.configureModels(source)
                    activity.supportFragmentManager.executePendingTransactions()
                    dialog = activity.supportFragmentManager.fragments.filterIsInstance<AiModelConfigDialog>().single()
                }
                await {
                    var enabled = false
                    instrumentation.runOnMainSync { enabled = dialog.requireView().findViewById<android.view.View>(R.id.btn_fetch).isEnabled }
                    enabled
                }
                onView(withId(R.id.btn_fetch)).perform(click())
                await {
                    var ready = false
                    instrumentation.runOnMainSync {
                        val list = dialog.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler_view)
                        ready = list.adapter?.itemCount == 2
                    }
                    ready
                }
                onView(withText("new-model")).check(matches(isChecked()))
                onView(withText("old-model")).perform(click()).check(matches(not(isChecked())))
                onView(withContentDescription(context.getString(R.string.ai_model_config_thinking_for, "new-model")))
                    .perform(click())
                onView(withId(R.id.tv_mode)).perform(click())
                onView(withText(context.resources.getStringArray(R.array.ai_thinking_modes)[2])).perform(click())
                scenario.onActivity {
                    val thinking = dialog.childFragmentManager.fragments.filterIsInstance<AiModelThinkingDialog>().single()
                    assertTrue(thinking.requireView().findViewById<Toolbar>(R.id.tool_bar).menu.performIdentifierAction(R.id.menu_save, 0))
                }
                assertNull(appDb.aiSourceDao.get(source.id)?.enabledModels)
                scenario.onActivity {
                    assertTrue(dialog.requireView().findViewById<Toolbar>(R.id.tool_bar).menu.performIdentifierAction(R.id.menu_save, 0))
                }
                await { appDb.aiSourceDao.get(source.id)?.enabledModels != null }
                val saved = requireNotNull(appDb.aiSourceDao.get(source.id))
                assertEquals(listOf("new-model"), saved.getConversationModels())
                assertEquals("disabled", saved.getModelThinking("new-model").mode)
            }
        } finally {
            appDb.aiSourceDao.delete(source)
            server.stop()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { "Timed out waiting for model configuration" }
            SystemClock.sleep(30)
        }
    }
}
