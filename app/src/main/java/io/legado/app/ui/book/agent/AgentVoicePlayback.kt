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

internal class AgentVoicePlayback(
    private val context: Context,
    private val onPlaybackChanged: (String?) -> Unit,
    private val onError: () -> Unit
) {
    private var active: ExoPlayer? = null
    var messageId: String? = null
        private set

    fun toggle(id: String, clips: List<File>) {
        if (id == messageId) {
            active?.let { it.playWhenReady = !it.playWhenReady }
            return
        }
        release()
        if (clips.isEmpty()) {
            onError()
            return
        }
        val player = ExoPlayer.Builder(context).build()
        active = player
        messageId = id
        player.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build(), true)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (player === active) onPlaybackChanged(id.takeIf { playWhenReady })
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player === active && playbackState == Player.STATE_ENDED) release()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== active) return
                release()
                onError()
            }
        })
        player.setMediaItems(clips.map { MediaItem.fromUri(Uri.fromFile(it)) })
        player.prepare()
        player.play()
    }

    fun release() {
        val player = active ?: return
        active = null
        messageId = null
        player.release()
        onPlaybackChanged(null)
    }
}
