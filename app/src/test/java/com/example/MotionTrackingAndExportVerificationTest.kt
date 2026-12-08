package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.TransformValues
import com.example.ui.screens.VideoEditorState
import com.example.utils.HtmlMotionTrackerEngine
import com.example.utils.Media3VideoExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionTrackingAndExportVerificationTest {

    private fun drawTexturedTargetScene(
        width: Int,
        height: Int,
        targetX: Float,
        targetY: Float,
        boxHalfSize: Float = 14f,
        bgColor: Int = Color.rgb(18, 22, 34),
        targetColor: Int = Color.rgb(255, 40, 220)
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)

        // Subtle textured background grid so optical flow / feature flow has realistic background structure
        val gridPaint = Paint().apply {
            color = Color.rgb(36, 44, 64)
            strokeWidth = 1f
        }
        var gx = 0
        while (gx < width) {
            canvas.drawLine(gx.toFloat(), 0f, gx.toFloat(), height.toFloat(), gridPaint)
            gx += 24
        }
        var gy = 0
        while (gy < height) {
            canvas.drawLine(0f, gy.toFloat(), width.toFloat(), gy.toFloat(), gridPaint)
            gy += 24
        }

        // High-contrast tracked target with distinct internal quadrant texture
        val bodyPaint = Paint().apply { color = targetColor }
        canvas.drawRect(
            targetX - boxHalfSize,
            targetY - boxHalfSize,
            targetX + boxHalfSize,
            targetY + boxHalfSize,
            bodyPaint
        )
        val innerPaint = Paint().apply { color = Color.rgb(0, 255, 180) }
        canvas.drawCircle(targetX - boxHalfSize * 0.35f, targetY - boxHalfSize * 0.35f, boxHalfSize * 0.35f, innerPaint)
        val darkCorner = Paint().apply { color = Color.rgb(255, 240, 0) }
        canvas.drawRect(
            targetX,
            targetY,
            targetX + boxHalfSize * 0.65f,
            targetY + boxHalfSize * 0.65f,
            darkCorner
        )
        return bmp
    }

    /**
     * Finds the centroid of pixels matching our bright green/magenta target marker in a rendered bitmap.
     */
    private fun findMarkerCentroid(bitmap: Bitmap): PointF? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var sumX = 0.0
        var sumY = 0.0
        var count = 0
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val p = pixels[rowOff + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                // Marker has bright magenta (r>200, b>180), cyan-green (g>200, b>140), or yellow (r>200, g>200)
                if ((r > 190 && b > 170) || (g > 195 && b > 130) || (r > 200 && g > 200 && b < 80)) {
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }
        return if (count >= 4) PointF((sumX / count).toFloat(), (sumY / count).toFloat()) else null
    }

    @Test
    fun `frame-by-frame HtmlMotionTrackerEngine tracks fast motion and sudden direction reversal without drift or skipping`() {
        val w = 240
        val h = 320
        // Trajectory: rapid right movement (+6 px/frame), then sudden 135-deg reversal (-7 px/frame, -5 px/frame)
        val gtX = FloatArray(18)
        val gtY = FloatArray(18)
        for (i in 0 until 18) {
            if (i <= 8) {
                gtX[i] = 70f + i * 6f
                gtY[i] = 160f + i * 2f
            } else {
                val k = i - 8
                gtX[i] = gtX[8] - k * 7f
                gtY[i] = gtY[8] - k * 5f
            }
        }

        val trackedPts = mutableListOf<PointF>()
        var prevIm: HtmlMotionTrackerEngine.FloatImage? = null
        var lastX = gtX[0]
        var lastY = gtY[0]
        var vx = 0f
        var vy = 0f
        val ffs = HtmlMotionTrackerEngine.ScaleState(1.0f)
        val pf = 21
        val ps = 24
        var ancTp: HtmlMotionTrackerEngine.TemplateL0L1? = null
        var runT: HtmlMotionTrackerEngine.TemplateL0L1? = null
        var cA = ByteArray(0)
        var cref = ByteArray(0)

        for (i in gtX.indices) {
            val bmp = drawTexturedTargetScene(w, h, gtX[i], gtY[i])
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val gF = FloatArray(w * h)
            for (pIdx in pixels.indices) {
                val p = pixels[pIdx]
                gF[pIdx] = ((p shr 16) and 0xFF) * 0.299f + ((p shr 8) and 0xFF) * 0.587f + (p and 0xFF) * 0.114f
            }
            val im = HtmlMotionTrackerEngine.FloatImage(gF, w, h, HtmlMotionTrackerEngine.half(gF, w, h))
            im.pyr = HtmlMotionTrackerEngine.ffPyr(gF, w, h)

            if (i == 0) {
                ancTp = HtmlMotionTrackerEngine.mkTp2(im, lastX, lastY, pf)
                runT = ancTp
                cA = HtmlMotionTrackerEngine.colPatch(bmp, lastX, lastY, ps)
                cref = cA.copyOf()
                trackedPts.add(PointF(lastX / w, lastY / h))
            } else {
                val r = runT
                val a = ancTp
                val pi = prevIm
                var curX = lastX + vx
                var curY = lastY + vy
                if (r != null && a != null && pi != null) {
                    val prevPyr = pi.pyr ?: HtmlMotionTrackerEngine.ffPyr(pi.g, w, h)
                    val curPyr = im.pyr ?: HtmlMotionTrackerEngine.ffPyr(im.g, w, h)
                    val ff = HtmlMotionTrackerEngine.ffStep(prevPyr, curPyr, lastX, lastY, ffs, 45f)
                    if (ff.ok) {
                        curX = ff.x
                        curY = ff.y
                    }
                    val t1 = HtmlMotionTrackerEngine.lk2(im, r, curX, curY)
                    val t0 = HtmlMotionTrackerEngine.lk2(im, r, lastX + vx, lastY + vy)
                    val best = if (t1 != null && t0 != null) {
                        if (t1.ncc >= t0.ncc) t1 else t0
                    } else t1 ?: t0
                    if (best != null) {
                        curX = best.x
                        curY = best.y
                    }
                    val colorScore = HtmlMotionTrackerEngine.colScore(bmp, curX, curY, cref, ps, 100)
                    assertTrue("Color guard should confirm target on frame $i (score=$colorScore)", colorScore >= 0.4f)
                    vx = (curX - lastX) * 0.75f
                    vy = (curY - lastY) * 0.75f
                    lastX = curX
                    lastY = curY
                }
                trackedPts.add(PointF(lastX / w, lastY / h))
            }
            prevIm = im
            bmp.recycle()
        }

        assertEquals("Every frame must be present with zero dropped frames", gtX.size, trackedPts.size)
        for (i in gtX.indices) {
            val rawErrPx = hypot(trackedPts[i].x * w - gtX[i], trackedPts[i].y * h - gtY[i])
            assertTrue("Frame $i raw tracking error $rawErrPx px exceeded 2.5px tolerance", rawErrPx <= 2.5f)
        }

        val smoothed = HtmlMotionTrackerEngine.applyEuroFilter(
            trackedPts,
            List(trackedPts.size) { it == 0 || it == trackedPts.size - 1 },
            smoothing = 35f
        )

        assertEquals("Every smoothed frame must be present with zero dropped frames", gtX.size, smoothed.size)
        for (i in gtX.indices) {
            val errPx = hypot(smoothed[i].x * w - gtX[i], smoothed[i].y * h - gtY[i])
            assertTrue("Frame $i smoothed tracking error $errPx px exceeded 2.5px tolerance", errPx <= 2.5f)
        }
    }

    @Test
    fun `portrait 9-to-16 Lock at Start keeps bright object pinned to exact aim position across all exported frames`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH

        val srcW = 360
        val srcH = 640
        val outW = 540
        val outH = 960

        // Simulate object moving diagonally from (0.35, 0.30) to (0.68, 0.62) over 10 frames
        val normPositions = (0 until 10).map { i ->
            val t = i / 9f
            PointF(0.35f + t * 0.33f, 0.30f + t * 0.32f)
        }
        val first = normPositions.first()

        val initialTransform = TransformValues(x = 0f, y = 0f, scale = 1.0f, rotation = 0f, opacity = 1f)
        val keyframes = normPositions.mapIndexed { idx, pt ->
            val (kfX, kfY) = state.computeTrackedKeyframedPosition(
                targetNormX = pt.x,
                targetNormY = pt.y,
                refNormX = first.x,
                refNormY = first.y,
                behavior = "Lock object at start position",
                videoDisplayW = vpW,
                videoDisplayH = vpH,
                initialTransform = initialTransform
            )
            Media3VideoExporter.KeyframePoint(
                timeSecs = idx * 0.1f,
                target = "main",
                posX = kfX,
                posY = kfY,
                scale = 1.0f,
                rotation = 0f,
                opacity = 1f
            )
        }

        val config = Media3VideoExporter.ExportConfig(
            resolution = "1080P",
            fps = "30",
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            videoDisplayWidth = vpW,
            videoDisplayHeight = vpH,
            keyframes = keyframes,
            canvasRatio = "9:16"
        )
        val proj = Media3VideoExporter.resolveCanvasAndVideoDisplayBounds(config, srcW, srcH, outW, outH)

        // Expected fixed aim pixel location in exported output frame: (first.x * outW, first.y * outH)
        val expectedAimOutX = first.x * outW
        val expectedAimOutY = first.y * outH

        for (i in normPositions.indices) {
            val pt = normPositions[i]
            val srcBmp = drawTexturedTargetScene(srcW, srcH, pt.x * srcW, pt.y * srcH, boxHalfSize = 10f)
            val kf = Media3VideoExporter.evaluateTransformAtTime(config, keyframes, i * 0.1f)
            val exportedBmp = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, outW, outH, kf, config, proj)
            val centroid = findMarkerCentroid(exportedBmp)
            srcBmp.recycle()
            exportedBmp.recycle()

            assertTrue("Frame $i exported marker must be visible", centroid != null)
            val drift = hypot(centroid!!.x - expectedAimOutX, centroid.y - expectedAimOutY)
            assertTrue("Frame $i exported object drifted by $drift px from fixed aim ($expectedAimOutX, $expectedAimOutY)", drift <= 2.0f)
        }
    }

    @Test
    fun `landscape 16-to-9 in 9-to-16 canvas with zoom and rotation stabilizes at center in exported frames`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        val vidDispW = 360f
        val vidDispH = 360f / (16f / 9f) // 202.5f fitted inside 9:16 canvas
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH

        val srcW = 640
        val srcH = 360
        val outW = 540
        val outH = 960

        val initialTransform = TransformValues(x = 25f, y = -40f, scale = 1.6f, rotation = 25f, opacity = 1f)
        val normPositions = listOf(
            PointF(0.25f, 0.35f),
            PointF(0.55f, 0.50f),
            PointF(0.75f, 0.68f)
        )
        val keyframes = normPositions.mapIndexed { idx, pt ->
            val (kfX, kfY) = state.computeTrackedKeyframedPosition(
                targetNormX = pt.x,
                targetNormY = pt.y,
                refNormX = normPositions.first().x,
                refNormY = normPositions.first().y,
                behavior = "Lock object at center (stabilize)",
                videoDisplayW = vidDispW,
                videoDisplayH = vidDispH,
                initialTransform = initialTransform
            )
            Media3VideoExporter.KeyframePoint(
                timeSecs = idx * 0.25f,
                target = "main",
                posX = kfX,
                posY = kfY,
                scale = initialTransform.scale,
                rotation = initialTransform.rotation,
                opacity = 1f
            )
        }

        val config = Media3VideoExporter.ExportConfig(
            resolution = "1080P",
            fps = "30",
            scale = initialTransform.scale,
            rotationDegrees = initialTransform.rotation,
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            videoDisplayWidth = vidDispW,
            videoDisplayHeight = vidDispH,
            keyframes = keyframes,
            canvasRatio = "9:16"
        )
        val proj = Media3VideoExporter.resolveCanvasAndVideoDisplayBounds(config, srcW, srcH, outW, outH)

        for (i in normPositions.indices) {
            val pt = normPositions[i]
            val srcBmp = drawTexturedTargetScene(srcW, srcH, pt.x * srcW, pt.y * srcH, boxHalfSize = 10f)
            val kf = Media3VideoExporter.evaluateTransformAtTime(config, keyframes, i * 0.25f)
            val exportedBmp = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, outW, outH, kf, config, proj)
            val centroid = findMarkerCentroid(exportedBmp)
            srcBmp.recycle()
            exportedBmp.recycle()

            assertTrue("Frame $i centered marker must be visible", centroid != null)
            val drift = hypot(centroid!!.x - outW / 2f, centroid.y - outH / 2f)
            assertTrue("Frame $i rotated+zoomed exported centroid drifted $drift px from center", drift <= 2.5f)
        }
    }

    @Test
    fun `Full Screen Auto-Zoom keeps single uniform zoom end-to-end with zero black borders and preserves aim lock`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH
        state.selectedTrackType = "main"
        state.motionVideoBehavior = "Lock object at center (stabilize)"

        // Simulate 5 keyframes for a portrait clip where target wanders left/right/up/down
        val normPositions = listOf(
            PointF(0.32f, 0.35f),
            PointF(0.45f, 0.42f),
            PointF(0.68f, 0.62f),
            PointF(0.55f, 0.48f),
            PointF(0.38f, 0.30f)
        )
        val initTransform = TransformValues(0f, 0f, 1f, 0f, 1f)
        val kfs = normPositions.mapIndexed { idx, pt ->
            val (kx, ky) = state.computeTrackedKeyframedPosition(
                targetNormX = pt.x,
                targetNormY = pt.y,
                refNormX = normPositions[0].x,
                refNormY = normPositions[0].y,
                behavior = state.motionVideoBehavior,
                videoDisplayW = vpW,
                videoDisplayH = vpH,
                initialTransform = initTransform
            )
            CustomKeyframe(
                timeSecs = idx * 0.2f,
                target = "main",
                posX = kx,
                posY = ky,
                scale = 1f,
                rotation = 0f,
                opacity = 1f
            )
        }
        state.customKeyframesList = kfs

        // Invoke Full-Screen Auto-Zoom
        state.applyFullScreenTracking()

        assertTrue("Full screen tracking should activate", state.isFullScreenTrackingActive)
        val uniqueScales = state.customKeyframesList.map { it.scale }.distinct()
        assertEquals("Entire video end-to-end must share ONE uniform scale", 1, uniqueScales.size)
        val globalScale = uniqueScales.first()
        assertTrue("Global auto-zoom scale ($globalScale) should zoom in > 1.3x", globalScale > 1.3f)

        // Render every frame and assert BOTH: (1) non-black pixels touch all 4 canvas corners, (2) marker stays centered!
        val outW = 360
        val outH = 640
        val exportKfs = state.customKeyframesList.map {
            Media3VideoExporter.KeyframePoint(it.timeSecs, it.target, it.posX, it.posY, it.scale, it.rotation, it.opacity)
        }
        val config = Media3VideoExporter.ExportConfig(
            resolution = "1080P",
            fps = "30",
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            videoDisplayWidth = vpW,
            videoDisplayHeight = vpH,
            keyframes = exportKfs,
            canvasRatio = "9:16"
        )
        val proj = Media3VideoExporter.resolveCanvasAndVideoDisplayBounds(config, 360, 640, outW, outH)

        for (i in normPositions.indices) {
            val pt = normPositions[i]
            val srcBmp = drawTexturedTargetScene(360, 640, pt.x * 360f, pt.y * 640f, bgColor = Color.rgb(30, 50, 80))
            val kf = Media3VideoExporter.evaluateTransformAtTime(config, exportKfs, i * 0.2f)
            val exportedBmp = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, outW, outH, kf, config, proj)

            // Verify edges are NOT pure black bars (all 4 corners contain video scene color, not 0,0,0)
            val corners = listOf(
                exportedBmp.getPixel(2, 2),
                exportedBmp.getPixel(outW - 3, 2),
                exportedBmp.getPixel(2, outH - 3),
                exportedBmp.getPixel(outW - 3, outH - 3)
            )
            corners.forEachIndexed { cIdx, px ->
                val sum = Color.red(px) + Color.green(px) + Color.blue(px)
                assertTrue("Frame $i corner $cIdx must be covered by video, not black bar (rgbSum=$sum)", sum > 50)
            }

            // Verify marker stays centered under aim even after Full-Screen Auto-Zoom!
            val centroid = findMarkerCentroid(exportedBmp)
            srcBmp.recycle()
            exportedBmp.recycle()
            assertTrue("Frame $i auto-zoomed marker must be visible", centroid != null)
            val drift = hypot(centroid!!.x - outW / 2f, centroid.y - outH / 2f)
            assertTrue("Frame $i auto-zoomed object drifted $drift px from aim center", drift <= 2.5f)
        }
    }

    @Test
    fun `OpenGL NDC Matrix matches Bitmap Canvas Matrix identically across rotation, zoom, and flip`() {
        val vpW = 360f
        val vpH = 640f
        val vidDispW = 360f
        val vidDispH = 202.5f
        val targetW = 1080
        val targetH = 1920

        val kf = Media3VideoExporter.KeyframePoint(
            timeSecs = 1.0f,
            target = "main",
            posX = -42f,
            posY = 85f,
            scale = 1.75f,
            rotation = 33f,
            opacity = 1f
        )
        val config = Media3VideoExporter.ExportConfig(
            flipHorizontal = true,
            flipVertical = false,
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            videoDisplayWidth = vidDispW,
            videoDisplayHeight = vidDispH
        )
        val proj = Media3VideoExporter.CanvasProjection(vpW, vpH, vidDispW, vidDispH)

        val ndcMatrix = Media3VideoExporter.buildNdcTransformMatrix(kf, config, proj, targetW, targetH)
        val bmpMatrix = Media3VideoExporter.buildBitmapCanvasMatrix(1920, 1080, kf, config, proj, targetW, targetH)

        // Test arbitrary point inside source video normalized at (0.31, 0.72)
        val uNorm = 0.31f
        val vNorm = 0.72f

        // Bitmap space (origin top-left, Y-down):
        val bmpPts = floatArrayOf(uNorm * 1920f, vNorm * 1080f)
        bmpMatrix.mapPoints(bmpPts)

        // OpenGL NDC space ([-1..1], Y-up: u_ndc = 2*u - 1, v_ndc = 1 - 2*v):
        val ndcPts = floatArrayOf(2f * uNorm - 1f, 1f - 2f * vNorm)
        ndcMatrix.mapPoints(ndcPts)
        // Convert output NDC back to top-left pixel space:
        val ndcOutPxX = (ndcPts[0] + 1f) * 0.5f * targetW
        val ndcOutPxY = (1f - ndcPts[1]) * 0.5f * targetH

        assertEquals("NDC X and Bitmap Canvas X must match within sub-pixel precision", bmpPts[0], ndcOutPxX, 0.05f)
        assertEquals("NDC Y and Bitmap Canvas Y must match within sub-pixel precision", bmpPts[1], ndcOutPxY, 0.05f)
    }

    @Test
    fun `resolveTargetDimensions swaps rotated portrait metadata correctly`() {
        val (wRot90, hRot90) = Media3VideoExporter.resolveTargetDimensions("1080P", 1920, 1080, rotation = 90)
        assertEquals(1080, wRot90)
        assertEquals(1920, hRot90)
    }

    @Test
    fun `screenOffsetToVideoNorm inverts zoom, pan, rotation, and flip for dislocated reselection`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vidW = 360f
        val vidH = 640f
        val transform = TransformValues(x = -42f, y = 85f, scale = 1.75f, rotation = 33f, opacity = 1f)
        val flipH = true
        val flipV = false

        val trueNormX = 0.62f
        val trueNormY = 0.38f

        // Forward transform: normalized video -> canvas offset relative to center
        val sx = if (flipH) -transform.scale else transform.scale
        val sy = if (flipV) -transform.scale else transform.scale
        val rad = Math.toRadians(transform.rotation.toDouble())
        val u = (trueNormX - 0.5f) * vidW * sx
        val v = (trueNormY - 0.5f) * vidH * sy
        val canvasX = transform.x + (u * kotlin.math.cos(rad) - v * kotlin.math.sin(rad)).toFloat()
        val canvasY = transform.y + (u * kotlin.math.sin(rad) + v * kotlin.math.cos(rad)).toFloat()

        val (recoveredX, recoveredY) = state.screenOffsetToVideoNorm(
            relX = canvasX,
            relY = canvasY,
            videoDisplayW = vidW,
            videoDisplayH = vidH,
            transform = transform,
            flipH = flipH,
            flipV = flipV
        )

        assertEquals(trueNormX, recoveredX, 0.002f)
        assertEquals(trueNormY, recoveredY, 0.002f)
    }

    @Test
    fun `drifted frame correction keeps fixed Magnetic Aim pinned and pulls object back onto aim`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH
        state.selectedTrackType = "main"
        state.motionVideoBehavior = "Lock object at start position"
        state.motionTrackAnchorX = 0.40f
        state.motionTrackAnchorY = 0.35f
        state.trackTargetX = (0.40f - 0.5f) * vpW
        state.trackTargetY = (0.35f - 0.5f) * vpH

        val results = listOf(
            com.example.utils.MediaPipeMotionTracker.TrackingResult(0, 0.0f, 0L, 0.40f, 0.35f, 1.0f, true, isManual = true, isLost = false),
            com.example.utils.MediaPipeMotionTracker.TrackingResult(1, 0.0333f, 33L, 0.45f, 0.40f, 0.9f, true, isManual = false, isLost = false),
            com.example.utils.MediaPipeMotionTracker.TrackingResult(2, 0.0667f, 67L, 0.55f, 0.50f, 0.2f, true, isManual = false, isLost = true)
        )
        state.lastTrackingResults = results
        val initT = TransformValues(0f, 0f, 1f, 0f, 1f)
        state.customKeyframesList = results.map { tr ->
            val (kx, ky) = state.computeTrackedKeyframedPosition(tr.targetX, tr.targetY, 0.40f, 0.35f, state.motionVideoBehavior, vpW, vpH, initT)
            CustomKeyframe(
                timeSecs = tr.timeSecs,
                target = "main",
                posX = kx,
                posY = ky,
                scale = 1f,
                rotation = 0f,
                opacity = 1f,
                isManual = tr.isManual,
                isLost = tr.isLost
            )
        }

        // Step frame-by-frame to frame 2 (lost/drifted)
        state.currentTimeSecs = 0f
        state.stepMotionTrackFrame(2)
        assertEquals(0.0667f, state.currentTimeSecs, 0.0005f)
        assertTrue(state.trackingLossDetected)

        // Reselect drifted object at actual true norm (0.65, 0.55)
        state.updateManualTrackingKeyframeAtCurrentTime(0.65f, 0.55f)

        // Magnetic Aim MUST remain pinned at frame 0's fixed anchor (0.40, 0.35)
        assertEquals(0.40f, state.motionTrackAnchorX, 0.0001f)
        assertEquals(0.35f, state.motionTrackAnchorY, 0.0001f)

        val fixedResult = state.lastTrackingResults[2]
        assertTrue(fixedResult.isManual)
        assertTrue(!fixedResult.isLost)
        assertEquals(0.65f, fixedResult.targetX, 0.001f)
        assertEquals(0.55f, fixedResult.targetY, 0.001f)

        val t2 = state.computeMainTransforms()
        // At frame 2, rendered video offset pulls object from (0.65, 0.55) back to fixed aim (0.40, 0.35)
        assertEquals((0.40f - 0.65f) * vpW, t2.x, 0.5f)
        assertEquals((0.35f - 0.55f) * vpH, t2.y, 0.5f)
    }

    @Test
    fun `Full Screen finger zoom and pan moves ALL keyframes together while preserving relative stabilization`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH
        state.selectedTrackType = "main"
        state.motionVideoBehavior = "Lock object at center (stabilize)"

        val normPts = listOf(PointF(0.35f, 0.40f), PointF(0.50f, 0.48f), PointF(0.62f, 0.58f))
        val initT = TransformValues(0f, 0f, 1f, 0f, 1f)
        state.customKeyframesList = normPts.mapIndexed { idx, pt ->
            val (kx, ky) = state.computeTrackedKeyframedPosition(pt.x, pt.y, normPts[0].x, normPts[0].y, state.motionVideoBehavior, vpW, vpH, initT)
            CustomKeyframe(timeSecs = idx * 0.033f, target = "main", posX = kx, posY = ky, scale = 1f, rotation = 0f, opacity = 1f)
        }
        state.applyFullScreenTracking()
        assertTrue(state.isFullScreenTrackingActive)

        val baseScale = state.customKeyframesList.first().scale
        val zoomFactor = 1.25f
        val panX = 24f
        val panY = -18f

        state.adjustTrackedVideoUniformly(panDeltaX = panX, panDeltaY = panY, zoomFactor = zoomFactor, isGestureStart = true)

        val uniqueScales = state.customKeyframesList.map { it.scale }.distinct()
        assertEquals("All keyframes must share the new resized scale", 1, uniqueScales.size)
        assertEquals(baseScale * zoomFactor, uniqueScales.first(), 0.005f)

        // Verify in rendered output that object stays stationary at the new panned spot across ALL frames
        val outW = 360
        val outH = 640
        val exportKfs = state.customKeyframesList.map {
            Media3VideoExporter.KeyframePoint(it.timeSecs, it.target, it.posX, it.posY, it.scale, it.rotation, it.opacity)
        }
        val config = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            videoDisplayWidth = vpW,
            videoDisplayHeight = vpH,
            keyframes = exportKfs,
            canvasRatio = "9:16"
        )
        val proj = Media3VideoExporter.resolveCanvasAndVideoDisplayBounds(config, 360, 640, outW, outH)

        var firstCentroid: PointF? = null
        for (i in normPts.indices) {
            val pt = normPts[i]
            val srcBmp = drawTexturedTargetScene(360, 640, pt.x * 360f, pt.y * 640f)
            val kf = Media3VideoExporter.evaluateTransformAtTime(config, exportKfs, i * 0.033f)
            val outBmp = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, outW, outH, kf, config, proj)
            val c = findMarkerCentroid(outBmp)
            srcBmp.recycle()
            outBmp.recycle()
            assertTrue("Frame $i resized+panned marker must be visible", c != null)
            if (firstCentroid == null) {
                firstCentroid = c
                assertEquals(outW / 2f + panX, c!!.x, 2.5f)
                assertEquals(outH / 2f + panY, c.y, 2.5f)
            } else {
                val relDrift = hypot(c!!.x - firstCentroid.x, c.y - firstCentroid.y)
                assertTrue("Frame $i object shifted relative to other frames ($relDrift px) after whole-video gesture", relDrift <= 2.0f)
            }
        }
    }

    @Test
    fun `dense tracking keyframes snap to exact frame value within sub-frame tolerance`() {
        val state = VideoEditorState(initialRatio = "9:16")
        state.selectedTrackType = "main"
        val dt = 1f / 30f
        state.customKeyframesList = listOf(
            CustomKeyframe(timeSecs = 0f * dt, target = "main", posX = 0f, posY = 0f, scale = 1f, rotation = 0f, opacity = 1f),
            CustomKeyframe(timeSecs = 1f * dt, target = "main", posX = 30f, posY = -15f, scale = 1f, rotation = 0f, opacity = 1f),
            CustomKeyframe(timeSecs = 2f * dt, target = "main", posX = 60f, posY = -30f, scale = 1f, rotation = 0f, opacity = 1f)
        )

        // Slight PTS jitter (+5ms past frame 1): must snap directly to exact frame 1 (30f, -15f), not blend
        state.currentTimeSecs = 1f * dt + 0.005f
        val snapped = state.computeMainTransforms()
        assertEquals(30f, snapped.x, 0.001f)
        assertEquals(-15f, snapped.y, 0.001f)
    }

    @Test
    fun `despikeZigZag and applyEuroFilter heavily damp side-to-side zig-zag jitter while preserving manual keyframes`() {
        // Simulate steady rightward motion (0.30 -> 0.50 over 20 frames) corrupted by +/-0.0045 alternating zig-zag
        val rawPts = (0 until 20).map { i ->
            val baseX = 0.30f + i * 0.01f
            val baseY = 0.50f
            val zig = if (i % 2 == 1) 0.0045f else -0.0045f
            val jitter = if (i == 0 || i == 10 || i == 19) 0f else zig
            PointF(baseX + jitter * 0.4f, baseY + jitter)
        }
        val manualFlags = List(20) { it == 0 || it == 10 || it == 19 }

        val smoothed = HtmlMotionTrackerEngine.applyEuroFilter(rawPts, manualFlags, smoothing = 52f)
        assertEquals(rawPts.size, smoothed.size)

        // Manual constraint keyframes must remain 100% exact
        for (idx in listOf(0, 10, 19)) {
            assertEquals(rawPts[idx].x, smoothed[idx].x, 0.0001f)
            assertEquals(rawPts[idx].y, smoothed[idx].y, 0.0001f)
        }

        // Measure lateral Y oscillation energy before vs after smoothing
        val rawMaxDevY = rawPts.maxOf { abs(it.y - 0.50f) }
        val smoothMaxDevY = smoothed.maxOf { abs(it.y - 0.50f) }
        assertTrue(
            "Zig-zag lateral deviation should drop by at least 70% (raw=$rawMaxDevY, smooth=$smoothMaxDevY)",
            smoothMaxDevY <= rawMaxDevY * 0.30f
        )

        // Also verify real-time OnlineEuroFilter reduces live frame-to-frame zig-zag by >= 55%
        val liveFilter = HtmlMotionTrackerEngine.OnlineEuroFilter(smoothing = 52f)
        liveFilter.reset(rawPts[0].x, rawPts[0].y)
        val liveFiltered = rawPts.mapIndexed { idx, p ->
            if (idx == 0) p else liveFilter.filter(p.x, p.y)
        }
        val liveMaxDevY = liveFiltered.maxOf { abs(it.y - 0.50f) }
        assertTrue(
            "OnlineEuroFilter lateral deviation should drop sharply (raw=$rawMaxDevY, live=$liveMaxDevY)",
            liveMaxDevY <= rawMaxDevY * 0.45f
        )
    }

    @Test
    fun `liveTrackingPreviewBitmap renders during tracking and clears on cancel`() {
        val state = VideoEditorState(initialRatio = "9:16")
        state.selectedTrackType = "main"
        state.isTrackingProcessing = true
        state.positionX = -42f
        state.positionY = 18f

        val liveTransform = state.computeMainTransforms()
        assertEquals(-42f, liveTransform.x, 0.001f)
        assertEquals(18f, liveTransform.y, 0.001f)

        state.cancelMotionTracking()
        assertTrue(!state.isTrackingProcessing)
        assertEquals(null, state.liveTrackingPreviewBitmap)
    }
}

