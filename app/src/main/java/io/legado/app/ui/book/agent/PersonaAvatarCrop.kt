package io.legado.app.ui.book.agent

import kotlin.math.min

internal data class PersonaAvatarCrop(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val zoom: Float = 1f
) {
    fun square(width: Int, height: Int): AvatarCropSquare {
        val side = min(width, height) / zoom
        return AvatarCropSquare(
            (centerX * width - side / 2f).coerceIn(0f, width - side),
            (centerY * height - side / 2f).coerceIn(0f, height - side),
            side
        )
    }

    fun pan(dx: Float, dy: Float, width: Int, height: Int, viewport: Float): PersonaAvatarCrop {
        val square = square(width, height)
        return copy(
            centerX = (square.left + square.side / 2f - dx * square.side / viewport) / width,
            centerY = (square.top + square.side / 2f - dy * square.side / viewport) / height
        ).clamp(width, height)
    }

    fun zoomAt(
        zoom: Float, focusX: Float, focusY: Float, width: Int, height: Int
    ): PersonaAvatarCrop {
        val newZoom = zoom.coerceIn(1f, MAX_ZOOM)
        val old = square(width, height)
        val sideChange = old.side - min(width, height) / newZoom
        return PersonaAvatarCrop(
            (old.left + old.side / 2f + focusX * sideChange) / width,
            (old.top + old.side / 2f + focusY * sideChange) / height,
            newZoom
        ).clamp(width, height)
    }

    private fun clamp(width: Int, height: Int): PersonaAvatarCrop {
        val square = square(width, height)
        return copy(
            centerX = (square.left + square.side / 2f) / width,
            centerY = (square.top + square.side / 2f) / height
        )
    }

    fun toArray() = floatArrayOf(centerX, centerY, zoom)

    companion object {
        const val MAX_ZOOM = 4f

        fun fromArray(values: FloatArray?): PersonaAvatarCrop? {
            if (values?.size != 3 || values.any { !it.isFinite() }) return null
            val (x, y, zoom) = values
            if (x !in 0f..1f || y !in 0f..1f || zoom !in 1f..MAX_ZOOM) return null
            return PersonaAvatarCrop(x, y, zoom)
        }
    }
}

internal data class AvatarCropSquare(val left: Float, val top: Float, val side: Float)
