package io.legado.app.ui.book.agent

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import io.legado.app.R
import io.legado.app.utils.getCompatColor

class AgentReplyIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val dots = List(3) {
        AppCompatTextView(context).apply {
            text = "。"
            textSize = 15f
            setTextColor(context.getCompatColor(R.color.secondaryText))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    private val pulse = AnimatorSet().apply {
        playTogether(dots.mapIndexed { index, dot ->
            ObjectAnimator.ofFloat(dot, View.ALPHA, 0.4f, 1f, 0.4f).apply {
                duration = 900L
                startDelay = 150L * index
                repeatCount = ValueAnimator.INFINITE
            }
        })
    }

    init {
        orientation = HORIZONTAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.agent_waiting)
        dots.forEach { addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) updateAnimation()
    }

    private fun updateAnimation() {
        if (isShown && windowVisibility == VISIBLE) {
            if (!pulse.isStarted) pulse.start()
        } else if (pulse.isStarted) {
            pulse.cancel()
        }
    }
}
