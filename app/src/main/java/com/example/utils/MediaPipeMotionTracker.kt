package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * MediaPipe & Computer Vision AI Motion Tracker for Face, Body, and Custom Object Tracking.
 * Integrates real MediaPipe FaceLandmarker and PoseLandmarker models,
 * frame-by-frame decoding with MediaMetadataRetriever, progressive live canvas updates,
 * strict subject identity continuity, and truthful confidence/tracking loss reporting.
 */
object MediaPipeMotionTracker {

    private const val TAG = "MediaPipeMotionTracker"
    private const val KERNEL_SIZE = 32
    private const val DYNAMIC_SEARCH_RADIUS = 40

    private fun safeRecycleRetrieverBitmap(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled && !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            bmp.recycle()
        }
    }

    data class TrackingResult(
        val frameIndex: Int,
        val timeSecs: Float,
        val timestampMs: Long,
        val targetX: Float,
        val targetY: Float,
        val confidence: Float,
        val isValid: Boolean,
        val isManual: Boolean = false,
        val isLost: Boolean = false,
        val label: String = ""
    )

    data class TrackerSession(
        val mode: String,
        val faceLandmarker: FaceLandmarker?,
        val poseLandmarker: PoseLandmarker?,
        val isReady: Boolean,
        val errorMessage: String? = null
    ) : AutoCloseable {
        override fun close() {
            try { faceLandmarker?.close() } catch (e: Exception) {}
            try { poseLandmarker?.close() } catch (e: Exception) {}
        }
    }

    data class AppearanceSignature(
        val histogram: FloatArray,
        val meanLuminance: Float = 0.5f,
        val width: Float = 0.1f,
        val height: Float = 0.1f
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AppearanceSignature) return false
            return histogram.contentEquals(other.histogram)
        }
        override fun hashCode(): Int = histogram.contentHashCode()
    }

    data class DetectionResult(
        val point: PointF,
        val confidence: Float,
        val appearance: AppearanceSignature? = null,
        val landmarkIndex: Int = -1,
        val anchorRelX: Float = 0f,
        val anchorRelY: Float = 0f,
        val bounds: RectF? = null,
        val candidateIndex: Int = 0
    )

    data class SubjectDetection(
        val normX: Float,
        val normY: Float,
        val confidence: Float,
        val timestampMs: Long,
        val mode: String,
        val landmarksCount: Int = 0,
        val appearance: AppearanceSignature? = null,
        val landmarkIndex: Int = -1,
        val anchorRelX: Float = 0f,
        val anchorRelY: Float = 0f
    )

    data class TrackedSubject(
        val normX: Float,
        val normY: Float,
        val confidence: Float,
        val velocityX: Float = 0f,
        val velocityY: Float = 0f,
        val timestampMs: Long = 0L,
        val consecutiveLosses: Int = 0,
        val lockedAppearance: AppearanceSignature? = null,
        val lockedLandmarkIndex: Int = -1,
        val anchorRelX: Float = 0f,
        val anchorRelY: Float = 0f
    )

    data class TrackingFrameOutput(
        val frameIndex: Int,
        val timeSecs: Float,
        val timestampMs: Long,
        val targetX: Float,
        val targetY: Float,
        val confidence: Float,
        val isValid: Boolean,
        val trackedSubject: TrackedSubject?,
        val updatedTemplate: TemplateKernel?,
        val lockedAppearance: AppearanceSignature? = null
    )

    /**
     * 32x32 template patch pixels and Gaussian center weights for drift-free feature tracking.
     */
    class TemplateKernel(
        val size: Int = KERNEL_SIZE,
        val pixels: IntArray = IntArray(size * size),
        val weights: FloatArray = FloatArray(size * size),
        var anchorLandmarkIndex: Int = -1,
        var anchorRelX: Float = 0f,
        var anchorRelY: Float = 0f
    )

    private val modelDownloadUrls = mapOf(
        "face_landmarker.task" to "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/latest/face_landmarker.task",
        "pose_landmarker_lite.task" to "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/latest/pose_landmarker_lite.task"
    )

    /**
     * Ensures model file is cached in filesDir (copying from assets if bundled, otherwise downloading on first use).
     * Never throws; returns empty string if offline/unavailable so initializeMotionTracker can fail gracefully.
     */
    private fun getOrCopyModelFile(context: Context, assetName: String, allowNetworkDownload: Boolean = true): String {
        val destFile = File(context.filesDir, assetName)
        if (destFile.exists() && destFile.length() > 10_000L) {
            return destFile.absolutePath
        }

        // 1. Optional asset fallback if a local model is bundled
        try {
            context.assets.open(assetName).use { input ->
                val tmp = File(context.filesDir, "$assetName.tmp")
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
                if (tmp.length() > 10_000L) {
                    if (destFile.exists()) destFile.delete()
                    tmp.renameTo(destFile)
                    Log.d(TAG, "Copied model $assetName from assets (${destFile.length()} bytes)")
                    return destFile.absolutePath
                } else {
                    tmp.delete()
                }
            }
        } catch (_: Exception) {
            // Expected when models are downloaded on first run instead of bundled in assets
        }

        if (!allowNetworkDownload) return ""

        // Fast fail when offline so Face/Body modes don't stall for 42s waiting on a socket timeout
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            if (cm != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                val net = cm.activeNetwork
                val caps = if (net != null) cm.getNetworkCapabilities(net) else null
                if (caps == null || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    Log.w(TAG, "Offline: skipping network download for $assetName")
                    return ""
                }
            }
        } catch (_: Throwable) {
            // If ConnectivityManager check isn't available or permitted, proceed to URL attempt
        }

        // 2. First-run download from official MediaPipe model URL
        val urlString = modelDownloadUrls[assetName] ?: return ""
        val tmpFile = File(context.filesDir, "$assetName.download.tmp")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
                if (tmpFile.exists() && tmpFile.length() > 10_000L) {
                    if (destFile.exists()) destFile.delete()
                    tmpFile.renameTo(destFile)
                    Log.d(TAG, "Downloaded model $assetName to ${destFile.absolutePath} (${destFile.length()} bytes)")
                    return destFile.absolutePath
                }
            }
            tmpFile.delete()
        } catch (e: Throwable) {
            Log.w(TAG, "Model download failed for $assetName (possibly offline): ${e.message}")
            try { tmpFile.delete() } catch (_: Exception) {}
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }

        return if (destFile.exists() && destFile.length() > 10_000L) destFile.absolutePath else ""
    }

    /**
     * PHASE 2.A: initializeMotionTracker
     * Loads and initializes the actual MediaPipe model (FaceLandmarker or PoseLandmarker).
     * Downloads model on first run if needed, and handles offline/network errors gracefully.
     */
    fun initializeMotionTracker(context: Context, mode: String): TrackerSession {
        var faceLandmarker: FaceLandmarker? = null
        var poseLandmarker: PoseLandmarker? = null
        var errorMessage: String? = null

        try {
            when (mode) {
                "Face" -> {
                    val modelPath = getOrCopyModelFile(context, "face_landmarker.task", allowNetworkDownload = true)
                    val modelFile = if (modelPath.isNotBlank()) File(modelPath) else null
                    if (modelFile == null || !modelFile.exists() || modelFile.length() <= 10_000L) {
                        return TrackerSession(
                            mode, null, null, isReady = false,
                            errorMessage = "Tracking model failed to initialize (Face): model unavailable offline. Connect once to download (~4 MB), or use Custom track."
                        )
                    }
                    val baseOptions = BaseOptions.builder()
                        .setModelAssetPath(modelFile.absolutePath)
                        .build()
                    val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                        .setBaseOptions(baseOptions)
                        .setRunningMode(RunningMode.IMAGE)
                        .setNumFaces(3)
                        .setMinFaceDetectionConfidence(0.35f)
                        .setMinFacePresenceConfidence(0.35f)
                        .setMinTrackingConfidence(0.35f)
                        .build()
                    faceLandmarker = FaceLandmarker.createFromOptions(context, options)
                    Log.d(TAG, "initializeMotionTracker: FaceLandmarker initialized successfully")
                }
                "Body" -> {
                    val modelPath = getOrCopyModelFile(context, "pose_landmarker_lite.task", allowNetworkDownload = true)
                    val modelFile = if (modelPath.isNotBlank()) File(modelPath) else null
                    if (modelFile == null || !modelFile.exists() || modelFile.length() <= 10_000L) {
                        return TrackerSession(
                            mode, null, null, isReady = false,
                            errorMessage = "Tracking model failed to initialize (Body): model unavailable offline. Connect once to download (~6 MB), or use Custom track."
                        )
                    }
                    val baseOptions = BaseOptions.builder()
                        .setModelAssetPath(modelFile.absolutePath)
                        .build()
                    val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(baseOptions)
                        .setRunningMode(RunningMode.IMAGE)
                        .setNumPoses(3)
                        .setMinPoseDetectionConfidence(0.35f)
                        .setMinPosePresenceConfidence(0.35f)
                        .setMinTrackingConfidence(0.35f)
                        .build()
                    poseLandmarker = PoseLandmarker.createFromOptions(context, options)
                    Log.d(TAG, "initializeMotionTracker: PoseLandmarker initialized successfully")
                }
                "Custom" -> {
                    try {
                        val modelPath = getOrCopyModelFile(context, "face_landmarker.task", allowNetworkDownload = false)
                        val modelFile = if (modelPath.isNotBlank()) File(modelPath) else null
                        if (modelFile != null && modelFile.exists() && modelFile.length() > 10_000L) {
                            val baseOptions = BaseOptions.builder()
                                .setModelAssetPath(modelFile.absolutePath)
                                .build()
                            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                                .setBaseOptions(baseOptions)
                                .setRunningMode(RunningMode.IMAGE)
                                .setNumFaces(2)
                                .setMinFaceDetectionConfidence(0.40f)
                                .build()
                            faceLandmarker = FaceLandmarker.createFromOptions(context, options)
                        }
                    } catch (e: Throwable) {
                        Log.d(TAG, "Optional face assistant for Custom mode skipped: ${e.message}")
                    }
                    Log.d(TAG, "initializeMotionTracker: Custom SAD Template Tracker ready")
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "initializeMotionTracker error for mode $mode: ${e.message}", e)
            errorMessage = e.message ?: "Failed to initialize MediaPipe model"
        }

        val isReady = when (mode) {
            "Face" -> faceLandmarker != null
            "Body" -> poseLandmarker != null
            "Custom" -> true
            else -> false
        }
        return TrackerSession(mode, faceLandmarker, poseLandmarker, isReady, errorMessage)
    }

    /**
     * Extracts a 32x32 pixel patch centered at (centerX, centerY).
     */
    /**
     * Extracts a 32x32 pixel patch centered at (centerX, centerY) with Gaussian center-weighting.
     */
    fun extractTemplate(bitmap: Bitmap, centerX: Int, centerY: Int, kernelSize: Int = KERNEL_SIZE): TemplateKernel {
        val kernel = TemplateKernel(kernelSize)
        val half = kernelSize / 2
        val startX = (centerX - half).coerceIn(0, max(0, bitmap.width - kernelSize))
        val startY = (centerY - half).coerceIn(0, max(0, bitmap.height - kernelSize))

        val endX = (startX + kernelSize).coerceAtMost(bitmap.width)
        val endY = (startY + kernelSize).coerceAtMost(bitmap.height)

        for (y in startY until endY) {
            val ty = y - startY
            for (x in startX until endX) {
                val tx = x - startX
                kernel.pixels[ty * kernelSize + tx] = bitmap.getPixel(x, y)
                val dx = (tx - half).toFloat() / half.toFloat()
                val dy = (ty - half).toFloat() / half.toFloat()
                val dist = hypot(dx, dy)
                kernel.weights[ty * kernelSize + tx] = (1.0f - 0.70f * dist).coerceIn(0.25f, 1.0f)
            }
        }
        return kernel
    }

    /**
     * Extracts an appearance color histogram and luminance signature for identity verification.
     */
    fun computeAppearanceSignature(
        bitmap: Bitmap,
        leftNorm: Float,
        topNorm: Float,
        rightNorm: Float,
        bottomNorm: Float
    ): AppearanceSignature {
        val bw = bitmap.width
        val bh = bitmap.height
        val x0 = (leftNorm * bw).toInt().coerceIn(0, bw - 1)
        val y0 = (topNorm * bh).toInt().coerceIn(0, bh - 1)
        val x1 = (rightNorm * bw).toInt().coerceIn(x0 + 1, bw)
        val y1 = (bottomNorm * bh).toInt().coerceIn(y0 + 1, bh)

        val hist = FloatArray(24) // 8 R + 8 G + 8 B bins
        var totalLum = 0.0
        var sampleCount = 0

        val stepX = max(1, (x1 - x0) / 16)
        val stepY = max(1, (y1 - y0) / 16)

        for (y in y0 until y1 step stepY) {
            for (x in x0 until x1 step stepX) {
                val p = bitmap.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)
                val rBin = (r / 32).coerceIn(0, 7)
                val gBin = (g / 32).coerceIn(0, 7)
                val bBin = (b / 32).coerceIn(0, 7)
                hist[rBin] += 1f
                hist[8 + gBin] += 1f
                hist[16 + bBin] += 1f
                totalLum += (r + g + b) / (3.0 * 255.0)
                sampleCount++
            }
        }

        if (sampleCount > 0) {
            for (i in 0 until 24) {
                hist[i] /= (sampleCount.toFloat() * 3f)
            }
        }

        val meanLum = if (sampleCount > 0) (totalLum / sampleCount).toFloat() else 0.5f
        return AppearanceSignature(
            histogram = hist,
            meanLuminance = meanLum,
            width = rightNorm - leftNorm,
            height = bottomNorm - topNorm
        )
    }

    /**
     * Compares two appearance signatures; returns 0.0 for identical to 1.0 for completely different.
     */
    fun compareAppearance(a: AppearanceSignature?, b: AppearanceSignature?): Float {
        if (a == null || b == null) return 0f
        var diff = 0f
        for (i in 0 until 24) {
            diff += abs(a.histogram[i] - b.histogram[i])
        }
        val histDiff = (diff * 0.5f).coerceIn(0f, 1f)
        val lumDiff = abs(a.meanLuminance - b.meanLuminance).coerceIn(0f, 1f)
        return histDiff * 0.75f + lumDiff * 0.25f
    }

    /**
     * 32x32 Zero-Mean Normalized SAD Template Matching with Gaussian center-weighting
     * and spatial proximity dampening. Anchored to reference template to eliminate drift to cheek, ear, or background.
     */
    fun matchTemplateWithPrediction(
        bitmap: Bitmap,
        template: TemplateKernel,
        currentX: Float,
        currentY: Float,
        velocityX: Float,
        velocityY: Float,
        searchRadius: Int = DYNAMIC_SEARCH_RADIUS
    ): Triple<Float, Float, Float> {
        val width = bitmap.width
        val height = bitmap.height
        val kernelSize = template.size
        val halfKernel = kernelSize / 2

        val predictedX = (currentX + velocityX * 0.75f).coerceIn(halfKernel.toFloat(), (width - halfKernel).toFloat())
        val predictedY = (currentY + velocityY * 0.75f).coerceIn(halfKernel.toFloat(), (height - halfKernel).toFloat())

        val tPixels = template.pixels
        val tWeights = template.weights

        // Template weighted luminance mean
        var tSumLum = 0.0
        var tWeightSum = 0.0
        for (i in 0 until (kernelSize * kernelSize)) {
            val p = tPixels[i]
            val w = tWeights[i]
            val lum = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3.0
            tSumLum += lum * w
            tWeightSum += w
        }
        val tMeanLum = if (tWeightSum > 0.0) tSumLum / tWeightSum else 128.0

        val speedPx = hypot(velocityX, velocityY)
        val effectiveSearchRadius = (searchRadius + (speedPx * 1.5f).toInt()).coerceIn(40, 85)

        val minScanX = max(halfKernel, (predictedX - effectiveSearchRadius).roundToInt())
        val maxScanX = min(width - halfKernel, (predictedX + effectiveSearchRadius).roundToInt())
        val minScanY = max(halfKernel, (predictedY - effectiveSearchRadius).roundToInt())
        val maxScanY = min(height - halfKernel, (predictedY + effectiveSearchRadius).roundToInt())

        // Pass 1: Coarse search (step = 2) for maximum speed
        var coarseBestX = predictedX.roundToInt()
        var coarseBestY = predictedY.roundToInt()
        var coarseMinScore = Double.MAX_VALUE

        for (sy in minScanY..maxScanY step 2) {
            val topY = sy - halfKernel
            for (sx in minScanX..maxScanX step 2) {
                val topX = sx - halfKernel

                var cSumLum = 0.0
                var cWeightSum = 0.0
                for (ty in 0 until kernelSize step 2) {
                    val frameY = topY + ty
                    val row = ty * kernelSize
                    for (tx in 0 until kernelSize step 2) {
                        val p = bitmap.getPixel(topX + tx, frameY)
                        val w = tWeights[row + tx]
                        cSumLum += ((Color.red(p) + Color.green(p) + Color.blue(p)) / 3.0) * w
                        cWeightSum += w
                    }
                }
                val cMeanLum = if (cWeightSum > 0.0) cSumLum / cWeightSum else 128.0
                val lumDiff = (cMeanLum - tMeanLum).toInt()

                var sumWeightedDiff = 0.0
                for (ty in 0 until kernelSize step 2) {
                    val frameY = topY + ty
                    val row = ty * kernelSize
                    for (tx in 0 until kernelSize step 2) {
                        val pFrame = bitmap.getPixel(topX + tx, frameY)
                        val pTemp = tPixels[row + tx]
                        val w = tWeights[row + tx]

                        val rDiff = abs((Color.red(pFrame) - lumDiff) - Color.red(pTemp))
                        val gDiff = abs((Color.green(pFrame) - lumDiff) - Color.green(pTemp))
                        val bDiff = abs((Color.blue(pFrame) - lumDiff) - Color.blue(pTemp))
                        sumWeightedDiff += (rDiff + gDiff + bDiff) * w
                    }
                }

                // Spatial penalty from anchor/predicted point to prevent drifting onto cheek/ear
                val distFromPred = hypot((sx - predictedX).toDouble(), (sy - predictedY).toDouble())
                val score = sumWeightedDiff * (1.0 + 0.15 * (distFromPred / effectiveSearchRadius.coerceAtLeast(1)))
                if (score < coarseMinScore) {
                    coarseMinScore = score
                    coarseBestX = sx
                    coarseBestY = sy
                }
            }
        }

        // Pass 2: Fine search around coarseBest (step = 1, radius 2)
        var optimalX = coarseBestX.toFloat()
        var optimalY = coarseBestY.toFloat()
        var fineMinScore = Double.MAX_VALUE

        val fineMinX = max(halfKernel, coarseBestX - 2)
        val fineMaxX = min(width - halfKernel, coarseBestX + 2)
        val fineMinY = max(halfKernel, coarseBestY - 2)
        val fineMaxY = min(height - halfKernel, coarseBestY + 2)

        for (sy in fineMinY..fineMaxY) {
            val topY = sy - halfKernel
            for (sx in fineMinX..fineMaxX) {
                val topX = sx - halfKernel

                var cSumLum = 0.0
                var cWeightSum = 0.0
                for (ty in 0 until kernelSize) {
                    val frameY = topY + ty
                    val row = ty * kernelSize
                    for (tx in 0 until kernelSize) {
                        val p = bitmap.getPixel(topX + tx, frameY)
                        val w = tWeights[row + tx]
                        cSumLum += ((Color.red(p) + Color.green(p) + Color.blue(p)) / 3.0) * w
                        cWeightSum += w
                    }
                }
                val cMeanLum = if (cWeightSum > 0.0) cSumLum / cWeightSum else 128.0
                val lumDiff = (cMeanLum - tMeanLum).toInt()

                var sumWeightedDiff = 0.0
                for (ty in 0 until kernelSize) {
                    val frameY = topY + ty
                    val row = ty * kernelSize
                    for (tx in 0 until kernelSize) {
                        val pFrame = bitmap.getPixel(topX + tx, frameY)
                        val pTemp = tPixels[row + tx]
                        val w = tWeights[row + tx]

                        val rDiff = abs((Color.red(pFrame) - lumDiff) - Color.red(pTemp))
                        val gDiff = abs((Color.green(pFrame) - lumDiff) - Color.green(pTemp))
                        val bDiff = abs((Color.blue(pFrame) - lumDiff) - Color.blue(pTemp))
                        sumWeightedDiff += (rDiff + gDiff + bDiff) * w
                    }
                }

                val distFromPred = hypot((sx - predictedX).toDouble(), (sy - predictedY).toDouble())
                val score = sumWeightedDiff * (1.0 + 0.15 * (distFromPred / effectiveSearchRadius.coerceAtLeast(1)))
                if (score < fineMinScore) {
                    fineMinScore = score
                    optimalX = sx.toFloat()
                    optimalY = sy.toFloat()
                }
            }
        }

        val maxPossibleDiff = (kernelSize * kernelSize) * 255.0 * 3.0
        val confidence = if (maxPossibleDiff > 0.0) (1.0 - (fineMinScore / maxPossibleDiff)).coerceIn(0.0, 1.0).toFloat() else 1f

        return Triple(optimalX, optimalY, confidence)
    }

    /**
     * Real MediaPipe Face Detection:
     * - Uses canonical nose tip (Landmark 1) for nose tracking target.
     * - Uses face bounding box center or facial landmarks for face center tracking target.
     * - Preserves specific landmark location without drifting to cheek or ear.
     * - Returns null if no face is detected (never fabricates dummy detections).
     */
    /**
     * Real MediaPipe Face Detection:
     * - Uses canonical nose tip (Landmark 1) for nose tracking target.
     * - Uses face bounding box center or facial landmarks for face center tracking target.
     * - Multi-cue cost: distance, appearance signature, and scale consistency.
     * - Strictly prevents hopping to other faces or background features.
     */
    fun detectFaceCenterWithMediaPipe(
        bitmap: Bitmap,
        faceLandmarker: FaceLandmarker?,
        targetNormX: Float,
        targetNormY: Float,
        targetedLandmarkIndex: Int = -1,
        lockedAppearance: AppearanceSignature? = null
    ): DetectionResult? {
        if (faceLandmarker == null) return null
        try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = faceLandmarker.detect(mpImage)
            val allFaces = result.faceLandmarks()

            if (allFaces.isEmpty()) {
                return null
            }

            var bestCost = Float.MAX_VALUE
            var bestTarget: PointF? = null
            var bestConfidence = 0.90f
            var bestAppearance: AppearanceSignature? = null
            var bestLandmarkIdx = targetedLandmarkIndex

            for (face in allFaces) {
                if (face.size < 10) continue

                val minX = face.minOf { it.x() }.coerceIn(0f, 1f)
                val maxX = face.maxOf { it.x() }.coerceIn(0f, 1f)
                val minY = face.minOf { it.y() }.coerceIn(0f, 1f)
                val maxY = face.maxOf { it.y() }.coerceIn(0f, 1f)
                val faceW = maxX - minX
                val faceH = maxY - minY
                if (faceW < 0.03f || faceH < 0.03f) continue

                val noseLm = if (1 in face.indices) face[1] else face[0]
                val noseX = noseLm.x()
                val noseY = noseLm.y()

                val chosenPoint: PointF
                val chosenLmIdx: Int
                if (targetedLandmarkIndex in face.indices) {
                    val lm = face[targetedLandmarkIndex]
                    chosenPoint = PointF(lm.x().coerceIn(0.02f, 0.98f), lm.y().coerceIn(0.02f, 0.98f))
                    chosenLmIdx = targetedLandmarkIndex
                } else {
                    val distToNose = hypot(noseX - targetNormX, noseY - targetNormY)
                    if (distToNose <= 0.18f) {
                        chosenPoint = PointF(noseX.coerceIn(0.02f, 0.98f), noseY.coerceIn(0.02f, 0.98f))
                        chosenLmIdx = 1
                    } else {
                        var closestIdx = 1
                        var minLmDist = Float.MAX_VALUE
                        for (idx in face.indices) {
                            val lm = face[idx]
                            val d = hypot(lm.x() - targetNormX, lm.y() - targetNormY)
                            if (d < minLmDist) {
                                minLmDist = d
                                closestIdx = idx
                            }
                        }
                        chosenLmIdx = closestIdx
                        val chosen = face[closestIdx]
                        chosenPoint = PointF(chosen.x().coerceIn(0.02f, 0.98f), chosen.y().coerceIn(0.02f, 0.98f))
                    }
                }

                val candAppearance = computeAppearanceSignature(bitmap, minX, minY, maxX, maxY)
                val appearanceDiff = compareAppearance(lockedAppearance, candAppearance)
                val dist = hypot(chosenPoint.x - targetNormX, chosenPoint.y - targetNormY)

                val scaleDiff = if (lockedAppearance != null) {
                    abs(faceW - lockedAppearance.width) / lockedAppearance.width.coerceAtLeast(0.05f)
                } else 0f

                val cost = dist + 0.40f * appearanceDiff + 0.15f * scaleDiff.coerceAtMost(1.5f)

                // Reject candidate if it is clearly a different person (distance jump + appearance mismatch)
                if (lockedAppearance != null && dist > 0.35f && appearanceDiff > 0.55f) {
                    continue
                }

                if (cost < bestCost) {
                    bestCost = cost
                    bestTarget = chosenPoint
                    bestConfidence = (0.96f - (appearanceDiff * 0.25f)).coerceIn(0.50f, 0.96f)
                    bestAppearance = candAppearance
                    bestLandmarkIdx = chosenLmIdx
                }
            }

            return if (bestTarget != null) DetectionResult(bestTarget, bestConfidence, bestAppearance, landmarkIndex = bestLandmarkIdx) else null
        } catch (e: Exception) {
            Log.w(TAG, "MediaPipe FaceLandmarker detect exception: ${e.message}")
            return null
        }
    }

    /**
     * Real MediaPipe Pose (Body) Detection:
     * Validates detected poses, computes torso centroid (shoulders + hips) or upper body centroid.
     * Incorporates appearance verification and fixed anchor offsets to strictly prevent jumping to nearby people or body joints.
     */
    fun detectBodyCenterWithMediaPipe(
        bitmap: Bitmap,
        poseLandmarker: PoseLandmarker?,
        targetNormX: Float,
        targetNormY: Float,
        lockedAppearance: AppearanceSignature? = null,
        anchorRelX: Float = 0f,
        anchorRelY: Float = 0f
    ): DetectionResult? {
        if (poseLandmarker == null) return null
        try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = poseLandmarker.detect(mpImage)
            val allPoses = result.landmarks()

            if (allPoses.isEmpty()) {
                return null
            }

            var bestCost = Float.MAX_VALUE
            var bestCenter: PointF? = null
            var bestConfidence = 0.90f
            var bestAppearance: AppearanceSignature? = null
            var bestRelX = anchorRelX
            var bestRelY = anchorRelY

            for (pose in allPoses) {
                if (pose.size < 25) continue

                val lShoulder = pose[11]
                val rShoulder = pose[12]
                val lHip = pose[23]
                val rHip = pose[24]

                val torsoX: Float
                val torsoY: Float

                if (lHip.y() <= 1.05f && rHip.y() <= 1.05f) {
                    torsoX = (lShoulder.x() + rShoulder.x() + lHip.x() + rHip.x()) / 4f
                    torsoY = (lShoulder.y() + rShoulder.y() + lHip.y() + rHip.y()) / 4f
                } else {
                    torsoX = (lShoulder.x() + rShoulder.x()) / 2f
                    val shoulderSpan = abs(rShoulder.x() - lShoulder.x()).coerceAtLeast(0.05f)
                    torsoY = ((lShoulder.y() + rShoulder.y()) / 2f + shoulderSpan * 0.45f).coerceIn(0.05f, 0.95f)
                }

                val currRelX = if (anchorRelX != 0f || anchorRelY != 0f) anchorRelX else (targetNormX - torsoX).coerceIn(-0.35f, 0.35f)
                val currRelY = if (anchorRelX != 0f || anchorRelY != 0f) anchorRelY else (targetNormY - torsoY).coerceIn(-0.35f, 0.35f)
                val chosenPoint = PointF((torsoX + currRelX).coerceIn(0.02f, 0.98f), (torsoY + currRelY).coerceIn(0.02f, 0.98f))

                val minX = minOf(lShoulder.x(), rShoulder.x(), lHip.x(), rHip.x()).coerceIn(0f, 1f)
                val maxX = maxOf(lShoulder.x(), rShoulder.x(), lHip.x(), rHip.x()).coerceIn(0f, 1f)
                val minY = minOf(lShoulder.y(), rShoulder.y(), lHip.y(), rHip.y()).coerceIn(0f, 1f)
                val maxY = maxOf(lShoulder.y(), rShoulder.y(), lHip.y(), rHip.y()).coerceIn(0f, 1f)
                val torsoW = (maxX - minX).coerceAtLeast(0.06f)
                val torsoH = (maxY - minY).coerceAtLeast(0.06f)

                val candAppearance = computeAppearanceSignature(bitmap, minX, minY, (minX + torsoW).coerceAtMost(1f), (minY + torsoH).coerceAtMost(1f))
                val appearanceDiff = compareAppearance(lockedAppearance, candAppearance)
                val dist = hypot(torsoX - targetNormX, torsoY - targetNormY)

                val scaleDiff = if (lockedAppearance != null) {
                    abs(torsoW - lockedAppearance.width) / lockedAppearance.width.coerceAtLeast(0.05f)
                } else 0f

                val cost = dist + 0.40f * appearanceDiff + 0.15f * scaleDiff.coerceAtMost(1.5f)

                if (lockedAppearance != null && dist > 0.40f && appearanceDiff > 0.60f) {
                    continue
                }

                if (cost < bestCost) {
                    bestCost = cost
                    bestCenter = chosenPoint
                    bestConfidence = (0.94f - (appearanceDiff * 0.25f)).coerceIn(0.50f, 0.94f)
                    bestAppearance = candAppearance
                    bestRelX = currRelX
                    bestRelY = currRelY
                }
            }

            return if (bestCenter != null) DetectionResult(bestCenter, bestConfidence, bestAppearance, anchorRelX = bestRelX, anchorRelY = bestRelY) else null
        } catch (e: Exception) {
            Log.w(TAG, "MediaPipe PoseLandmarker detect exception: ${e.message}")
            return null
        }
    }

    /**
     * Detects all visible faces in the given frame using MediaPipe FaceLandmarker,
     * returning candidates with normalized coordinates and bounding boxes.
     */
    fun detectAllFacesWithMediaPipe(
        bitmap: Bitmap,
        faceLandmarker: FaceLandmarker?
    ): List<DetectionResult> {
        if (faceLandmarker == null) return emptyList()
        try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = faceLandmarker.detect(mpImage)
            val allFaces = result.faceLandmarks()
            if (allFaces.isEmpty()) return emptyList()

            val candidates = mutableListOf<DetectionResult>()
            for ((idx, face) in allFaces.withIndex()) {
                if (face.size < 10) continue
                val minX = face.minOf { it.x() }.coerceIn(0f, 1f)
                val maxX = face.maxOf { it.x() }.coerceIn(0f, 1f)
                val minY = face.minOf { it.y() }.coerceIn(0f, 1f)
                val maxY = face.maxOf { it.y() }.coerceIn(0f, 1f)
                val faceW = maxX - minX
                val faceH = maxY - minY
                if (faceW < 0.03f || faceH < 0.03f) continue

                val noseLm = if (1 in face.indices) face[1] else face[0]
                val pt = PointF(noseLm.x().coerceIn(0.02f, 0.98f), noseLm.y().coerceIn(0.02f, 0.98f))
                val app = computeAppearanceSignature(bitmap, minX, minY, maxX, maxY)
                candidates.add(
                    DetectionResult(
                        point = pt,
                        confidence = 0.95f,
                        appearance = app,
                        landmarkIndex = 1,
                        bounds = RectF(minX, minY, maxX, maxY),
                        candidateIndex = idx
                    )
                )
            }
            return candidates
        } catch (e: Exception) {
            Log.w(TAG, "MediaPipe FaceLandmarker all detect exception: ${e.message}")
            return emptyList()
        }
    }

    /**
     * Detects all visible human bodies in the given frame using MediaPipe PoseLandmarker,
     * returning candidates with torso centroids and bounding boxes.
     */
    fun detectAllBodiesWithMediaPipe(
        bitmap: Bitmap,
        poseLandmarker: PoseLandmarker?
    ): List<DetectionResult> {
        if (poseLandmarker == null) return emptyList()
        try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = poseLandmarker.detect(mpImage)
            val allPoses = result.landmarks()
            if (allPoses.isEmpty()) return emptyList()

            val candidates = mutableListOf<DetectionResult>()
            for ((idx, pose) in allPoses.withIndex()) {
                if (pose.size < 25) continue
                val lShoulder = pose[11]
                val rShoulder = pose[12]
                val lHip = pose[23]
                val rHip = pose[24]

                val torsoX: Float
                val torsoY: Float

                if (lHip.y() <= 1.05f && rHip.y() <= 1.05f) {
                    torsoX = (lShoulder.x() + rShoulder.x() + lHip.x() + rHip.x()) / 4f
                    torsoY = (lShoulder.y() + rShoulder.y() + lHip.y() + rHip.y()) / 4f
                } else {
                    torsoX = (lShoulder.x() + rShoulder.x()) / 2f
                    val shoulderSpan = abs(rShoulder.x() - lShoulder.x()).coerceAtLeast(0.05f)
                    torsoY = ((lShoulder.y() + rShoulder.y()) / 2f + shoulderSpan * 0.45f).coerceIn(0.05f, 0.95f)
                }

                val minX = minOf(lShoulder.x(), rShoulder.x(), lHip.x(), rHip.x()).coerceIn(0f, 1f)
                val maxX = maxOf(lShoulder.x(), rShoulder.x(), lHip.x(), rHip.x()).coerceIn(0f, 1f)
                val minY = minOf(lShoulder.y(), rShoulder.y(), lHip.y(), rHip.y()).coerceIn(0f, 1f)
                val maxY = maxOf(lShoulder.y(), rShoulder.y(), lHip.y(), rHip.y()).coerceIn(0f, 1f)
                val torsoW = (maxX - minX).coerceAtLeast(0.06f)
                val torsoH = (maxY - minY).coerceAtLeast(0.06f)

                val pt = PointF(torsoX.coerceIn(0.02f, 0.98f), torsoY.coerceIn(0.02f, 0.98f))
                val app = computeAppearanceSignature(bitmap, minX, minY, (minX + torsoW).coerceAtMost(1f), (minY + torsoH).coerceAtMost(1f))
                candidates.add(
                    DetectionResult(
                        point = pt,
                        confidence = 0.92f,
                        appearance = app,
                        bounds = RectF(minX, minY, maxOf(minX + 0.04f, maxX).coerceAtMost(1f), maxOf(minY + 0.04f, maxY).coerceAtMost(1f)),
                        candidateIndex = idx
                    )
                )
            }
            return candidates
        } catch (e: Exception) {
            Log.w(TAG, "MediaPipe PoseLandmarker all detect exception: ${e.message}")
            return emptyList()
        }
    }

    /**
     * PHASE 2.B: detectSubject
     * Runs real MediaPipe inference on the supplied video frame.
     * In Body mode, returns valid pose landmarks and torso/chest center with appearance verification.
     * In Face mode, returns facial landmarks and anatomical face center with appearance verification.
     * In Custom mode, uses genuine 32x32 SAD template matching with velocity prediction and appearance check.
     */
    fun detectSubject(
        videoFrame: Bitmap,
        mode: String,
        timestampMs: Long,
        session: TrackerSession,
        currentAimNormX: Float,
        currentAimNormY: Float,
        templateKernel: TemplateKernel? = null,
        velocityNormX: Float = 0f,
        velocityNormY: Float = 0f,
        lockedAppearance: AppearanceSignature? = null,
        lockedLandmarkIndex: Int = -1,
        anchorRelX: Float = 0f,
        anchorRelY: Float = 0f
    ): SubjectDetection? {
        if (!session.isReady) return null

        when (mode) {
            "Face" -> {
                val det = detectFaceCenterWithMediaPipe(
                    bitmap = videoFrame,
                    faceLandmarker = session.faceLandmarker,
                    targetNormX = currentAimNormX,
                    targetNormY = currentAimNormY,
                    targetedLandmarkIndex = lockedLandmarkIndex,
                    lockedAppearance = lockedAppearance
                )
                return det?.let {
                    SubjectDetection(
                        normX = it.point.x,
                        normY = it.point.y,
                        confidence = it.confidence,
                        timestampMs = timestampMs,
                        mode = "Face",
                        landmarksCount = 478,
                        appearance = it.appearance,
                        landmarkIndex = it.landmarkIndex
                    )
                }
            }
            "Body" -> {
                val det = detectBodyCenterWithMediaPipe(
                    bitmap = videoFrame,
                    poseLandmarker = session.poseLandmarker,
                    targetNormX = currentAimNormX,
                    targetNormY = currentAimNormY,
                    lockedAppearance = lockedAppearance,
                    anchorRelX = anchorRelX,
                    anchorRelY = anchorRelY
                )
                return det?.let {
                    SubjectDetection(
                        normX = it.point.x,
                        normY = it.point.y,
                        confidence = it.confidence,
                        timestampMs = timestampMs,
                        mode = "Body",
                        landmarksCount = 33,
                        appearance = it.appearance,
                        anchorRelX = it.anchorRelX,
                        anchorRelY = it.anchorRelY
                    )
                }
            }
            "Custom" -> {
                if (templateKernel == null) {
                    val app = computeAppearanceSignature(
                        videoFrame,
                        (currentAimNormX - 0.05f).coerceAtLeast(0f),
                        (currentAimNormY - 0.05f).coerceAtLeast(0f),
                        (currentAimNormX + 0.05f).coerceAtMost(1f),
                        (currentAimNormY + 0.05f).coerceAtMost(1f)
                    )
                    return SubjectDetection(
                        normX = currentAimNormX,
                        normY = currentAimNormY,
                        confidence = 0.95f,
                        timestampMs = timestampMs,
                        mode = "Custom",
                        appearance = app
                    )
                }

                var predictedAimNormX = currentAimNormX
                var predictedAimNormY = currentAimNormY
                if (templateKernel.anchorLandmarkIndex >= 0 && session.faceLandmarker != null) {
                    val faceDet = detectFaceCenterWithMediaPipe(
                        bitmap = videoFrame,
                        faceLandmarker = session.faceLandmarker,
                        targetNormX = currentAimNormX,
                        targetNormY = currentAimNormY,
                        targetedLandmarkIndex = templateKernel.anchorLandmarkIndex,
                        lockedAppearance = lockedAppearance
                    )
                    if (faceDet != null) {
                        predictedAimNormX = (faceDet.point.x + templateKernel.anchorRelX).coerceIn(0.05f, 0.95f)
                        predictedAimNormY = (faceDet.point.y + templateKernel.anchorRelY).coerceIn(0.05f, 0.95f)
                    }
                }

                val bw = videoFrame.width
                val bh = videoFrame.height
                val currentPxX = predictedAimNormX * bw
                val currentPxY = predictedAimNormY * bh
                val velPxX = velocityNormX * bw
                val velPxY = velocityNormY * bh

                val (optPxX, optPxY, conf) = matchTemplateWithPrediction(
                    bitmap = videoFrame,
                    template = templateKernel,
                    currentX = currentPxX,
                    currentY = currentPxY,
                    velocityX = velPxX,
                    velocityY = velPxY,
                    searchRadius = DYNAMIC_SEARCH_RADIUS
                )

                if (conf >= 0.38f) {
                    val normX = (optPxX / bw).coerceIn(0.05f, 0.95f)
                    val normY = (optPxY / bh).coerceIn(0.05f, 0.95f)
                    val candApp = computeAppearanceSignature(
                        videoFrame,
                        (normX - 0.04f).coerceAtLeast(0f),
                        (normY - 0.04f).coerceAtLeast(0f),
                        (normX + 0.04f).coerceAtMost(1f),
                        (normY + 0.04f).coerceAtMost(1f)
                    )
                    val appDiff = compareAppearance(lockedAppearance, candApp)
                    if (lockedAppearance != null && appDiff > 0.65f) {
                        return null
                    }
                    return SubjectDetection(
                        normX = normX,
                        normY = normY,
                        confidence = (conf - appDiff * 0.2f).coerceIn(0.40f, 1f),
                        timestampMs = timestampMs,
                        mode = "Custom",
                        appearance = candApp
                    )
                } else {
                    return null
                }
            }
            else -> return null
        }
    }

    /**
     * PHASE 2.C: associateTrackedSubject
     * Associates detection with previously tracked subject using velocity-adaptive continuity.
     * Prevents arbitrary jumping between people while preserving fast motion without artificial delay.
     */
    fun associateTrackedSubject(
        detection: SubjectDetection?,
        previousTrack: TrackedSubject?,
        maxMovementThreshold: Float = 0.45f
    ): TrackedSubject? {
        if (detection == null) {
            if (previousTrack == null) return null
            val lossCount = previousTrack.consecutiveLosses + 1
            val decay = 0.88f
            val coastedX = (previousTrack.normX + previousTrack.velocityX * decay).coerceIn(0.05f, 0.95f)
            val coastedY = (previousTrack.normY + previousTrack.velocityY * decay).coerceIn(0.05f, 0.95f)
            return previousTrack.copy(
                normX = coastedX,
                normY = coastedY,
                confidence = previousTrack.confidence * 0.85f,
                velocityX = previousTrack.velocityX * decay,
                velocityY = previousTrack.velocityY * decay,
                consecutiveLosses = lossCount
            )
        }

        if (previousTrack == null) {
            return TrackedSubject(
                normX = detection.normX,
                normY = detection.normY,
                confidence = detection.confidence,
                velocityX = 0f,
                velocityY = 0f,
                timestampMs = detection.timestampMs,
                consecutiveLosses = 0,
                lockedAppearance = detection.appearance,
                lockedLandmarkIndex = detection.landmarkIndex,
                anchorRelX = detection.anchorRelX,
                anchorRelY = detection.anchorRelY
            )
        }

        // Velocity prediction to avoid rejecting rapid intentional movements
        val predictedX = previousTrack.normX + previousTrack.velocityX
        val predictedY = previousTrack.normY + previousTrack.velocityY
        val distFromPred = hypot(detection.normX - predictedX, detection.normY - predictedY)
        val currentSpeed = hypot(previousTrack.velocityX, previousTrack.velocityY)
        val effectiveThreshold = max(maxMovementThreshold, currentSpeed * 2.5f)

        if (distFromPred > effectiveThreshold) {
            Log.w(TAG, "Rejected candidate jump: distance $distFromPred > threshold $effectiveThreshold")
            val lossCount = previousTrack.consecutiveLosses + 1
            val decay = 0.88f
            val coastedX = (previousTrack.normX + previousTrack.velocityX * decay).coerceIn(0.05f, 0.95f)
            val coastedY = (previousTrack.normY + previousTrack.velocityY * decay).coerceIn(0.05f, 0.95f)
            return previousTrack.copy(
                normX = coastedX,
                normY = coastedY,
                confidence = previousTrack.confidence * 0.85f,
                velocityX = previousTrack.velocityX * decay,
                velocityY = previousTrack.velocityY * decay,
                consecutiveLosses = lossCount
            )
        }

        // Direct ground truth response with light jitter filtering (no lag accumulation)
        val isFastMovement = distFromPred > 0.04f
        val alpha = if (isFastMovement) 0.95f else 0.88f
        val smoothedX = ((1f - alpha) * previousTrack.normX + alpha * detection.normX).coerceIn(0.02f, 0.98f)
        val smoothedY = ((1f - alpha) * previousTrack.normY + alpha * detection.normY).coerceIn(0.02f, 0.98f)

        // Velocity clamping to prevent single-frame spike explosions
        val maxVel = 0.10f
        val rawVelX = smoothedX - previousTrack.normX
        val rawVelY = smoothedY - previousTrack.normY
        val velX = rawVelX.coerceIn(-maxVel, maxVel)
        val velY = rawVelY.coerceIn(-maxVel, maxVel)

        return TrackedSubject(
            normX = smoothedX,
            normY = smoothedY,
            confidence = detection.confidence,
            velocityX = velX,
            velocityY = velY,
            timestampMs = detection.timestampMs,
            consecutiveLosses = 0,
            lockedAppearance = previousTrack.lockedAppearance ?: detection.appearance,
            lockedLandmarkIndex = if (previousTrack.lockedLandmarkIndex >= 0) previousTrack.lockedLandmarkIndex else detection.landmarkIndex,
            anchorRelX = if (previousTrack.anchorRelX != 0f) previousTrack.anchorRelX else detection.anchorRelX,
            anchorRelY = if (previousTrack.anchorRelY != 0f) previousTrack.anchorRelY else detection.anchorRelY
        )
    }

    /**
     * PHASE 2.D: processTrackingFrame
     * Seeks or decodes the actual video frame at the requested presentation timestamp.
     * Runs detectSubject, associates detection, and outputs tracking results without dummy data.
     */
    fun processTrackingFrame(
        context: Context,
        retriever: MediaMetadataRetriever?,
        timestampUs: Long,
        frameIndex: Int,
        timeSecs: Float,
        mode: String,
        session: TrackerSession,
        previousTrack: TrackedSubject?,
        referenceTemplate: TemplateKernel?,
        initialAimNormX: Float,
        initialAimNormY: Float,
        lockedAppearance: AppearanceSignature? = null
    ): TrackingFrameOutput {
        var frameBitmap: Bitmap? = null
        if (retriever != null) {
            try {
                val vidW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
                val vidH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (trueW, trueH) = if (rot == 90 || rot == 270) Pair(vidH, vidW) else Pair(vidW, vidH)
                val maxD = max(trueW, trueH).coerceAtLeast(1)
                val sScale = 480f / maxD
                val targetW = (trueW * sScale).roundToInt().coerceAtLeast(32)
                val targetH = (trueH * sScale).roundToInt().coerceAtLeast(32)

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    frameBitmap = retriever.getScaledFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH)
                }
                if (frameBitmap == null) {
                    val raw = retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (raw != null) {
                        frameBitmap = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
                        if (frameBitmap != raw) safeRecycleRetrieverBitmap(raw)
                    }
                }
            } catch (e: Exception) {
                frameBitmap = null
            }
        }

        val scaledBitmap = frameBitmap

        val timestampMs = timestampUs / 1000L
        val currentAimX = previousTrack?.normX ?: initialAimNormX
        val currentAimY = previousTrack?.normY ?: initialAimNormY
        val velX = previousTrack?.velocityX ?: 0f
        val velY = previousTrack?.velocityY ?: 0f
        val effectiveLockedApp = lockedAppearance ?: previousTrack?.lockedAppearance
        var outLockedApp = effectiveLockedApp

        var updatedTrack: TrackedSubject? = null
        var isValid = false
        var outX = currentAimX
        var outY = currentAimY
        var confidence = 0f
        var outputTemplate = referenceTemplate

        if (scaledBitmap != null) {
            // In Custom mode at Frame 0, extract initial reference template
            if (mode == "Custom" && referenceTemplate == null) {
                val cx = (initialAimNormX * scaledBitmap.width).roundToInt()
                val cy = (initialAimNormY * scaledBitmap.height).roundToInt()
                val tmpl = extractTemplate(scaledBitmap, cx, cy, KERNEL_SIZE)
                if (session.faceLandmarker != null) {
                    try {
                        val mpImg = BitmapImageBuilder(scaledBitmap).build()
                        val res = session.faceLandmarker.detect(mpImg)
                        val faces = res.faceLandmarks()
                        if (faces.isNotEmpty()) {
                            val face = faces[0]
                            val noseLm = if (1 in face.indices) face[1] else face[0]
                            val distToNose = hypot(noseLm.x() - initialAimNormX, noseLm.y() - initialAimNormY)
                            if (distToNose < 0.16f) {
                                tmpl.anchorLandmarkIndex = 1
                                tmpl.anchorRelX = initialAimNormX - noseLm.x()
                                tmpl.anchorRelY = initialAimNormY - noseLm.y()
                            } else {
                                var closestIdx = -1
                                var minD = Float.MAX_VALUE
                                for (idx in face.indices) {
                                    val lm = face[idx]
                                    val d = hypot(lm.x() - initialAimNormX, lm.y() - initialAimNormY)
                                    if (d < minD) {
                                        minD = d
                                        closestIdx = idx
                                    }
                                }
                                if (minD < 0.20f && closestIdx >= 0) {
                                    val lm = face[closestIdx]
                                    tmpl.anchorLandmarkIndex = closestIdx
                                    tmpl.anchorRelX = initialAimNormX - lm.x()
                                    tmpl.anchorRelY = initialAimNormY - lm.y()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "Frame 0 face anchor check skipped: ${e.message}")
                    }
                }
                outputTemplate = tmpl
            }

            val detection = detectSubject(
                videoFrame = scaledBitmap,
                mode = mode,
                timestampMs = timestampMs,
                session = session,
                currentAimNormX = currentAimX,
                currentAimNormY = currentAimY,
                templateKernel = outputTemplate,
                velocityNormX = velX,
                velocityNormY = velY,
                lockedAppearance = effectiveLockedApp,
                lockedLandmarkIndex = previousTrack?.lockedLandmarkIndex ?: -1,
                anchorRelX = previousTrack?.anchorRelX ?: 0f,
                anchorRelY = previousTrack?.anchorRelY ?: 0f
            )

            if (outLockedApp == null && detection?.appearance != null) {
                outLockedApp = detection.appearance
            }

            updatedTrack = associateTrackedSubject(
                detection = detection,
                previousTrack = previousTrack,
                maxMovementThreshold = if (mode == "Body") 0.45f else 0.40f
            )

            if (updatedTrack != null && updatedTrack.consecutiveLosses <= 3) {
                isValid = true
                outX = updatedTrack.normX
                outY = updatedTrack.normY
                confidence = updatedTrack.confidence
            } else {
                isValid = false
                outX = updatedTrack?.normX ?: outX
                outY = updatedTrack?.normY ?: outY
                confidence = updatedTrack?.confidence ?: 0f
            }

            if (scaledBitmap != frameBitmap) {
                safeRecycleRetrieverBitmap(scaledBitmap)
            }
            safeRecycleRetrieverBitmap(frameBitmap)
        }

        return TrackingFrameOutput(
            frameIndex = frameIndex,
            timeSecs = timeSecs,
            timestampMs = timestampMs,
            targetX = outX,
            targetY = outY,
            confidence = confidence,
            isValid = isValid,
            trackedSubject = if (updatedTrack != null && updatedTrack.consecutiveLosses <= 6) updatedTrack else null,
            updatedTemplate = outputTemplate,
            lockedAppearance = outLockedApp
        )
    }

    /**
     * Executes HTML Motion Tracker template matching on a frame with velocity prediction,
     * dynamic search window, and adaptive template update.
     * Matches the standalone HTML Motion Tracker algorithm:
     * - dynamicSearchRadius = 40
     * - Coarse-to-fine Sum of Absolute Differences (SAD) across RGB bytes
     * - Minimum absolute error displacement search
     */
    fun matchHtmlTemplate(
        framePixels: IntArray,
        width: Int,
        height: Int,
        templatePixels: IntArray,
        kernelSize: Int,
        currentTrackX: Float,
        currentTrackY: Float,
        lastVelX: Float,
        lastVelY: Float,
        searchRadius: Int = DYNAMIC_SEARCH_RADIUS
    ): Triple<Float, Float, Float> {
        val predictedCenterX = currentTrackX + lastVelX
        val predictedCenterY = currentTrackY + lastVelY

        val halfK = kernelSize / 2
        val minScanX = max(halfK, (predictedCenterX - searchRadius).roundToInt())
        val maxScanX = min(width - halfK, (predictedCenterX + searchRadius).roundToInt())
        val minScanY = max(halfK, (predictedCenterY - searchRadius).roundToInt())
        val maxScanY = min(height - halfK, (predictedCenterY + searchRadius).roundToInt())

        var bestSx = predictedCenterX.roundToInt().coerceIn(halfK, max(halfK, width - halfK))
        var bestSy = predictedCenterY.roundToInt().coerceIn(halfK, max(halfK, height - halfK))
        var minSad = Long.MAX_VALUE

        // Coarse pass (stride 2) for blazing speed across full search radius
        val coarseStride = 2
        for (sy in minScanY until maxScanY step coarseStride) {
            val evalYBase = sy - halfK
            for (sx in minScanX until maxScanX step coarseStride) {
                val evalXBase = sx - halfK
                var sad = 0L
                for (ty in 0 until kernelSize step 2) {
                    val rowOffset = (evalYBase + ty) * width
                    val tmplRowOffset = ty * kernelSize
                    for (tx in 0 until kernelSize step 2) {
                        val p1 = framePixels[rowOffset + evalXBase + tx]
                        val p2 = templatePixels[tmplRowOffset + tx]
                        val rDiff = abs((p1 shr 16 and 0xFF) - (p2 shr 16 and 0xFF))
                        val gDiff = abs((p1 shr 8 and 0xFF) - (p2 shr 8 and 0xFF))
                        val bDiff = abs((p1 and 0xFF) - (p2 and 0xFF))
                        sad += (rDiff + gDiff + bDiff)
                    }
                    if (sad >= minSad) break
                }
                if (sad < minSad) {
                    minSad = sad
                    bestSx = sx
                    bestSy = sy
                }
            }
        }

        // Fine refinement pass (stride 1) around best coarse candidate
        val fineMinX = max(halfK, bestSx - coarseStride)
        val fineMaxX = min(width - halfK, bestSx + coarseStride)
        val fineMinY = max(halfK, bestSy - coarseStride)
        val fineMaxY = min(height - halfK, bestSy + coarseStride)

        var fineMinSad = Long.MAX_VALUE
        var fineBestX = bestSx
        var fineBestY = bestSy

        for (sy in fineMinY..fineMaxY) {
            val evalYBase = sy - halfK
            for (sx in fineMinX..fineMaxX) {
                val evalXBase = sx - halfK
                var sad = 0L
                for (ty in 0 until kernelSize) {
                    val rowOffset = (evalYBase + ty) * width
                    val tmplRowOffset = ty * kernelSize
                    for (tx in 0 until kernelSize) {
                        val p1 = framePixels[rowOffset + evalXBase + tx]
                        val p2 = templatePixels[tmplRowOffset + tx]
                        val rDiff = abs((p1 shr 16 and 0xFF) - (p2 shr 16 and 0xFF))
                        val gDiff = abs((p1 shr 8 and 0xFF) - (p2 shr 8 and 0xFF))
                        val bDiff = abs((p1 and 0xFF) - (p2 and 0xFF))
                        sad += (rDiff + gDiff + bDiff)
                    }
                    if (sad >= fineMinSad) break
                }
                if (sad < fineMinSad) {
                    fineMinSad = sad
                    fineBestX = sx
                    fineBestY = sy
                }
            }
        }

        val totalPixels = kernelSize * kernelSize * 3 * 255f
        val avgError = (fineMinSad.toFloat() / totalPixels).coerceIn(0f, 1f)
        val confidence = (1.0f - avgError * 2.2f).coerceIn(0.35f, 0.98f)

        return Triple(fineBestX.toFloat(), fineBestY.toFloat(), confidence)
    }

    /**
     * Executes HTML Motion Tracker engine frame-by-frame:
     * - MediaPipe is ONLY responsible for locating the initial target before this starts.
     * - Tracking itself executes the HTML template-matching tracking engine frame by frame.
     * - Dynamic 40px search radius around velocity-predicted center.
     * - Sum of Absolute Differences (SAD) template matching on RGB pixel data.
     * - Exponential smoothing: trackX = trackX * 0.08 + optimalX * 0.92.
     * - Velocity prediction: lastVel = track - prev.
     * - Adaptive template refresh on decoded frames.
     * - Progressive onFrameTracked callbacks for live canvas reticle updates and keyframes.
     */
    data class SearchResult(
        val cb: Float,
        val ca: Float,
        val bx: Int,
        val by: Int,
        val ax: Int,
        val ay: Int
    )

    private fun grabPatch(
        a: FloatArray,
        cx: Int,
        cy: Int,
        g: IntArray,
        W: Int,
        H: Int,
        h: Int,
        w2: Int
    ) {
        var k = 0
        for (j in -h..h) {
            val o = (cy + j) * W + cx - h
            for (i in 0 until w2) {
                val idx = (o + i).coerceIn(0, W * H - 1)
                a[k++] = g[idx].toFloat()
            }
        }
    }

    private fun blendPatch(
        r: Float,
        cx: Int,
        cy: Int,
        g: IntArray,
        W: Int,
        H: Int,
        h: Int,
        w2: Int,
        tpl: FloatArray
    ) {
        var k = 0
        val oneMinusR = 1f - r
        for (j in -h..h) {
            val o = (cy + j) * W + cx - h
            for (i in 0 until w2) {
                val idx = (o + i).coerceIn(0, W * H - 1)
                tpl[k] = tpl[k] * oneMinusR + g[idx] * r
                k++
            }
        }
    }

    private fun searchPatch(
        R: Int,
        curPx: Int,
        curPy: Int,
        g: IntArray,
        W: Int,
        H: Int,
        h: Int,
        w2: Int,
        n: Int,
        tpl: FloatArray,
        anc: FloatArray
    ): SearchResult {
        var b = 1e18
        var bx = curPx
        var by = curPy
        var a = 1e18
        var ax = curPx
        var ay = curPy

        val minY = max(h, curPy - R)
        val maxY = min(H - h - 1, curPy + R)
        val minX = max(h, curPx - R)
        val maxX = min(W - h - 1, curPx + R)

        for (y in minY..maxY) {
            for (x in minX..maxX) {
                var s = 0.0
                var k = 0
                var j = -h
                while (j <= h && s < b) {
                    val o = (y + j) * W + x - h
                    for (i in 0 until w2) {
                        val idx = (o + i).coerceIn(0, W * H - 1)
                        s += abs(g[idx] - tpl[k++])
                    }
                    j++
                }
                if (s < b) {
                    b = s
                    bx = x
                    by = y
                }

                var sa = 0.0
                var ka = 0
                var ja = -h
                while (ja <= h && sa < a) {
                    val o = (y + ja) * W + x - h
                    for (i in 0 until w2) {
                        val idx = (o + i).coerceIn(0, W * H - 1)
                        sa += abs(g[idx] - anc[ka++])
                    }
                    ja++
                }
                if (sa < a) {
                    a = sa
                    ax = x
                    ay = y
                }
            }
        }

        return SearchResult(
            cb = (b / (n * 255.0)).toFloat(),
            ca = (a / (n * 255.0)).toFloat(),
            bx = bx,
            by = by,
            ax = ax,
            ay = ay
        )
    }

    /**
     * Executes faithful HTML Motion Tracker dual-template matching:
     * - Downscaled grayscale representation (width ~320).
     * - Maintains both an adaptive template (tpl) with controlled learning rate and a fixed anchor template (anc).
     * - Multi-tier dynamic search: local radius R0, expanding to 3*R0 if error exceeds threshold.
     * - Anchor arbitration with spatial plausibility & variance safeguards.
     * - Handles lost frames without drifting into background.
     * - Reconstructs lost runs via linear interpolation.
     * - Applies 2-pass light smoothing preserving manual keyframe constraints.
     * - Frame-by-frame processing at actual clip frame rate.
     */
    /**
     * Reads true presentation timestamps (in microseconds, display-order sorted) of every video frame
     * in [startTimeUs, endTimeUs] using MediaExtractor so tracking never skips or duplicates frames.
     */
    private fun extractVideoFrameTimestampsUs(
        context: Context,
        videoUri: Uri?,
        fallbackFile: File?,
        startTimeUs: Long,
        endTimeUs: Long
    ): Pair<List<Long>, Float?> {
        val extractor = MediaExtractor()
        return try {
            if (videoUri != null) {
                var fdSet = false
                try {
                    context.contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                        extractor.setDataSource(pfd.fileDescriptor)
                        fdSet = true
                    }
                } catch (_: Exception) {}
                if (!fdSet) {
                    extractor.setDataSource(context, videoUri, null)
                }
            } else if (fallbackFile != null && fallbackFile.exists()) {
                extractor.setDataSource(fallbackFile.absolutePath)
            } else {
                return Pair(emptyList(), null)
            }

            var videoTrackIndex = -1
            var trackFps: Float? = null
            for (t in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(t)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoTrackIndex = t
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        val r = try { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() } catch (_: Exception) {
                            try { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { 0f }
                        }
                        if (r in 10f..120f) trackFps = r
                    }
                    break
                }
            }
            if (videoTrackIndex < 0) return Pair(emptyList(), null)

            extractor.selectTrack(videoTrackIndex)
            extractor.seekTo(startTimeUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val ptsList = ArrayList<Long>(512)
            var guard = 0
            val maxSamples = 18000 // up to 5 mins @ 60fps
            while (guard < maxSamples) {
                val pts = extractor.sampleTime
                if (pts < 0L) break
                if (pts in startTimeUs..endTimeUs) {
                    ptsList.add(pts)
                } else if (pts > endTimeUs + 500_000L && ptsList.isNotEmpty()) {
                    break
                }
                if (!extractor.advance()) break
                guard++
            }
            val sortedPts = ptsList.distinct().sorted()
            if (trackFps == null && sortedPts.size >= 4) {
                val spanUs = (sortedPts.last() - sortedPts.first()).toFloat()
                if (spanUs > 1000f) {
                    val estFps = ((sortedPts.size - 1) * 1_000_000f) / spanUs
                    if (estFps in 10f..120f) trackFps = estFps
                }
            }
            Pair(sortedPts, trackFps)
        } catch (e: Exception) {
            Log.w(TAG, "MediaExtractor PTS inspection skipped: ${e.message}")
            Pair(emptyList(), null)
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /**
     * Sequential hardware MediaCodec video decoder that decodes frames cleanly in display order
     * without repeated GOP re-seeking on every frame. Automatically falls back if unavailable.
     */
    private class SequentialVideoDecoder(
        context: Context,
        videoUri: Uri?,
        fallbackFile: File?,
        startTimeUs: Long,
        val rotationDeg: Int,
        val targetW: Int,
        val targetH: Int
    ) : AutoCloseable {
        private var extractor: MediaExtractor? = null
        private var codec: MediaCodec? = null
        private var isEosInput = false
        private var isEosOutput = false
        private val bufferInfo = MediaCodec.BufferInfo()
        private var lastDecodedPtsUs = Long.MIN_VALUE
        private var argbScratch = IntArray(0)
        var isReady: Boolean = false
            private set

        init {
            try {
                val ext = MediaExtractor()
                var fdSet = false
                if (videoUri != null) {
                    try {
                        context.contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                            ext.setDataSource(pfd.fileDescriptor)
                            fdSet = true
                        }
                    } catch (_: Exception) {}
                    if (!fdSet) {
                        ext.setDataSource(context, videoUri, null)
                    }
                } else if (fallbackFile != null && fallbackFile.exists()) {
                    ext.setDataSource(fallbackFile.absolutePath)
                }

                var vTrack = -1
                var vFormat: MediaFormat? = null
                for (t in 0 until ext.trackCount) {
                    val fmt = ext.getTrackFormat(t)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("video/")) {
                        vTrack = t
                        vFormat = fmt
                        break
                    }
                }
                if (vTrack >= 0 && vFormat != null) {
                    val mime = vFormat.getString(MediaFormat.KEY_MIME)!!
                    ext.selectTrack(vTrack)
                    ext.seekTo(startTimeUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val dec = MediaCodec.createDecoderByType(mime)
                    dec.configure(vFormat, null, null, 0)
                    dec.start()
                    extractor = ext
                    codec = dec
                    isReady = true
                } else {
                    ext.release()
                }
            } catch (e: Exception) {
                Log.w(TAG, "SequentialVideoDecoder init skipped (will use MediaMetadataRetriever): ${e.message}")
                close()
            }
        }

        private fun yuvImageToScaledBitmap(image: Image): Bitmap? {
            val crop = image.cropRect
            val srcW = crop.width().coerceAtLeast(2)
            val srcH = crop.height().coerceAtLeast(2)
            val planes = image.planes
            if (planes.size < 3) return null

            val yBuf = planes[0].buffer
            val uBuf = planes[1].buffer
            val vBuf = planes[2].buffer
            val yLimit = yBuf.limit()
            val uLimit = uBuf.limit()
            val vLimit = vBuf.limit()
            val yRowStride = planes[0].rowStride
            val yPixelStride = planes[0].pixelStride
            val uvRowStride = planes[1].rowStride
            val uvPixelStride = planes[1].pixelStride
            val vRowStride = planes[2].rowStride
            val vPixelStride = planes[2].pixelStride

            val needed = srcW * srcH
            if (argbScratch.size != needed) {
                argbScratch = IntArray(needed)
            }

            var outIdx = 0
            for (row in 0 until srcH) {
                val srcY = crop.top + row
                val yRowOff = srcY * yRowStride
                val uvRow = srcY shr 1
                val uRowOff = uvRow * uvRowStride
                val vRowOff = uvRow * vRowStride
                for (col in 0 until srcW) {
                    val srcX = crop.left + col
                    val yIdx = (yRowOff + srcX * yPixelStride).coerceIn(0, yLimit - 1)
                    val yVal = (yBuf.get(yIdx).toInt() and 0xFF)
                    val uvCol = srcX shr 1
                    val uIdx = (uRowOff + uvCol * uvPixelStride).coerceIn(0, uLimit - 1)
                    val vIdx = (vRowOff + uvCol * vPixelStride).coerceIn(0, vLimit - 1)
                    val uVal = (uBuf.get(uIdx).toInt() and 0xFF) - 128
                    val vVal = (vBuf.get(vIdx).toInt() and 0xFF) - 128

                    val y1192 = 1192 * (yVal - 16).coerceAtLeast(0)
                    val r = ((y1192 + 1634 * vVal) shr 10).coerceIn(0, 255)
                    val g = ((y1192 - 833 * vVal - 400 * uVal) shr 10).coerceIn(0, 255)
                    val b = ((y1192 + 2066 * uVal) shr 10).coerceIn(0, 255)
                    argbScratch[outIdx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            val raw = Bitmap.createBitmap(argbScratch, srcW, srcH, Bitmap.Config.ARGB_8888)
            val rotNorm = ((rotationDeg % 360) + 360) % 360
            if (rotNorm == 0 && srcW == targetW && srcH == targetH) {
                return raw
            }
            val matrix = android.graphics.Matrix()
            if (rotNorm != 0) {
                matrix.postRotate(rotNorm.toFloat(), srcW * 0.5f, srcH * 0.5f)
            }
            val postRotW = if (rotNorm == 90 || rotNorm == 270) srcH else srcW
            val postRotH = if (rotNorm == 90 || rotNorm == 270) srcW else srcH
            if (postRotW != targetW || postRotH != targetH) {
                val sx = targetW.toFloat() / postRotW.toFloat()
                val sy = targetH.toFloat() / postRotH.toFloat()
                matrix.postScale(sx, sy)
            }
            val mapped = Bitmap.createBitmap(raw, 0, 0, srcW, srcH, matrix, true)
            if (mapped !== raw) raw.recycle()
            return if (mapped.width != targetW || mapped.height != targetH) {
                val exact = Bitmap.createScaledBitmap(mapped, targetW, targetH, true)
                if (exact !== mapped) mapped.recycle()
                exact
            } else {
                mapped
            }
        }

        fun decodeFrameAt(targetPtsUs: Long): Bitmap? {
            if (!isReady) return null
            val ext = extractor ?: return null
            val dec = codec ?: return null
            // If caller asks for a frame strictly behind current decode cursor, bail out to retriever fallback
            if (lastDecodedPtsUs > targetPtsUs + 30_000L) {
                return null
            }
            return try {
                var emptyPolls = 0
                while (!isEosOutput && emptyPolls < 30) {
                    if (!isEosInput) {
                        val inIdx = dec.dequeueInputBuffer(8_000L)
                        if (inIdx >= 0) {
                            val inBuf = dec.getInputBuffer(inIdx)
                            val sampleSize = if (inBuf != null) ext.readSampleData(inBuf, 0) else -1
                            if (sampleSize < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isEosInput = true
                            } else {
                                dec.queueInputBuffer(inIdx, 0, sampleSize, ext.sampleTime, 0)
                                ext.advance()
                            }
                        }
                    }

                    val outIdx = dec.dequeueOutputBuffer(bufferInfo, 8_000L)
                    if (outIdx >= 0) {
                        emptyPolls = 0
                        val pts = bufferInfo.presentationTimeUs
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (isEos) isEosOutput = true
                        if (bufferInfo.size > 0 && pts >= targetPtsUs - 6_000L) {
                            lastDecodedPtsUs = pts
                            val img = try { dec.getOutputImage(outIdx) } catch (_: Throwable) { null }
                            val bmp = if (img != null) {
                                try { yuvImageToScaledBitmap(img) } finally { img.close() }
                            } else null
                            dec.releaseOutputBuffer(outIdx, false)
                            if (bmp != null) return bmp
                            if (img == null) {
                                // Codec does not provide YUV Image output -> fall back cleanly to MediaMetadataRetriever
                                close()
                                return null
                            }
                        } else {
                            if (pts > lastDecodedPtsUs) lastDecodedPtsUs = pts
                            dec.releaseOutputBuffer(outIdx, false)
                        }
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        emptyPolls = 0
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        emptyPolls++
                    }
                }
                if (emptyPolls >= 30 || isEosOutput) {
                    close()
                }
                null
            } catch (e: Throwable) {
                Log.w(TAG, "SequentialVideoDecoder read error, falling back to retriever: ${e.message}")
                close()
                null
            }
        }

        override fun close() {
            isReady = false
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
            codec = null
            extractor = null
        }
    }

    suspend fun processFullVideoTracking(
        context: Context,
        videoUri: Uri?,
        mode: String, // "Face", "Body", "Custom"
        aimNormX: Float,
        aimNormY: Float,
        startSecs: Float = 0f,
        durationSecs: Float = 5f,
        sourceOffsetSecs: Float = 0f,
        fps: Float = 30f,
        initialTemplate: TemplateKernel? = null,
        objectSizeFraction: Float = 0.08f,
        fromFrameIndex: Int = -1,
        existingTrackingResults: List<TrackingResult> = emptyList(),
        pauseOnLoss: Boolean = true,
        onProgress: (Float) -> Unit,
        onPreviewFrame: ((Bitmap) -> Unit)? = null,
        onFrameTracked: suspend (frameIndex: Int, timeSecs: Float, targetX: Float, targetY: Float, isValid: Boolean, confidence: Float, isManual: Boolean, isLost: Boolean) -> Unit,
        onObjectLost: ((frameIndex: Int, timeSecs: Float, targetX: Float, targetY: Float) -> Unit)? = null,
        onComplete: (List<TrackingResult>) -> Unit,
        isSessionValid: (() -> Boolean)? = null,
        onSourceInvalid: ((String) -> Unit)? = null
    ) = withContext(Dispatchers.Default) {
        if (isSessionValid?.invoke() == false) {
            return@withContext
        }
        if (videoUri == null) {
            Log.w(TAG, "Refusing motion tracking: videoUri is null (no active video source)")
            onSourceInvalid?.invoke("No valid video source available for motion tracking")
            return@withContext
        }
        if (videoUri.scheme == "file") {
            val filePath = videoUri.path
            val f = if (!filePath.isNullOrBlank()) File(filePath) else null
            if (f == null || !f.exists() || f.length() <= 0L) {
                Log.w(TAG, "Refusing motion tracking: video file missing ($videoUri)")
                onSourceInvalid?.invoke("Selected video file is missing or deleted")
                return@withContext
            }
        }

        var retriever: MediaMetadataRetriever? = null
        var seqDecoder: SequentialVideoDecoder? = null
        var detectedFps = fps
        var retrieverOpened = false
        try {
            val r = MediaMetadataRetriever()
            if (videoUri.scheme == "file" && !videoUri.path.isNullOrBlank()) {
                try {
                    r.setDataSource(videoUri.path)
                    retrieverOpened = true
                } catch (_: Exception) {}
            }
            if (!retrieverOpened) {
                try {
                    context.contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                        r.setDataSource(pfd.fileDescriptor)
                        retrieverOpened = true
                    }
                } catch (_: Exception) {}
            }
            if (!retrieverOpened) {
                r.setDataSource(context, videoUri)
                retrieverOpened = true
            }
            retriever = r
            val fpsMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
            val parsedFps = fpsMeta?.toFloatOrNull()
            if (parsedFps != null && parsedFps in 10f..120f) {
                detectedFps = parsedFps
            } else {
                val frameCountMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                val durationMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val frameCount = frameCountMeta?.toFloatOrNull()
                val durationMs = durationMeta?.toFloatOrNull()
                if (frameCount != null && durationMs != null && durationMs > 50f) {
                    val calculatedFps = (frameCount / (durationMs / 1000f))
                    if (calculatedFps in 10f..120f) {
                        val standardRates = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)
                        var bestRate = calculatedFps
                        for (rRate in standardRates) {
                            if (kotlin.math.abs(rRate - calculatedFps) < 0.6f) {
                                bestRate = rRate
                                break
                            }
                        }
                        detectedFps = bestRate
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaMetadataRetriever init exception: ${e.message}")
            try { retriever?.release() } catch (_: Exception) {}
            retriever = null
            retrieverOpened = false
        }

        if (isSessionValid?.invoke() == false) {
            try { retriever?.release() } catch (_: Exception) {}
            return@withContext
        }

        val startSourceUs = (sourceOffsetSecs.coerceAtLeast(0f) * 1_000_000L).toLong()
        val endSourceUs = ((sourceOffsetSecs.coerceAtLeast(0f) + durationSecs) * 1_000_000L).toLong()
        val (extractedPtsUs, extractorFps) = extractVideoFrameTimestampsUs(
            context = context,
            videoUri = videoUri,
            fallbackFile = null,
            startTimeUs = startSourceUs,
            endTimeUs = endSourceUs
        )
        if (extractorFps != null && extractorFps in 10f..120f) {
            detectedFps = extractorFps
        }
        if (detectedFps <= 0f || detectedFps < 10f) {
            detectedFps = 30f
        }

        val mediaDurationMs = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toFloatOrNull()
        val mediaFrameCount = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
        val remainingMediaSecs = if (mediaDurationMs != null && mediaDurationMs > 50f) {
            ((mediaDurationMs / 1000f) - sourceOffsetSecs).coerceAtLeast(0.05f)
        } else {
            durationSecs
        }
        val effectiveDurationSecs = min(durationSecs, remainingMediaSecs)

        val vidW = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
        val vidH = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
        val rot = retriever?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val (trueW, trueH) = if (rot == 90 || rot == 270) Pair(vidH, vidW) else Pair(vidW, vidH)
        val maxD = max(trueW, trueH).coerceAtLeast(1)
        val sScale = min(1.0f, 720f / maxD)
        val targetW = (trueW * sScale).roundToInt().coerceAtLeast(32)
        val targetH = (trueH * sScale).roundToInt().coerceAtLeast(32)

        val frameIntervalSecs = 1.0f / detectedFps
        val useRealPts = extractedPtsUs.size >= 2
        val computedFrames = max(2, (effectiveDurationSecs * detectedFps).roundToInt())
        val framesToProcess = if (useRealPts) {
            extractedPtsUs.size
        } else if (mediaFrameCount != null && mediaFrameCount >= 2 && fromFrameIndex < 0 && sourceOffsetSecs <= 0.001f) {
            min(computedFrames, mediaFrameCount)
        } else {
            computedFrames
        }
        val startFrame = if (fromFrameIndex in 0 until existingTrackingResults.size) fromFrameIndex else 0
        val totalFrames = startFrame + framesToProcess

        val mpSession: TrackerSession? = if (mode == "Face" || mode == "Body") {
            val s = try {
                initializeMotionTracker(context, mode)
            } catch (t: Throwable) {
                TrackerSession(
                    mode = mode,
                    faceLandmarker = null,
                    poseLandmarker = null,
                    isReady = false,
                    errorMessage = "Tracking model failed to initialize ($mode): ${t.message ?: t.javaClass.simpleName}"
                )
            }
            if (s.isReady) {
                s
            } else {
                val initErr = s.errorMessage ?: "Tracking model failed to initialize for $mode mode"
                s.close()
                try { retriever?.release() } catch (_: Exception) {}
                if (isSessionValid?.invoke() != false) {
                    onSourceInvalid?.invoke(initErr)
                }
                return@withContext
            }
        } else null
        var lockedAppearance: AppearanceSignature? = null
        var lockedLandmarkIdx = -1
        var anchorRelX = 0f
        var anchorRelY = 0f

        val outPoints = mutableListOf<PointF>()
        val outManual = mutableListOf<Boolean>()
        val outLost = mutableListOf<Boolean>()
        val outConf = mutableListOf<Float>()
        val outTimes = mutableListOf<Float>()
        val outTimeUs = mutableListOf<Long>()

        val oldT = existingTrackingResults.map { PointF(it.targetX, it.targetY) }
        val oldM = existingTrackingResults.map { it.isManual }

        if (fromFrameIndex in 0 until existingTrackingResults.size) {
            for (idx in 0..fromFrameIndex) {
                val r = existingTrackingResults[idx]
                outPoints.add(PointF(r.targetX, r.targetY))
                outManual.add(r.isManual)
                outLost.add(r.isLost)
                outConf.add(r.confidence)
                outTimes.add(r.timeSecs)
                outTimeUs.add(r.timestampMs * 1000L)
            }
        }

        var tpl = FloatArray(0)
        var anc = FloatArray(0)
        var px = 0
        var py = 0
        var W = 320
        var H = 180
        var h = 8
        var w2 = 17
        var n = 289
        var sc = 1.0f
        var R0 = 14
        var isTemplatesInitialized = false

        // HTML Ultra Tracker state: Feature Flow, Sub-Pixel LK, 30x30 Color Guard
        var runT: HtmlMotionTrackerEngine.TemplateL0L1? = null
        var ancTp: HtmlMotionTrackerEngine.TemplateL0L1? = null
        var cref: ByteArray? = null
        var cA: ByteArray? = null
        var sdA = 0f
        var Pf = 21
        val PS = max(15, (30f * max(targetW, targetH) / 1280f).roundToInt())
        var prevIm: HtmlMotionTrackerEngine.FloatImage? = null
        var lastX = 0f
        var lastY = 0f
        var vx = 0f
        var vy = 0f
        var ls = 0
        val ffs = HtmlMotionTrackerEngine.ScaleState(1.0f)
        var ffR = 40f

        // Double-buffered luminance arrays across frames so prevIm.pyr[0] never aliases im.pyr[0]
        var g = IntArray(0)
        var pixels = IntArray(0)
        var fullPixels = IntArray(0)
        var gFA = FloatArray(0)
        var gFB = FloatArray(0)
        var useBufA = true
        val liveFilter = HtmlMotionTrackerEngine.OnlineEuroFilter(smoothing = 52f)
        if (fromFrameIndex in 0 until outPoints.size) {
            liveFilter.reset(outPoints[fromFrameIndex].x, outPoints[fromFrameIndex].y)
        }

        fun emitPreviewBitmap(bmp: Bitmap?) {
            if (bmp == null || onPreviewFrame == null || bmp.isRecycled) return
            if (!coroutineContext.isActive || isSessionValid?.invoke() == false) return
            try {
                val maxSide = max(bmp.width, bmp.height).coerceAtLeast(1)
                val previewCopy = if (maxSide > 540) {
                    val s = 540f / maxSide
                    val scaled = Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * s).roundToInt().coerceAtLeast(16),
                        (bmp.height * s).roundToInt().coerceAtLeast(16),
                        true
                    )
                    if (scaled === bmp) bmp.copy(Bitmap.Config.ARGB_8888, false) else scaled
                } else {
                    bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
                if (previewCopy != null) {
                    if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                        previewCopy.recycle()
                        return
                    }
                    onPreviewFrame(previewCopy)
                }
            } catch (_: Exception) {}
        }

        val firstDecodePtsUs = if (useRealPts && extractedPtsUs.isNotEmpty()) extractedPtsUs.first() else startSourceUs
        seqDecoder = SequentialVideoDecoder(
            context = context,
            videoUri = videoUri,
            fallbackFile = null,
            startTimeUs = firstDecodePtsUs,
            rotationDeg = rot,
            targetW = targetW,
            targetH = targetH
        )
        if (!retrieverOpened && !seqDecoder.isReady) {
            try { seqDecoder.close() } catch (_: Exception) {}
            try { mpSession?.close() } catch (_: Exception) {}
            try { retriever?.release() } catch (_: Exception) {}
            Log.w(TAG, "Refusing motion tracking: could not open decoder or retriever for $videoUri")
            onSourceInvalid?.invoke("Video decoder unavailable: unable to open selected video source")
            return@withContext
        }

        if (isSessionValid?.invoke() == false) {
            try { seqDecoder.close() } catch (_: Exception) {}
            try { mpSession?.close() } catch (_: Exception) {}
            try { retriever?.release() } catch (_: Exception) {}
            return@withContext
        }

        onProgress(1f)

        var abortedBySessionInvalidation = false
        var decodedFrameCount = 0
        var failedFrameCount = 0
        try {
            for (i in startFrame until totalFrames) {
                if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                    Log.d(TAG, "Tracking cancelled or source invalidated")
                    abortedBySessionInvalidation = true
                    return@withContext
                }

                val offsetIdx = i - startFrame
                val frameTimeUs = if (useRealPts && offsetIdx in extractedPtsUs.indices) {
                    extractedPtsUs[offsetIdx]
                } else {
                    val frameFileTimeSecs = sourceOffsetSecs + (offsetIdx * frameIntervalSecs)
                    (frameFileTimeSecs * 1_000_000L).toLong().coerceAtLeast(0L)
                }
                val frameTimelineTimeSecs = if (useRealPts && offsetIdx in extractedPtsUs.indices) {
                    startSecs + ((frameTimeUs - extractedPtsUs[0]).coerceAtLeast(0L) / 1_000_000f)
                } else {
                    startSecs + (offsetIdx * frameIntervalSecs)
                }

                var frameBitmap: Bitmap? = seqDecoder?.decodeFrameAt(frameTimeUs)
                if (frameBitmap == null && retriever != null) {
                    try {
                        var rawBmp: Bitmap? = null
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                            rawBmp = retriever.getScaledFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH)
                        }
                        if (rawBmp == null) {
                            rawBmp = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        }
                        if (rawBmp != null) {
                            if (rawBmp.width != targetW || rawBmp.height != targetH) {
                                frameBitmap = Bitmap.createScaledBitmap(rawBmp, targetW, targetH, true)
                                if (frameBitmap != rawBmp) safeRecycleRetrieverBitmap(rawBmp)
                            } else {
                                frameBitmap = rawBmp
                            }
                        }
                    } catch (e: Exception) {
                        frameBitmap = null
                    }
                }

                // Never fabricate templates or matches from zero-initialized arrays when frame extraction fails
                if (frameBitmap == null) {
                    if (isTemplatesInitialized && decodedFrameCount >= 2 && mediaDurationMs != null && mediaDurationMs > 50f &&
                        frameTimeUs >= (mediaDurationMs * 1000f).toLong() - 5_000L
                    ) {
                        // Cleanly reached video EOF past last playable frame
                        break
                    }
                    failedFrameCount++
                    if (!isTemplatesInitialized) {
                        Log.w(TAG, "Frame extraction failed on initial frame (t=${frameTimeUs}us)")
                        abortedBySessionInvalidation = true
                        onSourceInvalid?.invoke("Frame extraction failed: unable to decode frames from selected video")
                        return@withContext
                    }
                    // Subsequent undecodable frame: mark lost without running optical flow on blank buffers
                    val normPtX = (lastX / max(1, targetW).toFloat()).coerceIn(0.01f, 0.99f)
                    val normPtY = (lastY / max(1, targetH).toFloat()).coerceIn(0.01f, 0.99f)
                    ls++
                    outPoints.add(PointF(normPtX, normPtY))
                    outManual.add(false)
                    outLost.add(true)
                    outConf.add(0f)
                    outTimes.add(frameTimelineTimeSecs)
                    outTimeUs.add(frameTimeUs)
                    if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                        abortedBySessionInvalidation = true
                        return@withContext
                    }
                    onFrameTracked(i, frameTimelineTimeSecs, normPtX, normPtY, false, 0f, false, true)
                    val progress = (((i - startFrame + 1).toFloat() / framesToProcess) * 100f).coerceIn(0f, 100f)
                    onProgress(progress)
                    if (decodedFrameCount <= 1 && failedFrameCount >= 2) {
                        abortedBySessionInvalidation = true
                        onSourceInvalid?.invoke("Frame extraction failed: video frames could not be decoded")
                        return@withContext
                    }
                    if (ls >= 3 && pauseOnLoss) {
                        onObjectLost?.invoke(i, frameTimelineTimeSecs, normPtX, normPtY)
                        break
                    }
                    continue
                }
                decodedFrameCount++

                val frameW = frameBitmap.width
                val frameH = frameBitmap.height

                // Generate downscaled grayscale buffer g (HTML tracker working canvas)
                sc = min(1.0f, 320.0f / frameW.toFloat())
                W = (frameW * sc).roundToInt().coerceAtLeast(32)
                H = (frameH * sc).roundToInt().coerceAtLeast(32)

                val neededWH = W * H
                if (g.size != neededWH) {
                    g = IntArray(neededWH)
                    pixels = IntArray(neededWH)
                }

                val scaledBitmap = if (frameBitmap.width == W && frameBitmap.height == H) {
                    frameBitmap
                } else {
                    Bitmap.createScaledBitmap(frameBitmap, W, H, true)
                }
                scaledBitmap.getPixels(pixels, 0, W, 0, 0, W, H)
                for (pIdx in 0 until (W * H)) {
                    val p = pixels[pIdx]
                    g[pIdx] = (((p shr 16 and 0xFF) * 77 + (p shr 8 and 0xFF) * 150 + (p and 0xFF) * 29) shr 8)
                }
                if (scaledBitmap != frameBitmap) {
                    scaledBitmap.recycle()
                }

                // Higher-resolution double-buffered FloatImage for feature flow, sub-pixel LK, and color guard
                val neededFull = frameW * frameH
                if (gFA.size != neededFull) {
                    gFA = FloatArray(neededFull)
                    gFB = FloatArray(neededFull)
                    fullPixels = IntArray(neededFull)
                }
                val gF = if (useBufA) gFA else gFB
                useBufA = !useBufA

                frameBitmap.getPixels(fullPixels, 0, frameW, 0, 0, frameW, frameH)
                for (pIdx in 0 until (frameW * frameH)) {
                    val p = fullPixels[pIdx]
                    val r = (p shr 16) and 0xFF
                    val gr = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    gF[pIdx] = r * 0.299f + gr * 0.587f + b * 0.114f
                }
                val h1 = HtmlMotionTrackerEngine.half(gF, frameW, frameH)
                val im = HtmlMotionTrackerEngine.FloatImage(gF, frameW, frameH, h1)
                im.pyr = HtmlMotionTrackerEngine.ffPyr(gF, frameW, frameH)

                if (!isTemplatesInitialized) {
                    var spNormX = if (fromFrameIndex in 0 until outPoints.size) outPoints[fromFrameIndex].x else aimNormX
                    var spNormY = if (fromFrameIndex in 0 until outPoints.size) outPoints[fromFrameIndex].y else aimNormY

                    if (mpSession != null && (mode == "Face" || mode == "Body")) {
                        val initDet = detectSubject(
                            videoFrame = frameBitmap,
                            mode = mode,
                            timestampMs = frameTimeUs / 1000L,
                            session = mpSession,
                            currentAimNormX = spNormX,
                            currentAimNormY = spNormY
                        )
                        if (initDet != null) {
                            lockedAppearance = initDet.appearance
                            lockedLandmarkIdx = initDet.landmarkIndex
                            anchorRelX = initDet.anchorRelX
                            anchorRelY = initDet.anchorRelY
                            if (fromFrameIndex < 0 && initialTemplate == null) {
                                spNormX = initDet.normX.coerceIn(0.02f, 0.98f)
                                spNormY = initDet.normY.coerceIn(0.02f, 0.98f)
                            }
                        } else if (fromFrameIndex < 0 && initialTemplate == null) {
                            safeRecycleRetrieverBitmap(frameBitmap)
                            abortedBySessionInvalidation = true
                            val msg = when (mode) {
                                "Face" -> "No subject detected: no face found in video. Use Custom"
                                "Body" -> "No subject detected: no body found in video. Use Custom"
                                else -> "No subject detected in video. Use Custom"
                            }
                            onSourceInvalid?.invoke(msg)
                            return@withContext
                        }
                    }

                    val tsz = objectSizeFraction.coerceIn(0.03f, 0.25f) * frameW
                    h = max(6, (tsz * sc / 2f).roundToInt())
                    w2 = 2 * h + 1
                    n = w2 * w2
                    tpl = FloatArray(n)
                    anc = FloatArray(n)
                    R0 = max(14, (h * 1.3f).roundToInt())

                    px = (spNormX * frameW * sc).roundToInt().coerceIn(h, W - h - 1)
                    py = (spNormY * frameH * sc).roundToInt().coerceIn(h, H - h - 1)

                    grabPatch(tpl, px, py, g, W, H, h, w2)
                    grabPatch(anc, px, py, g, W, H, h, w2)

                    lastX = spNormX * frameW
                    lastY = spNormY * frameH
                    ffR = 0.125f * frameW
                    Pf = max(21, min(151, tsz.roundToInt())) or 1
                    runT = HtmlMotionTrackerEngine.mkTp2(im, lastX, lastY, Pf)
                    ancTp = runT
                    cref = HtmlMotionTrackerEngine.colPatch(frameBitmap, lastX, lastY, PS)
                    cA = cref
                    sdA = HtmlMotionTrackerEngine.contrast(cA!!, PS)
                    prevIm = im
                    isTemplatesInitialized = true

                    if (fromFrameIndex < 0 || outPoints.isEmpty()) {
                        val initNormX = (lastX / frameW.toFloat()).coerceIn(0.01f, 0.99f)
                        val initNormY = (lastY / frameH.toFloat()).coerceIn(0.01f, 0.99f)
                        liveFilter.reset(initNormX, initNormY)
                        outPoints.add(PointF(initNormX, initNormY))
                        outManual.add(true)
                        outLost.add(false)
                        outConf.add(1.0f)
                        outTimes.add(frameTimelineTimeSecs)
                        outTimeUs.add(frameTimeUs)
                        emitPreviewBitmap(frameBitmap)
                        if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                            safeRecycleRetrieverBitmap(frameBitmap)
                            abortedBySessionInvalidation = true
                            return@withContext
                        }
                        onFrameTracked(0, frameTimelineTimeSecs, initNormX, initNormY, true, 1.0f, true, false)
                    }
                    safeRecycleRetrieverBitmap(frameBitmap)
                    continue
                }

                // Check for manual keyframe constraint from previous run
                if (i < oldM.size && oldM[i] && i < oldT.size) {
                    val constraintPt = oldT[i]
                    lastX = constraintPt.x * frameW
                    lastY = constraintPt.y * frameH
                    px = (constraintPt.x * frameW * sc).roundToInt().coerceIn(h, W - h - 1)
                    py = (constraintPt.y * frameH * sc).roundToInt().coerceIn(h, H - h - 1)
                    grabPatch(tpl, px, py, g, W, H, h, w2)
                    runT = HtmlMotionTrackerEngine.mkTp2(im, lastX, lastY, Pf)
                    ancTp = runT
                    cref = HtmlMotionTrackerEngine.colPatch(frameBitmap, lastX, lastY, PS)
                    cA = cref
                    sdA = HtmlMotionTrackerEngine.contrast(cA!!, PS)
                    prevIm = im
                    liveFilter.reset(constraintPt.x, constraintPt.y)
                    outPoints.add(constraintPt)
                    outManual.add(true)
                    outLost.add(false)
                    outConf.add(1.0f)
                    outTimes.add(frameTimelineTimeSecs)
                    outTimeUs.add(frameTimeUs)
                    emitPreviewBitmap(frameBitmap)
                    if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                        safeRecycleRetrieverBitmap(frameBitmap)
                        abortedBySessionInvalidation = true
                        return@withContext
                    }
                    onFrameTracked(i, frameTimelineTimeSecs, constraintPt.x, constraintPt.y, true, 1.0f, true, false)
                    safeRecycleRetrieverBitmap(frameBitmap)
                    continue
                }

                val lpx = px
                val lpy = py
                val spd = hypot(vx, vy)
                val pcx = (px + vx).roundToInt().coerceIn(h, W - h - 1)
                val pcy = (py + vy).roundToInt().coerceIn(h, H - h - 1)

                var X = 0f
                var Y = 0f
                var good = false
                var ffUsed = false
                var ffInl = 0

                // 1. Adaptive Pyramidal Feature-Flow (tracks many points around target together: whip-pans, fast motion, turning, scale)
                val dynamicFfR = max(ffR, min(frameW * 0.35f, ffR + spd * 1.8f / sc))
                if (prevIm != null) {
                    val prevPyr = prevIm!!.pyr ?: HtmlMotionTrackerEngine.ffPyr(prevIm!!.g, prevIm!!.W, prevIm!!.H)
                    val curPyr = im.pyr ?: HtmlMotionTrackerEngine.ffPyr(im.g, im.W, im.H)
                    var ff = HtmlMotionTrackerEngine.ffStep(prevPyr, curPyr, lastX, lastY, ffs, dynamicFfR)
                    if (!ff.ok && spd > 3f) {
                        // Try velocity-projected position to catch fast movement
                        val projX = (lastX + vx / sc).coerceIn(10f, frameW - 10f)
                        val projY = (lastY + vy / sc).coerceIn(10f, frameH - 10f)
                        val ffProj = HtmlMotionTrackerEngine.ffStep(prevPyr, curPyr, projX, projY, ffs, dynamicFfR * 1.2f)
                        if (ffProj.ok) ff = ffProj
                    }
                    if (ff.ok && ff.x > 0f && ff.y > 0f && ff.x < frameW && ff.y < frameH) {
                        X = ff.x
                        Y = ff.y
                        good = true
                        ffUsed = true
                        ffInl = ff.inl
                        ffs.sc = (ffs.sc * ff.ds).coerceIn(0.3f, 4.0f)
                        px = (X * sc).roundToInt().coerceIn(h, W - h - 1)
                        py = (Y * sc).roundToInt().coerceIn(h, H - h - 1)
                    }
                }

                // 2. Multi-tier SAD search fallback: checks both projected momentum position AND previous position to catch sudden direction reversals
                if (!ffUsed) {
                    val searchRadius = (R0 * 1.5f + ceil(spd * 1.2f)).toInt().coerceIn(R0, (min(W, H) * 0.45f).toInt())
                    var r = searchPatch(searchRadius, pcx, pcy, g, W, H, h, w2, n, tpl, anc)
                    // Also check around previous position to instantly catch sudden direction reversals
                    val rRev = searchPatch(searchRadius, lpx, lpy, g, W, H, h, w2, n, tpl, anc)
                    if (min(rRev.cb, rRev.ca) < min(r.cb, r.ca)) r = rRev

                    if (min(r.cb, r.ca) > 0.20f) {
                        val r2 = searchPatch((searchRadius * 2).coerceAtMost((min(W, H) * 0.5f).toInt()), pcx, pcy, g, W, H, h, w2, n, tpl, anc)
                        if (min(r2.cb, r2.ca) < min(r.cb, r.ca)) r = r2
                    }
                    if (min(r.cb, r.ca) > 0.20f) {
                        val r3 = searchPatch((searchRadius * 2).coerceAtMost((min(W, H) * 0.5f).toInt()), lpx, lpy, g, W, H, h, w2, n, tpl, anc)
                        if (min(r3.cb, r3.ca) < min(r.cb, r.ca)) r = r3
                    }
                    if (min(r.cb, r.ca) > 0.20f) {
                        val r4 = searchPatch((min(W, H) * 0.4f).roundToInt(), lpx, lpy, g, W, H, h, w2, n, tpl, anc)
                        if (min(r4.cb, r4.ca) < min(r.cb, r.ca)) r = r4
                    }
                    val useA = (r.ca < 0.14f && r.ca <= r.cb * 1.4f) || r.ca < r.cb
                    val c = if (useA) r.ca else r.cb
                    val ok = c < 0.25f
                    if (ok) {
                        px = if (useA) r.ax else r.bx
                        py = if (useA) r.ay else r.by
                        blendPatch(if (useA) 0.5f else 0.08f, px, py, g, W, H, h, w2, tpl)
                    }
                    X = px / sc
                    Y = py / sc
                    good = ok
                }

                // 3. Sub-pixel Dual Lucas-Kanade Refinement (frame-to-frame + pristine anchor)
                if (runT != null || ancTp != null) {
                    val a = if (runT != null) HtmlMotionTrackerEngine.lk2(im, runT!!, X, Y) else null
                    val b = if (ancTp != null) HtmlMotionTrackerEngine.lk2(im, ancTp!!, a?.x ?: X, a?.y ?: Y) else null
                    var pk: HtmlMotionTrackerEngine.LKResult? = null
                    if (b != null && b.ncc >= 0.85f && (a == null || hypot(b.x - a.x, b.y - a.y) < Pf * 0.35f)) {
                        pk = b
                    } else if (a != null && a.ncc >= 0.60f) {
                        pk = a
                    } else if (b != null && b.ncc >= 0.70f) {
                        pk = b
                    }
                    if (pk != null && hypot(pk.x - X, pk.y - Y) < (if (ffUsed) min(Pf.toFloat(), 8f) else Pf.toFloat())) {
                        X = pk.x
                        Y = pk.y
                        good = true
                        px = (X * sc).roundToInt().coerceIn(h, W - h - 1)
                        py = (Y * sc).roundToInt().coerceIn(h, H - h - 1)
                    }
                }

                // 4. 30x30 Color Guard Verification & Tightened Spiral Rescue Search (prevents background distractor hijacks)
                if (cref != null && cA != null && frameBitmap != null) {
                    val sc2 = max(
                        HtmlMotionTrackerEngine.colScore(frameBitmap, X, Y, cref!!, PS, 100),
                        0.9f * HtmlMotionTrackerEngine.colScore(frameBitmap, X, Y, cA!!, PS, 100)
                    )
                    val curPatch = HtmlMotionTrackerEngine.colPatch(frameBitmap, X, Y, PS)
                    val flat = good && HtmlMotionTrackerEngine.contrast(curPatch, PS) < 0.25f * sdA
                    if (!good || ((sc2 < 0.45f || flat) && !(ffUsed && ffInl >= 6))) {
                        val Rc = min((min(frameW, frameH) * 0.18f).roundToInt(), max(42, (spd / sc * 2.5f + 36f + ls * 16f).roundToInt()))
                        val cx0 = pcx / sc
                        val cy0 = pcy / sc
                        val thr = if (spd > 8f) max(0.32f, 0.50f - 0.03f * ls) else max(0.38f, 0.58f - 0.03f * ls)
                        val pipeGood = good
                        val pgX = X
                        val pgY = Y
                        var bS = 0f
                        var bx = 0f
                        var by = 0f
                        val stp = if (Rc > 80) 3 else 2

                        var yScan = (cy0 - Rc).roundToInt()
                        while (yScan <= cy0 + Rc) {
                            var xScan = (cx0 - Rc).roundToInt()
                            while (xScan <= cx0 + Rc) {
                                val s1 = max(
                                    HtmlMotionTrackerEngine.colScore(frameBitmap, xScan.toFloat(), yScan.toFloat(), cref!!, PS, 100),
                                    0.9f * HtmlMotionTrackerEngine.colScore(frameBitmap, xScan.toFloat(), yScan.toFloat(), cA!!, PS, 100)
                                )
                                if (s1 > bS) {
                                    bS = s1
                                    bx = xScan.toFloat()
                                    by = yScan.toFloat()
                                }
                                xScan += stp
                            }
                            yScan += stp
                        }

                        var rescued = false
                        if (bS >= thr && bS > sc2 + 0.10f) {
                            var fS = bS
                            var fx2 = bx
                            var fy2 = by
                            for (dy in -(stp - 1)..(stp - 1)) {
                                for (dx in -(stp - 1)..(stp - 1)) {
                                    val s1 = max(
                                        HtmlMotionTrackerEngine.colScore(frameBitmap, bx + dx, by + dy, cref!!, PS, 100),
                                        0.9f * HtmlMotionTrackerEngine.colScore(frameBitmap, bx + dx, by + dy, cA!!, PS, 100)
                                    )
                                    if (s1 > fS) {
                                        fS = s1
                                        fx2 = bx + dx
                                        fy2 = by + dy
                                    }
                                }
                            }
                            val rescuePatch = HtmlMotionTrackerEngine.colPatch(frameBitmap, fx2, fy2, PS)
                            val contrastOk = HtmlMotionTrackerEngine.contrast(rescuePatch, PS) >= 0.28f * sdA
                            val candDistFromLast = hypot(fx2 - lastX, fy2 - lastY)
                            val lkRescueRun = if (runT != null) HtmlMotionTrackerEngine.lk2(im, runT!!, fx2, fy2) else null
                            val lkRescueAnc = if (ancTp != null) HtmlMotionTrackerEngine.lk2(im, ancTp!!, fx2, fy2) else null
                            val bestRescueLk = when {
                                lkRescueAnc != null && lkRescueAnc.ncc >= 0.62f -> lkRescueAnc
                                lkRescueRun != null && lkRescueRun.ncc >= 0.56f -> lkRescueRun
                                else -> null
                            }
                            // Large spatial rescue jumps must be corroborated by strong LK structure (prevents background zig-zag)
                            val structureVerified = bestRescueLk != null || candDistFromLast <= Pf * 1.15f
                            if (contrastOk && structureVerified) {
                                var nx = bestRescueLk?.x ?: fx2
                                var ny = bestRescueLk?.y ?: fy2
                                if (hypot(nx - fx2, ny - fy2) > PS) {
                                    nx = fx2
                                    ny = fy2
                                }
                                X = nx
                                Y = ny
                                good = true
                                rescued = true
                                px = (X * sc).roundToInt().coerceIn(h, W - h - 1)
                                py = (Y * sc).roundToInt().coerceIn(h, H - h - 1)
                            }
                        }

                        if (!rescued && ls >= 5 && pipeGood && hypot(pgX * sc - pcx, pgY * sc - pcy) < Rc * sc && HtmlMotionTrackerEngine.contrast(HtmlMotionTrackerEngine.colPatch(frameBitmap, pgX, pgY, PS), PS) >= 0.25f * sdA) {
                            cA = HtmlMotionTrackerEngine.colPatch(frameBitmap, pgX, pgY, PS)
                            sdA = HtmlMotionTrackerEngine.contrast(cA!!, PS)
                            rescued = true
                        }

                        if (!rescued && good) {
                            good = false
                            px = lpx
                            py = lpy
                            X = lastX
                            Y = lastY
                        }
                    }
                }

                // 4B. Hybrid MediaPipe Face/Body Landmark Verification & Drift Anchor
                if (frameBitmap != null && mpSession != null && (mode == "Face" || mode == "Body")) {
                    val predNormX = ((if (good) X else (lastX + vx / sc)) / frameW.toFloat()).coerceIn(0.02f, 0.98f)
                    val predNormY = ((if (good) Y else (lastY + vy / sc)) / frameH.toFloat()).coerceIn(0.02f, 0.98f)
                    val mpDet = detectSubject(
                        videoFrame = frameBitmap,
                        mode = mode,
                        timestampMs = frameTimeUs / 1000L,
                        session = mpSession,
                        currentAimNormX = predNormX,
                        currentAimNormY = predNormY,
                        lockedAppearance = lockedAppearance,
                        lockedLandmarkIndex = lockedLandmarkIdx,
                        anchorRelX = anchorRelX,
                        anchorRelY = anchorRelY
                    )
                    if (mpDet != null) {
                        val mpX = mpDet.normX * frameW
                        val mpY = mpDet.normY * frameH
                        val distMp = hypot(mpX - lastX, mpY - lastY)
                        if (distMp < max(frameW, frameH) * 0.25f) {
                            if (!good) {
                                // Rescued by anatomical MediaPipe detection
                                val lkMp = if (runT != null) HtmlMotionTrackerEngine.lk2(im, runT!!, mpX, mpY) else null
                                if (lkMp != null && lkMp.ncc >= 0.65f && hypot(lkMp.x - mpX, lkMp.y - mpY) < Pf * 0.5f) {
                                    X = lkMp.x
                                    Y = lkMp.y
                                } else {
                                    X = mpX
                                    Y = mpY
                                }
                                good = true
                                px = (X * sc).roundToInt().coerceIn(h, W - h - 1)
                                py = (Y * sc).roundToInt().coerceIn(h, H - h - 1)
                            } else {
                                // Deadband-gated anatomical anchor prevents slow drift without injecting landmark jitter
                                val optDist = hypot(mpX - X, mpY - Y)
                                val deadbandPx = 3.2f
                                if (optDist > deadbandPx && optDist < Pf * 0.8f) {
                                    val pull = (((optDist - deadbandPx) / optDist) * 0.12f).coerceIn(0f, 0.12f)
                                    X += (mpX - X) * pull
                                    Y += (mpY - Y) * pull
                                    px = (X * sc).roundToInt().coerceIn(h, W - h - 1)
                                    py = (Y * sc).roundToInt().coerceIn(h, H - h - 1)
                                }
                            }
                        }
                    }
                }

                // 5. Velocity, Sub-pixel Noise Deadband, Spike Gate, and Template Learning
                if (good) {
                    val stepDist = hypot(X - lastX, Y - lastY)
                    // Anti-zigzag spike gate: reject sudden uncorroborated single-frame teleports
                    val maxStepPx = max(frameW, frameH) * 0.14f
                    if (stepDist > maxStepPx && ls == 0 && frameBitmap != null) {
                        val clampRatio = maxStepPx / stepDist
                        X = lastX + (X - lastX) * clampRatio
                        Y = lastY + (Y - lastY) * clampRatio
                    }
                    if (stepDist < 0.55f) {
                        X = lastX * 0.65f + X * 0.35f
                        Y = lastY * 0.65f + Y * 0.35f
                    }
                    if (frameBitmap != null) {
                        cref = HtmlMotionTrackerEngine.colPatch(frameBitmap, X, Y, PS)
                        val t2 = HtmlMotionTrackerEngine.mkTp2(im, X, Y, Pf)
                        if (t2 != null) runT = t2
                    }
                    vx = 0.35f * vx + 0.65f * ((X - lastX) * sc)
                    vy = 0.35f * vy + 0.65f * ((Y - lastY) * sc)
                    ls = 0
                    lastX = X
                    lastY = Y
                } else {
                    X = lastX
                    Y = lastY
                    vx *= 0.5f
                    vy *= 0.5f
                    ls++
                }
                prevIm?.pyr = null
                prevIm = im

                val normPtX = (X / frameW.toFloat()).coerceIn(0.01f, 0.99f)
                val normPtY = (Y / frameH.toFloat()).coerceIn(0.01f, 0.99f)
                val matchConfidence = if (good) 0.95f else 0.15f

                if (!good && ls >= 3 && pauseOnLoss && i > (if (fromFrameIndex >= 0) fromFrameIndex else startFrame)) {
                    outPoints.add(PointF(normPtX, normPtY))
                    outManual.add(false)
                    outLost.add(true)
                    outConf.add(matchConfidence)
                    outTimes.add(frameTimelineTimeSecs)
                    outTimeUs.add(frameTimeUs)
                    if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                        safeRecycleRetrieverBitmap(frameBitmap)
                        abortedBySessionInvalidation = true
                        return@withContext
                    }
                    emitPreviewBitmap(frameBitmap)
                    onFrameTracked(i, frameTimelineTimeSecs, normPtX, normPtY, false, matchConfidence, false, true)
                    onObjectLost?.invoke(i, frameTimelineTimeSecs, normPtX, normPtY)
                    safeRecycleRetrieverBitmap(frameBitmap)
                    break
                }

                outPoints.add(PointF(normPtX, normPtY))
                outManual.add(false)
                outLost.add(!good)
                outConf.add(matchConfidence)
                outTimes.add(frameTimelineTimeSecs)
                outTimeUs.add(frameTimeUs)

                if (!coroutineContext.isActive || isSessionValid?.invoke() == false) {
                    safeRecycleRetrieverBitmap(frameBitmap)
                    abortedBySessionInvalidation = true
                    return@withContext
                }
                val progress = (((i - startFrame + 1).toFloat() / framesToProcess) * 100f).coerceIn(0f, 100f)
                onProgress(progress)
                val liveSmoothed = liveFilter.filter(normPtX, normPtY)
                emitPreviewBitmap(frameBitmap)
                onFrameTracked(
                    i,
                    frameTimelineTimeSecs,
                    liveSmoothed.x.coerceIn(0.01f, 0.99f),
                    liveSmoothed.y.coerceIn(0.01f, 0.99f),
                    good,
                    matchConfidence,
                    false,
                    !good
                )
                kotlinx.coroutines.yield()

                safeRecycleRetrieverBitmap(frameBitmap)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Tracking process failed unexpectedly: ${t.message}", t)
            abortedBySessionInvalidation = true
            onSourceInvalid?.invoke("Tracking process failed: ${t.message ?: t.javaClass.simpleName}")
            return@withContext
        } finally {
            try {
                seqDecoder?.close()
            } catch (_: Exception) {}
            try {
                mpSession?.close()
            } catch (_: Exception) {}
            try {
                retriever?.release()
            } catch (e: Exception) {
                // ignore
            }
        }

        // Fill lost runs by linear interpolation between nearest valid frames
        var kIdx = 1
        while (kIdx < outPoints.size) {
            if (!outLost[kIdx]) {
                kIdx++
                continue
            }
            var b = kIdx
            while (b < outPoints.size && outLost[b]) b++
            if (b < outPoints.size) {
                val prevGood = outPoints[kIdx - 1]
                val nextGood = outPoints[b]
                for (k in kIdx until b) {
                    val f = (k - kIdx + 1).toFloat() / (b - kIdx + 1).toFloat()
                    outPoints[k] = PointF(
                        prevGood.x + (nextGood.x - prevGood.x) * f,
                        prevGood.y + (nextGood.y - prevGood.y) * f
                    )
                }
            } else {
                val prevGood = outPoints[kIdx - 1]
                for (k in kIdx until outPoints.size) {
                    outPoints[k] = PointF(prevGood.x, prevGood.y)
                }
            }
            kIdx = b
        }

        // Apply zig-zag despiker + HTML 1€ (Euro) adaptive filter: strong jitter dampening when slow, zero lag when fast
        val smoothedPoints = HtmlMotionTrackerEngine.applyEuroFilter(outPoints, outManual, smoothing = 52f)

        val finalResults = smoothedPoints.indices.map { idx ->
            TrackingResult(
                frameIndex = idx,
                timeSecs = outTimes[idx],
                timestampMs = outTimeUs[idx] / 1000L,
                targetX = smoothedPoints[idx].x,
                targetY = smoothedPoints[idx].y,
                confidence = outConf[idx],
                isValid = !outLost[idx],
                isManual = outManual[idx],
                isLost = outLost[idx],
                label = mode
            )
        }

        if (abortedBySessionInvalidation || !coroutineContext.isActive || isSessionValid?.invoke() == false) {
            return@withContext
        }

        onProgress(100f)
        Log.d(TAG, "Completed HTML Ultra motion tracking for $mode: ${finalResults.count { it.isValid }}/${finalResults.size} valid frames")
        onComplete(finalResults)
    }
}
