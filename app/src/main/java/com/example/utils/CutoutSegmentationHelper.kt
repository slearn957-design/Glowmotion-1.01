package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.example.ui.screens.CutoutPromptPoint
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-performance on-device AI Cutout & Subject Segmentation.
 * Uses max-heap RAM caches, shared neural features, and instant background pre-warming.
 */
object CutoutSegmentationHelper {

    private const val TAG = "CutoutSegmentation"
    const val MAX_CUTOUT_PREVIEW_DIM = 512
    const val MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM = 1440
    private val aspectRatioCache = ConcurrentHashMap<String, Float>()

    private val maxHeapKb: Int by lazy {
        (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(64 * 1024)
    }

    private val processedBitmapCache: android.util.LruCache<String, Bitmap> by lazy {
        val budgetKb = (maxHeapKb / 8).coerceIn(16 * 1024, 128 * 1024)
        object : android.util.LruCache<String, Bitmap>(budgetKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                if (value.isRecycled) 1 else (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val rawPreviewFrameCache: android.util.LruCache<String, Bitmap> by lazy {
        val budgetKb = (maxHeapKb / 16).coerceIn(8 * 1024, 64 * 1024)
        object : android.util.LruCache<String, Bitmap>(budgetKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                if (value.isRecycled) 1 else (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val source4KBitmapCache: android.util.LruCache<String, Bitmap> by lazy {
        val budgetKb = (maxHeapKb / 6).coerceIn(24 * 1024, 160 * 1024)
        object : android.util.LruCache<String, Bitmap>(budgetKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                if (value.isRecycled) 1 else (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val prewarmedPhotoCutoutCache: android.util.LruCache<String, PhotoCutoutExecutionResult> by lazy {
        val budgetKb = (maxHeapKb / 6).coerceIn(24 * 1024, 160 * 1024)
        object : android.util.LruCache<String, PhotoCutoutExecutionResult>(budgetKb) {
            override fun sizeOf(key: String, value: PhotoCutoutExecutionResult): Int {
                val bmp = value.bitmap
                return if (bmp == null || bmp.isRecycled) 1 else (bmp.allocationByteCount / 1024).coerceAtLeast(1)
            }
        }
    }

    private val inFlightPhotoCutouts = ConcurrentHashMap<String, Deferred<PhotoCutoutExecutionResult>>()
    private val previewHelperMutex = Mutex()
    private val retrieverPoolLock = Any()
    private var pooledRetrieverUri: String? = null
    private var pooledRetriever: MediaMetadataRetriever? = null

    private fun releasePooledRetrieverLocked() {
        pooledRetriever?.let { runCatching { it.release() } }
        pooledRetriever = null
        pooledRetrieverUri = null
    }

    fun clearAspectRatioCache(uri: Uri? = null) {
        if (uri == null) {
            aspectRatioCache.clear()
            processedBitmapCache.evictAll()
            rawPreviewFrameCache.evictAll()
            source4KBitmapCache.evictAll()
            prewarmedPhotoCutoutCache.evictAll()
            inFlightPhotoCutouts.values.forEach { it.cancel() }
            inFlightPhotoCutouts.clear()
            synchronized(retrieverPoolLock) { releasePooledRetrieverLocked() }
        } else {
            val uriStr = uri.toString()
            synchronized(retrieverPoolLock) {
                if (pooledRetrieverUri == uriStr) {
                    releasePooledRetrieverLocked()
                }
            }
            val prefix = "$uriStr::"
            aspectRatioCache.keys.filter { it.startsWith(prefix) }.forEach { aspectRatioCache.remove(it) }
            val bmpPrefix = "$uriStr|"
            processedBitmapCache.snapshot().keys.filter { it.startsWith(bmpPrefix) }.forEach {
                processedBitmapCache.remove(it)
            }
            rawPreviewFrameCache.snapshot().keys.filter { it.startsWith(bmpPrefix) }.forEach {
                rawPreviewFrameCache.remove(it)
            }
            source4KBitmapCache.snapshot().keys.filter { it.startsWith(bmpPrefix) }.forEach {
                source4KBitmapCache.remove(it)
            }
        }
    }

    fun getCachedMediaAspectRatio(uri: Uri?, mediaType: String?): Float? {
        if (uri == null) return null
        val cacheKey = "${uri}::${mediaType ?: ""}"
        return aspectRatioCache[cacheKey]
    }

    suspend fun resolveMediaAspectRatio(context: Context, uri: Uri?, mediaType: String?): Float? {
        if (uri == null) return null
        getCachedMediaAspectRatio(uri, mediaType)?.let { return it }
        return withContext(Dispatchers.IO) {
            getMediaAspectRatio(context, uri, mediaType)
        }
    }

    fun isImageMedia(context: Context, uri: Uri, mediaType: String?): Boolean {
        if (mediaType.equals("Photo", ignoreCase = true)) return true
        if (mediaType.equals("Video", ignoreCase = true)) return false
        val mime = try { context.contentResolver.getType(uri)?.lowercase() } catch (_: Exception) { null }
        if (mime != null) {
            if (mime.startsWith("image/")) return true
            if (mime.startsWith("video/")) return false
        }
        val path = uri.toString().lowercase()
        return path.contains("image") ||
            path.endsWith(".jpg") || path.endsWith(".jpeg") ||
            path.endsWith(".png") || path.endsWith(".webp") ||
            path.endsWith(".heic") || path.endsWith(".bmp")
    }

    fun applyExifOrientationToBitmap(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return bitmap
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { exifStream ->
                android.media.ExifInterface(exifStream).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
            } ?: uri.path?.let { p ->
                android.media.ExifInterface(p).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
            } ?: android.media.ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            android.media.ExifInterface.ORIENTATION_NORMAL
        }
        val m = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
            if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
            rotated
        } catch (_: Exception) {
            bitmap
        }
    }

    /**
     * Extracts a frame from video URI or decodes image from photo URI (downsampled safely to avoid OOM, EXIF-upright).
     */
    fun getMediaBitmap(
        context: Context,
        uri: Uri?,
        mediaType: String?,
        timestampSecs: Float = 0f,
        maxDim: Int? = null
    ): Bitmap? {
        if (uri == null) return null
        val targetMaxDim = (maxDim ?: 1080).coerceAtLeast(64)
        return try {
            if (isImageMedia(context, uri, mediaType)) {
                val boundsOpts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                    uri.path?.let { p ->
                        try { android.graphics.BitmapFactory.decodeFile(p, boundsOpts) } catch (_: Exception) {}
                    }
                }
                val srcW = boundsOpts.outWidth
                val srcH = boundsOpts.outHeight
                val srcLong = maxOf(srcW, srcH)
                var sampleSize = 1
                // Keep 15% slack (and <= 20MP decode ceiling) so 8000x6000 decodes at /2 (4000x3000) instead of collapsing to /4 (2000x1500)
                val softCeiling = (targetMaxDim * 1.15f).roundToInt().coerceAtLeast(targetMaxDim)
                while (srcLong > 0 &&
                    ((srcLong / sampleSize) > softCeiling ||
                        ((srcW.toLong() / sampleSize) * (srcH.toLong() / sampleSize) > 20_000_000L))
                ) {
                    sampleSize *= 2
                }
                var raw: Bitmap? = null
                var curSample = sampleSize
                while (raw == null && curSample <= 32) {
                    val decodeOpts = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = curSample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    try {
                        raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                            android.graphics.BitmapFactory.decodeStream(stream, null, decodeOpts)
                        } ?: uri.path?.let { android.graphics.BitmapFactory.decodeFile(it, decodeOpts) }
                        if (raw == null) break
                    } catch (_: OutOfMemoryError) {
                        System.gc()
                        curSample *= 2
                    }
                }
                val upright = if (raw != null) applyExifOrientationToBitmap(context, uri, raw) else null
                if (upright != null && !upright.isRecycled && maxOf(upright.width, upright.height) > targetMaxDim) {
                    val sc = targetMaxDim.toFloat() / maxOf(upright.width, upright.height).toFloat()
                    val dw = (upright.width * sc).roundToInt().coerceAtLeast(2)
                    val dh = (upright.height * sc).roundToInt().coerceAtLeast(2)
                    val scaled = Bitmap.createScaledBitmap(upright, dw, dh, true)
                    if (scaled !== upright && !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true) && !upright.isRecycled) {
                        upright.recycle()
                    }
                    scaled
                } else {
                    upright
                }
            } else {
                extractFrameBitmap(
                    context = context,
                    videoUri = uri,
                    timestampUs = (timestampSecs.coerceAtLeast(0f) * 1_000_000f).toLong(),
                    maxDim = maxDim
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting media bitmap: ${e.message}")
            null
        }
    }

    /**
     * Returns true aspect ratio (width / height) of video or photo from URI (cached).
     */
    fun getMediaAspectRatio(context: Context, uri: Uri?, mediaType: String?): Float? {
        if (uri == null) return null
        val cacheKey = "${uri}::${mediaType ?: ""}"
        aspectRatioCache[cacheKey]?.let { return it }

        return try {
            val resolved: Float? = if (isImageMedia(context, uri, mediaType)) {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        android.graphics.BitmapFactory.decodeStream(stream, null, opts)
                    }
                } catch (_: Exception) {}
                if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                    uri.path?.let { path ->
                        try {
                            android.graphics.BitmapFactory.decodeFile(path, opts)
                        } catch (_: Exception) {}
                    }
                }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    val orientation = try {
                        context.contentResolver.openInputStream(uri)?.use { exifStream ->
                            android.media.ExifInterface(exifStream).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL
                            )
                        } ?: uri.path?.let { p ->
                            android.media.ExifInterface(p).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL
                            )
                        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
                    } catch (_: Exception) {
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    }
                    val rotated = orientation == android.media.ExifInterface.ORIENTATION_ROTATE_90 ||
                        orientation == android.media.ExifInterface.ORIENTATION_ROTATE_270 ||
                        orientation == android.media.ExifInterface.ORIENTATION_TRANSPOSE ||
                        orientation == android.media.ExifInterface.ORIENTATION_TRANSVERSE
                    if (rotated) {
                        opts.outHeight.toFloat() / opts.outWidth.toFloat()
                    } else {
                        opts.outWidth.toFloat() / opts.outHeight.toFloat()
                    }
                } else null
            } else {
                val retriever = MediaMetadataRetriever()
                try {
                    var opened = false
                    if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                        try {
                            retriever.setDataSource(uri.path)
                            opened = true
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        try {
                            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                                retriever.setDataSource(pfd.fileDescriptor)
                                opened = true
                            }
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        retriever.setDataSource(context, uri)
                    }
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull()
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull()
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (w != null && h != null && w > 0 && h > 0) {
                        if (rot == 90 || rot == 270) h / w else w / h
                    } else null
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            }
            if (resolved != null && resolved.isFinite() && resolved > 0.01f) {
                aspectRatioCache[cacheKey] = resolved
            }
            resolved
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Extracts a frame from video URI at the given timestamp in microseconds.
     * When [maxDim] is provided, uses hardware/decoder scaled extraction (API 27+) or fast proportional downscaling
     * to prevent main-thread UI stalls during interactive Chroma Key editing.
     */
    fun extractFrameBitmap(
        context: Context,
        videoUri: Uri,
        timestampUs: Long,
        maxDim: Int? = null
    ): Bitmap? {
        val uriStr = videoUri.toString()
        synchronized(retrieverPoolLock) {
            var retriever = if (pooledRetrieverUri == uriStr) pooledRetriever else null
            if (retriever == null) {
                releasePooledRetrieverLocked()
                val created = MediaMetadataRetriever()
                val openedOk = try {
                    var opened = false
                    if (videoUri.scheme.equals("file", ignoreCase = true) && !videoUri.path.isNullOrBlank()) {
                        try {
                            created.setDataSource(videoUri.path)
                            opened = true
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        try {
                            context.contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                                created.setDataSource(pfd.fileDescriptor)
                                opened = true
                            }
                        } catch (_: Exception) { }
                    }
                    if (!opened) {
                        created.setDataSource(context, videoUri)
                    }
                    true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to open video retriever: ${e.message}")
                    runCatching { created.release() }
                    false
                }
                if (!openedOk) return null
                pooledRetrieverUri = uriStr
                pooledRetriever = created
                retriever = created
            }
            return try {
                val rawFrame = if (maxDim != null && maxDim > 0 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST, maxDim, maxDim)
                        ?: retriever.getScaledFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxDim, maxDim)
                        ?: retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } else {
                    retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (rawFrame != null && maxDim != null && maxDim > 0 && (rawFrame.width > maxDim || rawFrame.height > maxDim)) {
                    val scale = maxDim.toFloat() / maxOf(rawFrame.width, rawFrame.height).toFloat()
                    val dstW = (rawFrame.width * scale).toInt().coerceAtLeast(2)
                    val dstH = (rawFrame.height * scale).toInt().coerceAtLeast(2)
                    val scaled = Bitmap.createScaledBitmap(rawFrame, dstW, dstH, true)
                    if (scaled !== rawFrame && !rawFrame.isRecycled) rawFrame.recycle()
                    scaled
                } else {
                    rawFrame
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to extract frame: ${e.message}")
                releasePooledRetrieverLocked()
                null
            }
        }
    }

    /**
     * Fetches and caches a preview-resolution raw frame bitmap so interactive Chroma Key Aim dragging
     * and slider tuning never block the UI thread or re-decode H.264/HEVC frames per slider tick.
     */
    suspend fun getRawPreviewBitmapCached(
        context: Context,
        uri: Uri?,
        mediaType: String?,
        timestampSecs: Float,
        maxPreviewDim: Int = MAX_CUTOUT_PREVIEW_DIM
    ): Bitmap? {
        if (uri == null) return null
        val isImg = isImageMedia(context, uri, mediaType)
        val frameBucket = if (isImg) -1L else (timestampSecs.coerceAtLeast(0f) * 15f).toLong()
        val rawKey = "$uri|$frameBucket|$maxPreviewDim"
        rawPreviewFrameCache.get(rawKey)?.takeIf { !it.isRecycled }?.let { return it }

        val decoded = withContext(Dispatchers.IO) {
            getMediaBitmap(
                context = context,
                uri = uri,
                mediaType = mediaType,
                timestampSecs = if (isImg) 0f else timestampSecs,
                maxDim = maxPreviewDim
            )
        } ?: return null
        rawPreviewFrameCache.put(rawKey, decoded)
        return decoded
    }

    data class PhotoCutoutExecutionResult(
        val success: Boolean,
        val width: Int = 0,
        val height: Int = 0,
        val coverageFraction: Float = 0f,
        val transparentPixels: Int = 0,
        val opaquePixels: Int = 0,
        val outputPath: String? = null,
        val bitmap: Bitmap? = null,
        val errorMessage: String? = null
    )

    fun buildProcessedBitmapCacheKey(
        uri: Uri,
        frameBucket: Long,
        maxPreviewDim: Int,
        enableCutout: Boolean,
        cutoutFeather: Float,
        enableChroma: Boolean,
        chromaKeyColorInt: Int,
        chromaThreshold: Float,
        chromaFeather: Float,
        chromaSpill: Float,
        cutoutTargetMode: String,
        cutoutActionMode: String,
        cutoutAnchorX: Float,
        cutoutAnchorY: Float,
        cutoutObjectAdjust: Float,
        cutoutCustomPoints: List<CutoutPromptPoint>,
        cutoutEngine: String? = null
    ): String {
        val normTarget = MediaPipeCutoutEngine.normalizeTargetMode(cutoutTargetMode)
        val normAction = MediaPipeCutoutEngine.normalizeActionMode(cutoutActionMode)
        val normEngine = MediaPipeCutoutEngine.normalizeEngine(cutoutEngine)
        val customHash = if (cutoutCustomPoints.isEmpty()) 0 else cutoutCustomPoints.joinToString(";") {
            "${it.objectId}:${(it.normX * 1000).roundToInt()}:${(it.normY * 1000).roundToInt()}:${it.isPositive}:${it.frameTimeSecs?.let { t -> (t * 100).roundToInt() } ?: -1}"
        }.hashCode()
        return buildString {
            append(uri).append('|').append(frameBucket).append('|').append(maxPreviewDim)
            if (enableCutout) append("|c:").append(cutoutFeather.toInt())
                .append(':').append(cutoutObjectAdjust.toInt())
                .append(':').append(normTarget)
                .append(':').append(normAction)
                .append(':').append(normEngine)
                .append(':').append((cutoutAnchorX * 100f).toInt())
                .append(':').append((cutoutAnchorY * 100f).toInt())
                .append(':').append(customHash)
            if (enableChroma) append("|k:").append(chromaKeyColorInt).append(':')
                .append(chromaThreshold.toInt()).append(':')
                .append(chromaFeather.toInt()).append(':')
                .append(chromaSpill.toInt())
        }
    }

    fun getPrewarmedPhotoCutout(signature: String): PhotoCutoutExecutionResult? {
        return prewarmedPhotoCutoutCache.get(signature)?.takeIf {
            it.success && it.bitmap?.let { b -> !b.isRecycled && b.width > 0 && b.height > 0 } == true
        }
    }

    private suspend fun getOrDecodePhoto4KSource(
        context: Context,
        uri: Uri,
        mediaType: String?
    ): Bitmap? {
        val key = "$uri|${HighResCutoutMatting.PHOTO_CUTOUT_4K_LONG_EDGE}"
        source4KBitmapCache.get(key)?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let {
            return it
        }
        val decoded = withContext(Dispatchers.IO) {
            getMediaBitmap(
                context = context,
                uri = uri,
                mediaType = mediaType ?: "Photo",
                timestampSecs = 0f,
                maxDim = HighResCutoutMatting.PHOTO_CUTOUT_4K_LONG_EDGE
            )
        } ?: return null
        if (!decoded.isRecycled && decoded.width > 0 && decoded.height > 0) {
            source4KBitmapCache.put(key, decoded)
        }
        return decoded
    }

    /**
     * Pre-warms 4K cutout in RAM silently while user previews the yellow highlight overlay so
     * pressing Cutout completes instantaneously.
     */
    suspend fun prewarmPhotoCutout(
        context: Context,
        clipId: String,
        uri: Uri,
        mediaType: String?,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float,
        customPoints: List<CutoutPromptPoint>,
        signature: String,
        enableChroma: Boolean = false,
        chromaKeyColorInt: Int = Color.GREEN,
        chromaThreshold: Float = 50f,
        chromaFeather: Float = 15f,
        chromaSpill: Float = 20f,
        cutoutEngine: String? = null
    ): PhotoCutoutExecutionResult {
        return executePhotoCutoutInternal(
            context = context,
            clipId = clipId,
            uri = uri,
            mediaType = mediaType,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = anchorX,
            anchorY = anchorY,
            feather = feather,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            signature = signature,
            enableChroma = enableChroma,
            chromaKeyColorInt = chromaKeyColorInt,
            chromaThreshold = chromaThreshold,
            chromaFeather = chromaFeather,
            chromaSpill = chromaSpill,
            cutoutEngine = cutoutEngine,
            persistToDiskSync = false,
            enqueueDiskAsync = false
        )
    }

    /**
     * Executes or returns an already pre-warmed 4K cutout in RAM and writes disk persistence
     * asynchronously so pressing the Cutout button finishes instantaneously.
     */
    suspend fun executeInstantPhotoCutout(
        context: Context,
        clipId: String,
        uri: Uri,
        mediaType: String?,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float,
        customPoints: List<CutoutPromptPoint>,
        signature: String,
        enableChroma: Boolean = false,
        chromaKeyColorInt: Int = Color.GREEN,
        chromaThreshold: Float = 50f,
        chromaFeather: Float = 15f,
        chromaSpill: Float = 20f,
        cutoutEngine: String? = null
    ): PhotoCutoutExecutionResult {
        return executePhotoCutoutInternal(
            context = context,
            clipId = clipId,
            uri = uri,
            mediaType = mediaType,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = anchorX,
            anchorY = anchorY,
            feather = feather,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            signature = signature,
            enableChroma = enableChroma,
            chromaKeyColorInt = chromaKeyColorInt,
            chromaThreshold = chromaThreshold,
            chromaFeather = chromaFeather,
            chromaSpill = chromaSpill,
            cutoutEngine = cutoutEngine,
            persistToDiskSync = false,
            enqueueDiskAsync = true
        )
    }

    /**
     * Executes genuine SAM 3.1 / MediaPipe segmentation + 4K ARGB_8888 alpha matte generation + disk PNG persistence
     * for a Photo layer, caching the verified result for instant canvas & export rendering.
     */
    suspend fun bakePhotoCutout(
        context: Context,
        clipId: String,
        uri: Uri,
        mediaType: String?,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float,
        customPoints: List<CutoutPromptPoint>,
        signature: String,
        enableChroma: Boolean = false,
        chromaKeyColorInt: Int = Color.GREEN,
        chromaThreshold: Float = 50f,
        chromaFeather: Float = 15f,
        chromaSpill: Float = 20f,
        cutoutEngine: String? = null
    ): PhotoCutoutExecutionResult {
        return executePhotoCutoutInternal(
            context = context,
            clipId = clipId,
            uri = uri,
            mediaType = mediaType,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = anchorX,
            anchorY = anchorY,
            feather = feather,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            signature = signature,
            enableChroma = enableChroma,
            chromaKeyColorInt = chromaKeyColorInt,
            chromaThreshold = chromaThreshold,
            chromaFeather = chromaFeather,
            chromaSpill = chromaSpill,
            cutoutEngine = cutoutEngine,
            persistToDiskSync = true,
            enqueueDiskAsync = false
        )
    }

    private suspend fun executePhotoCutoutInternal(
        context: Context,
        clipId: String,
        uri: Uri,
        mediaType: String?,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float,
        customPoints: List<CutoutPromptPoint>,
        signature: String,
        enableChroma: Boolean,
        chromaKeyColorInt: Int,
        chromaThreshold: Float,
        chromaFeather: Float,
        chromaSpill: Float,
        cutoutEngine: String?,
        persistToDiskSync: Boolean,
        enqueueDiskAsync: Boolean
    ): PhotoCutoutExecutionResult = withContext(Dispatchers.Default) {
        val cached = getPrewarmedPhotoCutout(signature)
        if (cached != null && cached.bitmap != null) {
            CutoutFrameBaker.putMemoryPhotoCutout(clipId, signature, cached.bitmap)
            if (persistToDiskSync) {
                val outFile = withContext(Dispatchers.IO) {
                    CutoutFrameBaker.saveVerifiedPhotoCutout(context, clipId, signature, cached.bitmap)
                }
                if (outFile != null) {
                    return@withContext cached.copy(outputPath = outFile.absolutePath)
                }
            } else {
                if (enqueueDiskAsync) {
                    CutoutFrameBaker.enqueueAsyncPhotoCutoutSave(context, clipId, signature, cached.bitmap)
                }
                return@withContext cached
            }
        }

        val normTarget = MediaPipeCutoutEngine.normalizeTargetMode(targetMode)
        val normAction = MediaPipeCutoutEngine.normalizeActionMode(actionMode)
        val existingDeferred = inFlightPhotoCutouts[signature]?.takeIf { it.isActive }
        val activeDeferred = existingDeferred ?: coroutineScope {
            val job = async(Dispatchers.Default) {
                try {
                    Log.d(
                        "CutoutExecution",
                        "photo_bake_start clip=$clipId target=$normTarget action=$normAction engine=${cutoutEngine ?: "AUTO"} sig=$signature"
                    )
                    val verified = withContext(Dispatchers.IO) {
                        MediaPipeCutoutEngine.areModelsReadyForMode(context, normTarget, cutoutEngine)
                    }
                    if (!verified) {
                        val installRes = Sam2ModelManager.ensureModelsInstalledForEngine(context, normTarget, cutoutEngine)
                        if (installRes is Sam2ModelManager.InstallState.Failed) {
                            return@async PhotoCutoutExecutionResult(
                                success = false,
                                errorMessage = installRes.message
                            )
                        }
                    }

                    val srcBitmap = getOrDecodePhoto4KSource(context, uri, mediaType)
                        ?: return@async PhotoCutoutExecutionResult(
                            success = false,
                            errorMessage = "Unable to decode photo source"
                        ).also {
                            Log.e("CutoutExecution", "photo_decode_failed clip=$clipId uri=$uri")
                        }

                    Log.d("CutoutExecution", "photo_mask_4k_retrieve clip=$clipId src=${srcBitmap.width}x${srcBitmap.height}")
                    val stableKey = "$uri|-1"
                    val cutout4K = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                        context = context,
                        sourceBitmap = srcBitmap,
                        targetMode = normTarget,
                        actionMode = normAction,
                        anchorX = anchorX,
                        anchorY = anchorY,
                        featherRadius = feather,
                        objectAdjust = objectAdjust,
                        customPoints = customPoints,
                        engine = cutoutEngine,
                        stableSourceKey = stableKey
                    )
                    val cutBmp = cutout4K.bitmap
                    if (cutBmp == null || cutout4K.coverageFraction <= 0.0001f) {
                        Log.w("CutoutExecution", "photo_empty_mask clip=$clipId coverage=${cutout4K.coverageFraction}")
                        return@async PhotoCutoutExecutionResult(
                            success = false,
                            width = srcBitmap.width,
                            height = srcBitmap.height,
                            coverageFraction = cutout4K.coverageFraction,
                            errorMessage = if (normTarget == MediaPipeCutoutEngine.TARGET_CUSTOM) {
                                "Tap an object in preview to select first"
                            } else {
                                "No foreground subject detected"
                            }
                        )
                    }

                    val stats = if (cutout4K.transparentPixels >= 0 && cutout4K.opaquePixels >= 0) {
                        CutoutFrameBaker.RgbaAlphaStats(
                            totalPixels = cutBmp.width * cutBmp.height,
                            transparentPixels = cutout4K.transparentPixels,
                            translucentPixels = cutout4K.translucentPixels.coerceAtLeast(0),
                            opaquePixels = cutout4K.opaquePixels,
                            isArgb8888 = cutBmp.config == Bitmap.Config.ARGB_8888
                        )
                    } else {
                        CutoutFrameBaker.verifyRgbaTransparency(cutBmp)
                    }
                    Log.d(
                        "CutoutExecution",
                        "photo_rgba_verify clip=$clipId res=${cutBmp.width}x${cutBmp.height} argb8888=${stats.isArgb8888} transparent=${stats.transparentPixels} translucent=${stats.translucentPixels} opaque=${stats.opaquePixels}"
                    )
                    val hasAlphaVariation = stats.isArgb8888 && (
                        (normAction == MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT && (stats.transparentPixels > 0 || stats.translucentPixels > 0)) ||
                            (normAction != MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT && (stats.opaquePixels > 0 || stats.translucentPixels > 0))
                        )
                    if (!hasAlphaVariation) {
                        return@async PhotoCutoutExecutionResult(
                            success = false,
                            width = cutBmp.width,
                            height = cutBmp.height,
                            coverageFraction = cutout4K.coverageFraction,
                            transparentPixels = stats.transparentPixels,
                            opaquePixels = stats.opaquePixels,
                            errorMessage = "Cutout RGBA alpha generation failed"
                        )
                    }

                    CutoutFrameBaker.putMemoryPhotoCutout(clipId, signature, cutBmp)

                    val previewForCache = if (maxOf(cutBmp.width, cutBmp.height) > MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM) {
                        val scale = MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM.toFloat() / maxOf(cutBmp.width, cutBmp.height).toFloat()
                        val pw = (cutBmp.width * scale).roundToInt().coerceAtLeast(2)
                        val ph = (cutBmp.height * scale).roundToInt().coerceAtLeast(2)
                        val scaled = Bitmap.createScaledBitmap(cutBmp, pw, ph, true)
                        if (enableChroma) {
                            applyChromaKeyToBitmap(
                                sourceBitmap = scaled,
                                keyColorInt = chromaKeyColorInt,
                                thresholdPercent = chromaThreshold,
                                featherPercent = chromaFeather,
                                spillSuppressionPercent = chromaSpill
                            )
                        } else scaled
                    } else if (enableChroma) {
                        applyChromaKeyToBitmap(
                            sourceBitmap = cutBmp,
                            keyColorInt = chromaKeyColorInt,
                            thresholdPercent = chromaThreshold,
                            featherPercent = chromaFeather,
                            spillSuppressionPercent = chromaSpill
                        )
                    } else {
                        cutBmp
                    }
                    val key1080 = buildProcessedBitmapCacheKey(
                        uri = uri,
                        frameBucket = -1L,
                        maxPreviewDim = 1080,
                        enableCutout = true,
                        cutoutFeather = feather,
                        enableChroma = enableChroma,
                        chromaKeyColorInt = chromaKeyColorInt,
                        chromaThreshold = chromaThreshold,
                        chromaFeather = chromaFeather,
                        chromaSpill = chromaSpill,
                        cutoutTargetMode = normTarget,
                        cutoutActionMode = normAction,
                        cutoutAnchorX = anchorX,
                        cutoutAnchorY = anchorY,
                        cutoutObjectAdjust = objectAdjust,
                        cutoutCustomPoints = customPoints,
                        cutoutEngine = cutoutEngine
                    )
                    val keyPhotoPreview = buildProcessedBitmapCacheKey(
                        uri = uri,
                        frameBucket = -1L,
                        maxPreviewDim = MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM,
                        enableCutout = true,
                        cutoutFeather = feather,
                        enableChroma = enableChroma,
                        chromaKeyColorInt = chromaKeyColorInt,
                        chromaThreshold = chromaThreshold,
                        chromaFeather = chromaFeather,
                        chromaSpill = chromaSpill,
                        cutoutTargetMode = normTarget,
                        cutoutActionMode = normAction,
                        cutoutAnchorX = anchorX,
                        cutoutAnchorY = anchorY,
                        cutoutObjectAdjust = objectAdjust,
                        cutoutCustomPoints = customPoints,
                        cutoutEngine = cutoutEngine
                    )
                    val keyPreview = buildProcessedBitmapCacheKey(
                        uri = uri,
                        frameBucket = -1L,
                        maxPreviewDim = MAX_CUTOUT_PREVIEW_DIM,
                        enableCutout = true,
                        cutoutFeather = feather,
                        enableChroma = enableChroma,
                        chromaKeyColorInt = chromaKeyColorInt,
                        chromaThreshold = chromaThreshold,
                        chromaFeather = chromaFeather,
                        chromaSpill = chromaSpill,
                        cutoutTargetMode = normTarget,
                        cutoutActionMode = normAction,
                        cutoutAnchorX = anchorX,
                        cutoutAnchorY = anchorY,
                        cutoutObjectAdjust = objectAdjust,
                        cutoutCustomPoints = customPoints,
                        cutoutEngine = cutoutEngine
                    )
                    processedBitmapCache.put(key1080, previewForCache)
                    processedBitmapCache.put(keyPhotoPreview, previewForCache)
                    processedBitmapCache.put(keyPreview, previewForCache)

                    val result = PhotoCutoutExecutionResult(
                        success = true,
                        width = cutBmp.width,
                        height = cutBmp.height,
                        coverageFraction = cutout4K.coverageFraction,
                        transparentPixels = stats.transparentPixels,
                        opaquePixels = stats.opaquePixels,
                        outputPath = null,
                        bitmap = cutBmp
                    )
                    prewarmedPhotoCutoutCache.put(signature, result)
                    result
                } finally {
                    inFlightPhotoCutouts.remove(signature)
                }
            }
            inFlightPhotoCutouts[signature] = job
            job
        }

        val computed = activeDeferred.await()
        if (!computed.success || computed.bitmap == null) {
            return@withContext computed
        }
        CutoutFrameBaker.putMemoryPhotoCutout(clipId, signature, computed.bitmap)
        if (persistToDiskSync) {
            val outFile = withContext(Dispatchers.IO) {
                CutoutFrameBaker.saveVerifiedPhotoCutout(context, clipId, signature, computed.bitmap)
            } ?: return@withContext PhotoCutoutExecutionResult(
                success = false,
                width = computed.width,
                height = computed.height,
                coverageFraction = computed.coverageFraction,
                transparentPixels = computed.transparentPixels,
                opaquePixels = computed.opaquePixels,
                errorMessage = "Failed to save cutout RGBA output"
            )
            val saved = computed.copy(outputPath = outFile.absolutePath)
            prewarmedPhotoCutoutCache.put(signature, saved)
            Log.d(
                "CutoutExecution",
                "photo_bake_complete clip=$clipId res=${computed.width}x${computed.height} out=${outFile.absolutePath} bytes=${outFile.length()}"
            )
            return@withContext saved
        }
        if (enqueueDiskAsync) {
            CutoutFrameBaker.enqueueAsyncPhotoCutoutSave(context, clipId, signature, computed.bitmap)
        }
        computed
    }

    /**
     * Cached processing helper: applies optional AI Subject Cutout and/or Chroma Key cleanly,
     * keying Photo assets on -1L so playback ticks never re-decode static images.
     */
    suspend fun getProcessedBitmapCached(
        context: Context,
        uri: Uri?,
        mediaType: String?,
        timestampSecs: Float,
        enableCutout: Boolean,
        cutoutFeather: Float,
        enableChroma: Boolean,
        chromaKeyColorInt: Int,
        chromaThreshold: Float,
        chromaFeather: Float,
        chromaSpill: Float,
        maxPreviewDim: Int = MAX_CUTOUT_PREVIEW_DIM,
        cutoutTargetMode: String = MediaPipeCutoutEngine.TARGET_OBJECT,
        cutoutActionMode: String = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
        cutoutAnchorX: Float = 0.5f,
        cutoutAnchorY: Float = 0.5f,
        cutoutObjectAdjust: Float = 50f,
        cutoutCustomPoints: List<CutoutPromptPoint> = emptyList(),
        cutoutEngine: String? = null
    ): Bitmap? {
        if (uri == null || (!enableCutout && !enableChroma)) return null
        val isImg = isImageMedia(context, uri, mediaType)
        val frameBucket = if (isImg) -1L else (timestampSecs.coerceAtLeast(0f) * 15f).toLong()
        val normTarget = MediaPipeCutoutEngine.normalizeTargetMode(cutoutTargetMode)
        val normAction = MediaPipeCutoutEngine.normalizeActionMode(cutoutActionMode)
        val key = buildProcessedBitmapCacheKey(
            uri = uri,
            frameBucket = frameBucket,
            maxPreviewDim = maxPreviewDim,
            enableCutout = enableCutout,
            cutoutFeather = cutoutFeather,
            enableChroma = enableChroma,
            chromaKeyColorInt = chromaKeyColorInt,
            chromaThreshold = chromaThreshold,
            chromaFeather = chromaFeather,
            chromaSpill = chromaSpill,
            cutoutTargetMode = normTarget,
            cutoutActionMode = normAction,
            cutoutAnchorX = cutoutAnchorX,
            cutoutAnchorY = cutoutAnchorY,
            cutoutObjectAdjust = cutoutObjectAdjust,
            cutoutCustomPoints = cutoutCustomPoints,
            cutoutEngine = cutoutEngine
        )
        processedBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        if (enableCutout) {
            val verified = withContext(Dispatchers.IO) {
                MediaPipeCutoutEngine.areModelsReadyForMode(context, normTarget, cutoutEngine)
            }
            if (!verified) {
                val installRes = Sam2ModelManager.ensureModelsInstalledForEngine(context, normTarget, cutoutEngine)
                if (installRes is Sam2ModelManager.InstallState.Failed) {
                    throw Sam2ModelNotReadyException(installRes.message)
                }
            }
        }

        val raw = getRawPreviewBitmapCached(
            context = context,
            uri = uri,
            mediaType = mediaType,
            timestampSecs = timestampSecs,
            maxPreviewDim = maxPreviewDim
        )?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 } ?: return null

        var current: Bitmap = raw
        val stableKey = if (isImg) "$uri|-1" else "$uri|vid"
        if (enableCutout) {
            val cutoutRes = generateSubjectCutoutBitmap(
                inputBitmap = current,
                featherRadius = cutoutFeather,
                context = context,
                targetMode = normTarget,
                actionMode = normAction,
                anchorX = cutoutAnchorX,
                anchorY = cutoutAnchorY,
                objectAdjust = cutoutObjectAdjust,
                customPoints = cutoutCustomPoints,
                cutoutEngine = cutoutEngine,
                stableSourceKey = stableKey,
                frameTimeSecs = if (isImg) null else timestampSecs
            )
            if (current !== raw && !current.isRecycled) current.recycle()
            current = cutoutRes
        }
        if (enableChroma) {
            val chromaRes = applyChromaKeyToBitmap(
                sourceBitmap = current,
                keyColorInt = chromaKeyColorInt,
                thresholdPercent = chromaThreshold,
                featherPercent = chromaFeather,
                spillSuppressionPercent = chromaSpill
            )
            if (current !== raw && !current.isRecycled) current.recycle()
            current = chromaRes
        }
        processedBitmapCache.put(key, current)
        return current
    }

    /**
     * Generates a single-frame translucent yellow full-object highlight overlay bitmap
     * before pressing Cutout so the user can verify exact target coverage on the preview canvas.
     */
    suspend fun generateYellowHighlightPreview(
        context: Context,
        uri: Uri?,
        mediaType: String?,
        timestampSecs: Float,
        targetMode: String,
        anchorX: Float,
        anchorY: Float,
        featherRadius: Float = 0f,
        objectAdjust: Float = 50f,
        maxPreviewDim: Int = MAX_CUTOUT_PREVIEW_DIM,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        cutoutEngine: String? = null
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (uri == null) return@withContext null
        if (MediaPipeCutoutEngine.normalizeTargetMode(targetMode) == MediaPipeCutoutEngine.TARGET_CUSTOM &&
            customPoints.none { it.isPositive }
        ) {
            return@withContext null
        }
        previewHelperMutex.withLock {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val verified = withContext(Dispatchers.IO) {
                MediaPipeCutoutEngine.areModelsReadyForMode(context, targetMode, cutoutEngine)
            }
            if (!verified) {
                val installRes = Sam2ModelManager.ensureModelsInstalledForEngine(context, targetMode, cutoutEngine)
                if (installRes is Sam2ModelManager.InstallState.Failed) {
                    throw Sam2ModelNotReadyException(installRes.message)
                }
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val isImg = isImageMedia(context, uri, mediaType)
            val tDecode0 = System.nanoTime()
            val raw = getRawPreviewBitmapCached(
                context = context,
                uri = uri,
                mediaType = mediaType,
                timestampSecs = timestampSecs,
                maxPreviewDim = maxPreviewDim
            ) ?: return@withLock null
            val frameDecodeMs = (System.nanoTime() - tDecode0) / 1_000_000f
            if (raw.isRecycled || raw.width <= 0 || raw.height <= 0) return@withLock null
            kotlinx.coroutines.currentCoroutineContext().ensureActive()

            val maskRes = MediaPipeCutoutEngine.segmentFrameMask(
                context = context,
                sourceBitmap = raw,
                targetMode = targetMode,
                anchorX = anchorX,
                anchorY = anchorY,
                featherRadius = featherRadius,
                objectAdjust = objectAdjust,
                customPoints = customPoints,
                frameTimeSecs = if (isImg) null else timestampSecs,
                engine = cutoutEngine,
                stableSourceKey = if (isImg) "$uri|-1" else "$uri|vid"
            )
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (maskRes.coverageFraction <= 0.0001f) return@withLock null
            val tOverlay0 = System.nanoTime()
            val highlightBmp = MediaPipeCutoutEngine.buildYellowHighlightBitmap(maskRes)
            val previewRenderMs = (System.nanoTime() - tOverlay0) / 1_000_000f
            Log.d(
                "CutoutPreviewBenchmark",
                "previewOverlay res=${highlightBmp.width}x${highlightBmp.height} decode=${"%.1f".format(frameDecodeMs)}ms overlay=${"%.1f".format(previewRenderMs)}ms"
            )
            highlightBmp
        }
    }

    /**
     * Generates a real-time subject alpha matte mask from an input bitmap using SAM 3.1
     * (Object, Body, or Custom target) with keep/remove polarity and configurable edge feathering.
     */
    suspend fun generateSubjectCutoutBitmap(
        inputBitmap: Bitmap,
        featherRadius: Float = 0f,
        context: Context? = null,
        targetMode: String = MediaPipeCutoutEngine.TARGET_OBJECT,
        actionMode: String = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        cutoutEngine: String? = null,
        stableSourceKey: String? = null,
        frameTimeSecs: Float? = null
    ): Bitmap = withContext(Dispatchers.Default) {
        if (context != null && !MediaPipeCutoutEngine.areModelsReadyForMode(context, targetMode, cutoutEngine)) {
            val installRes = Sam2ModelManager.ensureModelsInstalledForEngine(context, targetMode, cutoutEngine)
            if (installRes is Sam2ModelManager.InstallState.Failed) {
                throw Sam2ModelNotReadyException(installRes.message)
            }
        }
        generateSubjectCutoutBitmapSync(
            inputBitmap = inputBitmap,
            featherRadius = featherRadius,
            context = context,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = anchorX,
            anchorY = anchorY,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            cutoutEngine = cutoutEngine,
            stableSourceKey = stableSourceKey,
            frameTimeSecs = frameTimeSecs
        )
    }

    fun generateSubjectCutoutBitmapSync(
        inputBitmap: Bitmap,
        featherRadius: Float = 0f,
        context: Context? = null,
        targetMode: String = MediaPipeCutoutEngine.TARGET_OBJECT,
        actionMode: String = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        cutoutEngine: String? = null,
        stableSourceKey: String? = null,
        frameTimeSecs: Float? = null
    ): Bitmap {
        val maskResult = MediaPipeCutoutEngine.segmentFrameMask(
            context = context,
            sourceBitmap = inputBitmap,
            targetMode = targetMode,
            anchorX = anchorX,
            anchorY = anchorY,
            featherRadius = featherRadius,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            frameTimeSecs = frameTimeSecs,
            engine = cutoutEngine,
            stableSourceKey = stableSourceKey
        )
        return MediaPipeCutoutEngine.applyMaskToBitmap(
            sourceBitmap = inputBitmap,
            maskResult = maskResult,
            actionMode = actionMode
        )
    }

    /**
     * Applies Chroma Keying to a bitmap: removes key color with threshold and feathering.
     */
    suspend fun applyChromaKeyToBitmap(
        sourceBitmap: Bitmap,
        keyColorInt: Int,
        thresholdPercent: Float,
        featherPercent: Float,
        spillSuppressionPercent: Float = 20f
    ): Bitmap = withContext(Dispatchers.Default) {
        applyChromaKeyToBitmapSync(
            sourceBitmap = sourceBitmap,
            keyColorInt = keyColorInt,
            thresholdPercent = thresholdPercent,
            featherPercent = featherPercent,
            spillSuppressionPercent = spillSuppressionPercent
        )
    }

    fun applyChromaKeyToBitmapSync(
        sourceBitmap: Bitmap,
        keyColorInt: Int,
        thresholdPercent: Float,
        featherPercent: Float,
        spillSuppressionPercent: Float = 20f
    ): Bitmap {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val width = sourceBitmap.width
        val height = sourceBitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

        val pixels = IntArray(width * height)
        sourceBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val keyR = Color.red(keyColorInt)
        val keyG = Color.green(keyColorInt)
        val keyB = Color.blue(keyColorInt)

        val threshold = (thresholdPercent.coerceIn(5f, 100f) / 100f) * 255f
        val feather = ((featherPercent.coerceIn(0f, 100f) / 100f) * 60f).coerceAtLeast(1f)
        val spillFactor = (spillSuppressionPercent.coerceIn(0f, 100f) / 100f)

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val srcA = Color.alpha(pixel)
            if (srcA == 0) {
                pixels[i] = 0
                continue
            }
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)

            val dr = r - keyR
            val dg = g - keyG
            val db = b - keyB
            val dist = sqrt((dr * dr + dg * dg + db * db).toDouble()).toFloat()

            val keyAlpha = when {
                dist < threshold - feather -> 0
                dist > threshold + feather -> 255
                else -> {
                    val factor = (dist - (threshold - feather)) / (2f * feather)
                    (factor * 255f).toInt().coerceIn(0, 255)
                }
            }
            val alpha = ((keyAlpha * srcA) / 255).coerceIn(0, 255)

            var outR = r
            var outG = g
            var outB = b
            if (alpha > 0 && spillFactor > 0.01f) {
                if (keyG >= keyR && keyG >= keyB) {
                    val suppressedG = Math.min(g, Math.max(r, b))
                    outG = (g + (suppressedG - g) * spillFactor).toInt().coerceIn(0, 255)
                } else if (keyB >= keyR && keyB >= keyG) {
                    val suppressedB = Math.min(b, Math.max(r, g))
                    outB = (b + (suppressedB - b) * spillFactor).toInt().coerceIn(0, 255)
                } else if (keyR >= keyG && keyR >= keyB) {
                    val suppressedR = Math.min(r, Math.max(g, b))
                    outR = (r + (suppressedR - r) * spillFactor).toInt().coerceIn(0, 255)
                }
            }

            pixels[i] = Color.argb(alpha, outR, outG, outB)
        }

        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }
}
