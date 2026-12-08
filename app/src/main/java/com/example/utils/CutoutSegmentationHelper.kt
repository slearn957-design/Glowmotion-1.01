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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-performance on-device AI Cutout & Subject Segmentation.
 * Analyzes video/photo frame pixels, extracts foreground subjects (humans/objects),
 * and creates an alpha matte with configurable edge feathering.
 */
object CutoutSegmentationHelper {

    private const val TAG = "CutoutSegmentation"
    const val MAX_CUTOUT_PREVIEW_DIM = 512
    private val aspectRatioCache = java.util.concurrent.ConcurrentHashMap<String, Float>()

    private val processedBitmapCache = android.util.LruCache<String, Bitmap>(10)
    private val rawPreviewFrameCache = android.util.LruCache<String, Bitmap>(4)
    private val previewHelperMutex = Mutex()

    fun clearAspectRatioCache(uri: Uri? = null) {
        if (uri == null) {
            aspectRatioCache.clear()
            processedBitmapCache.evictAll()
            rawPreviewFrameCache.evictAll()
        } else {
            val uriStr = uri.toString()
            val prefix = "$uriStr::"
            aspectRatioCache.keys.filter { it.startsWith(prefix) }.forEach { aspectRatioCache.remove(it) }
            val bmpPrefix = "$uriStr|"
            processedBitmapCache.snapshot().keys.filter { it.startsWith(bmpPrefix) }.forEach {
                processedBitmapCache.remove(it)
            }
            rawPreviewFrameCache.snapshot().keys.filter { it.startsWith(bmpPrefix) }.forEach {
                rawPreviewFrameCache.remove(it)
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
                var sampleSize = 1
                while (boundsOpts.outWidth / sampleSize > targetMaxDim || boundsOpts.outHeight / sampleSize > targetMaxDim) {
                    sampleSize *= 2
                }
                val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: uri.path?.let { android.graphics.BitmapFactory.decodeFile(it, decodeOpts) }
                if (raw != null) applyExifOrientationToBitmap(context, uri, raw) else null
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
        val retriever = MediaMetadataRetriever()
        return try {
            var opened = false
            if (videoUri.scheme.equals("file", ignoreCase = true) && !videoUri.path.isNullOrBlank()) {
                try {
                    retriever.setDataSource(videoUri.path)
                    opened = true
                } catch (_: Exception) {}
            }
            if (!opened) {
                try {
                    context.contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                        retriever.setDataSource(pfd.fileDescriptor)
                        opened = true
                    }
                } catch (_: Exception) { }
            }
            if (!opened) {
                retriever.setDataSource(context, videoUri)
            }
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
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) { }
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
        cutoutCustomPoints: List<CutoutPromptPoint>
    ): String {
        val normTarget = MediaPipeCutoutEngine.normalizeTargetMode(cutoutTargetMode)
        val normAction = MediaPipeCutoutEngine.normalizeActionMode(cutoutActionMode)
        val customHash = if (cutoutCustomPoints.isEmpty()) 0 else cutoutCustomPoints.joinToString(";") {
            "${it.objectId}:${(it.normX * 1000).roundToInt()}:${(it.normY * 1000).roundToInt()}:${it.isPositive}"
        }.hashCode()
        return buildString {
            append(uri).append('|').append(frameBucket).append('|').append(maxPreviewDim)
            if (enableCutout) append("|c:").append(cutoutFeather.toInt())
                .append(':').append(cutoutObjectAdjust.toInt())
                .append(':').append(normTarget)
                .append(':').append(normAction)
                .append(':').append((cutoutAnchorX * 100f).toInt())
                .append(':').append((cutoutAnchorY * 100f).toInt())
                .append(':').append(customHash)
            if (enableChroma) append("|k:").append(chromaKeyColorInt).append(':')
                .append(chromaThreshold.toInt()).append(':')
                .append(chromaFeather.toInt()).append(':')
                .append(chromaSpill.toInt())
        }
    }

    /**
     * Executes genuine SAM 2.1 segmentation + ARGB_8888 alpha matte generation + disk PNG persistence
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
        chromaSpill: Float = 20f
    ): PhotoCutoutExecutionResult = withContext(Dispatchers.Default) {
        val normTarget = MediaPipeCutoutEngine.normalizeTargetMode(targetMode)
        val normAction = MediaPipeCutoutEngine.normalizeActionMode(actionMode)
        Log.d(
            "CutoutExecution",
            "photo_bake_start clip=$clipId target=$normTarget action=$normAction sig=$signature"
        )
        if (Sam2OnnxEngine.testBackendFactory == null) {
            val verified = withContext(Dispatchers.IO) { Sam2ModelManager.areAllModelsVerified(context) }
            if (!verified) {
                val installRes = Sam2ModelManager.ensureModelsInstalled(context)
                if (installRes is Sam2ModelManager.InstallState.Failed) {
                    return@withContext PhotoCutoutExecutionResult(
                        success = false,
                        errorMessage = installRes.message
                    )
                }
            }
        }

        val srcBitmap = withContext(Dispatchers.IO) {
            getMediaBitmap(
                context = context,
                uri = uri,
                mediaType = mediaType ?: "Photo",
                timestampSecs = 0f,
                maxDim = 1080
            )
        } ?: return@withContext PhotoCutoutExecutionResult(
            success = false,
            errorMessage = "Unable to decode photo source"
        ).also {
            Log.e("CutoutExecution", "photo_decode_failed clip=$clipId uri=$uri")
        }

        try {
            Log.d("CutoutExecution", "photo_mask_retrieve clip=$clipId res=${srcBitmap.width}x${srcBitmap.height}")
            val maskResult = MediaPipeCutoutEngine.segmentFrameMask(
                context = context,
                sourceBitmap = srcBitmap,
                targetMode = normTarget,
                anchorX = anchorX,
                anchorY = anchorY,
                featherRadius = feather,
                objectAdjust = objectAdjust,
                customPoints = customPoints
            )
            if (maskResult.coverageFraction <= 0.0001f) {
                Log.w("CutoutExecution", "photo_empty_mask clip=$clipId coverage=${maskResult.coverageFraction}")
                return@withContext PhotoCutoutExecutionResult(
                    success = false,
                    width = srcBitmap.width,
                    height = srcBitmap.height,
                    coverageFraction = maskResult.coverageFraction,
                    errorMessage = if (normTarget == MediaPipeCutoutEngine.TARGET_CUSTOM) {
                        "Tap an object in preview to select first"
                    } else {
                        "No foreground subject detected"
                    }
                )
            }

            val cutBmp = MediaPipeCutoutEngine.applyMaskToBitmap(
                sourceBitmap = srcBitmap,
                maskResult = maskResult,
                actionMode = normAction
            )
            val stats = CutoutFrameBaker.verifyRgbaTransparency(cutBmp)
            Log.d(
                "CutoutExecution",
                "photo_rgba_verify clip=$clipId res=${cutBmp.width}x${cutBmp.height} argb8888=${stats.isArgb8888} transparent=${stats.transparentPixels} translucent=${stats.translucentPixels} opaque=${stats.opaquePixels}"
            )
            val hasAlphaVariation = stats.isArgb8888 && (
                (normAction == MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT && (stats.transparentPixels > 0 || stats.translucentPixels > 0)) ||
                    (normAction != MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT && (stats.opaquePixels > 0 || stats.translucentPixels > 0))
                )
            if (!hasAlphaVariation) {
                if (cutBmp !== srcBitmap && !cutBmp.isRecycled) cutBmp.recycle()
                return@withContext PhotoCutoutExecutionResult(
                    success = false,
                    width = cutBmp.width,
                    height = cutBmp.height,
                    coverageFraction = maskResult.coverageFraction,
                    transparentPixels = stats.transparentPixels,
                    opaquePixels = stats.opaquePixels,
                    errorMessage = "Cutout RGBA alpha generation failed"
                )
            }

            val outFile = withContext(Dispatchers.IO) {
                CutoutFrameBaker.saveVerifiedPhotoCutout(context, clipId, signature, cutBmp)
            } ?: return@withContext PhotoCutoutExecutionResult(
                success = false,
                width = cutBmp.width,
                height = cutBmp.height,
                coverageFraction = maskResult.coverageFraction,
                transparentPixels = stats.transparentPixels,
                opaquePixels = stats.opaquePixels,
                errorMessage = "Failed to save cutout RGBA output"
            )

            val previewComposite = if (enableChroma) {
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
                cutoutCustomPoints = customPoints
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
                cutoutCustomPoints = customPoints
            )
            processedBitmapCache.put(key1080, previewComposite)
            processedBitmapCache.put(keyPreview, previewComposite)
            Log.d(
                "CutoutExecution",
                "photo_bake_complete clip=$clipId out=${outFile.absolutePath} bytes=${outFile.length()}"
            )
            PhotoCutoutExecutionResult(
                success = true,
                width = cutBmp.width,
                height = cutBmp.height,
                coverageFraction = maskResult.coverageFraction,
                transparentPixels = stats.transparentPixels,
                opaquePixels = stats.opaquePixels,
                outputPath = outFile.absolutePath,
                bitmap = previewComposite
            )
        } finally {
            if (!android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true) && !srcBitmap.isRecycled) {
                srcBitmap.recycle()
            }
        }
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
        cutoutCustomPoints: List<CutoutPromptPoint> = emptyList()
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
            cutoutCustomPoints = cutoutCustomPoints
        )
        processedBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        if (enableCutout && Sam2OnnxEngine.testBackendFactory == null) {
            val verified = withContext(Dispatchers.IO) { Sam2ModelManager.areAllModelsVerified(context) }
            if (!verified) {
                val installRes = Sam2ModelManager.ensureModelsInstalled(context)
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
        ) ?: return null

        var current: Bitmap = raw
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
                customPoints = cutoutCustomPoints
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
        featherRadius: Float = 8f,
        objectAdjust: Float = 50f,
        maxPreviewDim: Int = MAX_CUTOUT_PREVIEW_DIM,
        customPoints: List<CutoutPromptPoint> = emptyList()
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (uri == null) return@withContext null
        if (MediaPipeCutoutEngine.normalizeTargetMode(targetMode) == MediaPipeCutoutEngine.TARGET_CUSTOM &&
            customPoints.none { it.isPositive }
        ) {
            return@withContext null
        }
        previewHelperMutex.withLock {
            if (Sam2OnnxEngine.testBackendFactory == null) {
                val verified = withContext(Dispatchers.IO) { Sam2ModelManager.areAllModelsVerified(context) }
                if (!verified) {
                    val installRes = Sam2ModelManager.ensureModelsInstalled(context)
                    if (installRes is Sam2ModelManager.InstallState.Failed) {
                        throw Sam2ModelNotReadyException(installRes.message)
                    }
                }
            }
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

            val maskRes = MediaPipeCutoutEngine.segmentFrameMask(
                context = context,
                sourceBitmap = raw,
                targetMode = targetMode,
                anchorX = anchorX,
                anchorY = anchorY,
                featherRadius = featherRadius,
                objectAdjust = objectAdjust,
                customPoints = customPoints
            )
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
     * Generates a real-time subject alpha matte mask from an input bitmap using SAM 2.1 Hiera Tiny
     * (Object, Body, or Custom target) with keep/remove polarity and configurable edge feathering.
     */
    suspend fun generateSubjectCutoutBitmap(
        inputBitmap: Bitmap,
        featherRadius: Float = 8f,
        context: Context? = null,
        targetMode: String = MediaPipeCutoutEngine.TARGET_OBJECT,
        actionMode: String = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList()
    ): Bitmap = withContext(Dispatchers.Default) {
        if (context != null && Sam2OnnxEngine.testBackendFactory == null && !Sam2ModelManager.areAllModelsVerified(context)) {
            val installRes = Sam2ModelManager.ensureModelsInstalled(context)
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
            customPoints = customPoints
        )
    }

    fun generateSubjectCutoutBitmapSync(
        inputBitmap: Bitmap,
        featherRadius: Float = 8f,
        context: Context? = null,
        targetMode: String = MediaPipeCutoutEngine.TARGET_OBJECT,
        actionMode: String = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList()
    ): Bitmap {
        val maskResult = MediaPipeCutoutEngine.segmentFrameMask(
            context = context,
            sourceBitmap = inputBitmap,
            targetMode = targetMode,
            anchorX = anchorX,
            anchorY = anchorY,
            featherRadius = featherRadius,
            objectAdjust = objectAdjust,
            customPoints = customPoints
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
