package io.legado.app.utils

import io.legado.app.data.entities.Book
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.log10

class ImageEnhanceTest {

    @Test
    fun `book image enhance mode is mutually exclusive and isolated per book`() {
        val bookA = Book(bookUrl = "https://example.com/book-a")
        val bookB = Book(bookUrl = "https://example.com/book-b")

        assertNull(bookA.getImageEnhanceMode())
        assertNull(bookB.getImageEnhanceMode())

        // 勾选轻量级锐化
        assertEquals(Book.imgEnhanceSharpen, bookA.toggleImageEnhanceMode(Book.imgEnhanceSharpen))
        assertEquals(Book.imgEnhanceSharpen, bookA.getImageEnhanceMode())
        // 其他书籍不受影响
        assertNull(bookB.getImageEnhanceMode())

        // 再勾选 AI 超分辨率，自动互斥关闭轻量级锐化
        assertEquals(Book.imgEnhanceAiSuperRes, bookA.toggleImageEnhanceMode(Book.imgEnhanceAiSuperRes))
        assertEquals(Book.imgEnhanceAiSuperRes, bookA.getImageEnhanceMode())
        assertNull(bookB.getImageEnhanceMode())

        // 再次点击当前已勾选模式，恢复关闭
        assertNull(bookA.toggleImageEnhanceMode(Book.imgEnhanceAiSuperRes))
        assertNull(bookA.getImageEnhanceMode())
    }

    @Test
    fun `book image enhance mode ignores unknown mode values`() {
        val book = Book(bookUrl = "https://example.com/book-invalid")
        book.setImageEnhanceMode("UNKNOWN_MODE")
        assertNull(book.getImageEnhanceMode())

        book.setImageEnhanceMode(Book.imgEnhanceAiSuperRes)
        assertEquals(Book.imgEnhanceAiSuperRes, book.readConfig?.imageEnhanceMode)
        assertEquals(Book.imgEnhanceAiSuperRes, book.getImageEnhanceMode())
    }

    @Test
    fun `image cache key isolates original sharpen and ai super resolution`() {
        val path = "/cache/book/img_01.jpg"
        val rawKey = ImageEnhanceEngine.cacheKey(path, null)
        val sharpenKey = ImageEnhanceEngine.cacheKey(path, Book.imgEnhanceSharpen)
        val aiSrKey = ImageEnhanceEngine.cacheKey(path, Book.imgEnhanceAiSuperRes)

        assertEquals(path, rawKey)
        assertNotEquals(rawKey, sharpenKey)
        assertNotEquals(rawKey, aiSrKey)
        assertNotEquals(sharpenKey, aiSrKey)
    }

    @Test
    fun `lightweight sharpen increases edge contrast and preserves alpha`() {
        val w = 16
        val h = 16
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val v = when {
                x < 7 -> 70
                x == 7 -> 110
                x == 8 -> 150
                else -> 190
            }
            (0xCC shl 24) or (v shl 16) or (v shl 8) or v
        }

        val enhanced = ImageEnhanceEngine.enhanceSharpenPixels(pixels, w, h)
        assertEquals(pixels.size, enhanced.size)

        // 校验 Alpha 通道完全保留
        for (p in enhanced) {
            assertEquals(0xCC, (p ushr 24) and 0xFF)
        }

        // 校验边缘处梯度增大（清晰度提升）
        val row = 8 * w
        val origEdgeDiff = abs(((pixels[row + 8] ushr 16) and 0xFF) - ((pixels[row + 7] ushr 16) and 0xFF))
        val newEdgeDiff = abs(((enhanced[row + 8] ushr 16) and 0xFF) - ((enhanced[row + 7] ushr 16) and 0xFF))
        assertTrue("Expected sharper edge ($newEdgeDiff > $origEdgeDiff)", newEdgeDiff > origEdgeDiff)
    }

    @Test
    fun `espcn 2x model parses bundled asset and outperforms bicubic on edge pattern`() = runBlocking {
        val assetFile = locateModelAsset()
        assertTrue("Model asset not found: ${assetFile.absolutePath}", assetFile.exists())

        val weights = EspcnSuperResolution.parseWeights(assetFile.readBytes())
        assertEquals(2, weights.scale)
        assertEquals(12, weights.c1)
        assertEquals(8, weights.c2)
        assertEquals(4, weights.c3)

        // 构造 32x32 清晰高反差边缘/网格图像作为 HR 真值
        val hrW = 32
        val hrH = 32
        val hrY = FloatArray(hrW * hrH) { idx ->
            val x = idx % hrW
            val y = idx / hrW
            val isStroke = (x in 10..13) || (y in 18..20) || (abs(x - y) <= 1)
            if (isStroke) 0.15f else 0.90f
        }

        // 2x 盒式平均降采样生成 16x16 低清图像
        val lrW = hrW / 2
        val lrH = hrH / 2
        val lrPixels = IntArray(lrW * lrH)
        val lrY = FloatArray(lrW * lrH)
        for (y in 0 until lrH) {
            for (x in 0 until lrW) {
                val avg = (
                    hrY[(y * 2) * hrW + (x * 2)] +
                        hrY[(y * 2) * hrW + (x * 2 + 1)] +
                        hrY[(y * 2 + 1) * hrW + (x * 2)] +
                        hrY[(y * 2 + 1) * hrW + (x * 2 + 1)]
                    ) * 0.25f
                lrY[y * lrW + x] = avg
                val c = (avg * 255f).toInt().coerceIn(0, 255)
                lrPixels[y * lrW + x] = (0xFF shl 24) or (c shl 16) or (c shl 8) or c
            }
        }

        val (srPixels, outSize) = EspcnSuperResolution.upscale2xPixels(lrPixels, lrW, lrH, weights)
        assertEquals(hrW, outSize.first)
        assertEquals(hrH, outSize.second)
        assertEquals(hrW * hrH, srPixels.size)

        val bicY = EspcnSuperResolution.bicubicUpscale2x(lrY, lrW, lrH)
        val srY = FloatArray(hrW * hrH) { i ->
            val p = srPixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }

        val bicPsnr = calcPsnr(bicY, hrY)
        val srPsnr = calcPsnr(srY, hrY)
        assertTrue(
            "Expected ESPCN-2x PSNR ($srPsnr dB) > Bicubic PSNR ($bicPsnr dB)",
            srPsnr > bicPsnr
        )
    }

    private fun locateModelAsset(): File {
        val candidates = listOf(
            File("src/main/assets/${EspcnSuperResolution.MODEL_ASSET_PATH}"),
            File("app/src/main/assets/${EspcnSuperResolution.MODEL_ASSET_PATH}")
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private fun calcPsnr(a: FloatArray, b: FloatArray): Double {
        var mse = 0.0
        for (i in a.indices) {
            val d = (a[i] - b[i]).toDouble()
            mse += d * d
        }
        mse /= a.size
        if (mse < 1e-12) return 100.0
        return 10.0 * log10(1.0 / mse)
    }
}
