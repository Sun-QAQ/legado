package io.legado.app.web

import android.graphics.Bitmap
import fi.iki.elonen.NanoHTTPD
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookController
import io.legado.app.api.controller.ExploreController
import io.legado.app.api.controller.AiChatController
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.ReplaceRuleController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.service.WebService
import io.legado.app.ui.book.agent.HermesConnectionStore
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.stackTraceStr
import io.legado.app.web.utils.AssetsWeb
import io.legado.app.web.utils.CoverResponse
import kotlinx.coroutines.runBlocking
import okio.Pipe
import okio.buffer
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class HttpServer(port: Int, private val onRequest: () -> Unit = { WebService.serve() }) : NanoHTTPD("::", port) {
    private val assetsWeb = AssetsWeb("web")
    private val aiChat = AiChatController()
    private val hermesChats = mutableMapOf<String, AiChatController>()
    private var chatClosed = false

    @Synchronized
    fun closeChat() {
        chatClosed = true
        aiChat.close()
        hermesChats.values.forEach(AiChatController::close)
        hermesChats.clear()
    }

    @Synchronized
    private fun chatFor(connectionId: String?): AiChatController {
        if (connectionId == null || chatClosed) return aiChat
        return hermesChats.getOrPut(connectionId) { AiChatController(connectionId) }
    }

    override fun serve(session: IHTTPSession): Response {
        onRequest()
        var returnData: ReturnData? = null
        val ct = ContentType(session.headers["content-type"]).tryUTF8()
        session.headers["content-type"] = ct.contentTypeHeader
        var uri = session.uri
        val chat by lazy {
            val key = session.headers["authorization"]?.takeIf { it.startsWith("Bearer ") }?.substring(7)
            chatFor(HermesConnectionStore.webConnectionId(appCtx, key))
        }

        val startAt = System.currentTimeMillis()
        LogUtils.d(TAG) {
            "${session.method.name} - $uri - ${WebRequestLog.redactQuery(session.queryParameterString)} - Start($startAt)"
        }

        try {
            when (session.method) {
                Method.OPTIONS -> {
                    val response = newFixedLengthResponse("")
                    response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
                    response.addHeader("Access-Control-Allow-Headers", "content-type, authorization")
                    session.headers["origin"]?.let { response.addHeader("Access-Control-Allow-Origin", it) }
                    response.addHeader("Vary", "Origin")
                    //response.addHeader("Access-Control-Max-Age", "3600");
                    return response
                }

                Method.POST -> {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val postData = files["postData"]

                    returnData = runBlocking {
                        when (uri) {
                            "/aiChat" -> chat.action(postData)
                            "/saveBookSource" -> BookSourceController.saveSource(postData)
                            "/saveBookSources" -> BookSourceController.saveSources(postData)
                            "/deleteBookSources" -> BookSourceController.deleteSources(postData)
                            "/saveBook" -> BookController.saveBook(postData)
                            "/saveBookGroups" -> BookController.saveBookGroups(postData)
                            "/deleteBook" -> BookController.deleteBook(postData)
                            "/saveBookProgress" -> BookController.saveBookProgress(postData)
                            "/addLocalBook" -> BookController.addLocalBook(session.parameters, files)
                            "/saveReadConfig" -> BookController.saveWebReadConfig(postData)
                            "/saveRssSource" -> RssSourceController.saveSource(postData)
                            "/saveRssSources" -> RssSourceController.saveSources(postData)
                            "/deleteRssSources" -> RssSourceController.deleteSources(postData)
                            "/saveReplaceRule" -> ReplaceRuleController.saveRule(postData)
                            "/deleteReplaceRule" -> ReplaceRuleController.delete(postData)
                            "/testReplaceRule" -> ReplaceRuleController.testRule(postData)
                            else -> null
                        }
                    }
                }

                Method.GET -> {
                    val parameters = session.parameters

                    returnData = when (uri) {
                        "/getAiChatConfig" -> runBlocking { chat.config() }
                        "/getAiChat" -> runBlocking { chat.state(parameters["revision"]?.firstOrNull()) }
                        "/getAiChatHistory" -> runBlocking { chat.history() }
                        "/getBookSource" -> BookSourceController.getSource(parameters)
                        "/getBookSources" -> BookSourceController.sources
                        "/getBookSourceGroups" -> BookSourceController.enabledGroups
                        "/getBookshelf" -> BookController.bookshelf
                        "/getBookGroups" -> BookController.bookGroups
                        "/getBookGroup" -> BookController.getBookGroup(parameters)
                        "/getExploreSources" -> ExploreController.sources
                        "/getExploreKinds" -> ExploreController.explore(parameters, true)
                        "/exploreBooks" -> ExploreController.explore(parameters, false)
                        "/getChapterList" -> BookController.getChapterList(parameters)
                        "/refreshToc" -> BookController.refreshToc(parameters)
                        "/getBookContent" -> BookController.getBookContent(parameters)
                        "/cover" -> BookController.getWebCover(parameters)
                        "/image" -> BookController.getImg(parameters)
                        "/getReadConfig" -> BookController.getWebReadConfig()
                        "/getRssSource" -> RssSourceController.getSource(parameters)
                        "/getRssSources" -> RssSourceController.sources
                        "/getReplaceRules" -> ReplaceRuleController.allRules
                        else -> null
                    }
                }

                else -> Unit
            }

            if (returnData == null) {
                if (uri.endsWith("/"))
                    uri += "index.html"
                return assetsWeb.getResponse(uri)
            }

            val coverFile = returnData.data as? File
            val response = if (uri == "/cover" && coverFile != null) {
                CoverResponse.create(coverFile, session.headers["if-none-match"])
            } else if (returnData.data is Bitmap) {
                val outputStream = ByteArrayOutputStream()
                (returnData.data as Bitmap).compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                val byteArray = outputStream.toByteArray()
                outputStream.close()
                val inputStream = ByteArrayInputStream(byteArray)
                newFixedLengthResponse(
                    Response.Status.OK,
                    "image/png",
                    inputStream,
                    byteArray.size.toLong()
                )
            } else {
                val data = returnData.data
                if (data is List<*> && data.size > 3000) {
                    val pipe = Pipe(16 * 1024)
                    Coroutine.async {
                        pipe.sink.buffer().outputStream().bufferedWriter(Charsets.UTF_8).use {
                            GSON.toJson(returnData, it)
                        }
                    }
                    newChunkedResponse(
                        Response.Status.OK,
                        "application/json",
                        pipe.source.buffer().inputStream()
                    )
                } else {
                    newFixedLengthResponse(GSON.toJson(returnData))
                }
            }
            response.addHeader("Access-Control-Allow-Methods", "GET, POST")
            if (uri == "/cover" && coverFile == null) {
                response.addHeader("Cache-Control", "no-store")
            }
            if (uri == "/aiChat" || uri.startsWith("/getAiChat")) {
                response.addHeader("Cache-Control", "no-store")
            }
            session.headers["origin"]?.let { response.addHeader("Access-Control-Allow-Origin", it) }
            response.addHeader("Vary", "Origin")
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - ${WebRequestLog.redactQuery(session.queryParameterString)} - End($startAt)"
            }
            return response
        } catch (e: Exception) {
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - ${WebRequestLog.redactQuery(session.queryParameterString)} - Error End($startAt)\n$e\n${e.stackTraceStr}"
            }
            return newFixedLengthResponse(e.message)
        }

    }

    companion object {
        private const val TAG = "HttpServer"
    }

}
