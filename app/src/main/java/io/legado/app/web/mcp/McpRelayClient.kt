package io.legado.app.web.mcp

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

internal class McpRelayClient(
    private val config: McpRelayConfig,
    private val protocol: McpProtocol,
    private val client: OkHttpClient = defaultClient
) {
    enum class Status { CONNECTING, CONNECTED, RECONNECTING, REJECTED }

    suspend fun run(onStatus: (Status) -> Unit) {
        var backoff = 1_000L
        onStatus(Status.CONNECTING)
        while (currentCoroutineContext().isActive) {
            val result = connect { onStatus(Status.CONNECTED) }
            if (result == Disconnect.REJECTED) {
                onStatus(Status.REJECTED)
                return
            }
            if (result == Disconnect.AFTER_CONNECT) backoff = 1_000L
            onStatus(Status.RECONNECTING)
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(30_000L)
        }
    }

    private suspend fun connect(onConnected: () -> Unit): Disconnect = coroutineScope {
        val requests = Channel<String>(MAX_CALLS)
        val connected = CompletableDeferred<Boolean>()
        val disconnected = CompletableDeferred<Disconnect>()
        val request = Request.Builder().url(config.url)
            .header("Authorization", "Bearer ${config.token}")
            .build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connected.complete(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > MAX_ENVELOPE_LENGTH || !requests.trySend(text).isSuccess) {
                    webSocket.cancel()
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                disconnected.complete(Disconnect.AFTER_CONNECT)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (connected.complete(false)) {
                    disconnected.complete(
                        if (response?.code in listOf(401, 403)) Disconnect.REJECTED else Disconnect.UNAVAILABLE
                    )
                } else {
                    disconnected.complete(Disconnect.AFTER_CONNECT)
                }
            }
        })
        try {
            if (connected.await()) {
                onConnected()
                repeat(MAX_CALLS) {
                    launch(Dispatchers.Default) {
                        for (message in requests) {
                            val response = respond(message) ?: continue
                            if (!socket.send(response)) socket.cancel()
                        }
                    }
                }
            }
            disconnected.await()
        } finally {
            coroutineContext.cancelChildren()
            requests.cancel()
            socket.cancel()
        }
    }

    private suspend fun respond(message: String): String? {
        val envelope = runCatching { JsonParser.parseString(message).asJsonObject }.getOrNull() ?: return null
        val id = envelope.string("id")?.takeIf { it.length == 32 } ?: return null
        val body = envelope.string("body")?.takeIf { it.length <= MAX_REQUEST_LENGTH } ?: return null
        val result = protocol.handle(body)
        return JsonObject().apply {
            addProperty("id", id)
            if (result == null) add("body", JsonNull.INSTANCE) else addProperty("body", result.toString())
        }.toString()
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private enum class Disconnect { UNAVAILABLE, AFTER_CONNECT, REJECTED }

    companion object {
        private const val MAX_CALLS = 4
        private const val MAX_REQUEST_LENGTH = 64 * 1024
        private const val MAX_ENVELOPE_LENGTH = 6 * MAX_REQUEST_LENGTH + 100
        private val defaultClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
