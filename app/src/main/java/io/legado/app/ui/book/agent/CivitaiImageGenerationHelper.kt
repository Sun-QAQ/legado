package io.legado.app.ui.book.agent

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.data.entities.AiImageSource
import io.legado.app.help.http.addHeaders
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

internal object CivitaiImageGenerationHelper {

    const val BASE_URL = "https://orchestration.civitai.com"
    private val workflowsUrl = "$BASE_URL/v2/consumer/workflows".toHttpUrl()
    private val checkpointAir = Regex("urn:air:[a-zA-Z0-9._-]+:checkpoint:civitai:[1-9][0-9]*@[1-9][0-9]*")
    private val jsonMediaType = "application/json; charset=UTF-8".toMediaType()
    private val failedStatuses = setOf("failed", "expired", "canceled")

    fun isCheckpointAir(model: String): Boolean = checkpointAir.matches(model)

    fun buildRequest(source: AiImageSource, prompt: String, size: String): JsonObject {
        require(isCheckpointAir(source.model)) { "请填写 Civitai 基础模型版本的完整 AIR 标识" }
        val dimensions = size.ifBlank { source.imageSize }.split('x')
        val width = dimensions.firstOrNull()?.toIntOrNull() ?: 0
        val height = dimensions.getOrNull(1)?.toIntOrNull() ?: 0
        require(dimensions.size == 2 && width > 0 && height > 0) {
            "图片尺寸无效，请使用 1024x1024 等格式"
        }
        val input = source.customBody?.takeUnless(String::isBlank)?.let {
            val json = JsonParser.parseString(it)
            require(json.isJsonObject) { "自定义请求体必须是 JSON 对象" }
            json.asJsonObject
        } ?: JsonObject()
        input.addProperty("model", source.model)
        input.addProperty("prompt", prompt)
        input.addProperty("width", width)
        input.addProperty("height", height)
        input.addProperty("quantity", 1)

        val step = JsonObject().apply {
            addProperty("\$type", "textToImage")
            add("input", input)
        }
        return JsonObject().apply {
            add("steps", JsonArray().apply { add(step) })
        }
    }

    suspend fun generateImageUrl(
        client: OkHttpClient,
        source: AiImageSource,
        prompt: String,
        size: String,
        headers: Map<String, String>,
        timeoutMillis: Long = 600_000,
        pollIntervalMillis: Long = 5_000
    ): String {
        require(headers.any { (name, value) -> name.equals("Authorization", true) && value.isNotBlank() }) {
            "请填写具有生图权限的 Civitai API Key"
        }
        val request = buildRequest(source, prompt, size)
        // 避免连接故障后自动重发可能已经扣费的生成请求。
        val workflowClient = client.newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()
        return withTimeoutOrNull(timeoutMillis) {
            val submitted = requestWorkflow(workflowClient, workflowsUrl, headers, request)
            var imageUrl = imageUrlIfFinished(submitted)
            if (imageUrl != null) return@withTimeoutOrNull imageUrl

            val id = submitted.string("id")?.takeIf { it != "." && it != ".." }
                ?: error("Civitai 未返回生成任务 ID")
            val pollUrl = workflowsUrl.newBuilder().addPathSegment(id).build()
            while (imageUrl == null) {
                delay(pollIntervalMillis)
                imageUrl = imageUrlIfFinished(requestWorkflow(workflowClient, pollUrl, headers))
            }
            imageUrl
        } ?: error("等待 Civitai 生成超时，请查看 Civitai 的任务状态")
    }

    private fun imageUrlIfFinished(workflow: JsonObject): String? {
        val status = workflow.string("status") ?: error("Civitai 未返回生成任务状态")
        if (status != "succeeded" && status !in failedStatuses) return null

        val step = workflow.array("steps")?.firstOrNull()?.asObjectOrNull()
        val output = step?.get("output")?.asObjectOrNull()
        if (status != "succeeded") {
            val reason = output?.array("errors")?.firstNotNullOfOrNull { it.asText() }
                ?: step?.string("blockedReason") ?: step?.string("reason")
            error("Civitai 任务 $status${reason?.let { "：$it" }.orEmpty()}")
        }

        val images = output?.array("images")
        val url = images?.firstNotNullOfOrNull { element ->
            val image = element.asObjectOrNull() ?: return@firstNotNullOfOrNull null
            if (image.get("available")?.asText() != "true") return@firstNotNullOfOrNull null
            image.string("url")?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
        }
        return url ?: error("Civitai 任务已完成，但没有可下载的图片")
    }

    private suspend fun requestWorkflow(
        client: OkHttpClient,
        endpoint: HttpUrl,
        headers: Map<String, String>,
        body: JsonObject? = null
    ): JsonObject = AiHttp.read(client, {
        url(endpoint)
        addHeaders(headers)
        if (body != null) post(body.toString().toRequestBody(jsonMediaType))
    }) { response ->
        val text = response.body.string()
        if (!response.isSuccessful) {
            val problem = runCatching { JsonParser.parseString(text).asObjectOrNull() }.getOrNull()
            val reason = problem?.string("detail") ?: problem?.string("message") ?: problem?.string("title")
            error("Civitai HTTP ${response.code}${reason?.let { "：$it" }.orEmpty()}")
        }
        JsonParser.parseString(text).asObjectOrNull() ?: error("Civitai 返回了无效的任务响应")
    }

    private fun JsonElement.asObjectOrNull(): JsonObject? = takeIf { isJsonObject }?.asJsonObject

    private fun JsonElement.asText(): String? =
        takeIf { isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.string(name: String): String? = get(name)?.asText()

    private fun JsonObject.array(name: String): JsonArray? = get(name)?.takeIf { it.isJsonArray }?.asJsonArray
}
