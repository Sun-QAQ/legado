package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.load.resource.gif.GifDrawable
import com.bumptech.glide.request.target.CustomViewTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemePalette
import java.util.Locale
import kotlin.math.roundToInt

class AgentContactAvatar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatTextView(context, attrs) {

    private var boundKey: AgentContactKey? = null
    private var boundName: String? = null
    private var boundAvatar: String? = null
    private var initialsBackground: Drawable? = null
    private var initials = ""
    private var photoLoaded = false
    private var ringColor: Int? = null
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val avatarTarget = object : CustomViewTarget<AgentContactAvatar, Drawable>(this) {
        override fun onLoadFailed(errorDrawable: Drawable?) = showInitials()

        override fun onResourceCleared(placeholder: Drawable?) = showInitials()

        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            (background as? Animatable)?.stop()
            (resource as? GifDrawable)?.setLoopCount(GifDrawable.LOOP_FOREVER)
            photoLoaded = true
            background = resource
            text = ""
            updateAnimation()
        }
    }

    init {
        gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    internal fun bind(key: AgentContactKey, name: String, avatar: String? = null) {
        if (boundKey == key && boundName == name && boundAvatar == avatar) return
        val previousAvatar = boundAvatar
        boundKey = key
        boundName = name
        boundAvatar = avatar
        val palette = ThemePalette(context)
        val color = when {
            AppConfig.isEInkMode -> palette.text
            key.personaId == 0L -> palette.accent
            else -> personaColors[(key.personaId.hashCode() and Int.MAX_VALUE) % personaColors.size]
        }
        initialsBackground = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.blendARGB(palette.background, color, 0.23f))
        }
        setTextColor(ColorUtils.blendARGB(palette.text, color, 0.28f))
        val label = name.trim()
        initials = if (label.isEmpty()) "?" else label.substring(0, label.offsetByCodePoints(0, 1))
            .uppercase(Locale.getDefault())
        if (previousAvatar == avatar && photoLoaded) return
        showInitials()
        if (previousAvatar != avatar) {
            val images = Glide.with(this)
            if (avatar.isNullOrEmpty()) images.clear(avatarTarget)
            else {
                val animated = AnimatedPersonaAvatar.parse(avatar)
                val request = if (animated == null) {
                    images.load("data:image/webp;base64,$avatar")
                        .override(PERSONA_AVATAR_SIZE)
                        .circleCrop()
                } else {
                    val model = PersonaAvatarFiles.file(context, animated) ?: "data:image/gif;base64,${animated.data}"
                    images.load(model)
                        .override((PERSONA_AVATAR_SIZE * animated.crop.zoom).roundToInt())
                        .downsample(DownsampleStrategy.FIT_CENTER)
                        .transform(PersonaAvatarTransformation(animated.crop, circular = true))
                }
                request.diskCacheStrategy(DiskCacheStrategy.NONE).into(avatarTarget)
            }
        }
    }

    internal fun setVoiceReplyIndicator(enabled: Boolean) {
        val color = if (enabled) {
            val palette = ThemePalette(context)
            if (AppConfig.isEInkMode) palette.text else palette.accent
        } else {
            null
        }
        if (ringColor == color) return
        ringColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val color = ringColor ?: return
        val diameter = minOf(width, height).toFloat()
        if (diameter <= 0f) return
        val strokeWidth = 3f * resources.displayMetrics.density
        ringPaint.color = color
        ringPaint.strokeWidth = strokeWidth
        canvas.drawCircle(width / 2f, height / 2f, (diameter - strokeWidth) / 2f, ringPaint)
    }

    private fun showInitials() {
        (background as? Animatable)?.stop()
        photoLoaded = false
        background = initialsBackground
        text = initials
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        (background as? Animatable)?.stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    private fun updateAnimation() {
        val animation = background as? Animatable ?: return
        if (isAttachedToWindow && isShown && windowVisibility == VISIBLE) {
            if (!animation.isRunning) animation.start()
        } else animation.stop()
    }

    companion object {
        private val personaColors = intArrayOf(
            0xFF345EC7.toInt(), 0xFF7450BB.toInt(), 0xFF167B68.toInt(),
            0xFFB35830.toInt(), 0xFFAD477A.toInt()
        )
    }
}
