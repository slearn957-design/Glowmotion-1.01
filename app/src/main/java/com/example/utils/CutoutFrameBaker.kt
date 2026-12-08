package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.util.Log
import android.util.LruCache
import com.example.ui.screens.CutoutPromptPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-FPS frame-by-frame AI Cutout video baker backed by an app-cache WebP/PNG directory per
 * (clipId, cutoutSignature) and a bounded RAM LruCache window.
 */
object CutoutFrameBaker {

    private const val TAG = "CutoutFrameBaker"
    private const val BENCHMARK_TAG = "CutoutBenchmark"
    private const val ROOT_CACHE_DIR = "cutout_frames"
    private const val MEMORY_CACHE_MAX_FRAMES = 8
    private const val BAKE_MAX_FRAME_DIM = 512

    data class CutoutBenchmarkStats(
        val totalFrames: Int,
        val bakedFrames: Int,
        val avgFrameMs: Float,
        val medianFrameMs: Float,
        val worstFrameMs: Float,
        val avgEncoderMs: Float,
        val avgDecoderMs: Float,
        val avgMemoryAttentionMs: Float,
        val avgMemoryEncoderMs: Float,
        val avgRefinementMs: Float,
        val avgFrameDecodeMs: Float,
        val avgDiskWriteMs: Float,
        val totalBakeDurationMs: Long,
        val projected240FramesSec: Float,
        val peakJavaHeapMb: Float,
        val peakNativeHeapMb: Float,
        val acceleratorStatus: String,
        val frameDecoderMode: String
    )

    data class BakeResult(
        val success: Boolean,
        val signature: String,
        val totalFrames: Int,
        val bakedFrames: Int,
        val fps: Float,
        val errorMessage: String? = null,
        val benchmarkStats: CutoutBenchmarkStats? = null
    )

    data class RgbaAlphaStats(
        val totalPixels: Int,
        val transparentPixels: Int,
        val translucentPixels: Int,
        val opaquePixels: Int,
        val isArgb8888: Boolean
    )

    fun verifyRgbaTransparency(bitmap: Bitmap): RgbaAlphaStats {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return RgbaAlphaStats(0, 0, 0, 0, false)
        }
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        var transparent = 0
        var translucent = 0
        var opaque = 0
        for (c in px) {
            when (val a = (c ushr 24) and 0xFF) {
                0 -> transparent++
                255 -> opaque++
                else -> translucent++
            }
        }
        return RgbaAlphaStats(
            totalPixels = px.size,
            transparentPixels = transparent,
            translucentPixels = translucent,
            opaquePixels = opaque,
            isArgb8888 = bitmap.config == Bitmap.Config.ARGB_8888
        )
    }

    private val memoryFrameCache = object : LruCache<String, Bitmap>(MEMORY_CACHE_MAX_FRAMES) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) {
            // Leave Bitmap objects un-recycled while Compose ImageBitmap wrappers may hold references.
        }
    }

    fun buildCutoutSignature(
        clipId: String,
        uriString: String,
        sourceOffsetSecs: Float,
        durationSecs: Float,
        speedMultiplier: Float,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList()
    ): String {
        val raw = buildString {
            append(clipId).append('|')
            append(uriString).append('|')
            append((sourceOffsetSecs * 100f).roundToInt()).append('|')
            append((durationSecs * 100f).roundToInt()).append('|')
            append((speedMultiplier * 100f).roundToInt()).append('|')
            append(MediaPipeCutoutEngine.normalizeTargetMode(targetMode)).append('|')
            append(MediaPipeCutoutEngine.normalizeActionMode(actionMode)).append('|')
            append((anchorX * 1000f).roundToInt()).append('|')
            append((anchorY * 1000f).roundToInt()).append('|')
            append(feather.roundToInt()).append('|')
            append(objectAdjust.roundToInt())
            if (customPoints.isNotEmpty()) {
                append('|')
                customPoints.forEach { pt ->
                    append(pt.objectId).append(':')
                    append((pt.normX * 1000f).roundToInt()).append(':')
                    append((pt.normY * 1000f).roundToInt()).append(':')
                    append(if (pt.isPositive) '1' else '0').append(':')
                    append(pt.frameTimeSecs?.let { (it * 100f).roundToInt() } ?: -1).append(';')
                }
            }
        }
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            digest.take(12).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            Integer.toHexString(raw.hashCode())
        }
    }

    private fun sanitizeSegment(input: String): String =
        input.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "clip" }

    private fun clipRootDir(context: Context, clipId: String): File =
        File(File(context.cacheDir, ROOT_CACHE_DIR), sanitizeSegment(clipId))

    fun signatureDir(context: Context, clipId: String, signature: String): File =
        File(clipRootDir(context, clipId), sanitizeSegment(signature))

    fun frameFile(dir: File, frameIndex: Int): File =
        File(dir, "f_%06d.png".format(frameIndex.coerceAtLeast(0)))

    private fun webpFrameFile(dir: File, frameIndex: Int): File =
        File(dir, "f_%06d.webp".format(frameIndex.coerceAtLeast(0)))

    private fun resolveExistingFrameFile(dir: File, frameIndex: Int): File? {
        val webp = webpFrameFile(dir, frameIndex)
        if (webp.exists() && webp.length() > 0L) return webp
        val png = frameFile(dir, frameIndex)
        if (png.exists() && png.length() > 0L) return png
        return null
    }

    private fun useFastWebpEncoding(): Boolean {
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        return !isRobolectric && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    private fun memoryKey(clipId: String, signature: String, frameIndex: Int): String =
        "$clipId|$signature|$frameIndex"

    fun timeToFrameIndex(localSourceTimeSecs: Float, fps: Float): Int {
        val safeFps = fps.coerceIn(1f, 120f)
        return (localSourceTimeSecs.coerceAtLeast(0f) * safeFps).roundToInt().coerceAtLeast(0)
    }

    suspend fun loadBakedFrame(
        context: Context,
        clipId: String,
        signature: String,
        localSourceTimeSecs: Float,
        sourceOffsetSecs: Float,
        fps: Float
    ): Bitmap? {
        val relTime = (localSourceTimeSecs - sourceOffsetSecs).coerceAtLeast(0f)
        val idx = timeToFrameIndex(relTime, fps)
        val exactKey = memoryKey(clipId, signature, idx)
        memoryFrameCache.get(exactKey)?.takeIf { !it.isRecycled }?.let { return it }

        return withContext(Dispatchers.IO) {
            val dir = signatureDir(context, clipId, signature)
            if (!dir.exists()) return@withContext null

            val candidateIndices = listOf(idx, (idx - 1).coerceAtLeast(0), idx + 1)
            for (cand in candidateIndices) {
                val candKey = memoryKey(clipId, signature, cand)
                memoryFrameCache.get(candKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }
                val file = resolveExistingFrameFile(dir, cand)
                if (file != null) {
                    val bmp = try {
                        BitmapFactory.decodeFile(
                            file.absolutePath,
                            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                        )
                    } catch (_: Throwable) {
                        null
                    }
                    if (bmp != null && !bmp.isRecycled) {
                        memoryFrameCache.put(candKey, bmp)
                        return@withContext bmp
                    }
                }
            }
            null
        }
    }

    fun getBakedFrameForExportSync(
        context: Context,
        clipId: String,
        signature: String,
        localSourceTimeSecs: Float,
        sourceOffsetSecs: Float,
        fps: Float
    ): Bitmap? {
        val relTime = (localSourceTimeSecs - sourceOffsetSecs).coerceAtLeast(0f)
        val idx = timeToFrameIndex(relTime, fps)
        val exactKey = memoryKey(clipId, signature, idx)
        memoryFrameCache.get(exactKey)?.takeIf { !it.isRecycled }?.let { return it }
        val dir = signatureDir(context, clipId, signature)
        if (!dir.exists()) return null
        val file = resolveExistingFrameFile(dir, idx)
            ?: resolveExistingFrameFile(dir, (idx - 1).coerceAtLeast(0))
            ?: File(dir, "_done.ok").takeIf { it.exists() && runCatching { it.readText().contains("type=photo") }.getOrDefault(false) }
                ?.let { resolveExistingFrameFile(dir, 0) }
            ?: return null
        return try {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )?.also { bmp ->
                if (!bmp.isRecycled) memoryFrameCache.put(exactKey, bmp)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun hasBakedManifest(context: Context, clipId: String, signature: String): Boolean {
        val dir = signatureDir(context, clipId, signature)
        val marker = File(dir, "_done.ok")
        return marker.exists() && resolveExistingFrameFile(dir, 0) != null
    }

    fun saveVerifiedPhotoCutout(
        context: Context,
        clipId: String,
        signature: String,
        bitmap: Bitmap
    ): File? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        return try {
            pruneOldClipSignatures(context, clipId, signature)
            val dir = signatureDir(context, clipId, signature)
            if (!dir.exists()) dir.mkdirs()
            val outFile = frameFile(dir, 0)
            val tmpFile = File(dir, "${outFile.name}.tmp")
            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { bos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
                bos.flush()
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            if (!outFile.exists() || outFile.length() <= 0L) return null
            File(dir, "_done.ok").writeText("frames=1/1;fps=1.0;type=photo")
            memoryFrameCache.put(memoryKey(clipId, signature, 0), bitmap)
            outFile
        } catch (t: Throwable) {
            Log.e(TAG, "saveVerifiedPhotoCutout error: ${t.message}", t)
            null
        }
    }

    fun loadBakedPhotoCutout(
        context: Context,
        clipId: String,
        signature: String
    ): Bitmap? {
        val cacheKey = memoryKey(clipId, signature, 0)
        memoryFrameCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        if (!hasBakedManifest(context, clipId, signature)) return null
        val dir = signatureDir(context, clipId, signature)
        val file = resolveExistingFrameFile(dir, 0) ?: return null
        return try {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )?.also { bmp ->
                if (!bmp.isRecycled) memoryFrameCache.put(cacheKey, bmp)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun clearCacheForClip(context: Context, clipId: String) {
        try {
            val dir = clipRootDir(context, clipId)
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {}
        val snap = memoryFrameCache.snapshot().keys
        val prefix = "$clipId|"
        snap.filter { it.startsWith(prefix) }.forEach { memoryFrameCache.remove(it) }
    }

    fun clearAllCache(context: Context?) {
        try {
            memoryFrameCache.evictAll()
        } catch (_: Exception) {}
        if (context == null) return
        try {
            val root = File(context.cacheDir, ROOT_CACHE_DIR)
            if (root.exists()) root.deleteRecursively()
        } catch (_: Exception) {}
    }

    fun clearCacheForSignature(context: Context, clipId: String, signature: String) {
        try {
            val dir = signatureDir(context, clipId, signature)
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {}
        val snap = memoryFrameCache.snapshot().keys
        val prefix = "$clipId|$signature|"
        snap.filter { it.startsWith(prefix) }.forEach { memoryFrameCache.remove(it) }
    }

    fun pruneOldClipSignatures(context: Context, clipId: String, keepSignature: String) {
        try {
            val root = clipRootDir(context, clipId)
            val keepName = sanitizeSegment(keepSignature)
            root.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != keepName) {
                    child.deleteRecursively()
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Sequential hardware video decoder (`MediaExtractor` + `MediaCodec`) that decodes frames
     * linearly forward from [sourceOffsetSecs] instead of performing random GOP IDR seeks per frame.
     */
    private class SequentialVideoFrameExtractor private constructor(
        private val extractor: MediaExtractor,
        private val codec: MediaCodec,
        private val rotationDeg: Int,
        private val maxDim: Int
    ) : AutoCloseable {

        private val bufferInfo = MediaCodec.BufferInfo()
        private var inputDone = false
        private var outputDone = false
        private var reusableArgb: IntArray? = null
        private var reusableYBytes: ByteArray? = null
        private var reusableUBytes: ByteArray? = null
        private var reusableVBytes: ByteArray? = null
        private var lastDecodedPtsUs: Long = Long.MIN_VALUE
        private var lastDecodedW: Int = 0
        private var lastDecodedH: Int = 0
        private var lastDecodedPixels: IntArray? = null

        // Precomputed crop & rotation LUTs to eliminate per-pixel floating-point math during decode
        private var lutKey: Long = Long.MIN_VALUE
        private var lutDstW: Int = 0
        private var lutDstH: Int = 0
        private var lutSx: IntArray = IntArray(0)
        private var lutSy: IntArray = IntArray(0)

        companion object {
            fun tryOpen(
                context: Context,
                uri: Uri,
                sourceOffsetSecs: Float,
                fallbackRotationDeg: Int = 0,
                maxDim: Int = BAKE_MAX_FRAME_DIM
            ): SequentialVideoFrameExtractor? {
                if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return null
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                return try {
                    var opened = false
                    if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                        runCatching {
                            extractor.setDataSource(uri.path!!)
                            opened = true
                        }
                    }
                    if (!opened) {
                        runCatching {
                            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                                extractor.setDataSource(pfd.fileDescriptor)
                                opened = true
                            }
                        }
                    }
                    if (!opened) {
                        extractor.setDataSource(context, uri, null)
                    }
                    var videoTrack = -1
                    var videoFormat: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("video/")) {
                            videoTrack = i
                            videoFormat = fmt
                            break
                        }
                    }
                    if (videoTrack < 0 || videoFormat == null) {
                        extractor.release()
                        return null
                    }
                    val mime = videoFormat.getString(MediaFormat.KEY_MIME)!!
                    val rot = if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                        videoFormat.getInteger(MediaFormat.KEY_ROTATION)
                    } else {
                        fallbackRotationDeg
                    }
                    videoFormat.setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                    )
                    extractor.selectTrack(videoTrack)
                    val startUs = (sourceOffsetSecs.coerceAtLeast(0f) * 1_000_000L).toLong()
                    if (startUs > 0L) {
                        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    }
                    codec = MediaCodec.createDecoderByType(mime).apply {
                        configure(videoFormat, null, null, 0)
                        start()
                    }
                    SequentialVideoFrameExtractor(extractor, codec, rot, maxDim)
                } catch (t: Throwable) {
                    Log.w(TAG, "Sequential MediaCodec init unavailable (${t.message}), using MediaMetadataRetriever fallback")
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                    null
                }
            }
        }

        fun decodeFrameAt(targetUs: Long): Bitmap? {
            lastDecodedPixels?.let { prevPx ->
                if (lastDecodedPtsUs != Long.MIN_VALUE && targetUs <= lastDecodedPtsUs + 2_000L && lastDecodedW > 0 && lastDecodedH > 0) {
                    return Bitmap.createBitmap(lastDecodedW, lastDecodedH, Bitmap.Config.ARGB_8888).apply {
                        setPixels(prevPx, 0, lastDecodedW, 0, 0, lastDecodedW, lastDecodedH)
                    }
                }
            }
            if (outputDone) {
                return lastDecodedPixels?.let { prevPx ->
                    if (lastDecodedW > 0 && lastDecodedH > 0) {
                        Bitmap.createBitmap(lastDecodedW, lastDecodedH, Bitmap.Config.ARGB_8888).apply {
                            setPixels(prevPx, 0, lastDecodedW, 0, 0, lastDecodedW, lastDecodedH)
                        }
                    } else null
                }
            }

            var safetySpin = 0
            while (!outputDone && safetySpin < 4000) {
                safetySpin++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(0L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000L)
                if (outIdx >= 0) {
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val pts = bufferInfo.presentationTimeUs
                    val shouldCapture = bufferInfo.size > 0 && (pts >= targetUs - 2_000L || isEos)
                    var capturedBmp: Bitmap? = null
                    if (shouldCapture) {
                        val img = runCatching { codec.getOutputImage(outIdx) }.getOrNull()
                        if (img != null) {
                            try {
                                capturedBmp = runCatching { yuvImageToArgbBitmap(img, pts) }.getOrNull()
                            } finally {
                                runCatching { img.close() }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (isEos) outputDone = true
                    if (capturedBmp != null) return capturedBmp
                }
            }
            return null
        }

        private fun extractPlaneBytes(buf: java.nio.ByteBuffer, reusable: ByteArray?, onAlloc: (ByteArray) -> Unit): ByteArray {
            val dup = buf.duplicate()
            val len = dup.remaining().coerceAtLeast(0)
            val dst = reusable?.takeIf { it.size >= len } ?: ByteArray(len).also(onAlloc)
            if (len > 0) {
                dup.get(dst, 0, len)
            }
            return dst
        }

        private fun ensureYuvLut(cropLeft: Int, cropTop: Int, cropW: Int, cropH: Int, dstW: Int, dstH: Int, rotNorm: Int) {
            val key = ((cropLeft.toLong() and 0xFFFL) shl 48) xor
                ((cropTop.toLong() and 0xFFFL) shl 36) xor
                ((cropW.toLong() and 0xFFFL) shl 24) xor
                ((cropH.toLong() and 0xFFFL) shl 12) xor
                ((dstW.toLong() and 0xFFL) shl 4) xor
                (rotNorm.toLong() and 0xFL)
            if (lutKey == key && lutDstW == dstW && lutDstH == dstH) return

            val total = dstW * dstH
            val sxArr = IntArray(total)
            val syArr = IntArray(total)
            val invScaleX = cropW.toFloat() / (if (rotNorm == 90 || rotNorm == 270) dstH else dstW).toFloat()
            val invScaleY = cropH.toFloat() / (if (rotNorm == 90 || rotNorm == 270) dstW else dstH).toFloat()
            val maxCropX = cropW - 1
            val maxCropY = cropH - 1
            for (dy in 0 until dstH) {
                val dstRow = dy * dstW
                for (dx in 0 until dstW) {
                    val sxRaw: Int
                    val syRaw: Int
                    when (rotNorm) {
                        90 -> {
                            sxRaw = (dy * invScaleX).toInt()
                            syRaw = ((dstW - 1 - dx) * invScaleY).toInt()
                        }
                        180 -> {
                            sxRaw = ((dstW - 1 - dx) * invScaleX).toInt()
                            syRaw = ((dstH - 1 - dy) * invScaleY).toInt()
                        }
                        270 -> {
                            sxRaw = ((dstH - 1 - dy) * invScaleX).toInt()
                            syRaw = (dx * invScaleY).toInt()
                        }
                        else -> {
                            sxRaw = (dx * invScaleX).toInt()
                            syRaw = (dy * invScaleY).toInt()
                        }
                    }
                    sxArr[dstRow + dx] = cropLeft + sxRaw.coerceIn(0, maxCropX)
                    syArr[dstRow + dx] = cropTop + syRaw.coerceIn(0, maxCropY)
                }
            }
            lutSx = sxArr
            lutSy = syArr
            lutDstW = dstW
            lutDstH = dstH
            lutKey = key
        }

        private fun yuvImageToArgbBitmap(image: Image, ptsUs: Long): Bitmap? {
            val planes = image.planes
            if (planes.size < 3) return null
            val crop = image.cropRect
            val cropW = crop.width().coerceAtLeast(1)
            val cropH = crop.height().coerceAtLeast(1)
            val rotNorm = ((rotationDeg % 360) + 360) % 360
            val uprightW = if (rotNorm == 90 || rotNorm == 270) cropH else cropW
            val uprightH = if (rotNorm == 90 || rotNorm == 270) cropW else cropH

            val scale = if (max(uprightW, uprightH) > maxDim) {
                maxDim.toFloat() / max(uprightW, uprightH).toFloat()
            } else {
                1f
            }
            val dstW = (uprightW * scale).roundToInt().coerceAtLeast(2)
            val dstH = (uprightH * scale).roundToInt().coerceAtLeast(2)
            val totalPx = dstW * dstH
            val argb = reusableArgb?.takeIf { it.size == totalPx } ?: IntArray(totalPx).also { reusableArgb = it }

            val yArr = extractPlaneBytes(planes[0].buffer, reusableYBytes) { reusableYBytes = it }
            val uArr = extractPlaneBytes(planes[1].buffer, reusableUBytes) { reusableUBytes = it }
            val vArr = extractPlaneBytes(planes[2].buffer, reusableVBytes) { reusableVBytes = it }
            val yLen = planes[0].buffer.remaining()
            val uLen = planes[1].buffer.remaining()
            val vLen = planes[2].buffer.remaining()
            val yRowStride = planes[0].rowStride
            val yPixStride = planes[0].pixelStride
            val uRowStride = planes[1].rowStride
            val uPixStride = planes[1].pixelStride
            val vRowStride = planes[2].rowStride
            val vPixStride = planes[2].pixelStride
            if (yLen <= 0 || uLen <= 0 || vLen <= 0) return null

            ensureYuvLut(crop.left, crop.top, cropW, cropH, dstW, dstH, rotNorm)
            val sxArr = lutSx
            val syArr = lutSy

            val maxSx = crop.right - 1
            val maxSy = crop.bottom - 1
            val maxUvX = maxSx ushr 1
            val maxUvY = maxSy ushr 1
            val maxYIdx = maxSy * yRowStride + maxSx * yPixStride
            val maxUIdx = maxUvY * uRowStride + maxUvX * uPixStride
            val maxVIdx = maxUvY * vRowStride + maxUvX * vPixStride
            val safeBounds = crop.left >= 0 && crop.top >= 0 &&
                maxYIdx < yLen && maxUIdx < uLen && maxVIdx < vLen

            if (safeBounds) {
                for (idx in 0 until totalPx) {
                    val sx = sxArr[idx]
                    val sy = syArr[idx]
                    val uvX = sx ushr 1
                    val uvY = sy ushr 1
                    val yVal = (yArr[sy * yRowStride + sx * yPixStride].toInt() and 0xFF) - 16
                    val uVal = (uArr[uvY * uRowStride + uvX * uPixStride].toInt() and 0xFF) - 128
                    val vVal = (vArr[uvY * vRowStride + uvX * vPixStride].toInt() and 0xFF) - 128

                    val c = if (yVal < 0) 0 else 298 * yVal
                    val r = ((c + 409 * vVal + 128) shr 8).coerceIn(0, 255)
                    val g = ((c - 100 * uVal - 208 * vVal + 128) shr 8).coerceIn(0, 255)
                    val b = ((c + 516 * uVal + 128) shr 8).coerceIn(0, 255)
                    argb[idx] = -0x1000000 or (r shl 16) or (g shl 8) or b
                }
            } else {
                for (idx in 0 until totalPx) {
                    val sx = sxArr[idx]
                    val sy = syArr[idx]
                    val yIdx = (sy * yRowStride + sx * yPixStride).coerceIn(0, yLen - 1)
                    val uvX = sx ushr 1
                    val uvY = sy ushr 1
                    val uIdx = (uvY * uRowStride + uvX * uPixStride).coerceIn(0, uLen - 1)
                    val vIdx = (uvY * vRowStride + uvX * vPixStride).coerceIn(0, vLen - 1)
                    val yVal = (yArr[yIdx].toInt() and 0xFF) - 16
                    val uVal = (uArr[uIdx].toInt() and 0xFF) - 128
                    val vVal = (vArr[vIdx].toInt() and 0xFF) - 128

                    val c = if (yVal < 0) 0 else 298 * yVal
                    val r = ((c + 409 * vVal + 128) shr 8).coerceIn(0, 255)
                    val g = ((c - 100 * uVal - 208 * vVal + 128) shr 8).coerceIn(0, 255)
                    val b = ((c + 516 * uVal + 128) shr 8).coerceIn(0, 255)
                    argb[idx] = -0x1000000 or (r shl 16) or (g shl 8) or b
                }
            }

            lastDecodedPtsUs = ptsUs
            lastDecodedW = dstW
            lastDecodedH = dstH
            val outBmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888).apply {
                setPixels(argb, 0, dstW, 0, 0, dstW, dstH)
            }
            val swapPrev = lastDecodedPixels
            lastDecodedPixels = argb
            reusableArgb = swapPrev?.takeIf { it.size == totalPx }
            return outBmp
        }

        override fun close() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
            reusableArgb = null
            reusableYBytes = null
            reusableUBytes = null
            reusableVBytes = null
            lastDecodedPixels = null
            lutSx = IntArray(0)
            lutSy = IntArray(0)
        }
    }

    private data class DecodedPipelineFrame(
        val frameIdx: Int,
        val relTimeSecs: Float,
        val rawBitmap: Bitmap?,
        val decodeMs: Float,
        val skippedExisting: Boolean
    )

    private data class EncodedPipelineFrame(
        val frameIdx: Int,
        val cutBitmap: Bitmap,
        val frameWorkStartNs: Long,
        val frameDecodeMs: Float,
        val timing: Sam2FrameTiming?
    )

    /**
     * Bounded 3-stage coroutine pipeline (`Decode Producer -> Sequential EfficientTAM-Ti 512 + SAMURAI Tracker -> Disk Writer`):
     * overlaps frame decoding and PNG/WebP encoding with neural inference while capping buffered
     * frames in memory via `Channel(capacity = 2)` regardless of clip length (e.g. 600 frames @ 60 FPS).
     */
    suspend fun bakeVideoCutoutFrames(
        context: Context,
        clipId: String,
        uri: Uri,
        sourceOffsetSecs: Float,
        clipDurationSecs: Float,
        speedMultiplier: Float,
        targetMode: String,
        actionMode: String,
        anchorX: Float,
        anchorY: Float,
        feather: Float,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        signature: String,
        videoProps: ChromaKeyFrameBaker.VideoBakeProperties = ChromaKeyFrameBaker.resolveVideoProperties(context, uri, clipDurationSecs),
        isSessionValid: () -> Boolean,
        onProgress: (processedFrames: Int, totalFrames: Int, percent: Float) -> Unit
    ): BakeResult = withContext(Dispatchers.Default) {
        val fps = videoProps.fps.coerceIn(1f, 120f)
        val totalFrames = ChromaKeyFrameBaker.estimateTotalFrames(clipDurationSecs, speedMultiplier, fps)
        val outDir = signatureDir(context, clipId, signature)
        val doneMarker = File(outDir, "_done.ok")

        if (doneMarker.exists() && resolveExistingFrameFile(outDir, 0) != null) {
            Log.d("CutoutExecution", "video_bake_cache_hit clip=$clipId sig=$signature frames=$totalFrames")
            onProgress(totalFrames, totalFrames, 100f)
            return@withContext BakeResult(
                success = true,
                signature = signature,
                totalFrames = totalFrames,
                bakedFrames = totalFrames,
                fps = fps
            )
        }
        Log.d(
            "CutoutExecution",
            "video_bake_start clip=$clipId frames=$totalFrames fps=$fps target=$targetMode action=$actionMode sig=$signature"
        )

        if (Sam2OnnxEngine.testBackendFactory == null) {
            val verified = withContext(Dispatchers.IO) { Sam2ModelManager.areAllModelsVerified(context) }
            if (!verified) {
                val installState = Sam2ModelManager.ensureModelsInstalled(context)
                if (installState is Sam2ModelManager.InstallState.Failed) {
                    return@withContext BakeResult(
                        success = false,
                        signature = signature,
                        totalFrames = totalFrames,
                        bakedFrames = 0,
                        fps = fps,
                        errorMessage = installState.message
                    )
                }
            }
        }

        pruneOldClipSignatures(context, clipId, signature)
        if (!outDir.exists()) outDir.mkdirs()

        val bakeStartNs = System.nanoTime()
        var retriever: MediaMetadataRetriever? = null
        var seqExtractor: SequentialVideoFrameExtractor? = null
        var cutoutSession: MediaPipeCutoutEngine.CutoutSession? = null
        var frameDecoderMode = "MediaCodec_Sequential"

        fun ensureRetrieverOpened(): MediaMetadataRetriever? {
            retriever?.let { return it }
            val r = MediaMetadataRetriever()
            var opened = false
            if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                runCatching {
                    r.setDataSource(uri.path)
                    opened = true
                }
            }
            if (!opened) {
                runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        r.setDataSource(pfd.fileDescriptor)
                        opened = true
                    }
                }
            }
            if (!opened) {
                runCatching {
                    r.setDataSource(context, uri)
                    opened = true
                }
            }
            return if (opened) {
                retriever = r
                r
            } else {
                runCatching { r.release() }
                null
            }
        }

        val decodeChannel = kotlinx.coroutines.channels.Channel<DecodedPipelineFrame>(capacity = 2)
        val writeChannel = kotlinx.coroutines.channels.Channel<EncodedPipelineFrame>(capacity = 2)

        try {
            cutoutSession = MediaPipeCutoutEngine.prepareSessionForVideoBake(context, targetMode)

            seqExtractor = SequentialVideoFrameExtractor.tryOpen(
                context = context,
                uri = uri,
                sourceOffsetSecs = sourceOffsetSecs,
                fallbackRotationDeg = videoProps.rotation,
                maxDim = BAKE_MAX_FRAME_DIM
            )
            if (seqExtractor == null) {
                frameDecoderMode = "MediaMetadataRetriever_Fallback"
                if (ensureRetrieverOpened() == null) {
                    return@withContext BakeResult(
                        success = false,
                        signature = signature,
                        totalFrames = totalFrames,
                        bakedFrames = 0,
                        fps = fps,
                        errorMessage = "Unable to open video source"
                    )
                }
            }

            val useWebp = useFastWebpEncoding()
            val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            val frameTotalMsList = java.util.Collections.synchronizedList(ArrayList<Float>(totalFrames))
            var bakedCount = 0
            var skippedExistingCount = 0
            var sumEncoderMs = 0f
            var sumDecoderMs = 0f
            var sumMemAttnMs = 0f
            var sumMemEncMs = 0f
            var sumRefineMs = 0f
            var sumFrameDecodeMs = 0f
            var sumDiskWriteMs = 0f
            var peakJavaMb = 0f
            var peakNativeMb = 0f
            var observedAccelStatus = "CPU"

            val cancelledFlag = java.util.concurrent.atomic.AtomicBoolean(false)

            coroutineScope {
                // Stage 1: Sequential Video Decode Producer (bounded by decodeChannel capacity=2)
                val decodeJob = launch(Dispatchers.IO) {
                    try {
                        for (frameIdx in 0 until totalFrames) {
                            coroutineContext.ensureActive()
                            if (!isSessionValid()) {
                                cancelledFlag.set(true)
                                break
                            }
                            if (resolveExistingFrameFile(outDir, frameIdx) != null) {
                                decodeChannel.send(
                                    DecodedPipelineFrame(
                                        frameIdx = frameIdx,
                                        relTimeSecs = (frameIdx.toDouble() / fps.toDouble()).toFloat(),
                                        rawBitmap = null,
                                        decodeMs = 0f,
                                        skippedExisting = true
                                    )
                                )
                                continue
                            }

                            val relTimeDouble = frameIdx.toDouble() / fps.toDouble()
                            val relTimeSecs = relTimeDouble.toFloat()
                            val sourceTimeDouble = (sourceOffsetSecs.toDouble() + relTimeDouble).coerceAtLeast(0.0)
                            val timestampUs = (sourceTimeDouble * 1_000_000.0).toLong()

                            val td0 = System.nanoTime()
                            var rawFrame = runCatching { seqExtractor?.decodeFrameAt(timestampUs) }.getOrNull()
                            if (rawFrame == null) {
                                if (seqExtractor != null) {
                                    Log.w(
                                        "CutoutExecution",
                                        "video_decoder_fallback clip=$clipId frame=$frameIdx switching_to=MediaMetadataRetriever_Fallback"
                                    )
                                    runCatching { seqExtractor?.close() }
                                    seqExtractor = null
                                    frameDecoderMode = "MediaMetadataRetriever_Fallback"
                                }
                                val ret = ensureRetrieverOpened()
                                if (ret != null) {
                                    rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
                                        maxOf(videoProps.width, videoProps.height) > BAKE_MAX_FRAME_DIM
                                    ) {
                                        ret.getScaledFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST, BAKE_MAX_FRAME_DIM, BAKE_MAX_FRAME_DIM)
                                            ?: ret.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                            ?: ret.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    } else {
                                        ret.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                            ?: ret.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    }
                                }
                            }
                            val decodeMs = (System.nanoTime() - td0) / 1_000_000f
                            decodeChannel.send(
                                DecodedPipelineFrame(
                                    frameIdx = frameIdx,
                                    relTimeSecs = relTimeSecs,
                                    rawBitmap = rawFrame,
                                    decodeMs = decodeMs,
                                    skippedExisting = false
                                )
                            )
                        }
                    } finally {
                        decodeChannel.close()
                    }
                }

                // Stage 3: Async Disk Compression Writer (overlaps WebP/PNG I/O with Stage 2 neural inference)
                val writerJob = launch(Dispatchers.IO) {
                    for (item in writeChannel) {
                        val cutBmp = item.cutBitmap
                        val frameIdx = item.frameIdx
                        var storedInCache = false
                        try {
                            coroutineContext.ensureActive()
                            if (!isSessionValid()) {
                                cancelledFlag.set(true)
                                continue
                            }
                            val tw0 = System.nanoTime()
                            val outFile = if (useWebp) webpFrameFile(outDir, frameIdx) else frameFile(outDir, frameIdx)
                            val tmpFile = File(outDir, "${outFile.name}.tmp")
                            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { bos ->
                                if (useWebp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    cutBmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, bos)
                                } else {
                                    cutBmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                                }
                                bos.flush()
                            }
                            if (outFile.exists()) outFile.delete()
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                            val diskWriteMs = (System.nanoTime() - tw0) / 1_000_000f

                            if (frameIdx == 0 || frameIdx % 6 == 0 || frameIdx == totalFrames - 1) {
                                memoryFrameCache.put(memoryKey(clipId, signature, frameIdx), cutBmp)
                                storedInCache = true
                            } else if (!isRobolectric && !cutBmp.isRecycled) {
                                cutBmp.recycle()
                            }

                            val frameTotalMs = (System.nanoTime() - item.frameWorkStartNs) / 1_000_000f
                            frameTotalMsList.add(frameTotalMs)
                            sumFrameDecodeMs += item.frameDecodeMs
                            sumDiskWriteMs += diskWriteMs
                            item.timing?.let { t ->
                                sumEncoderMs += t.encoderMs
                                sumDecoderMs += t.decoderMs
                                sumMemAttnMs += t.memoryAttentionMs
                                sumMemEncMs += t.memoryEncoderMs
                                sumRefineMs += t.refinementMs
                                observedAccelStatus = t.acceleratorStatus
                            }

                            val rt = Runtime.getRuntime()
                            val javaMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
                            val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024f * 1024f)
                            if (javaMb > peakJavaMb) peakJavaMb = javaMb
                            if (nativeMb > peakNativeMb) peakNativeMb = nativeMb

                            bakedCount++
                            val pct = ((frameIdx + 1).toFloat() / totalFrames.toFloat()) * 100f
                            onProgress(frameIdx + 1, totalFrames, pct)
                        } finally {
                            if ((cancelledFlag.get() || !isSessionValid()) && !storedInCache && !isRobolectric && !cutBmp.isRecycled) {
                                cutBmp.recycle()
                            }
                        }
                    }
                }

                // Stage 2: Strictly Sequential Temporal Tracking + RGBA Cutout Generation
                try {
                    var currentAnchorX = anchorX.coerceIn(0.01f, 0.99f)
                    var currentAnchorY = anchorY.coerceIn(0.01f, 0.99f)

                    for (decoded in decodeChannel) {
                        coroutineContext.ensureActive()
                        if (!isSessionValid() || cancelledFlag.get()) {
                            cancelledFlag.set(true)
                            decoded.rawBitmap?.let { if (!isRobolectric && !it.isRecycled) it.recycle() }
                            decodeJob.cancel()
                            break
                        }
                        if (decoded.skippedExisting) {
                            skippedExistingCount++
                            val pct = ((decoded.frameIdx + 1).toFloat() / totalFrames.toFloat()) * 100f
                            onProgress(decoded.frameIdx + 1, totalFrames, pct)
                            continue
                        }

                        val rawFrame = decoded.rawBitmap
                        if (rawFrame != null && !rawFrame.isRecycled) {
                            val workStartNs = System.nanoTime()
                            val maskRes = MediaPipeCutoutEngine.segmentFrameMask(
                                context = context,
                                sourceBitmap = rawFrame,
                                targetMode = targetMode,
                                anchorX = currentAnchorX,
                                anchorY = currentAnchorY,
                                featherRadius = feather,
                                objectAdjust = objectAdjust,
                                customPoints = customPoints,
                                existingSession = cutoutSession,
                                frameIndex = decoded.frameIdx,
                                frameTimeSecs = decoded.relTimeSecs
                            )
                            val cutBmp = MediaPipeCutoutEngine.applyMaskToBitmap(
                                sourceBitmap = rawFrame,
                                maskResult = maskRes,
                                actionMode = actionMode
                            )
                            if (decoded.frameIdx == 0) {
                                val alphaStats = verifyRgbaTransparency(cutBmp)
                                Log.d(
                                    "CutoutExecution",
                                    "video_rgba_verify clip=$clipId frame=0 res=${cutBmp.width}x${cutBmp.height} argb8888=${alphaStats.isArgb8888} transparent=${alphaStats.transparentPixels} opaque=${alphaStats.opaquePixels} coverage=${maskRes.coverageFraction}"
                                )
                            }
                            val (nextAx, nextAy) = MediaPipeCutoutEngine.propagateNextFrameAnchor(
                                prevAnchorX = currentAnchorX,
                                prevAnchorY = currentAnchorY,
                                frameMask = maskRes,
                                targetMode = targetMode
                            )
                            currentAnchorX = nextAx
                            currentAnchorY = nextAy

                            if (!isRobolectric && !rawFrame.isRecycled) {
                                rawFrame.recycle()
                            }

                            writeChannel.send(
                                EncodedPipelineFrame(
                                    frameIdx = decoded.frameIdx,
                                    cutBitmap = cutBmp,
                                    frameWorkStartNs = workStartNs,
                                    frameDecodeMs = decoded.decodeMs,
                                    timing = maskRes.timing
                                )
                            )
                        } else {
                            val pct = ((decoded.frameIdx + 1).toFloat() / totalFrames.toFloat()) * 100f
                            onProgress(decoded.frameIdx + 1, totalFrames, pct)
                        }
                    }
                } catch (t: Throwable) {
                    cancelledFlag.set(true)
                    decodeJob.cancel()
                    decodeChannel.cancel()
                    throw t
                } finally {
                    writeChannel.close()
                    if (cancelledFlag.get()) {
                        decodeJob.cancel()
                        decodeChannel.cancel()
                    }
                }

                decodeJob.join()
                writerJob.join()
            }

            if (cancelledFlag.get() || !isSessionValid()) {
                return@withContext BakeResult(
                    success = false,
                    signature = signature,
                    totalFrames = totalFrames,
                    bakedFrames = bakedCount + skippedExistingCount,
                    fps = fps,
                    errorMessage = "Cancelled"
                )
            }

            val totalDoneFrames = bakedCount + skippedExistingCount
            if (totalDoneFrames > 0 && isSessionValid()) {
                val n = frameTotalMsList.size.coerceAtLeast(1).toFloat()
                val sortedMs = frameTotalMsList.sorted()
                val avgFrameMs = if (frameTotalMsList.isNotEmpty()) frameTotalMsList.sum() / n else 0f
                val medianFrameMs = if (sortedMs.isNotEmpty()) sortedMs[sortedMs.size / 2] else 0f
                val worstFrameMs = sortedMs.lastOrNull() ?: 0f
                val stats = CutoutBenchmarkStats(
                    totalFrames = totalFrames,
                    bakedFrames = totalDoneFrames,
                    avgFrameMs = avgFrameMs,
                    medianFrameMs = medianFrameMs,
                    worstFrameMs = worstFrameMs,
                    avgEncoderMs = sumEncoderMs / n,
                    avgDecoderMs = sumDecoderMs / n,
                    avgMemoryAttentionMs = sumMemAttnMs / n,
                    avgMemoryEncoderMs = sumMemEncMs / n,
                    avgRefinementMs = sumRefineMs / n,
                    avgFrameDecodeMs = sumFrameDecodeMs / n,
                    avgDiskWriteMs = sumDiskWriteMs / n,
                    totalBakeDurationMs = (System.nanoTime() - bakeStartNs) / 1_000_000L,
                    projected240FramesSec = (avgFrameMs * 240f) / 1000f,
                    peakJavaHeapMb = peakJavaMb,
                    peakNativeHeapMb = peakNativeMb,
                    acceleratorStatus = observedAccelStatus,
                    frameDecoderMode = frameDecoderMode
                )
                Log.i(
                    BENCHMARK_TAG,
                    "frames=$totalDoneFrames/$totalFrames decoder=${stats.frameDecoderMode} accel=${stats.acceleratorStatus} " +
                        "avg=${"%.1f".format(stats.avgFrameMs)}ms median=${"%.1f".format(stats.medianFrameMs)}ms worst=${"%.1f".format(stats.worstFrameMs)}ms " +
                        "[enc=${"%.1f".format(stats.avgEncoderMs)} dec=${"%.1f".format(stats.avgDecoderMs)} memAttn=${"%.1f".format(stats.avgMemoryAttentionMs)} " +
                        "memEnc=${"%.1f".format(stats.avgMemoryEncoderMs)} refine=${"%.1f".format(stats.avgRefinementMs)} vidDec=${"%.1f".format(stats.avgFrameDecodeMs)} " +
                        "io=${"%.1f".format(stats.avgDiskWriteMs)}] proj240=${"%.1f".format(stats.projected240FramesSec)}s " +
                        "ramJava=${"%.1f".format(stats.peakJavaHeapMb)}MB ramNative=${"%.1f".format(stats.peakNativeHeapMb)}MB"
                )
                doneMarker.writeText("frames=$totalDoneFrames/$totalFrames;fps=$fps")
                Log.d("CutoutExecution", "video_bake_complete clip=$clipId baked=$totalDoneFrames/$totalFrames sig=$signature")
                BakeResult(
                    success = true,
                    signature = signature,
                    totalFrames = totalFrames,
                    bakedFrames = totalDoneFrames,
                    fps = fps,
                    benchmarkStats = stats
                )
            } else {
                BakeResult(
                    success = false,
                    signature = signature,
                    totalFrames = totalFrames,
                    bakedFrames = totalDoneFrames,
                    fps = fps,
                    errorMessage = if (isSessionValid()) "No video frames could be decoded" else "Cancelled"
                )
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Cutout frame baking error: ${t.message}", t)
            BakeResult(
                success = false,
                signature = signature,
                totalFrames = totalFrames,
                bakedFrames = 0,
                fps = fps,
                errorMessage = t.message ?: "Cutout bake failed"
            )
        } finally {
            decodeChannel.close()
            writeChannel.close()
            runCatching { MediaPipeCutoutEngine.returnSessionAfterBake(context, cutoutSession, targetMode) }
            runCatching { seqExtractor?.close() }
            runCatching { retriever?.release() }
        }
    }
}
