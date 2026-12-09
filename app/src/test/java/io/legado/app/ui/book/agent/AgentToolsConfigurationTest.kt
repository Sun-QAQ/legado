package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolsConfigurationTest {

    @Test
    fun `禁用工具会从模型声明和摘要中移除`() {
        val disabled = setOf("web_search", "generate_image")

        val json = AgentTools.toJsonArray(disabled)
        val names = json.map {
            it.asJsonObject.getAsJsonObject("function").get("name").asString
        }

        assertFalse("web_search" in names)
        assertFalse("generate_image" in names)
        assertFalse(AgentTools.overview(disabled).contains("web_search"))
        assertNull(AgentTools.find("web_search", disabled))
        assertTrue(AgentTools.infos(disabled).first { it.name == "web_search" }.enabled.not())
    }

    @Test
    fun `默认启用全部工具`() {
        assertEquals(AgentTools.infos().size, AgentTools.toJsonArray().size())
        assertTrue(AgentTools.infos().all { it.enabled })
    }

    @Test
    fun `本地阅读工具仍可用且生成请求不会改变工具定义`() {
        val readingToolNames = setOf(
            "list_bookshelf", "list_book_chapters", "read_book_content", "reading_report", "library_stats"
        )
        val names = AgentTools.toJsonArray().map {
            it.asJsonObject.getAsJsonObject("function")["name"].asString
        }
        assertTrue(names.containsAll(readingToolNames))
        val report = checkNotNull(AgentTools.find("reading_report"))
        assertTrue(report.parameters.getAsJsonObject("properties").getAsJsonObject("period").has("enum"))
    }

    @Test
    fun `工具按分组组织且覆盖全部工具无遗漏无重复`() {
        val groups = AgentTools.groupedInfos()
        assertEquals(AgentToolGroup.entries, groups.map { it.group })

        val flattened = groups.flatMap { it.tools }.map { it.name }
        assertEquals(AgentTools.infos().size, flattened.size)
        assertEquals(AgentTools.names, flattened.toSet())
        assertTrue(groups.all { it.allEnabled && it.enabledCount == it.tools.size })

        val disabled = setOf("web_search", "read_book_content")
        val groupedWithDisabled = AgentTools.groupedInfos(disabled).associateBy { it.group }
        val booksGroup = checkNotNull(groupedWithDisabled[AgentToolGroup.BOOKS_READING])
        assertFalse(booksGroup.allEnabled)
        assertEquals(booksGroup.tools.size - 1, booksGroup.enabledCount)
        val webGroup = checkNotNull(groupedWithDisabled[AgentToolGroup.WEB_CREATION])
        assertFalse(webGroup.allEnabled)
        assertEquals(webGroup.tools.size - 1, webGroup.enabledCount)
        val debugGroup = checkNotNull(groupedWithDisabled[AgentToolGroup.SOURCE_DEBUG])
        assertTrue(debugGroup.allEnabled)
    }
}
