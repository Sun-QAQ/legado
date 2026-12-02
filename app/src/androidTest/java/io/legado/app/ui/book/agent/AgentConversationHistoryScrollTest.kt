package io.legado.app.ui.book.agent

import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiConversation
import io.legado.app.data.entities.AiPersona
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.widget.recycler.scroller.FastScrollRecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class AgentConversationHistoryScrollTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun scrollHandleReachesBothEndsWhenHistoryBarelyOverflows() {
        val now = System.currentTimeMillis()
        val persona = AiPersona(now, "滚动条测试人格", "合成测试")
        val contact = AgentContact(AgentContactKey(persona.id), persona.name)
        val conversations = (0 until 5).map { position ->
            AiConversation(
                UUID.randomUUID().toString(), "合成对话 ${position + 1}",
                AgentConversationCodec.encodeMessages(listOf(AgentMessage(true, "合成问题"))),
                "[]", 0, persona.id, persona.name, persona.prompt, now - position, now - position
            )
        }
        try {
            appDb.aiPersonaDao.insert(persona)
            conversations.forEach(appDb.aiConversationDao::insert)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val history = AgentConversationHistoryDialog()
                scenario.onActivity { activity ->
                    activity.openAgentChat(contact)
                    val chat = checkNotNull(activity.supportFragmentManager.findFragmentByTag(contact.key.tag))
                    history.showNow(chat.childFragmentManager, "history-scroll-test")
                }

                lateinit var list: FastScrollRecyclerView
                lateinit var handle: View
                lateinit var track: View
                instrumentation.runOnMainSync {
                    val view = history.requireView()
                    list = view.findViewById(R.id.recycler_view)
                    list.setHideScrollbar(false)
                    handle = view.findViewById(R.id.fastscroll_handle)
                    track = view.findViewById(R.id.fastscroll_track)
                }
                awaitMain { list.childCount > 0 && list.height > 0 && track.height > 0 }
                instrumentation.runOnMainSync {
                    val layout = list.layoutManager as LinearLayoutManager
                    val rowHeight = layout.getDecoratedMeasuredHeight(list.getChildAt(0))
                    val overflow = (8 * list.resources.displayMetrics.density).roundToInt()
                    val panel = list.parent as View
                    // Leave a small scroll range so using the shorter track as the viewport misplaces the handle.
                    panel.layoutParams = (panel.layoutParams as LinearLayout.LayoutParams).apply {
                        height = minOf(list.height, rowHeight * conversations.size - overflow)
                        weight = 0f
                    }
                }
                awaitMain { list.canScrollVertically(1) }
                instrumentation.runOnMainSync {
                    list.scrollBy(0, list.height)
                    assertFalse(list.canScrollVertically(1))
                    assertTrue(list.canScrollVertically(-1))
                    assertEquals(track.height.toFloat(), handle.y + handle.height, 1f)
                    list.scrollBy(0, -list.height)
                    assertFalse(list.canScrollVertically(-1))
                    assertEquals(0f, handle.y, 1f)
                }
            }
        } finally {
            conversations.forEach { appDb.aiConversationDao.delete(it.id) }
            appDb.aiPersonaDao.delete(persona.id)
        }
    }

    private fun awaitMain(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("等待历史对话滚动条超时")
    }
}
