package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.bumptech.glide.Glide
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.GifHeaderParser
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val PERSONA_AVATAR_SIZE = 192
internal const val PERSONA_AVATAR_PREVIEW_SIZE = 1024
private const val MAX_GIF_BYTES = 512 * 1024
private const val GIF_PREFIX = "gif:"

internal class PersonaAvatarGifTooLarge : IllegalArgumentException()

internal data class AnimatedPersonaAvatar(val crop: PersonaAvatarCrop, val data: String) {
    fun encode() = "$GIF_PREFIX${crop.centerX}:${crop.centerY}:${crop.zoom}:$data"

    companion object {
        fun parse(avatar: String): AnimatedPersonaAvatar? {
            if (!avatar.startsWith(GIF_PREFIX)) return null
            val parts = avatar.split(':', limit = 5)
            if (parts.size != 5 || parts[4].isEmpty() || parts[4].length > (MAX_GIF_BYTES + 2) / 3 * 4) return null
            val coordinates = FloatArray(3) { parts[it + 1].toFloatOrNull() ?: return null }
            val crop = PersonaAvatarCrop.fromArray(coordinates) ?: return null
            return AnimatedPersonaAvatar(crop, parts[4])
        }
    }
}

/** GIF 保留原有的帧和时序。读取前限制大小，便于与人格一同存储。 */
internal fun readPersonaAvatarGif(context: Context, uri: Uri): ByteArray? {
    val input = checkNotNull(context.contentResolver.openInputStream(uri)).buffered()
    return input.use {
        it.mark(6)
        val signature = CharArray(6) { _ -> it.read().toChar() }.concatToString()
        if (signature != "GIF87a" && signature != "GIF89a") return null
        it.reset()
        val output = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = it.read(chunk)
            if (count < 0) break
            if (output.size() + count > MAX_GIF_BYTES) throw PersonaAvatarGifTooLarge()
            output.write(chunk, 0, count)
        }
        val bytes = output.toByteArray()
        val header = GifHeaderParser().setData(bytes).parseHeader()
        check(header.status == GifDecoder.STATUS_OK && header.numFrames > 0)
        if (header.width !in 1..PERSONA_AVATAR_PREVIEW_SIZE || header.height !in 1..PERSONA_AVATAR_PREVIEW_SIZE) {
            throw PersonaAvatarGifTooLarge()
        }
        bytes
    }
}

@Suppress("DEPRECATION")
internal fun readPersonaAvatar(context: Context, uri: Uri, crop: PersonaAvatarCrop): String {
    readPersonaAvatarGif(context, uri)?.let { bytes ->
        return AnimatedPersonaAvatar(crop, Base64.encodeToString(bytes, Base64.NO_WRAP)).encode()
    }
    val images = Glide.with(context.applicationContext)
    val target = images.asBitmap().load(uri)
        .diskCacheStrategy(DiskCacheStrategy.NONE)
        .skipMemoryCache(true)
        .downsample(DownsampleStrategy.FIT_CENTER)
        .transform(PersonaAvatarTransformation(crop, circular = false))
        .submit(PERSONA_AVATAR_PREVIEW_SIZE, PERSONA_AVATAR_PREVIEW_SIZE)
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

/** 同一个裁剪框用于保存静态图和绘制 GIF 的每一帧。 */
internal data class PersonaAvatarTransformation(
    val crop: PersonaAvatarCrop,
    val circular: Boolean
) : BitmapTransformation() {
    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        val square = crop.square(toTransform.width, toTransform.height)
        val size = PERSONA_AVATAR_SIZE.toFloat()
        val scale = size / square.side
        val result = pool.get(PERSONA_AVATAR_SIZE, PERSONA_AVATAR_SIZE, Bitmap.Config.ARGB_8888)
        result.setHasAlpha(true)
        result.eraseColor(Color.TRANSPARENT)
        val shader = BitmapShader(toTransform, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(-square.left * scale, -square.top * scale)
            })
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        val canvas = Canvas(result)
        if (circular) canvas.drawCircle(size / 2, size / 2, size / 2, paint)
        else canvas.drawRect(0f, 0f, size, size, paint)
        return result
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("io.legado.app.PersonaAvatarTransformation".toByteArray(CHARSET))
        messageDigest.update(ByteBuffer.allocate(16).apply {
            putFloat(crop.centerX)
            putFloat(crop.centerY)
            putFloat(crop.zoom)
            putInt(if (circular) 1 else 0)
        }.array())
    }
}
