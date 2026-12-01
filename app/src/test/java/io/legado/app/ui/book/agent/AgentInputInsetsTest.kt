package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentInputInsetsTest {

    @Test
    fun `聊天输入栏避让键盘与系统导航栏`() {
        assertEquals(
            1010,
            resolveAgentInputBottomMargin(
                imeHeight = 1000,
                navigationBarHeight = 80,
                bottomBarOffset = 10,
                keyboardGap = 10
            )
        )
        assertEquals(
            90,
            resolveAgentInputBottomMargin(
                imeHeight = 0,
                navigationBarHeight = 80,
                bottomBarOffset = 10,
                keyboardGap = 10
            )
        )
        assertEquals(
            90,
            resolveAgentInputBottomMargin(
                imeHeight = 50,
                navigationBarHeight = 80,
                bottomBarOffset = 10,
                keyboardGap = 10
            )
        )
    }
}
