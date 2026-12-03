package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AttributeSet
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView

class AgentMessageList @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : RecyclerView(context, attrs) {

    private val messageGap = paddingTop
    private var reservedHeaderHeight = 0

    internal fun setHeaderHeight(height: Int) {
        if (reservedHeaderHeight == height) return
        reservedHeaderHeight = height
        // 首条消息从标题下方开始，滚动时消息可以进入顶部内边距。
        updatePadding(top = height + messageGap)
        updateFadeLength()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFadeLength()
    }

    private fun updateFadeLength() {
        // Android 最多绘制半个视口的渐隐区域，小窗口中也要让渐隐完整过渡。
        val maxFadeLength = (height - paddingBottom).coerceAtLeast(0) / 2
        setFadingEdgeLength(minOf(reservedHeaderHeight, maxFadeLength))
    }

    override fun getBottomFadingEdgeStrength(): Float = 0f

    // clipToPadding is disabled, so the fade must start at the view's edge.
    override fun isPaddingOffsetRequired(): Boolean = true

    override fun getTopPaddingOffset(): Int = -paddingTop
}
