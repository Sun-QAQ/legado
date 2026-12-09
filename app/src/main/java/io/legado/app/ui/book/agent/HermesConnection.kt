package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AtomicFile
import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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

internal data class HermesContactProfile(
    val name: String,
    val avatar: String? = null
)

internal class HermesConnection(
    val url: HttpUrl,
    val token: String,
    val protocol: HermesProtocol,
    val credentialId: String,
    val webKey: String?,
    val id: String,
    val name: String,
    val avatar: String? = null
) {
    fun withProfile(name: String, avatar: String?): HermesConnection {
        val alias = sanitizeName(name)
        require(alias.isNotBlank() && alias.length <= MAX_NAME_LENGTH)
        return HermesConnection(url, token, protocol, credentialId, webKey, id, alias, avatar)
    }

    companion object {
        const val DEFAULT_NAME = "Cloud Hermes"
        const val MAX_NAME_LENGTH = 60

        private fun sanitizeName(name: String): String =
            name.replace(Regex("[\\r\\n]+"), " ").trim()

        fun create(
            address: String,
            token: String,
            protocol: HermesProtocol,
            existing: HermesConnection?,
            allowWeb: Boolean = false,
            name: String = existing?.name ?: DEFAULT_NAME,
            avatar: String? = existing?.avatar
        ): HermesConnection {
            val alias = sanitizeName(name)
            require(alias.isNotBlank() && alias.length <= MAX_NAME_LENGTH)
            val parsed = address.trim().toHttpUrlOrNull()
            require(parsed != null && parsed.isHttps && parsed.username.isEmpty() &&
                parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
            ) { "请输入有效的 Hermes HTTPS 服务地址" }
            require(token.isNotBlank() && token.all { it.code in 33..126 }) { "请输入有效的 Hermes API Key" }
            val path = parsed.encodedPath.trimEnd('/').removeSuffix("/v1")
            val url = parsed.newBuilder().encodedPath("$path/").build()
            val sameEndpoint = existing?.takeIf { it.url == url }
            val credentialId = sameEndpoint?.takeIf { it.token == token }?.credentialId
                ?: UUID.randomUUID().toString()
            val webKey = if (allowWeb) {
                existing?.takeIf { it.credentialId == credentialId }?.webKey ?: UUID.randomUUID().toString()
            } else null
            return HermesConnection(
                url, token, protocol, credentialId, webKey, sameEndpoint?.id ?: UUID.randomUUID().toString(), alias, avatar
            )
        }
    }
}

/** Private to the installation and excluded from the App's exported preferences. */
internal object HermesConnectionStore {
    private val _profiles = MutableStateFlow<Map<String, HermesContactProfile>>(emptyMap())
    val profiles = _profiles.asStateFlow()

    @Synchronized
    fun readAll(context: Context): List<HermesConnection> {
        val connections = try {
            decodeHermesConnections(file(context).readFully().toString(Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            emptyList()
        }
        publish(connections)
        return connections
    }

    fun read(context: Context, id: String): HermesConnection? =
        readAll(context).firstOrNull { it.id == id }

    @Synchronized
    fun save(context: Context, connection: HermesConnection, previousId: String?) {
        val connections = readAll(context).toMutableList()
        if (previousId == null) {
            connections.add(connection)
        } else {
            val index = connections.indexOfFirst { it.id == previousId }
            check(index >= 0) { "这条 Hermes 连接已删除" }
            connections[index] = connection
        }
        write(context, connections)
    }

    @Synchronized
    fun updateProfile(
        context: Context,
        id: String,
        name: String,
        avatar: String?,
        avatarChanged: Boolean
    ): String? {
        val connections = readAll(context).toMutableList()
        val index = connections.indexOfFirst { it.id == id }
        check(index >= 0) { "这条 Hermes 连接已删除" }
        val existing = connections[index]
        val previousAvatar = existing.avatar
        val nextAvatar = if (avatarChanged) avatar else previousAvatar
        connections[index] = existing.withProfile(name, nextAvatar)
        write(context, connections)
        return previousAvatar.takeIf { nextAvatar != previousAvatar }
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        val connections = readAll(context)
        val removed = connections.firstOrNull { it.id == id }
        write(context, connections.filterNot { it.id == id })
        PersonaAvatarFiles.delete(context, removed?.avatar, GifAvatarStorage.FILE)
    }

    private fun write(context: Context, connections: List<HermesConnection>) {
        val file = file(context)
        val data = encodeHermesConnections(connections).toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
        publish(connections)
    }

    private fun publish(connections: List<HermesConnection>) {
        _profiles.value = connections.associate { it.id to HermesContactProfile(it.name, it.avatar) }
    }

    fun webConnectionId(context: Context, key: String?): String? {
        if (key == null || key.length != 36) return null
        return runCatching { authorizedHermesConnectionId(readAll(context), key) }.getOrNull()
    }

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "hermes-connection.json"))
}

internal fun decodeHermesConnections(json: String): List<HermesConnection> {
    val root = JsonParser.parseString(json)
    val legacy = root.isJsonObject
    val entries = if (legacy) listOf(root) else root.asJsonArray.toList()
    return entries.map { entry ->
        val data = entry.asJsonObject
        val url = checkNotNull(data.string("url")?.toHttpUrlOrNull())
        HermesConnection(
            url,
            checkNotNull(data.string("token")),
            HermesProtocol.valueOf(checkNotNull(data.string("protocol"))),
            checkNotNull(data.string("credentialId")),
            data.string("webKey"),
            if (legacy) url.toString() else checkNotNull(data.string("id")),
            if (legacy) HermesConnection.DEFAULT_NAME else checkNotNull(data.string("name")),
            data.string("avatar")
        )
    }
}

internal fun encodeHermesConnections(connections: List<HermesConnection>): String = JsonArray().apply {
    connections.forEach { connection ->
        add(JsonObject().apply {
            addProperty("id", connection.id)
            addProperty("name", connection.name)
            addProperty("url", connection.url.toString())
            addProperty("token", connection.token)
            addProperty("protocol", connection.protocol.name)
            addProperty("credentialId", connection.credentialId)
            connection.webKey?.let { addProperty("webKey", it) }
            connection.avatar?.let { addProperty("avatar", it) }
        })
    }
}.toString()

internal fun authorizedHermesConnectionId(connections: List<HermesConnection>, key: String): String? {
    val supplied = key.toByteArray(Charsets.UTF_8)
    return connections.firstOrNull { connection ->
        connection.webKey?.let { MessageDigest.isEqual(it.toByteArray(Charsets.UTF_8), supplied) } == true
    }?.id
}

internal fun canAccessHermesConversation(state: String?, connectionId: String?): Boolean =
    state == null || (connectionId != null &&
        hermesConversationConnectionId(state) == connectionId)

internal fun hermesConversationConnectionId(state: String): String? =
    runCatching { JsonParser.parseString(state).asJsonObject.string("connectionId") }.getOrNull()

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
    val remoteId: String? = null,
    val fishVoice: Boolean? = null
)
