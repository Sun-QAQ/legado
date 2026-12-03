package io.legado.app.ui.book.agent

import android.animation.ValueAnimator
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.data.entities.SearchBook
import io.legado.app.databinding.ItemAgentReplyBinding
import io.legado.app.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 使用合成回复验证滚动与局部刷新，不发送真实 AI 请求或修改会话。 */
@RunWith(AndroidJUnit4::class)
class AgentStreamingRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun waitingDotsPulseBeforeTextAndReappearWhileAToolRuns() {
        lateinit var list: RecyclerView
        lateinit var adapter: AgentAdapter
        val waiting = AgentMessage(streaming = true, id = "reply", awaitingText = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                list = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    itemAnimator = null
                }
                adapter = createAdapter(activity)
                list.adapter = adapter
                activity.setContentView(list)
                adapter.setItems(listOf(waiting))
            }
            try {
                awaitMain { lastBinding(list)?.replyIndicator?.isShown == true }
                var initialAlpha = emptyList<Float>()
                instrumentation.runOnMainSync {
                    val indicator = lastBinding(list)!!.replyIndicator
                    assertEquals(listOf("。", "。", "。"), visibleTexts(indicator))
                    initialAlpha = indicator.children.map { it.alpha }.toList()
                }
                if (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()) {
                    awaitMain { lastBinding(list)!!.replyIndicator.children.map { it.alpha }.toList() != initialAlpha }
                }
                val partial = waiting.copy(text = "先查询书籍", awaitingText = false)
                instrumentation.runOnMainSync { adapter.setItems(listOf(partial)) }
                awaitMain {
                    lastBinding(list)?.let { it.tvMessage.text.toString() == partial.text && !it.replyIndicator.isShown } == true
                }
                instrumentation.runOnMainSync { adapter.setItems(listOf(partial.copy(awaitingText = true))) }
                awaitMain {
                    lastBinding(list)?.let { it.tvMessage.text.toString() == partial.text && it.replyIndicator.isShown } == true
                }
                instrumentation.runOnMainSync {
                    adapter.setItems(listOf(partial.copy(text = "查询完成", streaming = false)))
                }
                awaitMain {
                    lastBinding(list)?.let { it.tvMessage.text.toString() == "查询完成" && !it.replyIndicator.isShown } == true
                }
            } finally {
                instrumentation.runOnMainSync { list.adapter = null }
            }
        }
    }

    @Test
    fun stepsStayHiddenWhileStreamingAndWhenDisplayingCompletedReplies() {
        lateinit var list: RecyclerView
        lateinit var adapter: AgentAdapter
        val question = AgentMessage(true, "合成问题")
        val step = AgentStep("test", "合成工具步骤")
        val reply = AgentMessage(text = "开始回复", steps = listOf(step), streaming = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                list = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    itemAnimator = null
                }
                adapter = createAdapter(activity)
                list.adapter = adapter
                activity.setContentView(list)
                adapter.setItems(listOf(question, AgentMessage(steps = listOf(step), placeholder = true)))
            }
            try {
                instrumentation.runOnMainSync {
                    assertEquals(1, adapter.itemCount)
                    adapter.setItems(listOf(question, reply))
                }
                awaitMain { lastBinding(list)?.tvMessage?.text?.toString() == reply.text }
                instrumentation.runOnMainSync {
                    assertEquals(listOf(reply.text), visibleTexts(lastBinding(list)!!.root))
                    adapter.updateLastText("回复分片")
                }
                awaitMain { lastBinding(list)?.tvMessage?.text?.toString() == "回复分片" }
                instrumentation.runOnMainSync {
                    assertEquals(listOf("回复分片"), visibleTexts(lastBinding(list)!!.root))
                    adapter.setItems(listOf(question, reply.copy(
                        text = "完整回复", steps = listOf(step.copy(state = AgentStepState.DONE)), streaming = false
                    )))
                }
                awaitMain { lastBinding(list)?.tvMessage?.text?.toString() == "完整回复" }
                instrumentation.runOnMainSync {
                    assertEquals(listOf("完整回复"), visibleTexts(lastBinding(list)!!.root))
                }
            } finally {
                instrumentation.runOnMainSync { list.adapter = null }
            }
        }
    }

    @Test
    fun streamingKeepsHistoryPositionAndDisplaysFinalText() {
        lateinit var list: RecyclerView
        lateinit var adapter: AgentAdapter
        lateinit var scrolling: AgentAutoScroll
        val history = List(30) { index -> AgentMessage(index % 2 == 0, "历史消息 $index\n".repeat(4)) }
        var reply = AgentMessage(
            text = "**初始回复**\n\n" + "正文内容\n".repeat(10),
            steps = listOf(AgentStep("test", "合成测试")),
            streaming = true
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                list = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity).apply { stackFromEnd = true }
                    itemAnimator = null
                }
                adapter = createAdapter(activity)
                list.adapter = adapter
                activity.setContentView(list)
                scrolling = AgentAutoScroll(list)
                adapter.setItems(history + reply)
            }
            try {
                awaitMain { lastBinding(list)?.tvMessage?.text?.contains("初始回复") == true && !list.canScrollVertically(1) }
                repeat(20) { index ->
                    instrumentation.runOnMainSync { adapter.updateLastText(reply.text + "追加 $index\n") }
                    SystemClock.sleep(10)
                }
                awaitMain { lastBinding(list)?.tvMessage?.text?.contains("追加 19") == true && !list.canScrollVertically(1) }

                var fullHeight = 0
                instrumentation.runOnMainSync {
                    fullHeight = list.height
                    list.updateLayoutParams { height = fullHeight / 2 }
                }
                awaitMain { list.height == fullHeight / 2 && !list.canScrollVertically(1) }
                instrumentation.runOnMainSync { list.updateLayoutParams { height = MATCH_PARENT } }
                awaitMain { list.height == fullHeight && !list.canScrollVertically(1) }

                instrumentation.runOnMainSync { list.smoothScrollBy(0, -list.height * 2) }
                awaitMain { list.scrollState == RecyclerView.SCROLL_STATE_IDLE && list.canScrollVertically(1) }
                var firstPosition = 0
                var firstTop = 0
                instrumentation.runOnMainSync {
                    val manager = list.layoutManager as LinearLayoutManager
                    firstPosition = manager.findFirstVisibleItemPosition()
                    firstTop = manager.findViewByPosition(firstPosition)!!.top
                    reply = reply.copy(text = reply.text + "很长的新增内容\n".repeat(60))
                    adapter.updateLastText(reply.text)
                    adapter.setItems(history + reply.copy(steps = listOf(reply.steps.single().copy(state = AgentStepState.DONE))))
                    scrolling.requestScroll()
                }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(200)
                instrumentation.runOnMainSync {
                    val manager = list.layoutManager as LinearLayoutManager
                    assertEquals(firstPosition, manager.findFirstVisibleItemPosition())
                    assertEquals(firstTop, manager.findViewByPosition(firstPosition)!!.top)
                    scrolling.followLatest()
                    reply = reply.copy(text = "**最终全文**\n\n" + "完整内容\n".repeat(30), streaming = false)
                    adapter.setItems(history + reply)
                }
                awaitMain { lastBinding(list)?.tvMessage?.text?.startsWith("最终全文") == true && !list.canScrollVertically(1) }
                instrumentation.runOnMainSync {
                    assertTrue(lastBinding(list)!!.tvMessage.text.toString().endsWith("完整内容"))
                }
            } finally {
                instrumentation.runOnMainSync {
                    scrolling.dispose()
                    list.adapter = null
                }
            }
        }
    }

    private fun createAdapter(activity: MainActivity) = AgentAdapter(activity, object : AgentAdapter.CallBack {
        override fun openBook(book: SearchBook) = Unit
        override fun onLoadMore() = Unit
        override fun importBookSource(source: SourceRepositoryItem) = Unit
        override fun openGeneratedImage(path: String) = Unit
    })

    private fun lastBinding(list: RecyclerView): ItemAgentReplyBinding? {
        val holder = list.findViewHolderForAdapterPosition((list.adapter?.itemCount ?: 0) - 1)
        return (holder as? ItemViewHolder)?.binding as? ItemAgentReplyBinding
    }

    private fun visibleTexts(view: View): List<String> {
        if (view.visibility != View.VISIBLE) return emptyList()
        return when (view) {
            is TextView -> listOf(view.text.toString())
            is ViewGroup -> view.children.flatMap { visibleTexts(it).asSequence() }.toList()
            else -> emptyList()
        }
    }

    private fun awaitMain(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("等待流式布局完成超时")
    }
}
