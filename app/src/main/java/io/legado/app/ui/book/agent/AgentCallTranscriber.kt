package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

internal class AgentCallTranscriptionConfig(val url: String, val model: String, val key: String) {
    fun valid(): Boolean {
        if (!url.startsWith("wss://", ignoreCase = true) || model.isBlank() || key.isBlank()) return false
        val address = ("https://" + url.substring(6)).toHttpUrlOrNull() ?: return false
        return address.username.isEmpty() && address.password.isEmpty() && address.fragment == null &&
            key.all { it.code in 33..126 }
    }

    fun save(context: Context) {
        val file = file(context)
        val stream = file.startWrite()
        try {
            stream.write(JSONObject().put("url", url).put("model", model).put("key", key)
                .toString().toByteArray())
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        file.finishWrite(stream)
    }

    companion object {
        const val DEFAULT_URL = "wss://api.openai.com/v1/realtime?intent=transcription"
        const val DEFAULT_MODEL = "gpt-live-transcribe"

        private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "agent-call-asr.json"))

        fun read(context: Context): AgentCallTranscriptionConfig {
            val stored = runCatching { JSONObject(file(context).readFully().decodeToString()) }.getOrNull()
            return AgentCallTranscriptionConfig(
                stored?.optString("url").orEmpty().ifBlank { DEFAULT_URL },
                stored?.optString("model").orEmpty().ifBlank { DEFAULT_MODEL },
                stored?.optString("key").orEmpty()
            )
        }
    }
}

/** All session state and callbacks are confined to the call's main-thread scope. */
internal class AgentCallTranscriber(
    private val scope: CoroutineScope,
    private val config: AgentCallTranscriptionConfig,
    private val partial: (String) -> Unit,
    private val complete: (String) -> Unit,
    private val failed: () -> Unit
) {
    private var socket: WebSocket? = null
    private val ready = CompletableDeferred<Unit>()
    private var turn: Turn? = null
    private val retired = ArrayDeque<String>()

    private class Turn {
        var item: String? = null
        var committed = false
        var acknowledged = false
        var finalText: String? = null
        val interim = StringBuilder()
    }

    suspend fun connect() {
        check(config.valid())
        socket = client.newWebSocket(
            Request.Builder().url(config.url).header("Authorization", "Bearer ${config.key}").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    scope.launch {
                        if (socket === webSocket) send(configuration(config.model))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    scope.launch {
                        if (socket !== webSocket) return@launch
                        val event = runCatching { JSONObject(text) }.getOrNull() ?: return@launch
                        receive(event)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    scope.launch { if (socket === webSocket) error() }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    scope.launch { if (socket === webSocket) error() }
                }
            }
        )
        withTimeout(12_000) { ready.await() }
    }

    fun begin() {
        check(turn == null)
        turn = Turn()
    }

    fun audio(frame: ShortArray) {
        if (turn?.committed != false) return
        val bytes = ByteBuffer.allocate(frame.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(frame)
        send(JSONObject().put("type", "input_audio_buffer.append")
            .put("audio", Base64.encodeToString(bytes.array(), Base64.NO_WRAP)))
    }

    fun commit() {
        val current = turn ?: return
        current.committed = true
        send(JSONObject().put("type", "input_audio_buffer.commit"))
    }

    fun clearRecording() {
        val active = turn ?: return
        if (active.committed) return
        retire(active.item)
        turn = null
        send(JSONObject().put("type", "input_audio_buffer.clear"))
    }

    fun close() {
        val previous = socket
        socket = null
        turn = null
        previous?.cancel()
    }

    private fun send(event: JSONObject) {
        val current = socket ?: return
        if (current.queueSize() > 256 * 1024 || !current.send(event.toString())) error()
    }

    private fun receive(event: JSONObject) {
        val type = event.optString("type")
        if (type == "session.updated" || type == "transcription_session.updated") {
            ready.complete(Unit)
            return
        }
        if (type == "error") {
            error()
            return
        }
        val active = turn ?: return
        val item = event.optString("item_id").takeIf(String::isNotBlank) ?: return
        if (item in retired) return
        when (type) {
            "input_audio_buffer.committed" -> if (active.committed) {
                if (active.item != null && active.item != item) {
                    retire(active.item)
                    active.interim.clear()
                    active.finalText = null
                    partial("")
                }
                active.item = item
                active.acknowledged = true
                finish(active)
            }
            "conversation.item.input_audio_transcription.delta" -> {
                if (active.item == null) active.item = item
                if (active.item == item) {
                    active.interim.append(event.optString("delta"))
                    partial(active.interim.toString())
                }
            }
            "conversation.item.input_audio_transcription.completed",
            "conversation.item.input_audio_transcription.failed" -> {
                if (active.item == null) active.item = item
                if (active.item == item) {
                    active.finalText = event.optString("transcript")
                    finish(active)
                }
            }
        }
    }

    private fun finish(active: Turn) {
        val text = active.finalText ?: return
        if (!active.acknowledged) return
        retire(active.item)
        turn = null
        complete(text)
    }

    private fun retire(item: String?) {
        if (item == null) return
        if (retired.size == 16) retired.removeFirst()
        retired.addLast(item)
    }

    private fun error() {
        if (!ready.isCompleted) ready.completeExceptionally(IOException("Call transcription unavailable"))
        else failed()
    }

    private companion object {
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()

        fun configuration(model: String) = JSONObject().put("type", "session.update").put(
            "session", JSONObject().put("type", "transcription").put(
                "audio", JSONObject().put("input", JSONObject()
                    .put("format", JSONObject().put("type", "audio/pcm").put("rate", AgentCallSpeech.SAMPLE_RATE))
                    .put("transcription", JSONObject().put("model", model))
                    .put("turn_detection", JSONObject.NULL))
            )
        )
    }
}
