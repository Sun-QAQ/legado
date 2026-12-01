package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

internal const val PERSONA_AVATAR_SIZE = 192

/** 只保留显示需要的缩略图，保存后无需继续访问系统相册。 */
@Suppress("DEPRECATION")
internal fun readPersonaAvatar(context: Context, uri: Uri): String {
    val images = Glide.with(context.applicationContext)
    val target = images.asBitmap().load(uri)
        .diskCacheStrategy(DiskCacheStrategy.NONE)
        .skipMemoryCache(true)
        .centerCrop()
        .submit(PERSONA_AVATAR_SIZE, PERSONA_AVATAR_SIZE)
    return try {
        val bitmap = target.get(20, TimeUnit.SECONDS)
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
        else Bitmap.CompressFormat.WEBP
        val buffer = ByteArrayOutputStream()
        check(bitmap.compress(format, 84, buffer))
        Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP)
    } finally {
        images.clear(target)
    }
}
