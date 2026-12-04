package io.legado.app.ui.book.agent

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

internal data class AgentVoiceTrack(val messageId: String, val clips: List<File>)

internal class AgentVoicePlayback(
    private val context: Context,
    private val onPlaybackChanged: (String?) -> Unit,
    private val onError: () -> Unit
) {
    private var active: ExoPlayer? = null
    private var tracks = emptyList<AgentVoiceTrack>()
    private var awaitingMore = false
    var replyId: String? = null
        private set
    val firstMessageId get() = tracks.firstOrNull()?.messageId
    val messageId get() = active?.currentMediaItem?.mediaId

    fun toggle(id: String, group: String, available: List<AgentVoiceTrack>, pending: Boolean) {
        if (id == messageId) {
            active?.let { it.playWhenReady = !it.playWhenReady }
            return
        }
        release()
        if (available.firstOrNull()?.messageId != id) {
            onError()
            return
        }
        val player = ExoPlayer.Builder(context).build()
        active = player
        replyId = group
        tracks = available
        awaitingMore = pending
        player.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build(), true)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                reportPlayback(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                reportPlayback(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player === active && playbackState == Player.STATE_ENDED && !awaitingMore) release()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== active) return
                release()
                onError()
            }
        })
        player.setMediaItems(mediaItems(available))
        player.prepare()
        player.play()
    }

    fun update(available: List<AgentVoiceTrack>, pending: Boolean) {
        val player = active ?: return
        if (available.take(tracks.size) != tracks) {
            release()
            return
        }
        val appended = available.drop(tracks.size)
        val ended = player.playbackState == Player.STATE_ENDED
        awaitingMore = pending
        tracks = available
        if (appended.isNotEmpty()) {
            val nextIndex = player.mediaItemCount
            player.addMediaItems(mediaItems(appended))
            if (ended) player.seekTo(nextIndex, 0)
        } else if (ended && !pending) {
            release()
        }
    }

    private fun mediaItems(tracks: List<AgentVoiceTrack>): List<MediaItem> = tracks.flatMap { track ->
        track.clips.map { clip ->
            MediaItem.Builder().setUri(Uri.fromFile(clip)).setMediaId(track.messageId).build()
        }
    }

    private fun reportPlayback(player: ExoPlayer) {
        if (player === active) onPlaybackChanged(messageId.takeIf { player.playWhenReady })
    }

    fun release() {
        val player = active ?: return
        active = null
        replyId = null
        tracks = emptyList()
        awaitingMore = false
        player.release()
        onPlaybackChanged(null)
    }
}
