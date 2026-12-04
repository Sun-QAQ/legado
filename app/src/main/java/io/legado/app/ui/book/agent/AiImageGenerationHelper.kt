package io.legado.app.ui.book.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.data.entities.AiImageSource
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.okHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.Buffer
import java.util.concurrent.TimeUnit

internal data class AiGeneratedImageReference(
    val url: String? = null,
    val base64: String? = null
)

internal object AiImageGenerationHelper {

    fun buildRequest(source: AiImageSource, prompt: String, size: String): JsonObject =
        JsonObject().apply {
            addProperty("model", source.model)
            addProperty("prompt", prompt)
            addProperty("size", size.ifBlank { source.imageSize })
            if (source.responseFormat != AiImageSource.RESPONSE_FORMAT_AUTO) {
                addProperty("response_format", source.responseFormat)
            }
            source.customBody?.takeIf { it.isNotBlank() }?.let { customBody ->
                val customObject = JsonParser.parseString(customBody)
                require(customObject.isJsonObject) { "自定义请求体必须是 JSON 对象" }
                customObject.asJsonObject.entrySet().forEach { (key, value) ->
                    if (key !in PROTECTED_REQUEST_FIELDS) add(key, value)
                }
            }
            addProperty("model", source.model)
            addProperty("prompt", prompt)
        }

    fun parseResponse(body: String): AiGeneratedImageReference {
        val root = JsonParser.parseString(body).asJsonObject
        val item = root.getAsJsonArray("data")?.firstOrNull()?.asJsonObject
            ?: throw IllegalArgumentException("响应中没有图片数据")
        val url = item.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim()
        val base64 = item.get("b64_json")?.takeIf { !it.isJsonNull }?.asString?.trim()
        if (url.isNullOrBlank() && base64.isNullOrBlank()) {
            throw IllegalArgumentException("响应中缺少 url 或 b64_json")
        }
        return AiGeneratedImageReference(url, base64)
    }

    suspend fun generate(
        source: AiImageSource,
        prompt: String,
        size: String,
        httpClient: OkHttpClient = if (source.apiType == AiImageSource.TYPE_CIVITAI) {
            civitaiHttpClient
        } else {
            okHttpClient
        }
    ): ByteArray = withContext(Dispatchers.IO) {
        val client = httpClient.newBuilder()
            .callTimeout(180, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()
        val headers = HashMap(source.getHeaderMap())
        if (source.apiKey.isNotBlank() && headers.keys.none { it.equals("Authorization", true) }) {
            headers["Authorization"] = if (source.apiKey.startsWith("Bearer ")) {
                source.apiKey
            } else {
                "Bearer ${source.apiKey}"
            }
        }
        if (source.apiType == AiImageSource.TYPE_COMFYUI) {
            val imageUrl = ComfyUiImageGenerationHelper.generateImageUrl(
                client, source, prompt, size, headers
            )
            return@withContext downloadImage(client, imageUrl, headers)
        }
        if (source.apiType == AiImageSource.TYPE_CIVITAI) {
            val imageUrl = CivitaiImageGenerationHelper.generateImageUrl(
                client, source, prompt, size, headers
            )
            return@withContext downloadImage(client, imageUrl)
        }
        val endpoint = source.baseUrl.trimEnd('/').let {
            if (it.endsWith("/images/generations")) it else "$it/images/generations"
        }
        val body = AiHttp.read(client, {
            addHeaders(headers)
            url(endpoint)
            post(buildRequest(source, prompt, size).toString().toRequestBody(JSON_MEDIA_TYPE))
        }) { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val message = runCatching {
                    JsonParser.parseString(body).asJsonObject
                        .getAsJsonObject("error")?.get("message")?.asString
                }.getOrNull()
                throw IllegalStateException(message ?: "HTTP ${response.code}: ${response.message}")
            }
            body
        }
        val reference = parseResponse(body)
        reference.base64?.let { encoded ->
            require(encoded.length <= MAX_BASE64_CHARS) { "图片数据过大" }
            val bytes = encoded.decodeBase64()?.toByteArray()
                ?: throw IllegalArgumentException("Base64 图片数据无效")
            require(bytes.size <= MAX_IMAGE_BYTES) { "图片数据过大" }
            return@withContext bytes
        }
        downloadImage(client, requireNotNull(reference.url))
    }

    private suspend fun downloadImage(
        client: OkHttpClient,
        imageUrl: String,
        headers: Map<String, String> = emptyMap()
    ): ByteArray = AiHttp.read(client, {
        url(imageUrl)
        addHeaders(headers)
    }) {
        if (!it.isSuccessful) throw IllegalStateException("下载图片失败：HTTP ${it.code}")
        val responseBody = it.body
        val length = responseBody.contentLength()
        require(length < 0 || length <= MAX_IMAGE_BYTES) { "图片文件过大" }
        val buffer = Buffer()
        val input = responseBody.source()
        while (input.read(buffer, minOf(8192L, MAX_IMAGE_BYTES + 1L - buffer.size)) != -1L) {
            require(buffer.size <= MAX_IMAGE_BYTES) { "图片文件过大" }
        }
        buffer.readByteArray()
    }

    private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
    private val civitaiHttpClient by lazy {
        OkHttpClient.Builder().followSslRedirects(false).build()
    }
    private val PROTECTED_REQUEST_FIELDS = setOf("model", "prompt")
    private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
    private const val MAX_BASE64_CHARS = 36 * 1024 * 1024
}
