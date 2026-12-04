package io.legado.app.ui.book.agent

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class AgentVoiceReply(val source: AiTtsSource, val text: String)

internal object AgentSpeechPlayer {
    suspend fun play(context: Context, reply: AgentVoiceReply) {
        val chunks = withContext(Dispatchers.Default) {
            AgentSpeechText.chunks(reply.text, reply.source.isFish)
        }
        for (chunk in chunks) {
            val audio = AiTtsClient.synthesize(reply.source, chunk)
            val file = File.createTempFile("agent-tts-", ".audio", context.cacheDir)
            try {
                withContext(Dispatchers.IO) { file.writeBytes(audio) }
                playFile(context, file)
            } finally {
                file.delete()
            }
        }
    }

    private suspend fun playFile(context: Context, file: File) {
        val player = ExoPlayer.Builder(context).build()
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                player.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(), true)
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED && continuation.isActive) continuation.resume(Unit)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                })
                player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
                player.prepare()
                player.play()
            }
        } finally {
            player.release()
        }
    }
}
