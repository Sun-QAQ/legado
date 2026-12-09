package io.legado.app.ui.book.agent

import android.app.Application
import android.net.Uri
import android.util.AtomicFile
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
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class AiPersonaEditorState(
    val persona: AiPersona? = null,
    val avatar: String? = null,
    val busy: Boolean = false,
    val saved: Boolean = false
)

class AiPersonaEditViewModel(app: Application, private val stateHandle: SavedStateHandle) :
    BaseViewModel(app) {

    private val hermesId = stateHandle.get<String>("hermesId")
    private val existingId = stateHandle.get<Long>("id")
    private val personaId = existingId ?: stateHandle.get<Long>("newPersonaId")
        ?: System.currentTimeMillis().also { stateHandle["newPersonaId"] = it }
    internal val isHermes = hermesId != null
    internal val isDefault = !isHermes && personaId == AiPersona.DEFAULT_ID
    internal val contactKey = if (hermesId != null) AgentContactKey(hermesId = hermesId) else AgentContactKey(personaId)
    private val _state = MutableStateFlow(AiPersonaEditorState())
    internal val state = _state.asStateFlow()
    private val draftFileName = stateHandle.get<String>("draftAvatarFile")
        ?: "persona-avatar-${UUID.randomUUID()}.draft".also { stateHandle["draftAvatarFile"] = it }
    private val draftFileDelegate = lazy { AtomicFile(File(context.cacheDir, draftFileName)) }
    private val draftFile by draftFileDelegate

    init {
        viewModelScope.launch {
            try {
                val inFile = stateHandle.get<Boolean>("avatarInFile") == true
                val inlineDraft = stateHandle.get<String>("draftAvatar")
                val (persona, draft) = withContext(Dispatchers.IO) {
                    val persona = when {
                        hermesId != null -> checkNotNull(HermesConnectionStore.read(context, hermesId)).let {
                            AiPersona(id = AiPersona.DEFAULT_ID, name = it.name, avatar = it.avatar)
                        }
                        existingId == null -> AiPersona(id = personaId)
                        isDefault -> appDb.aiPersonaDao.get(personaId) ?: AiPersona(id = personaId)
                        else -> checkNotNull(appDb.aiPersonaDao.get(personaId))
                    }
                    val draft = if (inFile) {
                        try {
                            draftFile.readFully().toString(Charsets.UTF_8)
                        } catch (_: IOException) {
                            null
                        }
                    } else inlineDraft
                    val gif = AnimatedPersonaAvatar.parse(draft)
                    val available = gif?.storage != GifAvatarStorage.DRAFT ||
                        PersonaAvatarFiles.file(context, gif)?.isFile == true
                    persona to draft.takeIf { available }
                }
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

    internal fun selectAvatar(uri: Uri, crop: PersonaAvatarCrop) = edit(R.string.ai_persona_avatar_read_error) { current ->
        var imported: String? = null
        try {
            val avatar = runInterruptible(Dispatchers.IO) {
                val data = readPersonaAvatar(context, uri, crop).also { imported = it }
                val stream = draftFile.startWrite()
                try {
                    stream.write(data.toByteArray(Charsets.UTF_8))
                    draftFile.finishWrite(stream)
                } catch (e: Exception) {
                    draftFile.failWrite(stream)
                    throw e
                }
                data
            }
            stateHandle["avatarInFile"] = true
            stateHandle.remove<String>("draftAvatar")
            _state.update { it.copy(avatar = avatar) }
            PersonaAvatarFiles.delete(context, current.avatar, GifAvatarStorage.DRAFT)
        } finally {
            if (imported != _state.value.avatar) PersonaAvatarFiles.delete(context, imported, GifAvatarStorage.DRAFT)
        }
    }

    internal fun removeAvatar() {
        if (_state.value.busy) return
        stateHandle["avatarInFile"] = false
        stateHandle["draftAvatar"] = ""
        PersonaAvatarFiles.delete(context, _state.value.avatar, GifAvatarStorage.DRAFT)
        _state.update { it.copy(avatar = null) }
    }

    internal fun save(name: String, prompt: String) = edit(R.string.ai_persona_save_error) { current ->
        val persona = requireNotNull(current.persona)
        withContext(Dispatchers.IO) {
            if (hermesId != null) {
                val existing = checkNotNull(HermesConnectionStore.read(context, hermesId)) { "这条 Hermes 连接已删除" }
                val stored = existing.avatar
                val avatar = if (current.avatar == persona.avatar) stored else PersonaAvatarFiles.saveDraft(context, current.avatar)
                try {
                    HermesConnectionStore.save(context, existing.withProfile(name, avatar), previousId = existing.id)
                } catch (e: Exception) {
                    if (avatar != stored) PersonaAvatarFiles.delete(context, avatar, GifAvatarStorage.FILE)
                    throw e
                }
                if (avatar != stored) PersonaAvatarFiles.delete(context, stored, GifAvatarStorage.FILE)
                return@withContext
            }
            val dao = appDb.aiPersonaDao
            val stored = dao.get(persona.id)?.avatar
            val avatar = if (current.avatar == persona.avatar) stored else PersonaAvatarFiles.saveDraft(context, current.avatar)
            try {
                if (isDefault && avatar == null) dao.delete(persona.id)
                else dao.insert(persona.copy(
                    name = if (isDefault) persona.name else name,
                    prompt = if (isDefault) persona.prompt else prompt,
                    lastUpdateTime = System.currentTimeMillis(),
                    avatar = avatar
                ))
            } catch (e: Exception) {
                if (avatar != stored) PersonaAvatarFiles.delete(context, avatar, GifAvatarStorage.FILE)
                throw e
            }
            if (avatar != stored) PersonaAvatarFiles.delete(context, stored, GifAvatarStorage.FILE)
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

    override fun onCleared() {
        PersonaAvatarFiles.delete(context, _state.value.avatar, GifAvatarStorage.DRAFT)
        if (draftFileDelegate.isInitialized()) draftFile.delete()
        super.onCleared()
    }
}
