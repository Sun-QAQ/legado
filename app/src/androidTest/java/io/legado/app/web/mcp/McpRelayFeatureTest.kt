package io.legado.app.web.mcp

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.ui.book.agent.ReadingTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Requires the test relay over ADB reverse, with an ephemeral certificate trusted only by this test. */
@RunWith(AndroidJUnit4::class)
class McpRelayFeatureTest {
    @Test
    fun phoneReadsChapterAcrossRelayAndReconnectsAfterSocketCloses() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val baseUrl = args.getString("mcpRelayTestUrl")
        val certificate = args.getString("mcpRelayTestCert")
        assumeNotNull(baseUrl, certificate)
        checkNotNull(baseUrl)
        val http = testClient(checkNotNull(certificate))
        val address = checkNotNull(McpRelayConfig.parseAddress("$baseUrl/connect"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val protocol = McpProtocol(ReadingTools(context, shelfOnly = true), { emptySet() }, "test")
        val statuses = Channel<McpRelayClient.Status>(Channel.UNLIMITED)
        val relay = McpRelayClient(McpRelayConfig.create(address, PHONE_TOKEN), protocol, http)
        val key = UUID.randomUUID().toString()
        val book = Book(bookUrl = "https://mcp-relay.example/$key", name = "中继测试 $key", type = BookType.text)
        val chapter = BookChapter(url = "${book.bookUrl}/1", bookUrl = book.bookUrl, title = "第一章")

        fun post(path: String, body: String) = http.newCall(
            Request.Builder().url("$baseUrl/$path")
                .header("Authorization", "Bearer $MCP_TOKEN")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
        ).execute()

        suspend fun expectStatus(status: McpRelayClient.Status) = withTimeout(10_000) {
            while (statuses.receive() != status) Unit
        }

        val initialize = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25"}}"""
        val read = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"read_book_content","arguments":{"book":"${book.name}","startIndex":0}}}"""
        try {
            appDb.bookDao.insert(book)
            appDb.bookChapterDao.insert(chapter)
            BookHelp.saveText(book, chapter, "月光照进阁楼，一盏旧灯亮了。")
            post("mcp", initialize).use { assertEquals(503, it.code) }
            val job = launch(Dispatchers.Default) { relay.run { statuses.trySend(it) } }
            try {
                expectStatus(McpRelayClient.Status.CONNECTED)
                post("mcp", initialize).use {
                    assertEquals(200, it.code)
                    assertTrue(it.body.string().contains("2025-11-25"))
                }
                post("mcp", read).use {
                    assertEquals(200, it.code)
                    val content = JsonParser.parseString(it.body.string()).asJsonObject
                        .getAsJsonObject("result").getAsJsonArray("content")
                    assertTrue(content[0].asJsonObject["text"].asString.contains("月光照进阁楼，一盏旧灯亮了。"))
                }
                post("test/drop", "{}").use { assertEquals(204, it.code) }
                expectStatus(McpRelayClient.Status.RECONNECTING)
                expectStatus(McpRelayClient.Status.CONNECTED)
                post("mcp", read).use { assertEquals(200, it.code) }
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            statuses.close()
            BookHelp.delContent(book, chapter)
            appDb.bookDao.delete(book)
        }
    }

    private fun testClient(encodedCertificate: String): OkHttpClient {
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
            Base64.decode(encodedCertificate, Base64.DEFAULT).inputStream()
        )
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("test-relay", certificate)
        }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }.trustManagers.single() as X509TrustManager
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        return OkHttpClient.Builder().sslSocketFactory(tls.socketFactory, manager).build()
    }

    companion object {
        private val PHONE_TOKEN = "phone_" + "a".repeat(32)
        private val MCP_TOKEN = "mcp_" + "b".repeat(32)
    }
}
