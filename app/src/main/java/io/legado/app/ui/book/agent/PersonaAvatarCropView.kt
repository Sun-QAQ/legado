package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import io.legado.app.utils.dpToPx
import kotlin.math.min

class PersonaAvatarCropView(context: Context, attrs: AttributeSet?) : AppCompatImageView(context, attrs) {

    internal var crop = PersonaAvatarCrop()
        private set
    internal var onZoomChanged: ((Float) -> Unit)? = null
    private val transform = Matrix()
    private val mask = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3000000.toInt() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 1.5f.dpToPx()
    }
    private val diameter get() = min(width, height) * 0.88f

    private val scaler = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setZoom(crop.zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }).apply { isQuickScaleEnabled = false }

    private val panner = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(
            e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float
        ): Boolean {
            val image = drawable ?: return false
            if (!scaler.isInProgress && e2.pointerCount == 1 && diameter > 0f) {
                setCrop(crop.pan(-distanceX, -distanceY, image.intrinsicWidth, image.intrinsicHeight, diameter))
            }
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean = performClick()
    })

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    internal fun setCrop(value: PersonaAvatarCrop) {
        crop = value
        updateMatrix()
        onZoomChanged?.invoke(value.zoom)
    }

    internal fun setZoom(zoom: Float, focusX: Float = width / 2f, focusY: Float = height / 2f) {
        val image = drawable ?: return
        if (diameter <= 0f) return
        setCrop(crop.zoomAt(
            zoom,
            (focusX - width / 2f) / diameter,
            (focusY - height / 2f) / diameter,
            image.intrinsicWidth,
            image.intrinsicHeight
        ))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        val desiredHeight = min(availableWidth, (resources.displayMetrics.heightPixels * 0.48f).toInt())
        setMeasuredDimension(availableWidth, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mask.reset()
        mask.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        mask.addCircle(w / 2f, h / 2f, diameter / 2f, Path.Direction.CW)
        updateMatrix()
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        if (drawable != null && diameter > 0f) updateMatrix()
    }

    private fun updateMatrix() {
        val image = drawable ?: return
        if (diameter <= 0f || image.intrinsicWidth <= 0 || image.intrinsicHeight <= 0) return
        val square = crop.square(image.intrinsicWidth, image.intrinsicHeight)
        val scale = diameter / square.side
        transform.setScale(scale, scale)
        transform.postTranslate(
            (width - diameter) / 2f - square.left * scale,
            (height - diameter) / 2f - square.top * scale
        )
        imageMatrix = transform
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (drawable != null) {
            canvas.drawPath(mask, shade)
            canvas.drawCircle(width / 2f, height / 2f, diameter / 2f, border)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return super.onTouchEvent(event)
        scaler.onTouchEvent(event)
        panner.onTouchEvent(event)
        return true
    }

    override fun performClick() = super.performClick()
}
