package io.legado.app.web.mcp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.ui.book.agent.ReadingTools
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class McpReadingFeatureTest {
    @Test
    fun streamableHttpReadsOneChapterFromTheBookshelfWithToken() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val reading = ReadingTools(context, shelfOnly = true)
        val server = McpHttpServer("127.0.0.1", 0, TOKEN, McpProtocol(reading, { emptySet() }, "test"))
        val uid = UUID.randomUUID().toString()
        val book = Book(bookUrl = "https://mcp-reading.example/$uid", name = "MCP 测试 $uid", origin = "mcp-test", type = BookType.text)
        val chapter = BookChapter(url = "${book.bookUrl}/1", bookUrl = book.bookUrl, title = "第一章")
        val privateBook = book.copy(bookUrl = "${book.bookUrl}/unshelved", name = "${book.name} 未入架", type = BookType.text or BookType.notShelf)
        try {
            appDb.bookDao.insert(book, privateBook)
            appDb.bookChapterDao.insert(chapter)
            BookHelp.saveText(book, chapter, "窗外的雨停了，船驶过河湾。")
            server.start()
            val url = "http://127.0.0.1:${server.listeningPort}/mcp"
            val client = OkHttpClient()
            fun request(method: String, params: String = "{}", token: String? = TOKEN, origin: String? = null) =
                client.newCall(Request.Builder().url(url)
                    .header("Accept", "application/json, text/event-stream")
                    .apply {
                        token?.let { header("Authorization", "Bearer $it") }
                        origin?.let { header("Origin", it) }
                    }
                    .post("""{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
                        .toRequestBody("application/json".toMediaType()))
                    .build()).execute()

            request("tools/list", token = null).use { assertEquals(401, it.code) }
            request("tools/list", origin = "https://browser.example").use { assertEquals(403, it.code) }
            request("initialize", """{"protocolVersion":"2025-11-25"}""").use {
                assertEquals(200, it.code)
                assertTrue(it.body.string().contains("2025-11-25"))
            }
            request("tools/call", """{"name":"list_bookshelf","arguments":{"query":"$uid"}}""").use {
                val text = extractText(it.body.string())
                assertTrue(text.contains(book.name))
                assertFalse(text.contains(privateBook.name))
            }
            request("tools/call", """{"name":"list_book_chapters","arguments":{"book":"${book.name}"}}""").use {
                assertTrue(extractText(it.body.string()).contains(chapter.title))
            }
            request("tools/call", """{"name":"read_book_content","arguments":{"book":"${book.name}","startIndex":0}}""").use {
                assertEquals(200, it.code)
                assertTrue(extractText(it.body.string()).contains("窗外的雨停了，船驶过河湾。"))
            }
            request("tools/call", """{"name":"read_book_content","arguments":{"book":"${privateBook.bookUrl}","startIndex":0}}""").use {
                assertTrue(JsonParser.parseString(it.body.string()).asJsonObject.getAsJsonObject("result")["isError"].asBoolean)
            }
        } finally {
            server.stop()
            BookHelp.delContent(book, chapter)
            appDb.bookDao.delete(book, privateBook)
        }
    }

    private fun extractText(body: String): String =
        JsonParser.parseString(body).asJsonObject.getAsJsonObject("result")
            .getAsJsonArray("content")[0].asJsonObject["text"].asString

    companion object {
        private const val TOKEN = "mcp-test-token"
    }
}
