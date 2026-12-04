package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSpeechTextTest {
    @Test
    fun fishTagsAreHiddenInSplitDeltasAndFinalText() {
        val stream = AgentSpeechText.FishStream()
        assertEquals("你好，", stream.append("你好，[whi"))
        assertEquals("轻一点。", stream.append("sper]轻一点。"))
        assertEquals("[下一步]", stream.append("[下一步]"))
        assertEquals("你好，轻一点。[下一步]", AgentSpeechText.display("你好，[whisper]轻一点。[下一步]"))
        assertTrue(AgentSpeechText.fishInstructions.contains("[whisper]"))
    }

    @Test
    fun synthesisReadsProseAndKeepsFishTags() {
        val markdown = """
            ## [excited]你好

            **来看**[文档](https://example.org/guide)，https://example.org。

            ![封面](https://example.org/image.png)

            ~~~js
            console.log("ignore")
            ~~~
        """.trimIndent()
        assertEquals(listOf("[excited]你好 来看文档，。"), AgentSpeechText.chunks(markdown, fish = true))
        assertTrue(AgentSpeechText.chunks("[pause]", fish = true).isEmpty())
        assertEquals(listOf("普通文字"), AgentSpeechText.chunks("**普通文字**", fish = false))
    }

    @Test
    fun longRepliesKeepAllTextAndDoNotSplitTagsOrSurrogatePairs() {
        val markdown = "一".repeat(297) + "[whisper]" + "段".repeat(290) + "🐟继续"
        val chunks = AgentSpeechText.chunks(markdown, fish = true)
        assertTrue(chunks.size > 1)
        assertEquals(markdown, chunks.joinToString(""))
        chunks.forEach {
            assertTrue(it.length <= 300)
            assertFalse(it.last().isHighSurrogate())
        }
        assertTrue(chunks.any { it.startsWith("[whisper]") })
    }

    @Test
    fun fishChunksPreferSentenceBoundaries() {
        val first = "甲".repeat(180) + "。"
        val second = "乙".repeat(180) + "。"
        assertEquals(listOf(first, second), AgentSpeechText.chunks(first + second, fish = true))
        assertEquals(listOf(first + second), AgentSpeechText.chunks(first + second, fish = false))
    }
}
