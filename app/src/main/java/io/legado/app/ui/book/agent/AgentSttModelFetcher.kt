package io.legado.app.ui.book.agent

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import io.legado.app.help.http.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object AgentSttModelFetcher {

    private val speechKeywords = listOf("transcri", "whisper", "asr", "voxtral", "speech", "stt")
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    internal fun isCohere(endpoint: String): Boolean {
        val host = normalizedHttpUrl(endpoint)?.host ?: return false
        return host.equals("api.cohere.com", ignoreCase = true) ||
            host.endsWith(".cohere.com", ignoreCase = true)
    }

    internal fun modelsUrl(endpoint: String): String? {
        val httpUrl = normalizedHttpUrl(endpoint) ?: return null
        val host = httpUrl.host.lowercase()
        val schemeHost = buildString {
            append(httpUrl.scheme).append("://").append(httpUrl.host)
            if ((httpUrl.scheme == "https" && httpUrl.port != 443) || (httpUrl.scheme == "http" && httpUrl.port != 80)) {
                append(':').append(httpUrl.port)
            }
        }
        return when {
            host == "api.cohere.com" || host.endsWith(".cohere.com") ->
                "$schemeHost/v1/models?page_size=1000"
            host == "dashscope.aliyuncs.com" ->
                "$schemeHost/compatible-mode/v1/models"
            else -> {
                val segments = httpUrl.pathSegments.filter { it.isNotEmpty() }
                val versionIndex = segments.indexOfFirst { it.equals("v1", true) || it.equals("v2", true) }
                if (versionIndex >= 0) {
                    val prefix = segments.take(versionIndex + 1).joinToString("/")
                    "$schemeHost/$prefix/models"
                } else {
                    "$schemeHost/v1/models"
                }
            }
        }
    }

    internal fun parseModels(body: String, cohere: Boolean = false): List<String> {
        val root = JsonParser.parseString(body)
        return if (cohere || (root.isJsonObject && root.asJsonObject.has("models"))) {
            parseCohereModels(root)
        } else {
            parseOpenAiCompatibleModels(root)
        }
    }

    suspend fun fetch(endpoint: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val url = modelsUrl(endpoint) ?: throw IOException("Invalid endpoint URL")
        val cohere = isCohere(endpoint)
        val token = apiKey.trim()
        val auth = if (token.startsWith("Bearer ", ignoreCase = true)) {
            "Bearer ${token.substring(7).trimStart()}"
        } else {
            "Bearer $token"
        }
        val body = AiHttp.read(httpClient, {
            url(url)
            header("Authorization", auth)
            header("Accept", "application/json")
        }) { response ->
            val text = response.body.text()
            if (!response.isSuccessful) {
                throw IOException(formatHttpError(response.code, response.header("Content-Type"), text))
            }
            text
        }
        parseModels(body, cohere)
    }

    internal fun formatHttpError(code: Int, contentType: String?, body: String?): String {
        val raw = body?.trim().orEmpty()
        val jsonMessage = raw.takeIf { it.startsWith("{") }?.let {
            runCatching {
                val obj = JsonParser.parseString(it).asJsonObject
                val direct = obj.get("message")?.takeUnless { e -> e.isJsonNull }?.asString?.trim()
                val nested = obj.getAsJsonObject("error")
                    ?.get("message")?.takeUnless { e -> e.isJsonNull }?.asString?.trim()
                direct?.takeIf(String::isNotEmpty) ?: nested?.takeIf(String::isNotEmpty)
            }.getOrNull()
        }
        if (!jsonMessage.isNullOrEmpty()) return "HTTP $code: $jsonMessage"
        val isHtml = contentType?.contains("text/html", ignoreCase = true) == true ||
            raw.startsWith("<!doctype html", ignoreCase = true) ||
            raw.startsWith("<html", ignoreCase = true)
        if (code == 403 && isHtml) {
            return "HTTP 403（请求被服务商边缘网关拒绝，请检查代理节点或地区限制）"
        }
        return "HTTP $code"
    }

    private fun parseCohereModels(root: JsonElement): List<String> {
        if (!root.isJsonObject) return emptyList()
        val array = root.asJsonObject.getAsJsonArray("models") ?: return emptyList()
        val speech = mutableListOf<String>()
        val fallback = mutableListOf<String>()
        array.forEach { element ->
            if (!element.isJsonObject) return@forEach
            val obj = element.asJsonObject
            val name = obj.get("name")?.takeUnless { it.isJsonNull }?.asString?.trim().orEmpty()
            if (name.isEmpty()) return@forEach
            val deprecated = obj.get("is_deprecated")?.takeUnless { it.isJsonNull }?.asBoolean == true
            val endpoints = obj.getAsJsonArray("endpoints")
                ?.mapNotNull { it.takeUnless { e -> e.isJsonNull }?.asString?.lowercase() }
                .orEmpty()
            val isSpeech = endpoints.any { it.contains("audio") || it.contains("transcri") } ||
                isSpeechModelName(name)
            if (isSpeech) {
                speech.add(name)
            } else if (!deprecated) {
                fallback.add(name)
            }
        }
        return (if (speech.isNotEmpty()) speech else fallback).distinct().sorted()
    }

    private fun parseOpenAiCompatibleModels(root: JsonElement): List<String> {
        val array = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> root.asJsonObject.getAsJsonArray("data")
            else -> null
        } ?: return emptyList()
        val all = array.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            (obj.get("id") ?: obj.get("name"))
                ?.takeUnless { it.isJsonNull }
                ?.asString
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }.distinct().sorted()
        val speech = all.filter(::isSpeechModelName)
        return if (speech.isNotEmpty()) speech else all
    }

    private fun isSpeechModelName(name: String): Boolean {
        val lower = name.lowercase()
        return speechKeywords.any { lower.contains(it) }
    }

    private fun normalizedHttpUrl(endpoint: String) = when {
        endpoint.startsWith("https://", ignoreCase = true) ||
            endpoint.startsWith("http://", ignoreCase = true) -> endpoint
        endpoint.startsWith("wss://", ignoreCase = true) -> "https://" + endpoint.substring(6)
        endpoint.startsWith("ws://", ignoreCase = true) -> "http://" + endpoint.substring(5)
        else -> null
    }?.toHttpUrlOrNull()
}
