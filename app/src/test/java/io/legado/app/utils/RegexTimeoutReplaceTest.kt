package io.legado.app.utils

import io.legado.app.exception.RegexTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RegexTimeoutReplaceTest {

    @Test
    fun `正常正则替换返回预期结果`() {
        val result = "第1章 标题\n第2章 内容".replace(Regex("第(\\d+)章"), "Chapter $1", 500L)
        assertEquals("Chapter 1 标题\nChapter 2 内容", result)
    }

    @Test
    fun `超时正则替换在超过截止时间后安全抛出异常而非阻塞`() {
        val backing = "a".repeat(500)
        val slowInput = object : CharSequence {
            override val length: Int get() = backing.length
            override fun get(index: Int): Char {
                Thread.sleep(1)
                return backing[index]
            }
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
                backing.subSequence(startIndex, endIndex)
        }
        val start = System.currentTimeMillis()
        try {
            slowInput.replace(Regex("a"), "b", 30L)
            fail("预期应抛出 RegexTimeoutException")
        } catch (e: RegexTimeoutException) {
            val elapsed = System.currentTimeMillis() - start
            assertTrue("超时中止应迅速返回，实际耗时 ${elapsed}ms", elapsed < 1000L)
        }
    }
}
