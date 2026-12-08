package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight on-device MediaPipe proposal detectors feeding genuine spatial prompts into [Sam2OnnxEngine]:
 *  - Object Mode: `efficientdet_lite0.tflite` (80 general COCO categories — cars, bikes, people, animals, products, etc.)
 *  - Body Mode: `efficientdet_lite0` ("person") + `selfie_multiclass_256x256.tflite` (hair, skin, clothes, accessories)
 *    preserving distinct persistent person object IDs across frames.
 */
object OnDeviceObjectProposalHelper {

    private const val TAG = "OnDeviceObjectProposal"

    data class DetectedBox(
        val label: String,
        val score: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float
    ) {
        val centerX: Float get() = (minX + maxX) * 0.5f
        val centerY: Float get() = (minY + maxY) * 0.5f
        val area: Float get() = ((maxX - minX) * (maxY - minY)).coerceAtLeast(0.0001f)
    }

    interface ProposalSession : AutoCloseable {
        fun proposeObjectMode(
            bitmap: Bitmap,
            anchorX: Float,
            anchorY: Float
        ): List<Sam2PromptGroup>

        fun proposeBodyMode(
            bitmap: Bitmap,
            anchorX: Float,
            anchorY: Float,
            previousPersonCentroids: Map<Int, Pair<Float, Float>> = emptyMap()
        ): Pair<List<Sam2PromptGroup>, Map<Int, Pair<Float, Float>>>

        fun releaseUnusedForMode(targetMode: String) {}
    }

    /** Optional test hook so Robolectric JVM tests can inject deterministic detections without Android JNI `.so`. */
    @Volatile
    internal var testSessionFactory: ((Context) -> ProposalSession)? = null

    fun openSession(context: Context): ProposalSession {
        testSessionFactory?.let { return it(context) }
        if (!Sam2ModelManager.areAllModelsVerified(context)) {
            throw Sam2ModelNotReadyException(
                "Proposal models (efficientdet_lite0 / selfie_multiclass) are not verified on disk."
            )
        }
        return AndroidMediaPipeProposalSession(context)
    }

    private class AndroidMediaPipeProposalSession(context: Context) : ProposalSession {

        private val appContext: Context = context.applicationContext ?: context
        private val initLock = Any()

        @Volatile
        private var objectDetector: ObjectDetector? = null
        @Volatile
        private var objectDetectorAttempted = false

        @Volatile
        private var bodyMulticlassSegmenter: ImageSegmenter? = null
        @Volatile
        private var bodySegmenterAttempted = false

        @Volatile
        private var closedFlag = false

        private var reusableBodyMaskBytes: ByteArray? = null
        private var cachedDetBitmapKey: Long = 0L
        private var cachedDetectedBoxes: List<DetectedBox>? = null
        private var cachedBodySegBitmapKey: Long = 0L
        private var cachedBodySegCues: BodySegCues? = null

        private fun computeFrameKey(bmp: Bitmap): Long {
            val w = bmp.width
            val h = bmp.height
            var hash = (w.toLong() shl 32) xor h.toLong()
            if (w <= 0 || h <= 0 || bmp.isRecycled) return hash
            for (sy in 0 until 8) {
                val y = ((sy * 2 + 1) * h) / 16
                for (sx in 0 until 8) {
                    val x = ((sx * 2 + 1) * w) / 16
                    hash = hash * 31L + bmp.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1)).toLong()
                }
            }
            return hash
        }

        private fun getOrCreateObjectDetector(): ObjectDetector? {
            if (objectDetectorAttempted) return objectDetector
            return synchronized(initLock) {
                if (objectDetectorAttempted) return@synchronized objectDetector
                objectDetectorAttempted = true
                val detFile: File = Sam2ModelManager.artifactFile(appContext, "efficientdet_lite0")
                objectDetector = try {
                    val baseOpts = BaseOptions.builder()
                        .setModelAssetPath(detFile.absolutePath)
                        .build()
                    val opts = ObjectDetector.ObjectDetectorOptions.builder()
                        .setBaseOptions(baseOpts)
                        .setRunningMode(RunningMode.IMAGE)
                        .setMaxResults(10)
                        .setScoreThreshold(0.22f)
                        .build()
                    ObjectDetector.createFromOptions(appContext, opts)
                } catch (t: Throwable) {
                    Log.w(TAG, "ObjectDetector init error: ${t.message}")
                    null
                }
                objectDetector
            }
        }

        private fun getOrCreateBodySegmenter(): ImageSegmenter? {
            if (bodySegmenterAttempted) return bodyMulticlassSegmenter
            return synchronized(initLock) {
                if (bodySegmenterAttempted) return@synchronized bodyMulticlassSegmenter
                bodySegmenterAttempted = true
                val segFile: File = Sam2ModelManager.artifactFile(appContext, "selfie_multiclass")
                bodyMulticlassSegmenter = try {
                    val baseOpts = BaseOptions.builder()
                        .setModelAssetPath(segFile.absolutePath)
                        .build()
                    val opts = ImageSegmenter.ImageSegmenterOptions.builder()
                        .setBaseOptions(baseOpts)
                        .setRunningMode(RunningMode.IMAGE)
                        .setOutputCategoryMask(true)
                        .setOutputConfidenceMasks(false)
                        .build()
                    ImageSegmenter.createFromOptions(appContext, opts)
                } catch (t: Throwable) {
                    Log.w(TAG, "Selfie multiclass ImageSegmenter init error: ${t.message}")
                    null
                }
                bodyMulticlassSegmenter
            }
        }

        override fun releaseUnusedForMode(targetMode: String) {
            val norm = MediaPipeCutoutEngine.normalizeTargetMode(targetMode)
            synchronized(initLock) {
                if (closedFlag) return
                if (norm == MediaPipeCutoutEngine.TARGET_CUSTOM) {
                    runCatching { objectDetector?.close() }
                    objectDetector = null
                    objectDetectorAttempted = false
                    runCatching { bodyMulticlassSegmenter?.close() }
                    bodyMulticlassSegmenter = null
                    bodySegmenterAttempted = false
                    reusableBodyMaskBytes = null
                } else if (norm == MediaPipeCutoutEngine.TARGET_OBJECT) {
                    runCatching { bodyMulticlassSegmenter?.close() }
                    bodyMulticlassSegmenter = null
                    bodySegmenterAttempted = false
                    reusableBodyMaskBytes = null
                    cachedBodySegBitmapKey = 0L
                    cachedBodySegCues = null
                }
            }
        }

        private fun detectAllBoxes(bitmap: Bitmap): List<DetectedBox> {
            val frameKey = computeFrameKey(bitmap)
            synchronized(initLock) {
                if (closedFlag) return emptyList()
                cachedDetectedBoxes?.takeIf { cachedDetBitmapKey == frameKey }?.let { return it }
            }
            val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            return synchronized(initLock) {
                if (closedFlag) return@synchronized emptyList()
                cachedDetectedBoxes?.takeIf { cachedDetBitmapKey == frameKey }?.let { return@synchronized it }
                val det = getOrCreateObjectDetector() ?: return@synchronized emptyList()
                try {
                    val w = argb.width.toFloat().coerceAtLeast(1f)
                    val h = argb.height.toFloat().coerceAtLeast(1f)
                    val res = det.detect(BitmapImageBuilder(argb).build())
                    val boxes = res.detections().mapNotNull { d ->
                        val cat = d.categories().firstOrNull()
                        val label = cat?.categoryName()?.lowercase()?.trim().orEmpty()
                        val score = cat?.score() ?: 0f
                        val box = d.boundingBox()
                        val minX = (box.left / w).coerceIn(0f, 1f)
                        val minY = (box.top / h).coerceIn(0f, 1f)
                        val maxX = (box.right / w).coerceIn(0f, 1f)
                        val maxY = (box.bottom / h).coerceIn(0f, 1f)
                        if (maxX - minX < 0.02f || maxY - minY < 0.02f) null
                        else DetectedBox(label, score, minX, minY, maxX, maxY)
                    }
                    cachedDetBitmapKey = frameKey
                    cachedDetectedBoxes = boxes
                    boxes
                } catch (t: Throwable) {
                    Log.w(TAG, "ObjectDetector inference error: ${t.message}")
                    emptyList()
                }
            }.also {
                if (argb !== bitmap && !argb.isRecycled) argb.recycle()
            }
        }

        override fun proposeObjectMode(
            bitmap: Bitmap,
            anchorX: Float,
            anchorY: Float
        ): List<Sam2PromptGroup> {
            val boxes = detectAllBoxes(bitmap)
            return buildObjectProposalGroups(boxes, anchorX, anchorY)
        }

        override fun proposeBodyMode(
            bitmap: Bitmap,
            anchorX: Float,
            anchorY: Float,
            previousPersonCentroids: Map<Int, Pair<Float, Float>>
        ): Pair<List<Sam2PromptGroup>, Map<Int, Pair<Float, Float>>> {
            val personBoxes = detectAllBoxes(bitmap).filter { it.label == "person" }
            val segCues = extractBodyClassCues(bitmap)
            return buildBodyProposalGroups(
                personBoxes = personBoxes,
                segCues = segCues,
                anchorX = anchorX,
                anchorY = anchorY,
                previousPersonCentroids = previousPersonCentroids
            )
        }

        private fun extractBodyClassCues(bitmap: Bitmap): BodySegCues {
            val frameKey = computeFrameKey(bitmap)
            synchronized(initLock) {
                if (closedFlag) return BodySegCues(emptyList(), emptyList())
                cachedBodySegCues?.takeIf { cachedBodySegBitmapKey == frameKey }?.let { return it }
            }
            val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            return synchronized(initLock) {
                if (closedFlag) return@synchronized BodySegCues(emptyList(), emptyList())
                cachedBodySegCues?.takeIf { cachedBodySegBitmapKey == frameKey }?.let { return@synchronized it }
                val seg = getOrCreateBodySegmenter() ?: return@synchronized BodySegCues(emptyList(), emptyList())
                try {
                    val res = seg.segment(BitmapImageBuilder(argb).build())
                    val catImg = res.categoryMask().orElse(null) ?: return@synchronized BodySegCues(emptyList(), emptyList())
                    val mw = catImg.width.coerceAtLeast(1)
                    val mh = catImg.height.coerceAtLeast(1)
                    val buf: ByteBuffer = ByteBufferExtractor.extract(catImg)
                    buf.rewind()
                    val byteCount = min(mw * mh, buf.remaining())
                    val bytes = reusableBodyMaskBytes?.takeIf { it.size == byteCount }
                        ?: ByteArray(byteCount).also { reusableBodyMaskBytes = it }
                    buf.get(bytes, 0, byteCount)
                    val cues = extractBodyCuesFromMask(bytes, mw, mh)
                    cachedBodySegBitmapKey = frameKey
                    cachedBodySegCues = cues
                    cues
                } catch (_: Throwable) {
                    BodySegCues(emptyList(), emptyList())
                }
            }.also {
                if (argb !== bitmap && !argb.isRecycled) argb.recycle()
            }
        }

        override fun close() {
            if (closedFlag) return
            closedFlag = true
            synchronized(initLock) {
                runCatching { objectDetector?.close() }
                objectDetector = null
                objectDetectorAttempted = false
                runCatching { bodyMulticlassSegmenter?.close() }
                bodyMulticlassSegmenter = null
                bodySegmenterAttempted = false
                reusableBodyMaskBytes = null
                cachedDetBitmapKey = 0L
                cachedDetectedBoxes = null
                cachedBodySegBitmapKey = 0L
                cachedBodySegCues = null
            }
        }
    }

    internal data class BodySegCues(
        val fgPoints: List<Pair<Float, Float>>,
        val bgPoints: List<Pair<Float, Float>>,
        val fgBox: DetectedBox? = null
    )

    private val OVERSIZED_CONTAINER_LABELS = setOf("tv", "laptop", "dining table", "bed", "book")

    /**
     * Selects Object-mode SAM 2 prompts while filtering out oversized low-confidence screen/furniture
     * false positives (e.g. a mobile video player frame misclassified as `tv` covering >60% of the canvas).
     */
    internal fun buildObjectProposalGroups(
        rawBoxes: List<DetectedBox>,
        anchorX: Float,
        anchorY: Float
    ): List<Sam2PromptGroup> {
        val ax = anchorX.coerceIn(0.01f, 0.99f)
        val ay = anchorY.coerceIn(0.01f, 0.99f)

        val validBoxes = rawBoxes.filterNot { b ->
            val touchedEdges = (if (b.minX <= 0.03f) 1 else 0) +
                (if (b.maxX >= 0.97f) 1 else 0) +
                (if (b.minY <= 0.03f) 1 else 0) +
                (if (b.maxY >= 0.97f) 1 else 0)
            b.label in OVERSIZED_CONTAINER_LABELS &&
                b.area >= 0.55f &&
                touchedEdges >= 2 &&
                b.score < 0.60f
        }

        if (validBoxes.isEmpty()) {
            return listOf(
                Sam2PromptGroup(
                    objectId = 1,
                    points = listOf(Sam2PromptPoint(1, ax, ay, isPositive = true))
                )
            )
        }

        val userMovedTap = hypot(ax - 0.5f, ay - 0.5f) > 0.04f
        val boxesContainingTap = validBoxes.filter { b ->
            ax in (b.minX - 0.025f)..(b.maxX + 0.025f) &&
                ay in (b.minY - 0.025f)..(b.maxY + 0.025f)
        }

        // If user tapped explicitly on an object that COCO detector missed, never hijack the tap onto a distant box.
        if (userMovedTap && boxesContainingTap.isEmpty()) {
            return listOf(
                Sam2PromptGroup(
                    objectId = 1,
                    points = listOf(Sam2PromptPoint(1, ax, ay, isPositive = true))
                )
            )
        }

        val candidateBoxes = boxesContainingTap.ifEmpty { validBoxes }
        val primary = candidateBoxes.maxByOrNull { b ->
            val insideBonus = if (ax in b.minX..b.maxX && ay in b.minY..b.maxY) 2.5f else 1f
            val dist = hypot(b.centerX - ax, b.centerY - ay)
            val centerWeight = (1.35f - dist).coerceIn(0.3f, 1.35f)
            // Slightly prefer tighter containing boxes when user tapped a specific sub-object inside a larger scene
            val areaWeight = if (userMovedTap && boxesContainingTap.isNotEmpty()) {
                (1.1f - b.area.coerceIn(0.02f, 0.90f) * 0.5f)
            } else {
                0.4f + b.area.coerceIn(0.02f, 0.75f)
            }
            b.score * insideBonus * centerWeight * areaWeight
        } ?: candidateBoxes.first()

        val seedX = (if (userMovedTap) ax else primary.centerX).coerceIn(0.02f, 0.98f)
        val seedY = (if (userMovedTap) ay else primary.centerY).coerceIn(0.02f, 0.98f)
        return listOf(
            Sam2PromptGroup(
                objectId = 1,
                points = listOf(Sam2PromptPoint(1, seedX, seedY, isPositive = true)),
                box = Sam2BoxPrompt(1, primary.minX, primary.minY, primary.maxX, primary.maxY)
            )
        )
    }

    /**
     * Extracts foreground part centroids (`face-skin`, `clothes`, `hair`, `body-skin`, `accessories`)
     * without computing a destructive global background centroid across left/right margins
     * (which would otherwise land inside the centered subject).
     */
    internal fun extractBodyCuesFromMask(bytes: ByteArray, mw: Int, mh: Int): BodySegCues {
        if (mw <= 0 || mh <= 0 || bytes.size < mw * mh) {
            return BodySegCues(emptyList(), emptyList())
        }
        val classSumsX = DoubleArray(6)
        val classSumsY = DoubleArray(6)
        val classCounts = IntArray(6)
        var fgMinX = 1f
        var fgMinY = 1f
        var fgMaxX = 0f
        var fgMaxY = 0f
        var fgTotal = 0

        val step = max(1, min(mw, mh) / 48)
        for (y in 0 until mh step step) {
            val row = y * mw
            val ny = y.toFloat() / mh
            for (x in 0 until mw step step) {
                val c = bytes[row + x].toInt() and 0xFF
                val nx = x.toFloat() / mw
                if (c in 0..5) {
                    classSumsX[c] += nx.toDouble()
                    classSumsY[c] += ny.toDouble()
                    classCounts[c]++
                    if (c >= 1) {
                        fgTotal++
                        if (nx < fgMinX) fgMinX = nx
                        if (ny < fgMinY) fgMinY = ny
                        if (nx > fgMaxX) fgMaxX = nx
                        if (ny > fgMaxY) fgMaxY = ny
                    }
                }
            }
        }

        val fgPts = mutableListOf<Pair<Float, Float>>()
        for (c in intArrayOf(3, 4, 1, 2, 5)) {
            if (classCounts[c] >= 4) {
                fgPts.add(
                    (classSumsX[c] / classCounts[c]).toFloat().coerceIn(0.02f, 0.98f) to
                        (classSumsY[c] / classCounts[c]).toFloat().coerceIn(0.02f, 0.98f)
                )
            }
        }

        val fgBox = if (fgTotal >= 16 && fgMaxX > fgMinX + 0.04f && fgMaxY > fgMinY + 0.04f) {
            DetectedBox(
                label = "person",
                score = 0.75f,
                minX = (fgMinX - 0.02f).coerceIn(0f, 0.98f),
                minY = (fgMinY - 0.02f).coerceIn(0f, 0.98f),
                maxX = (fgMaxX + 0.02f).coerceIn(0.02f, 1f),
                maxY = (fgMaxY + 0.02f).coerceIn(0.02f, 1f)
            )
        } else null

        // Only emit outer-corner background points if a corner is purely background outside fgBox
        val safeBgPts = mutableListOf<Pair<Float, Float>>()
        val corners = listOf(0.03f to 0.03f, 0.97f to 0.03f, 0.03f to 0.97f, 0.97f to 0.97f)
        for ((cx, cy) in corners) {
            val px = (cx * (mw - 1)).toInt().coerceIn(0, mw - 1)
            val py = (cy * (mh - 1)).toInt().coerceIn(0, mh - 1)
            val c = bytes[py * mw + px].toInt() and 0xFF
            val outsideFg = fgBox == null || cx !in fgBox.minX..fgBox.maxX || cy !in fgBox.minY..fgBox.maxY
            if (c == 0 && outsideFg) {
                safeBgPts.add(cx to cy)
                if (safeBgPts.size >= 2) break
            }
        }

        return BodySegCues(fgPts, safeBgPts, fgBox)
    }

    /**
     * Builds Body-mode prompt groups combining detected person boxes, selfie-multiclass cues,
     * and the user's aim reticle `(anchorX, anchorY)`. If the user aims at a person missed by the
     * box detector (e.g. a speaker in a multi-person podcast scene), adds an aimed prompt group so
     * that person is never silently dropped.
     */
    internal fun buildBodyProposalGroups(
        personBoxes: List<DetectedBox>,
        segCues: BodySegCues,
        anchorX: Float,
        anchorY: Float,
        previousPersonCentroids: Map<Int, Pair<Float, Float>> = emptyMap()
    ): Pair<List<Sam2PromptGroup>, Map<Int, Pair<Float, Float>>> {
        val ax = anchorX.coerceIn(0.01f, 0.99f)
        val ay = anchorY.coerceIn(0.01f, 0.99f)
        val userMovedAim = hypot(ax - 0.5f, ay - 0.5f) > 0.04f

        if (personBoxes.isEmpty()) {
            val points = if (segCues.fgPoints.isNotEmpty()) {
                val base = segCues.fgPoints.map { (x, y) -> Sam2PromptPoint(1, x, y, isPositive = true) }.toMutableList()
                if (userMovedAim) {
                    base.add(0, Sam2PromptPoint(1, ax, ay, isPositive = true))
                }
                base
            } else {
                listOf(Sam2PromptPoint(1, ax, ay, isPositive = true))
            }
            val boxPrompt = segCues.fgBox?.takeIf { !userMovedAim && it.area in 0.05f..0.92f }?.let { b ->
                Sam2BoxPrompt(1, b.minX, b.minY, b.maxX, b.maxY)
            }
            val groups = listOf(Sam2PromptGroup(objectId = 1, points = points, box = boxPrompt))
            return groups to mapOf(1 to (ax to ay))
        }

        // Assign persistent IDs by nearest prior person centroid (supports multiple people cleanly)
        val assignedIds = mutableMapOf<DetectedBox, Int>()
        val usedIds = mutableSetOf<Int>()
        var nextNewId = (previousPersonCentroids.keys.maxOrNull() ?: 0) + 1

        val sortedBoxes = personBoxes.sortedByDescending { it.score * it.area }
        for (b in sortedBoxes) {
            var bestId: Int? = null
            var bestDist = 0.25f
            for ((pid, prev) in previousPersonCentroids) {
                if (pid in usedIds) continue
                val d = hypot(b.centerX - prev.first, b.centerY - prev.second)
                if (d < bestDist) {
                    bestDist = d
                    bestId = pid
                }
            }
            val pid = bestId ?: nextNewId++
            usedIds.add(pid)
            assignedIds[b] = pid
        }

        val updatedCentroids = linkedMapOf<Int, Pair<Float, Float>>()
        val groups = sortedBoxes.map { b ->
            val pid = assignedIds.getValue(b)
            updatedCentroids[pid] = b.centerX to b.centerY
            val pts = mutableListOf<Sam2PromptPoint>()
            val anchorInsideBox = ax in (b.minX - 0.04f)..(b.maxX + 0.04f) &&
                ay in (b.minY - 0.04f)..(b.maxY + 0.04f)
            if (anchorInsideBox && userMovedAim) {
                pts.add(Sam2PromptPoint(pid, ax, ay, isPositive = true))
            }
            pts.add(Sam2PromptPoint(pid, b.centerX, b.centerY, isPositive = true))
            segCues.fgPoints
                .filter { (x, y) -> x in b.minX..b.maxX && y in b.minY..b.maxY }
                .take(3)
                .forEach { (x, y) -> pts.add(Sam2PromptPoint(pid, x, y, isPositive = true)) }
            Sam2PromptGroup(
                objectId = pid,
                points = pts.distinctBy { "${(it.normX * 200).toInt()}_${(it.normY * 200).toInt()}_${it.isPositive}" },
                box = Sam2BoxPrompt(pid, b.minX, b.minY, b.maxX, b.maxY)
            )
        }.toMutableList()

        // If the aimed coordinate falls outside every detected person box, add a dedicated aimed group
        // so people missed by EfficientDet in multi-person frames (e.g. podcast/portrait) are still segmented.
        val anchorCoveredByAnyBox = sortedBoxes.any { b ->
            ax in (b.minX - 0.04f)..(b.maxX + 0.04f) &&
                ay in (b.minY - 0.04f)..(b.maxY + 0.04f)
        }
        if (!anchorCoveredByAnyBox && userMovedAim) {
            val aimedId = nextNewId++
            val nearbyCues = segCues.fgPoints
                .filter { (x, y) -> hypot(x - ax, y - ay) < 0.25f }
                .take(2)
                .map { (x, y) -> Sam2PromptPoint(aimedId, x, y, isPositive = true) }
            val aimedPts = listOf(Sam2PromptPoint(aimedId, ax, ay, isPositive = true)) + nearbyCues
            updatedCentroids[aimedId] = ax to ay
            groups.add(0, Sam2PromptGroup(objectId = aimedId, points = aimedPts))
        }

        return groups to updatedCentroids
    }
}
