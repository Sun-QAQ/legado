package io.legado.app.ui.book.agent

import com.google.gson.JsonParser
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsVoice
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class AiTtsClientTest {
    @Test
    fun fishSendsTaggedTextWithVoiceIdModelAndBearerKey() {
        val source = AiTtsSource(apiKey = "synthetic-key", referenceId = "voice-1")
        val request = request(source, "[whisper]轻一点")
        assertEquals("https://api.fish.audio/v1/tts", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Bearer synthetic-key", request.header("Authorization"))
        assertEquals("s3-pro", request.header("model"))
        val json = body(request)
        assertEquals("[whisper]轻一点", json["text"].asString)
        assertEquals("mp3", json["format"].asString)
        assertEquals("voice-1", json["reference_id"].asString)
        assertFalse(body(request(source.copy(referenceId = ""), "Hello")).has("reference_id"))
    }

    @Test
    fun fishAcceptsCustomModelNamesAndRejectsBlankValues() {
        val source = AiTtsSource(apiKey = "synthetic-key", model = "custom-fish-model")
        assertEquals(source.model, request(source, "Hello").header("model"))
        assertThrows(IllegalArgumentException::class.java) {
            request(source.copy(model = " "), "Hello")
        }
    }

    @Test
    fun namedVoicesResolveToProviderIdsWithoutChangingTheProviderDefault() {
        val first = AiTtsVoice("first", "旁白", "reference-a")
        val second = AiTtsVoice("second", "人物", "reference-b")
        val provider = AiTtsSource(apiKey = "synthetic-key", referenceId = first.referenceId,
            voices = listOf(first, second))
        val selected = body(request(AiTtsPreferences.applyVoice(provider, second.id), "Hello"))
        assertEquals("reference-b", selected["reference_id"].asString)
        val renamed = provider.copy(voices = listOf(first, second.copy(name = "新名称", referenceId = "reference-c")))
        assertEquals("reference-c", AiTtsPreferences.applyVoice(renamed, second.id).referenceId)
        assertEquals("reference-a", AiTtsPreferences.applyVoice(provider, "deleted").referenceId)
        assertEquals("reference-a", AiTtsPreferences.applyVoice(provider, null).referenceId)
        assertFalse(body(request(AiTtsPreferences.applyVoice(provider, ""), "Hello")).has("reference_id"))
        assertEquals(first.referenceId, provider.referenceId)
        val custom = AiTtsSource(type = AiTtsSource.TYPE_CUSTOM)
        assertEquals(custom, AiTtsPreferences.applyVoice(custom, second.id))
    }

    @Test
    fun customTemplateReplacesOnlyStringValuesAndEscapesReplyText() {
        val source = AiTtsSource(type = AiTtsSource.TYPE_CUSTOM, url = "https://tts.example/generate",
            body = """{"speech":{"lines":["Say {{text}}",3]},"{{text}}":true}""",
            headers = """{"X-TTS-Key":"synthetic-key"}""")
        val text = "\"你好\"\n新的段落"
        val request = request(source, text)
        assertEquals("synthetic-key", request.header("X-TTS-Key"))
        val values = body(request)
        val lines = values["speech"].asJsonObject["lines"].asJsonArray
        assertEquals("Say " + text, lines[0].asString)
        assertEquals(3, lines[1].asInt)
        assertEquals(true, values["{{text}}"].asBoolean)
        assertThrows(IllegalArgumentException::class.java) {
            request(source.copy(body = """{"{{text}}":"unrelated"}"""), text)
        }
    }

    @Test
    fun audioIsReturnedAndErrorsNeverBecomeAudio() {
        val audio = byteArrayOf(1, 2, 3)
        val source = AiTtsSource(apiKey = "synthetic-key")
        assertArrayEquals(audio, runBlocking {
            AiTtsClient.synthesize(source, "hello", mockHttp("audio/mpeg", 200, audio))
        })
        assertThrows(IOException::class.java) {
            runBlocking { AiTtsClient.synthesize(source, "hello", mockHttp("application/json", 200, audio)) }
        }
        val error = assertThrows(AiTtsHttpError::class.java) {
            runBlocking { AiTtsClient.synthesize(source, "hello", mockHttp("application/json", 401, audio)) }
        }
        assertEquals(401, error.status)
    }

    private fun request(source: AiTtsSource, text: String): Request =
        Request.Builder().also { AiTtsClient.configure(source, text, it) }.build()

    private fun body(request: Request) =
        JsonParser.parseString(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).asJsonObject

    private fun mockHttp(type: String, status: Int, bytes: ByteArray) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Mock").body(bytes.toResponseBody(type.toMediaType())).build()
        }.build()
}
