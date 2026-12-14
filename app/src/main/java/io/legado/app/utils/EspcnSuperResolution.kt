package io.legado.app.utils

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 端侧轻量级残差 ESPCN-2x 超分辨率推理引擎（纯 Kotlin 离线推理，无第三方 .so 依赖）
 *
 * 网络结构（Y 通道）：
 *   Conv1(1 -> c1, 3x3, edge pad) -> ReLU
 *   Conv2(c1 -> c2, 3x3, edge pad) -> ReLU
 *   Conv3(c2 -> 4, 3x3, edge pad) -> PixelShuffle(2x)
 *   Y_sr = clamp(Bicubic2x(Y_lr) + residual, 0, 1)
 * Cb / Cr 通道采用双三次 2x 上采样，最后转回 ARGB。
 */
object EspcnSuperResolution {

    const val MODEL_ASSET_PATH = "image_enhance/espcn_2x.bin"
    private const val MAGIC = "ESPC"
    private const val MODEL_VERSION = 1
    private const val SCALE = 2
    private const val TILE_SIZE = 128
    private const val TILE_OVERLAP = 4
    private const val MAX_INPUT_EDGE = 1200

    class Weights(
        val scale: Int,
        val c1: Int,
        val c2: Int,
        val c3: Int,
        val w1: FloatArray,
        val b1: FloatArray,
        val w2: FloatArray,
        val b2: FloatArray,
        val w3: FloatArray,
        val b3: FloatArray
    )

    fun parseWeights(bytes: ByteArray): Weights {
        require(bytes.size >= 24) { "Invalid ESPCN model: file too small" }
        val magic = String(bytes, 0, 4, Charsets.US_ASCII)
        require(magic == MAGIC) { "Invalid ESPCN model magic: $magic" }
        val buf = ByteBuffer.wrap(bytes, 4, bytes.size - 4).order(ByteOrder.LITTLE_ENDIAN)
        val version = buf.int
        require(version == MODEL_VERSION) { "Unsupported ESPCN model version: $version" }
        val scale = buf.int
        require(scale == SCALE) { "Unsupported ESPCN scale: $scale" }
        val c1 = buf.int
        val c2 = buf.int
        val c3 = buf.int
        require(c1 > 0 && c2 > 0 && c3 == scale * scale) {
            "Invalid ESPCN channel config: c1=$c1, c2=$c2, c3=$c3"
        }

        fun readFloats(count: Int): FloatArray {
            val arr = FloatArray(count)
            for (i in 0 until count) {
                arr[i] = buf.float
            }
            return arr
        }

        val w1 = readFloats(c1 * 1 * 9)
        val b1 = readFloats(c1)
        val w2 = readFloats(c2 * c1 * 9)
        val b2 = readFloats(c2)
        val w3 = readFloats(c3 * c2 * 9)
        val b3 = readFloats(c3)
        return Weights(scale, c1, c2, c3, w1, b1, w2, b2, w3, b3)
    }

    /**
     * 对 Android Bitmap 执行 2x 超分辨率，自动限制超大输入边长防止 OOM。
     */
    suspend fun upscaleBitmap(source: Bitmap, weights: Weights): Bitmap {
        val input = prepareInputBitmap(source)
        val shouldRecycleInput = input !== source
        return try {
            val w = input.width
            val h = input.height
            val pixels = IntArray(w * h)
            input.getPixels(pixels, 0, w, 0, 0, w, h)
            val (outPixels, outSize) = upscale2xPixels(pixels, w, h, weights)
            Bitmap.createBitmap(outPixels, outSize.first, outSize.second, Bitmap.Config.ARGB_8888)
        } finally {
            if (shouldRecycleInput && !input.isRecycled) {
                input.recycle()
            }
        }
    }

    private fun prepareInputBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val maxEdge = max(w, h)
        val needsResize = maxEdge > MAX_INPUT_EDGE
        val needsConvert = source.config != Bitmap.Config.ARGB_8888
        if (!needsResize && !needsConvert) return source

        val targetW: Int
        val targetH: Int
        if (needsResize) {
            val ratio = MAX_INPUT_EDGE.toFloat() / maxEdge.toFloat()
            targetW = max(1, (w * ratio).roundToInt())
            targetH = max(1, (h * ratio).roundToInt())
        } else {
            targetW = w
            targetH = h
        }
        return if (needsResize) {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    /**
     * 纯像素数组 2x 超分入口（便于 JVM 单元测试直接调用与验证）。
     */
    suspend fun upscale2xPixels(
        srcPixels: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        weights: Weights
    ): Pair<IntArray, Pair<Int, Int>> {
        require(srcWidth > 0 && srcHeight > 0) { "Invalid image dimensions: ${srcWidth}x${srcHeight}" }
        require(srcPixels.size >= srcWidth * srcHeight) { "Pixel buffer too small" }

        val dstWidth = srcWidth * SCALE
        val dstHeight = srcHeight * SCALE
        val nSrc = srcWidth * srcHeight

        val yPlane = FloatArray(nSrc)
        val cbPlane = FloatArray(nSrc)
        val crPlane = FloatArray(nSrc)
        val aPlane = FloatArray(nSrc)
        var hasTransparency = false

        for (i in 0 until nSrc) {
            val p = srcPixels[i]
            val a = (p ushr 24) and 0xFF
            if (a != 255) hasTransparency = true
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            // ITU-R BT.601 YCbCr，归一化到 [0, 1]
            yPlane[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            cbPlane[i] = (128f - 0.168736f * r - 0.331264f * g + 0.5f * b) / 255f
            crPlane[i] = (128f + 0.5f * r - 0.418688f * g - 0.081312f * b) / 255f
            aPlane[i] = a / 255f
        }

        // Y 通道：分块神经网络残差 + Bicubic 2x
        val yOut = FloatArray(dstWidth * dstHeight)
        var tileY = 0
        while (tileY < srcHeight) {
            var tileX = 0
            while (tileX < srcWidth) {
                currentCoroutineContext().ensureActive()
                val tileEndX = min(srcWidth, tileX + TILE_SIZE)
                val tileEndY = min(srcHeight, tileY + TILE_SIZE)

                val padStartX = max(0, tileX - TILE_OVERLAP)
                val padStartY = max(0, tileY - TILE_OVERLAP)
                val padEndX = min(srcWidth, tileEndX + TILE_OVERLAP)
                val padEndY = min(srcHeight, tileEndY + TILE_OVERLAP)

                val pw = padEndX - padStartX
                val ph = padEndY - padStartY
                val tileIn = FloatArray(pw * ph)
                for (row in 0 until ph) {
                    System.arraycopy(
                        yPlane,
                        (padStartY + row) * srcWidth + padStartX,
                        tileIn,
                        row * pw,
                        pw
                    )
                }

                val tileOut = inferTileY(tileIn, pw, ph, weights)
                val outTileW = pw * SCALE
                val copyStartX = (tileX - padStartX) * SCALE
                val copyStartY = (tileY - padStartY) * SCALE
                val copyW = (tileEndX - tileX) * SCALE
                val copyH = (tileEndY - tileY) * SCALE

                for (row in 0 until copyH) {
                    System.arraycopy(
                        tileOut,
                        (copyStartY + row) * outTileW + copyStartX,
                        yOut,
                        (tileY * SCALE + row) * dstWidth + tileX * SCALE,
                        copyW
                    )
                }
                tileX += TILE_SIZE
            }
            tileY += TILE_SIZE
        }

        currentCoroutineContext().ensureActive()
        val cbOut = bicubicUpscale2x(cbPlane, srcWidth, srcHeight)
        currentCoroutineContext().ensureActive()
        val crOut = bicubicUpscale2x(crPlane, srcWidth, srcHeight)
        val aOut = if (hasTransparency) bicubicUpscale2x(aPlane, srcWidth, srcHeight) else null

        val outPixels = IntArray(dstWidth * dstHeight)
        for (i in outPixels.indices) {
            val yVal = clamp01(yOut[i]) * 255f
            val cbVal = clamp01(cbOut[i]) * 255f - 128f
            val crVal = clamp01(crOut[i]) * 255f - 128f
            val r = clampByte((yVal + 1.402f * crVal).roundToInt())
            val g = clampByte((yVal - 0.344136f * cbVal - 0.714136f * crVal).roundToInt())
            val b = clampByte((yVal + 1.772f * cbVal).roundToInt())
            val a = if (aOut != null) clampByte((clamp01(aOut[i]) * 255f).roundToInt()) else 255
            outPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        return outPixels to (dstWidth to dstHeight)
    }

    /**
     * 对单个 Y 通道分块执行 3 层卷积 + ReLU + PixelShuffle 2x + Bicubic 残差连接。
     */
    internal fun inferTileY(
        yTile: FloatArray,
        w: Int,
        h: Int,
        weights: Weights
    ): FloatArray {
        val hw = w * h
        val c1 = weights.c1
        val c2 = weights.c2

        // Layer 1: Conv(1 -> c1, 3x3) + ReLU
        val f1 = FloatArray(c1 * hw)
        conv3x3(
            input = yTile,
            inChannels = 1,
            w = w,
            h = h,
            weight = weights.w1,
            bias = weights.b1,
            outChannels = c1,
            relu = true,
            output = f1
        )

        // Layer 2: Conv(c1 -> c2, 3x3) + ReLU
        val f2 = FloatArray(c2 * hw)
        conv3x3(
            input = f1,
            inChannels = c1,
            w = w,
            h = h,
            weight = weights.w2,
            bias = weights.b2,
            outChannels = c2,
            relu = true,
            output = f2
        )

        // Layer 3: Conv(c2 -> 4, 3x3)
        val f3 = FloatArray(4 * hw)
        conv3x3(
            input = f2,
            inChannels = c2,
            w = w,
            h = h,
            weight = weights.w3,
            bias = weights.b3,
            outChannels = 4,
            relu = false,
            output = f3
        )

        // Bicubic 2x 基底 + PixelShuffle 2x 残差
        val base = bicubicUpscale2x(yTile, w, h)
        val outW = w * 2
        val ch1Off = hw
        val ch2Off = hw * 2
        val ch3Off = hw * 3
        for (y in 0 until h) {
            val rowIn = y * w
            val rowOut0 = (y * 2) * outW
            val rowOut1 = rowOut0 + outW
            for (x in 0 until w) {
                val idx = rowIn + x
                val ox = x * 2
                base[rowOut0 + ox] = clamp01(base[rowOut0 + ox] + f3[idx])
                base[rowOut0 + ox + 1] = clamp01(base[rowOut0 + ox + 1] + f3[ch1Off + idx])
                base[rowOut1 + ox] = clamp01(base[rowOut1 + ox] + f3[ch2Off + idx])
                base[rowOut1 + ox + 1] = clamp01(base[rowOut1 + ox + 1] + f3[ch3Off + idx])
            }
        }
        return base
    }

    private fun conv3x3(
        input: FloatArray,
        inChannels: Int,
        w: Int,
        h: Int,
        weight: FloatArray,
        bias: FloatArray,
        outChannels: Int,
        relu: Boolean,
        output: FloatArray
    ) {
        val hw = w * h
        val strideInWeight = inChannels * 9
        for (oc in 0 until outChannels) {
            val outBase = oc * hw
            val bVal = bias[oc]
            val wOcBase = oc * strideInWeight
            for (y in 0 until h) {
                val y0 = if (y > 0) y - 1 else 0
                val y1 = y
                val y2 = if (y + 1 < h) y + 1 else h - 1
                val r0 = y0 * w
                val r1 = y1 * w
                val r2 = y2 * w
                val outRow = outBase + r1
                for (x in 0 until w) {
                    val x0 = if (x > 0) x - 1 else 0
                    val x1 = x
                    val x2 = if (x + 1 < w) x + 1 else w - 1
                    var sum = bVal
                    for (ic in 0 until inChannels) {
                        val inBase = ic * hw
                        val wBase = wOcBase + ic * 9
                        sum += input[inBase + r0 + x0] * weight[wBase] +
                            input[inBase + r0 + x1] * weight[wBase + 1] +
                            input[inBase + r0 + x2] * weight[wBase + 2] +
                            input[inBase + r1 + x0] * weight[wBase + 3] +
                            input[inBase + r1 + x1] * weight[wBase + 4] +
                            input[inBase + r1 + x2] * weight[wBase + 5] +
                            input[inBase + r2 + x0] * weight[wBase + 6] +
                            input[inBase + r2 + x1] * weight[wBase + 7] +
                            input[inBase + r2 + x2] * weight[wBase + 8]
                    }
                    output[outRow + x] = if (relu && sum < 0f) 0f else sum
                }
            }
        }
    }

    internal fun bicubicUpscale2x(plane: FloatArray, w: Int, h: Int): FloatArray {
        val nw = w * 2
        val nh = h * 2

        // 水平方向双三次插值
        val tmp = FloatArray(h * nw)
        val xIdx = IntArray(nw * 4)
        val xW = FloatArray(nw * 4)
        for (dx in 0 until nw) {
            val sx = (dx + 0.5f) * 0.5f - 0.5f
            val ix = floor(sx).toInt()
            val fx = sx - ix
            var wSum = 0f
            val base = dx * 4
            for (k in 0..3) {
                val wk = bicubicWeight(fx - (k - 1))
                xW[base + k] = wk
                xIdx[base + k] = (ix + k - 1).coerceIn(0, w - 1)
                wSum += wk
            }
            val inv = 1f / wSum
            for (k in 0..3) {
                xW[base + k] *= inv
            }
        }

        for (y in 0 until h) {
            val srcRow = y * w
            val tmpRow = y * nw
            for (dx in 0 until nw) {
                val base = dx * 4
                tmp[tmpRow + dx] = plane[srcRow + xIdx[base]] * xW[base] +
                    plane[srcRow + xIdx[base + 1]] * xW[base + 1] +
                    plane[srcRow + xIdx[base + 2]] * xW[base + 2] +
                    plane[srcRow + xIdx[base + 3]] * xW[base + 3]
            }
        }

        // 垂直方向双三次插值
        val out = FloatArray(nh * nw)
        for (dy in 0 until nh) {
            val sy = (dy + 0.5f) * 0.5f - 0.5f
            val iy = floor(sy).toInt()
            val fy = sy - iy
            var w0 = bicubicWeight(fy + 1f)
            var w1 = bicubicWeight(fy)
            var w2 = bicubicWeight(fy - 1f)
            var w3 = bicubicWeight(fy - 2f)
            val inv = 1f / (w0 + w1 + w2 + w3)
            w0 *= inv
            w1 *= inv
            w2 *= inv
            w3 *= inv

            val r0 = (iy - 1).coerceIn(0, h - 1) * nw
            val r1 = iy.coerceIn(0, h - 1) * nw
            val r2 = (iy + 1).coerceIn(0, h - 1) * nw
            val r3 = (iy + 2).coerceIn(0, h - 1) * nw
            val outRow = dy * nw
            for (dx in 0 until nw) {
                out[outRow + dx] = clamp01(
                    tmp[r0 + dx] * w0 +
                        tmp[r1 + dx] * w1 +
                        tmp[r2 + dx] * w2 +
                        tmp[r3 + dx] * w3
                )
            }
        }
        return out
    }

    private fun bicubicWeight(x: Float): Float {
        val ax = abs(x)
        val a = -0.5f
        return when {
            ax <= 1f -> (a + 2f) * ax * ax * ax - (a + 3f) * ax * ax + 1f
            ax < 2f -> a * ax * ax * ax - 5f * a * ax * ax + 8f * a * ax - 4f * a
            else -> 0f
        }
    }

    private fun clamp01(v: Float): Float = when {
        v < 0f -> 0f
        v > 1f -> 1f
        else -> v
    }

    private fun clampByte(v: Int): Int = when {
        v < 0 -> 0
        v > 255 -> 255
        else -> v
    }
}
