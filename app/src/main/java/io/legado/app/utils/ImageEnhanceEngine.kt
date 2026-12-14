package io.legado.app.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.renderscript.Toolkit
import io.legado.app.data.entities.Book
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 阅读图片清晰度增强引擎：
 * 1. 轻量级锐化 / 对比度增强（无模型、速度快）：阈值化 Unsharp Mask + 温和 S 曲线对比度 LUT。
 * 2. 端侧 AI 超分辨率（效果最好、耗时耗电）：内置残差 ESPCN-2x 神经网络推理 + 磁盘缓存。
 */
object ImageEnhanceEngine {

    private const val SHARPEN_AMOUNT = 0.78f
    private const val SHARPEN_THRESHOLD = 5
    private const val CONTRAST_STRENGTH = 0.24f
    private const val AI_SR_DISK_CACHE_DIR = "image_enhance_ai_sr"
    private const val AI_SR_MAX_DISK_FILES = 40

    fun cacheKey(filePath: String, enhanceMode: String?): String {
        return if (enhanceMode.isNullOrBlank()) filePath else "$filePath|$enhanceMode"
    }

    // 预计算 256 级温和 S 曲线对比度查找表，提升微反差同时保护高光与暗部层次
    internal val contrastLut: IntArray = IntArray(256) { i ->
        val x = i / 255f
        val centered = x - 0.5f
        // 平滑 Sigmoid 混合线性曲线，避免极端值截断
        val s = (1f / (1f + exp(-6f * centered)))
        val sNorm = (s - 1f / (1f + exp(3f))) / (1f / (1f + exp(-3f)) - 1f / (1f + exp(3f)))
        val blended = x * (1f - CONTRAST_STRENGTH) + sNorm * CONTRAST_STRENGTH
        (blended * 255f).roundToInt().coerceIn(0, 255)
    }

    @Volatile
    private var cachedWeights: EspcnSuperResolution.Weights? = null

    private fun getOrLoadWeights(): EspcnSuperResolution.Weights {
        cachedWeights?.let { return it }
        synchronized(this) {
            cachedWeights?.let { return it }
            val bytes = appCtx.assets.open(EspcnSuperResolution.MODEL_ASSET_PATH).use { it.readBytes() }
            val parsed = EspcnSuperResolution.parseWeights(bytes)
            cachedWeights = parsed
            return parsed
        }
    }

    /**
     * 按书籍配置的增强模式处理图片；若失败则抛异常交由调用方回退原图。
     */
    suspend fun enhanceBitmap(
        source: Bitmap,
        mode: String,
        sourceFile: File? = null
    ): Bitmap {
        return when (mode) {
            Book.imgEnhanceSharpen -> enhanceSharpen(source)
            Book.imgEnhanceAiSuperRes -> enhanceAiSuperResolution(source, sourceFile)
            else -> source
        }
    }

    /**
     * 轻量级锐化 + 对比度增强：
     * 优先使用 RenderScript Replacement Toolkit (C++/NEON) 做高斯模糊，不可用时回退纯 Kotlin 可分离卷积。
     */
    suspend fun enhanceSharpen(source: Bitmap): Bitmap {
        currentCoroutineContext().ensureActive()
        val working = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val recycleWorking = working !== source
        return try {
            val w = working.width
            val h = working.height
            val origPixels = IntArray(w * h)
            working.getPixels(origPixels, 0, w, 0, 0, w, h)

            val blurredBitmap = runCatching { Toolkit.blur(working, 1) }.getOrNull()
            val outPixels = if (blurredBitmap != null) {
                try {
                    val blurPixels = IntArray(w * h)
                    blurredBitmap.getPixels(blurPixels, 0, w, 0, 0, w, h)
                    applyUnsharpAndContrast(origPixels, blurPixels)
                } finally {
                    if (!blurredBitmap.isRecycled) blurredBitmap.recycle()
                }
            } else {
                enhanceSharpenPixels(origPixels, w, h)
            }
            currentCoroutineContext().ensureActive()
            Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
        } finally {
            if (recycleWorking && !working.isRecycled) {
                working.recycle()
            }
        }
    }

    /**
     * 纯像素数组版轻量级锐化 + 对比度增强（无 Android 依赖，供 JVM 单元测试和回退路径使用）。
     */
    fun enhanceSharpenPixels(pixels: IntArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "Invalid image dimensions: ${width}x${height}" }
        require(pixels.size >= width * height) { "Pixel buffer too small" }
        val blurred = separableGaussianBlur3x3(pixels, width, height)
        return applyUnsharpAndContrast(pixels, blurred)
    }

    private fun applyUnsharpAndContrast(origPixels: IntArray, blurPixels: IntArray): IntArray {
        val out = IntArray(origPixels.size)
        val lut = contrastLut
        val amount = SHARPEN_AMOUNT
        val threshold = SHARPEN_THRESHOLD
        for (i in origPixels.indices) {
            val op = origPixels[i]
            val bp = blurPixels[i]
            val a = op and 0xFF000000.toInt()

            val or = (op ushr 16) and 0xFF
            val og = (op ushr 8) and 0xFF
            val ob = op and 0xFF

            val br = (bp ushr 16) and 0xFF
            val bg = (bp ushr 8) and 0xFF
            val bb = bp and 0xFF

            val dr = or - br
            val dg = og - bg
            val db = ob - bb

            val sr = if (abs(dr) > threshold) (or + dr * amount).roundToInt().coerceIn(0, 255) else or
            val sg = if (abs(dg) > threshold) (og + dg * amount).roundToInt().coerceIn(0, 255) else og
            val sb = if (abs(db) > threshold) (ob + db * amount).roundToInt().coerceIn(0, 255) else ob

            val cr = lut[sr]
            val cg = lut[sg]
            val cb = lut[sb]
            out[i] = a or (cr shl 16) or (cg shl 8) or cb
        }
        return out
    }

    /**
     * 快速可分离 3x3 高斯模糊 ([1, 2, 1] / 4)。
     */
    private fun separableGaussianBlur3x3(pixels: IntArray, width: Int, height: Int): IntArray {
        val temp = IntArray(width * height)
        val out = IntArray(width * height)

        // 水平卷积
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p0 = pixels[row + if (x > 0) x - 1 else 0]
                val p1 = pixels[row + x]
                val p2 = pixels[row + if (x + 1 < width) x + 1 else width - 1]
                val r = (((p0 ushr 16) and 0xFF) + (((p1 ushr 16) and 0xFF) shl 1) + ((p2 ushr 16) and 0xFF) + 2) ushr 2
                val g = (((p0 ushr 8) and 0xFF) + (((p1 ushr 8) and 0xFF) shl 1) + ((p2 ushr 8) and 0xFF) + 2) ushr 2
                val b = ((p0 and 0xFF) + ((p1 and 0xFF) shl 1) + (p2 and 0xFF) + 2) ushr 2
                temp[row + x] = (p1 and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }

        // 垂直卷积
        for (y in 0 until height) {
            val r0 = (if (y > 0) y - 1 else 0) * width
            val r1 = y * width
            val r2 = (if (y + 1 < height) y + 1 else height - 1) * width
            for (x in 0 until width) {
                val p0 = temp[r0 + x]
                val p1 = temp[r1 + x]
                val p2 = temp[r2 + x]
                val r = (((p0 ushr 16) and 0xFF) + (((p1 ushr 16) and 0xFF) shl 1) + ((p2 ushr 16) and 0xFF) + 2) ushr 2
                val g = (((p0 ushr 8) and 0xFF) + (((p1 ushr 8) and 0xFF) shl 1) + ((p2 ushr 8) and 0xFF) + 2) ushr 2
                val b = ((p0 and 0xFF) + ((p1 and 0xFF) shl 1) + (p2 and 0xFF) + 2) ushr 2
                out[r1 + x] = (p1 and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * 端侧 AI 超分辨率（ESPCN-2x），带有限容量磁盘缓存。
     */
    suspend fun enhanceAiSuperResolution(source: Bitmap, sourceFile: File? = null): Bitmap {
        val cacheFile = sourceFile?.let { getAiSrDiskCacheFile(it) }
        if (cacheFile != null && cacheFile.exists()) {
            val cached = runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
            if (cached != null) {
                runCatching { cacheFile.setLastModified(System.currentTimeMillis()) }
                return cached
            }
        }

        val weights = getOrLoadWeights()
        val result = EspcnSuperResolution.upscaleBitmap(source, weights)

        if (cacheFile != null) {
            runCatching {
                cacheFile.parentFile?.mkdirs()
                val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                FileOutputStream(tmp).use { out ->
                    result.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                if (tmp.exists()) {
                    if (cacheFile.exists()) cacheFile.delete()
                    tmp.renameTo(cacheFile)
                }
                trimAiSrDiskCache(cacheFile.parentFile)
            }
        }
        return result
    }

    private fun getAiSrDiskCacheFile(sourceFile: File): File {
        val dir = File(appCtx.cacheDir, AI_SR_DISK_CACHE_DIR)
        val key = MD5Utils.md5Encode("${sourceFile.absolutePath}|${sourceFile.length()}|${sourceFile.lastModified()}|v1")
        return File(dir, "$key.png")
    }

    private fun trimAiSrDiskCache(dir: File?) {
        val files = dir?.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= AI_SR_MAX_DISK_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - AI_SR_MAX_DISK_FILES)
            .forEach { it.delete() }
    }

    fun removeAiSrDiskCache(sourceFile: File) {
        runCatching {
            val cacheFile = getAiSrDiskCacheFile(sourceFile)
            if (cacheFile.exists()) cacheFile.delete()
        }
    }

    fun clearAiSrDiskCache() {
        runCatching {
            File(appCtx.cacheDir, AI_SR_DISK_CACHE_DIR).deleteRecursively()
        }
    }
}
