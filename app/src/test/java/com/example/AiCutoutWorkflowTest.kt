package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CutoutPromptPoint
import com.example.ui.screens.CutoutSettingsView
import com.example.ui.screens.EditorCanvasView
import com.example.ui.screens.EditorTimelineSequencer
import com.example.ui.screens.FullscreenPreviewOverlay
import com.example.ui.screens.LayerZoomHandle
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.classifyLayerZoomHitTarget
import com.example.ui.screens.computeLayerZoomScale
import com.example.ui.screens.mapCutoutCanvasPointToNormalized
import com.example.ui.screens.mapCutoutNormalizedToCanvas
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.AndroidOrtSam2Backend
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.CutoutFrameBaker
import com.example.utils.CutoutSegmentationHelper
import com.example.utils.Media3VideoExporter
import com.example.utils.MediaPipeCutoutEngine
import com.example.utils.OnDeviceObjectProposalHelper
import com.example.utils.ProjectPersistenceManager
import com.example.utils.Sam2Backend
import com.example.utils.Sam2BoxPrompt
import com.example.utils.Sam2DecodedCandidates
import com.example.utils.Sam2DecodedMask
import com.example.utils.Sam2ModelManager
import com.example.utils.Sam2ModelNotReadyException
import com.example.utils.Sam2OnnxEngine
import com.example.utils.Sam2PromptGroup
import com.example.utils.Sam2PromptPoint
import com.example.utils.Sam2VisionFeatures
import com.example.utils.SamuraiKalmanFilter
import com.example.utils.UnsupportedOnnxOperatorException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiCutoutWorkflowTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val tempFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        MediaPipeCutoutEngine.clearPreviewCaches()
        MediaPipeCutoutEngine.resetSessionCountersForTest()
        Sam2OnnxEngine.testBackendFactory = null
        OnDeviceObjectProposalHelper.testSessionFactory = null
        CutoutFrameBaker.batchSizeOverrideForTest = null
        CutoutFrameBaker.forceKeyframeTrackingForTest = false
        Sam2ModelManager.testArtifactsOverride = null
        Sam2ModelManager.customTransport = null
        CutoutFrameBaker.clearAllCache(ctx)
        File(ctx.filesDir, "ai_models").deleteRecursively()
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
    }

    /**
     * Stateful test implementation of the 5-graph SAM 3.1 backend that exercises real spatial/color
     * logit masks, 7-slot memory updates, memory attention conditioning, temporal pointer offsets,
     * multi-object tracking, and occlusion detection without requiring Android JNI `.so` libraries.
     */
    private open class SyntheticSam2Backend(
        override val imageSize: Int = 96,
        override val memoryFrames: Int = 7
    ) : Sam2Backend {

        var encodeImageCalls = 0
        var decodeMaskCalls = 0
        var encodeMemoryCalls = 0
        var attendMemoryCalls = 0
        var pointerTposCalls = 0
        var injectUnsupportedOpInGraph: String? = null

        override val memoryTemporalPosEnc: Array<FloatArray> = Array(7) { r ->
            FloatArray(64) { c -> ((r + 1) * 0.01f + c * 0.0001f) }
        }

        open override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
            if (injectUnsupportedOpInGraph == "vision_encoder") {
                throw UnsupportedOnnxOperatorException("vision_encoder", "Unsupported operator: MockVisionOp")
            }
            encodeImageCalls++
            val sz = imageSize
            val scaled = if (bitmap.width == sz && bitmap.height == sz) bitmap else Bitmap.createScaledBitmap(bitmap, sz, sz, true)
            val px = IntArray(sz * sz)
            scaled.getPixels(px, 0, sz, 0, 0, sz, sz)
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()

            // Store normalized pixel RGB inside feats0 (3 floats per pixel) so decodeMask inspects genuine image content
            val feats0 = FloatArray(px.size * 3)
            var totalSat = 0f
            var lumaMin = 255f
            var lumaMax = 0f
            for (i in px.indices) {
                val c = px[i]
                val r = Color.red(c).toFloat()
                val g = Color.green(c).toFloat()
                val b = Color.blue(c).toFloat()
                feats0[i * 3] = r
                feats0[i * 3 + 1] = g
                feats0[i * 3 + 2] = b
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                totalSat += (mx - mn)
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                if (lum < lumaMin) lumaMin = lum
                if (lum > lumaMax) lumaMax = lum
            }
            // Corner backdrop baseline in feats1[0..2], foreground spread in feats1[3]
            val c0 = px[0]
            val feats1 = floatArrayOf(
                Color.red(c0).toFloat(),
                Color.green(c0).toFloat(),
                Color.blue(c0).toFloat(),
                (lumaMax - lumaMin) + (totalSat / px.size.coerceAtLeast(1))
            )
            val feats2 = FloatArray(256 * 1024) { 0.1f }
            val feats2NoMem = FloatArray(1024 * 256) { -1f }
            val visionPos = FloatArray(256 * 1024) { 0.01f }
            return Sam2VisionFeatures(bitmap.width, bitmap.height, feats0, feats1, feats2, feats2NoMem, visionPos)
        }

        override fun decodeMask(
            feats0: FloatArray,
            feats1: FloatArray,
            feats2Cond: FloatArray,
            points: FloatArray,
            labels: IntArray,
            numPoints: Int,
            objectId: Int
        ): Sam2DecodedMask {
            if (injectUnsupportedOpInGraph == "mask_decoder") {
                throw UnsupportedOnnxOperatorException("mask_decoder", "Unsupported operator: MockDecoderOp")
            }
            decodeMaskCalls++
            val sz = imageSize
            val highRes = FloatArray(sz * sz)
            val lowRes = FloatArray(256 * 256)

            // Detect dark/occluded frames (no contrast & low luminance across image)
            val contrastSpan = feats1.getOrElse(3) { 0f }
            if (contrastSpan < 8f) {
                highRes.fill(-8f)
                lowRes.fill(-8f)
                return Sam2DecodedMask(objectId, lowRes, highRes, iou = 0.04f, objectScoreLogit = -5.5f, objectPointer256 = FloatArray(256))
            }

            // Collect positive/negative sample colors & locations
            val posCenters = mutableListOf<Pair<Float, Float>>()
            val posColors = mutableListOf<Triple<Float, Float, Float>>()
            val negCenters = mutableListOf<Pair<Float, Float>>()
            val negColors = mutableListOf<Triple<Float, Float, Float>>()
            var boxRect: FloatArray? = null

            var i = 0
            while (i < numPoints) {
                val px = (points[i * 2] / sz.toFloat()).coerceIn(0f, 1f)
                val py = (points[i * 2 + 1] / sz.toFloat()).coerceIn(0f, 1f)
                val lbl = labels[i]
                if (lbl == 2 && i + 1 < numPoints && labels[i + 1] == 3) {
                    val bx2 = (points[(i + 1) * 2] / sz.toFloat()).coerceIn(0f, 1f)
                    val by2 = (points[(i + 1) * 2 + 1] / sz.toFloat()).coerceIn(0f, 1f)
                    boxRect = floatArrayOf(min(px, bx2), min(py, by2), max(px, bx2), max(py, by2))
                    i += 2
                    continue
                }
                val sx = (px * (sz - 1)).toInt().coerceIn(0, sz - 1)
                val sy = (py * (sz - 1)).toInt().coerceIn(0, sz - 1)
                val off = (sy * sz + sx) * 3
                val rgb = Triple(feats0[off], feats0[off + 1], feats0[off + 2])
                if (lbl == 1) {
                    posCenters.add(px to py)
                    posColors.add(rgb)
                } else if (lbl == 0) {
                    negCenters.add(px to py)
                    negColors.add(rgb)
                }
                i++
            }

            // If memory-conditioned frame (labels[0] == -1), recover remembered target RGB from feats2Cond
            if (posColors.isEmpty() && feats2Cond.isNotEmpty() && feats2Cond[0] >= 0f) {
                posColors.add(Triple(feats2Cond[0], feats2Cond[1], feats2Cond[2]))
                posCenters.add(feats2Cond[3] to feats2Cond[4])
            }

            val bgR = feats1[0]
            val bgG = feats1[1]
            val bgB = feats1[2]

            var fgCount = 0
            for (y in 0 until sz) {
                val ny = y.toFloat() / sz
                for (x in 0 until sz) {
                    val nx = x.toFloat() / sz
                    val off = (y * sz + x) * 3
                    val r = feats0[off]
                    val g = feats0[off + 1]
                    val b = feats0[off + 2]

                    val bgDist = hypot((r - bgR).toDouble(), hypot((g - bgG).toDouble(), (b - bgB).toDouble())).toFloat()
                    var logit = if (posColors.isNotEmpty()) {
                        val bestPosDist = posColors.minOf { (pr, pg, pb) ->
                            hypot((r - pr).toDouble(), hypot((g - pg).toDouble(), (b - pb).toDouble())).toFloat()
                        }
                        val negBonus = if (negCenters.isEmpty()) 0f else {
                            val minNegSpatial = negCenters.minOf { (qx, qy) -> hypot(nx - qx, ny - qy) }
                            val minNegColor = negColors.minOf { (nr, ng, nb) ->
                                hypot((r - nr).toDouble(), hypot((g - ng).toDouble(), (b - nb).toDouble())).toFloat()
                            }
                            if (minNegSpatial < 0.14f || (minNegColor < 38f && bestPosDist > 25f)) 10f else 0f
                        }
                        // Soft radial gradient around color match so objectAdjust shifts boundary monotonically
                        val insideBox = boxRect?.let { nx in it[0]..it[2] && ny in it[1]..it[3] } ?: true
                        val base = when {
                            bestPosDist < 42f -> 3.6f - (bestPosDist / 42f) * 2.2f
                            bgDist > 75f && insideBox -> 1.4f - (bestPosDist / 260f) * 2.5f
                            else -> -3.8f
                        }
                        base - negBonus
                    } else {
                        if (bgDist > 50f) 3.0f else -4.0f
                    }

                    if (boxRect != null) {
                        val dBox = maxOf(boxRect[0] - nx, nx - boxRect[2], boxRect[1] - ny, ny - boxRect[3], 0f)
                        if (dBox > 0.05f) logit -= (dBox * 25f)
                    }

                    highRes[y * sz + x] = logit.coerceIn(-8f, 8f)
                    if (logit > 0f) fgCount++
                }
            }

            // Fill interior holes inside bounding foreground when prompted as whole object (car windshield test)
            if (boxRect != null && negCenters.isEmpty()) {
                val x0 = (boxRect[0] * sz).toInt().coerceIn(0, sz - 1)
                val x1 = (boxRect[2] * sz).toInt().coerceIn(0, sz - 1)
                val y0 = (boxRect[1] * sz).toInt().coerceIn(0, sz - 1)
                val y1 = (boxRect[3] * sz).toInt().coerceIn(0, sz - 1)
                for (y in y0..y1) {
                    var leftFg = -1
                    var rightFg = -1
                    for (x in x0..x1) {
                        if (highRes[y * sz + x] > 0f) {
                            if (leftFg < 0) leftFg = x
                            rightFg = x
                        }
                    }
                    if (leftFg in 0 until rightFg) {
                        for (x in leftFg..rightFg) {
                            if (highRes[y * sz + x] < 2.2f) highRes[y * sz + x] = 2.6f
                        }
                    }
                }
            }

            // Encode target color signature in objectPointer256[0..2]
            val ptr = FloatArray(256)
            if (posColors.isNotEmpty()) {
                ptr[0] = posColors[0].first
                ptr[1] = posColors[0].second
                ptr[2] = posColors[0].third
            }
            val score = if (fgCount > 8) 3.5f else -4.0f
            val iou = if (fgCount > 8) 0.94f else 0.10f
            return Sam2DecodedMask(objectId, lowRes, highRes, iou, score, ptr)
        }

        override fun encodeMemory(
            feats2: FloatArray,
            highResMask512: FloatArray,
            objectScoreLogit: Float,
            binarize: Float
        ): Pair<FloatArray, FloatArray> {
            if (injectUnsupportedOpInGraph == "memory_encoder") {
                throw UnsupportedOnnxOperatorException("memory_encoder", "Unsupported operator: MockMemEncOp")
            }
            encodeMemoryCalls++
            val sz = imageSize
            var sumX = 0f
            var sumY = 0f
            var cnt = 0
            for (y in 0 until sz) {
                for (x in 0 until sz) {
                    if (highResMask512[y * sz + x] > 0f) {
                        sumX += x.toFloat() / sz
                        sumY += y.toFloat() / sz
                        cnt++
                    }
                }
            }
            val memTokens = FloatArray(1024 * 64)
            memTokens[0] = objectScoreLogit
            memTokens[1] = if (cnt > 0) sumX / cnt else 0.5f
            memTokens[2] = if (cnt > 0) sumY / cnt else 0.5f
            val memPos = FloatArray(1024 * 64) { 0.01f }
            return memTokens to memPos
        }

        override fun attendMemory(
            currentVisionFeatures: FloatArray,
            currentVisionPos: FloatArray,
            memory: FloatArray,
            memoryPos: FloatArray
        ): FloatArray {
            if (injectUnsupportedOpInGraph == "memory_attention") {
                throw UnsupportedOnnxOperatorException("memory_attention", "Unsupported operator: Mod")
            }
            attendMemoryCalls++
            // Pass remembered target RGB stored in pointer section (offset 7 * 1024 * 64) + prior centroid into feats2Cond
            val ptrOffset = 7 * 1024 * 64
            val out = FloatArray(1024 * 256)
            out[0] = memory.getOrElse(ptrOffset) { -1f }
            out[1] = memory.getOrElse(ptrOffset + 1) { -1f }
            out[2] = memory.getOrElse(ptrOffset + 2) { -1f }
            out[3] = memory.getOrElse(1) { 0.5f }
            out[4] = memory.getOrElse(2) { 0.5f }
            return out
        }

        override fun encodePointerTemporalPos(normalizedDiffs16: FloatArray): FloatArray {
            if (injectUnsupportedOpInGraph == "pointer_tpos") {
                throw UnsupportedOnnxOperatorException("pointer_tpos", "Unsupported operator: MockTposOp")
            }
            pointerTposCalls++
            return FloatArray(16 * 64) { 0.02f }
        }

        override fun close() {}
    }

    private class SyntheticProposalSession(
        private val carBox: Sam2BoxPrompt? = Sam2BoxPrompt(1, 0.20f, 0.20f, 0.80f, 0.78f),
        private val personBoxesPerCall: List<List<Sam2BoxPrompt>> = emptyList()
    ) : OnDeviceObjectProposalHelper.ProposalSession {
        private var bodyCallIdx = 0

        override fun proposeObjectMode(bitmap: Bitmap, anchorX: Float, anchorY: Float): List<Sam2PromptGroup> {
            val box = carBox ?: Sam2BoxPrompt(1, 0.22f, 0.28f, 0.74f, 0.72f)
            val cx = ((box.minX + box.maxX) * 0.5f).coerceIn(0.02f, 0.98f)
            val cy = ((box.minY + box.maxY) * 0.5f).coerceIn(0.02f, 0.98f)
            return listOf(
                Sam2PromptGroup(
                    objectId = 1,
                    points = listOf(Sam2PromptPoint(1, cx, cy, isPositive = true)),
                    box = box
                )
            )
        }

        override fun proposeBodyMode(
            bitmap: Bitmap,
            anchorX: Float,
            anchorY: Float,
            previousPersonCentroids: Map<Int, Pair<Float, Float>>
        ): Pair<List<Sam2PromptGroup>, Map<Int, Pair<Float, Float>>> {
            val rawBoxes = if (personBoxesPerCall.isNotEmpty()) {
                personBoxesPerCall[min(bodyCallIdx++, personBoxesPerCall.size - 1)]
            } else {
                listOf(Sam2BoxPrompt(1, 0.30f, 0.15f, 0.70f, 0.85f))
            }
            val userMovedAim = hypot(anchorX - 0.5f, anchorY - 0.5f) > 0.04f
            val boxes = if (userMovedAim && rawBoxes.size > 1) {
                val containing = rawBoxes.filter { b ->
                    anchorX in (b.minX - 0.04f)..(b.maxX + 0.04f) &&
                        anchorY in (b.minY - 0.04f)..(b.maxY + 0.04f)
                }
                if (containing.isNotEmpty()) {
                    listOf(containing.minBy { b ->
                        val cx = (b.minX + b.maxX) * 0.5f
                        val cy = (b.minY + b.maxY) * 0.5f
                        hypot(cx - anchorX, cy - anchorY)
                    })
                } else {
                    rawBoxes
                }
            } else {
                rawBoxes
            }
            val usedIds = mutableSetOf<Int>()
            var nextId = (previousPersonCentroids.keys.maxOrNull() ?: 0) + 1
            val centroids = linkedMapOf<Int, Pair<Float, Float>>()
            val groups = boxes.map { b ->
                val cx = (b.minX + b.maxX) * 0.5f
                val cy = (b.minY + b.maxY) * 0.5f
                var bestId: Int? = null
                var bestDist = 0.25f
                for ((pid, prev) in previousPersonCentroids) {
                    if (pid in usedIds) continue
                    val d = hypot(cx - prev.first, cy - prev.second)
                    if (d < bestDist) {
                        bestDist = d
                        bestId = pid
                    }
                }
                val pid = bestId ?: nextId++
                usedIds.add(pid)
                centroids[pid] = cx to cy
                Sam2PromptGroup(
                    objectId = pid,
                    points = listOf(Sam2PromptPoint(pid, cx, cy, isPositive = true)),
                    box = b.copy(objectId = pid)
                )
            }
            return groups to centroids
        }

        override fun close() {}
    }

    private fun installSyntheticSam2Hooks(
        backend: SyntheticSam2Backend = SyntheticSam2Backend(),
        proposals: SyntheticProposalSession = SyntheticProposalSession()
    ): SyntheticSam2Backend {
        Sam2OnnxEngine.testBackendFactory = { backend }
        OnDeviceObjectProposalHelper.testSessionFactory = { proposals }
        return backend
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun createDummyVideoFile(ctx: Context, fileName: String): File {
        val f = File(ctx.filesDir, fileName)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(256) { (it % 127).toByte() })
        tempFiles.add(f)
        return f
    }

    private fun createSubjectFrame(width: Int = 180, height: Int = 180, offsetXRatio: Float = 0f): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(22, 34, 48))
        val dx = width * offsetXRatio
        canvas.drawRoundRect(
            width * 0.25f + dx,
            height * 0.30f,
            width * 0.72f + dx,
            height * 0.70f,
            18f,
            18f,
            Paint().apply { color = Color.rgb(245, 70, 35) }
        )
        return bmp
    }

    private fun createDarkOccludedFrame(width: Int = 180, height: Int = 180): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.rgb(18, 18, 22))
        return bmp
    }

    private fun createDualObjectFrame(width: Int = 180, height: Int = 180): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(20, 24, 32))
        canvas.drawCircle(width * 0.25f, height * 0.50f, width * 0.14f, Paint().apply { color = Color.rgb(235, 30, 50) })
        canvas.drawRect(width * 0.62f, height * 0.30f, width * 0.88f, height * 0.70f, Paint().apply { color = Color.rgb(20, 190, 235) })
        return bmp
    }

    private fun registerSyntheticCutoutVideo(
        file: File,
        width: Int = 160,
        height: Int = 160,
        fps: Int = 10,
        frameCount: Int = 5,
        frameProvider: ((Int) -> Bitmap)? = null
    ) {
        val durationMs = ((frameCount * 1000f) / fps).toInt()
        val ds = DataSource.toDataSource(file.absolutePath)
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, width.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, height.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_DURATION, durationMs.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT, frameCount.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE, fps.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "0")
        for (i in 0 until frameCount) {
            val exactUs = ((i.toFloat() / fps.toFloat()) * 1_000_000L).toLong()
            val bmp = frameProvider?.invoke(i) ?: createSubjectFrame(width, height)
            ShadowMediaMetadataRetriever.addFrame(ds, exactUs, bmp)
        }
    }

    private fun awaitCutoutBakeIdle(
        state: VideoEditorState,
        timeoutMs: Long = 15_000L,
        waitForCompose: Boolean = false
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (waitForCompose) composeTestRule.waitForIdle()
            val job = state.cutoutBakeJob
            if (!state.isCutoutBaking && (job == null || job.isCompleted)) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (waitForCompose) composeTestRule.waitForIdle()
                return
            }
            Thread.sleep(15L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitCutoutDetectIdle(
        state: VideoEditorState,
        timeoutMs: Long = 10_000L,
        waitForCompose: Boolean = false
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (waitForCompose) composeTestRule.waitForIdle()
            val job = state.cutoutDetectJob
            if (!state.isCutoutPreviewDetecting && (job == null || job.isCompleted)) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (waitForCompose) composeTestRule.waitForIdle()
                return
            }
            Thread.sleep(15L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun createDummyPhotoFile(ctx: Context, fileName: String, bmp: Bitmap): File {
        val f = File(ctx.filesDir, fileName)
        f.parentFile?.mkdirs()
        f.outputStream().use { os ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
        }
        tempFiles.add(f)
        return f
    }

    @Test
    fun `sam2 model manager downloads once with http 206 resume verifies sha256 cleans stale versions and reuses offline`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val payloadA = ByteArray(4096) { (it * 7).toByte() }
        val payloadB = ByteArray(2048) { (it * 13 + 3).toByte() }
        val specs = listOf(
            Sam2ModelManager.ModelArtifactSpec(
                id = "vision_encoder",
                relativePath = "sam2/vision_encoder.onnx",
                downloadUrl = "https://local.test/vision_encoder.onnx",
                expectedBytes = payloadA.size.toLong(),
                expectedSha256 = sha256Hex(payloadA)
            ),
            Sam2ModelManager.ModelArtifactSpec(
                id = "mask_decoder",
                relativePath = "sam2/mask_decoder.onnx",
                downloadUrl = "https://local.test/mask_decoder.onnx",
                expectedBytes = payloadB.size.toLong(),
                expectedSha256 = sha256Hex(payloadB)
            )
        )
        Sam2ModelManager.testArtifactsOverride = specs

        // 1) Outdated manifest version must wipe old models cleanly before fresh install
        val root = Sam2ModelManager.modelsRootDir(ctx).apply { mkdirs() }
        File(root, ".manifest_version").writeText("old_v0")
        val oldVerFile = File(root, "old_model_v0.onnx").apply { writeText("old") }
        Sam2ModelManager.cleanupOutdatedOrCorruptFiles(ctx)
        assertFalse("Outdated manifest directory must be wiped", oldVerFile.exists())

        // 2) Pre-seed interrupted .part download for payloadA (first 1024 bytes) + stray unreferenced file to test HTTP 206 Range resume & cleanup
        root.mkdirs()
        val staleFile = File(root, "stale_model.onnx").apply { writeText("old") }
        val partA = File(root, "sam2/vision_encoder.onnx.part").apply {
            parentFile?.mkdirs()
            writeBytes(payloadA.copyOfRange(0, 1024))
        }
        assertTrue(partA.exists())

        var transportCalls = 0
        var sawRangeHeaderAt1024 = false
        Sam2ModelManager.customTransport = object : Sam2ModelManager.HttpRangeTransport {
            override fun open(url: String, rangeStartBytes: Long): Sam2ModelManager.HttpRangeTransport.StreamResponse {
                transportCalls++
                return if (url.endsWith("vision_encoder.onnx")) {
                    if (rangeStartBytes == 1024L) {
                        sawRangeHeaderAt1024 = true
                        val tail = payloadA.copyOfRange(1024, payloadA.size)
                        Sam2ModelManager.HttpRangeTransport.StreamResponse(
                            responseCode = HttpURLConnection.HTTP_PARTIAL,
                            contentLength = tail.size.toLong(),
                            inputStream = ByteArrayInputStream(tail),
                            closeAction = {}
                        )
                    } else {
                        Sam2ModelManager.HttpRangeTransport.StreamResponse(
                            responseCode = HttpURLConnection.HTTP_OK,
                            contentLength = payloadA.size.toLong(),
                            inputStream = ByteArrayInputStream(payloadA),
                            closeAction = {}
                        )
                    }
                } else {
                    Sam2ModelManager.HttpRangeTransport.StreamResponse(
                        responseCode = HttpURLConnection.HTTP_OK,
                        contentLength = payloadB.size.toLong(),
                        inputStream = ByteArrayInputStream(payloadB),
                        closeAction = {}
                    )
                }
            }
        }

        val firstInstall = Sam2ModelManager.ensureModelsInstalled(ctx)
        assertTrue("Expected Ready state, got $firstInstall", firstInstall is Sam2ModelManager.InstallState.Ready)
        assertTrue("Must resume interrupted download via Range: bytes=1024-", sawRangeHeaderAt1024)
        assertFalse("Outdated stale file must be cleaned", staleFile.exists())
        assertTrue("Models must pass offline verification", Sam2ModelManager.areAllModelsVerified(ctx))

        // Second launch offline: disconnect network / set failing transport and verify ZERO downloads occur!
        transportCalls = 0
        Sam2ModelManager.customTransport = object : Sam2ModelManager.HttpRangeTransport {
            override fun open(url: String, rangeStartBytes: Long): Sam2ModelManager.HttpRangeTransport.StreamResponse {
                transportCalls++
                throw AssertionError("Network must NOT be called when verified offline models exist!")
            }
        }
        val secondInstall = Sam2ModelManager.ensureModelsInstalled(ctx)
        assertTrue(secondInstall is Sam2ModelManager.InstallState.Ready)
        assertEquals("Verified models must be reused without re-downloading", 0, transportCalls)
    }

    @Test
    fun `cutout engine fails cleanly without silent fallback when models missing or onnx operator unsupported`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val frame = createSubjectFrame()

        // 1) Missing models + no test factory -> strict Sam2ModelNotReadyException (never silent fallback)
        Sam2OnnxEngine.testBackendFactory = null
        OnDeviceObjectProposalHelper.testSessionFactory = null
        var threwMissing = false
        try {
            MediaPipeCutoutEngine.segmentFrameMask(ctx, frame, MediaPipeCutoutEngine.TARGET_OBJECT)
        } catch (e: Sam2ModelNotReadyException) {
            threwMissing = true
        }
        assertTrue("Missing SAM 3.1 models must throw Sam2ModelNotReadyException", threwMissing)

        // 2) Unsupported ONNX op inside memory_attention -> CutoutFrameBaker must abort & report exact graph + op
        val videoFile = createDummyVideoFile(ctx, "unsupported_op_vid.mp4")
        registerSyntheticCutoutVideo(videoFile, frameCount = 4)
        val brokenBackend = SyntheticSam2Backend().apply {
            injectUnsupportedOpInGraph = "memory_attention"
        }
        installSyntheticSam2Hooks(backend = brokenBackend)

        val res = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_op_fail",
            uri = Uri.fromFile(videoFile),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 0.4f,
            speedMultiplier = 1f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.5f,
            anchorY = 0.5f,
            feather = 6f,
            signature = "sig_op_fail",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertFalse("Unsupported ONNX operator must stop bake cleanly", res.success)
        assertTrue("Error must name unsupported op", res.errorMessage?.contains("Mod") == true)
        assertFalse("Failed bake must not create completion manifest", CutoutFrameBaker.hasBakedManifest(ctx, "clip_op_fail", "sig_op_fail"))
    }

    @Test
    fun `sam2 cutout engine segments foreground object generates yellow highlight and supports keep vs remove hole`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        installSyntheticSam2Hooks()
        val frame = createSubjectFrame()

        val maskRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 6f
        )

        val yellowHighlight = MediaPipeCutoutEngine.buildYellowHighlightBitmap(maskRes)
        val centerHighlightPixel = yellowHighlight.getPixel(frame.width / 2, frame.height / 2)
        val cornerHighlightPixel = yellowHighlight.getPixel(4, 4)

        assertTrue(
            "Yellow highlight overlay must color the center object golden yellow",
            Color.alpha(centerHighlightPixel) > 100 &&
                Color.red(centerHighlightPixel) > 200 &&
                Color.green(centerHighlightPixel) > 180
        )
        assertEquals("Corner background must not be highlighted yellow", 0, Color.alpha(cornerHighlightPixel))

        val keepBmp = MediaPipeCutoutEngine.applyMaskToBitmap(frame, maskRes, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        assertTrue("Keep Only Object keeps subject center opaque", Color.alpha(keepBmp.getPixel(frame.width / 2, frame.height / 2)) > 200)
        assertTrue("Keep Only Object clears background corner to transparent", Color.alpha(keepBmp.getPixel(4, 4)) < 40)

        val removeBmp = MediaPipeCutoutEngine.applyMaskToBitmap(frame, maskRes, MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT)
        assertTrue("Remove Object leaves transparent alpha hole at subject center", Color.alpha(removeBmp.getPixel(frame.width / 2, frame.height / 2)) < 40)
        assertTrue("Remove Object preserves background opaque around hole", Color.alpha(removeBmp.getPixel(4, 4)) > 200)
    }

    @Test
    fun `custom mode supports unlimited multi object positive negative points and pin removal without erasing prior objects`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val dualFrame = createDualObjectFrame()

            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val videoFile = createDummyVideoFile(ctx, "dual_custom_pts.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 4)
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "DualClip", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.selectCutoutTargetMode("Custom")

            // 1) Tap left crimson circle -> positive point Object 1
            state.addCustomCutoutPoint(0.25f, 0.50f, isPositive = true)
            // 2) Tap distant right cyan rectangle -> assigns Object 2 while preserving Object 1!
            state.addCustomCutoutPoint(0.75f, 0.50f, isPositive = true)
            assertEquals(2, state.aiCutoutCustomPoints.size)
            assertEquals(1, state.aiCutoutCustomPoints[0].objectId)
            assertEquals(2, state.aiCutoutCustomPoints[1].objectId)

            val multiMask = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = dualFrame,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                customPoints = state.aiCutoutCustomPoints,
                featherRadius = 0f
            )
            val leftAlpha = multiMask.alphaMask[(dualFrame.height * 0.50f).toInt() * dualFrame.width + (dualFrame.width * 0.25f).toInt()].toInt() and 0xFF
            val rightAlpha = multiMask.alphaMask[(dualFrame.height * 0.50f).toInt() * dualFrame.width + (dualFrame.width * 0.75f).toInt()].toInt() and 0xFF
            assertTrue("Object 1 must stay selected ($leftAlpha)", leftAlpha > 180)
            assertTrue("Object 2 must stay selected alongside Object 1 ($rightAlpha)", rightAlpha > 180)
            assertEquals(setOf(1, 2), multiMask.trackedObjectIds)

            // 3) Long-press near right object top -> negative (-) point excludes unwanted sub-region
            state.addCustomCutoutPoint(0.75f, 0.34f, isPositive = false, preferredObjectId = 2)
            assertEquals(3, state.aiCutoutCustomPoints.size)
            assertFalse(state.aiCutoutCustomPoints.last().isPositive)

            // 4) Tap existing pin for Object 1 removes only Object 1, leaving Object 2 intact
            val obj1PinId = state.aiCutoutCustomPoints.first().id
            state.removeCustomCutoutPoint(obj1PinId)
            assertFalse(state.aiCutoutCustomPoints.any { it.id == obj1PinId })
            assertTrue(state.aiCutoutCustomPoints.any { it.objectId == 2 && it.isPositive })

            val remainingMask = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = dualFrame,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                customPoints = state.aiCutoutCustomPoints,
                featherRadius = 0f
            )
            val remLeft = remainingMask.alphaMask[(dualFrame.height * 0.50f).toInt() * dualFrame.width + (dualFrame.width * 0.25f).toInt()].toInt() and 0xFF
            val remRightBottom = remainingMask.alphaMask[(dualFrame.height * 0.62f).toInt() * dualFrame.width + (dualFrame.width * 0.75f).toInt()].toInt() and 0xFF
            assertTrue("Removed Object 1 pin should no longer be selected ($remLeft)", remLeft < 60)
            assertTrue("Remaining Object 2 bottom must still be selected ($remRightBottom)", remRightBottom > 180)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `custom coordinate inverse mapping handles pan zoom rotation flip and crop accurately`() {
        val canvasW = 360f
        val canvasH = 640f
        val layerPxW = 300f
        val layerPxH = 500f
        val tx = 28f
        val ty = -42f
        val scale = 1.45f
        val rotDeg = 32f
        val flipH = true
        val flipV = false

        val srcX = 0.64f
        val srcY = 0.38f

        val screenOffset = mapCutoutNormalizedToCanvas(
            normX = srcX,
            normY = srcY,
            canvasW = canvasW,
            canvasH = canvasH,
            layerPxW = layerPxW,
            layerPxH = layerPxH,
            tx = tx,
            ty = ty,
            scale = scale,
            rotationDeg = rotDeg,
            flipH = flipH,
            flipV = flipV
        )

        val (recoveredX, recoveredY) = mapCutoutCanvasPointToNormalized(
            dropX = screenOffset.x,
            dropY = screenOffset.y,
            canvasW = canvasW,
            canvasH = canvasH,
            layerPxW = layerPxW,
            layerPxH = layerPxH,
            tx = tx,
            ty = ty,
            scale = scale,
            rotationDeg = rotDeg,
            flipH = flipH,
            flipV = flipV,
            cropLeftPct = 10f,
            cropTopPct = 10f,
            cropRightPct = 90f,
            cropBottomPct = 90f,
            isCircleCrop = false
        )

        assertTrue("Inverse X must match source X ($recoveredX vs $srcX)", abs(recoveredX - srcX) < 0.01f)
        assertTrue("Inverse Y must match source Y ($recoveredY vs $srcY)", abs(recoveredY - srcY) < 0.01f)
    }

    @Test
    fun `sequential video tracking updates memory attention pointer tpos preserves multi person ids and handles occlusion`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        val proposals = SyntheticProposalSession(
            personBoxesPerCall = listOf(
                listOf(
                    Sam2BoxPrompt(1, 0.15f, 0.25f, 0.42f, 0.75f),
                    Sam2BoxPrompt(2, 0.58f, 0.25f, 0.85f, 0.75f)
                ),
                listOf(
                    Sam2BoxPrompt(1, 0.17f, 0.25f, 0.44f, 0.75f),
                    Sam2BoxPrompt(2, 0.60f, 0.25f, 0.87f, 0.75f)
                )
            )
        )
        installSyntheticSam2Hooks(backend = backend, proposals = proposals)

        // Verify Body mode preserves persistent person IDs across moving frames
        MediaPipeCutoutEngine.openSession(ctx, MediaPipeCutoutEngine.TARGET_BODY).use { bodySession ->
            val f0 = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = createDualObjectFrame(),
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                existingSession = bodySession,
                frameIndex = 0
            )
            val f1 = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = createDualObjectFrame(),
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                existingSession = bodySession,
                frameIndex = 1
            )
            assertEquals(setOf(1, 2), f0.trackedObjectIds)
            assertEquals(setOf(1, 2), f1.trackedObjectIds)
            assertTrue("Memory attention must run on frame 1+", backend.attendMemoryCalls >= 1)
            assertTrue("Pointer temporal pos encoder must run on frame 1+", backend.pointerTposCalls >= 1)
        }

        // Verify 5-frame bake with occlusion on frame 2 and re-appearance on frames 3..4
        backend.encodeImageCalls = 0
        backend.attendMemoryCalls = 0
        backend.encodeMemoryCalls = 0
        backend.pointerTposCalls = 0
        val vidFile = createDummyVideoFile(ctx, "occlusion_track.mp4")
        registerSyntheticCutoutVideo(vidFile, width = 140, height = 140, fps = 10, frameCount = 5) { idx ->
            when (idx) {
                2 -> createDarkOccludedFrame(140, 140)
                else -> createSubjectFrame(140, 140, offsetXRatio = (idx - 1) * 0.04f)
            }
        }
        val bakeRes = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_occl",
            uri = Uri.fromFile(vidFile),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 0.5f,
            speedMultiplier = 1f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.5f,
            anchorY = 0.5f,
            feather = 6f,
            signature = "sig_occl",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue("Sequential bake with occlusion must succeed", bakeRes.success)
        assertEquals(5, bakeRes.bakedFrames)
        assertEquals(5, backend.encodeImageCalls)
        assertTrue("Memory attention must be invoked on propagated frames", backend.attendMemoryCalls >= 4)
        assertTrue("Pointer TPos must be invoked on propagated frames", backend.pointerTposCalls >= 4)
        assertTrue("Memory encoder must update memory bank across frames", backend.encodeMemoryCalls >= 4)
        assertTrue(CutoutFrameBaker.hasBakedManifest(ctx, "clip_occl", "sig_occl"))
    }

    @Test
    fun `cutout settings view shows object body custom keep remove and cancel cutout controls`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "cutout_ui_test.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "cutout_ui_test.mp4", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.activeToolSetting = "Cutout"

            composeTestRule.setContent {
                MyApplicationTheme {
                    CutoutSettingsView(state = state.buildStateHolder(), onClose = { state.cancelOrCloseCutoutDrawer() })
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("cutout_mode_object").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_mode_body").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_mode_custom").assertIsDisplayed()
            composeTestRule.onNodeWithText("Keep Only Object").assertIsDisplayed()
            composeTestRule.onNodeWithText("Remove Object").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_cancel_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_apply_button").assertIsDisplayed()

            composeTestRule.onNodeWithTag("cutout_mode_body").performClick()
            composeTestRule.waitForIdle()
            assertEquals("Body", state.aiCutoutTargetMode)

            composeTestRule.onNodeWithTag("cutout_mode_custom").performClick()
            composeTestRule.waitForIdle()
            assertEquals("Custom", state.aiCutoutTargetMode)

            composeTestRule.onNodeWithTag("cutout_action_remove").performClick()
            composeTestRule.waitForIdle()
            assertEquals("REMOVE_OBJECT", state.aiCutoutActionMode)

            composeTestRule.onNodeWithTag("cutout_action_keep").performClick()
            composeTestRule.waitForIdle()
            assertEquals("KEEP_OBJECT", state.aiCutoutActionMode)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `tapping cutout bakes video frames sequentially isolates per layer and persists custom points`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "cutout_bake_seq.mp4")
            registerSyntheticCutoutVideo(videoFile, width = 120, height = 120, fps = 10, frameCount = 5)
            val uri = Uri.fromFile(videoFile)

            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                projectId = "proj_cutout_bake"
            }
            val ov1 = TimelineClip(
                id = "ov_cutout_1",
                trackType = "overlay",
                name = "Overlay 1",
                uri = uri,
                mediaType = "Video",
                durationSecs = 0.5f
            )
            val ov2 = TimelineClip(
                id = "ov_cutout_2",
                trackType = "overlay",
                name = "Overlay 2",
                uri = uri,
                mediaType = "Video",
                durationSecs = 0.5f
            )
            state.addOverlayClip(ov1)
            state.addOverlayClip(ov2)
            state.selectClip("overlay", ov1.id)
            state.beginToolSession("Cutout")
            state.activeToolSetting = "Cutout"
            state.selectCutoutTargetMode("Custom")
            state.selectCutoutActionMode("REMOVE_OBJECT")
            state.addCustomCutoutPoint(0.45f, 0.50f, isPositive = true)
            state.addCustomCutoutPoint(0.20f, 0.20f, isPositive = false)

            composeTestRule.setContent {
                MyApplicationTheme {
                    CutoutSettingsView(state = state.buildStateHolder(), onClose = { state.cancelOrCloseCutoutDrawer() })
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("cutout_apply_button").performClick()
            awaitCutoutBakeIdle(state)

            val updatedOv1 = state.overlayClips.find { it.id == ov1.id }
            val untouchedOv2 = state.overlayClips.find { it.id == ov2.id }
            assertNotNull(updatedOv1)
            assertNotNull(untouchedOv2)

            assertTrue("Selected overlay 1 must have AI Cutout enabled", updatedOv1!!.aiCutoutEnabled)
            assertEquals("Custom", updatedOv1.aiCutoutTargetMode)
            assertEquals("REMOVE_OBJECT", updatedOv1.aiCutoutActionMode)
            assertEquals(2, updatedOv1.aiCutoutCustomPoints.size)
            assertFalse("Unselected overlay 2 must remain unaffected", untouchedOv2!!.aiCutoutEnabled)

            val sig = state.getCutoutSignatureForClip(updatedOv1, isSelected = true)
            assertTrue("Baked PNG manifest must exist after Cutout bake", CutoutFrameBaker.hasBakedManifest(ctx, ov1.id, sig))
            assertEquals(sig, state.completedCutoutSignatures[ov1.id])
            assertTrue("Total processed frames must be >= 5", state.cutoutProcessedFrames >= 5)

            // Verify ProjectPersistenceManager round-trip preserves aiCutoutCustomPoints
            assertTrue(ProjectPersistenceManager.saveProject(ctx, state))
            val reloaded = VideoEditorState(coroutineScope = scope, context = ctx)
            val loadRes = ProjectPersistenceManager.loadProject(ctx, state.projectId, reloaded)
            assertTrue(loadRes.loaded)
            val restoredOv1 = reloaded.overlayClips.find { it.id == ov1.id }
            assertNotNull(restoredOv1)
            assertEquals("Custom", restoredOv1!!.aiCutoutTargetMode)
            assertEquals("REMOVE_OBJECT", restoredOv1.aiCutoutActionMode)
            assertEquals(2, restoredOv1.aiCutoutCustomPoints.size)
            assertFalse(restoredOv1.aiCutoutCustomPoints[1].isPositive)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `minimized cutout bake displays canvas badge and timeline banner`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "cutout_banner_test.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 5)
            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "cutout_banner_test.mp4", "Video", 0.5f)
            state.selectClip("main", clip.id)

            state.isCutoutBaking = true
            state.isCutoutMinimizedInBackground = true
            state.cutoutProcessedFrames = 2
            state.cutoutTotalFrames = 5
            state.cutoutProgressPercent = 40f
            state.activeToolSetting = null

            composeTestRule.setContent {
                MyApplicationTheme {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.size(360.dp, 260.dp)) {
                            EditorCanvasView(
                                state = state,
                                mainExoPlayer = null,
                                overlayExoPlayer = null,
                                onSaveHistory = {},
                                onShowAddSheet = {}
                            )
                        }
                        EditorTimelineSequencer(
                            state = state,
                            onSaveHistory = {},
                            onPerformSplit = {},
                            onPerformDelete = {},
                            onPerformUndo = {},
                            onPerformRedo = {},
                            onLaunchMainMedia = {},
                            onLaunchOverlayMedia = {},
                            onLaunchAudioMedia = {},
                            onShowCanvasRatioDialog = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("canvas_bg_cutout_badge", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithText("Cutout 2/5", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("background_cutout_banner", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithText("BG Cutout 2/5 fr", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `multi toned object selection fills interior and object adjustment scales coverage monotonically`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        installSyntheticSam2Hooks(
            proposals = SyntheticProposalSession(carBox = Sam2BoxPrompt(1, 0.22f, 0.25f, 0.78f, 0.75f))
        )
        val w = 180
        val h = 180
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(215, 225, 235))
        canvas.drawRoundRect(
            w * 0.22f, h * 0.25f, w * 0.78f, h * 0.75f, 16f, 16f,
            Paint().apply { color = Color.rgb(220, 45, 35) }
        )
        canvas.drawRect(
            w * 0.36f, h * 0.36f, w * 0.64f, h * 0.52f,
            Paint().apply { color = Color.rgb(28, 34, 46) }
        )

        val smallMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 0f,
            objectAdjust = 10f
        )
        val mediumMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        val largeMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 0f,
            objectAdjust = 95f
        )

        val windshieldAlpha = mediumMask.alphaMask[((h * 0.44f).toInt() * w) + (w * 0.50f).toInt()].toInt() and 0xFF
        assertTrue("Whole object mode must fill dark interior windshield instead of leaving a hole", windshieldAlpha >= 200)
        assertTrue(
            "Object Adjustment 10% (${smallMask.coverageFraction}) should be smaller than 50% (${mediumMask.coverageFraction})",
            smallMask.coverageFraction < mediumMask.coverageFraction
        )
        assertTrue(
            "Object Adjustment 95% (${largeMask.coverageFraction}) should be >= 50% (${mediumMask.coverageFraction})",
            largeMask.coverageFraction >= mediumMask.coverageFraction
        )
    }

    @Test
    fun `object adjustment and feather sliders move live before cutout apply and close X keeps bake running`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "cutout_slider_close_test.mp4")
            registerSyntheticCutoutVideo(videoFile, width = 120, height = 120, fps = 10, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                projectId = "proj_cutout_slider"
            }
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "cutout_slider_close_test.mp4", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.beginToolSession("Cutout")
            state.activeToolSetting = "Cutout"

            composeTestRule.setContent {
                MyApplicationTheme {
                    CutoutSettingsView(
                        state = state.buildStateHolder(),
                        onClose = {
                            if (state.isCutoutBaking) {
                                state.minimizeCutoutInBackground()
                            } else {
                                state.cancelOrCloseCutoutDrawer()
                            }
                        }
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("cutout_object_adjust_slider").assertIsDisplayed()
            state.setActiveLayerAiCutoutObjectAdjust(82f)
            state.setActiveLayerAiCutoutFeather(18f)
            composeTestRule.waitForIdle()

            assertEquals(82f, state.aiCutoutObjectAdjust, 0.1f)
            assertEquals(18f, state.aiCutoutFeather, 0.1f)
            assertEquals(82f, state.mainClips.first().aiCutoutObjectAdjust, 0.1f)
            assertEquals(18f, state.mainClips.first().aiCutoutFeather, 0.1f)

            composeTestRule.onNodeWithTag("cutout_object_adjust_slider").performClick()
            composeTestRule.waitForIdle()
            assertTrue("Center tap on Object Adjustment slider should snap near 50%", state.aiCutoutObjectAdjust in 35f..65f)

            state.isCutoutBaking = true
            state.cutoutProcessedFrames = 1
            state.cutoutTotalFrames = 4
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("cutout_close_button").performClick()
            composeTestRule.waitForIdle()

            assertTrue("Closing with X during bake must keep Cutout running", state.isCutoutBaking)
            assertTrue("Closing with X during bake must minimize to background", state.isCutoutMinimizedInBackground)
            assertEquals(null, state.activeToolSetting)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `webm alpha command builder uses vp9 yuva420p and libopus and alpha verification detects missing alpha`() {
        val cmdWithAudio = Media3VideoExporter.buildWebmAlphaFfmpegCommand(
            pngPattern = "/tmp/frame_%06d.png",
            audioSourcePath = "/tmp/audio.mp4",
            fps = 30,
            outWebmPath = "/tmp/out.webm"
        )
        assertTrue(cmdWithAudio.contains("-c:v libvpx-vp9"))
        assertTrue(cmdWithAudio.contains("-pix_fmt yuva420p"))
        assertTrue(cmdWithAudio.contains("-auto-alt-ref 0"))
        assertTrue(cmdWithAudio.contains("-c:a libopus"))

        val verifyCmd = Media3VideoExporter.buildWebmAlphaVerifyCommand("/tmp/out.webm", "/tmp/verify.png", 0.2f)
        assertTrue(verifyCmd.contains("-c:v libvpx-vp9"))
        assertTrue(verifyCmd.contains("-pix_fmt rgba"))

        // True transparent hole PNG passes verification
        val alphaBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        Canvas(alphaBmp).apply {
            drawColor(Color.RED)
            drawRect(8f, 8f, 24f, 24f, Paint().apply {
                color = Color.TRANSPARENT
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            })
        }
        val passRes = Media3VideoExporter.verifyDecodedAlphaPng(alphaBmp, requireTransparency = true)
        assertTrue("PNG with transparent cutout hole must pass alpha verification", passRes.passed)
        assertTrue(passRes.transparentPixels > 0)

        // Opaque PNG with missing alpha must FAIL verification
        val opaqueBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
        }
        val failRes = Media3VideoExporter.verifyDecodedAlphaPng(opaqueBmp, requireTransparency = true)
        assertFalse("Opaque decoded frame with 0 transparent pixels must fail alpha verification", failRes.passed)
    }

    @Test
    fun `main video trimmed from back to half second and split keeps active clip playable without black gap`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "short_split_main.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 10)
            val uri = Uri.fromFile(videoFile)

            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val mainClip = state.importMainMedia(uri, "MainClip", "Video", 5.0f)
            state.selectClip("main", mainClip.id)

            state.currentTimeSecs = 2.0f
            state.applyTrim(0.0f, 0.5f)

            assertTrue("Playhead must stay clamped within trimmed 0.5s clip", state.currentTimeSecs <= 0.52f)
            val trimmedActive = state.getActiveMainClip()
            assertNotNull("Active main clip after back trim to 0.5s must not be null", trimmedActive)
            assertEquals(0.5f, trimmedActive!!.durationSecs, 0.02f)

            state.currentTimeSecs = 0.06f
            state.performSplit()

            assertEquals(2, state.mainClips.size)
            val part1 = state.mainClips[0]
            val part2 = state.mainClips[1]
            assertTrue("part1 + part2 must not overlap", part1.startSecs + part1.durationSecs <= part2.startSecs + 0.001f)
            assertEquals(part1.startSecs + part1.durationSecs, part2.startSecs, 0.002f)
            assertEquals(part1.sourceOffsetSecs + part1.durationSecs, part2.sourceOffsetSecs, 0.002f)
            assertNotNull("Active main clip after splitting 0.5s clip must remain playable", state.getActiveMainClip())

            state.deleteClipById(part2.id)
            assertEquals(1, state.mainClips.size)
            assertNotNull("Remaining short main clip must remain active on canvas", state.getActiveMainClip())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deleting car video adding new video opening cutout and pressing back never restores deleted car video`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val carFile = createDummyVideoFile(ctx, "car_video.mp4")
            val newFile = createDummyVideoFile(ctx, "replacement_video.mp4")
            registerSyntheticCutoutVideo(carFile, frameCount = 4)
            registerSyntheticCutoutVideo(newFile, frameCount = 4)
            val carUri = Uri.fromFile(carFile)
            val newUri = Uri.fromFile(newFile)

            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val carClip = state.importMainMedia(carUri, "CarVideo", "Video", 2.0f)
            state.selectClip("main", carClip.id)

            state.beginToolSession("Cutout")
            state.activeToolSetting = "Cutout"
            state.setActiveLayerAiCutoutObjectAdjust(75f)
            state.cancelOrCloseCutoutDrawer()

            state.beginToolSession("Cutout")
            state.activeToolSetting = "Cutout"
            state.activeToolSetting = null
            assertTrue(state.deleteClipById(carClip.id))
            assertTrue(state.mainClips.isEmpty())

            val newClip = state.importMainMedia(newUri, "NewVideo", "Video", 3.0f)
            state.selectClip("main", newClip.id)
            state.beginToolSession("Cutout")
            state.activeToolSetting = "Cutout"
            state.setActiveLayerAiCutoutObjectAdjust(80f)

            state.cancelOrCloseCutoutDrawer()

            assertEquals("Only the newly added video must remain on timeline", 1, state.mainClips.size)
            assertEquals(newClip.id, state.mainClips.first().id)
            assertEquals(newUri, state.mainClips.first().uri)
            assertEquals(newUri, state.mainMediaUri)
            assertFalse("Deleted car clip ID must stay deleted", state.mainClips.any { it.id == carClip.id })
            assertEquals(null, state.activeToolSetting)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `preview segmentFrameMask caches vision features and decoded logits across slider adjustments and pin moves`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        installSyntheticSam2Hooks(backend = backend)
        val frame = createSubjectFrame()

        val p1 = listOf(CutoutPromptPoint(id = "p1", objectId = 1, normX = 0.50f, normY = 0.50f, isPositive = true))
        val m1 = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
            anchorX = 0.50f,
            anchorY = 0.50f,
            featherRadius = 8f,
            objectAdjust = 50f,
            customPoints = p1
        )
        assertEquals(1, backend.encodeImageCalls)
        assertEquals(1, backend.decodeMaskCalls)

        val m2 = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
            anchorX = 0.50f,
            anchorY = 0.50f,
            featherRadius = 18f,
            objectAdjust = 85f,
            customPoints = p1
        )
        assertEquals("Slider ticks must reuse cached vision features", 1, backend.encodeImageCalls)
        assertEquals("Slider ticks must reuse cached decoded logits", 1, backend.decodeMaskCalls)
        assertTrue(
            "Higher Object Adjustment must increase or maintain coverage",
            m2.coverageFraction >= m1.coverageFraction
        )

        val p2 = listOf(CutoutPromptPoint(id = "p1", objectId = 1, normX = 0.48f, normY = 0.48f, isPositive = true))
        MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
            anchorX = 0.48f,
            anchorY = 0.48f,
            featherRadius = 8f,
            objectAdjust = 50f,
            customPoints = p2
        )
        assertEquals("Point refinement on same preview frame must reuse cached vision features", 1, backend.encodeImageCalls)
        assertEquals("Point refinement must re-decode mask logits", 2, backend.decodeMaskCalls)
    }

    @Test
    fun `object proposal helper rejects oversized low confidence tv screen box and preserves real car box`() {
        val falseTvGroups = OnDeviceObjectProposalHelper.buildObjectProposalGroups(
            rawBoxes = listOf(
                OnDeviceObjectProposalHelper.DetectedBox(
                    label = "tv",
                    score = 0.373f,
                    minX = 0.0f,
                    minY = 0.278f,
                    maxX = 1.0f,
                    maxY = 1.0f
                )
            ),
            anchorX = 0.53f,
            anchorY = 0.42f
        )
        assertEquals(1, falseTvGroups.size)
        assertEquals(null, falseTvGroups.first().box)
        assertEquals(0.53f, falseTvGroups.first().points.first().normX, 0.001f)
        assertEquals(0.42f, falseTvGroups.first().points.first().normY, 0.001f)

        val realCarGroups = OnDeviceObjectProposalHelper.buildObjectProposalGroups(
            rawBoxes = listOf(
                OnDeviceObjectProposalHelper.DetectedBox(
                    label = "car",
                    score = 0.88f,
                    minX = 0.20f,
                    minY = 0.25f,
                    maxX = 0.80f,
                    maxY = 0.78f
                )
            ),
            anchorX = 0.50f,
            anchorY = 0.50f
        )
        assertNotNull("Valid car detection box must be preserved", realCarGroups.first().box)
        assertEquals(0.50f, realCarGroups.first().points.first().normX, 0.001f)
    }

    @Test
    fun `body proposal helper avoids destructive center background negative point and adds aimed missed person`() {
        val mw = 64
        val mh = 64
        val maskBytes = ByteArray(mw * mh)
        for (y in 0 until mh) {
            for (x in 0 until mw) {
                val cls = if (x in 16..48 && y in 10..58) {
                    if (y < 28) 3 else 4
                } else {
                    0
                }
                maskBytes[y * mw + x] = cls.toByte()
            }
        }
        val cues = OnDeviceObjectProposalHelper.extractBodyCuesFromMask(maskBytes, mw, mh)
        assertTrue("Body cues must include positive face/clothes centroids", cues.fgPoints.isNotEmpty())
        assertTrue(
            "Background cues must never land inside center subject region",
            cues.bgPoints.none { (x, y) -> x in 0.22f..0.78f && y in 0.14f..0.92f }
        )

        val (groups, _) = OnDeviceObjectProposalHelper.buildBodyProposalGroups(
            personBoxes = listOf(
                OnDeviceObjectProposalHelper.DetectedBox("person", 0.76f, 0.05f, 0.20f, 0.40f, 0.90f)
            ),
            segCues = cues,
            anchorX = 0.78f,
            anchorY = 0.45f
        )
        assertEquals("Missed aimed person on right must be added alongside detected left person", 2, groups.size)
        assertTrue(
            "Aimed group must contain positive prompt at (0.78, 0.45)",
            groups.any { g ->
                g.points.any { it.isPositive && abs(it.normX - 0.78f) < 0.01f && abs(it.normY - 0.45f) < 0.01f }
            }
        )
    }

    @Test
    fun `moving custom cutout pin updates both active point and reticle anchor`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "move_custom_pin.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "MovePinClip", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.selectCutoutTargetMode("Custom")

            state.addCustomCutoutPoint(0.25f, 0.30f, isPositive = true)
            state.addCustomCutoutPoint(0.70f, 0.65f, isPositive = true)
            val pin1Id = state.aiCutoutCustomPoints.first().id
            val pin2Id = state.aiCutoutCustomPoints.last().id

            state.moveCustomCutoutPoint(pin1Id, 0.61f, 0.44f, detect = false)

            val movedPin1 = state.aiCutoutCustomPoints.first { it.id == pin1Id }
            val untouchedPin2 = state.aiCutoutCustomPoints.first { it.id == pin2Id }
            assertEquals(0.61f, movedPin1.normX, 0.001f)
            assertEquals(0.44f, movedPin1.normY, 0.001f)
            assertEquals(0.70f, untouchedPin2.normX, 0.001f)
            assertEquals(0.65f, untouchedPin2.normY, 0.001f)
            assertEquals(0.61f, state.aiCutoutAnchorX, 0.001f)
            assertEquals(0.44f, state.aiCutoutAnchorY, 0.001f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `custom mode hides aiming reticle while body mode displays it and close taps get distinct object ids`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "custom_no_reticle.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                canvasViewportWidth = 360f
                canvasViewportHeight = 640f
            }
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "NoReticleClip", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.activeToolSetting = "Cutout"
            state.selectCutoutTargetMode("Custom")

            // Close positive taps (< 0.14 apart) must still create separate independent objectIds
            state.addCustomCutoutPoint(0.40f, 0.50f, isPositive = true)
            state.addCustomCutoutPoint(0.48f, 0.50f, isPositive = true)
            assertEquals(2, state.aiCutoutCustomPoints.size)
            assertEquals(1, state.aiCutoutCustomPoints[0].objectId)
            assertEquals(2, state.aiCutoutCustomPoints[1].objectId)

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        EditorCanvasView(
                            state = state,
                            mainExoPlayer = null,
                            overlayExoPlayer = null,
                            onSaveHistory = {},
                            onShowAddSheet = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Custom mode must NOT render aiming reticle, while pins must appear
            composeTestRule.onNodeWithTag("cutout_aim_reticle", useUnmergedTree = true).assertDoesNotExist()
            composeTestRule.onNodeWithTag("cutout_pin_${state.aiCutoutCustomPoints[0].id}", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_pin_${state.aiCutoutCustomPoints[1].id}", useUnmergedTree = true).assertIsDisplayed()

            // Switching to Body mode restores the Body aiming reticle
            state.selectCutoutTargetMode("Body")
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("cutout_aim_reticle", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `custom mode with zero points produces empty zero-coverage mask without center fallback`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        installSyntheticSam2Hooks(backend = backend)
        val frame = createSubjectFrame()

        val emptyRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
            anchorX = 0.5f,
            anchorY = 0.5f,
            customPoints = emptyList()
        )
        assertEquals(0f, emptyRes.coverageFraction, 0.0001f)
        assertTrue(emptyRes.trackedObjectIds.isEmpty())
        assertEquals("Empty Custom mode must not run SAM2 vision/mask inference", 0, backend.encodeImageCalls)
        assertEquals("Empty Custom mode must not decode center point", 0, backend.decodeMaskCalls)
    }

    @Test
    fun `edge-guided boundary refinement preserves crisp edges when feather is zero and bake populates benchmark stats`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        installSyntheticSam2Hooks(backend = backend)
        val frame = createSubjectFrame(width = 180, height = 180)

        val sharpMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frame,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        val centerA = sharpMask.alphaMask[(frame.height / 2) * frame.width + (frame.width / 2)].toInt() and 0xFF
        val bgCornerA = sharpMask.alphaMask[4 * frame.width + 4].toInt() and 0xFF
        assertTrue("Foreground interior must remain solidly opaque ($centerA)", centerA >= 240)
        assertTrue("Background corner must remain cleanly transparent ($bgCornerA)", bgCornerA <= 15)

        val vidFile = createDummyVideoFile(ctx, "bench_stats.mp4")
        registerSyntheticCutoutVideo(vidFile, width = 120, height = 120, fps = 10, frameCount = 4)
        val bakeRes = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_bench",
            uri = Uri.fromFile(vidFile),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 0.4f,
            speedMultiplier = 1f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.5f,
            anchorY = 0.5f,
            feather = 0f,
            signature = "sig_bench",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue(bakeRes.success)
        val stats = bakeRes.benchmarkStats
        assertNotNull("BakeResult must report per-stage CutoutBenchmarkStats", stats)
        assertEquals(4, stats!!.bakedFrames)
        assertTrue("Average frame ms must be > 0", stats.avgFrameMs > 0f)
        assertTrue("Median frame ms must be > 0", stats.medianFrameMs > 0f)
        assertTrue("Worst frame ms must be >= median", stats.worstFrameMs >= stats.medianFrameMs)
        assertTrue("Projected 240-frame time must be > 0", stats.projected240FramesSec > 0f)
        assertTrue(stats.acceleratorStatus.isNotBlank())
        assertTrue(stats.frameDecoderMode.isNotBlank())
    }

    @Test
    fun `preview and video bake reuse a single shared session without duplicate backend instantiation`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        val proposals = SyntheticProposalSession()
        var backendFactoryCalls = 0
        var proposalFactoryCalls = 0
        Sam2OnnxEngine.testBackendFactory = {
            backendFactoryCalls++
            backend
        }
        OnDeviceObjectProposalHelper.testSessionFactory = {
            proposalFactoryCalls++
            proposals
        }

        val previewFrame = createSubjectFrame(width = 320, height = 320)
        val previewMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = previewFrame,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT
        )
        assertTrue(previewMask.coverageFraction > 0.01f)
        assertEquals("Preview should open exactly 1 backend session", 1, backendFactoryCalls)
        assertEquals("Preview should open exactly 1 proposal session", 1, proposalFactoryCalls)

        val vidFile = createDummyVideoFile(ctx, "shared_session_bake.mp4")
        registerSyntheticCutoutVideo(vidFile, width = 160, height = 160, fps = 10, frameCount = 4)
        val bakeRes = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_shared_sess",
            uri = Uri.fromFile(vidFile),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 0.4f,
            speedMultiplier = 1f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.5f,
            anchorY = 0.5f,
            feather = 6f,
            signature = "sig_shared_sess",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue(bakeRes.success)
        assertEquals("Bake must reuse detached preview session without creating a second backend", 1, backendFactoryCalls)
        assertEquals("Bake must reuse detached preview proposal session without duplication", 1, proposalFactoryCalls)
    }

    @Test
    fun `detectCutoutPreviewMask deduplicates rapid calls caps preview at 512px and discardToolSession frees session`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val backend = SyntheticSam2Backend()
            val proposals = SyntheticProposalSession()
            var backendFactoryCalls = 0
            Sam2OnnxEngine.testBackendFactory = {
                backendFactoryCalls++
                backend
            }
            OnDeviceObjectProposalHelper.testSessionFactory = { proposals }

            val vidFile = createDummyVideoFile(ctx, "dedup_preview_512.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 1280, height = 720, fps = 10, frameCount = 3)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(vidFile), "HdClip", "Video", 0.3f)
            state.selectClip("main", clip.id)

            // beginToolSession("Cutout") triggers detectCutoutPreviewMask(); immediate duplicate call must be skipped
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            state.detectCutoutPreviewMask()

            val deadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val job = state.cutoutDetectJob
                if (!state.isCutoutPreviewDetecting && (job == null || job.isCompleted)) break
                Thread.sleep(20L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val highlight = state.cutoutPreviewMaskBitmap
            assertNotNull("Yellow preview highlight must be generated", highlight)
            assertTrue(
                "Preview mask width/height must be capped at <= 512px (was ${highlight!!.width}x${highlight.height})",
                max(highlight.width, highlight.height) <= 512
            )
            assertEquals("Duplicate preview triggers must run encodeImage only once", 1, backend.encodeImageCalls)
            assertEquals(1, backendFactoryCalls)

            // Discarding tool session must release preview session so a later open creates a fresh one
            state.discardToolSession()
            MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = createSubjectFrame(200, 200),
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT
            )
            assertEquals("Session must have been released on discardToolSession", 2, backendFactoryCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 1 cutout button executes real photo cutout for KEEP_OBJECT and REMOVE_OBJECT with verified RGBA alpha`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val photoFile = createDummyPhotoFile(ctx, "photo_cutout_s1.png", createSubjectFrame(200, 200))
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(photoFile), "MotoPhoto", "Photo", 10f)
            // Even if selection wandered to a non-visual track, opening Cutout must auto-bind the active visual layer
            state.selectedTrackType = "text"
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")

            val holder = com.example.ui.screens.EditorStateHolder(state)
            composeTestRule.setContent {
                MyApplicationTheme {
                    CutoutSettingsView(state = holder, onClose = { state.cancelOrCloseCutoutDrawer() })
                }
            }
            composeTestRule.waitForIdle()
            awaitCutoutDetectIdle(state, waitForCompose = true)

            composeTestRule.onNodeWithTag("cutout_apply_button", useUnmergedTree = true).performClick()
            awaitCutoutBakeIdle(state, waitForCompose = true)

            val updatedClip = state.mainClips.first { it.id == clip.id }
            assertTrue(
                "Clip aiCutoutEnabled must be true after Cutout button execution (err=${state.cutoutBakeErrorMessage})",
                updatedClip.aiCutoutEnabled
            )
            val keepSig = state.completedCutoutSignatures[clip.id]
            assertNotNull("Photo Cutout signature must be recorded", keepSig)
            assertTrue("Baked photo PNG + manifest must exist", CutoutFrameBaker.hasBakedManifest(ctx, clip.id, keepSig!!))

            val keepBmp = CutoutFrameBaker.loadBakedPhotoCutout(ctx, clip.id, keepSig)
            assertNotNull("Baked KEEP_OBJECT photo must decode as bitmap", keepBmp)
            assertEquals(Bitmap.Config.ARGB_8888, keepBmp!!.config)
            val cornerA = Color.alpha(keepBmp.getPixel(4, 4))
            val centerA = Color.alpha(keepBmp.getPixel(keepBmp.width / 2, keepBmp.height / 2))
            assertEquals("KEEP_OBJECT background corner must be alpha=0", 0, cornerA)
            assertEquals("KEEP_OBJECT subject interior must be alpha=255", 255, centerA)

            // Reopen and execute REMOVE_OBJECT
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state, waitForCompose = true)
            composeTestRule.onNodeWithTag("cutout_action_remove", useUnmergedTree = true).performClick()
            composeTestRule.onNodeWithTag("cutout_apply_button", useUnmergedTree = true).performClick()
            awaitCutoutBakeIdle(state, waitForCompose = true)

            val remSig = state.completedCutoutSignatures[clip.id]
            assertNotNull(remSig)
            val remBmp = CutoutFrameBaker.loadBakedPhotoCutout(ctx, clip.id, remSig!!)
            assertNotNull(remBmp)
            val remCornerA = Color.alpha(remBmp!!.getPixel(4, 4))
            val remCenterA = Color.alpha(remBmp.getPixel(remBmp.width / 2, remBmp.height / 2))
            assertTrue("REMOVE_OBJECT background corner must stay opaque (was $remCornerA)", remCornerA >= 245)
            assertTrue("REMOVE_OBJECT selected object must become transparent alpha=0 (was $remCenterA)", remCenterA <= 10)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 2 open cutout cancel reopen and apply produces valid video cutout with single live session`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val vidFile = createDummyVideoFile(ctx, "cancel_reopen_s2.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 160, height = 160, fps = 10, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(vidFile), "VidS2", "Video", 0.4f)
            state.selectClip("main", clip.id)

            // Open -> Detect -> Cancel
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            state.cancelOrCloseCutoutDrawer()
            assertEquals(null, state.activeToolSetting)
            assertFalse(state.isCutoutBaking)

            // Reopen -> Detect -> Apply Cutout
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            assertNotNull("Reopening Cutout must restore yellow highlight preview", state.cutoutPreviewMaskBitmap)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val sig = state.completedCutoutSignatures[clip.id]
            assertNotNull("Video Cutout after cancel+reopen must finish cleanly", sig)
            assertTrue(CutoutFrameBaker.hasBakedManifest(ctx, clip.id, sig!!))
            val frame0 = runBlocking {
                CutoutFrameBaker.loadBakedFrame(ctx, clip.id, sig, 0f, 0f, 10f)
            }
            assertNotNull(frame0)
            assertTrue("Background corner alpha must be transparent", Color.alpha(frame0!!.getPixel(4, 4)) <= 10)
            assertTrue("Foreground alpha must be opaque", Color.alpha(frame0.getPixel(frame0.width / 2, frame0.height / 2)) >= 245)
            assertTrue("Live native sessions must never exceed 1 (was ${MediaPipeCutoutEngine.liveSessionCount})", MediaPipeCutoutEngine.liveSessionCount <= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 3 generate result leave screen and reopen preserves baked output without crash`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val vidFile = createDummyVideoFile(ctx, "leave_reopen_s3.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 160, height = 160, fps = 10, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(vidFile), "VidS3", "Video", 0.4f)
            state.selectClip("main", clip.id)

            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val sig = state.completedCutoutSignatures[clip.id]
            assertNotNull(sig)
            assertEquals(null, state.activeToolSetting)

            // Simulate leaving screen / background trim without crashing warm lifecycle
            MediaPipeCutoutEngine.releaseFeatureCachesKeepSession()

            // Reopen Cutout on same clip
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            assertTrue(CutoutFrameBaker.hasBakedManifest(ctx, clip.id, sig!!))
            assertTrue("Live sessions must remain <= 1", MediaPipeCutoutEngine.liveSessionCount <= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 4 repeated open cancel reopen 6 cycles remains crash free with single live session`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val photoFile = createDummyPhotoFile(ctx, "repeat_6x_s4.png", createSubjectFrame(180, 180))
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(photoFile), "PhotoS4", "Photo", 10f)
            state.selectClip("main", clip.id)

            repeat(6) { cycle ->
                state.activeToolSetting = "Cutout"
                state.beginToolSession("Cutout")
                if (cycle % 2 == 0) {
                    // Cancel mid-flight before detection completes
                    Thread.sleep(5L)
                } else {
                    awaitCutoutDetectIdle(state)
                }
                assertTrue(
                    "Live sessions during cycle $cycle must be <= 1 (was ${MediaPipeCutoutEngine.liveSessionCount})",
                    MediaPipeCutoutEngine.liveSessionCount <= 1
                )
                state.cancelOrCloseCutoutDrawer()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            // Final cycle executes real Cutout cleanly
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val sig = state.completedCutoutSignatures[clip.id]
            assertNotNull("Cutout must still succeed cleanly after 6 rapid open/cancel cycles", sig)
            assertTrue(state.mainClips.first { it.id == clip.id }.aiCutoutEnabled)
            assertTrue("Live sessions after 6 cycles + apply must be <= 1", MediaPipeCutoutEngine.liveSessionCount <= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 5 switching between Object Body and Custom modes applies multi-point negative refinement cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val dualBmp = createDualObjectFrame(200, 200)
            val photoFile = createDummyPhotoFile(ctx, "mode_switch_s5.png", dualBmp)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(photoFile), "DualPhoto", "Photo", 10f)
            state.selectClip("main", clip.id)

            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)

            // Object -> Body -> Custom
            state.selectCutoutTargetMode("Object")
            awaitCutoutDetectIdle(state)
            state.selectCutoutTargetMode("Body")
            awaitCutoutDetectIdle(state)
            state.selectCutoutTargetMode("Custom")
            awaitCutoutDetectIdle(state)

            // Tap red left circle (+), then exclude cyan right box (-)
            state.addCustomCutoutPoint(0.25f, 0.50f, isPositive = true)
            awaitCutoutDetectIdle(state)
            assertNotNull("Custom positive tap must produce highlight", state.cutoutPreviewMaskBitmap)
            state.addCustomCutoutPoint(0.75f, 0.50f, isPositive = false)
            awaitCutoutDetectIdle(state)

            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val sig = state.completedCutoutSignatures[clip.id]
            assertNotNull(sig)
            val cutBmp = CutoutFrameBaker.loadBakedPhotoCutout(ctx, clip.id, sig!!)
            assertNotNull(cutBmp)
            val posA = Color.alpha(cutBmp!!.getPixel((cutBmp.width * 0.25f).toInt(), (cutBmp.height * 0.50f).toInt()))
            val negA = Color.alpha(cutBmp.getPixel((cutBmp.width * 0.75f).toInt(), (cutBmp.height * 0.50f).toInt()))
            assertTrue("Positive Custom point region must remain opaque ($posA)", posA >= 245)
            assertTrue("Negative Custom point region must be excluded/transparent ($negA)", negA <= 10)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 6 switching source media mid-cutout cancels active job and processes new clip cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val delegate = SyntheticSam2Backend()
            val slowBackend = object : Sam2Backend by delegate {
                override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
                    Thread.sleep(35L)
                    return delegate.encodeImage(bitmap)
                }
            }
            Sam2OnnxEngine.testBackendFactory = { slowBackend }
            OnDeviceObjectProposalHelper.testSessionFactory = { SyntheticProposalSession() }
            val vidFile = createDummyVideoFile(ctx, "mid_switch_vid_s6.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 160, height = 160, fps = 10, frameCount = 6)
            val newPhoto = createDummyPhotoFile(ctx, "mid_switch_photo_s6.png", createSubjectFrame(180, 180))

            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val vidClip = state.importMainMedia(Uri.fromFile(vidFile), "VidS6", "Video", 0.6f)
            state.selectClip("main", vidClip.id)
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            state.applyCutoutAndBake()
            assertTrue("Video bake must be active before media switch", state.isCutoutBaking)

            // Replace main media mid-bake
            val replacement = state.importMainMedia(
                uri = Uri.fromFile(newPhoto),
                name = "NewPhotoS6",
                mediaType = "Photo",
                durationSecs = 10f,
                replaceClipId = vidClip.id
            )
            assertFalse("Media change must cancel active bake flag immediately", state.isCutoutBaking)
            assertFalse("Replacement clip must start cleanly without stale cutout enabled", replacement.aiCutoutEnabled)

            // Run Cutout cleanly on the new replacement clip
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val newSig = state.completedCutoutSignatures[replacement.id]
            assertNotNull("Cutout must complete cleanly on replacement media", newSig)
            val outBmp = CutoutFrameBaker.loadBakedPhotoCutout(ctx, replacement.id, newSig!!)
            assertNotNull(outBmp)
            assertTrue(Color.alpha(outBmp!!.getPixel(4, 4)) <= 10)
            assertTrue(Color.alpha(outBmp.getPixel(outBmp.width / 2, outBmp.height / 2)) >= 245)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scenario 7 failed video cutout rolls back active flag and transparent cutout displays checkerboard`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val backend = SyntheticSam2Backend().apply {
                injectUnsupportedOpInGraph = "vision_encoder"
            }
            installSyntheticSam2Hooks(backend = backend)
            val vidFile = createDummyVideoFile(ctx, "fail_rollback_s7.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 160, height = 160, fps = 10, frameCount = 3)
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(vidFile), "VidFailS7", "Video", 0.3f)
            state.selectClip("main", clip.id)

            state.activeToolSetting = "Cutout"
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            assertFalse("Failed first Cutout must roll back clip.aiCutoutEnabled to false", state.mainClips.first { it.id == clip.id }.aiCutoutEnabled)
            assertFalse("Failed first Cutout must roll back state.aiCutoutEnabled to false", state.aiCutoutEnabled)
            assertNotNull("Failure banner must explain why bake failed", state.cutoutBakeErrorMessage)

            // Now enable Cutout on Photo cleanly and verify transparency checkerboard shows on canvas
            backend.injectUnsupportedOpInGraph = null
            val photoFile = createDummyPhotoFile(ctx, "grid_s7.png", createSubjectFrame(180, 180))
            val photoClip = state.importMainMedia(Uri.fromFile(photoFile), "PhotoGrid", "Photo", 10f, replaceClipId = clip.id)
            state.selectClip("main", photoClip.id)
            state.activeToolSetting = "Cutout"
            state.beginToolSession("Cutout")
            awaitCutoutDetectIdle(state)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)
            assertTrue(
                "Photo cutout must succeed before checking checkerboard (err=${state.cutoutBakeErrorMessage})",
                state.mainClips.first { it.id == photoClip.id }.aiCutoutEnabled
            )

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        EditorCanvasView(
                            state = state,
                            mainExoPlayer = null,
                            overlayExoPlayer = null,
                            onSaveHistory = {},
                            onShowAddSheet = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("cutout_transparency_checkerboard", useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `efficienttam ti 512 manifest contains all 5 onnx graphs and binary npy parser decodes float32 tensors`() {
        assertEquals("efficienttam_ti_512_fp32_v9", Sam2ModelManager.MANIFEST_VERSION)
        val ids = Sam2ModelManager.REQUIRED_ARTIFACTS.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf(
            "vision_encoder",
            "prompt_encoder",
            "mask_decoder",
            "memory_encoder",
            "memory_attention",
            "maskmem_tpos_enc",
            "no_obj_ptr",
            "efficientdet_lite0"
        )))
        assertFalse("selfie_multiclass must be removed from bundled manifest", ids.contains("selfie_multiclass"))
        val visionSpec = Sam2ModelManager.REQUIRED_ARTIFACTS.first { it.id == "vision_encoder" }
        assertTrue(visionSpec.downloadUrl.contains("efficienttam-ti-512"))
        assertTrue(visionSpec.expectedBytes in 20_000_000L..30_000_000L)

        // Verify AndroidOrtSam2Backend.parseFloatNpy parses standard NumPy v1.0 little-endian float32 payloads
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val npyFile = File(ctx.cacheDir, "test_vec.npy").also { tempFiles.add(it) }
        val headerText = "{'descr': '<f4', 'fortran_order': False, 'shape': (4,), }            "
        val hdrPadLen = ((10 + headerText.length + 1 + 63) / 64) * 64 - 10
        val paddedHeader = headerText.padEnd(hdrPadLen - 1, ' ') + "\n"
        val baos = java.io.ByteArrayOutputStream()
        baos.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(), 1, 0))
        baos.write(hdrPadLen and 0xFF)
        baos.write((hdrPadLen ushr 8) and 0xFF)
        baos.write(paddedHeader.toByteArray(Charsets.US_ASCII))
        val floats = floatArrayOf(-1.25f, 0.5f, 3.75f, 12.0f)
        val bb = java.nio.ByteBuffer.allocate(floats.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        floats.forEach { bb.putFloat(it) }
        baos.write(bb.array())
        npyFile.writeBytes(baos.toByteArray())

        val parsed = AndroidOrtSam2Backend.parseFloatNpy(npyFile)
        assertEquals(4, parsed.size)
        for (i in floats.indices) {
            assertEquals(floats[i], parsed[i], 1e-6f)
        }
    }

    @Test
    fun `object mode tap dot renders instead of reticle and proposal helper honors direct object taps`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "object_tap_dot.mp4")
            registerSyntheticCutoutVideo(videoFile, frameCount = 4)
            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                canvasViewportWidth = 360f
                canvasViewportHeight = 640f
            }
            val clip = state.importMainMedia(Uri.fromFile(videoFile), "ObjTapClip", "Video", 0.4f)
            state.selectClip("main", clip.id)
            state.activeToolSetting = "Cutout"
            state.selectCutoutTargetMode("Object")

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        EditorCanvasView(
                            state = state,
                            mainExoPlayer = null,
                            overlayExoPlayer = null,
                            onSaveHistory = {},
                            onShowAddSheet = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("cutout_object_tap_dot", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_aim_reticle", useUnmergedTree = true).assertDoesNotExist()

            // Proposal helper: tapping right object (undetected by EfficientDet) must NOT snap to left car box
            val groups = OnDeviceObjectProposalHelper.buildObjectProposalGroups(
                rawBoxes = listOf(
                    OnDeviceObjectProposalHelper.DetectedBox("car", 0.90f, 0.05f, 0.25f, 0.38f, 0.75f)
                ),
                anchorX = 0.82f,
                anchorY = 0.52f
            )
            assertEquals(1, groups.size)
            assertEquals(null, groups.first().box)
            assertEquals(0.82f, groups.first().points.first().normX, 0.001f)
            assertEquals(0.52f, groups.first().points.first().normY, 0.001f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `frame estimation accurately preserves exact 30fps 300 frames and 60fps 600 frames across full 60fps bake`() = runBlocking {
        assertEquals(300, ChromaKeyFrameBaker.estimateTotalFrames(10.0f, 1.0f, 30f))
        assertEquals(600, ChromaKeyFrameBaker.estimateTotalFrames(10.0f, 1.0f, 60f))
        assertEquals(600, ChromaKeyFrameBaker.estimateTotalFrames(10.00001f, 1.0f, 60f))
        assertEquals(300, ChromaKeyFrameBaker.estimateTotalFrames(5.0f, 2.0f, 30f))
        assertEquals(300, ChromaKeyFrameBaker.estimateTotalFrames(10.0f, 0.5f, 60f))

        // Execute a real 1.0s @ 60fps (60-frame) bounded 3-stage pipeline bake with linear motion
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = SyntheticSam2Backend()
        installSyntheticSam2Hooks(backend = backend)
        val vid60 = createDummyVideoFile(ctx, "clip_60fps.mp4")
        registerSyntheticCutoutVideo(vid60, width = 128, height = 128, fps = 60, frameCount = 60) { idx ->
            val shift = -0.22f + (idx / 59f) * 0.44f
            createSubjectFrame(128, 128, offsetXRatio = shift)
        }
        val res = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_60fps",
            uri = Uri.fromFile(vid60),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 1.0f,
            speedMultiplier = 1.0f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.28f,
            anchorY = 0.50f,
            feather = 2f,
            signature = "sig_60fps_60",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue("60fps full bake must succeed (${res.errorMessage})", res.success)
        assertEquals(60, res.totalFrames)
        assertEquals(60, res.bakedFrames)
        assertEquals(60, backend.encodeImageCalls)

        // Check first and last baked frames reflect moved subject (NOT frozen at initial anchor!)
        val lastFrame = CutoutFrameBaker.loadBakedFrame(ctx, "clip_60fps", "sig_60fps_60", 59f / 60f, 0f, 60f)
        assertNotNull(lastFrame)
        val movedCenterA = Color.alpha(lastFrame!!.getPixel((lastFrame.width * 0.70f).toInt(), lastFrame.height / 2))
        val staleStartA = Color.alpha(lastFrame.getPixel((lastFrame.width * 0.25f).toInt(), lastFrame.height / 2))
        assertTrue("Final 60fps frame shifted subject must stay opaque ($movedCenterA)", movedCenterA >= 220)
        assertTrue("Stale frame-0 start spot must be transparent once subject moved away ($staleStartA)", staleStartA <= 20)
    }

    @Test
    fun `samurai kalman filter predicts moving object trajectory resists distractors and recovers from occlusion`() = runBlocking {
        // 1) Pure Kalman Filter constant-velocity tracking & IoU test
        val kf = SamuraiKalmanFilter()
        kf.init(floatArrayOf(0.10f, 0.35f, 0.26f, 0.65f))
        for (step in 1..6) {
            kf.predict()
            val x0 = 0.10f + step * 0.08f
            kf.update(floatArrayOf(x0, 0.35f, x0 + 0.16f, 0.65f))
        }
        val occludedPred = kf.predict()!!
        val predCenter = kf.predictedCenter()!!
        assertTrue("Kalman velocity should predict forward X > 0.60 (was ${predCenter.first})", predCenter.first > 0.60f)
        val trueContinuationBox = floatArrayOf(predCenter.first - 0.08f, 0.35f, predCenter.first + 0.08f, 0.65f)
        val distractorBox = floatArrayOf(0.05f, 0.35f, 0.21f, 0.65f)
        assertTrue(
            "KF IoU must strongly favor true trajectory over far distractor",
            SamuraiKalmanFilter.computeBoxIoU(occludedPred, trueContinuationBox) >
                SamuraiKalmanFilter.computeBoxIoU(occludedPred, distractorBox) + 0.5f
        )

        // 2) End-to-end dynamic multi-head EfficientTAM + SAMURAI tracking test:
        //    Moves horizontally L->R while growing in scale, crosses an occlusion gap cleanly,
        //    and rejects a higher-IoU-confidence distractor head sitting at another region!
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dynamicBackend = object : Sam2Backend {
            override val imageSize: Int = 96
            override val memoryFrames: Int = 7
            override val usesDynamicMemoryLayout: Boolean = true
            override val memoryTemporalPosEnc: Array<FloatArray> = Array(7) { FloatArray(64) { 0.01f } }
            var dynamicAttnCalls = 0
            var memEncodeCalls = 0

            override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
                val sz = imageSize
                val scaled = Bitmap.createScaledBitmap(bitmap, sz, sz, true)
                val px = IntArray(sz * sz)
                scaled.getPixels(px, 0, sz, 0, 0, sz, sz)
                if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
                var maxR = 0
                for (c in px) {
                    val r = Color.red(c)
                    if (r > maxR) maxR = r
                }
                val isOccludedFrame = maxR < 60
                // Encode red subject mask location cleanly in feats2[0] (occluded marker vs active centerX)
                var sumX = 0f
                var cnt = 0
                for (y in 0 until sz) {
                    for (x in 0 until sz) {
                        val c = px[y * sz + x]
                        if (Color.red(c) > 170 && Color.blue(c) < 100) {
                            sumX += x.toFloat() / sz
                            cnt++
                        }
                    }
                }
                val feats2 = FloatArray(256 * 1024)
                feats2[0] = if (isOccludedFrame || cnt < 8) -1f else (sumX / cnt)
                feats2[1] = if (cnt > 0) kotlin.math.sqrt(cnt.toFloat()) / sz else 0.1f
                return Sam2VisionFeatures(bitmap.width, bitmap.height, FloatArray(0), FloatArray(0), feats2, feats2, FloatArray(256 * 1024))
            }

            override fun decodeMaskCandidates(
                feats0: FloatArray,
                feats1: FloatArray,
                feats2Cond: FloatArray,
                points: FloatArray,
                labels: IntArray,
                numPoints: Int,
                objectId: Int
            ): Sam2DecodedCandidates {
                val sz = imageSize
                val cx = feats2Cond[0]
                if (cx < 0f) {
                    return Sam2DecodedCandidates(
                        objectId = objectId,
                        candidateMasks512 = Array(3) { FloatArray(sz * sz) { -8f } },
                        iouPreds = floatArrayOf(0.08f, 0.05f, 0.04f),
                        objectScoreLogit = -5f,
                        objectPointers256 = Array(3) { FloatArray(256) }
                    )
                }
                val halfSpan = (feats2Cond[1] * 0.65f).coerceIn(0.08f, 0.25f)
                // Head 0: Distractor far away with slightly inflated iou_pred=0.88 on tracking frames
                val distractorMask = FloatArray(sz * sz) { idx ->
                    val x = (idx % sz).toFloat() / sz
                    val y = (idx / sz).toFloat() / sz
                    if (abs(x - 0.12f) < 0.08f && abs(y - 0.20f) < 0.12f) 4f else -5f
                }
                // Head 1: True moving/scaling subject mask at current tracked center cx
                val trueMask = FloatArray(sz * sz) { idx ->
                    val x = (idx % sz).toFloat() / sz
                    val y = (idx / sz).toFloat() / sz
                    if (abs(x - cx) < halfSpan && abs(y - 0.50f) < halfSpan) 5f else -5f
                }
                val emptyMask = FloatArray(sz * sz) { -5f }
                val hasPrompt = numPoints > 0 && labels[0] != -1
                return Sam2DecodedCandidates(
                    objectId = objectId,
                    candidateMasks512 = arrayOf(distractorMask, trueMask, emptyMask),
                    iouPreds = floatArrayOf(if (hasPrompt) 0.50f else 0.88f, 0.86f, 0.10f),
                    objectScoreLogit = 4.2f,
                    objectPointers256 = Array(3) { FloatArray(256) { 0.2f } }
                )
            }

            override fun decodeMask(
                feats0: FloatArray, feats1: FloatArray, feats2Cond: FloatArray,
                points: FloatArray, labels: IntArray, numPoints: Int, objectId: Int
            ): Sam2DecodedMask {
                val c = decodeMaskCandidates(feats0, feats1, feats2Cond, points, labels, numPoints, objectId)
                return Sam2DecodedMask(objectId, FloatArray(0), c.candidateMasks512[1], c.iouPreds[1], c.objectScoreLogit, c.objectPointers256[1])
            }

            override fun encodeMemory(feats2: FloatArray, highResMask512: FloatArray, objectScoreLogit: Float, binarize: Float): Pair<FloatArray, FloatArray> {
                memEncodeCalls++
                return FloatArray(1024 * 64) { feats2[0] } to FloatArray(1024 * 64) { 0.01f }
            }

            override fun attendMemory(currentVisionFeatures: FloatArray, currentVisionPos: FloatArray, memory: FloatArray, memoryPos: FloatArray): FloatArray = currentVisionFeatures

            override fun attendMemoryDynamic(
                currFeatures: FloatArray,
                currPos: FloatArray,
                spatialMemory: FloatArray,
                spatialMemoryPos: FloatArray,
                numMemorySlots: Int,
                objPtrTokens: FloatArray,
                numObjPtrs: Int
            ): FloatArray {
                dynamicAttnCalls++
                assertTrue("Dynamic memory slots must grow cleanly 1..7 (was $numMemorySlots)", numMemorySlots in 1..7)
                assertTrue("Object pointers must stay >= 1", numObjPtrs >= 1)
                return currFeatures
            }

            override fun encodePointerTemporalPos(normalizedDiffs16: FloatArray): FloatArray = FloatArray(16 * 64)
            override fun close() {}
        }

        Sam2OnnxEngine.testBackendFactory = { dynamicBackend }
        OnDeviceObjectProposalHelper.testSessionFactory = { SyntheticProposalSession() }

        val vidDyn = createDummyVideoFile(ctx, "samurai_motion_occl.mp4")
        val totalTestFrames = 12
        registerSyntheticCutoutVideo(vidDyn, width = 160, height = 160, fps = 30, frameCount = totalTestFrames) { idx ->
            if (idx in 6..7) {
                createDarkOccludedFrame(160, 160) // Mid-clip full occlusion
            } else {
                // Linear L->R motion (cx 0.25 -> 0.78) + scale growth + camera background tint shift
                val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.rgb(18 + idx * 3, 28 + idx * 2, 46)) // moving/lighting background pan
                // Persistent distractor blob top-left
                canvas.drawRect(8f, 14f, 34f, 44f, Paint().apply { color = Color.rgb(40, 180, 230) })
                // Moving & growing red target subject
                val cx = (0.25f + (idx / 11f) * 0.53f) * 160f
                val half = 16f + idx * 1.4f
                canvas.drawRect(cx - half, 80f - half, cx + half, 80f + half, Paint().apply { color = Color.rgb(245, 55, 30) })
                bmp
            }
        }

        val dynRes = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_samurai_dyn",
            uri = Uri.fromFile(vidDyn),
            sourceOffsetSecs = 0f,
            clipDurationSecs = totalTestFrames / 30f,
            speedMultiplier = 1.0f,
            targetMode = "Object",
            actionMode = "KEEP_OBJECT",
            anchorX = 0.25f,
            anchorY = 0.50f,
            feather = 0f,
            signature = "sig_samurai_dyn",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue("Dynamic SAMURAI tracking bake must succeed", dynRes.success)
        assertEquals(totalTestFrames, dynRes.bakedFrames)
        assertTrue("Dynamic memory attention must run on frames 1+", dynamicBackend.dynamicAttnCalls >= totalTestFrames - 1)
        // Occluded frames 6 & 7 must NOT pollute memory bank -> 10 non-occluded frames encode memory
        assertEquals("Quality-gated memory must encode only 10 non-occluded frames", 10, dynamicBackend.memEncodeCalls)

        val postReappearFrame = CutoutFrameBaker.loadBakedFrame(ctx, "clip_samurai_dyn", "sig_samurai_dyn", 11f / 30f, 0f, 30f)!!
        val finalTargetAlpha = Color.alpha(postReappearFrame.getPixel((postReappearFrame.width * 0.77f).toInt(), postReappearFrame.height / 2))
        val distractorAlpha = Color.alpha(postReappearFrame.getPixel((postReappearFrame.width * 0.12f).toInt(), (postReappearFrame.height * 0.20f).toInt()))
        assertTrue("Reappeared scaled/moved target must remain opaque ($finalTargetAlpha)", finalTargetAlpha >= 220)
        assertTrue("SAMURAI must reject distractor head completely ($distractorAlpha)", distractorAlpha <= 20)
    }

    @Test
    fun `sam2 model manager installs all 9 real models including memory_attention offline from bundled assets without network`() = runBlocking {
        // Verify every artifact including memory_attention has a full 64-char SHA-256 digest
        Sam2ModelManager.REQUIRED_ARTIFACTS.forEach { spec ->
            assertEquals("SHA-256 length for ${spec.id} must be 64 hex chars", 64, spec.expectedSha256.length)
        }

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Sam2ModelManager.testArtifactsOverride = null
        Sam2ModelManager.customTransport = null
        Sam2ModelManager.invalidateVerifiedCache()
        Sam2ModelManager.modelsRootDir(ctx).deleteRecursively()

        val observedStates = mutableListOf<Sam2ModelManager.InstallState>()
        val result = Sam2ModelManager.ensureModelsInstalled(ctx) { state ->
            observedStates.add(state)
        }

        assertTrue("Offline bundled install must succeed without internet, got $result", result is Sam2ModelManager.InstallState.Ready)
        assertTrue("All 9 models including memory_attention must pass SHA-256 verification", Sam2ModelManager.areAllModelsVerified(ctx))
        assertTrue("Zero HTTP Downloading states may occur when bundled offline", observedStates.none { it is Sam2ModelManager.InstallState.Downloading })
        assertTrue("Offline extraction progress must be emitted", observedStates.any { it is Sam2ModelManager.InstallState.Extracting })
        assertEquals(27_183_097L, Sam2ModelManager.artifactFile(ctx, "memory_attention").length())
    }

    @Test
    fun `sam 3_1 unified routing handles body object and custom modes without mediapipe cutout`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val samBackend = SyntheticSam2Backend()
        val proposalSession = SyntheticProposalSession()

        Sam2OnnxEngine.testBackendFactory = { samBackend }
        OnDeviceObjectProposalHelper.testSessionFactory = { proposalSession }

        val frameBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(18, 22, 32))
            c.drawRect(36f, 18f, 84f, 108f, Paint().apply { color = Color.rgb(225, 165, 130) })
        }

        // 1. BODY MODE -> unified SAM 3.1 engine
        val bodyMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frameBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            anchorX = 0.5f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        assertFalse("Body mode must run via SAM 3.1 (usedMediaPipeModel=false)", bodyMask.usedMediaPipeModel)
        assertTrue("Body mode must detect person coverage (${bodyMask.coverageFraction})", bodyMask.coverageFraction > 0.15f)
        assertTrue("Body mode must invoke SAM 3.1 encoder", samBackend.encodeImageCalls >= 1)
        assertTrue("Body mode must invoke SAM 3.1 decoder", samBackend.decodeMaskCalls >= 1)

        // Slider tweak on same preview frame reuses raw mask without re-running SAM encoder
        val encCallsAfterBody = samBackend.encodeImageCalls
        val bodyMaskTweaked = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frameBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            anchorX = 0.5f,
            anchorY = 0.5f,
            featherRadius = 6f,
            objectAdjust = 72f
        )
        assertFalse("Tweaked Body preview must remain SAM 3.1", bodyMaskTweaked.usedMediaPipeModel)
        assertEquals("Preview raw mask cache should avoid redundant SAM encoding on slider drag", encCallsAfterBody, samBackend.encodeImageCalls)

        // 2. BODY VIDEO BAKE -> runs unified SAM 3.1 batch video baker
        val bodyVideo = createDummyVideoFile(ctx, "unified_sam3_body.mp4")
        registerSyntheticCutoutVideo(bodyVideo, width = 120, height = 120, fps = 30, frameCount = 4) { idx ->
            Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(16, 20, 28))
                val dx = idx * 4f
                c.drawRect(34f + dx, 16f, 78f + dx, 108f, Paint().apply { color = Color.rgb(220, 175, 145) })
            }
        }
        val samEncodeBeforeBake = samBackend.encodeImageCalls
        val bakeBodyRes = CutoutFrameBaker.bakeVideoCutoutFrames(
            context = ctx,
            clipId = "clip_unified_body",
            uri = Uri.fromFile(bodyVideo),
            sourceOffsetSecs = 0f,
            clipDurationSecs = 4f / 30f,
            speedMultiplier = 1f,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
            anchorX = 0.5f,
            anchorY = 0.5f,
            feather = 0f,
            signature = "sig_unified_body",
            isSessionValid = { true },
            onProgress = { _, _, _ -> }
        )
        assertTrue("Body video bake must succeed via SAM 3.1", bakeBodyRes.success)
        assertEquals(4, bakeBodyRes.bakedFrames)
        assertTrue("Body video bake must invoke SAM 3.1 encoder", samBackend.encodeImageCalls > samEncodeBeforeBake)

        // 3. OBJECT MODE -> SAM 3.1
        val samEncodeBeforeObject = samBackend.encodeImageCalls
        val objectMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frameBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            anchorX = 0.5f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        assertFalse("Object mode must use SAM 3.1 (usedMediaPipeModel=false)", objectMask.usedMediaPipeModel)
        assertTrue("Object mode must invoke SAM 3.1 encoder", samBackend.encodeImageCalls >= samEncodeBeforeObject)
        assertTrue("Object mode must invoke SAM 3.1 decoder", samBackend.decodeMaskCalls >= 2)

        // 4. CUSTOM MODE -> SAM 3.1
        val samDecodeBeforeCustom = samBackend.decodeMaskCalls
        val customMask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = frameBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
            anchorX = 0.5f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f,
            customPoints = listOf(CutoutPromptPoint(objectId = 1, normX = 0.5f, normY = 0.5f, isPositive = true))
        )
        assertFalse("Custom mode must use SAM 3.1 (usedMediaPipeModel=false)", customMask.usedMediaPipeModel)
        assertTrue("Custom mode must invoke SAM 3.1 decoder", samBackend.decodeMaskCalls > samDecodeBeforeCustom)
        assertTrue("Live preview session must stay bounded <= 1", MediaPipeCutoutEngine.liveSessionCount <= 1)

        MediaPipeCutoutEngine.clearPreviewCaches()
        assertEquals("Session counter must cleanly drop to 0 after invalidation", 0, MediaPipeCutoutEngine.liveSessionCount)
    }

    @Test
    fun `sam 3_1 body mode isolates aimed person in multi person frame and keeps all people when centered`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val samBackend = SyntheticSam2Backend()
        val twoPersonProposal = SyntheticProposalSession(
            personBoxesPerCall = listOf(
                listOf(
                    Sam2BoxPrompt(1, 0.10f, 0.14f, 0.40f, 0.86f),
                    Sam2BoxPrompt(2, 0.60f, 0.14f, 0.90f, 0.86f)
                )
            )
        )
        Sam2OnnxEngine.testBackendFactory = { samBackend }
        OnDeviceObjectProposalHelper.testSessionFactory = { twoPersonProposal }

        val twoPeopleBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(16, 18, 26))
            // Left person (center x = 0.25)
            c.drawRect(14f, 18f, 46f, 102f, Paint().apply { color = Color.rgb(230, 170, 130) })
            // Right person (center x = 0.75)
            c.drawRect(74f, 18f, 106f, 102f, Paint().apply { color = Color.rgb(210, 180, 235) })
        }

        // Centered default aim (0.5, 0.5) -> keeps BOTH people via SAM 3.1 multi-object prompts
        val allRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = twoPeopleBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            anchorX = 0.5f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        val allOut = MediaPipeCutoutEngine.applyMaskToBitmap(twoPeopleBmp, allRes, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        val leftAllAlpha = Color.alpha(allOut.getPixel((allOut.width * 0.25f).toInt(), allOut.height / 2))
        val rightAllAlpha = Color.alpha(allOut.getPixel((allOut.width * 0.75f).toInt(), allOut.height / 2))
        assertTrue("Centered Body mode must keep left person ($leftAllAlpha)", leftAllAlpha >= 200)
        assertTrue("Centered Body mode must keep right person ($rightAllAlpha)", rightAllAlpha >= 200)

        // Aimed at left person (0.25, 0.5) -> isolates left person only
        val leftRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = twoPeopleBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            anchorX = 0.25f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        val leftOut = MediaPipeCutoutEngine.applyMaskToBitmap(twoPeopleBmp, leftRes, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        val leftFocusedAlpha = Color.alpha(leftOut.getPixel((leftOut.width * 0.25f).toInt(), leftOut.height / 2))
        val rightExcludedAlpha = Color.alpha(leftOut.getPixel((leftOut.width * 0.75f).toInt(), leftOut.height / 2))
        assertTrue("Aimed left person must stay opaque ($leftFocusedAlpha)", leftFocusedAlpha >= 200)
        assertTrue("Unselected right person must be excluded ($rightExcludedAlpha)", rightExcludedAlpha <= 25)

        // Aimed at right person (0.75, 0.5) -> isolates right person only
        val rightRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = twoPeopleBmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            anchorX = 0.75f,
            anchorY = 0.5f,
            featherRadius = 0f,
            objectAdjust = 50f
        )
        val rightOut = MediaPipeCutoutEngine.applyMaskToBitmap(twoPeopleBmp, rightRes, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        val leftExcludedAlpha = Color.alpha(rightOut.getPixel((rightOut.width * 0.25f).toInt(), rightOut.height / 2))
        val rightFocusedAlpha = Color.alpha(rightOut.getPixel((rightOut.width * 0.75f).toInt(), rightOut.height / 2))
        assertTrue("Unselected left person must be excluded ($leftExcludedAlpha)", leftExcludedAlpha <= 25)
        assertTrue("Aimed right person must stay opaque ($rightFocusedAlpha)", rightFocusedAlpha >= 200)
    }

    @Test
    fun `split and nested trim on baked cutout video flatten to 1-hop slice link and clamp frame lookups cleanly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val videoFile = createDummyVideoFile(ctx, "split_cutout_video.mp4")
            // 10 frames at 10 fps (1.0s), shifting X monotonically across frames 0..9
            registerSyntheticCutoutVideo(videoFile, width = 140, height = 140, fps = 10, frameCount = 10) { idx ->
                val shift = -0.15f + (idx / 9f) * 0.33f
                createSubjectFrame(140, 140, offsetXRatio = shift)
            }
            val uri = Uri.fromFile(videoFile)

            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(uri, "SplitCutoutVid", "Video", 1.0f)
            state.selectClip("main", clip.id)

            // Apply AI Cutout bake to the full 1.0s clip
            state.selectCutoutTargetMode("Object")
            state.selectCutoutActionMode("KEEP_OBJECT")
            state.setActiveLayerAiCutoutFeather(0f)
            state.applyCutoutAndBake()
            awaitCutoutBakeIdle(state)

            val bakedClip = state.mainClips.first()
            assertTrue("Original clip must have aiCutoutEnabled=true", bakedClip.aiCutoutEnabled)
            val rootSig = state.getCutoutSignatureForClip(bakedClip, isSelected = false)
            assertTrue("Root manifest must exist", CutoutFrameBaker.hasBakedManifest(ctx, bakedClip.id, rootSig))
            assertEquals(10f, CutoutFrameBaker.resolveBakedFps(ctx, bakedClip.id, rootSig, 30f), 0.1f)

            // Split at t = 0.4s -> part1 (0.0..0.4s, 4 frames) & part2 (0.4..1.0s, 6 frames)
            state.currentTimeSecs = 0.4f
            state.performSplit()
            assertEquals(2, state.mainClips.size)
            val part1 = state.mainClips[0]
            val part2 = state.mainClips[1]
            assertTrue(part1.aiCutoutEnabled)
            assertTrue(part2.aiCutoutEnabled)

            val sig1 = state.getCutoutSignatureForClip(part1, isSelected = false)
            val sig2 = state.getCutoutSignatureForClip(part2, isSelected = false)
            assertTrue("Split part 1 must have baked manifest", CutoutFrameBaker.hasBakedManifest(ctx, part1.id, sig1))
            assertTrue("Split part 2 must have baked manifest", CutoutFrameBaker.hasBakedManifest(ctx, part2.id, sig2))
            assertEquals(10f, CutoutFrameBaker.resolveBakedFps(ctx, part2.id, sig2, 30f), 0.1f)

            // Verify part2 at localSourceTime=0.9s resolves frame 9 (subject moved right to ~0.665), NOT frame 0 (subject at left)
            val part2EndFrame = CutoutFrameBaker.loadBakedFrame(
                context = ctx,
                clipId = part2.id,
                signature = sig2,
                localSourceTimeSecs = 0.9f,
                sourceOffsetSecs = part2.sourceOffsetSecs,
                fps = 30f
            )
            assertNotNull("Part 2 end frame must load from inherited slice", part2EndFrame)
            val farRightAlpha = Color.alpha(part2EndFrame!!.getPixel((part2EndFrame.width * 0.66f).toInt(), part2EndFrame.height / 2))
            val farLeftAlpha = Color.alpha(part2EndFrame.getPixel((part2EndFrame.width * 0.15f).toInt(), part2EndFrame.height / 2))
            assertTrue("Part 2 frame 9 must show right-shifted cutout subject ($farRightAlpha)", farRightAlpha >= 200)
            assertTrue("Part 2 frame 9 must be transparent at old left spot ($farLeftAlpha)", farLeftAlpha <= 30)

            // Verify clamping: querying out-of-range time on part1 (e.g. 5.0s past 0.4s) clamps to frame 3 (part1's end), NOT frame 9
            val part1Clamped = CutoutFrameBaker.loadBakedFrame(
                context = ctx,
                clipId = part1.id,
                signature = sig1,
                localSourceTimeSecs = 5.0f,
                sourceOffsetSecs = part1.sourceOffsetSecs,
                fps = 30f
            )
            assertNotNull(part1Clamped)
            val clampedRightAlpha = Color.alpha(part1Clamped!!.getPixel((part1Clamped.width * 0.75f).toInt(), part1Clamped.height / 2))
            assertTrue("Clamped part1 frame must NOT spill into part2's far-right subject ($clampedRightAlpha)", clampedRightAlpha <= 30)

            // Nested split of part2 at t = 0.7s -> part3 (0.7..1.0s) must write a 1-hop _slice.link directly to bakedClip.id|rootSig!
            state.selectClip("main", part2.id)
            state.currentTimeSecs = 0.7f
            state.performSplit()
            assertEquals(3, state.mainClips.size)
            val part3 = state.mainClips[2]
            val sig3 = state.getCutoutSignatureForClip(part3, isSelected = false)
            assertTrue("Nested split part3 must have baked manifest", CutoutFrameBaker.hasBakedManifest(ctx, part3.id, sig3))
            val linkText = File(CutoutFrameBaker.signatureDir(ctx, part3.id, sig3), "_slice.link").readText().trim()
            assertTrue(
                "Nested _slice.link must flatten to 1-hop root (${bakedClip.id}|$rootSig|...), got $linkText",
                linkText.startsWith("${bakedClip.id}|$rootSig|")
            )

            // Pruning old signatures after re-trimming keeps root files alive as long as slice link exists
            CutoutFrameBaker.pruneOldClipSignatures(ctx, bakedClip.id, "unrelated_other_sig")
            assertTrue("Linked root must remain intact for split slices", CutoutFrameBaker.hasBakedManifest(ctx, part3.id, sig3))

            // Trimming part3 via inheritBakedCutoutSlice preserves baked manifest
            val trimmedPart3 = part3.copy(sourceOffsetSecs = part3.sourceOffsetSecs + 0.1f, durationSecs = 0.2f)
            state.inheritBakedCutoutSlice(part3, trimmedPart3)
            val trimmedSig3 = state.getCutoutSignatureForClip(trimmedPart3, isSelected = false)
            assertTrue("Trimmed cutout slice must retain baked manifest", CutoutFrameBaker.hasBakedManifest(ctx, trimmedPart3.id, trimmedSig3))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `exporter requires multi layer compositor and pre bakes unbaked cutout video layers`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        installSyntheticSam2Hooks()
        val videoFile = createDummyVideoFile(ctx, "export_cutout_prebake.mp4")
        registerSyntheticCutoutVideo(videoFile, width = 120, height = 120, fps = 10, frameCount = 4)
        val uri = Uri.fromFile(videoFile)

        val cutoutLayer = Media3VideoExporter.LayerExportSpec(
            trackType = "main",
            clipId = "clip_export_bake",
            uri = uri,
            mediaType = "Video",
            startSecs = 0f,
            durationSecs = 0.4f,
            sourceOffsetSecs = 0f,
            speedMultiplier = 1.0f,
            aiCutoutEnabled = true,
            aiCutoutTargetMode = "Object",
            aiCutoutActionMode = "KEEP_OBJECT",
            aiCutoutAnchorX = 0.5f,
            aiCutoutAnchorY = 0.5f,
            aiCutoutFeather = 4f,
            aiCutoutObjectAdjust = 50f
        )
        val cfg = Media3VideoExporter.ExportConfig(
            resolution = "720P",
            fps = "30",
            layers = listOf(cutoutLayer)
        )
        assertTrue("AI Cutout config must route to multi-layer compositor", Media3VideoExporter.requiresMultiLayerCompositor(cfg))

        val sig = CutoutFrameBaker.buildCutoutSignature(
            clipId = cutoutLayer.clipId,
            uriString = uri.toString(),
            sourceOffsetSecs = cutoutLayer.sourceOffsetSecs,
            durationSecs = cutoutLayer.durationSecs,
            speedMultiplier = cutoutLayer.speedMultiplier,
            targetMode = cutoutLayer.aiCutoutTargetMode,
            actionMode = cutoutLayer.aiCutoutActionMode,
            anchorX = cutoutLayer.aiCutoutAnchorX,
            anchorY = cutoutLayer.aiCutoutAnchorY,
            feather = cutoutLayer.aiCutoutFeather,
            objectAdjust = cutoutLayer.aiCutoutObjectAdjust,
            customPoints = cutoutLayer.aiCutoutCustomPoints
        )
        assertFalse(CutoutFrameBaker.hasBakedManifest(ctx, cutoutLayer.clipId, sig))

        val progressUpdates = mutableListOf<Pair<Float, String>>()
        Media3VideoExporter.ensureVideoCutoutsBakedForExport(ctx, cfg) { pct, msg ->
            progressUpdates.add(pct to msg)
        }

        assertTrue("Exporter pre-bake must produce baked manifest", CutoutFrameBaker.hasBakedManifest(ctx, cutoutLayer.clipId, sig))
        assertTrue("Exporter pre-bake must emit preparation progress messages", progressUpdates.any { it.second.contains("Cutout") })
        val frame0 = CutoutFrameBaker.getBakedFrameForExportSync(ctx, cutoutLayer.clipId, sig, 0f, 0f, 10f)
        assertNotNull("Exporter sync lookup must retrieve pre-baked frame 0", frame0)
    }

    @Test
    fun `editor canvas stays visible while cutout baking is in progress`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val mainFile = createDummyVideoFile(ctx, "cutout_visible_main.mp4")
            val ovFile = createDummyVideoFile(ctx, "cutout_visible_ov.mp4")
            registerSyntheticCutoutVideo(mainFile, width = 120, height = 120, fps = 10, frameCount = 5)
            registerSyntheticCutoutVideo(ovFile, width = 120, height = 120, fps = 10, frameCount = 5)

            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }
            val mainClip = state.importMainMedia(Uri.fromFile(mainFile), "Main Subject Clip", "Video", 0.5f)
            val ovClip = TimelineClip(
                id = "ov_visible_cutout",
                trackType = "overlay",
                name = "Overlay Subject Clip",
                uri = Uri.fromFile(ovFile),
                mediaType = "Video",
                startSecs = 0f,
                durationSecs = 0.5f
            )
            state.addOverlayClip(ovClip)
            state.selectClip("main", mainClip.id)
            state.setActiveLayerAiCutoutEnabled(true)
            state.isCutoutBaking = true
            state.activeCutoutBakeClipId = mainClip.id
            state.activeCutoutBakeSignature = state.getCutoutSignatureForClip(state.mainClips.first(), isSelected = true)
            state.cutoutProcessedFrames = 1
            state.cutoutTotalFrames = 5
            state.cutoutProgressPercent = 20f

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(360.dp, 260.dp)) {
                        EditorCanvasView(
                            state = state,
                            mainExoPlayer = null,
                            overlayExoPlayer = null,
                            onSaveHistory = {},
                            onShowAddSheet = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Main cutout layer has no finished frame at current playhead yet, so EditorCanvasView must
            // keep rendering the underlying video layer instead of an empty black CPU Image slot.
            composeTestRule.onNodeWithContentDescription("Main Cutout / Chroma", useUnmergedTree = true).assertDoesNotExist()
            composeTestRule.onNodeWithText("VIDEO LAYER", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithText("Main Subject Clip", useUnmergedTree = true).assertIsDisplayed()

            // Now simulate overlay clip actively baking instead
            state.selectClip("overlay", ovClip.id)
            state.setActiveLayerAiCutoutEnabled(true)
            state.isCutoutBaking = true
            state.activeCutoutBakeClipId = ovClip.id
            state.activeCutoutBakeSignature = state.getCutoutSignatureForClip(state.overlayClips.first(), isSelected = true)
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithContentDescription("Overlay Cutout / Chroma", useUnmergedTree = true).assertDoesNotExist()
            composeTestRule.onNodeWithContentDescription("Overlay Video Frame", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fullscreen preview stays visible while cutout baking is in progress`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val mainFile = createDummyVideoFile(ctx, "cutout_fs_visible_main.mp4")
            val ovFile = createDummyVideoFile(ctx, "cutout_fs_visible_ov.mp4")
            registerSyntheticCutoutVideo(mainFile, width = 120, height = 120, fps = 10, frameCount = 5)
            registerSyntheticCutoutVideo(ovFile, width = 120, height = 120, fps = 10, frameCount = 5)

            val state = VideoEditorState(coroutineScope = scope, context = ctx).apply {
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }
            val mainClip = state.importMainMedia(Uri.fromFile(mainFile), "FS Main Clip", "Video", 0.5f)
            val ovClip = TimelineClip(
                id = "ov_fs_visible_cutout",
                trackType = "overlay",
                name = "FS Overlay Clip",
                uri = Uri.fromFile(ovFile),
                mediaType = "Video",
                startSecs = 0f,
                durationSecs = 0.5f
            )
            state.addOverlayClip(ovClip)
            state.selectClip("main", mainClip.id)
            state.setActiveLayerAiCutoutEnabled(true)
            state.isCutoutBaking = true
            state.activeCutoutBakeClipId = mainClip.id
            state.activeCutoutBakeSignature = state.getCutoutSignatureForClip(state.mainClips.first(), isSelected = true)
            state.cutoutProcessedFrames = 1
            state.cutoutTotalFrames = 5
            state.cutoutProgressPercent = 20f

            composeTestRule.setContent {
                MyApplicationTheme {
                    FullscreenPreviewOverlay(
                        currentRatio = "9:16",
                        customRatioValue = 9f / 16f,
                        mainMediaName = mainClip.name,
                        mainMediaUri = mainClip.uri,
                        mainMediaType = "Video",
                        isPlaying = false,
                        currentTimeSecs = 0f,
                        maxProjectDurationSecs = 0.5f,
                        speedMultiplier = 1f,
                        positionX = 0f,
                        positionY = 0f,
                        hasTextLayer = false,
                        textLayerContent = "",
                        overlayMediaName = ovClip.name,
                        overlayMediaUri = ovClip.uri,
                        overlayMediaType = "Video",
                        overlayPositionX = 0f,
                        overlayPositionY = 0f,
                        selectedTrackType = "main",
                        onPlayPauseToggle = {},
                        onSeek = {},
                        onRewind = {},
                        onClose = {},
                        onAddMediaClick = {},
                        editorState = state,
                        mainExoPlayer = null,
                        overlayExoPlayer = null
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithContentDescription("Fullscreen Main Cutout / Chroma", useUnmergedTree = true).assertDoesNotExist()
            composeTestRule.onNodeWithContentDescription("Fullscreen Main Video Frame", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithContentDescription("Fullscreen Overlay Video Frame", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `top header shows single SAM 3_1 pill without MediaPipe cutout option`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            installSyntheticSam2Hooks()
            val photoFile = File(ctx.filesDir, "engine_ui_photo.png").also { f ->
                f.parentFile?.mkdirs()
                val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                tempFiles.add(f)
            }
            val state = VideoEditorState(coroutineScope = scope, context = ctx)
            val clip = state.importMainMedia(Uri.fromFile(photoFile), "EngineTestPhoto", "Photo", 5f)
            state.selectClip("main", clip.id)

            assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, state.aiCutoutEngine)
            assertEquals(0f, state.aiCutoutFeather, 0.01f)

            composeTestRule.setContent {
                MyApplicationTheme {
                    CutoutSettingsView(
                        state = state.buildStateHolder(),
                        onClose = { state.cancelOrCloseCutoutDrawer() }
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("cutout_engine_selector").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_engine_sam3").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cutout_engine_mediapipe").assertDoesNotExist()
            composeTestRule.onNodeWithTag("cutout_close_button").assertIsDisplayed()
            composeTestRule.onNodeWithText("SAM 3.1").assertIsDisplayed()

            state.selectCutoutTargetMode("Body")
            composeTestRule.waitForIdle()
            assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, state.aiCutoutEngine)
            state.selectCutoutTargetMode("Object")
            composeTestRule.waitForIdle()
            assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, state.aiCutoutEngine)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `legacy cutout engine strings normalize cleanly to SAM 3_1 across Object and Body modes`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val samBackend = SyntheticSam2Backend()
        val proposalSession = SyntheticProposalSession()
        Sam2OnnxEngine.testBackendFactory = { samBackend }
        OnDeviceObjectProposalHelper.testSessionFactory = { proposalSession }

        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(20, 24, 30))
            c.drawRect(16f, 12f, 48f, 52f, Paint().apply { color = Color.rgb(220, 180, 140) })
        }

        // Legacy MEDIAPIPE string must normalize to SAM 3.1 and run SAM backend
        assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, MediaPipeCutoutEngine.normalizeEngine("MEDIAPIPE"))
        assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, MediaPipeCutoutEngine.normalizeEngine("SAM_3_PRO"))
        assertEquals(MediaPipeCutoutEngine.ENGINE_SAM3_1, MediaPipeCutoutEngine.normalizeEngine("SAM 3.1"))

        val objRes = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
            featherRadius = 0f,
            engine = "MEDIAPIPE"
        )
        assertFalse("All cutout modes must set usedMediaPipeModel=false", objRes.usedMediaPipeModel)
        assertTrue(samBackend.encodeImageCalls >= 1)

        val samBody = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            featherRadius = 0f,
            engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
        )
        assertFalse("SAM_3_1 Body mode must set usedMediaPipeModel=false", samBody.usedMediaPipeModel)
        assertTrue(samBackend.decodeMaskCalls >= 2)
    }

    @Test
    fun `guided filter and soft edge alpha ramp eliminate background ghosting while anti-aliasing boundary pixels`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        installSyntheticSam2Hooks()

        // 1. Verify uncertain far background (0.40) quantizes to 0, deep interior (0.95) to 255, and boundary edge is soft
        val w32 = 32
        val h32 = 32
        val stripBmp = Bitmap.createBitmap(w32, h32, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(20, 20, 20))
            c.drawRect(16f, 0f, 32f, 32f, Paint().apply { color = Color.rgb(230, 230, 230) })
        }
        val stripPx = IntArray(w32 * h32)
        stripBmp.getPixels(stripPx, 0, w32, 0, 0, w32, h32)
        val rawProbs = FloatArray(w32 * h32) { idx ->
            val x = idx % w32
            when {
                x < 10 -> 0.40f
                x < 16 -> 0.49f
                x < 22 -> 0.55f
                else -> 0.95f
            }
        }
        val stripRefined = FloatArray(w32 * h32)
        com.example.utils.HighResCutoutMatting.refineBoundaryProbabilities(
            prob = rawProbs,
            srcPixels = stripPx,
            outProb = stripRefined,
            w = w32,
            h = h32,
            featherRadius = 0f
        )
        assertTrue("Deep exterior must drop well below cutoff (${stripRefined[16 * 32 + 4]})", stripRefined[16 * 32 + 4] < 0.05f)
        assertTrue("Deep interior must remain solid (${stripRefined[16 * 32 + 28]})", stripRefined[16 * 32 + 28] > 0.95f)

        // 2. Verify SAM 3.1 segmentFrameMask + applyMaskToBitmap + verifyRgbaTransparency keeps deep background clean (0)
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(24, 34, 48))
            c.drawCircle(32f, 32f, 18f, Paint().apply { color = Color.rgb(240, 220, 195) })
        }
        val mask = MediaPipeCutoutEngine.segmentFrameMask(
            context = ctx,
            sourceBitmap = bmp,
            targetMode = MediaPipeCutoutEngine.TARGET_BODY,
            featherRadius = 0f,
            objectAdjust = 50f,
            engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
        )
        val out = MediaPipeCutoutEngine.applyMaskToBitmap(bmp, mask, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        val stats = CutoutFrameBaker.verifyRgbaTransparency(out)
        assertTrue("Expected narrow soft boundary translucency without full-image ghosting (was ${stats.translucentPixels}/${stats.totalPixels})", stats.translucentPixels in 1..(stats.totalPixels / 5))
        assertTrue(stats.transparentPixels > 0)
        assertTrue(stats.opaquePixels > 0)

        // 3. Verify selectWholeObjectCandidateIndex prefers complete prompt-box object over half-object sub-part
        val mw = 32
        val mh = 32
        val halfLogits = FloatArray(mw * mh) { idx ->
            val x = idx % mw
            val y = idx / mw
            if (x in 8..23 && y in 8..16) 4.0f else -4.0f
        }
        val wholeLogits = FloatArray(mw * mh) { idx ->
            val x = idx % mw
            val y = idx / mw
            if (x in 8..23 && y in 8..24) 4.0f else -4.0f
        }
        val picked = com.example.utils.Sam2VideoTrackerSession.selectWholeObjectCandidateIndex(
            candidates = Sam2DecodedCandidates(
                objectId = 1,
                candidateMasks512 = arrayOf(halfLogits, wholeLogits),
                iouPreds = floatArrayOf(0.90f, 0.85f),
                objectScoreLogit = 4.0f,
                objectPointers256 = arrayOf(FloatArray(256), FloatArray(256))
            ),
            imageSize = mw,
            points = floatArrayOf(8f, 8f, 24f, 25f, 16f, 11f),
            labels = intArrayOf(2, 3, 1),
            numPoints = 3,
            predictedBox = floatArrayOf(0.25f, 0.25f, 0.75f, 0.78f)
        )
        assertEquals("Whole-object candidate covering complete prompt box must beat half-object candidate", 1, picked)
    }

    @Test
    fun `sam 3_1 body models check aligns with unified manifest and non-human object custom cutout segments cleanly`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            installSyntheticSam2Hooks()
            Sam2ModelManager.modelsRootDir(ctx).deleteRecursively()

            // Verify Body model readiness is unified with SAM 3.1 ONNX verification
            assertFalse(Sam2ModelManager.areBodyModelsVerified(ctx))
            assertFalse(Sam2ModelManager.areAllModelsVerified(ctx))

            val nonHumanBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(22, 32, 54))
                c.drawCircle(64f, 64f, 28f, Paint().apply { color = Color.rgb(245, 195, 45) })
            }

            val objMask = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = nonHumanBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertFalse(objMask.usedMediaPipeModel)
            assertTrue("SAM 3.1 Object mode must segment non-human circle (${objMask.coverageFraction})", objMask.coverageFraction in 0.08f..0.45f)
            assertEquals("Center of non-human object must be solid 255", 255, objMask.alphaMask[64 * 128 + 64].toInt() and 0xFF)
            assertEquals("Background corner must be 0", 0, objMask.alphaMask[4 * 128 + 4].toInt() and 0xFF)
            val objTranslucent = objMask.alphaMask.count { (it.toInt() and 0xFF) in 1..254 }
            assertTrue("Expected narrow soft boundary without full-frame ghosting ($objTranslucent)", objTranslucent <= (objMask.alphaMask.size * 0.12f).toInt())

            val customMask = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = nonHumanBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                featherRadius = 0f,
                customPoints = listOf(
                    CutoutPromptPoint(objectId = 1, normX = 0.5f, normY = 0.5f, isPositive = true),
                    CutoutPromptPoint(objectId = 1, normX = 0.08f, normY = 0.08f, isPositive = false)
                ),
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertFalse(customMask.usedMediaPipeModel)
            assertTrue("SAM 3.1 Custom mode must segment tapped non-human object", customMask.coverageFraction in 0.08f..0.45f)
            assertEquals(255, customMask.alphaMask[64 * 128 + 64].toInt() and 0xFF)
            assertEquals(0, customMask.alphaMask[8 * 128 + 8].toInt() and 0xFF)
        }
    }

    @Test
    fun `small 480px photo cutout bakes at 4K 3840px resolution with sharp pixels across Body and Object on SAM 3_1`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            installSyntheticSam2Hooks()

            val smallBmp = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(25, 95, 195))
                c.drawOval(130f, 55f, 350f, 315f, Paint().apply { color = Color.rgb(230, 175, 135) })
                c.drawArc(128f, 45f, 352f, 165f, 180f, 180f, false, Paint().apply {
                    color = Color.rgb(28, 22, 20)
                    strokeWidth = 10f
                    style = Paint.Style.STROKE
                })
            }
            val smallPhotoFile = createDummyPhotoFile(ctx, "small_480_photo.png", smallBmp)

            // 1. Bake 480px photo in Body mode via SAM 3.1
            val bodyBake = com.example.utils.CutoutSegmentationHelper.bakePhotoCutout(
                context = ctx,
                clipId = "clip_480_body_sam",
                uri = Uri.fromFile(smallPhotoFile),
                mediaType = "Photo",
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                feather = 0f,
                objectAdjust = 50f,
                customPoints = emptyList(),
                signature = "sig_480_body_sam",
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertTrue("SAM 3.1 Body 480px bake must succeed: ${bodyBake.errorMessage}", bodyBake.success)
            assertEquals("Output width must be 4K (3840)", 3840, bodyBake.width)
            assertEquals("Output height must preserve 4:3 at 4K (2880)", 2880, bodyBake.height)
            val bodyStats = CutoutFrameBaker.verifyRgbaTransparency(bodyBake.bitmap!!)
            assertTrue("SAM 3.1 Body 4K must keep solid interior, clean BG, and narrow soft edge", bodyStats.opaquePixels > 0 && bodyStats.transparentPixels > 0 && bodyStats.translucentPixels in 1..(bodyStats.totalPixels / 10))
            assertEquals(255, Color.alpha(bodyBake.bitmap!!.getPixel(1920, 1440)))
            assertEquals(0, Color.alpha(bodyBake.bitmap!!.getPixel(20, 20)))
            assertTrue("4K PNG file must exist on disk", File(bodyBake.outputPath!!).exists())

            // 2. Bake same 480px photo in Object mode via SAM 3.1
            val samBake = com.example.utils.CutoutSegmentationHelper.bakePhotoCutout(
                context = ctx,
                clipId = "clip_480_sam",
                uri = Uri.fromFile(smallPhotoFile),
                mediaType = "Photo",
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                feather = 0f,
                objectAdjust = 50f,
                customPoints = emptyList(),
                signature = "sig_480_sam",
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertTrue("SAM 3.1 Object 480px bake must succeed: ${samBake.errorMessage}", samBake.success)
            assertEquals("SAM 3.1 output width must be 4K (3840)", 3840, samBake.width)
            assertEquals("SAM 3.1 output height must be 4K (2880)", 2880, samBake.height)
            val samStats = CutoutFrameBaker.verifyRgbaTransparency(samBake.bitmap!!)
            assertTrue("SAM 3.1 Object 4K must keep solid interior, clean BG, and narrow soft edge", samStats.opaquePixels > 0 && samStats.transparentPixels > 0 && samStats.translucentPixels in 1..(samStats.totalPixels / 10))
            assertEquals(255, Color.alpha(samBake.bitmap!!.getPixel(1920, 1440)))
            assertEquals(0, Color.alpha(samBake.bitmap!!.getPixel(20, 20)))
        }
    }

    @Test
    fun `sam 3_1 cutout never recycles caller or cached preview bitmaps and prevents createBitmap crash`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            com.example.utils.CutoutSegmentationHelper.clearAspectRatioCache(null)
            MediaPipeCutoutEngine.clearPreviewCaches()
            val samBackend = object : SyntheticSam2Backend() {
                override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
                    assertFalse("Backend must never receive an already-recycled bitmap", bitmap.isRecycled)
                    return super.encodeImage(bitmap)
                }
            }
            installSyntheticSam2Hooks(backend = samBackend)

            val srcBmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(25, 35, 50))
                c.drawCircle(160f, 160f, 80f, Paint().apply { color = Color.rgb(220, 60, 45) })
            }
            val photoFile = createDummyPhotoFile(ctx, "no_recycle_regression.jpg", srcBmp)
            val uri = Uri.fromFile(photoFile)

            // Repeated yellow preview + processed frame calls (simulating slider / mode switches)
            val prev1 = com.example.utils.CutoutSegmentationHelper.generateYellowHighlightPreview(
                context = ctx,
                uri = uri,
                mediaType = "Photo",
                timestampSecs = 0f,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                anchorX = 0.5f,
                anchorY = 0.5f,
                objectAdjust = 49f,
                featherRadius = 0f,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull("Yellow highlight preview must succeed", prev1)

            val prev2 = com.example.utils.CutoutSegmentationHelper.getProcessedBitmapCached(
                context = ctx,
                uri = uri,
                mediaType = "Photo",
                timestampSecs = 0f,
                enableCutout = true,
                cutoutFeather = 0f,
                enableChroma = false,
                chromaKeyColorInt = Color.GREEN,
                chromaThreshold = 50f,
                chromaFeather = 15f,
                chromaSpill = 20f,
                cutoutTargetMode = MediaPipeCutoutEngine.TARGET_BODY,
                cutoutAnchorX = 0.5f,
                cutoutAnchorY = 0.5f,
                cutoutObjectAdjust = 49f,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull("Processed preview bitmap must not fail on cached raw frame", prev2)
            assertFalse("Processed preview bitmap must stay unrecycled", prev2!!.isRecycled)

            // Caller source bitmap passed directly to 4K cutout must remain unrecycled
            val out4k = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                context = ctx,
                sourceBitmap = srcBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 49f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertFalse("Caller srcBmp must remain alive after segmentAndApply4KCutout", srcBmp.isRecycled)
            assertNotNull("4K cutout bitmap must succeed", out4k.bitmap)
            val totalOut4k = out4k.width * out4k.height
            assertTrue("Expected narrow soft boundary translucency (was ${out4k.translucentPixels}/$totalOut4k)", out4k.translucentPixels in 1..(totalOut4k / 10))
            assertTrue("Must contain opaque foreground and transparent background", out4k.opaquePixels > 0 && out4k.transparentPixels > 0)
        }
    }

    @Test
    fun `sam 3_1 body and object modes segment real spiderman costumed subjects cleanly without corner contamination`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            installSyntheticSam2Hooks(
                proposals = SyntheticProposalSession(
                    carBox = Sam2BoxPrompt(1, 0.08f, 0.12f, 0.92f, 0.94f),
                    personBoxesPerCall = listOf(listOf(Sam2BoxPrompt(1, 0.08f, 0.12f, 0.92f, 0.94f)))
                )
            )

            fun resolveFixtureFile(name: String): File? {
                val candidates = listOf(
                    File("public/assets/aistudio/$name"),
                    File("../public/assets/aistudio/$name"),
                    File("../../public/assets/aistudio/$name")
                )
                return candidates.firstOrNull { it.exists() && it.length() > 0L }
            }

            val actionFile = resolveFixtureFile("Marvels-Spider-Man-4K-7-900x900_3c6cc518.jpg")
            val bustFile = resolveFixtureFile("images_de886073.jpeg")
            if (actionFile == null || bustFile == null) return@runBlocking

            // 1) Action Spider-Man photo (multi-color red/blue/white + outstretched hand + dark studio BG)
            val actionBmp = android.graphics.BitmapFactory.decodeFile(
                actionFile.absolutePath,
                android.graphics.BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )
            assertNotNull(actionBmp)
            val actionResult = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = actionBmp!!,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 49f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertTrue("Action Spider-Man coverage should match subject (${actionResult.coverageFraction})", actionResult.coverageFraction in 0.12f..0.75f)
            val aw = actionResult.width
            val ah = actionResult.height
            assertEquals("Top-left studio BG must be transparent", 0, actionResult.alphaMask[(0.04f * ah).toInt() * aw + (0.04f * aw).toInt()].toInt() and 0xFF)
            assertEquals("Top-right studio BG must be transparent", 0, actionResult.alphaMask[(0.04f * ah).toInt() * aw + (0.96f * aw).toInt()].toInt() and 0xFF)
            assertEquals("Chest emblem core must be solid opaque", 255, actionResult.alphaMask[(0.44f * ah).toInt() * aw + (0.48f * aw).toInt()].toInt() and 0xFF)
            assertEquals("Masked head must be solid opaque", 255, actionResult.alphaMask[(0.27f * ah).toInt() * aw + (0.49f * aw).toInt()].toInt() and 0xFF)
            val actionTranslucent = actionResult.alphaMask.count { (it.toInt() and 0xFF) in 1..254 }
            assertTrue("Expected clean soft boundary (<12% translucent, was $actionTranslucent/${actionResult.alphaMask.size})", actionTranslucent <= (actionResult.alphaMask.size * 0.12f).toInt())

            // 2) Close-up bust Spider-Man photo (shoulders touch bottom corners + glowing white eyes)
            val bustBmp = android.graphics.BitmapFactory.decodeFile(
                bustFile.absolutePath,
                android.graphics.BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )
            assertNotNull(bustBmp)
            val bustResult = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = bustBmp!!,
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 49f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            val bw = bustResult.width
            val bh = bustResult.height
            assertTrue("Bust Spider-Man coverage must capture full bust (${bustResult.coverageFraction})", bustResult.coverageFraction in 0.25f..0.75f)
            assertEquals("Top-left bokeh BG must be transparent", 0, bustResult.alphaMask[(0.05f * bh).toInt() * bw + (0.05f * bw).toInt()].toInt() and 0xFF)
            assertEquals("Top-right bokeh BG must be transparent", 0, bustResult.alphaMask[(0.05f * bh).toInt() * bw + (0.95f * bw).toInt()].toInt() and 0xFF)
            assertEquals("Center mask must be solid opaque", 255, bustResult.alphaMask[(0.50f * bh).toInt() * bw + (0.50f * bw).toInt()].toInt() and 0xFF)
            assertEquals("Glowing left eye must be preserved opaque", 255, bustResult.alphaMask[(0.49f * bh).toInt() * bw + (0.37f * bw).toInt()].toInt() and 0xFF)

            // 3) 4K cutout on real Spider-Man action photo must output 11MP-capped soft-matted alpha with clean borders
            val (exp4KW, exp4KH) = com.example.utils.HighResCutoutMatting.computeTarget4KDimensions(actionBmp.width, actionBmp.height)
            val action4K = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                context = ctx,
                sourceBitmap = actionBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 49f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull("4K Spider-Man cutout bitmap must succeed", action4K.bitmap)
            assertEquals(exp4KW, action4K.width)
            assertEquals(exp4KH, action4K.height)
            val total4kPx = action4K.width * action4K.height
            assertTrue("4K cutout should produce narrow soft anti-aliased edges (was ${action4K.translucentPixels}/$total4kPx)", action4K.translucentPixels in 1..(total4kPx / 10))
            assertEquals(0, Color.alpha(action4K.bitmap!!.getPixel(60, 60)))
            assertEquals(255, Color.alpha(action4K.bitmap!!.getPixel((0.48f * action4K.width).toInt(), (0.44f * action4K.height).toInt())))
        }
    }

    @Test
    fun `bilateral edge refinement preserves sharp boundary and non-square 4K dense selection preserves fine curves`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            installSyntheticSam2Hooks()

            // 1. Create a 512x512 crisp circle (true radius = 110px) on distinct studio background
            val w = 512
            val h = 512
            val cx = w / 2f
            val cy = h / 2f
            val trueR = 110f
            val circleBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(26, 74, 122))
                c.drawCircle(cx, cy, trueR, Paint().apply {
                    color = Color.rgb(228, 66, 36)
                    isAntiAlias = false
                })
            }

            val refined = MediaPipeCutoutEngine.segmentFrameMask(
                context = ctx,
                sourceBitmap = circleBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 50f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )

            assertEquals("Interior foreground must remain 255", 255, refined.alphaMask[256 * w + 256].toInt() and 0xFF)
            assertEquals("True edge inner side (r=95) must remain 255", 255, refined.alphaMask[256 * w + (256 + 95)].toInt() and 0xFF)
            assertEquals("Exterior background (r=135) must remain 0", 0, refined.alphaMask[256 * w + (256 + 135)].toInt() and 0xFF)

            // 2. Non-square 960x480 Object mode must preserve crisp aspect-preserving 4K cutout
            val wideBmp = Bitmap.createBitmap(960, 480, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(18, 32, 48))
                c.drawOval(260f, 80f, 700f, 400f, Paint().apply {
                    color = Color.rgb(240, 185, 50)
                    isAntiAlias = false
                })
            }
            val wideCut = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                context = ctx,
                sourceBitmap = wideBmp,
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 0f,
                objectAdjust = 50f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull(wideCut.bitmap)
            assertEquals(3840, wideCut.width)
            assertEquals(1920, wideCut.height)
            assertTrue("Wide 4K cutout should produce narrow soft edge anti-aliasing", wideCut.translucentPixels in 1..((wideCut.width * wideCut.height) / 10))
            assertEquals(255, Color.alpha(wideCut.bitmap!!.getPixel(1920, 960)))
            assertEquals("Outside top boundary must stay clean transparent", 0, Color.alpha(wideCut.bitmap!!.getPixel(1920, 220)))
        }
    }

    @Test
    fun `photo preview shares neural inference with 4K prewarm and instant cutout apply serves from RAM immediately`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutSegmentationHelper.clearAspectRatioCache(null)
            CutoutFrameBaker.clearAllCache(ctx)

            val imgFile = java.io.File(ctx.cacheDir, "instant_prewarm_test_${System.currentTimeMillis()}.png")
            val srcBmp = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(16, 40, 80))
                c.drawCircle(240f, 240f, 110f, Paint().apply { color = Color.rgb(230, 80, 40) })
            }
            java.io.FileOutputStream(imgFile).use { fos ->
                srcBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            val uri = Uri.fromFile(imgFile)

            val samBackend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = samBackend)

            // 1. Yellow preview runs SAM 3.1 once
            val yellow = CutoutSegmentationHelper.generateYellowHighlightPreview(
                context = ctx,
                uri = uri,
                mediaType = "Photo",
                timestampSecs = 0f,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                anchorX = 0.5f,
                anchorY = 0.5f,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull(yellow)
            val encodeCountAfterPreview = samBackend.encodeImageCalls
            assertTrue("SAM 3.1 must run during preview", encodeCountAfterPreview >= 1)

            val clipId = "clip_instant_1"
            val sig = CutoutFrameBaker.buildCutoutSignature(
                clipId = clipId,
                uriString = uri.toString(),
                sourceOffsetSecs = 0f,
                durationSecs = 4f,
                speedMultiplier = 1f,
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                feather = 0f,
                objectAdjust = 50f,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )

            // 2. Pre-warm reuses preview's neural mask in RAM (encodeImageCalls stays unchanged) and populates 4K result in RAM
            val prewarmed = CutoutSegmentationHelper.prewarmPhotoCutout(
                context = ctx,
                clipId = clipId,
                uri = uri,
                mediaType = "Photo",
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                feather = 0f,
                objectAdjust = 50f,
                customPoints = emptyList(),
                signature = sig,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            val (expW, expH) = com.example.utils.HighResCutoutMatting.computeTarget4KDimensions(480, 480)
            assertTrue(prewarmed.success)
            assertEquals(expW, prewarmed.width)
            assertEquals(expH, prewarmed.height)
            assertEquals("4K pre-warm must reuse neural mask without re-running model", encodeCountAfterPreview, samBackend.encodeImageCalls)
            assertNotNull(CutoutSegmentationHelper.getPrewarmedPhotoCutout(sig))
            assertTrue(CutoutFrameBaker.hasBakedManifest(ctx, clipId, sig))

            // 3. Instant apply hits RAM cache immediately and triggers async disk save without re-running model
            val instant = CutoutSegmentationHelper.executeInstantPhotoCutout(
                context = ctx,
                clipId = clipId,
                uri = uri,
                mediaType = "Photo",
                targetMode = MediaPipeCutoutEngine.TARGET_BODY,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                feather = 0f,
                objectAdjust = 50f,
                customPoints = emptyList(),
                signature = sig,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertTrue(instant.success)
            assertEquals("Instant cutout apply must not re-run model", encodeCountAfterPreview, samBackend.encodeImageCalls)
            assertNotNull(CutoutFrameBaker.loadBakedPhotoCutout(ctx, clipId, sig))
            CutoutFrameBaker.awaitPendingPhotoDiskSave(clipId, sig)
            assertTrue("Background disk persistence must complete cleanly", CutoutFrameBaker.hasBakedManifest(ctx, clipId, sig))
        }
    }

    @Test
    fun `fast guided filter erode feather strips background halo and keeps deep background clean`() {
        val w = 96
        val h = 96
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(20, 175, 225)) // cyan background
            c.drawRect(28f, 28f, 68f, 68f, Paint().apply {
                color = Color.rgb(225, 45, 35) // red subject
                isAntiAlias = false
            })
        }
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        // Coarse mask inflated by 3px exterior halo around true red square (25..70 instead of 28..68)
        val prob = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                prob[y * w + x] = when {
                    x in 30..65 && y in 30..65 -> 0.96f
                    x in 25..70 && y in 25..70 -> 0.56f
                    else -> 0.04f
                }
            }
        }
        val refined = FloatArray(w * h)
        com.example.utils.HighResCutoutMatting.refineBoundaryProbabilities(
            prob = prob,
            srcPixels = px,
            outProb = refined,
            w = w,
            h = h,
            featherRadius = 0f
        )

        assertTrue("Deep foreground center must stay >= 0.99f", refined[48 * w + 48] >= 0.99f)
        assertTrue("Deep exterior corner must stay <= 0.01f", refined[6 * w + 6] <= 0.01f)
        // Outer halo pixel at x=25, y=48 (3px outside subject) must be attenuated well below threshold
        assertTrue("Halo pixel 3px outside true boundary must be eroded/attenuated (was ${refined[48 * w + 25]})", refined[48 * w + 25] < 0.45f)
    }

    @Test
    fun `edge color decontamination removes background spill halo on translucent boundary pixels`() {
        val w = 64
        val h = 64
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        val maskBytes = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (x < 28) {
                    px[idx] = Color.rgb(230, 35, 30) // pure red subject
                    maskBytes[idx] = 255.toByte()
                } else if (x in 28..31) {
                    // Simulated mixed edge pixel contaminated by 60% cyan BG spill (should become redder after decontamination!)
                    px[idx] = Color.rgb(95, 160, 175)
                    maskBytes[idx] = 128.toByte()
                } else {
                    px[idx] = Color.rgb(0, 225, 240) // bright cyan background
                    maskBytes[idx] = 0
                }
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)

        val maskRes = MediaPipeCutoutEngine.SegmentationMaskResult(
            width = w,
            height = h,
            alphaMask = maskBytes,
            centroidX = 0.25f,
            centroidY = 0.5f,
            coverageFraction = 0.46f,
            usedMediaPipeModel = false
        )
        val decontamBmp = MediaPipeCutoutEngine.applyMaskToBitmap(bmp, maskRes, MediaPipeCutoutEngine.ACTION_KEEP_OBJECT)
        val rimColor = decontamBmp.getPixel(29, 32)
        val outA = Color.alpha(rimColor)
        val outR = Color.red(rimColor)
        val outB = Color.blue(rimColor)
        assertTrue("Rim alpha must remain translucent ($outA)", outA in 60..200)
        assertTrue("Decontaminated rim red ($outR) must exceed blue ($outB) after removing cyan BG spill", outR > outB)
    }

    @Test
    fun `optical flow keyframe propagation tracks moving subject and temporal EMA smooths with scene cut guard`() {
        val w = 96
        val h = 96
        val frame0 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(20, 25, 35))
            c.drawRect(24f, 24f, 52f, 52f, Paint().apply { color = Color.rgb(240, 200, 60) })
        }
        val frame1 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(20, 25, 35))
            c.drawRect(30f, 28f, 58f, 56f, Paint().apply { color = Color.rgb(240, 200, 60) })
        }
        val prob0 = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 24..51 && y in 24..51) 0.96f else 0.02f
        }
        val luma0 = com.example.utils.CutoutOpticalFlowTracker.extractCompactLuma(frame0)
        val (warpedProb, highConf) = com.example.utils.CutoutOpticalFlowTracker.propagateAndRefineFrameMask(
            prevLuma = luma0,
            prevProb = prob0,
            currBitmap = frame1,
            featherRadius = 0f
        )
        assertTrue("Optical flow tracking across modest motion must report high confidence", highConf)
        // New shifted center (44, 42) must stay foreground; vacated left edge (24, 38) must drop!
        assertTrue("Moved subject center must stay foreground (${warpedProb[42 * w + 44]})", warpedProb[42 * w + 44] > 0.70f)
        assertTrue("Vacated original edge should drop (${warpedProb[38 * w + 24]})", warpedProb[38 * w + 24] < 0.45f)

        // Temporal EMA check (0.6*prev + 0.4*curr) + Scene Cut snap check
        val prevA = ByteArray(100) { 100.toByte() }
        val currA = ByteArray(100) { 200.toByte() }
        val emaA = com.example.utils.CutoutOpticalFlowTracker.applyTemporalEmaBytes(prevA, currA, prevWeight = 0.6f)
        assertEquals("0.6 * 100 + 0.4 * 200 must equal 140", 140, emaA[0].toInt() and 0xFF)

        val scenePrev = ByteArray(100) { 0 }
        val sceneCurr = ByteArray(100) { 255.toByte() }
        val snapped = com.example.utils.CutoutOpticalFlowTracker.applyTemporalEmaBytes(scenePrev, sceneCurr, prevWeight = 0.6f)
        assertEquals("Full scene cut (>45% flip) must snap directly to current mask", 255, snapped[0].toInt() and 0xFF)
    }

    @Test
    fun `cutout frame baker skips SAM inference on inter-frames using optical flow propagation`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val backend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = backend)
            CutoutFrameBaker.clearAllCache(ctx)
            CutoutFrameBaker.forceKeyframeTrackingForTest = true
            try {
                val vidFile = createDummyVideoFile(ctx, "keyframe_skip_14f.mp4")
                registerSyntheticCutoutVideo(vidFile, width = 128, height = 128, fps = 10, frameCount = 14)

                val result = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_kf_14f",
                    uri = Uri.fromFile(vidFile),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 1.4f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.5f,
                    anchorY = 0.5f,
                    feather = 0f,
                    objectAdjust = 50f,
                    signature = "sig_kf_14f",
                    isSessionValid = { true },
                    onProgress = { _, _, _ -> },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )

                assertTrue("Bake must succeed: ${result.errorMessage}", result.success)
                assertEquals(14, result.bakedFrames)
                // 14 frames with KEYFRAME_INTERVAL=12 -> only frames 0 and 12 invoke SAM encoder (2 calls vs 14)!
                assertEquals(
                    "Optical-flow keyframe skip must run SAM encoder only on keyframes 0 and 12",
                    2,
                    backend.encodeImageCalls
                )
                val frame7 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_kf_14f", "sig_kf_14f", 0.7f, 0f, 10f)
                assertNotNull("Inter-frame 7 baked via optical flow must decode cleanly", frame7)
                assertEquals(0, Color.alpha(frame7!!.getPixel(4, 4)))
            } finally {
                CutoutFrameBaker.forceKeyframeTrackingForTest = false
            }
        }
    }

    @Test
    fun `cleanMask removes stray foreground blobs and fills small interior holes while preserving exterior background`() {
        val w = 64
        val h = 64
        val probs = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                // Interior missing 3x3 hole inside main square (simulating logo/eye/button drop-out)
                x in 30..32 && y in 30..32 -> 0.05f
                // Main foreground subject (20..44 x 20..44)
                x in 20..44 && y in 20..44 -> 0.96f
                // Small disconnected stray FG speck in background (3x3 at corner)
                x in 4..6 && y in 4..6 -> 0.95f
                else -> 0.02f
            }
        }
        val cleaned = com.example.utils.HighResCutoutMatting.cleanMaskProbabilities(probs, w, h)
        assertEquals("Small stray FG noise blob must be pruned to 0", 0f, cleaned[5 * w + 5], 0.01f)
        assertEquals("Small enclosed interior hole must be filled to 1", 1f, cleaned[31 * w + 31], 0.01f)
        assertTrue("Exterior border background must stay <= 0.05", cleaned[1 * w + 1] <= 0.05f)
        assertTrue("Main foreground interior must stay >= 0.9", cleaned[25 * w + 25] >= 0.9f)
    }

    @Test
    fun `computeOptimalCutoutBatchSize picks up to 30 and batch video bake emits 30 frame milestone jumps`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val backend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = backend)
            CutoutFrameBaker.clearAllCache(ctx)

            val autoBatch = CutoutFrameBaker.computeOptimalCutoutBatchSize(ctx, frameWidth = 1080, frameHeight = 1920)
            assertTrue("Auto batch size must scale up to 30 frames (got $autoBatch)", autoBatch in 20..30)
            CutoutFrameBaker.batchSizeOverrideForTest = 50
            assertEquals("Batch ceiling must stay capped at 30 frames", 30, CutoutFrameBaker.computeOptimalCutoutBatchSize(ctx, 1080, 1920))

            val vidFile = createDummyVideoFile(ctx, "batch_30f.mp4")
            registerSyntheticCutoutVideo(vidFile, width = 128, height = 128, fps = 30, frameCount = 30)

            // Test batch size 20 -> milestone progress jumps 0 -> 20 -> 30
            CutoutFrameBaker.forceKeyframeTrackingForTest = true
            CutoutFrameBaker.batchSizeOverrideForTest = 20
            val reported20 = mutableListOf<Int>()
            try {
                val res20 = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_batch_20",
                    uri = Uri.fromFile(vidFile),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 30f / 30f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.5f,
                    anchorY = 0.5f,
                    feather = 0f,
                    objectAdjust = 50f,
                    signature = "sig_batch_20",
                    isSessionValid = { true },
                    onProgress = { done, _, _ -> reported20.add(done) },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("20-batch video bake must succeed: ${res20.errorMessage}", res20.success)
                assertEquals(30, res20.bakedFrames)
                assertEquals(listOf(0, 20, 30), reported20)

                // Test batch size 30 -> single simultaneous 30-frame milestone jump 0 -> 30
                CutoutFrameBaker.batchSizeOverrideForTest = 30
                val reported30 = mutableListOf<Int>()
                val res30 = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_batch_30",
                    uri = Uri.fromFile(vidFile),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 30f / 30f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.5f,
                    anchorY = 0.5f,
                    feather = 0f,
                    objectAdjust = 50f,
                    signature = "sig_batch_30",
                    isSessionValid = { true },
                    onProgress = { done, _, _ -> reported30.add(done) },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("30-batch video bake must succeed: ${res30.errorMessage}", res30.success)
                assertEquals(30, res30.bakedFrames)
                assertEquals(listOf(0, 30), reported30)
                val f29 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_batch_30", "sig_batch_30", 29f / 30f, 0f, 30f)
                assertNotNull("Frame 29 baked in simultaneous 30-frame batch must exist", f29)
            } finally {
                CutoutFrameBaker.batchSizeOverrideForTest = null
                CutoutFrameBaker.forceKeyframeTrackingForTest = false
            }
        }
    }

    @Test
    fun `custom mode tracks multiple sideways moving objects without re-prompting static frame 0 points`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutSegmentationHelper.clearAspectRatioCache(null)
            CutoutFrameBaker.clearAllCache(ctx)

            val explicitPromptCalls = mutableListOf<Int>()
            val backend = object : SyntheticSam2Backend() {
                override fun decodeMask(
                    feats0: FloatArray,
                    feats1: FloatArray,
                    feats2Cond: FloatArray,
                    points: FloatArray,
                    labels: IntArray,
                    numPoints: Int,
                    objectId: Int
                ): Sam2DecodedMask {
                    if (numPoints > 0 && labels[0] != -1) {
                        explicitPromptCalls.add(objectId)
                    }
                    return super.decodeMask(feats0, feats1, feats2Cond, points, labels, numPoints, objectId)
                }
            }
            installSyntheticSam2Hooks(backend = backend)

            val w = 160
            val h = 120
            fun buildTwoMovingObjectsFrame(shiftXRatio: Float): Bitmap {
                return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    val c = Canvas(this)
                    c.drawColor(Color.rgb(24, 30, 42))
                    // Object 1: bright coral disc starts at x=0.22 and moves sideways right
                    c.drawCircle((0.22f + shiftXRatio) * w, 0.50f * h, 16f, Paint().apply {
                        color = Color.rgb(240, 75, 65)
                        isAntiAlias = false
                    })
                    // Object 2: bright emerald disc starts at x=0.58 and moves sideways right
                    c.drawCircle((0.58f + shiftXRatio) * w, 0.50f * h, 16f, Paint().apply {
                        color = Color.rgb(45, 220, 110)
                        isAntiAlias = false
                    })
                }
            }

            // 30fps clip where Frame 1 is at 0.0333s (previously triggered <= 0.04s static re-prompt bug!)
            val vidFile = createDummyVideoFile(ctx, "moving_multi_custom_30fps.mp4")
            registerSyntheticCutoutVideo(vidFile, width = w, height = h, fps = 30, frameCount = 6) { idx ->
                buildTwoMovingObjectsFrame(idx * 0.06f)
            }
            val uri = Uri.fromFile(vidFile)

            // Both custom objects tapped at Frame 0 (frameTimeSecs = 0f)
            val customPts = listOf(
                com.example.ui.screens.CutoutPromptPoint(id = "o1", objectId = 1, normX = 0.22f, normY = 0.50f, isPositive = true, frameTimeSecs = 0f),
                com.example.ui.screens.CutoutPromptPoint(id = "o2", objectId = 2, normX = 0.58f, normY = 0.50f, isPositive = true, frameTimeSecs = 0f)
            )

            // 1. Live yellow highlight scrubbing from 0.0s -> 0.067s -> 0.133s must follow moved positions
            CutoutSegmentationHelper.generateYellowHighlightPreview(
                context = ctx,
                uri = uri,
                mediaType = "Video",
                timestampSecs = 0.0f,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                anchorX = 0.58f,
                anchorY = 0.50f,
                customPoints = customPts,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            explicitPromptCalls.clear()
            val previewMid = CutoutSegmentationHelper.generateYellowHighlightPreview(
                context = ctx,
                uri = uri,
                mediaType = "Video",
                timestampSecs = 4f / 30f,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                anchorX = 0.58f,
                anchorY = 0.50f,
                customPoints = customPts,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull("Scrubbed live preview must return highlight bitmap", previewMid)
            assertTrue("Scrubbing forward at 30fps must NOT re-prompt static frame-0 coordinates (calls=$explicitPromptCalls)", explicitPromptCalls.isEmpty())
            // At frame 4 (shift = 0.24): Obj1 is at x=0.46, Obj2 is at x=0.82; vacated x=0.22 must NOT stay highlighted
            assertTrue("Moved Obj1 center in live preview must stay highlighted", Color.alpha(previewMid!!.getPixel((0.46f * w).toInt(), (0.50f * h).toInt())) > 0)
            assertTrue("Moved Obj2 center in live preview must stay highlighted", Color.alpha(previewMid.getPixel((0.82f * w).toInt(), (0.50f * h).toInt())) > 0)
            assertEquals("Vacated Frame-0 Obj1 spot must be unhighlighted in live preview", 0, Color.alpha(previewMid.getPixel((0.22f * w).toInt(), (0.50f * h).toInt())))

            // 2. Full video bake with foreground-aware flow gating tracks BOTH moving objects and never re-prompts Frame 1
            explicitPromptCalls.clear()
            CutoutFrameBaker.forceKeyframeTrackingForTest = true
            try {
                val bakeRes = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_multi_move",
                    uri = uri,
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 6f / 30f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.58f,
                    anchorY = 0.50f,
                    feather = 0f,
                    objectAdjust = 50f,
                    customPoints = customPts,
                    signature = "sig_multi_move",
                    isSessionValid = { true },
                    onProgress = { _, _, _ -> },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("Moving multi-object bake must succeed: ${bakeRes.errorMessage}", bakeRes.success)
                assertEquals(6, bakeRes.bakedFrames)
                // Only Frame 0 should have received explicit prompt for objId 1 & 2 (plus optional flow recovery on shifted coords, NOT static)
                val bakedFrame4 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_multi_move", "sig_multi_move", 4f / 30f, 0f, 30f)
                assertNotNull("Baked Frame 4 must load", bakedFrame4)
                assertTrue("Moved Obj1 at x=0.46 must be foreground on Frame 4", Color.alpha(bakedFrame4!!.getPixel((0.46f * w).toInt(), (0.50f * h).toInt())) >= 200)
                assertTrue("Moved Obj2 at x=0.82 must be foreground on Frame 4", Color.alpha(bakedFrame4.getPixel((0.82f * w).toInt(), (0.50f * h).toInt())) >= 200)
                assertEquals("Vacated Frame-0 Obj1 spot at x=0.22 must be transparent on Frame 4", 0, Color.alpha(bakedFrame4.getPixel((0.22f * w).toInt(), (0.50f * h).toInt())))
                assertEquals("Vacated Frame-0 Obj2 spot at x=0.58 must be transparent on Frame 4", 0, Color.alpha(bakedFrame4.getPixel((0.58f * w).toInt(), (0.50f * h).toInt())))

                // 3. Mid-video anchor frame (t=0.2s -> frame 2 on 10fps 5-frame video) tracks forward AND backward
                val midVid = createDummyVideoFile(ctx, "moving_mid_anchor.mp4")
                registerSyntheticCutoutVideo(midVid, width = w, height = h, fps = 10, frameCount = 5) { idx ->
                    buildTwoMovingObjectsFrame(idx * 0.05f)
                }
                val midPts = listOf(
                    com.example.ui.screens.CutoutPromptPoint(id = "m1", objectId = 1, normX = 0.32f, normY = 0.50f, isPositive = true, frameTimeSecs = 0.2f),
                    com.example.ui.screens.CutoutPromptPoint(id = "m2", objectId = 2, normX = 0.68f, normY = 0.50f, isPositive = true, frameTimeSecs = 0.2f)
                )
                val midBake = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_mid_anchor",
                    uri = Uri.fromFile(midVid),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 0.5f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.68f,
                    anchorY = 0.50f,
                    feather = 0f,
                    objectAdjust = 50f,
                    customPoints = midPts,
                    signature = "sig_mid_anchor",
                    isSessionValid = { true },
                    onProgress = { _, _, _ -> },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("Mid-video anchor bake must succeed: ${midBake.errorMessage}", midBake.success)
                assertEquals(5, midBake.bakedFrames)
                val backFrame0 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_mid_anchor", "sig_mid_anchor", 0.0f, 0f, 10f)
                val fwdFrame4 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_mid_anchor", "sig_mid_anchor", 0.4f, 0f, 10f)
                assertNotNull("Backward-tracked Frame 0 must exist", backFrame0)
                assertNotNull("Forward-tracked Frame 4 must exist", fwdFrame4)
                assertTrue("Backward Frame 0 must track Obj1 at x=0.22", Color.alpha(backFrame0!!.getPixel((0.22f * w).toInt(), (0.50f * h).toInt())) >= 200)
                assertTrue("Forward Frame 4 must track Obj2 at x=0.78", Color.alpha(fwdFrame4!!.getPixel((0.78f * w).toInt(), (0.50f * h).toInt())) >= 200)
            } finally {
                CutoutFrameBaker.forceKeyframeTrackingForTest = false
            }
        }
    }

    @Test
    fun `canvas layer zoom corner and edge handles classify borders accurately and scale rotated layers cleanly`() {
        // Layer box: left=100, top=100, right=300, bottom=300 (center 200,200)
        assertEquals(
            LayerZoomHandle.TOP_LEFT,
            classifyLayerZoomHitTarget(105f, 106f, 100f, 100f, 300f, 300f, cornerSlopPx = 28f, edgeSlopPx = 18f)
        )
        assertEquals(
            LayerZoomHandle.BOTTOM_RIGHT,
            classifyLayerZoomHitTarget(296f, 294f, 100f, 100f, 300f, 300f, cornerSlopPx = 28f, edgeSlopPx = 18f)
        )
        assertEquals(
            LayerZoomHandle.RIGHT_EDGE,
            classifyLayerZoomHitTarget(298f, 200f, 100f, 100f, 300f, 300f, cornerSlopPx = 28f, edgeSlopPx = 18f)
        )
        assertEquals(
            LayerZoomHandle.TOP_EDGE,
            classifyLayerZoomHitTarget(200f, 104f, 100f, 100f, 300f, 300f, cornerSlopPx = 28f, edgeSlopPx = 18f)
        )
        // Interior stays null so 1-finger move & 2-finger pinch gestures pass straight through
        assertEquals(
            null,
            classifyLayerZoomHitTarget(200f, 200f, 100f, 100f, 300f, 300f, cornerSlopPx = 28f, edgeSlopPx = 18f)
        )

        // Corner drag out doubles scale (from radius 100 -> 200)
        val scaledCornerOut = computeLayerZoomScale(
            handle = LayerZoomHandle.BOTTOM_RIGHT,
            startScale = 1.0f,
            layerCenterCanvasX = 200f,
            layerCenterCanvasY = 200f,
            drawRotationDeg = 0f,
            startCanvasPos = Offset(270f, 270f),
            curCanvasPos = Offset(340f, 340f)
        )
        assertEquals(2.0f, scaledCornerOut, 0.05f)

        // Right edge drag out while rotated 45 deg
        val scaledEdge45 = computeLayerZoomScale(
            handle = LayerZoomHandle.RIGHT_EDGE,
            startScale = 1.0f,
            layerCenterCanvasX = 200f,
            layerCenterCanvasY = 200f,
            drawRotationDeg = 45f,
            startCanvasPos = Offset(270.7f, 270.7f),
            curCanvasPos = Offset(341.4f, 341.4f)
        )
        assertEquals(2.0f, scaledEdge45, 0.05f)

        // Clamp upper & lower bounds
        val clampedHigh = computeLayerZoomScale(
            handle = LayerZoomHandle.RIGHT_EDGE,
            startScale = 3.0f,
            layerCenterCanvasX = 200f,
            layerCenterCanvasY = 200f,
            drawRotationDeg = 0f,
            startCanvasPos = Offset(300f, 200f),
            curCanvasPos = Offset(900f, 200f)
        )
        assertEquals(4.0f, clampedHigh, 0.01f)

        val clampedLow = computeLayerZoomScale(
            handle = LayerZoomHandle.TOP_EDGE,
            startScale = 0.5f,
            layerCenterCanvasX = 200f,
            layerCenterCanvasY = 200f,
            drawRotationDeg = 0f,
            startCanvasPos = Offset(200f, 100f),
            curCanvasPos = Offset(200f, 200f)
        )
        assertEquals(0.25f, clampedLow, 0.01f)
    }

    @Test
    fun `smoothly moving 30-frame video uses optical-flow interframe batch skipping instead of SAM on every frame`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutFrameBaker.clearAllCache(ctx)
            val backend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = backend)

            val w = 128
            val h = 128
            // Smooth 30fps motion across 30 frames
            val vidFile = createDummyVideoFile(ctx, "smooth_30f_flow.mp4")
            registerSyntheticCutoutVideo(vidFile, width = w, height = h, fps = 30, frameCount = 30) { idx ->
                val cx = (0.20f + idx * 0.012f) * w
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    val c = Canvas(this)
                    c.drawColor(Color.rgb(20, 26, 36))
                    c.drawCircle(cx, 0.50f * h, 18f, Paint().apply {
                        color = Color.rgb(235, 80, 65)
                        isAntiAlias = false
                    })
                }
            }

            // 1. Verify flat-interior propagation in estimateBlockFlow handles uniform moving circles cleanly
            val f0 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(20, 26, 36))
                c.drawCircle(0.35f * w, 0.50f * h, 24f, Paint().apply { color = Color.rgb(235, 80, 65); isAntiAlias = false })
            }
            val f1 = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(20, 26, 36))
                c.drawCircle(0.38f * w, 0.50f * h, 24f, Paint().apply { color = Color.rgb(235, 80, 65); isAntiAlias = false })
            }
            val l0 = com.example.utils.CutoutOpticalFlowTracker.extractCompactLuma(f0)
            val l1 = com.example.utils.CutoutOpticalFlowTracker.extractCompactLuma(f1)
            val flow01 = com.example.utils.CutoutOpticalFlowTracker.estimateBlockFlow(l0, l1)
            val centerBlockIdx = (flow01.blocksY / 2) * flow01.blocksX + ((0.38f * flow01.blocksX).toInt())
            assertTrue("Interior block of moving flat object must inherit rightward motion (dx=${flow01.dxPerBlock[centerBlockIdx]})", flow01.dxPerBlock[centerBlockIdx] > 0.01f)

            // 2. Verify 30-frame batch bake on smooth motion runs SAM only on keyframes (~3 vs 30) & completes 0 -> 30
            backend.encodeImageCalls = 0
            CutoutFrameBaker.forceKeyframeTrackingForTest = true
            CutoutFrameBaker.batchSizeOverrideForTest = 30
            val progressReports = mutableListOf<Int>()
            try {
                val customPts = listOf(
                    CutoutPromptPoint(id = "p1", objectId = 1, normX = 0.20f, normY = 0.50f, isPositive = true, frameTimeSecs = 0f)
                )
                val res = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_smooth_30f",
                    uri = Uri.fromFile(vidFile),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 30f / 30f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.20f,
                    anchorY = 0.50f,
                    feather = 0f,
                    objectAdjust = 50f,
                    customPoints = customPts,
                    signature = "sig_smooth_30f",
                    isSessionValid = { true },
                    onProgress = { done, _, _ -> progressReports.add(done) },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("30-frame smooth motion bake must succeed: ${res.errorMessage}", res.success)
                assertEquals(30, res.bakedFrames)
                assertEquals(listOf(0, 30), progressReports)
                assertTrue("30 frames with smooth motion should only invoke SAM encoder on keyframes (calls=${backend.encodeImageCalls})", backend.encodeImageCalls in 2..5)

                // Verify frame 10 (flow-warped interframe) accurately tracks moved center at x = 0.20 + 10*0.012 = 0.32
                val frame10 = CutoutFrameBaker.loadBakedFrame(ctx, "clip_smooth_30f", "sig_smooth_30f", 10f / 30f, 0f, 30f)
                assertNotNull(frame10)
                assertTrue("Optical-flow interframe 10 must keep moved object at x=0.32", Color.alpha(frame10!!.getPixel((0.32f * w).toInt(), (0.50f * h).toInt())) >= 200)
                assertEquals("Vacated frame-0 center at x=0.10 must remain transparent on frame 10", 0, Color.alpha(frame10.getPixel((0.10f * w).toInt(), (0.50f * h).toInt())))
            } finally {
                CutoutFrameBaker.batchSizeOverrideForTest = null
                CutoutFrameBaker.forceKeyframeTrackingForTest = false
            }
        }
    }

    @Test
    fun `high-res photo yellow highlight renders at 1440px and 4K matte preserves 1px hair filaments`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutSegmentationHelper.clearAspectRatioCache(null)
            CutoutFrameBaker.clearAllCache(ctx)
            installSyntheticSam2Hooks()

            // Verify 4K/8K target dimensions and 1440px photo highlight preview constant
            assertEquals(3840, com.example.utils.HighResCutoutMatting.PHOTO_CUTOUT_4K_LONG_EDGE)
            assertEquals(1440, CutoutSegmentationHelper.MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM)
            val (t8kW, t8kH) = com.example.utils.HighResCutoutMatting.computeTarget4KDimensions(7680, 4320)
            assertEquals(3840, t8kW)
            assertEquals(2160, t8kH)

            // 1. Verify high-res 1600x900 photo generates crisp 1440px yellow highlight (not 144p / 512px)
            val hiPhoto = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(22, 34, 48))
                c.drawCircle(800f, 450f, 220f, Paint().apply { color = Color.rgb(240, 190, 150) })
            }
            val photoFile = createDummyPhotoFile(ctx, "hi_res_8k_preview.png", hiPhoto)
            val yellow = CutoutSegmentationHelper.generateYellowHighlightPreview(
                context = ctx,
                uri = Uri.fromFile(photoFile),
                mediaType = "Photo",
                timestampSecs = 0f,
                targetMode = MediaPipeCutoutEngine.TARGET_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                maxPreviewDim = CutoutSegmentationHelper.MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM,
                cutoutEngine = MediaPipeCutoutEngine.ENGINE_SAM3_1
            )
            assertNotNull("High-res yellow highlight must be generated", yellow)
            assertTrue(
                "High-res photo highlight must render >= 1280px wide instead of 512px (was ${yellow!!.width}x${yellow.height})",
                yellow.width >= 1280
            )

            // 2. Verify 1px dark hair strands protruding from boundary into bright background keep alpha >= 160
            val w = 128
            val h = 128
            val hairSrc = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(235, 240, 245)) // bright sky background
                // Solid subject head/torso on left (x in 0..64)
                c.drawRect(0f, 0f, 64f, h.toFloat(), Paint().apply {
                    color = Color.rgb(28, 20, 18)
                    isAntiAlias = false
                })
                // 1px dark hair strands extending out at y=40, y=64, y=88 across x=65..74
                val hairPaint = Paint().apply {
                    color = Color.rgb(28, 20, 18)
                    strokeWidth = 1f
                    isAntiAlias = false
                }
                c.drawLine(64f, 40f, 74f, 40f, hairPaint)
                c.drawLine(64f, 64f, 74f, 64f, hairPaint)
                c.drawLine(64f, 88f, 74f, 88f, hairPaint)
            }
            val mw = 32
            val mh = 32
            // Coarse 32x32 encoder grid blurs hair boundary (each cell = 4px)
            val coarseProbs = FloatArray(mw * mh) { idx ->
                val mx = idx % mw
                when {
                    mx <= 14 -> 0.99f
                    mx <= 17 -> 0.35f // boundary fringe spanning 1px hair strands
                    else -> 0.01f
                }
            }
            val outMatte = com.example.utils.HighResCutoutMatting.buildSharp4KCutoutBitmap(
                sourceBitmap = hairSrc,
                rawProbs = coarseProbs,
                maskW = mw,
                maskH = mh,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                objectAdjust = 50f,
                featherRadius = 0f,
                targetLongSide = 128
            )
            // Pixel on 1px hair strand at (68, 64) must remain clearly opaque, while sky at (68, 52) is cleared
            val strandAlpha = Color.alpha(outMatte.getPixel(68, 64))
            val skyAlpha = Color.alpha(outMatte.getPixel(68, 52))
            assertTrue("1px hair strand at (68, 64) must remain sharp and visible (alpha=$strandAlpha)", strandAlpha >= 150)
            assertTrue("Bright sky right next to 1px strand at (68, 52) must be cut cleanly (alpha=$skyAlpha)", skyAlpha <= 25)
        }
    }

    @Test
    fun `multi-scale ROI crop refinement runs zoomed SAM pass for compact subjects in high-res photos`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutSegmentationHelper.clearAspectRatioCache(null)
            CutoutFrameBaker.clearAllCache(ctx)
            val backend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = backend)

            // Compact subject (~14% of canvas) inside a 1400x1050 photo -> triggers Pass 2 ROI zoom pass
            val hiRes = Bitmap.createBitmap(1400, 1050, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.rgb(20, 28, 40))
                c.drawCircle(700f, 525f, 110f, Paint().apply { color = Color.rgb(245, 90, 75) })
            }
            val customPts = listOf(
                CutoutPromptPoint(id = "c1", objectId = 1, normX = 0.5f, normY = 0.5f, isPositive = true)
            )
            backend.encodeImageCalls = 0
            val res4k = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                context = ctx,
                sourceBitmap = hiRes,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                customPoints = customPts,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1,
                stableSourceKey = "roi_test_1400|-1"
            )
            assertNotNull("ROI-refined 4K photo cutout bitmap must succeed", res4k.bitmap)
            assertEquals(3840, res4k.bitmap!!.width)
            assertTrue(
                "High-res compact subject must run Pass 1 global + Pass 2 zoomed ROI encode (calls=${backend.encodeImageCalls})",
                backend.encodeImageCalls == 2
            )

            // Re-running with different feather slider hits cached ROI decoded logits without re-encoding
            backend.encodeImageCalls = 0
            val resFeather = MediaPipeCutoutEngine.segmentAndApply4KCutout(
                context = ctx,
                sourceBitmap = hiRes,
                targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                anchorX = 0.5f,
                anchorY = 0.5f,
                featherRadius = 6f,
                customPoints = customPts,
                engine = MediaPipeCutoutEngine.ENGINE_SAM3_1,
                stableSourceKey = "roi_test_1400|-1"
            )
            assertNotNull(resFeather.bitmap)
            assertEquals("Cached ROI mask must avoid re-running SAM encoder on slider tweak", 0, backend.encodeImageCalls)
        }
    }

    @Test
    fun `halo block motion jitter up to 10 percent does not disable 30-frame optical-flow skipping`() {
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            MediaPipeCutoutEngine.clearPreviewCaches()
            CutoutFrameBaker.clearAllCache(ctx)
            val backend = SyntheticSam2Backend()
            installSyntheticSam2Hooks(backend = backend)

            val w = 128
            val h = 128
            // Smooth moving object + subtle flickering highlight speck on object edge (triggers max block shift > 0.045 on 1 halo block while mean stays smooth)
            val vidFile = createDummyVideoFile(ctx, "jitter_halo_30f.mp4")
            registerSyntheticCutoutVideo(vidFile, width = w, height = h, fps = 30, frameCount = 30) { idx ->
                val cx = (0.30f + idx * 0.008f) * w
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    val c = Canvas(this)
                    c.drawColor(Color.rgb(20, 26, 36))
                    c.drawCircle(cx, 0.50f * h, 20f, Paint().apply {
                        color = Color.rgb(235, 85, 70)
                        isAntiAlias = false
                    })
                    // Alternating tiny edge glint inside halo block
                    val glintOffset = if (idx % 2 == 0) -6f else 6f
                    c.drawCircle(cx + glintOffset, 0.35f * h, 3f, Paint().apply {
                        color = Color.rgb(255, 250, 210)
                        isAntiAlias = false
                    })
                }
            }

            backend.encodeImageCalls = 0
            CutoutFrameBaker.forceKeyframeTrackingForTest = true
            CutoutFrameBaker.batchSizeOverrideForTest = 30
            try {
                val customPts = listOf(
                    CutoutPromptPoint(id = "j1", objectId = 1, normX = 0.30f, normY = 0.50f, isPositive = true, frameTimeSecs = 0f)
                )
                val res = CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = "clip_jitter_30f",
                    uri = Uri.fromFile(vidFile),
                    sourceOffsetSecs = 0f,
                    clipDurationSecs = 30f / 30f,
                    speedMultiplier = 1f,
                    targetMode = MediaPipeCutoutEngine.TARGET_CUSTOM,
                    actionMode = MediaPipeCutoutEngine.ACTION_KEEP_OBJECT,
                    anchorX = 0.30f,
                    anchorY = 0.50f,
                    feather = 0f,
                    objectAdjust = 50f,
                    customPoints = customPts,
                    signature = "sig_jitter_30f",
                    isSessionValid = { true },
                    onProgress = { _, _, _ -> },
                    engine = MediaPipeCutoutEngine.ENGINE_SAM3_1
                )
                assertTrue("Jitter-tolerant 30-frame bake must succeed: ${res.errorMessage}", res.success)
                assertEquals(30, res.bakedFrames)
                assertTrue(
                    "Edge glint jitter must still skip inter-frames via optical flow (calls=${backend.encodeImageCalls})",
                    backend.encodeImageCalls in 2..5
                )
            } finally {
                CutoutFrameBaker.batchSizeOverrideForTest = null
                CutoutFrameBaker.forceKeyframeTrackingForTest = false
            }
        }
    }
}
