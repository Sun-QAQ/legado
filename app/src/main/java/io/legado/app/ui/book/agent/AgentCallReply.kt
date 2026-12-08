package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiTtsSource
import io.legado.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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

    fun responseFailed(@androidx.annotation.StringRes message: Int) = onFailure(message)

    suspend fun speak(markdown: String): Boolean {
        val sentences = withContext(Dispatchers.Default) { sentences(markdown, source.isFish) }
        if (sentences.isEmpty()) return true
        return try {
            supervisorScope {
                var next = async { synthesize(sentences.first()) }
                sentences.forEachIndexed { index, sentence ->
                    val bytes = next.await()
                    val following = sentences.getOrNull(index + 1)
                    if (following != null) next = async { synthesize(following) }
                    val caption = AgentSpeechText.display(sentence).trim()
                    play(bytes, caption)
                    completed.add(caption)
                }
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            onFailure(R.string.agent_call_playback_failed)
            false
        }
    }

    companion object {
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
