package io.legado.app.web.mcp

import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.IOException
import java.security.MessageDigest

internal class McpHttpServer(
    host: String,
    port: Int,
    token: String,
    private val protocol: McpProtocol
) : NanoHTTPD(host, port) {
    private val credential = "Bearer $token".toByteArray(Charsets.UTF_8)

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != PATH) return reject(Response.Status.NOT_FOUND)
        if (session.headers.containsKey("origin")) return reject(Response.Status.FORBIDDEN)
        val header = session.headers["authorization"].orEmpty().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(credential, header)) {
            return reject(Response.Status.UNAUTHORIZED).apply { addHeader("WWW-Authenticate", "Bearer") }
        }
        if (session.method != Method.POST) {
            return reject(Response.Status.METHOD_NOT_ALLOWED).apply { addHeader("Allow", "POST") }
        }
        if (session.headers["mcp-protocol-version"]?.let { !McpProtocol.supports(it) } == true) {
            return reject(Response.Status.BAD_REQUEST)
        }
        val mediaType = session.headers["content-type"]?.substringBefore(';')?.trim()
        if (!JSON.equals(mediaType, ignoreCase = true)) return reject(Response.Status.UNSUPPORTED_MEDIA_TYPE)
        val length = session.headers["content-length"]?.toLongOrNull()
        if (length == null || length <= 0L) return reject(Response.Status.BAD_REQUEST)
        if (length > MAX_BYTES) return reject(Response.Status.PAYLOAD_TOO_LARGE)
        val payload = try {
            val bytes = ByteArray(length.toInt())
            DataInputStream(session.inputStream).readFully(bytes)
            bytes.toString(Charsets.UTF_8)
        } catch (_: IOException) {
            return reject(Response.Status.BAD_REQUEST)
        }
        val response = runBlocking { protocol.handle(payload) }
        return if (response == null) {
            newFixedLengthResponse(Response.Status.ACCEPTED, null, "")
        } else {
            newFixedLengthResponse(Response.Status.OK, JSON, response.toString())
        }.apply { addHeader("Cache-Control", "no-store") }
    }

    private fun reject(status: Response.Status): Response =
        newFixedLengthResponse(status, MIME_PLAINTEXT, "").apply {
            addHeader("Connection", "close")
            addHeader("Cache-Control", "no-store")
        }

    companion object {
        const val PATH = "/mcp"
        private const val JSON = "application/json"
        private const val MAX_BYTES = 64L * 1024
    }
}
