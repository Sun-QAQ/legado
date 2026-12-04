package io.legado.app.ui.book.agent

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Protocol
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HermesClientTest {

    @Test
    fun `run creation uses the stable session and idempotency key and stop addresses the run`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = client { request ->
            requests += request
            response(request, """{"run_id":"run-123","status":"running"}""")
        }
        val conversation = HermesConversation(connection.id, HermesProtocol.RUNS, "session-1")
        val turn = HermesPendingTurn("turn-1", connection.credentialId, 0L)
        assertEquals("run-123", client.submitRun(conversation, turn, "你好"))
        assertEquals("run-123", client.submitRun(conversation, turn, "你好"))
        client.stop("run-123")
        val first = requests.first()
        val body = Buffer().also { first.body!!.writeTo(it) }.readUtf8()
        assertEquals("session-1", JsonParser.parseString(body).asJsonObject.string("session_id"))
        assertNull(JsonParser.parseString(body).asJsonObject.string("instructions"))
        assertEquals("Bearer test-token", first.header("Authorization"))
        assertEquals("/p/demo/v1/runs", first.url.encodedPath)
        assertEquals(listOf("turn-1", "turn-1", null), requests.map { it.header("Idempotency-Key") })
        assertEquals("/p/demo/v1/runs/run-123/stop", requests.last().url.encodedPath)
    }

    @Test
    fun `run reconnect uses SSE resume cursor and authoritative final text`() = runBlocking {
        val seen = mutableListOf<String?>()
        val cursors = mutableListOf<String?>()
        val client = client { request ->
            if (!request.url.encodedPath.endsWith("/events")) {
                response(request, """{"status":"running"}""")
            } else {
                cursors += request.header("Last-Event-ID")
                val first = "id: 1\ndata: {\"type\":\"message.delta\",\"delta\":\"first\"}\n\n"
                val last = "id: 2\ndata: {\"type\":\"run.completed\",\"output\":\"first second\"}\n\n"
                response(request, if (cursors.size == 1) first else first + last, "text/event-stream")
            }
        }
        val result = client.awaitRun("run-123") {
            if (it.type == "message.delta") seen += it.data.string("delta")
        }
        assertEquals(listOf(null, "1"), cursors)
        assertEquals(listOf("first"), seen)
        assertEquals(HermesResult("completed", "first second"), result)
    }

    @Test
    fun `run status recovers a terminal cancellation after the event buffer expires`() = runBlocking {
        val client = client { request ->
            if (request.url.encodedPath.endsWith("/events")) {
                response(request, "").newBuilder().code(404).build()
            } else {
                assertEquals("/p/demo/v1/runs/run-123", request.url.encodedPath)
                response(request, """{"status":"cancelled","output":"partial"}""")
            }
        }
        assertEquals(HermesResult("cancelled", "partial"), client.awaitRun("run-123") {})
    }

    @Test
    fun `responses resume reads the stored result without creating another response`() = runBlocking {
        val conversation = HermesConversation(connection.id, HermesProtocol.RESPONSES, "session-1", "resp-prior")
        val turn = HermesPendingTurn("turn-1", connection.credentialId, 0L, "resp-next")
        val client = client { request ->
            assertEquals("GET", request.method)
            assertEquals("/p/demo/v1/responses/resp-next", request.url.encodedPath)
            response(request, """
                {"status":"completed","output":[
                    {"type":"message","phase":"commentary","content":[{"type":"output_text","text":"thinking"}]},
                    {"type":"function_call","name":"search"},
                    {"type":"message","content":[{"type":"output_text","text":"done"}]}]}
            """.trimIndent())
        }
        val result = client.awaitResponse(conversation, turn, "继续", onId = { error("unexpected submit") }, onDelta = {})
        assertEquals(HermesResult("completed", "done", "resp-next"), result)
    }

    @Test
    fun `responses send the saved continuation ID and collect named SSE events`() = runBlocking {
        val conversation = HermesConversation(connection.id, HermesProtocol.RESPONSES, "session-1", "resp-prior")
        val turn = HermesPendingTurn("turn-1", connection.credentialId, 0L)
        val client = client { request ->
            val payload = JsonParser.parseString(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).asJsonObject
            assertEquals("resp-prior", payload.string("previous_response_id"))
            assertEquals(true, payload["store"].asBoolean)
            assertFalse(payload.has("tools"))
            response(request, """
                : keepalive

                event: response.created
                data: {"response":{"id":"resp-next"}}

                event: response.output_text.delta
                data: {"delta":"part"}

                event: response.completed
                data: {"response":{"id":"resp-next","output":[{"type":"message","content":[{"type":"output_text","text":"full"}]}]}}

            """.trimIndent(), "text/event-stream")
        }
        var remoteId: String? = null
        var delta: String? = null
        val result = client.awaitResponse(conversation, turn, "继续", { remoteId = it }, { delta = it })
        assertEquals("resp-next", remoteId)
        assertEquals("part", delta)
        assertEquals(HermesResult("completed", "full", "resp-next"), result)
    }

    @Test
    fun `web access is opt in and a new server receives new credentials`() {
        assertNull(connection.webKey)
        val authorized = HermesConnection.create(connection.url.toString(), connection.token, HermesProtocol.RUNS, connection, true)
        val changed = HermesConnection.create("https://other.example", connection.token, HermesProtocol.RUNS, authorized, true)
        assertEquals(connection.credentialId, authorized.credentialId)
        assertNotEquals(authorized.credentialId, changed.credentialId)
        assertNotEquals(authorized.webKey, changed.webKey)
    }

    @Test
    fun fishVoiceUsesTurnInstructionsInBothProtocols() = runBlocking {
        val client = client { request ->
            val payload = JsonParser.parseString(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).asJsonObject
            assertEquals("继续", payload.string("input"))
            assertEquals(AgentSpeechText.fishInstructions, payload.string("instructions"))
            if (request.url.encodedPath.endsWith("/runs")) {
                response(request, """{"run_id":"123"}""")
            } else {
                response(request, """
                    event: response.completed
                    data: {"response":{"id":"r","output":[{"type":"message","content":[{"type":"output_text","text":"回复"}]}]}}

                """.trimIndent() + "\n\n", "text/event-stream")
            }
        }
        val turn = HermesPendingTurn("fish-turn", connection.credentialId, 0L, fishVoice = true)
        val run = HermesConversation(connection.id, HermesProtocol.RUNS, "session-1")
        val responses = run.copy(protocol = HermesProtocol.RESPONSES)
        assertEquals("123", client.submitRun(run, turn, "继续"))
        assertEquals("回复", client.awaitResponse(responses, turn, "继续", {}, {}).text)
    }

    private val connection = HermesConnection.create(
        "https://hermes.example/p/demo/v1", "test-token", HermesProtocol.RUNS, null
    )

    private fun client(intercept: (Request) -> Response): HermesClient = HermesClient(
        connection,
        OkHttpClient.Builder().addInterceptor { intercept(it.request()) }.build()
    )

    private fun response(request: Request, body: String, type: String = "application/json"): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK").code(200)
            .header("Content-Type", type).body(body.toResponseBody(type.toMediaType())).build()
}
