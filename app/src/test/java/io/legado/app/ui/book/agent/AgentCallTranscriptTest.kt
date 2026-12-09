package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCallTranscriptTest {
    @Test
    fun `user partial updates draft in place and commit settles it`() {
        val transcript = AgentCallTranscript()

        val first = transcript.updateUserPartial("帮我找")
        assertEquals(1, first.size)
        assertEquals(AgentCallCaptionItem.Role.USER, first[0].role)
        assertEquals("帮我找", first[0].text)
        assertTrue(first[0].live)

        val second = transcript.updateUserPartial("帮我找一本短篇小说")
        assertEquals(1, second.size)
        assertEquals(first[0].id, second[0].id)
        assertEquals("帮我找一本短篇小说", second[0].text)
        assertTrue(second[0].live)

        val committed = transcript.commitUser("帮我找一本短篇小说。")
        assertEquals(1, committed.size)
        assertEquals(first[0].id, committed[0].id)
        assertEquals("帮我找一本短篇小说。", committed[0].text)
        assertFalse(committed[0].live)
    }

    @Test
    fun `assistant sentences in the same turn merge and multi turn history stays intact`() {
        val transcript = AgentCallTranscript()
        transcript.commitUser("推荐一本书。")

        val s1 = transcript.appendAssistantSentence(turnId = 1L, sentence = "先推荐短篇。")
        assertEquals(2, s1.size)
        assertEquals("先推荐短篇。", s1[1].text)
        assertTrue(s1[1].live)

        val s2 = transcript.appendAssistantSentence(turnId = 1L, sentence = "通勤刚好读完。")
        assertEquals(2, s2.size)
        assertEquals(s1[1].id, s2[1].id)
        assertEquals("先推荐短篇。通勤刚好读完。", s2[1].text)

        val afterInterrupt = transcript.onUserSpeechStarted()
        assertEquals(2, afterInterrupt.size)
        assertFalse(afterInterrupt[1].live)

        transcript.commitUser("还有吗？")
        val nextTurn = transcript.appendAssistantSentence(turnId = 2L, sentence = "还有科幻集。")
        assertEquals(4, nextTurn.size)
        assertEquals(
            listOf("推荐一本书。", "先推荐短篇。通勤刚好读完。", "还有吗？", "还有科幻集。"),
            nextTurn.map(AgentCallCaptionItem::text)
        )
    }

    @Test
    fun `english sentences join with a space while chinese sentences join directly`() {
        assertEquals("Hello world. Next sentence.", AgentCallTranscript.joinSentence("Hello world.", "Next sentence."))
        assertEquals("第一句。第二句。", AgentCallTranscript.joinSentence("第一句。", "第二句。"))
    }

    @Test
    fun `canceling draft or empty commit preserves prior history`() {
        val transcript = AgentCallTranscript()
        transcript.commitUser("第一轮提问")
        transcript.appendAssistantSentence(turnId = 1L, sentence = "第一轮回答")
        transcript.finishAssistant(turnId = 1L)

        transcript.updateUserPartial("说到一半")
        val afterCancel = transcript.cancelUserDraft()
        assertEquals(2, afterCancel.size)
        assertEquals(listOf("第一轮提问", "第一轮回答"), afterCancel.map(AgentCallCaptionItem::text))

        transcript.updateUserPartial("杂音")
        val afterBlankCommit = transcript.commitUser("   ")
        assertEquals(2, afterBlankCommit.size)
    }
}
