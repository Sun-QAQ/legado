package io.legado.app.ui.book.agent

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsSource.Companion.TEXT_PLACEHOLDER
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object AiTtsPreferences {
    private const val KEY = "aiTtsSourceId"

    fun selectedId(context: Context) = context.getPrefString(KEY).orEmpty()

    fun select(context: Context, source: AiTtsSource) = context.putPrefString(KEY, source.id)

    suspend fun active(context: Context) = appDb.aiTtsSourceDao.active(selectedId(context))
}

internal class AiTtsHttpError(val status: Int) : IOException("TTS HTTP $status")

internal object AiTtsClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(90, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val MAX_AUDIO_BYTES = 16L * 1024 * 1024
    val fishModels = listOf(AiTtsSource.FISH_DEFAULT_MODEL, "s2.1-pro", "s2-pro")

    fun configure(source: AiTtsSource, text: String, builder: Request.Builder) {
        val body: JsonObject
        if (source.isFish) {
            require(source.apiKey.isNotBlank() && source.model in fishModels)
            builder.url(AiTtsSource.FISH_URL).header("model", source.model)
            body = JsonObject().apply {
                addProperty("text", text)
                addProperty("format", "mp3")
                if (source.referenceId.isNotBlank()) addProperty("reference_id", source.referenceId)
            }
        } else {
            builder.url(requireNotNull(source.url.toHttpUrlOrNull()).also {
                require(it.username.isEmpty() && it.password.isEmpty())
            })
            body = parseObject(source.body)
            require(hasPlaceholder(body))
            replaceText(body, text)
        }

        builder.header("Accept", "audio/*, application/octet-stream")
        if (source.apiKey.isNotBlank()) builder.header("Authorization", "Bearer " + source.apiKey)
        if (!source.isFish && source.headers.isNotBlank()) {
            val headers = Headers.Builder()
            for ((name, value) in parseObject(source.headers).entrySet()) {
                require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
                headers.set(name, value.asString)
            }
            for ((name, value) in headers.build()) builder.header(name, value)
        }
        builder.post(body.toString().toRequestBody(jsonType))
    }

    suspend fun synthesize(source: AiTtsSource, text: String, client: OkHttpClient = http): ByteArray =
        AiHttp.read(client, { configure(source, text, this) }) { response ->
            if (!response.isSuccessful) throw AiTtsHttpError(response.code)
            val body = response.body
            val type = body.contentType()
            if (type != null && type.type != "audio" && type.subtype != "octet-stream") {
                throw IOException("Expected TTS audio")
            }
            val bytes = body.source()
            if (bytes.request(MAX_AUDIO_BYTES + 1) || bytes.exhausted()) {
                throw IOException("Invalid TTS audio size")
            }
            bytes.readByteArray()
        }

    private fun parseObject(json: String): JsonObject = JsonParser.parseString(json).asJsonObject

    private fun hasPlaceholder(value: JsonElement): Boolean = when {
        value.isJsonObject -> value.asJsonObject.entrySet().any { hasPlaceholder(it.value) }
        value.isJsonArray -> value.asJsonArray.any(::hasPlaceholder)
        else -> value.isJsonPrimitive && value.asJsonPrimitive.isString &&
            TEXT_PLACEHOLDER in value.asString
    }

    private fun replaceText(value: JsonElement, text: String): JsonElement = when {
        value.isJsonObject -> value.apply {
            for (entry in asJsonObject.entrySet()) entry.setValue(replaceText(entry.value, text))
        }
        value.isJsonArray -> value.apply {
            for (index in 0 until asJsonArray.size()) asJsonArray.set(index, replaceText(asJsonArray[index], text))
        }
        value.isJsonPrimitive && value.asJsonPrimitive.isString ->
            JsonPrimitive(value.asString.replace(TEXT_PLACEHOLDER, text))
        else -> value
    }
}
