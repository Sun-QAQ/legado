package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.CustomViewTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemePalette
import java.util.Locale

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
    private val avatarTarget = object : CustomViewTarget<AgentContactAvatar, Drawable>(this) {
        override fun onLoadFailed(errorDrawable: Drawable?) = showInitials()

        override fun onResourceCleared(placeholder: Drawable?) = showInitials()

        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            photoLoaded = true
            background = resource
            text = ""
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
            else images.load("data:image/webp;base64,$avatar")
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .override(PERSONA_AVATAR_SIZE)
                .circleCrop()
                .into(avatarTarget)
        }
    }

    private fun showInitials() {
        photoLoaded = false
        background = initialsBackground
        text = initials
    }

    companion object {
        private val personaColors = intArrayOf(
            0xFF345EC7.toInt(), 0xFF7450BB.toInt(), 0xFF167B68.toInt(),
            0xFFB35830.toInt(), 0xFFAD477A.toInt()
        )
    }
}
