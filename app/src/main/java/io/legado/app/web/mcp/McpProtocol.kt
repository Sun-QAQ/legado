package io.legado.app.web.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.exception.NoStackTraceException
import io.legado.app.ui.book.agent.AgentReadingToolContext
import io.legado.app.ui.book.agent.AgentTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Stateless Streamable HTTP JSON-RPC. Both chat modes discover tools from AgentTools. */
internal class McpProtocol(
    private val reading: AgentReadingToolContext,
    private val disabledTools: () -> Set<String>,
    private val version: String
) {
    private val toolCalls = Semaphore(4)

    suspend fun handle(payload: String): JsonObject? {
        val request = try {
            JsonParser.parseString(payload)
        } catch (_: Exception) {
            return error(null, -32700, "Parse error")
        }
        if (!request.isJsonObject) return error(null, -32600, "Invalid request")
        val message = request.asJsonObject
        val id = message.get("id")
        val method = message.string("method")
        if (message.string("jsonrpc") != "2.0" || method.isNullOrBlank() || (id != null && !validId(id))) {
            return error(null, -32600, "Invalid request")
        }
        if (id == null) return null
        val params = message.get("params")
        if (params != null && !params.isJsonObject) return error(id, -32602, "Expected an object for params")
        val args = params?.asJsonObject ?: JsonObject()
        val result = when (method) {
            "initialize" -> initialize(args)
            "ping" -> JsonObject()
            "tools/list" -> listTools()
            "tools/call" -> return callTool(id, args)
            else -> return error(id, -32601, "Method not found")
        }
        return reply(id, "result", result)
    }

    private fun initialize(params: JsonObject) = JsonObject().apply {
        addProperty("protocolVersion", params.string("protocolVersion")?.takeIf(::supports) ?: LATEST_VERSION)
        add("capabilities", JsonObject().apply { add("tools", JsonObject()) })
        add("serverInfo", JsonObject().apply {
            addProperty("name", "legado")
            addProperty("version", version)
        })
    }

    private fun listTools() = JsonObject().apply {
        add("tools", JsonArray().apply {
            AgentTools.mcpTools(disabledTools()).forEach { tool ->
                add(JsonObject().apply {
                    addProperty("name", tool.name)
                    addProperty("description", tool.description)
                    add("inputSchema", tool.parameters.deepCopy())
                    add("annotations", JsonObject().apply {
                        addProperty("readOnlyHint", true)
                    })
                })
            }
        })
    }

    private suspend fun callTool(id: JsonElement, params: JsonObject): JsonObject {
        val name = params.string("name")
        val tool = AgentTools.mcpTools(disabledTools()).firstOrNull { it.name == name }
            ?: return error(id, -32602, "Unknown or disabled tool")
        val arguments = params.get("arguments")
        if (arguments != null && !arguments.isJsonObject) {
            return error(id, -32602, "Expected an object for arguments")
        }
        val args = arguments?.asJsonObject ?: JsonObject()
        if (!accepts(tool.parameters, args)) return error(id, -32602, "Invalid tool arguments")
        val result = try {
            val text = withTimeoutOrNull(60_000L) {
                toolCalls.withPermit { tool.execute(reading, args) }
            }
            if (text == null) toolResult("Legado tool timed out", true) else toolResult(text, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NoStackTraceException) {
            toolResult(e.message ?: "Legado could not read the requested data", true)
        } catch (_: Exception) {
            toolResult("Legado could not run this tool", true)
        }
        return reply(id, "result", result)
    }

    private fun accepts(schema: JsonObject, arguments: JsonObject): Boolean {
        if (schema.getAsJsonArray("required").any { arguments.get(it.asString)?.isJsonNull != false }) return false
        return schema.getAsJsonObject("properties").entrySet().all { (name, definition) ->
            val value = arguments.get(name) ?: return@all true
            if (!value.isJsonPrimitive) return@all false
            val type = definition.asJsonObject
            val primitive = value.asJsonPrimitive
            when (type.string("type")) {
                "string" -> primitive.isString && (type.getAsJsonArray("enum")?.contains(value) != false)
                "integer" -> primitive.isNumber && primitive.asString.toIntOrNull() != null
                else -> false
            }
        }
    }

    private fun toolResult(text: String, isError: Boolean) = JsonObject().apply {
        add("content", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", text)
            })
        })
        addProperty("isError", isError)
    }

    private fun error(id: JsonElement?, code: Int, message: String): JsonObject =
        reply(id, "error", JsonObject().apply {
            addProperty("code", code)
            addProperty("message", message)
        })

    private fun reply(id: JsonElement?, key: String, value: JsonObject) = JsonObject().apply {
        addProperty("jsonrpc", "2.0")
        add("id", id ?: JsonNull.INSTANCE)
        add(key, value)
    }

    private fun validId(id: JsonElement): Boolean =
        id.isJsonPrimitive && (id.asJsonPrimitive.isString || id.asString.toLongOrNull() != null)

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    companion object {
        private const val LATEST_VERSION = "2025-11-25"
        fun supports(version: String) = version == LATEST_VERSION || version == "2025-06-18"
    }
}
