package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AtomicFile
import androidx.annotation.Keep
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID

@Keep
internal enum class HermesProtocol(val label: String) {
    RUNS("Runs"), RESPONSES("Responses")
}

internal class HermesConnection(
    val url: HttpUrl,
    val token: String,
    val protocol: HermesProtocol,
    val credentialId: String,
    val webKey: String? = null
) {
    val id: String get() = url.toString()

    companion object {
        fun create(
            address: String,
            token: String,
            protocol: HermesProtocol,
            existing: HermesConnection?,
            allowWeb: Boolean = false
        ): HermesConnection {
            val parsed = address.trim().toHttpUrlOrNull()
            require(parsed != null && parsed.isHttps && parsed.username.isEmpty() &&
                parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
            ) { "请输入有效的 Hermes HTTPS 服务地址" }
            require(token.isNotBlank() && token.all { it.code in 33..126 }) { "请输入有效的 Hermes API Key" }
            val path = parsed.encodedPath.trimEnd('/').removeSuffix("/v1")
            val url = parsed.newBuilder().encodedPath("$path/").build()
            val credentialId = existing?.takeIf { it.url == url && it.token == token }?.credentialId
                ?: UUID.randomUUID().toString()
            val webKey = if (allowWeb) {
                existing?.takeIf { it.credentialId == credentialId }?.webKey ?: UUID.randomUUID().toString()
            } else null
            return HermesConnection(url, token, protocol, credentialId, webKey)
        }
    }
}

/** Private to the installation and excluded from the App's exported preferences. */
internal object HermesConnectionStore {
    @Synchronized
    fun read(context: Context): HermesConnection? {
        val data = try {
            JsonParser.parseString(file(context).readFully().toString(Charsets.UTF_8)).asJsonObject
        } catch (_: FileNotFoundException) {
            return null
        }
        return HermesConnection(
            checkNotNull(data.string("url")?.toHttpUrlOrNull()),
            checkNotNull(data.string("token")),
            HermesProtocol.valueOf(checkNotNull(data.string("protocol"))),
            checkNotNull(data.string("credentialId")),
            data.string("webKey")
        )
    }

    @Synchronized
    fun save(context: Context, connection: HermesConnection) {
        val file = file(context)
        val data = JsonObject().apply {
            addProperty("url", connection.url.toString())
            addProperty("token", connection.token)
            addProperty("protocol", connection.protocol.name)
            addProperty("credentialId", connection.credentialId)
            connection.webKey?.let { addProperty("webKey", it) }
        }.toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun authorizesWeb(context: Context, key: String?): Boolean {
        if (key == null || key.length != 36) return false
        val expected = runCatching { read(context)?.webKey }.getOrNull() ?: return false
        return MessageDigest.isEqual(expected.toByteArray(), key.toByteArray())
    }

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "hermes-connection.json"))
}

@Keep
internal data class HermesConversation(
    val connectionId: String,
    val protocol: HermesProtocol,
    val sessionId: String,
    val previousResponseId: String? = null,
    val pending: HermesPendingTurn? = null
)

@Keep
internal data class HermesPendingTurn(
    val messageId: String,
    val credentialId: String,
    val submittedAt: Long,
    val remoteId: String? = null
)
