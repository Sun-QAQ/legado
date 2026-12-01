package io.legado.app.ui.book.agent

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPersona
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal data class AiPersonaEditorState(
    val persona: AiPersona? = null,
    val avatar: String? = null,
    val busy: Boolean = false,
    val saved: Boolean = false
)

class AiPersonaEditViewModel(app: Application, private val stateHandle: SavedStateHandle) :
    BaseViewModel(app) {

    private val existingId = stateHandle.get<Long>("id")
    private val personaId = existingId ?: stateHandle.get<Long>("newPersonaId")
        ?: System.currentTimeMillis().also { stateHandle["newPersonaId"] = it }
    internal val isDefault = personaId == AiPersona.DEFAULT_ID
    private val _state = MutableStateFlow(AiPersonaEditorState())
    internal val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val persona = withContext(Dispatchers.IO) {
                    when {
                        existingId == null -> AiPersona(id = personaId)
                        isDefault -> appDb.aiPersonaDao.get(personaId) ?: AiPersona(id = personaId)
                        else -> checkNotNull(appDb.aiPersonaDao.get(personaId))
                    }
                }
                val draft = stateHandle.get<String>("draftAvatar")
                _state.value = AiPersonaEditorState(
                    persona = persona,
                    avatar = if (draft == null) persona.avatar else draft.ifEmpty { null }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("读取 AI 人格失败", e)
                context.toastOnUi(R.string.ai_persona_load_error)
            }
        }
    }

    internal fun selectAvatar(uri: Uri) = edit(R.string.ai_persona_avatar_read_error) {
        val avatar = runInterruptible(Dispatchers.IO) { readPersonaAvatar(context, uri) }
        setAvatar(avatar)
    }

    internal fun removeAvatar() {
        if (!_state.value.busy) setAvatar(null)
    }

    private fun setAvatar(avatar: String?) {
        stateHandle["draftAvatar"] = avatar.orEmpty()
        _state.update { it.copy(avatar = avatar) }
    }

    internal fun save(name: String, prompt: String) = edit(R.string.ai_persona_save_error) { current ->
        val persona = requireNotNull(current.persona)
        withContext(Dispatchers.IO) {
            if (isDefault && current.avatar == null) appDb.aiPersonaDao.delete(persona.id)
            else appDb.aiPersonaDao.insert(persona.copy(
                name = if (isDefault) persona.name else name,
                prompt = if (isDefault) persona.prompt else prompt,
                lastUpdateTime = System.currentTimeMillis(),
                avatar = current.avatar
            ))
        }
        _state.update { it.copy(saved = true) }
    }

    private fun edit(error: Int, action: suspend (AiPersonaEditorState) -> Unit) {
        val current = _state.value
        if (current.persona == null || current.busy || current.saved) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                action(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put(context.getString(error), e)
                context.toastOnUi(error)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

}
