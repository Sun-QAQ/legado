package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemePalette
import java.util.Locale

class AgentContactAvatar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatTextView(context, attrs) {

    init {
        gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    internal fun bind(key: AgentContactKey, name: String) {
        val palette = ThemePalette(context)
        val color = when {
            AppConfig.isEInkMode -> palette.text
            key.personaId == 0L -> palette.accent
            else -> personaColors[(key.personaId.hashCode() and Int.MAX_VALUE) % personaColors.size]
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.blendARGB(palette.background, color, 0.23f))
        }
        setTextColor(ColorUtils.blendARGB(palette.text, color, 0.28f))
        val label = name.trim()
        text = if (label.isEmpty()) "?" else label.substring(0, label.offsetByCodePoints(0, 1))
            .uppercase(Locale.getDefault())
    }

    companion object {
        private val personaColors = intArrayOf(
            0xFF345EC7.toInt(), 0xFF7450BB.toInt(), 0xFF167B68.toInt(),
            0xFFB35830.toInt(), 0xFFAD477A.toInt()
        )
    }
}
