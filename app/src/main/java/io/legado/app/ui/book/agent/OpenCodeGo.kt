package io.legado.app.ui.book.agent

import androidx.annotation.StringRes
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.utils.GSON
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal object OpenCodeGo {
    const val NAME = "OpenCode Go"
    const val BASE_URL = "https://opencode.ai/inference/go/openai/v1"
    const val MODELS_URL = "https://opencode.ai/inference/go/v1/models"
    const val DEFAULT_MODEL = "glm-5.3-flash"

    private const val SESSION_HEADER = "x-opencode-session"
    private const val SESSION_PLACEHOLDER = "{{conversationId}}"
    private val userAgent = "Legado/${BuildConfig.VERSION_NAME}"
    private val presetHeaders = mapOf(
        AppConst.UA_NAME to userAgent,
        SESSION_HEADER to SESSION_PLACEHOLDER
    )

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder().followSslRedirects(false).build()
    }

    fun matches(baseUrl: String): Boolean {
        val url = baseUrl.toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.host != "opencode.ai" || url.port != 443) return false
        return when (url.encodedPath.trimEnd('/')) {
            "/inference/go/openai/v1", "/zen/go/v1" -> true
            else -> false
        }
    }

    @StringRes
    fun accessError(body: String?): Int {
        val error = body?.let {
            runCatching { JsonParser.parseString(it).asJsonObject.getAsJsonObject("error") }.getOrNull()
        }
        val type = (error?.get("type") as? JsonPrimitive)?.asString
        val message = (error?.get("message") as? JsonPrimitive)?.asString
        return when {
            type == "EntitlementError" -> R.string.ai_opencode_go_entitlement_error
            message?.trim()?.removeSuffix(".")?.equals("Request blocked by upstream provider", ignoreCase = true) == true ->
                R.string.ai_opencode_go_upstream_blocked
            else -> R.string.ai_opencode_go_access_error
        }
    }

    fun updatePresetHeaders(text: String, selected: Boolean): String {
        val headers = if (text.isBlank()) {
            JsonObject()
        } else {
            runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return text
        }
        var changed = false
        for ((name, value) in presetHeaders) {
            val key = headers.keySet().firstOrNull { it.equals(name, ignoreCase = true) }
            if (selected && key == null) {
                headers.addProperty(name, value)
                changed = true
            } else if (!selected && key != null && headers[key] == JsonPrimitive(value)) {
                headers.remove(key)
                changed = true
            }
        }
        if (!changed) return text
        return if (headers.size() == 0) "" else GSON.toJson(headers)
    }

    fun addHeaders(headers: MutableMap<String, String>, sessionId: String?) {
        val userAgentKey = headers.keys.firstOrNull { it.equals(AppConst.UA_NAME, ignoreCase = true) }
            ?: AppConst.UA_NAME
        if (headers[userAgentKey].isNullOrBlank()) headers[userAgentKey] = userAgent

        val sessionKey = headers.keys.firstOrNull { it.equals(SESSION_HEADER, ignoreCase = true) }
            ?: SESSION_HEADER
        val configuredSession = headers[sessionKey]
        if (configuredSession.isNullOrBlank() || configuredSession == SESSION_PLACEHOLDER) {
            if (sessionId == null) headers.remove(sessionKey) else headers[sessionKey] = sessionId
        }
    }
}
