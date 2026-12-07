package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiSource
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.util.concurrent.TimeUnit

/**
 * AI 供应商通用请求
 */
object AiSourceHelper {

    suspend fun fetchModels(aiSource: AiSource): List<String> {
        val openCodeGo = OpenCodeGo.matches(aiSource.baseUrl)
        val client = (if (openCodeGo) OpenCodeGo.httpClient else okHttpClient).newBuilder()
            .callTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        val body = AiHttp.read(client, {
            addHeaders(requestHeaders(aiSource))
            url(modelListUrl(aiSource.baseUrl))
        }) {
            if (openCodeGo) check(it.isSuccessful) { "OpenCode Go HTTP ${it.code}" }
            it.body.text()
        }
        return parseModelList(body, openCodeGo)
    }

    internal fun requestHeaders(aiSource: AiSource, sessionId: String? = null): Map<String, String> {
        val headers = HashMap(aiSource.getHeaderMap())
        val authorizationKeys = headers.keys.filter { it.equals("Authorization", ignoreCase = true) }
        val customAuth = headers["Authorization"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: authorizationKeys.firstNotNullOfOrNull { headers[it]?.trim()?.takeIf { value -> value.isNotEmpty() } }
        authorizationKeys.forEach { headers.remove(it) }
        val apiKey = aiSource.apiKey.trim()
        val authorization = customAuth ?: apiKey.takeIf { it.isNotEmpty() }?.let {
            if (it.startsWith("Bearer ", ignoreCase = true)) "Bearer ${it.substring(7).trimStart()}" else "Bearer $it"
        }
        if (authorization != null) headers["Authorization"] = authorization
        if (OpenCodeGo.matches(aiSource.baseUrl)) OpenCodeGo.addHeaders(headers, sessionId)
        return headers
    }

    internal fun chatCompletionsUrl(baseUrl: String): String =
        (if (OpenCodeGo.matches(baseUrl)) OpenCodeGo.BASE_URL else baseUrl.trimEnd('/')) + "/chat/completions"

    internal fun modelListUrl(baseUrl: String): String = if (OpenCodeGo.matches(baseUrl)) {
        OpenCodeGo.MODELS_URL
    } else {
        baseUrl.trimEnd('/') + "/models"
    }

    internal fun parseModelList(body: String, openCodeGo: Boolean): List<String> {
        val json = GSON.fromJsonObject<Map<String, Any>>(body).getOrThrow()
        @Suppress("UNCHECKED_CAST")
        val data = json["data"] as? List<Map<String, Any>> ?: emptyList()
        return data.asSequence()
            .filter { !openCodeGo || it["type"] == null || it["type"] == "chat" }
            .mapNotNull { item -> (item["id"] as? String)?.takeIf { it.isNotBlank() } }
            .distinct()
            .sorted()
            .toList()
    }

}
