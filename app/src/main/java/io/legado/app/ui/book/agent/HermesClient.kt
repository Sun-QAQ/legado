package io.legado.app.ui.book.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.help.http.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class HermesClient(
    private val connection: HermesConnection,
    http: OkHttpClient = hermesHttp
) {
    private val client = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()
    private val requests = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    suspend fun supports(protocol: HermesProtocol): Boolean {
        val result = json(request("v1", "capabilities").build())
        val features = result.getAsJsonObject("features")
        val endpoints = result.getAsJsonObject("endpoints")
        fun supports(feature: String, endpoint: String) =
            features?.get(feature)?.asBoolean == true || endpoints?.has(endpoint) == true
        return when (protocol) {
            HermesProtocol.RUNS -> supports("run_submission", "runs") &&
                supports("run_status", "run_status") && supports("run_events_sse", "run_events") &&
                supports("run_stop", "run_stop")
            HermesProtocol.RESPONSES -> supports("responses_api", "responses")
        }
    }

    suspend fun submitRun(conversation: HermesConversation, turn: HermesPendingTurn, input: String): String {
        val result = json(request("v1", "runs").post(body {
            addProperty("input", input)
            addProperty("session_id", conversation.sessionId)
            if (turn.fishVoice == true) addProperty("instructions", AgentSpeechText.fishInstructions)
        }).header("Idempotency-Key", turn.messageId).build())
        return result.string("run_id") ?: throw IOException("Hermes 未返回 run_id")
    }

    fun runEvents(runId: String, after: Long?): Flow<HermesEvent> =
        events(request("v1", "runs", runId, "events").apply {
            if (after != null) header("Last-Event-ID", after.toString())
        }.build())

    suspend fun runStatus(runId: String) = json(request("v1", "runs", runId).build())

    suspend fun stop(runId: String) {
        json(request("v1", "runs", runId, "stop").post(body {}).build())
    }

    fun responseEvents(conversation: HermesConversation, turn: HermesPendingTurn, input: String): Flow<HermesEvent> =
        events(request("v1", "responses").post(body {
            addProperty("input", input)
            if (turn.fishVoice == true) addProperty("instructions", AgentSpeechText.fishInstructions)
            addProperty("stream", true)
            addProperty("store", true)
            conversation.previousResponseId?.let { addProperty("previous_response_id", it) }
        }).header("Idempotency-Key", turn.messageId).build())

    suspend fun response(responseId: String) =
        json(request("v1", "responses", responseId).build())

    private fun request(vararg segments: String) = Request.Builder()
        .url(connection.url.newBuilder().apply { segments.forEach { addPathSegment(it) } }.build())
        .header("Authorization", "Bearer ${connection.token}")

    private suspend fun json(request: Request): JsonObject = withContext(Dispatchers.IO) {
        requests.newCall(request).await().use { response ->
            response.checkStatus()
            JsonParser.parseString(response.body.string()).asJsonObject
        }
    }

    private fun events(request: Request): Flow<HermesEvent> = callbackFlow {
        val call = client.newCall(request.newBuilder().header("Accept", "text/event-stream").build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        it.checkStatus()
                        if (!it.header("Content-Type").orEmpty().startsWith("text/event-stream", true)) {
                            throw IOException("Hermes 未返回 SSE 事件流")
                        }
                        val source = it.body.source()
                        readHermesEvents(source) { event -> trySendBlocking(event).isSuccess }
                    }
                    close()
                } catch (e: Exception) {
                    close(e)
                }
            }
        })
        awaitClose { call.cancel() }
    }

    private fun Response.checkStatus() {
        if (!isSuccessful) throw HermesHttpException(code)
    }

    private fun body(build: JsonObject.() -> Unit) =
        JsonObject().apply(build).toString().toRequestBody("application/json".toMediaType())
}

private val hermesHttp = OkHttpClient()

internal class HermesHttpException(val code: Int) : IOException("Hermes HTTP $code")

internal data class HermesEvent(val type: String, val sequence: Long?, val data: JsonObject)

internal fun readHermesEvents(source: BufferedSource, receive: (HermesEvent) -> Boolean) {
    var eventType: String? = null
    var id: Long? = null
    val data = StringBuilder()
    while (true) {
        val line = source.readUtf8Line()
        if (line.isNullOrEmpty()) {
            if (data.isNotEmpty()) {
                if (data.toString().trim() == "[DONE]") return
                val payload = JsonParser.parseString(data.toString()).asJsonObject
                val type = eventType?.takeUnless { it == "message" } ?: payload.string("type")
                val sequence = id ?: payload.get("seq")?.takeIf { it.isJsonPrimitive }?.asLong
                if (type != null && !receive(HermesEvent(type, sequence, payload))) return
            }
            if (line == null) return
            eventType = null
            id = null
            data.clear()
        } else when {
            line.startsWith("event:") -> eventType = line.substringAfter(':').trim()
            line.startsWith("id:") -> id = line.substringAfter(':').trim().toLongOrNull()
            line.startsWith("data:") -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substringAfter(':').removePrefix(" "))
            }
        }
    }
}

internal fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun JsonObject.responseText(): String =
    getAsJsonArray("output")?.filter { it.isJsonObject }
        ?.map { it.asJsonObject }
        ?.filter { it.string("type") == "message" && it.string("phase") != "commentary" }
        ?.flatMap { it.getAsJsonArray("content")?.toList().orEmpty() }
        ?.filter { it.isJsonObject && it.asJsonObject.string("type") == "output_text" }
        ?.joinToString("") { it.asJsonObject.string("text").orEmpty() }.orEmpty()
