package io.legado.app.ui.book.agent

import com.google.gson.JsonParser
import io.legado.app.data.entities.AiImageSource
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CivitaiImageGenerationHelperTest {

    private val source = AiImageSource(
        apiType = AiImageSource.TYPE_CIVITAI,
        baseUrl = "https://previous-provider.test",
        apiKey = "test-key",
        model = "urn:air:sdxl:checkpoint:civitai:101055@128078",
        imageSize = "768x512",
        customBody = """{"negativePrompt":"blur","steps":15,"prompt":"old","model":"old","width":32,"quantity":4}"""
    )

    @Test
    fun `使用模型版本和配置尺寸构建单图任务`() {
        val prompt = "一只\"猫\"\n在窗边"
        val step = CivitaiImageGenerationHelper.buildRequest(source, prompt, "")
            .getAsJsonArray("steps").single().asJsonObject
        val input = step.getAsJsonObject("input")
        assertEquals("textToImage", step["\$type"].asString)
        assertEquals(source.model, input["model"].asString)
        assertEquals(prompt, input["prompt"].asString)
        assertEquals(768, input["width"].asInt)
        assertEquals(512, input["height"].asInt)
        assertTrue(input["width"].asJsonPrimitive.isNumber)
        assertEquals(1, input["quantity"].asInt)
        assertEquals("blur", input["negativePrompt"].asString)
        assertEquals(15, input["steps"].asInt)
        assertFalse(CivitaiImageGenerationHelper.isCheckpointAir("urn:air:sdxl:lora:civitai:101055@128078"))
        assertFalse(CivitaiImageGenerationHelper.isCheckpointAir("101055"))
    }

    @Test
    fun `提交和轮询使用官方地址 并处理排队状态`() = runBlocking {
        val methods = mutableListOf<String>()
        val client = client { request ->
            methods.add(request.method)
            assertEquals("Bearer test-key", request.header("Authorization"))
            assertEquals("orchestration.civitai.com", request.url.host)
            when (methods.size) {
                1 -> {
                    assertEquals("/v2/consumer/workflows", request.url.encodedPath)
                    json(request, """{"id":"workflow-1","status":"unassigned"}""", 202)
                }
                2 -> {
                    assertEquals("/v2/consumer/workflows/workflow-1", request.url.encodedPath)
                    json(request, """{"id":"workflow-1","status":"scheduled"}""")
                }
                else -> json(request, completedWorkflow)
            }
        }
        val url = CivitaiImageGenerationHelper.generateImageUrl(
            client, source, "猫", "", auth, pollIntervalMillis = 0
        )
        assertEquals(imageUrl, url)
        assertEquals(listOf("POST", "GET", "GET"), methods)
    }

    @Test
    fun `正常生图入口下载签名图片且请求不携带密钥`() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val client = client { request ->
            if (request.method == "POST") {
                assertEquals("Bearer test-key", request.header("Authorization"))
                val body = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
                val input = JsonParser.parseString(body).asJsonObject.getAsJsonArray("steps")
                    .single().asJsonObject.getAsJsonObject("input")
                assertEquals(640, input["width"].asInt)
                assertEquals(480, input["height"].asInt)
                json(request, completedWorkflow)
            } else {
                assertEquals(imageUrl, request.url.toString())
                assertNull(request.header("Authorization"))
                response(request, 200).body(bytes.toResponseBody("image/png".toMediaType())).build()
            }
        }
        assertArrayEquals(bytes, AiImageGenerationHelper.generate(source, "猫", "640x480", client))
    }

    @Test
    fun `提交失败和任务失败显示服务端原因`() {
        val failures = listOf(
            402 to ("""{"detail":"Insufficient Buzz"}""" to "HTTP 402：Insufficient Buzz"),
            200 to ("""{"status":"failed","steps":[{"output":{"errors":["model unavailable"]}}]}"""
                to "failed：model unavailable"),
            200 to ("""{"status":"succeeded","steps":[{"output":{"images":[]}}]}"""
                to "没有可下载的图片")
        )
        for ((code, failure) in failures) {
            val (body, expected) = failure
            val client = client { request -> json(request, body, code) }
            val error = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    CivitaiImageGenerationHelper.generateImageUrl(client, source, "猫", "", auth)
                }
            }
            assertTrue(error.message.orEmpty().contains(expected))
        }
    }

    private fun client(respond: (Request) -> Response): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { respond(it.request()) }.build()

    private fun json(request: Request, text: String, code: Int = 200): Response = response(request, code)
        .body(text.toResponseBody("application/json".toMediaType())).build()

    private fun response(request: Request, code: Int): Response.Builder = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test response")

    private val auth = mapOf("Authorization" to "Bearer test-key")
    private val imageUrl = "https://images.test/output.jpg?sig=test"
    private val completedWorkflow = """{"id":"workflow-1","status":"succeeded","steps":[{"output":{
        "images":[{"available":false,"url":"https://images.test/blocked.jpg"},{"available":true,"url":"$imageUrl"}]
    }}]}"""
}
