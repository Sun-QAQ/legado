package io.legado.app.ui.book.agent

import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** All session state and callbacks are confined to the call's main-thread scope. */
internal class AgentCallTranscriber(
    private val scope: CoroutineScope,
    private val config: AgentCallTranscriptionConfig,
    private val partial: (String) -> Unit,
    private val complete: (String) -> Unit,
    private val failed: () -> Unit
) {
    private var socket: WebSocket? = null
    private var httpCall: Call? = null
    private var httpClosed = false
    private val ready = CompletableDeferred<Unit>()
    private var turn: Turn? = null
    private val retired = ArrayDeque<String>()

    private class Turn {
        var item: String? = null
        var committed = false
        var acknowledged = false
        var finalText: String? = null
        val interim = StringBuilder()
        val pcm = ByteArrayOutputStream()
    }

    suspend fun connect() {
        check(config.valid())
        if (config.isHttp) {
            httpClosed = false
            ready.complete(Unit)
            return
        }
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
        val current = turn ?: return
        if (current.committed) return
        val bytes = ByteBuffer.allocate(frame.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(frame)
        val raw = bytes.array()
        if (config.isHttp) {
            if (current.pcm.size() + raw.size <= MAX_HTTP_PCM_BYTES) {
                current.pcm.write(raw)
            }
            return
        }
        send(JSONObject().put("type", "input_audio_buffer.append")
            .put("audio", Base64.encodeToString(raw, Base64.NO_WRAP)))
    }

    fun commit() {
        val current = turn ?: return
        current.committed = true
        if (config.isHttp) {
            submitHttp(current)
            return
        }
        send(JSONObject().put("type", "input_audio_buffer.commit"))
    }

    fun clearRecording() {
        val active = turn ?: return
        if (active.committed) return
        retire(active.item)
        turn = null
        if (!config.isHttp) {
            send(JSONObject().put("type", "input_audio_buffer.clear"))
        }
    }

    fun close() {
        httpClosed = true
        val previousCall = httpCall
        httpCall = null
        previousCall?.cancel()
        val previous = socket
        socket = null
        turn = null
        previous?.cancel()
    }

    private fun submitHttp(active: Turn) {
        val pcmBytes = active.pcm.toByteArray()
        if (pcmBytes.isEmpty()) {
            if (turn === active) turn = null
            complete("")
            return
        }
        val wavBytes = encodeWav(pcmBytes)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", config.model)
            .addFormDataPart("language", defaultLanguageCode())
            .addFormDataPart("file", "speech.wav", wavBytes.toRequestBody(WAV_MEDIA_TYPE))
            .build()
        val request = Request.Builder()
            .url(config.url)
            .header("Authorization", "Bearer ${config.key}")
            .post(body)
            .build()
        val call = client.newCall(request)
        httpCall?.cancel()
        httpCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                scope.launch {
                    if (httpClosed || httpCall !== call) return@launch
                    httpCall = null
                    if (turn === active) turn = null
                    error()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val payload = response.use { res ->
                    if (!res.isSuccessful) null else res.body.string()
                }
                scope.launch {
                    if (httpClosed || httpCall !== call) return@launch
                    httpCall = null
                    if (turn === active) turn = null
                    val text = payload?.let { runCatching { JSONObject(it).optString("text") }.getOrNull() }
                    if (text == null) error() else complete(text)
                }
            }
        })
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

    internal companion object {
        private const val MAX_HTTP_PCM_BYTES = 10 * 1024 * 1024
        private val WAV_MEDIA_TYPE = "audio/wav".toMediaType()

        private val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()

        internal fun encodeWav(pcm: ByteArray, sampleRate: Int = AgentCallSpeech.SAMPLE_RATE): ByteArray {
            val byteRate = sampleRate * 2
            val buffer = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
            buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
            buffer.putInt(36 + pcm.size)
            buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
            buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
            buffer.putInt(16)
            buffer.putShort(1)
            buffer.putShort(1)
            buffer.putInt(sampleRate)
            buffer.putInt(byteRate)
            buffer.putShort(2)
            buffer.putShort(16)
            buffer.put("data".toByteArray(Charsets.US_ASCII))
            buffer.putInt(pcm.size)
            buffer.put(pcm)
            return buffer.array()
        }

        private fun defaultLanguageCode(): String {
            val code = Locale.getDefault().language.lowercase(Locale.US)
            return if (code.length == 2 && code.all { it in 'a'..'z' }) code else "en"
        }

        private fun configuration(model: String) = JSONObject().put("type", "session.update").put(
            "session", JSONObject().put("type", "transcription").put(
                "audio", JSONObject().put("input", JSONObject()
                    .put("format", JSONObject().put("type", "audio/pcm").put("rate", AgentCallSpeech.SAMPLE_RATE))
                    .put("transcription", JSONObject().put("model", model))
                    .put("turn_detection", JSONObject.NULL))
            )
        )
    }
}
