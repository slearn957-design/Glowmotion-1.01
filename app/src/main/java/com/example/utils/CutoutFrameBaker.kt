package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.LruCache
import com.example.ui.screens.CutoutPromptPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-FPS frame-by-frame AI Cutout video baker backed by an app-cache WebP/PNG directory per
 * (clipId, cutoutSignature) and a max-heap-scaled RAM LruCache window.
 */
object CutoutFrameBaker {

    private const val TAG = "CutoutFrameBaker"
    private const val BENCHMARK_TAG = "CutoutBenchmark"
    private const val ROOT_CACHE_DIR = "cutout_frames"
    private const val BAKE_MAX_FRAME_DIM = 640
    private const val SLICE_LINK_FILE = "_slice.link"

    @Volatile
    internal var forceKeyframeTrackingForTest: Boolean = false

    @Volatile
    internal var batchSizeOverrideForTest: Int? = null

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
        val bandRows = min(64, h)
        val strip = IntArray(w * bandRows)
        var transparent = 0
        var translucent = 0
        var opaque = 0
        var y = 0
        while (y < h) {
            val rows = min(bandRows, h - y)
            bitmap.getPixels(strip, 0, w, 0, y, w, rows)
            val count = w * rows
            for (i in 0 until count) {
                when ((strip[i] ushr 24) and 0xFF) {
                    0 -> transparent++
                    255 -> opaque++
                    else -> translucent++
                }
            }
            y += rows
        }
        return RgbaAlphaStats(
            totalPixels = w * h,
            transparentPixels = transparent,
            translucentPixels = translucent,
            opaquePixels = opaque,
            isArgb8888 = bitmap.config == Bitmap.Config.ARGB_8888
        )
    }

    private val maxFrameCacheKb: Int by lazy {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(64 * 1024)
        // Dedicate ~25% of process heap (with largeHeap=true on device: 128MB..256MB) to baked frames & 4K cutouts
        (maxHeapKb / 4).coerceIn(32 * 1024, 256 * 1024)
    }

    private val memoryFrameCache: LruCache<String, Bitmap> by lazy {
        object : LruCache<String, Bitmap>(maxFrameCacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                return if (value.isRecycled) 1 else (value.allocationByteCount / 1024).coerceAtLeast(1)
            }

            override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) {
                // Leave Bitmap objects un-recycled while Compose ImageBitmap wrappers may hold references.
            }
        }
    }

    private val inMemoryPhotoSignatures = ConcurrentHashMap<String, Boolean>()
    private val pendingPhotoDiskSaves = ConcurrentHashMap<String, Deferred<File?>>()
    private val backgroundDiskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun photoSignatureKey(clipId: String, signature: String): String = "$clipId|$signature"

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
        customPoints: List<CutoutPromptPoint> = emptyList(),
        engine: String? = null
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
            val effectiveEngine = MediaPipeCutoutEngine.normalizeEngine(engine)
            append("|eng:").append(effectiveEngine)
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

    private data class BakedManifestInfo(
        val baseDir: File,
        val rootClipSeg: String,
        val rootSigSeg: String,
        val frameOffset: Int,
        val totalFrames: Int,
        val fps: Float,
        val isPhoto: Boolean
    )

    private fun parseDoneMarker(marker: File): Triple<Int, Float, Boolean> {
        var totalFrames = 0
        var fps = 0f
        var isPhoto = false
        val txt = runCatching { marker.readText() }.getOrNull().orEmpty()
        txt.split(';').forEach { part ->
            val kv = part.split('=')
            if (kv.size == 2) {
                when (kv[0].trim()) {
                    "frames" -> {
                        val parts = kv[1].trim().split('/')
                        totalFrames = parts.firstOrNull()?.toIntOrNull() ?: 0
                    }
                    "fps" -> fps = kv[1].trim().toFloatOrNull() ?: 0f
                    "type" -> isPhoto = kv[1].trim().equals("photo", ignoreCase = true)
                }
            }
        }
        return Triple(totalFrames, fps, isPhoto)
    }

    private data class ResolvedSliceRoot(
        val baseDir: File,
        val rootClipSeg: String,
        val rootSigSeg: String,
        val offsetFrames: Int,
        val clampedCount: Int
    )

    private fun resolveSliceRoot(
        context: Context,
        dir: File,
        initialClipSeg: String,
        initialSigSeg: String
    ): ResolvedSliceRoot? {
        var curDir = dir
        var curClipSeg = initialClipSeg
        var curSigSeg = initialSigSeg
        var totalOffset = 0
        var clampedCount = Int.MAX_VALUE
        val visited = HashSet<String>(4)
        for (hop in 0 until 16) {
            val linkFile = File(curDir, SLICE_LINK_FILE)
            if (!linkFile.exists()) {
                return ResolvedSliceRoot(curDir, curClipSeg, curSigSeg, totalOffset, clampedCount)
            }
            val key = curDir.absolutePath
            if (!visited.add(key)) return null
            val parts = runCatching { linkFile.readText().trim().split('|') }.getOrNull() ?: return null
            if (parts.size < 3) return null
            val parentClipSeg = parts[0]
            val parentSigSeg = parts[1]
            val deltaOffset = parts[2].toIntOrNull()?.coerceAtLeast(0) ?: 0
            val sliceFrames = parts.getOrNull(3)?.toIntOrNull() ?: Int.MAX_VALUE
            totalOffset += deltaOffset
            if (sliceFrames > 0) {
                clampedCount = min(clampedCount, sliceFrames)
            }
            curClipSeg = parentClipSeg
            curSigSeg = parentSigSeg
            curDir = File(File(File(context.cacheDir, ROOT_CACHE_DIR), parentClipSeg), parentSigSeg)
            if (!curDir.exists()) return null
        }
        return null
    }

    private fun resolveBakedManifestInfo(
        context: Context,
        clipId: String,
        signature: String
    ): BakedManifestInfo? {
        val clipSeg = sanitizeSegment(clipId)
        val sigSeg = sanitizeSegment(signature)
        val dir = File(File(File(context.cacheDir, ROOT_CACHE_DIR), clipSeg), sigSeg)
        if (!dir.exists()) return null
        val resolved = resolveSliceRoot(context, dir, clipSeg, sigSeg) ?: return null
        val baseDir = resolved.baseDir
        val offset = resolved.offsetFrames
        val sliceCount = resolved.clampedCount
        val baseMarker = File(baseDir, "_done.ok")
        val ownMarker = File(dir, "_done.ok")
        val marker = when {
            ownMarker.exists() -> ownMarker
            baseMarker.exists() -> baseMarker
            else -> return null
        }
        val (baseFrames, baseFps, basePhoto) = if (baseMarker.exists()) parseDoneMarker(baseMarker) else parseDoneMarker(marker)
        val (ownFrames, ownFps, ownPhoto) = parseDoneMarker(marker)
        val effectiveFps = (ownFps.takeIf { it > 0f } ?: baseFps).coerceIn(1f, 120f)
        val availableFromOffset = if (baseFrames > 0) (baseFrames - offset).coerceAtLeast(1) else ownFrames
        val totalFrames = when {
            sliceCount != Int.MAX_VALUE && sliceCount > 0 -> min(sliceCount, availableFromOffset.coerceAtLeast(1))
            ownFrames > 0 -> min(ownFrames, availableFromOffset.coerceAtLeast(1))
            else -> availableFromOffset
        }
        return BakedManifestInfo(
            baseDir = baseDir,
            rootClipSeg = resolved.rootClipSeg,
            rootSigSeg = resolved.rootSigSeg,
            frameOffset = offset.coerceAtLeast(0),
            totalFrames = totalFrames.coerceAtLeast(0),
            fps = effectiveFps,
            isPhoto = ownPhoto || basePhoto
        )
    }

    fun linkBakedSlice(
        context: Context,
        sourceClipId: String,
        sourceSignature: String,
        sourceOffsetSecs: Float,
        destClipId: String,
        destSignature: String,
        destSourceOffsetSecs: Float,
        destDurationSecs: Float
    ): Boolean {
        val info = resolveBakedManifestInfo(context, sourceClipId, sourceSignature) ?: return false
        if (info.isPhoto) {
            val srcFile = resolveExistingFrameFile(info.baseDir, 0) ?: return false
            val destDir = signatureDir(context, destClipId, destSignature)
            if (!destDir.exists()) destDir.mkdirs()
            val isWebp = srcFile.extension.equals("webp", ignoreCase = true)
            val dstFile = if (isWebp) webpFrameFile(destDir, 0) else frameFile(destDir, 0)
            val staleOther = if (isWebp) frameFile(destDir, 0) else webpFrameFile(destDir, 0)
            return runCatching {
                if (staleOther.exists()) staleOther.delete()
                srcFile.copyTo(dstFile, overwrite = true)
                File(destDir, "_done.ok").writeText("frames=1/1;fps=1.0;type=photo")
                true
            }.getOrDefault(false)
        }
        val deltaSecs = (destSourceOffsetSecs - sourceOffsetSecs).coerceAtLeast(0f)
        val extraOffsetFrames = (deltaSecs * info.fps).roundToInt().coerceAtLeast(0)
        val remaining = (info.totalFrames - extraOffsetFrames).coerceAtLeast(1)
        val destFrames = (destDurationSecs * info.fps).roundToInt().coerceIn(1, remaining)
        val rootTotalOffset = info.frameOffset + extraOffsetFrames
        val destDir = signatureDir(context, destClipId, destSignature)
        if (!destDir.exists()) destDir.mkdirs()
        return runCatching {
            File(destDir, SLICE_LINK_FILE).writeText("${info.rootClipSeg}|${info.rootSigSeg}|$rootTotalOffset|$destFrames")
            File(destDir, "_done.ok").writeText("frames=$destFrames/$destFrames;fps=${info.fps}")
            true
        }.getOrDefault(false)
    }

    fun resolveBakedFps(
        context: Context,
        clipId: String,
        signature: String,
        fallbackFps: Float
    ): Float {
        return resolveBakedManifestInfo(context, clipId, signature)?.fps ?: fallbackFps.coerceIn(1f, 120f)
    }

    private fun computeTargetFrameIndex(
        localSourceTimeSecs: Float,
        sourceOffsetSecs: Float,
        fps: Float,
        info: BakedManifestInfo?
    ): Int {
        val actualFps = info?.fps ?: fps.coerceIn(1f, 120f)
        val relTime = (localSourceTimeSecs - sourceOffsetSecs).coerceAtLeast(0f)
        val relIdx = timeToFrameIndex(relTime, actualFps)
        val maxRel = if (info != null && info.totalFrames > 0) info.totalFrames - 1 else relIdx
        val clampedRel = relIdx.coerceIn(0, maxRel.coerceAtLeast(0))
        return (info?.frameOffset ?: 0) + clampedRel
    }

    fun getBakedFrameFromMemory(
        context: Context,
        clipId: String,
        signature: String,
        localSourceTimeSecs: Float,
        sourceOffsetSecs: Float,
        fps: Float
    ): Bitmap? {
        val info = resolveBakedManifestInfo(context, clipId, signature)
        val idx = computeTargetFrameIndex(localSourceTimeSecs, sourceOffsetSecs, fps, info)
        memoryFrameCache.get(memoryKey(clipId, signature, idx))?.takeIf { !it.isRecycled }?.let { return it }
        val minBound = info?.frameOffset ?: 0
        if (idx > minBound) {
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
        val info = resolveBakedManifestInfo(context, clipId, signature)
        val idx = computeTargetFrameIndex(localSourceTimeSecs, sourceOffsetSecs, fps, info)
        val exactKey = memoryKey(clipId, signature, idx)
        memoryFrameCache.get(exactKey)?.takeIf { !it.isRecycled }?.let { return it }

        return withContext(Dispatchers.IO) {
            val baseDir = info?.baseDir ?: signatureDir(context, clipId, signature)
            if (!baseDir.exists()) return@withContext null

            val minBound = info?.frameOffset ?: 0
            val maxBound = if (info != null && info.totalFrames > 0) (minBound + info.totalFrames - 1) else Int.MAX_VALUE
            val candidateIndices = listOf(
                idx.coerceIn(minBound, maxBound),
                (idx - 1).coerceIn(minBound, maxBound),
                (idx + 1).coerceIn(minBound, maxBound),
                (idx - 2).coerceIn(minBound, maxBound),
                (idx + 2).coerceIn(minBound, maxBound)
            ).distinct()
            var loadedBmp: Bitmap? = null
            var loadedCand = idx
            for (cand in candidateIndices) {
                val candKey = memoryKey(clipId, signature, cand)
                val cached = memoryFrameCache.get(candKey)?.takeIf { !it.isRecycled }
                if (cached != null) {
                    loadedBmp = cached
                    loadedCand = cand
                    break
                }
                val file = resolveExistingFrameFile(baseDir, cand)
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
                        loadedBmp = bmp
                        loadedCand = cand
                        break
                    }
                }
            }
            if (loadedBmp != null) {
                // Warm next 3 sequential playback frames so normal playback hits RAM directly
                val maxBound = if (info != null && info.totalFrames > 0) info.frameOffset + info.totalFrames else Int.MAX_VALUE
                for (ahead in 1..3) {
                    val nextIdx = loadedCand + ahead
                    if (nextIdx >= maxBound) break
                    val nextKey = memoryKey(clipId, signature, nextIdx)
                    if (memoryFrameCache.get(nextKey)?.takeIf { !it.isRecycled } == null) {
                        val nextFile = resolveExistingFrameFile(baseDir, nextIdx) ?: break
                        val nextBmp = runCatching {
                            BitmapFactory.decodeFile(
                                nextFile.absolutePath,
                                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                            )
                        }.getOrNull()
                        if (nextBmp != null && !nextBmp.isRecycled) {
                            memoryFrameCache.put(nextKey, nextBmp)
                        }
                    }
                }
            }
            loadedBmp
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
        val info = resolveBakedManifestInfo(context, clipId, signature)
        val idx = computeTargetFrameIndex(localSourceTimeSecs, sourceOffsetSecs, fps, info)
        val exactKey = memoryKey(clipId, signature, idx)
        memoryFrameCache.get(exactKey)?.takeIf { !it.isRecycled }?.let { return it }
        val baseDir = info?.baseDir ?: signatureDir(context, clipId, signature)
        if (!baseDir.exists()) return null
        val minBound = info?.frameOffset ?: 0
        val maxBound = if (info != null && info.totalFrames > 0) (minBound + info.totalFrames - 1) else Int.MAX_VALUE
        val cands = listOf(
            idx.coerceIn(minBound, maxBound),
            (idx - 1).coerceIn(minBound, maxBound),
            (idx + 1).coerceIn(minBound, maxBound),
            (idx - 2).coerceIn(minBound, maxBound)
        ).distinct()
        var file: File? = null
        for (c in cands) {
            file = resolveExistingFrameFile(baseDir, c)
            if (file != null) break
        }
        if (file == null && info?.isPhoto == true) {
            file = resolveExistingFrameFile(baseDir, 0)
        }
        if (file == null) return null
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
        val sigKey = photoSignatureKey(clipId, signature)
        if (inMemoryPhotoSignatures.containsKey(sigKey) &&
            memoryFrameCache.get(memoryKey(clipId, signature, 0))?.takeIf { !it.isRecycled } != null
        ) {
            return true
        }
        val info = resolveBakedManifestInfo(context, clipId, signature) ?: return false
        return resolveExistingFrameFile(info.baseDir, info.frameOffset) != null ||
            resolveExistingFrameFile(info.baseDir, 0) != null
    }

    fun putMemoryPhotoCutout(
        clipId: String,
        signature: String,
        bitmap: Bitmap
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        memoryFrameCache.put(memoryKey(clipId, signature, 0), bitmap)
        inMemoryPhotoSignatures[photoSignatureKey(clipId, signature)] = true
    }

    fun enqueueAsyncPhotoCutoutSave(
        context: Context,
        clipId: String,
        signature: String,
        bitmap: Bitmap
    ): Deferred<File?> {
        putMemoryPhotoCutout(clipId, signature, bitmap)
        val sigKey = photoSignatureKey(clipId, signature)
        pendingPhotoDiskSaves[sigKey]?.takeIf { !it.isCancelled && !it.isCompleted }?.let { return it }
        val appCtx = context.applicationContext ?: context
        val job = backgroundDiskScope.async {
            try {
                saveVerifiedPhotoCutout(appCtx, clipId, signature, bitmap)
            } finally {
                pendingPhotoDiskSaves.remove(sigKey)
            }
        }
        pendingPhotoDiskSaves[sigKey] = job
        return job
    }

    suspend fun awaitPendingPhotoDiskSave(clipId: String, signature: String) {
        pendingPhotoDiskSaves[photoSignatureKey(clipId, signature)]?.let { deferred ->
            runCatching { deferred.await() }
        }
    }

    fun saveVerifiedPhotoCutout(
        context: Context,
        clipId: String,
        signature: String,
        bitmap: Bitmap
    ): File? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        return try {
            putMemoryPhotoCutout(clipId, signature, bitmap)
            pruneOldClipSignatures(context, clipId, signature)
            val dir = signatureDir(context, clipId, signature)
            if (!dir.exists()) dir.mkdirs()
            val useWebp = useFastWebpEncoding()
            val outFile = if (useWebp) webpFrameFile(dir, 0) else frameFile(dir, 0)
            val staleOther = if (useWebp) frameFile(dir, 0) else webpFrameFile(dir, 0)
            if (staleOther.exists()) staleOther.delete()
            val tmpFile = File(dir, "${outFile.name}.tmp")
            BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { bos ->
                if (useWebp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 0, bos)
                } else {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
                }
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
                if (!bmp.isRecycled) {
                    memoryFrameCache.put(cacheKey, bmp)
                    inMemoryPhotoSignatures[photoSignatureKey(clipId, signature)] = true
                }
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
        val prefix = "$clipId|"
        inMemoryPhotoSignatures.keys.filter { it.startsWith(prefix) }.forEach { k ->
            inMemoryPhotoSignatures.remove(k)
            pendingPhotoDiskSaves.remove(k)?.cancel()
        }
        val snap = memoryFrameCache.snapshot().keys
        snap.filter { it.startsWith(prefix) }.forEach { memoryFrameCache.remove(it) }
    }

    fun clearAllCache(context: Context?) {
        try {
            inMemoryPhotoSignatures.clear()
            pendingPhotoDiskSaves.values.forEach { it.cancel() }
            pendingPhotoDiskSaves.clear()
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
        val sigKey = photoSignatureKey(clipId, signature)
        inMemoryPhotoSignatures.remove(sigKey)
        pendingPhotoDiskSaves.remove(sigKey)?.cancel()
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
                    val hasAnyLinkRef = File(context.cacheDir, ROOT_CACHE_DIR).walkTopDown()
                        .any { f ->
                            f.name == SLICE_LINK_FILE &&
                                runCatching { f.readText().startsWith("${sanitizeSegment(clipId)}|${child.name}|") }.getOrDefault(false)
                        }
                    if (!hasAnyLinkRef) {
                        child.deleteRecursively()
                    }
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Sequential hardware video decoder (`MediaExtractor` + `MediaCodec`) that decodes frames
     * linearly forward from [sourceOffsetSecs] instead of performing random GOP IDR seeks per frame.
     */
    internal class SequentialVideoFrameExtractor private constructor(
        private val extractor: MediaExtractor,
        private val codec: MediaCodec,
        private val rotationDeg: Int,
        private val maxDim: Int,
        private val imageReader: ImageReader? = null,
        private val readerThread: HandlerThread? = null
    ) : AutoCloseable {

        private val bufferInfo = MediaCodec.BufferInfo()
        private var inputDone = false
        private var outputDone = false
        private var isFirstFrameDecode = true
        private val imageSyncLock = Object()
        private var pendingSurfaceImageAvailable = false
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

        init {
            if (imageReader != null && readerThread != null) {
                val handler = Handler(readerThread.looper)
                imageReader.setOnImageAvailableListener({
                    synchronized(imageSyncLock) {
                        pendingSurfaceImageAvailable = true
                        imageSyncLock.notifyAll()
                    }
                }, handler)
            }
        }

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
                var reader: ImageReader? = null
                var thread: HandlerThread? = null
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
                    val rawW = if (videoFormat.containsKey(MediaFormat.KEY_WIDTH)) videoFormat.getInteger(MediaFormat.KEY_WIDTH) else 0
                    val rawH = if (videoFormat.containsKey(MediaFormat.KEY_HEIGHT)) videoFormat.getInteger(MediaFormat.KEY_HEIGHT) else 0
                    extractor.selectTrack(videoTrack)
                    val startUs = (sourceOffsetSecs.coerceAtLeast(0f) * 1_000_000L).toLong()
                    if (startUs > 0L) {
                        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    }

                    // Prefer ImageReader YUV_420_888 Surface decoding (reliable across Android 14/15 hardware decoders)
                    var surfaceConfigured = false
                    if (rawW >= 16 && rawH >= 16) {
                        try {
                            val r = ImageReader.newInstance(rawW, rawH, ImageFormat.YUV_420_888, 3)
                            val t = HandlerThread("Glowmotion-SeqDecoder").apply { start() }
                            val c = MediaCodec.createDecoderByType(mime)
                            val fmtCopy = extractor.getTrackFormat(videoTrack)
                            c.configure(fmtCopy, r.surface, null, 0)
                            c.start()
                            reader = r
                            thread = t
                            codec = c
                            surfaceConfigured = true
                        } catch (_: Throwable) {
                            runCatching { codec?.release() }
                            runCatching { reader?.close() }
                            runCatching { thread?.quitSafely() }
                            codec = null
                            reader = null
                            thread = null
                        }
                    }

                    if (!surfaceConfigured) {
                        codec = MediaCodec.createDecoderByType(mime).apply {
                            try {
                                videoFormat.setInteger(
                                    MediaFormat.KEY_COLOR_FORMAT,
                                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                                )
                                configure(videoFormat, null, null, 0)
                            } catch (_: Throwable) {
                                val plainFormat = extractor.getTrackFormat(videoTrack)
                                configure(plainFormat, null, null, 0)
                            }
                            start()
                        }
                    }
                    SequentialVideoFrameExtractor(extractor, codec!!, rot, maxDim, reader, thread)
                } catch (t: Throwable) {
                    Log.w(TAG, "Sequential MediaCodec init unavailable (${t.message}), using MediaMetadataRetriever fallback")
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { reader?.close() }
                    runCatching { thread?.quitSafely() }
                    runCatching { extractor.release() }
                    null
                }
            }
        }

        private fun awaitSurfaceImage(deadlineNs: Long): Image? {
            val ir = imageReader ?: return null
            var img = runCatching { ir.acquireLatestImage() }.getOrNull()
            if (img != null) return img
            val waitDeadline = min(deadlineNs, System.nanoTime() + 260_000_000L)
            synchronized(imageSyncLock) {
                while (System.nanoTime() < waitDeadline) {
                    img = runCatching { ir.acquireLatestImage() }.getOrNull()
                    if (img != null) {
                        pendingSurfaceImageAvailable = false
                        return img
                    }
                    if (!pendingSurfaceImageAvailable) {
                        val remMs = ((waitDeadline - System.nanoTime()) / 1_000_000L).coerceIn(1L, 20L)
                        runCatching { imageSyncLock.wait(remMs) }
                    }
                    pendingSurfaceImageAvailable = false
                }
            }
            return runCatching { ir.acquireLatestImage() }.getOrNull()
        }

        fun decodeFrameAt(targetUs: Long, isSessionValid: () -> Boolean = { true }): Bitmap? {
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

            val startNs = System.nanoTime()
            var lastProgressNs = startNs
            val totalBudgetNs = (if (isFirstFrameDecode) 8_000L else 3_500L) * 1_000_000L
            val stallBudgetNs = (if (isFirstFrameDecode) 2_200L else 1_200L) * 1_000_000L
            var captureNullStreak = 0
            var tryAgainAfterInputDone = 0
            var consecutiveZeroSamples = 0
            while (!outputDone && isSessionValid()) {
                val nowNs = System.nanoTime()
                if (nowNs - startNs >= totalBudgetNs || nowNs - lastProgressNs >= stallBudgetNs) {
                    break
                }
                while (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(0L)
                    if (inIdx < 0) break
                    val inBuf = codec.getInputBuffer(inIdx) ?: break
                    val sampleSize = extractor.readSampleData(inBuf, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else if (sampleSize == 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        consecutiveZeroSamples++
                        if (!extractor.advance() || consecutiveZeroSamples >= 16) {
                            inputDone = true
                        }
                    } else {
                        consecutiveZeroSamples = 0
                        val pts = extractor.sampleTime
                        codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                        extractor.advance()
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 2_000L)
                if (outIdx >= 0) {
                    lastProgressNs = System.nanoTime()
                    tryAgainAfterInputDone = 0
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val pts = bufferInfo.presentationTimeUs
                    val shouldCapture = !isConfig && bufferInfo.size > 0 && (pts >= targetUs - 2_000L || isEos)
                    var capturedBmp: Bitmap? = null
                    val ir = imageReader
                    if (shouldCapture && ir != null) {
                        // Drain any stale frame queued prior to rendering the requested PTS
                        runCatching { ir.acquireLatestImage()?.close() }
                        synchronized(imageSyncLock) { pendingSurfaceImageAvailable = false }
                        codec.releaseOutputBuffer(outIdx, true)
                        val img = awaitSurfaceImage(lastProgressNs + stallBudgetNs)
                        if (img != null) {
                            try {
                                capturedBmp = runCatching { yuvImageToArgbBitmap(img, pts) }.getOrNull()
                            } finally {
                                runCatching { img.close() }
                            }
                        }
                        if (capturedBmp == null) captureNullStreak++ else captureNullStreak = 0
                    } else {
                        if (shouldCapture) {
                            val img = runCatching { codec.getOutputImage(outIdx) }.getOrNull()
                            if (img != null) {
                                try {
                                    capturedBmp = runCatching { yuvImageToArgbBitmap(img, pts) }.getOrNull()
                                } finally {
                                    runCatching { img.close() }
                                }
                            }
                            if (capturedBmp == null) captureNullStreak++ else captureNullStreak = 0
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                    if (isEos) outputDone = true
                    if (capturedBmp != null) {
                        isFirstFrameDecode = false
                        return capturedBmp
                    }
                    if (isEos && lastDecodedPixels != null && lastDecodedW > 0 && lastDecodedH > 0) {
                        isFirstFrameDecode = false
                        return Bitmap.createBitmap(lastDecodedW, lastDecodedH, Bitmap.Config.ARGB_8888).apply {
                            setPixels(lastDecodedPixels!!, 0, lastDecodedW, 0, 0, lastDecodedW, lastDecodedH)
                        }
                    }
                    if (captureNullStreak >= 3) break
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    lastProgressNs = System.nanoTime()
                    tryAgainAfterInputDone = 0
                } else if (inputDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    tryAgainAfterInputDone++
                    if (tryAgainAfterInputDone >= 90) break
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
            runCatching { imageReader?.close() }
            runCatching { readerThread?.quitSafely() }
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

    private data class BatchDecodedFrame(
        val frameIdx: Int,
        val relTimeSecs: Float,
        val rawBitmap: Bitmap?,
        val decodeMs: Float,
        val skippedExisting: Boolean
    )

    private data class BatchExtractedFeatures(
        val sample256: IntArray,
        val luma: CutoutOpticalFlowTracker.LumaFrame?
    )

    private data class BatchFramePlan(
        val decoded: BatchDecodedFrame,
        val directMaskResult: MediaPipeCutoutEngine.SegmentationMaskResult? = null,
        val baseProbSnapshot: FloatArray? = null,
        val flowFromBase: CutoutOpticalFlowTracker.FlowField? = null,
        val prevEmaAlphaSnapshot: ByteArray? = null,
        val reusedStaticMask: Boolean = false,
        val fallbackCentroidX: Float = 0.5f,
        val fallbackCentroidY: Float = 0.5f,
        val fallbackIou: Float = 0.90f,
        val fallbackIds: Set<Int> = setOf(1)
    )

    private data class BatchCompletedFrame(
        val frameIdx: Int,
        val alphaMask: ByteArray?,
        val timing: Sam2FrameTiming?,
        val frameTotalMs: Float,
        val frameDecodeMs: Float,
        val diskWriteMs: Float,
        val baked: Boolean,
        val skipped: Boolean
    )

    /**
     * Dynamically scales simultaneous frame-batch size up to 30 frames on devices with sufficient RAM,
     * falling back cleanly to 15-20 frames on mid-range RAM (and 10 under system lowMemory pressure).
     */
    fun computeOptimalCutoutBatchSize(
        context: Context,
        frameWidth: Int = 1080,
        frameHeight: Int = 1920
    ): Int {
        batchSizeOverrideForTest?.let { return it.coerceIn(1, 30) }
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        val rt = Runtime.getRuntime()
        val maxHeapMb = rt.maxMemory() / (1024L * 1024L)
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        }.getOrNull()
        val memInfo = android.app.ActivityManager.MemoryInfo()
        val hasMemInfo = if (am != null) {
            runCatching {
                am.getMemoryInfo(memInfo)
                memInfo.availMem > 0L
            }.getOrDefault(false)
        } else false
        if (!hasMemInfo) {
            return if (isRobolectric || maxHeapMb >= 384L) 30 else 20
        }
        if (memInfo.lowMemory) return 10
        val availMb = memInfo.availMem / (1024L * 1024L)
        val pixels = frameWidth.coerceAtLeast(1).toLong() * frameHeight.coerceAtLeast(1).toLong()
        return when {
            availMb >= 550L && maxHeapMb >= 384L -> 30
            availMb >= 400L && pixels <= 1_400_000L -> 30
            availMb >= 320L -> 20
            availMb >= 200L -> 15
            else -> 10
        }
    }

    private fun extractSample256(bitmap: Bitmap): IntArray {
        val fw = bitmap.width.coerceAtLeast(1)
        val fh = bitmap.height.coerceAtLeast(1)
        val out = IntArray(256)
        var sIdx = 0
        for (sy in 0 until 16) {
            val py = ((sy * 2 + 1) * fh) / 32
            for (sx in 0 until 16) {
                val px = ((sx * 2 + 1) * fw) / 32
                out[sIdx++] = bitmap.getPixel(px.coerceIn(0, fw - 1), py.coerceIn(0, fh - 1))
            }
        }
        return out
    }

    private fun samplesMatchStatic(a: IntArray, b: IntArray): Boolean {
        if (a.size != 256 || b.size != 256) return false
        var sumDiff = 0
        var maxChDiff = 0
        for (i in 0 until 256) {
            val p0 = a[i]
            val p1 = b[i]
            val dr = kotlin.math.abs(((p0 shr 16) and 0xFF) - ((p1 shr 16) and 0xFF))
            val dg = kotlin.math.abs(((p0 shr 8) and 0xFF) - ((p1 shr 8) and 0xFF))
            val db = kotlin.math.abs((p0 and 0xFF) - (p1 and 0xFF))
            val chMax = maxOf(dr, dg, db)
            if (chMax > maxChDiff) maxChDiff = chMax
            if (maxChDiff > 8) return false
            sumDiff += dr + dg + db
        }
        return (sumDiff / (256f * 3f)) <= 1.2f
    }

    /**
     * Parallel 20-30 frame batch SAM 3.1 video baker:
     * Stage A: Batch decode 20-30 frames into RAM.
     * Stage B: Parallel luma extraction, static fingerprints & pairwise block optical flow across cores.
     * Stage C: Sequential SAM 3.1 keyframes + cumulative flow planning.
     * Stage D: Parallel guided-filter refinement, temporal EMA, RGBA apply & WebP/PNG disk write.
     * Stage E: Milestone batch progress jumps (e.g. 0/30 -> 20/30 -> 30/30 or 0/30 -> 30/30).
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
        onProgress: (processedFrames: Int, totalFrames: Int, percent: Float) -> Unit,
        engine: String? = null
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
            "video_bake_start clip=$clipId frames=$totalFrames fps=$fps target=$targetMode action=$actionMode engine=${MediaPipeCutoutEngine.normalizeEngine(engine)} sig=$signature"
        )

        val verified = withContext(Dispatchers.IO) {
            MediaPipeCutoutEngine.areModelsReadyForMode(context, targetMode, engine)
        }
        if (!verified) {
            val installState = Sam2ModelManager.ensureModelsInstalledForEngine(context, targetMode, engine)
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

        pruneOldClipSignatures(context, clipId, signature)
        if (!outDir.exists()) {
            outDir.mkdirs()
        } else if (!doneMarker.exists()) {
            outDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("f_") || f.name.endsWith(".tmp") || f.name == SLICE_LINK_FILE) {
                    f.delete()
                }
            }
        }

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

        try {
            cutoutSession = MediaPipeCutoutEngine.prepareSessionForVideoBake(context, targetMode, engine)

            val normTargetMode = MediaPipeCutoutEngine.normalizeTargetMode(targetMode)
            val customAnchorTimeSecs = if (normTargetMode == MediaPipeCutoutEngine.TARGET_CUSTOM) {
                MediaPipeCutoutEngine.resolveCustomAnchorTimeSecs(customPoints)
            } else null
            val anchorFrameIdx = if (customAnchorTimeSecs != null && customAnchorTimeSecs > 0f) {
                (customAnchorTimeSecs * fps).roundToInt().coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
            } else 0
            val seqStartOffsetSecs = sourceOffsetSecs + (anchorFrameIdx.toDouble() / fps.toDouble()).toFloat()

            seqExtractor = SequentialVideoFrameExtractor.tryOpen(
                context = context,
                uri = uri,
                sourceOffsetSecs = seqStartOffsetSecs,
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
            val batchSize = computeOptimalCutoutBatchSize(
                context = context,
                frameWidth = videoProps.width.coerceIn(1, BAKE_MAX_FRAME_DIM),
                frameHeight = videoProps.height.coerceIn(1, BAKE_MAX_FRAME_DIM)
            )
            Log.i(
                "CutoutExecution",
                "video_bake_batch_config clip=$clipId batchSize=$batchSize totalFrames=$totalFrames res=${videoProps.width}x${videoProps.height}"
            )

            val frameTotalMsList = ArrayList<Float>(totalFrames)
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

            var currentAnchorX = anchorX.coerceIn(0.01f, 0.99f)
            var currentAnchorY = anchorY.coerceIn(0.01f, 0.99f)
            val isRealModelRun = !isRobolectric &&
                Sam2OnnxEngine.testBackendFactory == null &&
                OnDeviceObjectProposalHelper.testSessionFactory == null
            val useOpticalFlowPipeline = isRealModelRun || forceKeyframeTrackingForTest
            val frameStepSecs = (1f / fps).coerceIn(0.005f, 0.25f)
            val halfFrameTolSecs = (frameStepSecs * 0.52f).coerceIn(0.005f, 0.04f)
            var cancelled = false

            // Build ordered passes: forward [anchorFrameIdx..totalFrames-1], and if anchorFrameIdx > 0, backward [anchorFrameIdx-1..0] after re-seeding
            val framePasses: List<Pair<Boolean, List<Int>>> = if (anchorFrameIdx <= 0) {
                listOf(false to (0 until totalFrames).toList())
            } else {
                listOf(
                    false to (anchorFrameIdx until totalFrames).toList(),
                    true to (anchorFrameIdx downTo 0).toList()
                )
            }

            // Emit initial 0/total milestone cleanly before batch 1 runs
            onProgress(0, totalFrames, 0f)
            val progressEmitLock = Any()
            var lastProgressEmitNs = System.nanoTime()
            var lastReportedProgress = 0
            fun maybeEmitSlowSubBatchProgress(inBatchOffset: Int) {
                val emitCount: Int
                synchronized(progressEmitLock) {
                    val nowNs = System.nanoTime()
                    if (nowNs - lastProgressEmitNs < 1_500_000_000L || totalFrames <= 1) return
                    val baseDone = bakedCount + skippedExistingCount
                    val maxAllowed = (totalFrames - 1).coerceAtLeast(baseDone)
                    val target = (baseDone + inBatchOffset.coerceAtLeast(1)).coerceIn(lastReportedProgress, maxAllowed)
                    if (target <= lastReportedProgress) return
                    lastReportedProgress = target
                    lastProgressEmitNs = nowNs
                    emitCount = target
                }
                onProgress(emitCount, totalFrames, (emitCount.toFloat() / totalFrames.toFloat()) * 100f)
            }

            for ((isReversePass, passFrameIndices) in framePasses) {
                if (cancelled || !isSessionValid() || passFrameIndices.isEmpty()) break

                var prevSamplePixels = IntArray(0)
                var hasPrevSample = false
                var prevSampleW = 0
                var prevSampleH = 0
                var prevMaskRes: MediaPipeCutoutEngine.SegmentationMaskResult? = null
                var prevLuma: CutoutOpticalFlowTracker.LumaFrame? = null
                var baseProbGrid: FloatArray? = null
                var baseEmaAlpha: ByteArray? = null
                var accumFlowFromBase: CutoutOpticalFlowTracker.FlowField? = null
                var consecutiveReused = 0
                var consecutiveFlowSkipped = 0

                if (isReversePass) {
                    cutoutSession.resetSam2TrackingIfOpen()
                    currentAnchorX = anchorX.coerceIn(0.01f, 0.99f)
                    currentAnchorY = anchorY.coerceIn(0.01f, 0.99f)
                    runCatching { seqExtractor?.close() }
                    seqExtractor = null
                    ensureRetrieverOpened()
                }

                var passCursor = 0
                while (passCursor < passFrameIndices.size) {
                    coroutineContext.ensureActive()
                    if (!isSessionValid()) {
                        cancelled = true
                        break
                    }
                    val passBatchEnd = min(passFrameIndices.size, passCursor + batchSize)
                    val batchIndices = passFrameIndices.subList(passCursor, passBatchEnd)

                    // Stage A: Decode current up-to-30-frame window into RAM
                    val decodedBatch = withContext(Dispatchers.IO) {
                        fun downscaleDecodedFrame(raw: Bitmap?): Bitmap? {
                            if (raw == null || raw.isRecycled) return raw
                            val longSide = max(raw.width, raw.height)
                            if (longSide <= BAKE_MAX_FRAME_DIM) return raw
                            val sc = BAKE_MAX_FRAME_DIM.toFloat() / longSide.toFloat()
                            val dw = (raw.width * sc).roundToInt().coerceAtLeast(2)
                            val dh = (raw.height * sc).roundToInt().coerceAtLeast(2)
                            val scaled = Bitmap.createScaledBitmap(raw, dw, dh, true)
                            if (scaled !== raw && !isRobolectric && !raw.isRecycled) {
                                raw.recycle()
                            }
                            return scaled
                        }

                        fun openLocalRetriever(): MediaMetadataRetriever? {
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
                            if (!opened) {
                                runCatching { r.release() }
                                return null
                            }
                            return r
                        }

                        val resultByPos = arrayOfNulls<BatchDecodedFrame>(batchIndices.size)
                        val needIndicesPos = ArrayList<Int>(batchIndices.size)
                        for (pos in batchIndices.indices) {
                            val frameIdx = batchIndices[pos]
                            val relTimeDouble = frameIdx.toDouble() / fps.toDouble()
                            val relTimeSecs = relTimeDouble.toFloat()
                            val alreadyOnDisk = resolveExistingFrameFile(outDir, frameIdx) != null
                            val needForReseed = isReversePass && frameIdx == anchorFrameIdx
                            if (alreadyOnDisk && !needForReseed) {
                                resultByPos[pos] = BatchDecodedFrame(frameIdx, relTimeSecs, null, 0f, skippedExisting = true)
                            } else {
                                needIndicesPos.add(pos)
                            }
                        }

                        var fallbackStartCursor = 0
                        if (!isReversePass && seqExtractor != null && needIndicesPos.isNotEmpty()) {
                            while (fallbackStartCursor < needIndicesPos.size) {
                                coroutineContext.ensureActive()
                                if (!isSessionValid()) break
                                val pos = needIndicesPos[fallbackStartCursor]
                                val frameIdx = batchIndices[pos]
                                val relTimeDouble = frameIdx.toDouble() / fps.toDouble()
                                val relTimeSecs = relTimeDouble.toFloat()
                                val timestampUs = ((sourceOffsetSecs.toDouble() + relTimeDouble).coerceAtLeast(0.0) * 1_000_000.0).toLong()
                                val td0 = System.nanoTime()
                                val rawFrame = runCatching { seqExtractor?.decodeFrameAt(timestampUs) { isSessionValid() } }.getOrNull()
                                if (rawFrame == null) {
                                    Log.w(
                                        "CutoutExecution",
                                        "video_decoder_fallback clip=$clipId frame=$frameIdx switching_to=MediaMetadataRetriever_Fallback"
                                    )
                                    runCatching { seqExtractor?.close() }
                                    seqExtractor = null
                                    frameDecoderMode = "MediaMetadataRetriever_Fallback"
                                    break
                                }
                                val decodeMs = (System.nanoTime() - td0) / 1_000_000f
                                val alreadyOnDisk = resolveExistingFrameFile(outDir, frameIdx) != null
                                resultByPos[pos] = BatchDecodedFrame(
                                    frameIdx = frameIdx,
                                    relTimeSecs = relTimeSecs,
                                    rawBitmap = downscaleDecodedFrame(rawFrame),
                                    decodeMs = decodeMs,
                                    skippedExisting = alreadyOnDisk && (isReversePass && frameIdx == anchorFrameIdx)
                                )
                                fallbackStartCursor++
                                maybeEmitSlowSubBatchProgress(max(1, fallbackStartCursor / 3))
                            }
                        }

                        val remainingPositions = if (fallbackStartCursor < needIndicesPos.size) {
                            needIndicesPos.subList(fallbackStartCursor, needIndicesPos.size)
                        } else emptyList()

                        if (remainingPositions.isNotEmpty() && isSessionValid()) {
                            if (isRobolectric) {
                                val ret = ensureRetrieverOpened()
                                for (pos in remainingPositions) {
                                    coroutineContext.ensureActive()
                                    if (!isSessionValid()) break
                                    val frameIdx = batchIndices[pos]
                                    val relTimeDouble = frameIdx.toDouble() / fps.toDouble()
                                    val relTimeSecs = relTimeDouble.toFloat()
                                    val timestampUs = ((sourceOffsetSecs.toDouble() + relTimeDouble).coerceAtLeast(0.0) * 1_000_000.0).toLong()
                                    val td0 = System.nanoTime()
                                    val rawFrame = ret?.let {
                                        it.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                            ?: it.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    }
                                    val decodeMs = (System.nanoTime() - td0) / 1_000_000f
                                    resultByPos[pos] = BatchDecodedFrame(
                                        frameIdx = frameIdx,
                                        relTimeSecs = relTimeSecs,
                                        rawBitmap = downscaleDecodedFrame(rawFrame),
                                        decodeMs = decodeMs,
                                        skippedExisting = isReversePass && frameIdx == anchorFrameIdx &&
                                            resolveExistingFrameFile(outDir, frameIdx) != null
                                    )
                                }
                            } else {
                                // Safe linear chunk decode only when resolution <= 1280px & runLen <= 4 to prevent 400MB OOM spikes
                                val unresolvedPositions = ArrayList<Int>(remainingPositions.size)
                                val canUseChunkApi = !isReversePass &&
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                                    maxOf(videoProps.width, videoProps.height) <= 1280 &&
                                    kotlin.math.abs(speedMultiplier - 1f) < 0.05f
                                if (canUseChunkApi) {
                                    val ret = ensureRetrieverOpened()
                                    val sourceStartIdx = (sourceOffsetSecs.coerceAtLeast(0f) * fps).roundToInt().coerceAtLeast(0)
                                    var cIdx = 0
                                    while (cIdx < remainingPositions.size) {
                                        coroutineContext.ensureActive()
                                        if (!isSessionValid() || ret == null) {
                                            unresolvedPositions.addAll(remainingPositions.subList(cIdx, remainingPositions.size))
                                            break
                                        }
                                        val firstPos = remainingPositions[cIdx]
                                        val firstFrame = batchIndices[firstPos]
                                        var runLen = 1
                                        while (runLen < 4 &&
                                            cIdx + runLen < remainingPositions.size &&
                                            batchIndices[remainingPositions[cIdx + runLen]] == firstFrame + runLen
                                        ) {
                                            runLen++
                                        }
                                        val td0 = System.nanoTime()
                                        val chunkBmps = if (runLen >= 2) {
                                            runCatching { ret.getFramesAtIndex(sourceStartIdx + firstFrame, runLen) }.getOrNull()
                                        } else null
                                        val chunkMs = (System.nanoTime() - td0) / 1_000_000f
                                        if (chunkBmps != null && chunkBmps.size == runLen) {
                                            frameDecoderMode = "MediaMetadataRetriever_LinearBatch"
                                            val perMs = chunkMs / runLen.toFloat()
                                            for (k in 0 until runLen) {
                                                val p = remainingPositions[cIdx + k]
                                                val fIdx = batchIndices[p]
                                                resultByPos[p] = BatchDecodedFrame(
                                                    frameIdx = fIdx,
                                                    relTimeSecs = (fIdx.toDouble() / fps.toDouble()).toFloat(),
                                                    rawBitmap = downscaleDecodedFrame(chunkBmps[k]),
                                                    decodeMs = perMs,
                                                    skippedExisting = false
                                                )
                                            }
                                            maybeEmitSlowSubBatchProgress(max(1, cIdx / 3))
                                        } else {
                                            chunkBmps?.forEach { if (!it.isRecycled) it.recycle() }
                                            for (k in 0 until runLen) {
                                                unresolvedPositions.add(remainingPositions[cIdx + k])
                                            }
                                        }
                                        cIdx += runLen
                                    }
                                } else {
                                    unresolvedPositions.addAll(remainingPositions)
                                }

                                // Bounded 2-worker parallel MediaMetadataRetriever pool (prevents HW codec starvation vs 4+)
                                if (unresolvedPositions.isNotEmpty() && isSessionValid()) {
                                    val workerCount = min(2, unresolvedPositions.size)
                                    val nextWorkCursor = java.util.concurrent.atomic.AtomicInteger(0)
                                    val doneFallbackCount = java.util.concurrent.atomic.AtomicInteger(0)
                                    coroutineScope {
                                        (0 until workerCount).map {
                                            async(Dispatchers.IO) {
                                                val localRet = openLocalRetriever() ?: return@async
                                                try {
                                                    while (isSessionValid()) {
                                                        val wIdx = nextWorkCursor.getAndIncrement()
                                                        if (wIdx >= unresolvedPositions.size) break
                                                        val pos = unresolvedPositions[wIdx]
                                                        val frameIdx = batchIndices[pos]
                                                        val relTimeDouble = frameIdx.toDouble() / fps.toDouble()
                                                        val relTimeSecs = relTimeDouble.toFloat()
                                                        val timestampUs = ((sourceOffsetSecs.toDouble() + relTimeDouble).coerceAtLeast(0.0) * 1_000_000.0).toLong()
                                                        val td0 = System.nanoTime()
                                                        val rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
                                                            maxOf(videoProps.width, videoProps.height) > BAKE_MAX_FRAME_DIM
                                                        ) {
                                                            localRet.getScaledFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST, BAKE_MAX_FRAME_DIM, BAKE_MAX_FRAME_DIM)
                                                                ?: localRet.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                                                ?: localRet.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                                        } else {
                                                            localRet.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                                                ?: localRet.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                                        }
                                                        val decodeMs = (System.nanoTime() - td0) / 1_000_000f
                                                        resultByPos[pos] = BatchDecodedFrame(
                                                            frameIdx = frameIdx,
                                                            relTimeSecs = relTimeSecs,
                                                            rawBitmap = downscaleDecodedFrame(rawFrame),
                                                            decodeMs = decodeMs,
                                                            skippedExisting = isReversePass && frameIdx == anchorFrameIdx &&
                                                                resolveExistingFrameFile(outDir, frameIdx) != null
                                                        )
                                                        val dCnt = doneFallbackCount.incrementAndGet()
                                                        maybeEmitSlowSubBatchProgress(max(1, dCnt / 3))
                                                    }
                                                } finally {
                                                    runCatching { localRet.release() }
                                                }
                                            }
                                        }.awaitAll()
                                    }
                                }
                            }
                        }

                        val list = ArrayList<BatchDecodedFrame>(batchIndices.size)
                        for (pos in batchIndices.indices) {
                            resultByPos[pos]?.let { list.add(it) }
                        }
                        list
                    }

                    if (!isSessionValid() || decodedBatch.isEmpty()) {
                        decodedBatch.forEach { d -> d.rawBitmap?.let { if (!isRobolectric && !it.isRecycled) it.recycle() } }
                        if (!isSessionValid()) cancelled = true
                        break
                    }

                    // Stage B: Parallel luma + pixel fingerprint + pairwise block optical flow across all CPU cores
                    val features = coroutineScope {
                        decodedBatch.map { d ->
                            async(Dispatchers.Default) {
                                val bmp = d.rawBitmap
                                if (bmp == null || bmp.isRecycled) {
                                    BatchExtractedFeatures(IntArray(0), null)
                                } else {
                                    val sample = if (isRealModelRun) extractSample256(bmp) else IntArray(0)
                                    val luma = if (useOpticalFlowPipeline) CutoutOpticalFlowTracker.extractCompactLuma(bmp) else null
                                    BatchExtractedFeatures(sample, luma)
                                }
                            }
                        }.awaitAll()
                    }
                    val pairFlows = coroutineScope {
                        decodedBatch.indices.map { i ->
                            async(Dispatchers.Default) {
                                if (i == 0 || !useOpticalFlowPipeline) null
                                else {
                                    val lPrev = features[i - 1].luma
                                    val lCurr = features[i].luma
                                    if (lPrev != null && lCurr != null && lPrev.width == lCurr.width && lPrev.height == lCurr.height) {
                                        CutoutOpticalFlowTracker.estimateBlockFlow(lPrev, lCurr)
                                    } else null
                                }
                            }
                        }.awaitAll()
                    }

                    // Stage C: Plan up to 30 frames sequentially (SAM 3.1 keyframes + foreground-aware optical flow gating)
                    val plans = ArrayList<BatchFramePlan>(decodedBatch.size)
                    for (i in decodedBatch.indices) {
                        coroutineContext.ensureActive()
                        if (!isSessionValid()) {
                            cancelled = true
                            break
                        }
                        val d = decodedBatch[i]
                        val feat = features[i]
                        val bmp = d.rawBitmap
                        if (bmp == null || bmp.isRecycled) {
                            plans.add(BatchFramePlan(decoded = d))
                            if (d.skippedExisting) {
                                hasPrevSample = false
                                prevMaskRes = null
                                prevLuma = null
                                baseProbGrid = null
                                baseEmaAlpha = null
                                accumFlowFromBase = null
                                consecutiveFlowSkipped = 0
                            }
                            continue
                        }

                        val fw = bmp.width.coerceAtLeast(1)
                        val fh = bmp.height.coerceAtLeast(1)
                        val hasTimedCustomPrompt = normTargetMode == MediaPipeCutoutEngine.TARGET_CUSTOM &&
                            d.frameIdx != anchorFrameIdx &&
                            customPoints.any { pt ->
                                val ptT = pt.frameTimeSecs ?: return@any false
                                val isAnchorPoint = customAnchorTimeSecs != null && kotlin.math.abs(ptT - customAnchorTimeSecs) <= 0.05f
                                !isAnchorPoint && kotlin.math.abs(ptT - d.relTimeSecs) <= halfFrameTolSecs
                            }

                        val stepFlow = if (i == 0) {
                            val lPrev = prevLuma
                            val lCurr = feat.luma
                            if (useOpticalFlowPipeline && lPrev != null && lCurr != null && lPrev.width == lCurr.width && lPrev.height == lCurr.height) {
                                CutoutOpticalFlowTracker.estimateBlockFlow(lPrev, lCurr)
                            } else null
                        } else {
                            pairFlows[i]
                        }

                        val fgMotion = if (useOpticalFlowPipeline &&
                            prevMaskRes != null &&
                            prevLuma != null &&
                            feat.luma != null &&
                            stepFlow != null &&
                            prevMaskRes!!.width == fw &&
                            prevMaskRes!!.height == fh
                        ) {
                            CutoutOpticalFlowTracker.estimateForegroundMotion(
                                prevAlpha = prevMaskRes!!.alphaMask,
                                alphaW = prevMaskRes!!.width,
                                alphaH = prevMaskRes!!.height,
                                prevLuma = prevLuma!!,
                                currLuma = feat.luma,
                                stepFlow = stepFlow
                            )
                        } else null

                        val reusedStatic = isRealModelRun &&
                            hasPrevSample &&
                            prevMaskRes != null &&
                            !hasTimedCustomPrompt &&
                            d.frameIdx != anchorFrameIdx &&
                            consecutiveReused < 12 &&
                            prevSampleW == fw &&
                            prevSampleH == fh &&
                            samplesMatchStatic(prevSamplePixels, feat.sample256) &&
                            (fgMotion == null || (fgMotion.fgLumaDiff <= 0.018f && fgMotion.fgMaxShiftNorm <= 0.010f))

                        if (reusedStatic && prevMaskRes != null) {
                            consecutiveReused++
                            val cachedMask = prevMaskRes!!.copy(
                                timing = prevMaskRes!!.timing?.copy(
                                    encoderMs = 0f,
                                    decoderMs = 0f,
                                    memoryAttentionMs = 0f,
                                    memoryEncoderMs = 0f,
                                    refinementMs = 0f
                                )
                            )
                            plans.add(
                                BatchFramePlan(
                                    decoded = d,
                                    directMaskResult = cachedMask,
                                    reusedStaticMask = true
                                )
                            )
                            if (feat.luma != null) prevLuma = feat.luma
                        } else {
                            consecutiveReused = 0
                            // Track smooth real-world object motion via parallel optical flow; trigger SAM on keyframes or fast jumps
                            val fgFlowConfident = fgMotion == null ||
                                (fgMotion.fgMeanShiftNorm <= 0.035f && fgMotion.fgLumaDiff <= 0.085f && fgMotion.fgMaxShiftNorm <= 0.105f)
                            val canOpticalFlowSkip = useOpticalFlowPipeline &&
                                !d.skippedExisting &&
                                d.frameIdx != anchorFrameIdx &&
                                (kotlin.math.abs(d.frameIdx - anchorFrameIdx) % CutoutOpticalFlowTracker.KEYFRAME_INTERVAL != 0) &&
                                !hasTimedCustomPrompt &&
                                baseProbGrid != null &&
                                prevMaskRes != null &&
                                !prevMaskRes!!.anyObjectLostOrOccluded &&
                                prevMaskRes!!.width == fw &&
                                prevMaskRes!!.height == fh &&
                                stepFlow != null &&
                                stepFlow.meanSad <= 0.14f &&
                                fgFlowConfident

                            if (canOpticalFlowSkip && baseProbGrid != null && stepFlow != null) {
                                consecutiveFlowSkipped++
                                val nextAccum = CutoutOpticalFlowTracker.composeBlockFlows(accumFlowFromBase, stepFlow)
                                accumFlowFromBase = nextAccum
                                plans.add(
                                    BatchFramePlan(
                                        decoded = d,
                                        baseProbSnapshot = baseProbGrid,
                                        flowFromBase = nextAccum,
                                        prevEmaAlphaSnapshot = baseEmaAlpha,
                                        fallbackCentroidX = currentAnchorX,
                                        fallbackCentroidY = currentAnchorY,
                                        fallbackIou = prevMaskRes?.averageIou ?: 0.90f,
                                        fallbackIds = prevMaskRes?.trackedObjectIds ?: setOf(1)
                                    )
                                )
                                prevLuma = feat.luma
                            } else {
                                consecutiveFlowSkipped = 0
                                val rawMaskRes = MediaPipeCutoutEngine.segmentFrameMask(
                                    context = context,
                                    sourceBitmap = bmp,
                                    targetMode = targetMode,
                                    anchorX = currentAnchorX,
                                    anchorY = currentAnchorY,
                                    featherRadius = feather,
                                    objectAdjust = objectAdjust,
                                    customPoints = customPoints,
                                    existingSession = cutoutSession,
                                    frameIndex = d.frameIdx,
                                    frameTimeSecs = d.relTimeSecs,
                                    engine = engine,
                                    anchorFrameIndex = anchorFrameIdx,
                                    frameStepSecs = frameStepSecs,
                                    currLuma = feat.luma
                                )
                                val maskRes = if (useOpticalFlowPipeline &&
                                    stepFlow != null &&
                                    stepFlow.meanSad <= 0.16f &&
                                    (fgMotion == null || (fgMotion.fgMeanShiftNorm <= 0.035f && fgMotion.fgLumaDiff <= 0.085f && fgMotion.fgMaxShiftNorm <= 0.105f)) &&
                                    prevMaskRes != null &&
                                    prevMaskRes!!.width == rawMaskRes.width &&
                                    prevMaskRes!!.height == rawMaskRes.height &&
                                    !rawMaskRes.anyObjectLostOrOccluded
                                ) {
                                    val prevWarped = CutoutOpticalFlowTracker.warpByteAlphaMask(
                                        prevAlpha = prevMaskRes!!.alphaMask,
                                        w = rawMaskRes.width,
                                        h = rawMaskRes.height,
                                        flow = stepFlow
                                    )
                                    val emaAlpha = CutoutOpticalFlowTracker.applyTemporalEmaBytes(
                                        prevWarped = prevWarped,
                                        curr = rawMaskRes.alphaMask,
                                        prevWeight = 0.6f
                                    )
                                    rawMaskRes.copy(alphaMask = emaAlpha)
                                } else {
                                    rawMaskRes
                                }

                                val (nextAx, nextAy) = MediaPipeCutoutEngine.propagateNextFrameAnchor(
                                    prevAnchorX = currentAnchorX,
                                    prevAnchorY = currentAnchorY,
                                    frameMask = maskRes,
                                    targetMode = targetMode
                                )
                                currentAnchorX = nextAx
                                currentAnchorY = nextAy

                                if (useOpticalFlowPipeline && feat.luma != null) {
                                    prevLuma = feat.luma
                                    baseProbGrid = FloatArray(maskRes.alphaMask.size) { idx ->
                                        (maskRes.alphaMask[idx].toInt() and 0xFF) / 255f
                                    }
                                    accumFlowFromBase = null
                                    baseEmaAlpha = maskRes.alphaMask
                                    prevMaskRes = maskRes
                                }
                                if (isRealModelRun && feat.sample256.size == 256) {
                                    prevSamplePixels = feat.sample256
                                    prevSampleW = fw
                                    prevSampleH = fh
                                    hasPrevSample = true
                                    prevMaskRes = maskRes
                                }

                                plans.add(BatchFramePlan(decoded = d, directMaskResult = maskRes))
                            }
                        }
                        maybeEmitSlowSubBatchProgress(max(1, ((i + 1) * 2) / 3))
                    }

                    if (cancelled || !isSessionValid()) {
                        decodedBatch.forEach { d -> d.rawBitmap?.let { if (!isRobolectric && !it.isRecycled) it.recycle() } }
                        break
                    }

                    // Stage D: Process frames in this 30-frame batch with 2-3 CPU workers to keep RAM scratch tightly bounded
                    val stageDSemaphore = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(2, 3))
                    val completedBatch = coroutineScope {
                        plans.map { plan ->
                            async(Dispatchers.Default) {
                                stageDSemaphore.withPermit {
                                    val d = plan.decoded
                                if (d.skippedExisting) {
                                    d.rawBitmap?.let { if (!isRobolectric && !it.isRecycled) it.recycle() }
                                    return@async BatchCompletedFrame(
                                        frameIdx = d.frameIdx,
                                        alphaMask = plan.directMaskResult?.alphaMask,
                                        timing = null,
                                        frameTotalMs = 0f,
                                        frameDecodeMs = 0f,
                                        diskWriteMs = 0f,
                                        baked = false,
                                        skipped = !(isReversePass && d.frameIdx == anchorFrameIdx)
                                    )
                                }
                                val rawFrame = d.rawBitmap
                                if (rawFrame == null || rawFrame.isRecycled) {
                                    return@async BatchCompletedFrame(
                                        frameIdx = d.frameIdx,
                                        alphaMask = null,
                                        timing = null,
                                        frameTotalMs = 0f,
                                        frameDecodeMs = d.decodeMs,
                                        diskWriteMs = 0f,
                                        baked = false,
                                        skipped = false
                                    )
                                }
                                val workStartNs = System.nanoTime()
                                try {
                                    val fw = rawFrame.width.coerceAtLeast(1)
                                    val fh = rawFrame.height.coerceAtLeast(1)
                                    val maskRes = if (plan.directMaskResult != null) {
                                        plan.directMaskResult
                                    } else {
                                        val tRef0 = System.nanoTime()
                                        val refinedProb = CutoutOpticalFlowTracker.warpAndRefineProbabilityMask(
                                            baseProb = plan.baseProbSnapshot!!,
                                            flowFromBase = plan.flowFromBase!!,
                                            currBitmap = rawFrame,
                                            featherRadius = feather
                                        )
                                        val outAlpha = ByteArray(refinedProb.size)
                                        var sumX = 0.0
                                        var sumY = 0.0
                                        var fgW = 0.0
                                        var fgCnt = 0
                                        for (py in 0 until fh) {
                                            val row = py * fw
                                            for (px in 0 until fw) {
                                                val p = refinedProb[row + px]
                                                val a = when {
                                                    p <= 0.34f -> 0
                                                    p >= 0.66f -> 255
                                                    else -> {
                                                        val t = ((p - 0.34f) / 0.32f).coerceIn(0f, 1f)
                                                        val s = t * t * (3f - 2f * t)
                                                        (s * 255f).roundToInt().coerceIn(0, 255)
                                                    }
                                                }
                                                outAlpha[row + px] = a.toByte()
                                                if (a >= 96) {
                                                    val wt = a / 255.0
                                                    sumX += px * wt
                                                    sumY += py * wt
                                                    fgW += wt
                                                    fgCnt++
                                                }
                                            }
                                        }
                                        val prevWarpedAlpha = plan.prevEmaAlphaSnapshot?.let { baseAlpha ->
                                            CutoutOpticalFlowTracker.warpByteAlphaMask(baseAlpha, fw, fh, plan.flowFromBase)
                                        }
                                        val smoothedAlpha = CutoutOpticalFlowTracker.applyTemporalEmaBytes(
                                            prevWarped = prevWarpedAlpha,
                                            curr = outAlpha,
                                            prevWeight = 0.45f
                                        )
                                        val refMs = (System.nanoTime() - tRef0) / 1_000_000f
                                        val cov = fgCnt.toFloat() / max(1, fw * fh).toFloat()
                                        val cx = if (fgW > 1.0) ((sumX / fgW) / fw).toFloat().coerceIn(0.02f, 0.98f) else plan.fallbackCentroidX
                                        val cy = if (fgW > 1.0) ((sumY / fgW) / fh).toFloat().coerceIn(0.02f, 0.98f) else plan.fallbackCentroidY
                                        MediaPipeCutoutEngine.SegmentationMaskResult(
                                            width = fw,
                                            height = fh,
                                            alphaMask = smoothedAlpha,
                                            centroidX = cx,
                                            centroidY = cy,
                                            coverageFraction = cov,
                                            usedMediaPipeModel = false,
                                            averageIou = plan.fallbackIou,
                                            anyObjectLostOrOccluded = false,
                                            trackedObjectIds = plan.fallbackIds,
                                            timing = Sam2FrameTiming(
                                                encoderMs = 0f,
                                                decoderMs = 0f,
                                                memoryAttentionMs = 0f,
                                                memoryEncoderMs = 0f,
                                                refinementMs = refMs,
                                                acceleratorStatus = "BatchParallel_OpticalFlow"
                                            )
                                        )
                                    }

                                    val cutBmp = MediaPipeCutoutEngine.applyMaskToBitmap(
                                        sourceBitmap = rawFrame,
                                        maskResult = maskRes,
                                        actionMode = actionMode
                                    )
                                    if (d.frameIdx == 0) {
                                        val alphaStats = verifyRgbaTransparency(cutBmp)
                                        Log.d(
                                            "CutoutExecution",
                                            "video_rgba_verify clip=$clipId frame=0 res=${cutBmp.width}x${cutBmp.height} argb8888=${alphaStats.isArgb8888} transparent=${alphaStats.transparentPixels} opaque=${alphaStats.opaquePixels} coverage=${maskRes.coverageFraction}"
                                        )
                                    }
                                    if (!isRobolectric && !rawFrame.isRecycled) {
                                        rawFrame.recycle()
                                    }

                                    memoryFrameCache.put(memoryKey(clipId, signature, d.frameIdx), cutBmp)

                                    val diskWriteMs = withContext(Dispatchers.IO) {
                                        val tw0 = System.nanoTime()
                                        val outFile = if (useWebp) webpFrameFile(outDir, d.frameIdx) else frameFile(outDir, d.frameIdx)
                                        val tmpFile = File(outDir, "${outFile.name}.tmp")
                                        BufferedOutputStream(FileOutputStream(tmpFile), 65536).use { bos ->
                                            if (useWebp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                cutBmp.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 0, bos)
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
                                        (System.nanoTime() - tw0) / 1_000_000f
                                    }

                                    val frameTotalMs = (System.nanoTime() - workStartNs) / 1_000_000f
                                    BatchCompletedFrame(
                                        frameIdx = d.frameIdx,
                                        alphaMask = maskRes.alphaMask,
                                        timing = maskRes.timing,
                                        frameTotalMs = frameTotalMs,
                                        frameDecodeMs = d.decodeMs,
                                        diskWriteMs = diskWriteMs,
                                        baked = true,
                                        skipped = false
                                    )
                                } catch (t: Throwable) {
                                    if (!isRobolectric && !rawFrame.isRecycled) {
                                        rawFrame.recycle()
                                    }
                                    throw t
                                }
                                }
                            }
                        }.awaitAll()
                    }

                    for (comp in completedBatch) {
                        if (comp.skipped) {
                            skippedExistingCount++
                        } else if (comp.baked) {
                            bakedCount++
                            frameTotalMsList.add(comp.frameTotalMs)
                            sumFrameDecodeMs += comp.frameDecodeMs
                            sumDiskWriteMs += comp.diskWriteMs
                            comp.timing?.let { t ->
                                sumEncoderMs += t.encoderMs
                                sumDecoderMs += t.decoderMs
                                sumMemAttnMs += t.memoryAttentionMs
                                sumMemEncMs += t.memoryEncoderMs
                                sumRefineMs += t.refinementMs
                                observedAccelStatus = t.acceleratorStatus
                            }
                        }
                    }

                    val rt = Runtime.getRuntime()
                    val javaMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
                    val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024f * 1024f)
                    if (javaMb > peakJavaMb) peakJavaMb = javaMb
                    if (nativeMb > peakNativeMb) peakNativeMb = nativeMb

                    // Stage E: Emit milestone progress jump per completed batch (e.g. 0->30 or 0->20->30)
                    val doneProgress = (bakedCount + skippedExistingCount).coerceIn(0, totalFrames)
                    val pct = (doneProgress.toFloat() / totalFrames.toFloat()) * 100f
                    lastReportedProgress = doneProgress
                    lastProgressEmitNs = System.nanoTime()
                    onProgress(doneProgress, totalFrames, pct)

                    passCursor = passBatchEnd
                }
            }

            if (cancelled || !isSessionValid()) {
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
                    "frames=$totalDoneFrames/$totalFrames batchSize=$batchSize decoder=${stats.frameDecoderMode} accel=${stats.acceleratorStatus} " +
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
            runCatching { HighResCutoutMatting.clearThreadLocalScratch() }
            runCatching { CutoutOpticalFlowTracker.clearThreadLocalScratch() }
            runCatching { MediaPipeCutoutEngine.clearThreadLocalMaskBuffers() }
            runCatching { MediaPipeCutoutEngine.returnSessionAfterBake(context, cutoutSession, targetMode, engine) }
            runCatching { seqExtractor?.close() }
            runCatching { retriever?.release() }
        }
    }
}
