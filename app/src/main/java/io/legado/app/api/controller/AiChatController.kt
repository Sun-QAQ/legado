package io.legado.app.api.controller

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.api.ReturnData
import io.legado.app.data.appDb
import io.legado.app.ui.book.agent.AgentViewModel
import io.legado.app.ui.book.agent.AgentAttachments
import io.legado.app.ui.book.agent.AgentAttachmentUpload
import io.legado.app.ui.book.agent.AgentConversationCodec
import io.legado.app.ui.book.agent.AiSourceHelper
import io.legado.app.ui.book.agent.canAccessHermesConversation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/** Web 仅传输对话状态；供应商凭据与请求始终留在 App。生命周期随 WebService。 */
class AiChatController(private val hermesConnectionId: String? = null) {
    private val store = ViewModelStore()
    private val mutex = Mutex()
    private var model: AgentViewModel? = null
    private var closed = false
    private val availableModels = mutableMapOf<Long, List<String>>()
    private val stateTracker = AiChatStateTracker()
    private val hermesAuthorized get() = hermesConnectionId != null
    private val conversationPreferenceKey = when {
        hermesConnectionId == null -> "webAiConversationId"
        hermesConnectionId.startsWith("https://") -> "webHermesConversationId"
        else -> "webHermesConversationId.$hermesConnectionId"
    }

    private suspend fun <T : Any> withAgent(block: suspend (AgentViewModel) -> T): ReturnData =
        try {
            withContext(Dispatchers.Main.immediate) {
                mutex.withLock {
                    check(!closed) { "Web 服务已停止" }
                    val agent = model ?: ViewModelProvider(
                        store,
                        object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                return AgentViewModel(
                                    appCtx.applicationContext as Application,
                                    conversationPreferenceKey = conversationPreferenceKey,
                                    restoreLatestConversation = false
                                ) as T
                            }
                        }
                    )["web-ai-chat", AgentViewModel::class.java].also {
                        model = it
                        it.startConversationHistory { saved ->
                            canAccessHermesConversation(saved.hermesStateJson, hermesConnectionId)
                        }?.join()
                        refreshSelection(it)
                    }
                    ReturnData().setData(block(agent))
                }
            }
        } catch (e: Exception) {
            ReturnData().setErrorMsg(e.localizedMessage ?: "AI 对话操作失败")
        }

    private suspend fun refreshSelection(agent: AgentViewModel) {
        val (sources, personas) = withContext(Dispatchers.IO) {
            appDb.aiSourceDao.allEnabled to appDb.aiPersonaDao.all
        }
        agent.restorePersona(personas)
        agent.restoreSupplier(sources)
    }

    suspend fun config(): ReturnData = withAgent { agent ->
        refreshSelection(agent)
        val (sources, personas) = withContext(Dispatchers.IO) {
            appDb.aiSourceDao.allEnabled to appDb.aiPersonaDao.all
        }
        val suppliers = withContext(Dispatchers.IO) {
            sources.map { source -> async {
                if (source.enabledModels != null) return@async AiChatPayload.supplier(source)
                var modelError: String? = null
                val models = try {
                    withTimeout(15000) { AiSourceHelper.fetchModels(source) }.also {
                        check(it.isNotEmpty()) { "供应商未返回模型列表" }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    modelError = "模型列表获取失败，显示已保存的模型：${e.localizedMessage ?: "请求失败"}"
                    source.getModelList()
                }
                val selectedModel = agent.selectedSource.value?.takeIf { it.id == source.id }?.model
                AiChatPayload.supplier(source, models + listOfNotNull(selectedModel), modelError)
            } }.awaitAll()
        }
        availableModels.clear()
        suppliers.forEach { payload ->
            @Suppress("UNCHECKED_CAST")
            val models = payload["models"] as List<String>
            availableModels[(payload["id"] as String).toLong()] = models
        }
        mapOf(
            "suppliers" to suppliers,
            "personas" to personas.map { mapOf("id" to it.id.toString(), "name" to it.name) },
            "supplierId" to (agent.selectedSource.value?.id ?: 0L).toString(),
            "personaId" to agent.currentPersonaId.value.toString(),
            "hermesAuthorized" to hermesAuthorized
        )
    }

    suspend fun state(revision: String? = null): ReturnData = withAgent { snapshot(it, revision) }

    suspend fun history(): ReturnData = withAgent {
        withContext(Dispatchers.IO) {
            appDb.aiConversationDao.observeAll().first().filter {
                canAccessHermesConversation(it.hermesStateJson, hermesConnectionId)
            }.map {
                mapOf("id" to it.id, "title" to it.title, "updatedAt" to it.updatedAt)
            }
        }
    }

    suspend fun action(body: String?): ReturnData = withAgent { agent ->
        require((body?.length ?: 0) <= 15 * 1024 * 1024) { "附件请求过大" }
        val json = JsonParser.parseString(body ?: "{}").asJsonObject
        fun text(key: String) = json.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        when (text("action")) {
            "send" -> {
                check(!agent.waiting.value) { "请等待当前回复完成或停止生成" }
                val uploads = json.getAsJsonArray("attachments")?.map { item ->
                    AgentAttachmentUpload(item.asJsonObject.get("name").asString, item.asJsonObject.get("dataUrl").asString)
                }.orEmpty()
                if (agent.isHermes) {
                    check(hermesAuthorized) { "请先授权网页访问 Hermes" }
                    require(uploads.isEmpty()) { "Cloud Hermes 支持文本消息" }
                    val message = text("text").trim()
                    require(message.isNotEmpty() && message.length <= 32000) { "请输入 1 至 32000 字" }
                    agent.send(message)
                    return@withAgent snapshot(agent)
                }
                val prepared = withContext(Dispatchers.IO) { AgentAttachments.prepare(uploads) }
                val message = text("text").trim().ifEmpty { if (prepared.isNotEmpty()) "请分析这些附件。" else "" }
                require(message.isNotEmpty() && message.length <= 32000) { "请输入消息或添加附件，文字不超过 32000 字" }
                refreshSelection(agent)
                check(!agent.selectedSource.value?.model.isNullOrBlank()) { "请先选择 AI 供应商和模型" }
                if (prepared.isEmpty()) agent.send(message) else agent.sendAttachments(message, prepared)
            }
            "cancel" -> agent.cancel()
            "resumeHermes" -> {
                check(hermesAuthorized && agent.isHermes) { "请先授权网页访问 Hermes" }
                agent.resumeHermes()
            }
            "agent" -> {
                val backend = text("backend")
                require(backend == "local" || backend == "hermes") { "未知 Agent" }
                check(backend != "hermes" || hermesAuthorized) { "请先授权网页访问 Hermes" }
                agent.switchAgent(hermesConnectionId.takeIf { backend == "hermes" })
            }
            "new" -> {
                check(agent.canChangeConversation()) { "请等待当前回复完成或停止生成" }
                agent.newConversation().join()
            }
            "open" -> {
                check(agent.canChangeConversation()) { "请等待当前回复完成或停止生成" }
                val id = text("id")
                val summary = withContext(Dispatchers.IO) { appDb.aiConversationDao.summary(id) }
                check(summary != null && canAccessHermesConversation(summary.hermesStateJson, hermesConnectionId)) {
                    "对话不存在"
                }
                agent.openConversation(id)?.join()
            }
            "rename" -> {
                val id = text("id")
                val title = AgentConversationCodec.customTitle(text("title"))
                require(id.isNotBlank() && title != null) { "请输入 1 至 80 字的对话标题" }
                val summary = withContext(Dispatchers.IO) { appDb.aiConversationDao.summary(id) }
                check(summary != null && canAccessHermesConversation(summary.hermesStateJson, hermesConnectionId)) {
                    "对话不存在"
                }
                var renamed = false
                agent.renameConversation(id, title) { renamed = it }.join()
                check(renamed) { "重命名失败" }
            }
            "delete" -> {
                check(agent.canChangeConversation()) { "请等待当前回复完成或停止生成" }
                val id = text("id")
                val summary = withContext(Dispatchers.IO) { appDb.aiConversationDao.summary(id) }
                check(summary != null && canAccessHermesConversation(summary.hermesStateJson, hermesConnectionId)) {
                    "对话不存在"
                }
                val job = agent.deleteConversation(id)
                check(job != null) { "当前对话正在运行，暂无法删除" }
                job.join()
            }
            "supplier" -> {
                check(!agent.waiting.value) { "生成时不能切换供应商" }
                val source = withContext(Dispatchers.IO) { appDb.aiSourceDao.get(text("id").toLong()) }
                check(source != null && source.enabled) { "供应商未启用或已删除" }
                val requestedModel = text("model")
                val current = agent.selectedSource.value?.takeIf { it.id == source.id }?.model
                if (requestedModel.isNotBlank()) {
                    val models = source.getConversationModels(
                        source.getModelList() + availableModels[source.id].orEmpty() + listOfNotNull(current)
                    )
                    check(requestedModel in models) { "模型列表已变更，请刷新页面重新选择" }
                }
                val model = source.resolveModel(requestedModel.ifBlank { current.orEmpty() })
                check(model.isNotBlank()) { "请先为供应商勾选可用模型" }
                agent.selectModel(source, model)
            }
            "persona" -> {
                check(!agent.waiting.value) { "生成时不能切换角色" }
                val id = text("id").toLong()
                check(agent.canSelectPersona(id)) { appCtx.getString(R.string.agent_persona_requires_new_chat) }
                if (id == 0L) agent.selectDefaultPersona() else {
                    val persona = withContext(Dispatchers.IO) { appDb.aiPersonaDao.get(id) }
                    check(persona != null) { "角色已删除" }
                    agent.selectPersona(persona.id, persona.name, persona.prompt)
                }
            }
            "more" -> {
                check(!agent.waiting.value) { "请等待当前搜索完成" }
                agent.continueSearch()
            }
            else -> error("不支持的 AI 对话操作")
        }
        snapshot(agent)
    }

    private suspend fun snapshot(agent: AgentViewModel, revision: String? = null): Map<String, Any?> {
        val source = agent.restoreSupplier(withContext(Dispatchers.IO) { appDb.aiSourceDao.allEnabled })
        return stateTracker.snapshot(mapOf(
            "conversationId" to agent.currentConversationId.value,
            "conversationTitle" to agent.currentConversationTitle.value,
            "waiting" to agent.waiting.value,
            "supplierId" to (source?.id ?: 0L).toString(),
            "model" to source?.model.orEmpty(),
            "personaId" to agent.currentPersonaId.value.toString(),
            "agent" to if (agent.isHermes) "hermes" else "local",
            "hermesProtocol" to agent.hermes.value?.protocol?.label,
            "hermesPending" to (agent.hermes.value?.pending != null),
            "hermesStopping" to agent.hermesStopping.value,
            "hermesNotice" to agent.hermesNotice.value,
            "messages" to agent.messages.value.mapIndexed { index, message ->
                AiChatPayload.message(
                    message, agent.streamingText.value, "legacy:$index", appCtx.getString(R.string.agent_voice_message)
                )
            }
        ), revision)
    }

    /** 由 WebService 在主线程销毁，取消流式请求和后台任务。 */
    fun close() {
        closed = true
        model?.detachRequest()
        store.clear()
        model = null
    }
}
