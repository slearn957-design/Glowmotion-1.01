package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.RectCropBoundsPct
import com.example.ui.screens.RectCropHandle
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.applyRectCropDragDelta
import com.example.ui.screens.classifyRectCropHitTarget
import com.example.utils.CutoutSegmentationHelper
import com.example.utils.Media3VideoExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FinalTargetedBugFixVerificationTest {

    // =========================================================================
    // BUG 1: Motion Tracking Zoom in Fullscreen, Timeline & Video Export
    // =========================================================================

    @Test
    fun `bug1 - animated zoom keyframes on dense motion track interpolate smoothly across timeline, fullscreen toggle, and export`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val vpW = 360f
        val vpH = 640f
        state.canvasViewportWidth = vpW
        state.canvasViewportHeight = vpH
        state.selectedTrackType = "main"
        val clip = TimelineClip(id = "m_track", trackType = "main", name = "TrackClip", durationSecs = 2.0f)
        state.mainClips = listOf(clip)
        state.selectedClipId = clip.id
        state.motionVideoBehavior = "Lock object at center (stabilize)"

        // Simulate 31 dense motion tracking frames (0s..1.0s @ 30fps)
        val dt = 1f / 30f
        state.customKeyframesList = (0..30).map { i ->
            CustomKeyframe(
                timeSecs = i * dt,
                target = "main",
                clipId = clip.id,
                posX = i * 2.0f,
                posY = -i * 1.5f,
                scale = 1.0f,
                rotation = 0f,
                opacity = 1f,
                isManual = (i == 0)
            )
        }

        // User adds/edits a keyframed zoom of 2.0x at t = 1.0s (frame 30)
        state.currentTimeSecs = 30 * dt
        state.mainMediaScale = 2.0f
        clip.scale = 2.0f
        state.syncKeyframeIfPresent("main", clip.id, changedProperty = "scale")

        // Verify smooth ramp BEFORE entering fullscreen
        state.currentTimeSecs = 0f
        assertEquals(1.0f, state.computeMainTransforms(clip.id).scale, 0.02f)

        state.currentTimeSecs = 15 * dt // 0.5s midpoint
        val midBeforeFs = state.computeMainTransforms(clip.id)
        assertEquals(1.5f, midBeforeFs.scale, 0.05f)
        assertEquals(30f, midBeforeFs.x, 1.0f) // Tracking X position untouched!

        state.currentTimeSecs = 30 * dt
        assertEquals(2.0f, state.computeMainTransforms(clip.id).scale, 0.02f)

        // Enter Full Screen Tracking -> must preserve the animated ramp proportionally (1.0f -> 2.0f scaled uniformly)
        state.applyFullScreenTracking()
        assertTrue(state.isFullScreenTrackingActive)

        val fsAt0 = run { state.currentTimeSecs = 0f; state.computeMainTransforms(clip.id).scale }
        val fsAtMid = run { state.currentTimeSecs = 15 * dt; state.computeMainTransforms(clip.id).scale }
        val fsAtEnd = run { state.currentTimeSecs = 30 * dt; state.computeMainTransforms(clip.id).scale }

        assertTrue("Fullscreen animated zoom must increase over time: 0s=$fsAt0, 0.5s=$fsAtMid, 1.0s=$fsAtEnd",
            fsAtMid > fsAt0 + 0.1f && fsAtEnd > fsAtMid + 0.1f)
        // Ratio between end and start must remain ~2.0x
        assertEquals(2.0f, fsAtEnd / fsAt0, 0.05f)

        // Reset Full Screen Tracking -> must restore original 1.0f -> 1.5f -> 2.0f curve
        state.resetFullScreenTracking()
        assertFalse(state.isFullScreenTrackingActive)
        state.currentTimeSecs = 0f
        assertEquals(1.0f, state.computeMainTransforms(clip.id).scale, 0.02f)
        state.currentTimeSecs = 15 * dt
        assertEquals(1.5f, state.computeMainTransforms(clip.id).scale, 0.05f)
        state.currentTimeSecs = 30 * dt
        assertEquals(2.0f, state.computeMainTransforms(clip.id).scale, 0.02f)

        // Export evaluation parity at intermediate sub-frame timestamp (t = 15.4 * dt)
        val exportKfs = state.customKeyframesList.map {
            Media3VideoExporter.KeyframePoint(it.timeSecs, it.target, it.posX, it.posY, it.scale, it.rotation, it.opacity)
        }
        val cfg = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = vpW,
            canvasViewportHeight = vpH,
            keyframes = exportKfs
        )
        val exp0 = Media3VideoExporter.evaluateTransformAtTime(cfg, exportKfs, 0f)
        val expMid = Media3VideoExporter.evaluateTransformAtTime(cfg, exportKfs, 15.4f * dt)
        val expEnd = Media3VideoExporter.evaluateTransformAtTime(cfg, exportKfs, 30 * dt)
        assertEquals(1.0f, exp0.scale, 0.02f)
        assertTrue("Export must smoothly interpolate animated zoom ($expMid) instead of collapsing", expMid.scale in 1.45f..1.58f)
        assertEquals(2.0f, expEnd.scale, 0.02f)
    }

    @Test
    fun `bug1 - changing motionVideoBehavior preserves user zoom anchors and interpolated curve`() {
        val state = VideoEditorState(initialRatio = "9:16")
        state.canvasViewportWidth = 360f
        state.canvasViewportHeight = 640f
        state.selectedTrackType = "main"
        val clip = TimelineClip(id = "m_beh", trackType = "main", name = "BehClip")
        state.mainClips = listOf(clip)
        state.selectedClipId = clip.id
        state.lastTrackingResults = List(11) { i ->
            com.example.utils.MediaPipeMotionTracker.TrackingResult(
                frameIndex = i,
                timeSecs = i * 0.1f,
                timestampMs = (i * 100L),
                targetX = 0.4f + i * 0.01f,
                targetY = 0.5f,
                confidence = 1.0f,
                isValid = true,
                isManual = (i == 0),
                isLost = false
            )
        }
        state.customKeyframesList = state.lastTrackingResults.mapIndexed { i, tr ->
            CustomKeyframe(
                timeSecs = tr.timeSecs,
                target = "main",
                clipId = clip.id,
                posX = 0f,
                posY = 0f,
                scale = 1.0f + i * 0.1f,
                isScaleAnchor = (i == 0 || i == 10)
            )
        }

        state.updateMotionTrackingBehavior("Move layer with object (follow)")

        assertEquals(1.0f, state.customKeyframesList.first().scale, 0.01f)
        assertEquals(1.5f, state.customKeyframesList[5].scale, 0.02f)
        assertEquals(2.0f, state.customKeyframesList.last().scale, 0.01f)
        assertTrue(state.customKeyframesList.first().isScaleAnchor)
        assertTrue(state.customKeyframesList.last().isScaleAnchor)
    }

    // =========================================================================
    // BUG 2: Actual Crop Engine Repair
    // =========================================================================

    @Test
    fun `bug2 - EXIF rotated portrait JPEG returns swapped true display aspect ratio`() {
        val ctx = RuntimeEnvironment.getApplication()
        val tempFile = File(ctx.cacheDir, "test_exif_rot90_${System.currentTimeMillis()}.jpg")
        try {
            // Raw pixels are 400x200 (2:1 landscape), EXIF says 90 deg rotation -> true display aspect is 200/400 = 0.5
            val rawBmp = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
            FileOutputStream(tempFile).use { fos ->
                rawBmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            rawBmp.recycle()

            val exif = ExifInterface(tempFile.absolutePath)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            exif.saveAttributes()

            val aspect = CutoutSegmentationHelper.getMediaAspectRatio(ctx, Uri.fromFile(tempFile), "Photo")
            assertNotNull("Aspect ratio should resolve for EXIF JPEG", aspect)
            assertEquals(0.5f, aspect!!, 0.02f)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `bug2 - requiresMultiLayerCompositor enables compositor for single-layer rect and circle crop`() {
        val cleanCfg = Media3VideoExporter.ExportConfig(
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 100f,
            cropBottom = 100f,
            isCircleCrop = false
        )
        assertFalse(Media3VideoExporter.requiresMultiLayerCompositor(cleanCfg))

        val rectCroppedCfg = cleanCfg.copy(cropLeft = 20f, cropRight = 80f)
        assertTrue(
            "Single-layer rectangular crop must use bitmap compositor to preserve position and mask outer region instead of stretching",
            Media3VideoExporter.requiresMultiLayerCompositor(rectCroppedCfg)
        )

        val circleCroppedCfg = cleanCfg.copy(isCircleCrop = true)
        assertTrue(Media3VideoExporter.requiresMultiLayerCompositor(circleCroppedCfg))
    }

    @Test
    fun `bug2 - cropped layer keeps position and blacks out outer area cleanly across single and multi-layer export`() {
        val srcBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }
        val config = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 200f,
            canvasViewportHeight = 200f,
            videoDisplayWidth = 200f,
            videoDisplayHeight = 200f,
            cropLeft = 25f,
            cropTop = 25f,
            cropRight = 75f,
            cropBottom = 75f
        )
        val proj = Media3VideoExporter.CanvasProjection(200f, 200f, 200f, 200f)
        val kf = Media3VideoExporter.KeyframePoint(0f, "main", 0f, 0f, 1f, 0f, 1f)

        val out = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, 200, 200, kf, config, proj)
        // Inside cropped region [50..150, 50..150] stays GREEN
        assertEquals(Color.GREEN, out.getPixel(100, 100))
        assertEquals(Color.GREEN, out.getPixel(60, 60))
        // Outer cropped area stays BLACK
        assertEquals(Color.BLACK, out.getPixel(20, 100))
        assertEquals(Color.BLACK, out.getPixel(180, 100))
        assertEquals(Color.BLACK, out.getPixel(100, 20))
        assertEquals(Color.BLACK, out.getPixel(100, 180))
        out.recycle()
        srcBmp.recycle()
    }

    @Test
    fun `bug2 - stacked overlay clips isolate crop edits by selectedClipId and session rollback leaves undoStack clean`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val ov1 = TimelineClip(id = "ov_1", trackType = "overlay", name = "Overlay 1", cropLeft = 0f, cropRight = 100f)
        val ov2 = TimelineClip(id = "ov_2", trackType = "overlay", name = "Overlay 2", cropLeft = 0f, cropRight = 100f)
        state.overlayClips = listOf(ov1, ov2)
        state.selectedTrackType = "overlay"
        state.selectedClipId = "ov_2"

        val initialUndoCount = state.undoStack.size
        state.beginToolSession("Crop")

        state.setActiveLayerCropBounds(15f, 10f, 85f, 90f)
        // Even calling saveHistorySnapshot inside active Crop session must not pollute undoStack before Apply
        state.saveHistorySnapshot("Ignored Mid-Session Crop Snapshot")
        assertEquals(initialUndoCount, state.undoStack.size)

        // Overlay 2 got cropped, Overlay 1 remained untouched!
        val currentOv1AfterEdit = state.overlayClips.first { it.id == "ov_1" }
        val currentOv2AfterEdit = state.overlayClips.first { it.id == "ov_2" }
        assertEquals(15f, currentOv2AfterEdit.cropLeft, 0.01f)
        assertEquals(85f, currentOv2AfterEdit.cropRight, 0.01f)
        assertEquals(0f, currentOv1AfterEdit.cropLeft, 0.01f)
        assertEquals(100f, currentOv1AfterEdit.cropRight, 0.01f)

        // Cancel/Discard restores Overlay 2 completely with zero undo entries added
        state.discardToolSession()
        val currentOv2AfterDiscard = state.overlayClips.first { it.id == "ov_2" }
        assertEquals(0f, currentOv2AfterDiscard.cropLeft, 0.01f)
        assertEquals(100f, currentOv2AfterDiscard.cropRight, 0.01f)
        assertEquals(0f, state.overlayCropLeft, 0.01f)
        assertEquals(initialUndoCount, state.undoStack.size)

        // Now re-open and Commit -> adds exactly 1 undo entry and keeps crop on ov2 only
        state.beginToolSession("Crop")
        state.setActiveLayerCropBounds(20f, 20f, 80f, 80f)
        state.commitToolSession("Crop Overlay")
        val currentOv1AfterCommit = state.overlayClips.first { it.id == "ov_1" }
        val currentOv2AfterCommit = state.overlayClips.first { it.id == "ov_2" }
        assertEquals(initialUndoCount + 1, state.undoStack.size)
        assertEquals(20f, currentOv2AfterCommit.cropLeft, 0.01f)
        assertEquals(80f, currentOv2AfterCommit.cropRight, 0.01f)
        assertEquals(0f, currentOv1AfterCommit.cropLeft, 0.01f)
        assertEquals(100f, currentOv1AfterCommit.cropRight, 0.01f)
    }

    // =========================================================================
    // BUG 3: Direct Touch Cropping on Canvas (Any Edge, Corner, or Inside)
    // =========================================================================

    @Test
    fun `bug3 - hit testing recognizes off-center full-edge touches, all 4 corners, inside frame, and outside null`() {
        val l = 100f
        val t = 100f
        val r = 300f
        val b = 500f
        val cornerSlop = 28f
        val edgeSlop = 20f

        // 4 corners
        assertEquals(RectCropHandle.TOP_LEFT, classifyRectCropHitTarget(102f, 104f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.TOP_RIGHT, classifyRectCropHitTarget(296f, 102f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.BOTTOM_LEFT, classifyRectCropHitTarget(104f, 496f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.BOTTOM_RIGHT, classifyRectCropHitTarget(298f, 498f, l, t, r, b, cornerSlop, edgeSlop))

        // Off-center points along full length of edges (previously missed by 40dp center-only handles!)
        assertEquals(RectCropHandle.TOP_EDGE, classifyRectCropHitTarget(145f, 103f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.BOTTOM_EDGE, classifyRectCropHitTarget(255f, 497f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.LEFT_EDGE, classifyRectCropHitTarget(102f, 190f, l, t, r, b, cornerSlop, edgeSlop))
        assertEquals(RectCropHandle.RIGHT_EDGE, classifyRectCropHitTarget(298f, 420f, l, t, r, b, cornerSlop, edgeSlop))

        // Inside box
        assertEquals(RectCropHandle.MOVE_BOX, classifyRectCropHitTarget(200f, 300f, l, t, r, b, cornerSlop, edgeSlop))

        // Outside box
        assertNull(classifyRectCropHitTarget(20f, 300f, l, t, r, b, cornerSlop, edgeSlop))
    }

    @Test
    fun `bug3 - direct drag deltas accurately move interior box, resize all edges & corners in free and locked presets`() {
        val initial = RectCropBoundsPct(left = 20f, top = 20f, right = 80f, bottom = 80f)
        val w = 360f
        val h = 640f

        // Interior pan preserves exact width (60%) and height (60%) and clamps cleanly inside [0..100]
        val moved = applyRectCropDragDelta(initial, RectCropHandle.MOVE_BOX, dxPct = 10f, dyPct = -10f, totalW = w, totalH = h, aspectLock = null)
        assertEquals(30f, moved.left, 0.01f)
        assertEquals(90f, moved.right, 0.01f)
        assertEquals(10f, moved.top, 0.01f)
        assertEquals(70f, moved.bottom, 0.01f)

        // Dragging Left edge inward only changes Left
        val leftResized = applyRectCropDragDelta(initial, RectCropHandle.LEFT_EDGE, dxPct = 15f, dyPct = 9f, totalW = w, totalH = h, aspectLock = null)
        assertEquals(35f, leftResized.left, 0.01f)
        assertEquals(80f, leftResized.right, 0.01f)
        assertEquals(20f, leftResized.top, 0.01f)

        // Dragging Bottom-Right corner with 1:1 aspect lock keeps pixel width == pixel height
        val startSquareH = (((50f / 100f) * w) / h) * 100f
        val squareStart = RectCropBoundsPct(left = 25f, top = 20f, right = 75f, bottom = 20f + startSquareH)
        val lockedBr = applyRectCropDragDelta(squareStart, RectCropHandle.BOTTOM_RIGHT, dxPct = 15f, dyPct = 0f, totalW = w, totalH = h, aspectLock = 1f)
        val pxW = ((lockedBr.right - lockedBr.left) / 100f) * w
        val pxH = ((lockedBr.bottom - lockedBr.top) / 100f) * h
        assertTrue("Locked 1:1 corner drag must maintain square pixels (w=$pxW, h=$pxH)", abs(pxW - pxH) <= 1.0f)
    }
}
