package io.legado.app.ui.book.agent

import android.content.Context
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/** Shared by the in-app agent and the MCP tool server. */
internal class ReadingTools(
    private val context: Context,
    private val shelfOnly: Boolean = false
) : AgentReadingToolContext {
    private val provider = ReadingContextProvider()

    override suspend fun listBookshelf(query: String, offset: Int, limit: Int): String = withContext(Dispatchers.IO) {
        val keyword = query.trim()
        val books = appDb.bookDao.flowByGroup(BookGroup.IdAll).first().filter {
            keyword.isEmpty() || it.name.contains(keyword, ignoreCase = true) || it.author.contains(keyword, ignoreCase = true)
        }
        bookPage("books", books, offset, limit) { _, book ->
            mapOf("book" to book.name, "author" to book.author)
        }
    }

    override suspend fun listBookChapters(bookQuery: String, offset: Int, limit: Int): String = withContext(Dispatchers.IO) {
        val book = requireBook(bookQuery)
        val chapters = provider.getBookChapters(book)
        bookPage("chapters", chapters, offset, limit) { index, chapter ->
            mapOf("index" to index, "title" to chapter.title, "isVolume" to chapter.isVolume)
        }
    }

    override suspend fun readingReport(period: String): String =
        withContext(Dispatchers.IO) { ReadingReport.build(period) }

    override suspend fun getLibraryStats(): String =
        withContext(Dispatchers.IO) { LibraryStats.build() }

    override suspend fun readBookContent(bookQuery: String, startIndex: Int, count: Int, maxChars: Int): String =
        readBook(bookQuery, startIndex, count, maxChars).text

    suspend fun readBook(bookQuery: String, startIndex: Int, count: Int, maxChars: Int): ChapterRead =
        withContext(Dispatchers.IO) {
            val book = requireBook(bookQuery)
            val chapters = provider.getBookChapters(book)
            val from = startIndex.coerceAtLeast(0)
            if (from >= chapters.size) {
                throw NoStackTraceException(context.getString(R.string.agent_book_no_chapters, book.name))
            }
            val to = (from + count.coerceIn(1, 20) - 1).coerceAtMost(chapters.lastIndex)
            val selected = chapters.subList(from, to + 1).filterNot { it.isVolume }
            if (selected.isEmpty()) throw NoStackTraceException(context.getString(R.string.agent_book_no_content))
            val source = if (book.isLocal) null else appDb.bookSourceDao.getBookSource(book.origin)
            val content = selected.map { chapter ->
                val next = chapters.getOrNull(chapter.index + 1)
                val text = provider.getChapterText(book, chapter, next, source)
                    ?: context.getString(R.string.agent_book_content_missing)
                "【第${chapter.index + 1}章 ${chapter.title}】\n$text"
            }.joinToString("\n\n")
            val budget = if (shelfOnly) {
                maxChars.takeIf { it > 0 }?.coerceAtMost(MAX_MCP_CHARS) ?: MAX_MCP_CHARS
            } else maxChars
            val truncated = budget > 0 && content.length > budget
            val finalContent = if (truncated) content.take(budget) + "\n\n（内容过长，已截断至前${budget}字）" else content
            val result = "书名：《${book.name}》 作者：${book.author}，全书共${chapters.size}章，" +
                "已返回第${from + 1}章到第${to + 1}章（共${selected.size}章）：\n\n$finalContent"
            ChapterRead(
                result,
                finalContent.length,
                ChapterContext(
                    bookUrl = book.bookUrl,
                    bookName = book.name,
                    author = book.author,
                    chapters = selected.map { ChapterReference(it.index, it.title, it.url) },
                    truncated = truncated,
                    contentHash = AgentContextManager.hash(result)
                )
            )
        }

    private suspend fun requireBook(query: String): Book =
        resolveBook(query) ?: throw NoStackTraceException(context.getString(R.string.agent_book_not_found))

    private suspend fun resolveBook(query: String): Book? {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return null
        appDb.bookDao.getBook(trimmed)?.takeIf(::canRead)?.let { return it }
        val name = trimmed.substringBefore(",").trim()
        val author = trimmed.substringAfter(",", "").trim()
        if (name.isBlank()) return null
        if (author.isNotBlank()) {
            appDb.bookDao.getBook(name, author)?.takeIf(::canRead)?.let { return it }
        }
        val candidates = appDb.bookDao.flowSearch(name).firstOrNull().orEmpty().filter(::canRead)
        return candidates.firstOrNull { it.name == name } ?: candidates.firstOrNull()
    }

    private fun canRead(book: Book) = !shelfOnly || !book.isNotShelf

    private fun <T> bookPage(
        key: String, items: List<T>, offset: Int, limit: Int, transform: (Int, T) -> Map<String, Any>
    ): String {
        val first = offset.coerceIn(0, items.size)
        val end = (first + limit.coerceIn(1, 100)).coerceAtMost(items.size)
        val page = (first until end).map { index -> transform(index, items[index]) }
        return GSON.toJson(mapOf(key to page, "total" to items.size, "nextOffset" to end.takeIf { it < items.size }))
    }

    data class ChapterRead(val text: String, val contentLength: Int, val context: ChapterContext)

    companion object {
        private const val MAX_MCP_CHARS = 50_000
    }
}
