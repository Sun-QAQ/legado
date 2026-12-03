package io.legado.app.ui.book.agent

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.RecyclerView

class AgentMessageList @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : RecyclerView(context, attrs) {

    override fun getTopFadingEdgeStrength(): Float =
        (computeVerticalScrollOffset().toFloat() / verticalFadingEdgeLength.coerceAtLeast(1))
            .coerceIn(0f, 1f)

    override fun getBottomFadingEdgeStrength(): Float = 0f

    // clipToPadding is disabled, so the fade must start at the view's edge.
    override fun isPaddingOffsetRequired(): Boolean = true

    override fun getTopPaddingOffset(): Int = -paddingTop
}
