package io.legado.app.ui.book.agent

import androidx.annotation.StringRes
import com.google.gson.JsonObject
import io.legado.app.R

/**
 * Agent 工具分组（仅用于工具管理界面的分类展示与按组开关）
 */
enum class AgentToolGroup(@get:StringRes val titleRes: Int) {
    BOOKS_READING(R.string.agent_tool_group_books_reading),
    BOOK_SOURCES(R.string.agent_tool_group_book_sources),
    SOURCE_DEBUG(R.string.agent_tool_group_source_debug),
    WEB_CREATION(R.string.agent_tool_group_web_creation)
}

/**
 * Agent 工具执行上下文，由 ViewModel 提供运行时能力和状态
 */
interface AgentToolContext {
    suspend fun webSearch(query: String, count: Int, freshness: String): String

    suspend fun searchBooks(key: String, group: String, limit: Int): String

    suspend fun searchSourceRepository(query: String, limit: Int): String

    suspend fun listBookSources(keyword: String, limit: Int, withRules: Boolean): String

    suspend fun addBookToShelf(bookUrl: String): String

    suspend fun createBookSource(url: String, task: String): String

    suspend fun editBookSource(sourceUrl: String, task: String): String

    suspend fun fetchPage(url: String, method: String?, body: String?): String

    suspend fun updateBookSource(sourceJson: String): String

    suspend fun debugSourceSearch(key: String): String

    suspend fun debugSourceBookInfo(bookUrl: String): String

    suspend fun debugSourceToc(tocUrl: String, bookUrl: String?): String

    suspend fun debugSourceContent(chapterUrl: String, bookUrl: String?, tocUrl: String?): String

    suspend fun saveBookSource(): String

    suspend fun createPersona(name: String, prompt: String): String

    suspend fun createAiBook(
        type: String,
        theme: String,
        chapterCount: Int,
        wordsPerChapter: Int
    ): String

    suspend fun generateImage(prompt: String, size: String): String

    suspend fun listBookshelf(query: String, offset: Int, limit: Int): String

    suspend fun listBookChapters(bookQuery: String, offset: Int, limit: Int): String

    suspend fun readingReport(period: String): String

    suspend fun getLibraryStats(): String

    suspend fun readBookContent(bookQuery: String, startIndex: Int, count: Int, maxChars: Int): String
}

/**
 * Agent 工具：名称、描述、参数 schema 和执行函数
 */
class AgentTool(
    val name: String,
    val description: String,
    val parameters: JsonObject,
    val execute: suspend AgentToolContext.(JsonObject) -> String,
    val group: AgentToolGroup = AgentToolGroup.BOOKS_READING
) {

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("type", "function")
        add("function", JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            add("parameters", parameters.deepCopy())
        })
    }
}
