package io.legado.app.ui.book.agent

import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.text.BreakIterator
import java.util.Locale

internal class AgentCallReply(
    private val source: AiTtsSource,
    private val play: suspend (ByteArray, String) -> Unit,
    private val onFailure: (Int) -> Unit,
    private val synthesize: suspend (String) -> ByteArray = { AiTtsClient.synthesize(source, it) }
) {
    private val completed = mutableListOf<String>()
    val heard: String get() = completed.joinToString("\n")
    val fishVoice: Boolean get() = source.isFish

    private var pipeline: Pipeline? = null
    private var receivedStreamDelta = false

    fun responseFailed(@androidx.annotation.StringRes message: Int) = onFailure(message)

    fun startStreaming(scope: CoroutineScope) {
        if (pipeline != null) return
        pipeline = Pipeline(scope)
    }

    fun appendDelta(delta: String) {
        if (delta.isEmpty()) return
        receivedStreamDelta = true
        pipeline?.append(delta)
    }

    fun flushRound() {
        pipeline?.flush()
    }

    suspend fun finishStreaming(fallbackMarkdown: String? = null): Boolean {
        val active = pipeline
        if (active == null) {
            return if (fallbackMarkdown.isNullOrBlank()) true else speak(fallbackMarkdown)
        }
        if (!receivedStreamDelta && !fallbackMarkdown.isNullOrBlank()) {
            val fallbackSentences = withContext(Dispatchers.Default) { sentences(fallbackMarkdown, source.isFish) }
            active.enqueueSentences(fallbackSentences)
        } else {
            active.flush()
        }
        return active.finish().also { pipeline = null }
    }

    fun cancelStreaming() {
        pipeline?.cancel()
        pipeline = null
    }

    suspend fun speak(markdown: String): Boolean {
        val sentences = withContext(Dispatchers.Default) { sentences(markdown, source.isFish) }
        if (sentences.isEmpty()) return true
        return supervisorScope {
            val active = Pipeline(this)
            active.enqueueSentences(sentences)
            active.finish()
        }
    }

    private data class PreparedSentence(
        val sentence: String,
        val audio: Deferred<Result<ByteArray>>
    )

    private inner class Pipeline(private val scope: CoroutineScope) {
        private val splitter = StreamSplitter(source.isFish)
        private val pendingSentences = Channel<String>(Channel.UNLIMITED)
        private val prepared = Channel<PreparedSentence>(PREFETCH_CAPACITY)
        @Volatile
        private var failed = false
        private var failureReported = false

        private val fetcher: Job = scope.launch {
            try {
                for (sentence in pendingSentences) {
                    if (failed) break
                    val audio = scope.async {
                        try {
                            Result.success(synthesize(sentence))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                    }
                    prepared.send(PreparedSentence(sentence, audio))
                }
            } finally {
                prepared.close()
            }
        }

        private val player: Job = scope.launch {
            try {
                for (item in prepared) {
                    if (failed) {
                        item.audio.cancel()
                        continue
                    }
                    val bytes = item.audio.await().getOrThrow()
                    val caption = AgentSpeechText.display(item.sentence).trim()
                    play(bytes, caption)
                    completed.add(caption)
                }
            } catch (error: CancellationException) {
                cancelRemaining()
                throw error
            } catch (_: Exception) {
                failed = true
                cancelRemaining()
                if (!failureReported) {
                    failureReported = true
                    onFailure(R.string.agent_call_playback_failed)
                }
            }
        }

        fun append(delta: String) {
            if (failed) return
            for (raw in splitter.append(delta)) {
                enqueueRaw(raw)
            }
        }

        fun flush() {
            if (failed) return
            for (raw in splitter.flush()) {
                enqueueRaw(raw)
            }
        }

        fun enqueueSentences(list: List<String>) {
            if (failed) return
            for (sentence in list) {
                pendingSentences.trySend(sentence)
            }
        }

        suspend fun finish(): Boolean {
            pendingSentences.close()
            fetcher.join()
            player.join()
            return !failed
        }

        fun cancel() {
            pendingSentences.close()
            cancelRemaining()
            player.cancel()
        }

        private fun enqueueRaw(raw: String) {
            for (sentence in sentences(raw, source.isFish)) {
                pendingSentences.trySend(sentence)
            }
        }

        private fun cancelRemaining() {
            fetcher.cancel()
            while (true) {
                val item = prepared.tryReceive().getOrNull() ?: break
                item.audio.cancel()
            }
            prepared.close()
        }
    }

    internal class StreamSplitter(private val fish: Boolean) {
        private val buffer = StringBuilder()
        private var inCodeBlock = false
        private var emittedAny = false

        fun append(delta: String): List<String> {
            if (delta.isEmpty()) return emptyList()
            buffer.append(delta)
            return drain(final = false)
        }

        fun flush(): List<String> = drain(final = true)

        private fun drain(final: Boolean): List<String> {
            val out = mutableListOf<String>()
            while (buffer.isNotEmpty()) {
                val fenceIndex = buffer.indexOf("```")
                if (inCodeBlock) {
                    if (fenceIndex >= 0) {
                        buffer.delete(0, fenceIndex + 3)
                        inCodeBlock = false
                        continue
                    }
                    if (final) {
                        buffer.setLength(0)
                    } else if (buffer.length > 2) {
                        buffer.delete(0, buffer.length - 2)
                    }
                    break
                }
                if (fenceIndex >= 0) {
                    if (fenceIndex > 0) {
                        emitChunk(buffer.substring(0, fenceIndex), out)
                    }
                    buffer.delete(0, fenceIndex + 3)
                    inCodeBlock = true
                    continue
                }

                val safeEnd = if (final) buffer.length else safeScanEnd()
                if (safeEnd <= 0) break

                val cut = findCutPoint(safeEnd, final)
                if (cut <= 0) break

                emitChunk(buffer.substring(0, cut), out)
                buffer.delete(0, cut)
            }
            return out
        }

        private fun emitChunk(raw: String, out: MutableList<String>) {
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                out.add(trimmed)
                emittedAny = true
            }
        }

        private fun safeScanEnd(): Int {
            var end = buffer.length
            // 保留末尾可能尚未完整的 ``` 代码块起始标记
            var trailingBackticks = 0
            while (trailingBackticks < end && trailingBackticks < 2 && buffer[end - 1 - trailingBackticks] == '`') {
                trailingBackticks++
            }
            end -= trailingBackticks

            // Fish 模式下保留末尾可能尚未完整的语音标签前缀（如 "[whis"）
            if (fish && end > 0) {
                val bracket = buffer.lastIndexOf('[', end - 1)
                if (bracket >= 0 && end - bracket <= MAX_FISH_TAG_LEN) {
                    val tail = buffer.substring(bracket, end)
                    if (FISH_TAG_PREFIXES.any { it.length > tail.length && it.startsWith(tail, ignoreCase = true) }) {
                        end = bracket
                    }
                }
            }
            return end
        }

        private fun findCutPoint(limit: Int, final: Boolean): Int {
            // 1. 优先按强句末标点切分（。！？!?\n，以及后接空白或中文的英文句点）
            for (i in 0 until limit) {
                val ch = buffer[i]
                if (isStrongBoundary(ch, i, limit, final)) {
                    val end = consumeTrailingClosers(i + 1, limit)
                    if (hasSpokenChars(0, end)) return end
                }
            }

            // 2. 首句为了尽快出声，达到一定字数后允许在逗号/分号/冒号处提前切出
            val softThreshold = if (!emittedAny) FIRST_CLAUSE_MIN_CHARS else LONG_CLAUSE_MAX_CHARS
            if (visibleLength(0, limit) >= softThreshold) {
                for (i in 0 until limit) {
                    val ch = buffer[i]
                    if (ch in SOFT_BREAK_CHARS && visibleLength(0, i + 1) >= FIRST_CLAUSE_MIN_CHARS) {
                        val end = consumeTrailingClosers(i + 1, limit)
                        if (hasSpokenChars(0, end)) return end
                    }
                }
            }

            // 3. 超长无标点段落按空格或长度兜底切分
            if (!final && visibleLength(0, limit) >= HARD_CLAUSE_MAX_CHARS) {
                val space = buffer.lastIndexOf(' ', limit - 1)
                if (space >= FIRST_CLAUSE_MIN_CHARS) return space + 1
                return limit
            }

            return if (final) limit else 0
        }

        private fun isStrongBoundary(ch: Char, index: Int, limit: Int, final: Boolean): Boolean = when (ch) {
            '。', '！', '？', '!', '?', '\n' -> true
            '.' -> {
                val next = if (index + 1 < limit) buffer[index + 1] else null
                when {
                    next == null -> final
                    next.isWhitespace() -> true
                    next == '"' || next == '\'' || next == ')' || next == '”' || next == '）' -> true
                    next.code > 127 -> true
                    else -> false
                }
            }
            else -> false
        }

        private fun consumeTrailingClosers(start: Int, limit: Int): Int {
            var idx = start
            while (idx < limit && buffer[idx] in TRAILING_CLOSERS) {
                idx++
            }
            return idx
        }

        private fun hasSpokenChars(start: Int, end: Int): Boolean {
            val segment = buffer.substring(start, end)
            val display = if (fish) AgentSpeechText.display(segment) else segment
            return display.any(Char::isLetterOrDigit)
        }

        private fun visibleLength(start: Int, end: Int): Int {
            val segment = buffer.substring(start, end)
            val display = if (fish) AgentSpeechText.display(segment) else segment
            return display.count { !it.isWhitespace() }
        }
    }

    companion object {
        private const val PREFETCH_CAPACITY = 2
        private const val FIRST_CLAUSE_MIN_CHARS = 8
        private const val LONG_CLAUSE_MAX_CHARS = 60
        private const val HARD_CLAUSE_MAX_CHARS = 120
        private const val MAX_FISH_TAG_LEN = 12
        private val SOFT_BREAK_CHARS = charArrayOf('，', ',', '；', ';', '：', ':')
        private val TRAILING_CLOSERS = charArrayOf('。', '！', '？', '!', '?', '”', '’', '"', '\'', '）', ')', '】', ']', '…')
        private val FISH_TAG_PREFIXES = listOf("[whisper]", "[laughing]", "[excited]", "[sad]", "[pause]", "[sigh]")

        internal fun sentences(markdown: String, fish: Boolean): List<String> =
            AgentSpeechText.chunks(markdown, fish).flatMap { paragraph ->
                val iterator = BreakIterator.getSentenceInstance(Locale.ROOT).apply { setText(paragraph) }
                buildList {
                    var start = iterator.first()
                    var end = iterator.next()
                    while (end != BreakIterator.DONE) {
                        val sentence = paragraph.substring(start, end).trim()
                        if (AgentSpeechText.display(sentence).any(Char::isLetterOrDigit)) add(sentence)
                        start = end
                        end = iterator.next()
                    }
                }
            }
    }
}
