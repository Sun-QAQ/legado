package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Size
import androidx.collection.LruCache
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.GifHeaderParser
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import io.legado.app.R
import io.legado.app.constant.AppLog.putDebug
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.config.AppConfig
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.MobiFile
import io.legado.app.model.localBook.PdfFile
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageEnhanceEngine
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min

object ImageProvider {

    private val errorBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.image_loading_error)
    }

    /**
     * 缓存bitmap LruCache实现
     * filePath bitmap
     */
    private const val M = 1024 * 1024
    val cacheSize: Int
        get() {
            if (AppConfig.bitmapCacheSize !in 1..1024) {
                AppConfig.bitmapCacheSize = 50
            }
            return AppConfig.bitmapCacheSize * M
        }

    val bitmapLruCache = BitmapLruCache()

    class BitmapLruCache : LruCache<String, Bitmap>(cacheSize) {

        private var removeCount = 0

        val count get() = putCount() + createCount() - evictionCount() - removeCount

        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (!evicted) {
                synchronized(this) {
                    removeCount++
                }
            }
            //错误图片不能释放,占位用,防止一直重复获取图片
            if (oldValue != errorBitmap) {
                oldValue.recycle()
                //putDebug("ImageProvider: trigger bitmap recycle. URI: $filePath")
                //putDebug("ImageProvider : cacheUsage ${size()}bytes / ${maxSize()}bytes")
            }
        }

    }

    private const val gifCacheMaxSize = 32 * M
    private const val notGifCacheMaxSize = 2048
    val gifLruCache = GifLruCache()

    //非gif负缓存, 避免每次draw都重新读文件头
    private val notGifCache = object : LruCache<String, Boolean>(notGifCacheMaxSize) {
        override fun sizeOf(key: String, value: Boolean): Int = 1
    }

    //单槽兜底: 超过缓存上限的gif不放进LruCache(放进去会立即被淘汰回收帧), 单独持有避免反复解码
    private var lastLargeGif: Pair<String, GifData>? = null

    private val enhanceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val enhanceJobs = ConcurrentHashMap<String, Job>()
    private val enhanceCallbacks = ConcurrentHashMap<String, CopyOnWriteArrayList<() -> Unit>>()

    internal fun enhanceCacheKey(filePath: String, enhanceMode: String?): String {
        return ImageEnhanceEngine.cacheKey(filePath, enhanceMode)
    }

    class GifLruCache : LruCache<String, GifData>(gifCacheMaxSize) {

        override fun sizeOf(key: String, value: GifData): Int {
            return value.frames.sumOf { it.byteCount }
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: GifData,
            newValue: GifData?
        ) {
            oldValue.frames.forEach {
                if (!it.isRecycled) it.recycle()
            }
        }

    }

    class GifData(
        val frames: List<Bitmap>,
        val delays: IntArray,
        val totalDuration: Int,
        val width: Int,
        val height: Int
    ) {
        fun frameIndexAt(elapsedMs: Int): Int {
            var acc = 0
            for (i in delays.indices) {
                acc += delays[i]
                if (elapsedMs < acc) return i
            }
            return delays.lastIndex
        }

        fun nextFrameDelayAt(elapsedMs: Int): Int {
            var acc = 0
            for (i in delays.indices) {
                acc += delays[i]
                if (elapsedMs < acc) return (acc - elapsedMs).coerceAtLeast(1)
            }
            return (totalDuration - elapsedMs).coerceAtLeast(1)
        }
    }

    private object GifBitmapProvider : GifDecoder.BitmapProvider {
        override fun obtain(width: Int, height: Int, config: Bitmap.Config): Bitmap {
            return Bitmap.createBitmap(width, height, config)
        }

        override fun obtainByteArray(size: Int): ByteArray = ByteArray(size)

        override fun obtainIntArray(size: Int): IntArray = IntArray(size)

        override fun release(bitmap: Bitmap) {
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        override fun release(bytes: ByteArray) = Unit

        override fun release(array: IntArray) = Unit
    }

    fun put(key: String, bitmap: Bitmap) {
        ensureLruCacheSize(bitmap)
        bitmapLruCache.put(key, bitmap)
    }

    fun get(key: String): Bitmap? {
        return bitmapLruCache[key]
    }

    fun remove(key: String): Bitmap? {
        return bitmapLruCache.remove(key)
    }

    private fun getNotRecycled(key: String): Bitmap? {
        val bitmap = bitmapLruCache[key] ?: return null
        if (bitmap.isRecycled) {
            bitmapLruCache.remove(key)
            return null
        }
        return bitmap
    }

    private fun ensureLruCacheSize(bitmap: Bitmap) {
        val lruMaxSize = bitmapLruCache.maxSize()
        val lruSize = bitmapLruCache.size()
        val byteCount = bitmap.byteCount
        val size = if (byteCount > lruMaxSize) {
            min(256 * M, (byteCount * 1.3).toInt())
        } else if (lruSize + byteCount > lruMaxSize && bitmapLruCache.count < 5) {
            min(256 * M, (lruSize + byteCount * 1.3).toInt())
        } else {
            lruMaxSize
        }
        if (size > lruMaxSize) {
            bitmapLruCache.resize(size)
        }
    }

    /**
     *缓存网络图片和epub图片
     */
    suspend fun cacheImage(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): File {
        return withContext(IO) {
            val vFile = BookHelp.getImage(book, src)
            if (!BookHelp.isImageExist(book, src)) {
                val inputStream = when {
                    book.isEpub -> EpubFile.getImage(book, src)
                    book.isPdf -> PdfFile.getImage(book, src)
                    book.isMobi -> MobiFile.getImage(book, src)
                    else -> {
                        BookHelp.saveImage(bookSource, book, src)
                        null
                    }
                }
                inputStream?.use { input ->
                    val newFile = FileUtils.createFileIfNotExist(vFile.absolutePath)
                    FileOutputStream(newFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            return@withContext vFile
        }
    }

    /**
     *获取图片宽度高度信息
     */
    suspend fun getImageSize(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Size {
        val file = cacheImage(book, src, bookSource)
        val op = BitmapFactory.Options()
        // inJustDecodeBounds如果设置为true,仅仅返回图片实际的宽和高,宽和高是赋值给opts.outWidth,opts.outHeight;
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            //svg size
            val size = SvgUtils.getSize(file.absolutePath)
            if (size != null) return size
            putDebug("ImageProvider: $src Unsupported image type")
            //file.delete() 重复下载
            return Size(errorBitmap.width, errorBitmap.height)
        }
        return Size(op.outWidth, op.outHeight)
    }

    /**
     * 获取bitmap 使用LruCache缓存。
     * 当当前书籍开启了图片清晰度增强（轻量级锐化或端侧 AI 超分辨率）时，
     * 先命中增强缓存直接返回；未命中则立刻返回原图避免阻塞主线程，并在后台异步增强后回调 [onEnhanced]。
     */
    fun getImage(
        book: Book,
        src: String,
        width: Int,
        height: Int? = null,
        onEnhanced: (() -> Unit)? = null
    ): Bitmap {
        //src为空白时 可能被净化替换掉了 或者规则失效
        if (book.getUseReplaceRule() && src.isBlank()) {
            book.setUseReplaceRule(false)
            appCtx.toastOnUi(R.string.error_image_url_empty)
        }
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) return errorBitmap
        val enhanceMode = book.getImageEnhanceMode()
        val enhancedKey = enhanceCacheKey(vFile.absolutePath, enhanceMode)
        if (enhanceMode != null) {
            getNotRecycled(enhancedKey)?.let { return it }
        }
        //epub文件提供图片链接是相对链接，同时阅读多个epub文件，缓存命中错误
        //bitmapLruCache的key同一改成缓存文件的路径
        val baseBitmap = getNotRecycled(vFile.absolutePath) ?: kotlin.runCatching {
            val bitmap = BitmapUtils.decodeBitmap(vFile.absolutePath, width, height)
                ?: SvgUtils.createBitmap(vFile.absolutePath, width, height)
                ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            put(vFile.absolutePath, bitmap)
            bitmap
        }.onFailure {
            //错误图片占位,防止重复获取
            put(vFile.absolutePath, errorBitmap)
        }.getOrDefault(errorBitmap)

        if (enhanceMode != null && baseBitmap != errorBitmap) {
            scheduleImageEnhance(
                vFile = vFile,
                enhanceMode = enhanceMode,
                enhancedKey = enhancedKey,
                width = width,
                height = height,
                onEnhanced = onEnhanced
            )
        }
        return baseBitmap
    }

    private fun scheduleImageEnhance(
        vFile: File,
        enhanceMode: String,
        enhancedKey: String,
        width: Int,
        height: Int?,
        onEnhanced: (() -> Unit)?
    ) {
        if (onEnhanced != null) {
            val list = enhanceCallbacks.computeIfAbsent(enhancedKey) { CopyOnWriteArrayList() }
            if (list.size < 8) {
                list.add(onEnhanced)
            }
        }
        if (enhanceJobs.containsKey(enhancedKey)) return

        val job = enhanceScope.launch {
            var sourceBitmap: Bitmap? = null
            try {
                // 后台独立解码临时 Bitmap，避免与 LruCache 淘汰 recycle 产生竞态
                val decodeW = if (enhanceMode == Book.imgEnhanceAiSuperRes) {
                    (width.coerceAtLeast(1)).coerceAtMost(1200)
                } else {
                    width
                }
                val decodeH = if (enhanceMode == Book.imgEnhanceAiSuperRes) {
                    height?.coerceAtLeast(1)?.coerceAtMost(1200)
                } else {
                    height
                }
                sourceBitmap = BitmapUtils.decodeBitmap(vFile.absolutePath, decodeW, decodeH)
                    ?: SvgUtils.createBitmap(vFile.absolutePath, decodeW, decodeH)
                    ?: return@launch
                val enhanced = ImageEnhanceEngine.enhanceBitmap(sourceBitmap, enhanceMode, vFile)
                put(enhancedKey, enhanced)
                val callbacks = enhanceCallbacks.remove(enhancedKey)
                if (!callbacks.isNullOrEmpty()) {
                    withContext(Dispatchers.Main) {
                        callbacks.forEach { cb -> kotlin.runCatching { cb.invoke() } }
                    }
                }
            } catch (e: Throwable) {
                putDebug("ImageProvider: enhance($enhanceMode) failed: ${e.localizedMessage}")
            } finally {
                sourceBitmap?.let {
                    if (!it.isRecycled) it.recycle()
                }
                enhanceJobs.remove(enhancedKey)
                enhanceCallbacks.remove(enhancedKey)
            }
        }
        enhanceJobs[enhancedKey] = job
    }

    fun removeAllVariants(filePath: String) {
        bitmapLruCache.remove(filePath)
        bitmapLruCache.remove(enhanceCacheKey(filePath, Book.imgEnhanceSharpen))
        bitmapLruCache.remove(enhanceCacheKey(filePath, Book.imgEnhanceAiSuperRes))
        ImageEnhanceEngine.removeAiSrDiskCache(File(filePath))
    }

    fun cancelEnhanceTasks() {
        enhanceJobs.values.forEach { it.cancel() }
        enhanceJobs.clear()
        enhanceCallbacks.clear()
    }

    /**
     * 获取gif动图数据, 非gif返回null
     */
    fun getGif(book: Book, src: String, width: Int, height: Int): GifData? {
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) return null
        val path = vFile.absolutePath
        gifLruCache.get(path)?.let { return it }
        lastLargeGif?.takeIf { it.first == path }?.let { return it.second }
        if (notGifCache.get(path) == true) return null
        if (!isGif(path)) {
            notGifCache.put(path, true)
            return null
        }
        val gifData = decodeGif(path, width, height) ?: return null
        val size = gifData.frames.sumOf { it.byteCount }
        if (size > gifCacheMaxSize) {
            lastLargeGif?.let { (_, old) ->
                old.frames.forEach { if (!it.isRecycled) it.recycle() }
            }
            lastLargeGif = path to gifData
        } else {
            gifLruCache.put(path, gifData)
        }
        return gifData
    }

    private fun isGif(path: String): Boolean {
        return kotlin.runCatching {
            FileInputStream(path).use { ins ->
                val bytes = ByteArray(6)
                val n = ins.read(bytes)
                n == 6 &&
                    bytes[0] == 'G'.code.toByte() &&
                    bytes[1] == 'I'.code.toByte() &&
                    bytes[2] == 'F'.code.toByte() &&
                    bytes[3] == '8'.code.toByte() &&
                    (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
                    bytes[5] == 'a'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun decodeGif(path: String, targetWidth: Int, targetHeight: Int): GifData? {
        val bytes = kotlin.runCatching { File(path).readBytes() }.getOrNull() ?: return null
        val header = GifHeaderParser().setData(bytes).parseHeader()
        if (header.status != GifDecoder.STATUS_OK) return null
        var sampleSize = 1
        val gifWidth = header.width
        val gifHeight = header.height
        while (gifWidth / (sampleSize * 2) > targetWidth
            && gifHeight / (sampleSize * 2) > targetHeight
            && sampleSize < 8
        ) {
            sampleSize *= 2
        }
        val decoder = StandardGifDecoder(GifBitmapProvider)
        decoder.setData(header, ByteBuffer.wrap(bytes), sampleSize)
        val count = decoder.getFrameCount()
        if (count <= 0) return null
        val frames = ArrayList<Bitmap>(count)
        val delays = IntArray(count)
        var totalDuration = 0
        for (i in 0 until count) {
            decoder.advance()
            val bitmap = decoder.getNextFrame() ?: break
            frames.add(bitmap)
            val delay = decoder.getDelay(i).takeIf { it > 0 } ?: 100
            delays[i] = delay
            totalDuration += delay
        }
        if (frames.isEmpty()) return null
        return GifData(frames, delays, totalDuration, frames[0].width, frames[0].height)
    }

    fun clear() {
        cancelEnhanceTasks()
        bitmapLruCache.evictAll()
        gifLruCache.evictAll()
        lastLargeGif?.let { (_, gifData) ->
            gifData.frames.forEach { if (!it.isRecycled) it.recycle() }
        }
        lastLargeGif = null
    }

}
