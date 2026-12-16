package io.legado.app.ui.book.agent

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(UnstableApi::class)
internal class AgentCallAudio(
    private val context: Context,
    onFocusLost: () -> Unit,
    private val onRouteChanged: (Boolean) -> Unit
) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val previousMode = manager.mode
    @Suppress("DEPRECATION")
    private val previousSpeaker = manager.isSpeakerphoneOn
    private val previousDevice = if (Build.VERSION.SDK_INT >= 31) manager.communicationDevice else null
    private val focus = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributesCompat.Builder()
            .setUsage(AudioAttributesCompat.USAGE_VOICE_COMMUNICATION).build())
        .setOnAudioFocusChangeListener { if (it < 0) onFocusLost() }
        .build()
    private var player: ExoPlayer? = null
    private var ownsFocus = false
    private var speakerRequested = false
    private var deviceCallback: AudioDeviceCallback? = null

    @RequiresApi(Build.VERSION_CODES.M)
    private fun obtainDeviceCallback(): AudioDeviceCallback {
        return deviceCallback ?: object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = updateRoute()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = updateRoute()
        }.also { deviceCallback = it }
    }
    var speaker = false
        private set

    var playing = false
        private set

    fun start() {
        if (AudioManagerCompat.requestAudioFocus(manager, focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw IOException("Call audio focus unavailable")
        }
        ownsFocus = true
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        route(false)
        if (Build.VERSION.SDK_INT >= 23) {
            manager.registerAudioDeviceCallback(obtainDeviceCallback(), Handler(Looper.getMainLooper()))
        }
    }

    private fun updateRoute() {
        if (ownsFocus) runCatching { route(speakerRequested) }.onSuccess(onRouteChanged)
    }

    @Suppress("DEPRECATION")
    fun route(useSpeaker: Boolean): Boolean {
        speakerRequested = useSpeaker
        if (Build.VERSION.SDK_INT >= 31) {
            val devices = manager.availableCommunicationDevices
            val preferred = if (useSpeaker) {
                devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            } else {
                devices.firstOrNull {
                    when (it.type) {
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> true
                        else -> false
                    }
                } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            }
            if (preferred == null) manager.clearCommunicationDevice()
            else manager.setCommunicationDevice(preferred)
            speaker = manager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            manager.isSpeakerphoneOn = useSpeaker
            speaker = manager.isSpeakerphoneOn
        }
        return speaker
    }

    @SuppressLint("MissingPermission")
    suspend fun capture(onReady: () -> Unit, onFrame: suspend (ShortArray) -> Unit) = withContext(Dispatchers.IO) {
        val record = openRecorder(AgentCallSpeech.SAMPLE_RATE) ?: openRecorder(AgentCallSpeech.SAMPLE_RATE * 2)
            ?: throw IOException("Call microphone unavailable")
        var echo: AcousticEchoCanceler? = null
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echo = runCatching { AcousticEchoCanceler.create(record.audioSessionId) }.getOrNull()
                runCatching { echo?.enabled = true }
            }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("Call microphone unavailable")
            withContext(Dispatchers.Main.immediate) { onReady() }
            val frame = ShortArray(record.sampleRate / 50)
            val output = if (frame.size == AgentCallSpeech.FRAME_SAMPLES) frame else ShortArray(AgentCallSpeech.FRAME_SAMPLES)
            var offset = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = record.read(frame, offset, frame.size - offset)
                if (count <= 0) throw IOException("Call microphone read failed")
                offset += count
                if (offset == frame.size) {
                    if (output !== frame) {
                        for (index in output.indices) {
                            output[index] = ((frame[index * 2].toInt() + frame[index * 2 + 1]) / 2).toShort()
                        }
                    }
                    withContext(Dispatchers.Main.immediate) { onFrame(output) }
                    offset = 0
                }
            }
        } finally {
            runCatching { record.stop() }
            echo?.release()
            record.release()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(rate: Int): AudioRecord? {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(rate, channel, format)
        if (minimum <= 0) return null
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, channel, format,
            maxOf(minimum, rate / 50 * 2 * 4))
        if (record.state == AudioRecord.STATE_INITIALIZED) return record
        record.release()
        return null
    }

    private fun ensurePlayer(): ExoPlayer = player ?: ExoPlayer.Builder(context).build().also { playback ->
        playback.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_VOICE_COMMUNICATION)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(),
            false
        )
        player = playback
    }

    suspend fun play(bytes: ByteArray, onStarted: () -> Unit) {
        val playback = ensurePlayer()
        playing = true
        var listener: Player.Listener? = null
        try {
            playback.stop()
            playback.setMediaSource(ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }
                .createMediaSource(MediaItem.fromUri(Uri.parse("memory://call-reply"))))
            suspendCancellableCoroutine<Unit> { continuation ->
                val activeListener = object : Player.Listener {
                    private var started = false

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying && !started && playing && player === playback) {
                            started = true
                            onStarted()
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED && continuation.isActive) continuation.resume(Unit)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
                listener = activeListener
                playback.addListener(activeListener)
                playback.prepare()
                playback.play()
            }
        } finally {
            listener?.let(playback::removeListener)
            playing = false
            if (player === playback) {
                playback.stop()
                playback.clearMediaItems()
            }
        }
    }

    fun stopPlayback() {
        playing = false
        val playback = player ?: return
        playback.stop()
        playback.clearMediaItems()
    }

    @Suppress("DEPRECATION")
    fun close() {
        stopPlayback()
        player?.release()
        player = null
        if (!ownsFocus) return
        ownsFocus = false
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                deviceCallback?.let { manager.unregisterAudioDeviceCallback(it) }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                if (previousDevice == null || !manager.setCommunicationDevice(previousDevice)) {
                    manager.clearCommunicationDevice()
                }
            } else manager.isSpeakerphoneOn = previousSpeaker
            manager.mode = previousMode
        } finally {
            AudioManagerCompat.abandonAudioFocusRequest(manager, focus)
        }
    }
}
