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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CutoutPromptPoint
import com.example.ui.screens.CutoutSettingsView
import com.example.ui.screens.EditorCanvasView
import com.example.ui.screens.EditorTimelineSequencer
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.mapCutoutCanvasPointToNormalized
import com.example.ui.screens.mapCutoutNormalizedToCanvas
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.AndroidOrtSam2Backend
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.CutoutFrameBaker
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
        Sam2ModelManager.testArtifactsOverride = null
        Sam2ModelManager.customTransport = null
        CutoutFrameBaker.clearAllCache(ctx)
        File(ctx.filesDir, "ai_models").deleteRecursively()
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
    }

    /**
     * Stateful test implementation of the 5-graph SAM 2.1 backend that exercises real spatial/color
     * logit masks, 7-slot memory updates, memory attention conditioning, temporal pointer offsets,
     * multi-object tracking, and occlusion detection without requiring Android JNI `.so` libraries.
     */
    private class SyntheticSam2Backend(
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

        override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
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
            val boxes = if (personBoxesPerCall.isNotEmpty()) {
                personBoxesPerCall[min(bodyCallIdx++, personBoxesPerCall.size - 1)]
            } else {
                listOf(Sam2BoxPrompt(1, 0.30f, 0.15f, 0.70f, 0.85f))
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
        assertTrue("Missing SAM 2.1 models must throw Sam2ModelNotReadyException", threwMissing)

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
        assertEquals("efficienttam_ti_512_fp32_v8", Sam2ModelManager.MANIFEST_VERSION)
        val ids = Sam2ModelManager.REQUIRED_ARTIFACTS.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf(
            "vision_encoder",
            "prompt_encoder",
            "mask_decoder",
            "memory_encoder",
            "memory_attention",
            "maskmem_tpos_enc",
            "no_obj_ptr",
            "efficientdet_lite0",
            "selfie_multiclass"
        )))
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
}
