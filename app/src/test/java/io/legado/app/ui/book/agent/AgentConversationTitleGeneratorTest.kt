package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentConversationTitleGeneratorTest {

    @Test
    fun `shouldGenerate triggers only on first settled user and assistant turn`() {
        val firstTurn = listOf(
            AgentMessage(isUser = true, text = "帮我推荐几本科幻小说"),
            AgentMessage(isUser = false, text = "推荐《三体》和《银河帝国》。")
        )
        assertTrue(AgentConversationTitleGenerator.shouldGenerate(firstTurn))

        val streamingTurn = listOf(
            AgentMessage(isUser = true, text = "你好"),
            AgentMessage(isUser = false, text = "你好", streaming = true)
        )
        assertFalse(AgentConversationTitleGenerator.shouldGenerate(streamingTurn))

        val secondTurn = firstTurn + listOf(
            AgentMessage(isUser = true, text = "还有吗"),
            AgentMessage(isUser = false, text = "《沙丘》也很经典。")
        )
        assertFalse(AgentConversationTitleGenerator.shouldGenerate(secondTurn))
    }

    @Test
    fun `sanitize removes think tags prefixes quotes punctuation and limits length`() {
        val withThink = "<think>分析用户需求...</think>\n标题：“科幻小说推荐”！"
        assertEquals("科幻小说推荐", AgentConversationTitleGenerator.sanitize(withThink))

        val english = "Title: 'Sci-Fi Reading List'."
        assertEquals("Sci-Fi Reading List", AgentConversationTitleGenerator.sanitize(english))

        val tooLong = "这是一个非常非常非常非常非常非常非常长的对话标题应该被截断"
        assertEquals(
            AgentConversationTitleGenerator.MAX_GENERATED_TITLE_LENGTH,
            AgentConversationTitleGenerator.sanitize(tooLong)?.length
        )

        assertNull(AgentConversationTitleGenerator.sanitize("   "))
        assertNull(AgentConversationTitleGenerator.sanitize("啊"))
    }

    @Test
    fun `buildRequest builds compact chat completion payload`() {
        val request = AgentConversationTitleGenerator.buildRequest(
            model = "gpt-4o-mini",
            userMessage = "a".repeat(500),
            assistantReply = "b".repeat(600)
        )
        assertEquals("gpt-4o-mini", request.get("model").asString)
        val messages = request.getAsJsonArray("messages")
        assertEquals(2, messages.size())
        assertEquals("system", messages[0].asJsonObject.get("role").asString)
        val userContent = messages[1].asJsonObject.get("content").asString
        assertTrue(userContent.contains("用户：${"a".repeat(300)}"))
        assertTrue(userContent.contains("助手：${"b".repeat(400)}"))
    }
}
