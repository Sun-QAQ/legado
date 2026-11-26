package io.legado.app.web.mcp

import com.google.gson.JsonObject
import io.legado.app.ui.book.agent.AgentReadingToolContext
import io.legado.app.ui.book.agent.AgentTools
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {
    private var disabled = emptySet<String>()
    private val reading = TestReading()
    private val protocol = McpProtocol(reading, { disabled }, "test")

    @Test
    fun `initialize negotiates a supported version and notifications have no reply`() = runBlocking {
        val reply = request("initialize", """{"protocolVersion":"2025-06-18"}""")
        val result = reply.getAsJsonObject("result")
        assertEquals("test-id", reply["id"].asString)
        assertEquals("2025-06-18", result["protocolVersion"].asString)
        assertTrue(result.getAsJsonObject("capabilities").has("tools"))
        assertNull(protocol.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun `MCP lists the same read tool and honors the existing switches`() = runBlocking {
        val read = AgentTools.mcpTools(emptySet()).first { it.name == "read_book_content" }
        assertSame(AgentTools.find(read.name), read)
        AgentTools.toJsonArray()
        val definitions = request("tools/list").getAsJsonObject("result").getAsJsonArray("tools")
        val names = definitions.map { it.asJsonObject["name"].asString }
        assertEquals(
            listOf("list_bookshelf", "list_book_chapters", "read_book_content", "reading_report", "library_stats"),
            names
        )
        assertEquals(read.parameters, definitions.first { it.asJsonObject["name"].asString == read.name }
            .asJsonObject.getAsJsonObject("inputSchema"))
        val report = definitions.first { it.asJsonObject["name"].asString == "reading_report" }.asJsonObject
        assertTrue(report.getAsJsonObject("inputSchema").getAsJsonObject("properties")
            .getAsJsonObject("period").has("enum"))

        disabled = setOf(read.name)
        assertFalse(request("tools/list").getAsJsonObject("result").getAsJsonArray("tools")
            .any { it.asJsonObject["name"].asString == read.name })
        assertEquals(-32602, request("tools/call", """{"name":"read_book_content"}""").errorCode())
        assertEquals(-32602, request("tools/call", """{"name":"add_book_to_shelf"}""").errorCode())
        assertNull(reading.receivedBook)
    }

    @Test
    fun `valid reading calls share argument defaults and invalid arguments never run tools`() = runBlocking {
        val invalid = request("tools/call", """{"name":"read_book_content","arguments":{"book":"示例","startIndex":"2"}}""")
        assertEquals(-32602, invalid.errorCode())
        assertNull(reading.receivedBook)
        val reply = request("tools/call", """{"name":"read_book_content","arguments":{"book":"示例","startIndex":2}}""")
        val result = reply.getAsJsonObject("result")
        assertFalse(result["isError"].asBoolean)
        assertEquals("第 3 章正文", result.getAsJsonArray("content")[0].asJsonObject["text"].asString)
        assertEquals(ReadCall("示例", 2, 1, 0), reading.receivedBook)
        assertEquals(-32700, checkNotNull(protocol.handle("{")).errorCode())
    }

    private suspend fun request(method: String, params: String = "{}"): JsonObject =
        checkNotNull(protocol.handle("""{"jsonrpc":"2.0","id":"test-id","method":"$method","params":$params}"""))

    private fun JsonObject.errorCode(): Int = getAsJsonObject("error")["code"].asInt

    private data class ReadCall(val title: String, val index: Int, val count: Int, val maxChars: Int)

    private class TestReading : AgentReadingToolContext {
        var receivedBook: ReadCall? = null
        override suspend fun listBookshelf(query: String, offset: Int, limit: Int) = "[]"
        override suspend fun listBookChapters(bookQuery: String, offset: Int, limit: Int) = "[]"
        override suspend fun readingReport(period: String) = "{}"
        override suspend fun getLibraryStats() = "{}"

        override suspend fun readBookContent(bookQuery: String, startIndex: Int, count: Int, maxChars: Int): String {
            receivedBook = ReadCall(bookQuery, startIndex, count, maxChars)
            return "第 3 章正文"
        }
    }
}
