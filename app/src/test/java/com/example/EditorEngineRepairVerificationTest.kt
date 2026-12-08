package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.example.ui.screens.CropPercentageShape
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.computeTrueCircleCropRect
import com.example.utils.HtmlMotionTrackerEngine
import com.example.utils.Media3VideoExporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorEngineRepairVerificationTest {

    // =========================================================================
    // PILLAR 1: Global Zoom, Normalized Viewport Rescaling & Session Discard
    // =========================================================================

    @Test
    fun `viewport resize scales all normalized offsets proportionally without altering layer zoom`() {
        val state = VideoEditorState(initialRatio = "9:16")
        state.canvasViewportWidth = 360f
        state.canvasViewportHeight = 640f

        state.positionX = 30f
        state.positionY = -40f
        state.mainMediaScale = 1.65f
        state.overlayPositionX = -25f
        state.overlayPositionY = 50f
        state.overlayScale = 1.35f
        state.nullCameraPanX = 12f
        state.nullCameraPanY = -18f
        state.nullCameraZoom = 1.25f

        val mc = TimelineClip(id = "m1", trackType = "main", name = "Main", posX = 30f, posY = -40f, scale = 1.65f)
        val oc = TimelineClip(id = "o1", trackType = "overlay", name = "Ov", posX = -25f, posY = 50f, scale = 1.35f)
        val tc = TimelineClip(id = "t1", trackType = "text", name = "Txt", posX = 10f, posY = 20f, scale = 1.1f)
        state.mainClips = listOf(mc)
        state.overlayClips = listOf(oc)
        state.textClips = listOf(tc)
        state.customKeyframesList = listOf(
            CustomKeyframe(timeSecs = 1f, target = "main", posX = 15f, posY = -20f, scale = 1.65f, clipId = "m1")
        )

        // Resize viewport to 2x resolution (e.g. entering Fullscreen)
        state.onCanvasViewportSizeChanged(720f, 1280f)

        assertEquals(60f, state.positionX, 0.05f)
        assertEquals(-80f, state.positionY, 0.05f)
        assertEquals(-50f, state.overlayPositionX, 0.05f)
        assertEquals(100f, state.overlayPositionY, 0.05f)
        assertEquals(24f, state.nullCameraPanX, 0.05f)
        assertEquals(-36f, state.nullCameraPanY, 0.05f)
        assertEquals(60f, mc.posX, 0.05f)
        assertEquals(-80f, mc.posY, 0.05f)
        assertEquals(20f, tc.posX, 0.05f)
        assertEquals(40f, tc.posY, 0.05f)
        assertEquals(30f, state.customKeyframesList.first().posX, 0.05f)
        assertEquals(-40f, state.customKeyframesList.first().posY, 0.05f)

        // Zoom/Scale must NEVER jump when viewport resizes
        assertEquals(1.65f, state.mainMediaScale, 0.001f)
        assertEquals(1.35f, state.overlayScale, 0.001f)
        assertEquals(1.25f, state.nullCameraZoom, 0.001f)
    }

    @Test
    fun `beginToolSession and discardToolSession restore exact zoom, crop and position without polluting undoStack`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val mc = TimelineClip(id = "m1", trackType = "main", name = "Main", posX = 22f, posY = -14f, scale = 1.4f, rotation = 15f)
        state.mainClips = listOf(mc)
        state.selectedTrackType = "main"
        state.selectedClipId = "m1"
        state.positionX = 22f
        state.positionY = -14f
        state.mainMediaScale = 1.4f
        state.positionZRotation = 15f
        state.cropLeft = 5f
        state.cropRight = 95f

        val undoBefore = state.undoStack.size
        state.beginToolSession("Crop")

        // Mutate during session
        state.setActiveLayerCropLeft(30f)
        state.setActiveLayerCropRight(70f)
        state.setActiveLayerCircleCrop(true)
        state.setActiveLayerCircleCenter(0.25f, 0.75f)
        state.setActiveLayerCircleSizePct(45f)

        // Discard must restore exact original values
        state.discardToolSession()

        assertEquals(5f, state.cropLeft, 0.01f)
        assertEquals(95f, state.cropRight, 0.01f)
        assertFalse(state.isCircleCrop)
        assertEquals(0.5f, state.circleCenterX, 0.001f)
        assertEquals(1.4f, state.mainMediaScale, 0.001f)
        assertEquals(22f, state.positionX, 0.01f)
        assertEquals(15f, state.positionZRotation, 0.01f)
        assertEquals(undoBefore, state.undoStack.size)
    }

    // =========================================================================
    // PILLAR 2: Crop System — 4-Edge Accuracy, Layer Isolation & True 1:1 Circle
    // =========================================================================

    @Test
    fun `overlay crop never mutates main clip crop, scale, or canvas ratio`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val mainClip = TimelineClip(id = "m1", trackType = "main", name = "Main")
        val ovClip = TimelineClip(id = "o1", trackType = "overlay", name = "PIP")
        state.mainClips = listOf(mainClip)
        state.overlayClips = listOf(ovClip)

        state.selectedTrackType = "overlay"
        state.selectedClipId = "o1"
        state.applyCropPresetToSelectedLayer("16:9")

        // Canvas ratio must NEVER be mutated by crop preset
        assertEquals("9:16", state.currentRatio)
        // Main clip remains 0..100
        assertEquals(0f, state.cropLeft, 0.01f)
        assertEquals(100f, state.cropRight, 0.01f)
        assertEquals(0f, state.cropTop, 0.01f)
        assertEquals(100f, state.cropBottom, 0.01f)
        assertFalse(state.isCircleCrop)
        assertFalse(mainClip.isCircleCrop)

        // Now switch overlay to Circle & adjust size/position
        state.applyCropPresetToSelectedLayer("Circle")
        state.setActiveLayerCircleSizePct(55f)
        state.setActiveLayerCircleCenter(0.32f, 0.68f)

        assertTrue(state.isOverlayCircleCrop)
        assertTrue(ovClip.isCircleCrop)
        assertEquals(55f, ovClip.circleSizePct, 0.01f)
        assertEquals(0.32f, ovClip.circleCenterX, 0.01f)
        assertEquals(0.68f, ovClip.circleCenterY, 0.01f)
        assertFalse(state.isCircleCrop)

        // Changing Move position on main leaves overlay crop untouched and Reset clears only overlay crop
        ovClip.scale = 1.8f
        state.overlayScale = 1.8f
        ovClip.posX = 40f
        state.overlayPositionX = 40f
        state.resetActiveLayerCropOnly()
        assertFalse(state.isOverlayCircleCrop)
        assertEquals(1.8f, state.overlayScale, 0.001f)
        assertEquals(40f, state.overlayPositionX, 0.01f)
    }

    @Test
    fun `computeTrueCircleCropRect and CropPercentageShape always produce exact 1-to-1 circle never oval`() {
        val sizes = listOf(Size(300f, 800f), Size(900f, 400f), Size(540f, 960f), Size(1000f, 1000f))
        val density = Density(2f, 1f)

        for (sz in sizes) {
            for (pct in listOf(20f, 55f, 80f, 100f)) {
                val rect = computeTrueCircleCropRect(
                    layerWidthPx = sz.width,
                    layerHeightPx = sz.height,
                    circleCenterX = 0.2f,
                    circleCenterY = 0.85f,
                    circleSizePct = pct
                )
                assertEquals(
                    "Circle width and height must be identical (never oval) for size=$sz pct=$pct",
                    rect.right - rect.left,
                    rect.bottom - rect.top,
                    0.05f
                )
                assertTrue("Circle diameter must stay positive and within minDim", rect.diameter <= minOf(sz.width, sz.height) + 0.05f)

                val shape = CropPercentageShape(
                    leftPct = 0f,
                    topPct = 0f,
                    rightPct = 100f,
                    bottomPct = 100f,
                    isCircle = true,
                    circleCenterX = 0.2f,
                    circleCenterY = 0.85f,
                    circleSizePct = pct
                )
                val outline = shape.createOutline(sz, LayoutDirection.Ltr, density)
                assertTrue(outline is Outline.Generic)
                val bounds = (outline as Outline.Generic).path.getBounds()
                assertEquals(
                    "Shape path bounds width must equal height (true 1:1 circle)",
                    bounds.width,
                    bounds.height,
                    0.5f
                )
            }
        }
    }

    // =========================================================================
    // PILLAR 3: Move System — Commit/Discard & Normalized Translation
    // =========================================================================

    @Test
    fun `Move session commit pushes single snapshot and undo restores exact original position`() {
        val state = VideoEditorState(initialRatio = "9:16")
        val mc = TimelineClip(id = "m1", trackType = "main", name = "Main", posX = 0f, posY = 0f, scale = 1.0f, rotation = 0f)
        state.mainClips = listOf(mc)
        state.selectedTrackType = "main"
        state.selectedClipId = "m1"

        state.beginToolSession("Move")
        state.positionX = 85f
        state.positionY = -45f
        state.mainMediaScale = 1.75f
        state.positionZRotation = 90f
        mc.posX = 85f
        mc.posY = -45f
        mc.scale = 1.75f
        mc.rotation = 90f
        state.commitToolSession("Apply Move")

        assertEquals(1, state.undoStack.size)
        assertEquals(85f, state.positionX, 0.01f)
        assertEquals(1.75f, state.mainMediaScale, 0.01f)

        state.performUndo()
        assertEquals(0f, state.positionX, 0.01f)
        assertEquals(0f, state.positionY, 0.01f)
        assertEquals(1.0f, state.mainMediaScale, 0.01f)
        assertEquals(0f, state.positionZRotation, 0.01f)
    }

    // =========================================================================
    // PILLAR 4: Motion Tracking Color Guard & Anti-Zigzag Smoothing
    // =========================================================================

    @Test
    fun `applyEuroFilter dampens zig-zag jitter while preserving real object trajectory`() {
        val n = 20
        val raw = (0 until n).map { i ->
            val cleanX = 0.25f + i * 0.02f
            val zig = if (i % 2 == 0) 0.025f else -0.025f
            android.graphics.PointF(cleanX, 0.50f + zig)
        }
        val manualFlags = List(n) { it == 0 || it == n - 1 }
        val smoothed = HtmlMotionTrackerEngine.applyEuroFilter(raw, manualFlags, smoothing = 85f)

        val rawJitter = (1 until n - 1).sumOf { i ->
            abs(raw[i].y - 0.50f).toDouble()
        }
        val smoothJitter = (1 until n - 1).sumOf { i ->
            abs(smoothed[i].y - 0.50f).toDouble()
        }
        assertTrue("Anti-zigzag smoothing must reduce lateral wobble significantly ($smoothJitter vs $rawJitter)", smoothJitter < rawJitter * 0.45)
        assertEquals(raw.first().x, smoothed.first().x, 0.001f)
        assertEquals(raw.last().x, smoothed.last().x, 0.001f)
    }

    // =========================================================================
    // PILLAR 5: Export Compositor Parity — Circle 1:1, Layer Crop+Flip, Z-order, Fail Safe
    // =========================================================================

    @Test
    fun `export renderTransformedFrameBitmap produces true 1-to-1 circle crop even on non-square portrait source`() {
        val srcW = 400
        val srcH = 800
        val srcBmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(255, 64, 128))
        }
        val targetW = 540
        val targetH = 960
        val config = Media3VideoExporter.ExportConfig(
            resolution = "540P",
            fps = "30",
            canvasViewportWidth = 360f,
            canvasViewportHeight = 640f,
            videoDisplayWidth = 320f,
            videoDisplayHeight = 640f,
            isCircleCrop = true,
            circleCenterX = 0.5f,
            circleCenterY = 0.5f,
            circleSizePct = 70f
        )
        val proj = Media3VideoExporter.CanvasProjection(360f, 640f, 320f, 640f)
        val kf = Media3VideoExporter.KeyframePoint(0f, "main", 0f, 0f, 1.0f, 0f, 1f)

        val out = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, targetW, targetH, kf, config, proj)

        var minX = targetW
        var maxX = -1
        var minY = targetH
        var maxY = -1
        for (y in 0 until targetH) {
            for (x in 0 until targetW) {
                val c = out.getPixel(x, y)
                if (Color.red(c) > 80) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        val renderedW = maxX - minX + 1
        val renderedH = maxY - minY + 1
        assertTrue("Rendered circle must be visible", renderedW > 50 && renderedH > 50)
        assertTrue(
            "Exported circle must be true 1:1 (width=$renderedW height=$renderedH), never an oval",
            abs(renderedW - renderedH) <= 3
        )
        // Corner pixel outside circle must remain pure black
        assertEquals(0, Color.red(out.getPixel(10, 10)))
    }

    @Test
    fun `export layer-local 4-edge crop applies independently of inner horizontal flip`() {
        val srcBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(srcBmp)
        // Left half RED, Right half BLUE in unflipped source
        canvas.drawRect(0f, 0f, 100f, 200f, android.graphics.Paint().apply { color = Color.RED })
        canvas.drawRect(100f, 0f, 200f, 200f, android.graphics.Paint().apply { color = Color.BLUE })

        // Crop left half [0..50%] of screen layer box, with flipHorizontal = true inside layer!
        // Since flip is inner, screen left half should display the flipped right half = BLUE!
        val config = Media3VideoExporter.ExportConfig(
            resolution = "360P",
            fps = "30",
            canvasViewportWidth = 200f,
            canvasViewportHeight = 200f,
            videoDisplayWidth = 200f,
            videoDisplayHeight = 200f,
            flipHorizontal = true,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 50f,
            cropBottom = 100f
        )
        val proj = Media3VideoExporter.CanvasProjection(200f, 200f, 200f, 200f)
        val kf = Media3VideoExporter.KeyframePoint(0f, "main", 0f, 0f, 1f, 0f, 1f)

        val out = Media3VideoExporter.renderTransformedFrameBitmap(srcBmp, 200, 200, kf, config, proj)
        val leftSample = out.getPixel(50, 100)
        val rightSample = out.getPixel(150, 100)

        assertTrue("Cropped left half after inner horizontal flip should show BLUE source pixels", Color.blue(leftSample) > 200 && Color.red(leftSample) < 50)
        assertEquals("Outside cropRight=50% must be masked to black", Color.BLACK, rightSample)
    }

    @Test
    fun `multi-layer compositor respects trackOrder Z-order and draws overlay PIP + text`() {
        val redMain = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val greenOverlay = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }

        val mainSpec = Media3VideoExporter.LayerExportSpec(trackType = "main", clipId = "m1", mediaType = "Photo", durationSecs = 10f)
        val ovSpec = Media3VideoExporter.LayerExportSpec(trackType = "overlay", clipId = "o1", mediaType = "Photo", durationSecs = 10f, scale = 1.5f)
        val txtSpec = Media3VideoExporter.LayerExportSpec(trackType = "text", clipId = "t1", mediaType = "Text", durationSecs = 10f, textContent = "GLOWMOTION")

        val proj = Media3VideoExporter.CanvasProjection(200f, 200f, 200f, 200f)
        val bitmaps = mapOf("m1" to redMain, "o1" to greenOverlay)

        // Overlay index 0 (above main) -> center pixel must be GREEN
        val cfgOvOnTop = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 200f,
            canvasViewportHeight = 200f,
            videoDisplayWidth = 200f,
            videoDisplayHeight = 200f,
            layers = listOf(mainSpec, ovSpec, txtSpec),
            trackOrder = listOf("overlay", "main", "text")
        )
        val outOvTop = Media3VideoExporter.renderMultiLayerFrameBitmap(200, 200, 1f, bitmaps, cfgOvOnTop, proj)
        assertTrue("Center pixel should be overlay GREEN when overlay is above main", Color.green(outOvTop.getPixel(100, 100)) > 200)

        // Swapped trackOrder: main index 0 (above overlay) -> center pixel must be RED
        val cfgMainOnTop = cfgOvOnTop.copy(trackOrder = listOf("main", "overlay", "text"))
        val outMainTop = Media3VideoExporter.renderMultiLayerFrameBitmap(200, 200, 1f, bitmaps, cfgMainOnTop, proj)
        assertTrue("Center pixel should be main RED when main is above overlay", Color.red(outMainTop.getPixel(100, 100)) > 200)
        assertNotEquals(outOvTop.getPixel(100, 100), outMainTop.getPixel(100, 100))
    }

    @Test
    fun `exportWithMedia3 returns failure result truthfully when source URI is missing`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val missingUri = Uri.parse("file:///nonexistent/path/missing_video.mp4")
        val res = Media3VideoExporter.exportWithMedia3(
            context = ctx,
            inputUri = missingUri,
            config = Media3VideoExporter.ExportConfig(),
            onProgress = { _, _ -> }
        )
        assertFalse("Missing input file must return success=false instead of throwing or faking success", res.success)
        assertTrue(!res.errorMessage.isNullOrBlank())
    }
}
