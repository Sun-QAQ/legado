package io.legado.app.web.utils

import android.content.res.AssetManager
import android.text.TextUtils
import fi.iki.elonen.NanoHTTPD
import splitties.init.appCtx
import java.io.File
import java.io.IOException


class AssetsWeb(rootPath: String) {
    private val assetManager: AssetManager = appCtx.assets
    private var rootPath = "web"

    init {
        if (!TextUtils.isEmpty(rootPath)) {
            this.rootPath = rootPath
        }
    }

    @Throws(IOException::class)
    fun getResponse(path: String): NanoHTTPD.Response {
        var path1 = path
        path1 = (rootPath + path1).replace("/+".toRegex(), File.separator)
        val inputStream = assetManager.open(path1)
        return NanoHTTPD.newChunkedResponse(
            NanoHTTPD.Response.Status.OK,
            getMimeType(path1),
            inputStream
        ).apply { addHeader("Referrer-Policy", "no-referrer") }
    }

    private fun getMimeType(path: String): String = resolveMimeType(path)

    companion object {
        internal fun resolveMimeType(path: String): String {
            val dotIndex = path.lastIndexOf(".")
            if (dotIndex < 0) return "application/octet-stream"
            val suffix = path.substring(dotIndex)
            return when {
                suffix.equals(".html", ignoreCase = true)
                        || suffix.equals(".htm", ignoreCase = true) -> "text/html"
                suffix.equals(".js", ignoreCase = true)
                        || suffix.equals(".mjs", ignoreCase = true) -> "text/javascript"
                suffix.equals(".css", ignoreCase = true) -> "text/css"
                suffix.equals(".json", ignoreCase = true) -> "application/json"
                suffix.equals(".ico", ignoreCase = true) -> "image/x-icon"
                suffix.equals(".svg", ignoreCase = true) -> "image/svg+xml"
                suffix.equals(".png", ignoreCase = true) -> "image/png"
                suffix.equals(".jpg", ignoreCase = true)
                        || suffix.equals(".jpeg", ignoreCase = true) -> "image/jpeg"
                suffix.equals(".webp", ignoreCase = true) -> "image/webp"
                suffix.equals(".woff", ignoreCase = true) -> "font/woff"
                suffix.equals(".woff2", ignoreCase = true) -> "font/woff2"
                suffix.equals(".ttf", ignoreCase = true) -> "font/ttf"
                suffix.equals(".md", ignoreCase = true) -> "text/markdown; charset=utf-8"
                else -> "application/octet-stream"
            }
        }
    }
}
