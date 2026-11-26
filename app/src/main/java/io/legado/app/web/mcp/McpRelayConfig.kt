package io.legado.app.web.mcp

import android.content.Context
import android.util.AtomicFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileNotFoundException

internal class McpRelayConfig private constructor(val url: HttpUrl, val token: String) {
    val address: String get() = "wss://" + url.toString().removePrefix("https://")

    companion object {
        private val tokenPattern = Regex("[A-Za-z0-9_-]{32,128}")

        fun parseAddress(value: String): HttpUrl? {
            val address = value.trim()
            val httpAddress = if (address.startsWith("wss://", ignoreCase = true)) {
                "https://" + address.substring(6)
            } else {
                address
            }
            return httpAddress.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                    it.query == null && it.fragment == null && it.encodedPath != "/"
            }
        }

        fun validToken(value: String): Boolean = tokenPattern.matches(value)

        fun create(url: HttpUrl, token: String) = McpRelayConfig(url, token)
    }
}

internal object McpRelayConfigStore {
    fun read(context: Context): McpRelayConfig? {
        val data = try {
            JsonParser.parseString(file(context).readFully().toString(Charsets.UTF_8)).asJsonObject
        } catch (_: FileNotFoundException) {
            return null
        }
        val url = McpRelayConfig.parseAddress(data.get("address").asString) ?: return null
        val token = data.get("token").asString.takeIf(McpRelayConfig::validToken) ?: return null
        return McpRelayConfig.create(url, token)
    }

    fun save(context: Context, config: McpRelayConfig) {
        val data = JsonObject().apply {
            addProperty("address", config.address)
            addProperty("token", config.token)
        }.toString().toByteArray(Charsets.UTF_8)
        val file = file(context)
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "mcp-relay.json"))
}
