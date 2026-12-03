package io.legado.app.ui.book.agent

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.UUID

internal object PersonaAvatarFiles {
    const val BACKUP_DIRECTORY = "aiPersonaAvatars"

    fun file(context: Context, avatar: AnimatedPersonaAvatar): File? {
        val directory = when (avatar.storage) {
            GifAvatarStorage.INLINE -> return null
            GifAvatarStorage.DRAFT -> File(context.cacheDir, "ai_persona_avatar_drafts")
            GifAvatarStorage.FILE -> File(context.filesDir, "ai_persona_avatars")
        }
        return File(directory, "${avatar.data}.gif")
    }

    fun importDraft(context: Context, uri: Uri, crop: PersonaAvatarCrop): String? {
        val draft = newAvatar(crop, GifAvatarStorage.DRAFT)
        copyPersonaAvatarGif(context, uri) { prepareFile(context, draft) } ?: return null
        return draft.encode()
    }

    fun saveDraft(context: Context, avatar: String?): String? {
        val draft = AnimatedPersonaAvatar.parse(avatar)
        if (draft?.storage != GifAvatarStorage.DRAFT) return avatar
        val source = checkNotNull(file(context, draft))
        return writeSaved(context, draft.crop) { target -> source.copyTo(target) }
    }

    fun restore(
        context: Context,
        avatar: String?,
        backupDirectory: File,
        decrypt: (source: File, target: File) -> Unit
    ): String? {
        val saved = AnimatedPersonaAvatar.parse(avatar)
        if (saved?.storage != GifAvatarStorage.FILE) return avatar
        val local = checkNotNull(file(context, saved))
        val source = File(backupDirectory, local.name)
        if (!source.isFile) return avatar.takeIf { local.isFile }
        return writeSaved(context, saved.crop) { target -> decrypt(source, target) }
    }

    fun delete(context: Context, avatar: String?, storage: GifAvatarStorage) {
        val reference = AnimatedPersonaAvatar.parse(avatar) ?: return
        if (reference.storage == storage) file(context, reference)?.delete()
    }

    private fun writeSaved(context: Context, crop: PersonaAvatarCrop, write: (File) -> Unit): String {
        val saved = newAvatar(crop, GifAvatarStorage.FILE)
        val target = prepareFile(context, saved)
        try {
            write(target)
            return saved.encode()
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    private fun newAvatar(crop: PersonaAvatarCrop, storage: GifAvatarStorage) =
        AnimatedPersonaAvatar(crop, UUID.randomUUID().toString(), storage)

    private fun prepareFile(context: Context, avatar: AnimatedPersonaAvatar): File =
        checkNotNull(file(context, avatar)).apply {
            parentFile?.mkdirs()
            check(parentFile?.isDirectory == true)
        }
}
