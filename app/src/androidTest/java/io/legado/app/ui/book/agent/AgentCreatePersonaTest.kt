package io.legado.app.ui.book.agent

import android.app.Application
import android.os.SystemClock
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.children
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class AgentCreatePersonaTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun modelCanReadLocalNovelAndCreateAContactInTheLastToolRound() = runBlocking<Unit> {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val previousShowAi = prefs.getBoolean(PreferKey.showAi, true)
        val personaId = System.currentTimeMillis() + 60000
        val key = UUID.randomUUID().toString().take(8)
        val file = File(context.cacheDir, "persona-novel-$key.txt")
        val book = Book(
            bookUrl = file.absolutePath, name = "合成小说$key", author = "合成作者",
            originName = file.name, type = BookType.local or BookType.text, charset = "UTF-8"
        )
        val name = "灯塔的阿澜$key"
        val prompt = "你是小说中的阿澜，沉着的灯塔守护人。说话简短，会用海况解释自己的决定。"
        val chapterText = "阿澜在暴风中点亮了灯塔，只说了一句：风向变了，先带人靠岸。"
        val textFile = "灯塔\n$chapterText".toByteArray(Charsets.UTF_8)
        val chapter = BookChapter(
            bookUrl = book.bookUrl, url = "$key/1", index = 0, title = "灯塔",
            start = 0L, end = textFile.size.toLong()
        )
        val server = PersonaModelServer(book.bookUrl, name, prompt)
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        val supplier = AiSource(personaId, "合成供应商", "http://127.0.0.1:${server.listeningPort}", model = "fixture")
        val store = ViewModelStore()
        val agent = AgentViewModel(context.applicationContext as Application, restoreLatestConversation = false)
        store.put("create-persona-test", agent)

        try {
            file.writeBytes(textFile)
            appDb.bookDao.insert(book)
            appDb.bookChapterDao.insert(chapter)
            appDb.aiSourceDao.insert(supplier)
            AgentModelPreferences.select(context, personaId, supplier.id, supplier.model)
            AgentToolPreferences.setAllEnabled(context, personaId, true)
            prefs.edit().putBoolean(PreferKey.showAi, true).apply()

            withContext(Dispatchers.Main) {
                agent.selectPersona(personaId, "合成阅读助手", "你是合成阅读助手。")
                agent.send("阅读《${book.name}》的第一章，把阿澜创建成一个可以聊天的人格。")
            }
            withTimeout(10000) { agent.waiting.first { !it } }
            assertEquals(3, server.requests.size)
            val tools = server.requests.first().getAsJsonArray("tools")
            assertTrue(tools.any { it.asJsonObject.getAsJsonObject("function").get("name").asString == AgentTools.CREATE_PERSONA })
            val messages = server.requests.last().getAsJsonArray("messages")
            assertTrue(messages[0].asJsonObject.get("content").asString.startsWith("你是合成阅读助手。"))
            val toolResults = messages.map { it.asJsonObject }
                .filter { it.get("role").asString == "tool" }
                .map { it.get("content").asString }
            assertTrue(toolResults.joinToString("\n"), toolResults.any { it.contains(chapterText) })
            assertEquals(context.getString(R.string.agent_create_persona_done, name), agent.messages.value.last().text)
            assertEquals(personaId, agent.currentPersonaId.value)
            val createdId = checkNotNull(appDb.aiPersonaDao.findMatchingId(name, prompt))
            assertNotNull(appDb.aiPersonaDao.get(createdId))

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity {
                    activity = it
                    it.findViewById<BottomNavigationView>(R.id.bottom_navigation_view).selectedItemId = R.id.menu_ai
                }
                awaitMain { activity.findViewById<EditText>(R.id.contact_search) != null }
                instrumentation.runOnMainSync { activity.findViewById<EditText>(R.id.contact_search).setText(name) }
                val contacts = { activity.findViewById<RecyclerView>(R.id.contacts) }
                awaitMain {
                    contacts().children.any { it.findViewById<TextView>(R.id.contact_name).text.toString() == name }
                }
                scenario.onActivity {
                    contacts().children.first { row ->
                        row.findViewById<TextView>(R.id.contact_name).text.toString() == name
                    }.performClick()
                    val fragment = checkNotNull(it.supportFragmentManager.findFragmentByTag(AgentContactKey(createdId).tag))
                    assertEquals(createdId, ViewModelProvider(fragment)[AgentViewModel::class.java].currentPersonaId.value)
                }
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
            appDb.aiPersonaDao.findMatchingId(name, prompt)?.let(appDb.aiPersonaDao::delete)
            appDb.aiSourceDao.delete(supplier)
            file.delete()
            appDb.bookDao.delete(book)
            val restored = prefs.edit().putLong(PreferKey.aiPersonaId, previousPersona)
                .putBoolean(PreferKey.showAi, previousShowAi)
                .remove("${PreferKey.aiPersonaModel}.$personaId")
                .remove("${PreferKey.aiPersonaDisabledTools}.$personaId")
                .commit()
            server.stop()
            assertTrue(restored)
        }
    }

    @Test
    fun rejectsBlankSettingsAndConcurrentRetriesSaveOnlyOnePersona() = runBlocking<Unit> {
        val context = instrumentation.targetContext
        val agent = AgentViewModel(context.applicationContext as Application, restoreLatestConversation = false)
        val name = "合成重试${UUID.randomUUID()}"
        val prompt = "你是一个耐心的档案员。"
        try {
            val invalid = runCatching { agent.createPersona(name, " ") }
            assertTrue(invalid.isFailure)
            assertNull(appDb.aiPersonaDao.findMatchingId(name, ""))
            val results = coroutineScope {
                val first = async { agent.createPersona(name, prompt) }
                val retry = async { agent.createPersona(" $name ", " $prompt ") }
                setOf(first.await(), retry.await())
            }
            assertEquals(setOf(
                context.getString(R.string.agent_create_persona_done, name),
                context.getString(R.string.agent_create_persona_exists, name)
            ), results)
            assertEquals(1, appDb.aiPersonaDao.all.count { it.name == name })
        } finally {
            appDb.aiPersonaDao.all.filter { it.name == name }.forEach { appDb.aiPersonaDao.delete(it.id) }
        }
    }

    private fun awaitMain(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("等待新建人格出现在 AI 联系人列表超时")
    }

    private class PersonaModelServer(
        private val bookUrl: String,
        private val name: String,
        private val prompt: String
    ) : NanoHTTPD("127.0.0.1", 0) {
        val requests = CopyOnWriteArrayList<JsonObject>()

        override fun serve(session: IHTTPSession): Response {
            val files = hashMapOf<String, String>()
            session.parseBody(files)
            requests.add(JsonParser.parseString(files.getValue("postData")).asJsonObject)
            val arguments = JsonObject()
            val tool = when (requests.size) {
                1 -> "list_book_chapters".also { arguments.addProperty("book", bookUrl) }
                2 -> "read_book_content".also {
                    arguments.addProperty("book", bookUrl)
                    arguments.addProperty("startIndex", 0)
                }
                3 -> AgentTools.CREATE_PERSONA.also {
                    arguments.addProperty("name", name)
                    arguments.addProperty("prompt", prompt)
                }
                else -> error("Unexpected model request")
            }
            val call = JsonObject().apply {
                addProperty("index", 0)
                addProperty("id", "call-${requests.size}")
                addProperty("type", "function")
                add("function", JsonObject().apply {
                    addProperty("name", tool)
                    addProperty("arguments", arguments.toString())
                })
            }
            val chunk = JsonObject().apply {
                add("choices", JsonArray().apply {
                    add(JsonObject().apply {
                        add("delta", JsonObject().apply { add("tool_calls", JsonArray().apply { add(call) }) })
                    })
                })
            }
            return newFixedLengthResponse(Response.Status.OK, "text/event-stream", "data: $chunk\n\ndata: [DONE]\n\n")
        }
    }
}
