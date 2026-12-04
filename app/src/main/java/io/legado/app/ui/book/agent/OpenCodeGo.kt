package io.legado.app.ui.book.agent

import io.legado.app.BuildConfig
import io.legado.app.constant.AppConst
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal object OpenCodeGo {
    const val NAME = "OpenCode Go"
    const val BASE_URL = "https://opencode.ai/inference/go/openai/v1"
    const val MODELS_URL = "https://opencode.ai/inference/go/v1/models"
    const val DEFAULT_MODEL = "glm-5.3-flash"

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

    fun addHeaders(headers: MutableMap<String, String>, sessionId: String?) {
        if (headers.keys.none { it.equals(AppConst.UA_NAME, ignoreCase = true) }) {
            headers[AppConst.UA_NAME] = "Legado/${BuildConfig.VERSION_NAME}"
        }
        if (sessionId != null && headers.keys.none { it.equals(SESSION_HEADER, ignoreCase = true) }) {
            headers[SESSION_HEADER] = sessionId
        }
    }

    private const val SESSION_HEADER = "x-opencode-session"
}
