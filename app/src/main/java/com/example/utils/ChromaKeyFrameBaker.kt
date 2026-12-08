package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Full-FPS, full-resolution frame-by-frame Chroma Key video baker backed by
 * an app-cache PNG directory per (clipId, chromaSignature) and a bounded
 * RAM LruCache window to keep Android memory usage flat without OOM.
 */
object ChromaKeyFrameBaker {

    private const val TAG = "ChromaKeyFrameBaker"
    private const val ROOT_CACHE_DIR = "chroma_frames"
    private const val MEMORY_CACHE_MAX_FRAMES = 16

    data class VideoBakeProperties(
        val fps: Float,
        val durationSecs: Float,
        val width: Int,
        val height: Int,
        val rotation: Int = 0
    )

    data class BakeResult(
        val success: Boolean,
        val signature: String,
        val totalFrames: Int,
        val bakedFrames: Int,
        val fps: Float,
        val errorMessage: String? = null
    )

    private val memoryFrameCache = object : LruCache<String, Bitmap>(MEMORY_CACHE_MAX_FRAMES) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) {
            // Do not aggressively recycle bitmaps while Compose ImageBitmap wrappers may still reference them.
        }
    }

    private val nativeFpsCache = java.util.concurrent.ConcurrentHashMap<String, Float>()

    fun buildChromaSignature(
        clipId: String,
        uriString: String,
        sourceOffsetSecs: Float,
        durationSecs: Float,
        speedMultiplier: Float,
        keyColorArgb: Int,
        thresholdPercent: Float,
        featherPercent: Float,
        spillPercent: Float
    ): String {
        val raw = buildString {
            append(clipId).append('|')
            append(uriString).append('|')
            append((sourceOffsetSecs * 100f).roundToInt()).append('|')
            append((durationSecs * 100f).roundToInt()).append('|')
            append((speedMultiplier * 100f).roundToInt()).append('|')
            append(keyColorArgb).append('|')
            append(thresholdPercent.roundToInt()).append('|')
            append(featherPercent.roundToInt()).append('|')
            append(spillPercent.roundToInt())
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

    private fun memoryKey(clipId: String, signature: String, frameIndex: Int): String =
        "$clipId|$signature|$frameIndex"

    fun getCachedNativeFps(uri: Uri?): Float =
        uri?.let { nativeFpsCache[it.toString()] } ?: 30f

    fun timeToFrameIndex(localSourceTimeSecs: Float, fps: Float): Int {
        val safeFps = fps.coerceIn(1f, 120f)
        return (localSourceTimeSecs.coerceAtLeast(0f) * safeFps).roundToInt().coerceAtLeast(0)
    }

    fun getBakedFrameFromMemory(
        clipId: String,
        signature: String,
        localSourceTimeSecs: Float,
        sourceOffsetSecs: Float,
        fps: Float
    ): Bitmap? {
        val relTime = (localSourceTimeSecs - sourceOffsetSecs).coerceAtLeast(0f)
        val idx = timeToFrameIndex(relTime, fps)
        memoryFrameCache.get(memoryKey(clipId, signature, idx))?.takeIf { !it.isRecycled }?.let { return it }
        if (idx > 0) {
            memoryFrameCache.get(memoryKey(clipId, signature, idx - 1))?.takeIf { !it.isRecycled }?.let { return it }
        }
        return null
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
                val file = frameFile(dir, cand)
                if (file.exists() && file.length() > 0L) {
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val bmp = try {
                        BitmapFactory.decodeFile(file.absolutePath, opts)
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
        val file = frameFile(dir, idx).takeIf { it.exists() && it.length() > 0L }
            ?: frameFile(dir, (idx - 1).coerceAtLeast(0)).takeIf { it.exists() && it.length() > 0L }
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

    fun hasBakedManifest(
        context: Context,
        clipId: String,
        signature: String
    ): Boolean {
        val marker = File(signatureDir(context, clipId, signature), "_done.ok")
        return marker.exists()
    }

    internal fun measureSampleFpsFromExtractor(extractor: MediaExtractor, trackIdx: Int): Float {
        return try {
            extractor.selectTrack(trackIdx)
            val ptsList = ArrayList<Long>(32)
            while (ptsList.size < 32) {
                val t = extractor.sampleTime
                if (t < 0L) break
                ptsList.add(t)
                if (!extractor.advance()) break
            }
            if (ptsList.size < 2) return 0f
            ptsList.sort()
            val deltas = ArrayList<Long>(ptsList.size - 1)
            for (i in 1 until ptsList.size) {
                val d = ptsList[i] - ptsList[i - 1]
                if (d in 4_000L..250_000L) {
                    deltas.add(d)
                }
            }
            if (deltas.isEmpty()) return 0f
            deltas.sort()
            val medianUs = deltas[deltas.size / 2]
            if (medianUs > 0L) (1_000_000.0 / medianUs.toDouble()).toFloat().coerceIn(5f, 120f) else 0f
        } catch (_: Throwable) {
            0f
        }
    }

    fun resolveVideoProperties(context: Context, uri: Uri, fallbackDurationSecs: Float = 5f): VideoBakeProperties {
        var fps = 0f
        var durationSecs = fallbackDurationSecs.coerceAtLeast(0.1f)
        var width = 1080
        var height = 1920
        var rotation = 0

        val extractor = MediaExtractor()
        try {
            var setOk = false
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    extractor.setDataSource(pfd.fileDescriptor)
                    setOk = true
                }
            } catch (_: Exception) {}
            if (!setOk) {
                try {
                    extractor.setDataSource(context, uri, null)
                } catch (_: Exception) {}
            }
            var videoTrackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrackIdx = i
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        val f = try {
                            fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                        } catch (_: Exception) {
                            try { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { 0f }
                        }
                        if (f > 1f) fps = f
                    }
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        val d = fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000f
                        if (d > 0.05f) durationSecs = d
                    }
                    if (fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                        width = fmt.getInteger(MediaFormat.KEY_WIDTH).coerceAtLeast(2)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        height = fmt.getInteger(MediaFormat.KEY_HEIGHT).coerceAtLeast(2)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotation = fmt.getInteger(MediaFormat.KEY_ROTATION)
                    }
                    break
                }
            }
            if (fps <= 1f && videoTrackIdx >= 0) {
                fps = measureSampleFpsFromExtractor(extractor, videoTrackIdx)
            }
        } catch (_: Exception) {
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }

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
            val metaDurMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (metaDurMs != null && metaDurMs > 50L) {
                durationSecs = (metaDurMs / 1000f).coerceAtLeast(0.1f)
            }
            if (fps <= 1f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            }
            if (fps <= 1f) {
                val frameCountMeta = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                } else null
                if (frameCountMeta != null && frameCountMeta > 1 && durationSecs > 0.05f) {
                    fps = (frameCountMeta.toFloat() / durationSecs).coerceIn(10f, 120f)
                }
            }
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            if (w != null && w > 0) width = w
            if (h != null && h > 0) height = h
            if (rotMeta != null) rotation = rotMeta
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val finalFps = if (fps in 5f..120f) fps else 30f
        nativeFpsCache[uri.toString()] = finalFps
        return VideoBakeProperties(
            fps = finalFps,
            durationSecs = durationSecs,
            width = width,
            height = height,
            rotation = rotation
        )
    }

    fun estimateTotalFrames(durationSecs: Float, speedMultiplier: Float, fps: Float): Int {
        val span = (durationSecs.toDouble() * speedMultiplier.coerceIn(0.1f, 8f).toDouble()).coerceAtLeast(0.05)
        val exact = span * fps.coerceIn(1f, 120f).toDouble()
        return maxOf(1, ceil(exact - 1e-2).roundToInt())
    }

    fun clearMemoryCacheForClip(clipId: String) {
        val prefix = "$clipId|"
        memoryFrameCache.snapshot().keys.filter { it.startsWith(prefix) }.forEach {
            memoryFrameCache.remove(it)
        }
    }

    fun clearCacheForClip(context: Context?, clipId: String) {
        clearMemoryCacheForClip(clipId)
        if (context == null) return
        try {
            clipRootDir(context, clipId).deleteRecursively()
        } catch (_: Exception) {}
    }

    fun clearCacheForSignature(context: Context?, clipId: String, signature: String) {
        val prefix = "$clipId|$signature|"
        memoryFrameCache.snapshot().keys.filter { it.startsWith(prefix) }.forEach {
            memoryFrameCache.remove(it)
        }
        if (context == null) return
        try {
            signatureDir(context, clipId, signature).deleteRecursively()
        } catch (_: Exception) {}
    }

    private fun pruneStaleSignaturesForClip(context: Context, clipId: String, activeSignature: String) {
        try {
            val root = clipRootDir(context, clipId)
            val safeActive = sanitizeSegment(activeSignature)
            root.listFiles()?.forEach { child ->
                if (child.name != safeActive) {
                    child.deleteRecursively()
                }
            }
            val activePrefix = "$clipId|$activeSignature|"
            memoryFrameCache.snapshot().keys.filter {
                it.startsWith("$clipId|") && !it.startsWith(activePrefix)
            }.forEach {
                memoryFrameCache.remove(it)
            }
        } catch (_: Exception) {}
    }

    fun clearAllCache(context: Context?) {
        memoryFrameCache.evictAll()
        if (context == null) return
        try {
            File(context.cacheDir, ROOT_CACHE_DIR).deleteRecursively()
        } catch (_: Exception) {}
    }

    suspend fun bakeVideoChromaFrames(
        context: Context,
        clipId: String,
        uri: Uri,
        sourceOffsetSecs: Float,
        clipDurationSecs: Float,
        speedMultiplier: Float,
        keyColorArgb: Int,
        thresholdPercent: Float,
        featherPercent: Float,
        spillPercent: Float,
        signature: String,
        videoProps: VideoBakeProperties,
        isSessionValid: () -> Boolean,
        onProgress: (processedFrames: Int, totalFrames: Int, progressPercent: Float) -> Unit
    ): BakeResult {
        val fps = videoProps.fps.coerceIn(5f, 120f)
        val totalFrames = estimateTotalFrames(clipDurationSecs, speedMultiplier, fps)
        val outDir = signatureDir(context, clipId, signature)
        val doneMarker = File(outDir, "_done.ok")

        if (doneMarker.exists()) {
            onProgress(totalFrames, totalFrames, 100f)
            return BakeResult(
                success = true,
                signature = signature,
                totalFrames = totalFrames,
                bakedFrames = totalFrames,
                fps = fps
            )
        }

        withContext(Dispatchers.IO) {
            pruneStaleSignaturesForClip(context, clipId, signature)
            outDir.mkdirs()
        }

        val retriever = MediaMetadataRetriever()
        return try {
            val opened = withContext(Dispatchers.IO) {
                var ok = false
                if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                    try {
                        retriever.setDataSource(uri.path)
                        ok = true
                    } catch (_: Exception) {}
                }
                if (!ok) {
                    try {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            retriever.setDataSource(pfd.fileDescriptor)
                            ok = true
                        }
                    } catch (_: Exception) {}
                }
                if (!ok) {
                    try {
                        retriever.setDataSource(context, uri)
                        ok = true
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to open MediaMetadataRetriever for $uri: ${e.message}")
                    }
                }
                ok
            }
            if (!opened) {
                return BakeResult(
                    success = false,
                    signature = signature,
                    totalFrames = totalFrames,
                    bakedFrames = 0,
                    fps = fps,
                    errorMessage = "Video decoder unavailable for chroma baking"
                )
            }

            val startFrameIndex = (sourceOffsetSecs.coerceAtLeast(0f) * fps).roundToInt().coerceAtLeast(0)
            var processed = 0
            val batchSize = 12
            val canUseBatchApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

            var idx = 0
            while (idx < totalFrames) {
                coroutineContext.ensureActive()
                if (!isSessionValid()) {
                    return BakeResult(false, signature, totalFrames, processed, fps, "Cancelled")
                }

                val currentBatchCount = minOf(batchSize, totalFrames - idx)
                val batchRawFrames: List<Bitmap?> = withContext(Dispatchers.IO) {
                    if (canUseBatchApi) {
                        val batch = try {
                            retriever.getFramesAtIndex(startFrameIndex + idx, currentBatchCount)
                        } catch (_: Throwable) {
                            null
                        }
                        if (batch != null && batch.size == currentBatchCount) {
                            batch
                        } else {
                            batch?.forEach { if (!it.isRecycled) it.recycle() }
                            (0 until currentBatchCount).map { offset ->
                                val frameNum = idx + offset
                                val tUs = ((sourceOffsetSecs.coerceAtLeast(0f) + frameNum.toFloat() / fps) * 1_000_000f).toLong()
                                retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                    ?: retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }
                        }
                    } else {
                        (0 until currentBatchCount).map { offset ->
                            val frameNum = idx + offset
                            val tUs = ((sourceOffsetSecs.coerceAtLeast(0f) + frameNum.toFloat() / fps) * 1_000_000f).toLong()
                            retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        }
                    }
                }

                for (offset in 0 until currentBatchCount) {
                    coroutineContext.ensureActive()
                    if (!isSessionValid()) {
                        batchRawFrames.drop(offset).forEach { bmp ->
                            if (bmp != null && !bmp.isRecycled) bmp.recycle()
                        }
                        return BakeResult(false, signature, totalFrames, processed, fps, "Cancelled")
                    }

                    val frameIdx = idx + offset
                    val targetFile = frameFile(outDir, frameIdx)
                    val rawBmp = batchRawFrames.getOrNull(offset)

                    if (rawBmp != null && !rawBmp.isRecycled) {
                        val bakedBmp = withContext(Dispatchers.Default) {
                            CutoutSegmentationHelper.applyChromaKeyToBitmapSync(
                                sourceBitmap = rawBmp,
                                keyColorInt = keyColorArgb,
                                thresholdPercent = thresholdPercent,
                                featherPercent = featherPercent,
                                spillSuppressionPercent = spillPercent
                            )
                        }
                        if (rawBmp !== bakedBmp && !rawBmp.isRecycled) {
                            rawBmp.recycle()
                        }
                        withContext(Dispatchers.IO) {
                            FileOutputStream(targetFile).use { fos ->
                                bakedBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                            }
                        }
                        memoryFrameCache.put(memoryKey(clipId, signature, frameIdx), bakedBmp)
                    }

                    processed++
                    val pct = ((processed.toFloat() / totalFrames.toFloat()) * 100f).coerceIn(0f, 100f)
                    onProgress(processed, totalFrames, pct)
                }

                idx += currentBatchCount
            }

            if (isSessionValid()) {
                withContext(Dispatchers.IO) {
                    doneMarker.writeText("$processed/$totalFrames@${fps}")
                }
                BakeResult(
                    success = true,
                    signature = signature,
                    totalFrames = totalFrames,
                    bakedFrames = processed,
                    fps = fps
                )
            } else {
                BakeResult(false, signature, totalFrames, processed, fps, "Cancelled")
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Chroma frame baking failed: ${t.message}", t)
            BakeResult(
                success = false,
                signature = signature,
                totalFrames = totalFrames,
                bakedFrames = 0,
                fps = fps,
                errorMessage = t.message ?: "Chroma bake failed"
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}
