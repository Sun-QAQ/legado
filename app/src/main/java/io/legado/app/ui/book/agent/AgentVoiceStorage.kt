package io.legado.app.ui.book.agent

import android.content.Context
import android.media.MediaMetadataRetriever
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal object AgentVoiceStorage {
    private const val MAX_PARTS = 1024
    private val uuid = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")

    suspend fun synthesize(
        context: Context,
        conversationId: String,
        messageId: String,
        source: AiTtsSource,
        text: String,
        transcript: String
    ): AgentVoiceMessage {
        val directory = requireNotNull(messageDirectory(context, conversationId, messageId))
        var saved = false
        try {
            val voice = withContext(Dispatchers.IO) {
                val chunks = AgentSpeechText.chunks(text, source.isFish)
                if (chunks.isEmpty()) return@withContext AgentVoiceMessage(transcript)
                require(chunks.size <= MAX_PARTS)
                if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Voice folder unavailable")
                var durationMs = 0L
                chunks.forEachIndexed { index, chunk ->
                    val clip = clip(directory, index)
                    clip.writeBytes(AiTtsClient.synthesize(source, chunk))
                    durationMs += duration(clip)
                }
                AgentVoiceMessage(transcript, durationMs, chunks.size)
            }
            saved = voice.parts > 0
            return voice
        } finally {
            if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                directory.deleteRecursively()
            }
        }
    }

    fun clips(context: Context, conversationId: String, messageId: String, parts: Int): List<File> {
        val directory = messageDirectory(context, conversationId, messageId) ?: return emptyList()
        if (parts !in 1..MAX_PARTS) return emptyList()
        return List(parts) { clip(directory, it) }.takeIf { files -> files.all(File::isFile) }.orEmpty()
    }

    fun deleteMessage(context: Context, conversationId: String, messageId: String) {
        messageDirectory(context, conversationId, messageId)?.deleteRecursively()
    }

    fun deleteConversation(context: Context, conversationId: String) {
        conversationDirectory(context, conversationId)?.deleteRecursively()
    }

    fun deleteAll(context: Context) {
        root(context).deleteRecursively()
    }

    private fun duration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("Invalid voice duration")
        } finally {
            retriever.release()
        }
    }

    private fun clip(directory: File, index: Int) = File(directory, "$index.audio")

    private fun conversationDirectory(context: Context, id: String) =
        File(root(context), id).takeIf { uuid.matches(id) }

    private fun messageDirectory(context: Context, conversationId: String, messageId: String) =
        conversationDirectory(context, conversationId)?.let { directory ->
            File(directory, messageId).takeIf { uuid.matches(messageId) }
        }

    private fun root(context: Context) = File(context.filesDir, "ai_voice_messages")
}
