package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.view.TextureView
import android.graphics.Outline as AndroidOutline
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CropPercentageShape
import com.example.ui.screens.EditorCanvasView
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.FullscreenPreviewOverlay
import com.example.ui.screens.RectCropBoundsPct
import com.example.ui.screens.RectCropHandle
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.applyRectCropDragDelta
import com.example.ui.screens.applyTextureViewCropOutline
import com.example.ui.screens.canvasPointToLayerLocal
import com.example.ui.screens.classifyRectCropHitTarget
import com.example.ui.screens.layerLocalToCanvasPoint
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.CutoutSegmentationHelper
import com.example.utils.Media3VideoExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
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
class CropFeatureVerificationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createQuadrantBitmap(width: Int = 200, height: Int = 100): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val color = when {
                    x < width / 2 && y < height / 2 -> Color.RED
                    x >= width / 2 && y < height / 2 -> Color.GREEN
                    x < width / 2 && y >= height / 2 -> Color.BLUE
                    else -> Color.YELLOW
                }
                bmp.setPixel(x, y, color)
            }
        }
        return bmp
    }

    private fun createSolidBitmap(width: Int, height: Int, color: Int): Bitmap {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
    }

    private fun createTempImageFile(name: String, width: Int = 200, height: Int = 100, color: Int = Color.CYAN): File {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, name)
        val bmp = createSolidBitmap(width, height, color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun `rectangular crop coordinate conversion roundtrips across pan scale and rotation`() {
        val layerW = 300f
        val layerH = 200f
        val centerX = 240f
        val centerY = 310f
        val scales = listOf(0.5f, 1.0f, 1.75f, 2.5f)
        val rotations = listOf(0f, 35f, -90f, 180f)
        val testPoints = listOf(
            Offset(0f, 0f),
            Offset(layerW, 0f),
            Offset(layerW * 0.25f, layerH * 0.75f),
            Offset(layerW * 0.5f, layerH * 0.5f),
            Offset(layerW, layerH)
        )

        for (scale in scales) {
            for (rot in rotations) {
                for (localPt in testPoints) {
                    val canvasPt = layerLocalToCanvasPoint(
                        layerX = localPt.x,
                        layerY = localPt.y,
                        layerCenterCanvasX = centerX,
                        layerCenterCanvasY = centerY,
                        layerWidthPx = layerW,
                        layerHeightPx = layerH,
                        drawScale = scale,
                        drawRotationDeg = rot
                    )
                    val roundtrip = canvasPointToLayerLocal(
                        canvasX = canvasPt.x,
                        canvasY = canvasPt.y,
                        layerCenterCanvasX = centerX,
                        layerCenterCanvasY = centerY,
                        layerWidthPx = layerW,
                        layerHeightPx = layerH,
                        drawScale = scale,
                        drawRotationDeg = rot
                    )
                    assertEquals("scale=$scale rot=$rot x mismatch", localPt.x, roundtrip.x, 0.05f)
                    assertEquals("scale=$scale rot=$rot y mismatch", localPt.y, roundtrip.y, 0.05f)
                }
            }
        }
    }

    @Test
    fun `rectangular crop supports all 4 edges all 4 corners and moving without resizing`() {
        val w = 400f
        val h = 400f
        val initial = RectCropBoundsPct(20f, 20f, 80f, 80f)

        // Check handle classification for all 4 corners, all 4 edges, and center move
        assertEquals(
            RectCropHandle.TOP_LEFT,
            classifyRectCropHitTarget(80f, 80f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.TOP_RIGHT,
            classifyRectCropHitTarget(320f, 80f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.BOTTOM_LEFT,
            classifyRectCropHitTarget(80f, 320f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.BOTTOM_RIGHT,
            classifyRectCropHitTarget(320f, 320f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.LEFT_EDGE,
            classifyRectCropHitTarget(80f, 200f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.RIGHT_EDGE,
            classifyRectCropHitTarget(320f, 200f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.TOP_EDGE,
            classifyRectCropHitTarget(200f, 80f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.BOTTOM_EDGE,
            classifyRectCropHitTarget(200f, 320f, 80f, 80f, 320f, 320f, 24f, 16f)
        )
        assertEquals(
            RectCropHandle.MOVE_BOX,
            classifyRectCropHitTarget(200f, 200f, 80f, 80f, 320f, 320f, 24f, 16f)
        )

        // Independent 4 edges
        val leftMoved = applyRectCropDragDelta(initial, RectCropHandle.LEFT_EDGE, 10f, 12f, w, h, null)
        assertEquals(RectCropBoundsPct(30f, 20f, 80f, 80f), leftMoved)

        val rightMoved = applyRectCropDragDelta(initial, RectCropHandle.RIGHT_EDGE, -15f, 8f, w, h, null)
        assertEquals(RectCropBoundsPct(20f, 20f, 65f, 80f), rightMoved)

        val topMoved = applyRectCropDragDelta(initial, RectCropHandle.TOP_EDGE, 9f, 5f, w, h, null)
        assertEquals(RectCropBoundsPct(20f, 25f, 80f, 80f), topMoved)

        val bottomMoved = applyRectCropDragDelta(initial, RectCropHandle.BOTTOM_EDGE, -7f, -10f, w, h, null)
        assertEquals(RectCropBoundsPct(20f, 20f, 80f, 70f), bottomMoved)

        // All 4 corners
        val tlMoved = applyRectCropDragDelta(initial, RectCropHandle.TOP_LEFT, 5f, 10f, w, h, null)
        assertEquals(RectCropBoundsPct(25f, 30f, 80f, 80f), tlMoved)

        val trMoved = applyRectCropDragDelta(initial, RectCropHandle.TOP_RIGHT, -5f, 10f, w, h, null)
        assertEquals(RectCropBoundsPct(20f, 30f, 75f, 80f), trMoved)

        val blMoved = applyRectCropDragDelta(initial, RectCropHandle.BOTTOM_LEFT, 5f, -10f, w, h, null)
        assertEquals(RectCropBoundsPct(25f, 20f, 80f, 70f), blMoved)

        val brMoved = applyRectCropDragDelta(initial, RectCropHandle.BOTTOM_RIGHT, -5f, -10f, w, h, null)
        assertEquals(RectCropBoundsPct(20f, 20f, 75f, 70f), brMoved)

        // Move selection without resizing
        val movedBox = applyRectCropDragDelta(initial, RectCropHandle.MOVE_BOX, 12f, -8f, w, h, null)
        assertEquals(RectCropBoundsPct(32f, 12f, 92f, 72f), movedBox)
        assertEquals(initial.right - initial.left, movedBox.right - movedBox.left, 0.001f)
        assertEquals(initial.bottom - initial.top, movedBox.bottom - movedBox.top, 0.001f)
    }

    @Test
    fun `compose canvas touch drag crops upper and lower layers independently without unwanted zoom or deselection`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainPhotoFile = createTempImageFile("crop_test_main.png", 360, 640, Color.BLUE)
        val overlayPhotoFile = createTempImageFile("crop_test_overlay.png", 200, 200, Color.MAGENTA)

        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        val mainClip = TimelineClip(
            id = "main_1",
            trackType = "main",
            name = "MainPhoto",
            uri = Uri.fromFile(mainPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            scale = 1.0f
        )
        val overlayClip = TimelineClip(
            id = "ov_1",
            trackType = "overlay",
            name = "OverlayPhoto",
            uri = Uri.fromFile(overlayPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            scale = 1.0f,
            posX = 0f,
            posY = 0f
        )
        state.mainClips = listOf(mainClip)
        state.mainMediaName = mainClip.name
        state.mainMediaUri = mainClip.uri
        state.mainMediaType = "Photo"
        state.overlayClips = listOf(overlayClip)
        state.overlayMediaName = overlayClip.name
        state.overlayMediaUri = overlayClip.uri
        state.overlayMediaType = "Photo"
        state.hasTextLayer = true
        state.textLayerContent = "Caption"
        state.trackOrder = listOf("text", "overlay", "main") // overlay & text above main

        // Step A: Select LOWER layer ("main") while overlay + text sit above it
        state.selectedTrackType = "main"
        state.selectedClipId = mainClip.id
        state.beginToolSession("Crop")
        state.activeToolSetting = "Crop"

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    EditorCanvasView(
                        state = state,
                        mainExoPlayer = null,
                        overlayExoPlayer = null,
                        onSaveHistory = { state.saveHistorySnapshot(it) },
                        onShowAddSheet = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val node = composeTestRule.onNodeWithTag("video_preview_frame")
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val cx = bounds.center.x
        val cy = bounds.center.y
        val leftX = bounds.left
        val rightX = bounds.right
        val topY = bounds.top
        val bottomY = bounds.bottom
        val w = bounds.width
        val h = bounds.height

        // Drag all 4 edges & corners on lower main layer
        // Left edge inward
        node.performTouchInput {
            down(Offset(leftX + 2f - bounds.left, cy - bounds.top))
            moveBy(Offset(w * 0.15f, 0f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Main left edge should increase (${state.cropLeft})", state.cropLeft > 10f)
        assertEquals("Overlay crop must remain unchanged", 0f, state.overlayCropLeft, 0.01f)
        assertEquals("Main scale must not unexpectedly zoom", 1.0f, state.mainMediaScale, 0.001f)
        assertEquals("Selection must stay on main", "main", state.selectedTrackType)

        // Right edge inward
        node.performTouchInput {
            down(Offset(rightX - 2f - bounds.left, cy - bounds.top))
            moveBy(Offset(-w * 0.15f, 0f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Main right edge should decrease (${state.cropRight})", state.cropRight < 90f)

        // Top edge inward
        node.performTouchInput {
            down(Offset(cx - bounds.left, topY + 2f - bounds.top))
            moveBy(Offset(0f, h * 0.15f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Main top edge should increase (${state.cropTop})", state.cropTop > 10f)

        // Bottom edge inward
        node.performTouchInput {
            down(Offset(cx - bounds.left, bottomY - 2f - bounds.top))
            moveBy(Offset(0f, -h * 0.15f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Main bottom edge should decrease (${state.cropBottom})", state.cropBottom < 90f)

        // Move crop frame without resizing
        val spanWBeforeMove = state.cropRight - state.cropLeft
        val spanHBeforeMove = state.cropBottom - state.cropTop
        val leftBeforeMove = state.cropLeft
        node.performTouchInput {
            down(Offset(cx - bounds.left, cy - bounds.top))
            moveBy(Offset(w * 0.08f, -h * 0.05f))
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals("Width must be preserved when moving frame", spanWBeforeMove, state.cropRight - state.cropLeft, 0.5f)
        assertEquals("Height must be preserved when moving frame", spanHBeforeMove, state.cropBottom - state.cropTop, 0.5f)
        assertTrue("Frame must shift right", state.cropLeft > leftBeforeMove + 4f)

        // Verify mainClips list updated cleanly & overlay clip remained untouched
        val updatedMain = state.mainClips.first()
        assertEquals(state.cropLeft, updatedMain.cropLeft, 0.01f)
        assertEquals(state.cropRight, updatedMain.cropRight, 0.01f)
        assertEquals(0f, state.overlayClips.first().cropLeft, 0.01f)
        assertEquals(100f, state.overlayClips.first().cropRight, 0.01f)
        assertEquals(listOf("text", "overlay", "main"), state.trackOrder)

        // Apply, then test Undo & Redo
        state.commitToolSession("Apply Crop")
        state.activeToolSetting = null
        composeTestRule.waitForIdle()

        val appliedLeft = state.cropLeft
        assertTrue(appliedLeft > 10f)
        state.performUndo()
        assertEquals(0f, state.cropLeft, 0.01f)
        assertEquals(100f, state.cropRight, 0.01f)
        state.performRedo()
        assertEquals(appliedLeft, state.cropLeft, 0.01f)

        // Step B: Select UPPER layer ("overlay") and verify drag crops overlay ONLY
        state.selectedTrackType = "overlay"
        state.selectedClipId = overlayClip.id
        state.beginToolSession("Crop")
        state.activeToolSetting = "Crop"
        composeTestRule.waitForIdle()

        // Overlay is centered with size ~ min(w,h)*0.55 => drag its bottom-right corner inward
        val ovDims = state.computeOverlayDisplayBounds(w, h, 1f)
        val ovRightLocal = w * 0.5f + ovDims.first * 0.5f
        val ovBottomLocal = h * 0.5f + ovDims.second * 0.5f
        node.performTouchInput {
            down(Offset(ovRightLocal, ovBottomLocal))
            moveBy(Offset(-ovDims.first * 0.25f, -ovDims.second * 0.25f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Overlay right crop should decrease (${state.overlayCropRight})", state.overlayCropRight < 85f)
        assertTrue("Overlay bottom crop should decrease (${state.overlayCropBottom})", state.overlayCropBottom < 85f)
        assertEquals("Main crop must remain untouched when cropping overlay", appliedLeft, state.cropLeft, 0.01f)
        assertEquals(1.0f, state.overlayScale, 0.001f)

        // Test Cancel (discardToolSession) restores overlay back to uncropped 0..100
        state.discardToolSession()
        state.activeToolSetting = null
        assertEquals(0f, state.overlayCropLeft, 0.01f)
        assertEquals(100f, state.overlayCropRight, 0.01f)
        assertEquals(100f, state.overlayCropBottom, 0.01f)
        assertEquals(appliedLeft, state.cropLeft, 0.01f)
    }

    @Test
    fun `rectangular crop export and fullscreen preview match without stretching or white borders on EXIF rotated photo`() {
        val ctx = RuntimeEnvironment.getApplication()
        val photoFile = File(ctx.cacheDir, "exif_crop_rect.jpg")
        // Save raw 160x80 bitmap that when rotated 90 deg CW becomes 80x160 upright
        val rawBmp = createQuadrantBitmap(160, 80)
        FileOutputStream(photoFile).use { out ->
            rawBmp.compress(Bitmap.CompressFormat.JPEG, 100, out)
        }
        rawBmp.recycle()

        val exif = ExifInterface(photoFile.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()

        val uri = Uri.fromFile(photoFile)
        val aspect = CutoutSegmentationHelper.getMediaAspectRatio(ctx, uri, "Photo")
        assertNotNull(aspect)
        assertEquals(0.5f, aspect!!, 0.02f) // 80 / 160 upright!

        val decoded = Media3VideoExporter.decodePhotoBitmap(ctx, uri)
        assertNotNull(decoded)
        assertEquals(80, decoded!!.width)
        assertEquals(160, decoded.height)

        // Crop bottom-right quadrant of the UPRIGHT image (55%..95%, 55%..95%)
        val layerSpec = Media3VideoExporter.LayerExportSpec(
            clipId = "photo_main",
            trackType = "main",
            mediaType = "Photo",
            startSecs = 0f,
            durationSecs = 3f,
            cropLeft = 55f,
            cropTop = 55f,
            cropRight = 95f,
            cropBottom = 95f
        )
        // Verify CropPercentageShape matches exact same rect fraction
        val shapeOutline = CropPercentageShape(55f, 55f, 95f, 95f).createOutline(
            Size(80f, 160f),
            LayoutDirection.Ltr,
            Density(1f)
        ) as Outline.Rectangle
        assertEquals(44f, shapeOutline.rect.left, 0.01f)
        assertEquals(88f, shapeOutline.rect.top, 0.01f)
        assertEquals(76f, shapeOutline.rect.right, 0.01f)
        assertEquals(152f, shapeOutline.rect.bottom, 0.01f)

        val proj = Media3VideoExporter.CanvasProjection(vpW = 160f, vpH = 160f, vidDispW = 80f, vidDispH = 160f)
        val config = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 160f,
            canvasViewportHeight = 160f,
            videoDisplayWidth = 80f,
            videoDisplayHeight = 160f,
            trackOrder = listOf("main"),
            layers = listOf(layerSpec)
        )
        val rendered = Media3VideoExporter.renderMultiLayerFrameBitmap(
            targetW = 160,
            targetH = 160,
            projectTimeSecs = 0.5f,
            layerBitmaps = mapOf("photo_main" to decoded),
            config = config,
            proj = proj
        )

        // Top-left quadrant of layer at (x=50, y=20) is OUTSIDE crop -> must be black canvas, NO white border!
        assertEquals(Color.BLACK, rendered.getPixel(50, 20))
        // Inside cropped region (x=100, y=120 -> normX~62%, normY~75% of upright 80x160):
        // Note: in raw 160x80 rotated 90 CW, upright right-bottom corresponds to raw (x>80, y<40) = GREEN!
        val croppedPixel = rendered.getPixel(100, 120)
        val uncroppedCenterPixel = decoded.getPixel(60, 120)
        assertEquals(Color.red(uncroppedCenterPixel), Color.red(croppedPixel))
        assertEquals(Color.green(uncroppedCenterPixel), Color.green(croppedPixel))
        assertEquals(Color.blue(uncroppedCenterPixel), Color.blue(croppedPixel))
        assertFalse("Cropped pixel should not be white border", croppedPixel == Color.WHITE)
    }

    @Test
    fun `multi-layer export preserves Z-order and crops image over video accurately`() {
        val mainVideoFrame = createSolidBitmap(200, 200, Color.RED)
        val overlayImageFrame = createSolidBitmap(200, 200, Color.BLUE)

        val proj = Media3VideoExporter.CanvasProjection(vpW = 200f, vpH = 200f, vidDispW = 200f, vidDispH = 200f)
        val mainLayer = Media3VideoExporter.LayerExportSpec(
            clipId = "main_v",
            trackType = "main",
            mediaType = "Video",
            startSecs = 0f,
            durationSecs = 5f,
            cropLeft = 10f,
            cropTop = 10f,
            cropRight = 90f,
            cropBottom = 90f
        )
        val overlayLayer = Media3VideoExporter.LayerExportSpec(
            clipId = "ov_img",
            trackType = "overlay",
            mediaType = "Photo",
            startSecs = 0f,
            durationSecs = 5f,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 50f,
            cropBottom = 100f
        )
        val config = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 200f,
            canvasViewportHeight = 200f,
            videoDisplayWidth = 200f,
            videoDisplayHeight = 200f,
            trackOrder = listOf("overlay", "main"),
            layers = listOf(overlayLayer, mainLayer)
        )
        val rendered = Media3VideoExporter.renderMultiLayerFrameBitmap(
            targetW = 200,
            targetH = 200,
            projectTimeSecs = 1.0f,
            layerBitmaps = mapOf("main_v" to mainVideoFrame, "ov_img" to overlayImageFrame),
            config = config,
            proj = proj
        )

        // Outer border of main (x=5, y=5) is cropped out -> BLACK
        assertEquals(Color.BLACK, rendered.getPixel(5, 5))
        // Left half of center overlay PIP (x=80, y=100) is kept -> BLUE (overlay on top of main)
        assertEquals(Color.BLUE, rendered.getPixel(80, 100))
        // Right half of center overlay PIP (x=120, y=100) is cropped out -> exposes RED main video underneath!
        assertEquals(Color.RED, rendered.getPixel(120, 100))
    }

    @Test
    fun `beginToolSession normalizes invalid selection and preserves valid overlay or main selection`() {
        val state = VideoEditorState()
        val m = TimelineClip(id = "m1", trackType = "main", name = "M")
        val o = TimelineClip(id = "o1", trackType = "overlay", name = "O")
        state.mainClips = listOf(m)
        state.overlayClips = listOf(o)

        // When text/null was selected, opening Crop selects visual layer safely
        state.selectedTrackType = "text"
        state.selectedClipId = "txt1"
        state.beginToolSession("Crop")
        assertEquals("main", state.selectedTrackType)
        assertEquals("m1", state.selectedClipId)
        state.discardToolSession()

        // When overlay was selected, opening Crop keeps overlay selected!
        state.selectedTrackType = "overlay"
        state.selectedClipId = "o1"
        state.beginToolSession("Crop")
        assertEquals("overlay", state.selectedTrackType)
        assertEquals("o1", state.selectedClipId)
    }

    @Test
    fun `circle crop hit classification separates small circle move from ring resize and preserves 1-to-1 geometry`() {
        // Large circle (radius = 100, ring band = 26)
        assertEquals(
            com.example.ui.screens.CircleCropHandle.MOVE_CIRCLE,
            com.example.ui.screens.classifyCircleCropHitTarget(200f, 200f, 200f, 200f, 100f, 26f)
        )
        assertEquals(
            com.example.ui.screens.CircleCropHandle.RESIZE_RING,
            com.example.ui.screens.classifyCircleCropHitTarget(300f, 200f, 200f, 200f, 100f, 26f)
        )
        assertEquals(
            null,
            com.example.ui.screens.classifyCircleCropHitTarget(360f, 200f, 200f, 200f, 100f, 26f)
        )

        // Small circle (radius = 20, ring band = 26): center must still classify as MOVE_CIRCLE!
        assertEquals(
            com.example.ui.screens.CircleCropHandle.MOVE_CIRCLE,
            com.example.ui.screens.classifyCircleCropHitTarget(200f, 200f, 200f, 200f, 20f, 26f)
        )
        assertEquals(
            com.example.ui.screens.CircleCropHandle.RESIZE_RING,
            com.example.ui.screens.classifyCircleCropHitTarget(220f, 200f, 200f, 200f, 20f, 26f)
        )

        // Asymmetric layer (200x400) must produce true 1:1 circle bounds (equal width & height)
        val c = com.example.ui.screens.computeTrueCircleCropRect(200f, 400f, 0.5f, 0.25f, 60f)
        assertEquals(60f, c.radius, 0.01f)
        assertEquals(c.right - c.left, c.bottom - c.top, 0.01f)
        assertEquals(100f, c.centerX, 0.01f)
        assertEquals(100f, c.centerY, 0.01f)

        val shape = CropPercentageShape(0f, 0f, 100f, 100f, isCircle = true, circleCenterX = 0.5f, circleCenterY = 0.25f, circleSizePct = 60f)
        val outlineBounds = (shape.createOutline(Size(200f, 400f), LayoutDirection.Ltr, Density(1f)) as Outline.Generic).path.getBounds()
        assertEquals(outlineBounds.width, outlineBounds.height, 0.1f)
        assertEquals(120f, outlineBounds.width, 0.1f)
    }

    @Test
    fun `circle crop touch move and resize preserve center and radius accurately and match export 1-to-1`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainPhotoFile = createTempImageFile("circle_crop_main.png", 360, 640, Color.GREEN)
        val overlayPhotoFile = createTempImageFile("circle_crop_overlay.png", 300, 300, Color.CYAN)

        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        val mainClip = TimelineClip(
            id = "main_c",
            trackType = "main",
            name = "MainPhoto",
            uri = Uri.fromFile(mainPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            scale = 1.0f
        )
        val overlayClip = TimelineClip(
            id = "ov_c",
            trackType = "overlay",
            name = "OverlayPhoto",
            uri = Uri.fromFile(overlayPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            scale = 1.0f
        )
        state.mainClips = listOf(mainClip)
        state.mainMediaName = mainClip.name
        state.mainMediaUri = mainClip.uri
        state.mainMediaType = "Photo"
        state.overlayClips = listOf(overlayClip)
        state.overlayMediaName = overlayClip.name
        state.overlayMediaUri = overlayClip.uri
        state.overlayMediaType = "Photo"
        state.trackOrder = listOf("overlay", "main")

        // Select lower main layer, switch to Circle preset (80% size at center 0.5, 0.5)
        state.selectedTrackType = "main"
        state.selectedClipId = mainClip.id
        state.beginToolSession("Crop")
        state.activeToolSetting = "Crop"
        state.applyCropPresetToSelectedLayer("Circle", showToast = false)

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    EditorCanvasView(
                        state = state,
                        mainExoPlayer = null,
                        overlayExoPlayer = null,
                        onSaveHistory = { state.saveHistorySnapshot(it) },
                        onShowAddSheet = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val node = composeTestRule.onNodeWithTag("video_preview_frame")
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val w = bounds.width
        val h = bounds.height

        // 1. Touch center and drag downward -> moves center Y while preserving sizePct
        val sizeBeforeMove = state.circleSizePct
        node.performTouchInput {
            down(Offset(w * 0.5f, h * 0.5f))
            moveBy(Offset(0f, -h * 0.15f))
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals("Radius % must stay constant during circle move", sizeBeforeMove, state.circleSizePct, 0.5f)
        assertTrue("Circle center Y must move upward (${state.circleCenterY})", state.circleCenterY < 0.42f)

        // 2. Touch right ring edge and drag inward -> resizes radius while preserving center
        val rectBeforeResize = com.example.ui.screens.computeTrueCircleCropRect(w, h, state.circleCenterX, state.circleCenterY, state.circleSizePct)
        val cxBeforeResize = state.circleCenterX
        val cyBeforeResize = state.circleCenterY
        node.performTouchInput {
            down(Offset(rectBeforeResize.centerX + rectBeforeResize.radius, rectBeforeResize.centerY))
            moveBy(Offset(-rectBeforeResize.radius * 0.35f, 0f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Circle sizePct should shrink (${state.circleSizePct})", state.circleSizePct < sizeBeforeMove - 15f)
        assertEquals("Circle center X must be preserved on ring resize", cxBeforeResize, state.circleCenterX, 0.02f)
        assertEquals("Circle center Y must be preserved on ring resize", cyBeforeResize, state.circleCenterY, 0.02f)
        assertFalse("Overlay circle crop must remain false", state.isOverlayCircleCrop)

        state.commitToolSession("Apply Circle Crop")
        state.activeToolSetting = null

        // Verify Export renders the exact same circle center and radius
        val exportClip = state.mainClips.first()
        assertTrue(exportClip.isCircleCrop)
        val expBmp = createSolidBitmap(180, 320, Color.GREEN)
        val circleRect = com.example.ui.screens.computeTrueCircleCropRect(
            180f, 320f, exportClip.circleCenterX, exportClip.circleCenterY, exportClip.circleSizePct
        )
        val proj = Media3VideoExporter.CanvasProjection(vpW = 180f, vpH = 320f, vidDispW = 180f, vidDispH = 320f)
        val cfg = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 180f,
            canvasViewportHeight = 320f,
            videoDisplayWidth = 180f,
            videoDisplayHeight = 320f,
            trackOrder = listOf("main"),
            layers = listOf(
                Media3VideoExporter.LayerExportSpec(
                    clipId = "main_c",
                    trackType = "main",
                    mediaType = "Photo",
                    startSecs = 0f,
                    durationSecs = 5f,
                    isCircleCrop = exportClip.isCircleCrop,
                    circleCenterX = exportClip.circleCenterX,
                    circleCenterY = exportClip.circleCenterY,
                    circleSizePct = exportClip.circleSizePct
                )
            )
        )
        val rendered = Media3VideoExporter.renderMultiLayerFrameBitmap(
            targetW = 180,
            targetH = 320,
            projectTimeSecs = 0.5f,
            layerBitmaps = mapOf("main_c" to expBmp),
            config = cfg,
            proj = proj
        )
        // Inside circle center -> GREEN
        assertEquals(Color.GREEN, rendered.getPixel(circleRect.centerX.toInt(), circleRect.centerY.toInt()))
        // Below circle center outside radius -> BLACK (cropped out cleanly)
        val outsideY = (circleRect.bottom + 12f).toInt().coerceAtMost(315)
        assertEquals(Color.BLACK, rendered.getPixel(circleRect.centerX.toInt(), outsideY))
    }

    @Test
    fun `small crop box keeps center move and edge handles reachable under high-density touch slops`() {
        // 120x120 crop box with 3x density slops (cornerSlop=90px, edgeSlop=66px)
        assertEquals(
            RectCropHandle.MOVE_BOX,
            classifyRectCropHitTarget(160f, 160f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
        assertEquals(
            RectCropHandle.LEFT_EDGE,
            classifyRectCropHitTarget(100f, 160f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
        assertEquals(
            RectCropHandle.RIGHT_EDGE,
            classifyRectCropHitTarget(220f, 160f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
        assertEquals(
            RectCropHandle.TOP_EDGE,
            classifyRectCropHitTarget(160f, 100f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
        assertEquals(
            RectCropHandle.BOTTOM_EDGE,
            classifyRectCropHitTarget(160f, 220f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
        assertEquals(
            RectCropHandle.BOTTOM_RIGHT,
            classifyRectCropHitTarget(220f, 220f, 100f, 100f, 220f, 220f, 90f, 66f)
        )
    }

    @Test
    @Config(qualifiers = "w420dp-h840dp")
    fun `full EditorScreen Crop flow keeps canvas dimensions locked, unblocks bottom-right corner, avoids duplicate Done, and restores preset on Discard and Undo`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainPhotoFile = createTempImageFile("full_screen_crop_main.png", 360, 640, Color.RED)
        val overlayPhotoFile = createTempImageFile("full_screen_crop_ov.png", 200, 200, Color.YELLOW)

        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        val mainClip = TimelineClip(
            id = "m_full",
            trackType = "main",
            name = "MainPhoto",
            uri = Uri.fromFile(mainPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            posX = 12f,
            posY = -18f,
            scale = 1.0f
        )
        val ovClip = TimelineClip(
            id = "ov_full",
            trackType = "overlay",
            name = "OvPhoto",
            uri = Uri.fromFile(overlayPhotoFile),
            mediaType = "Photo",
            durationSecs = 5f,
            scale = 1.0f
        )
        state.mainClips = listOf(mainClip)
        state.mainMediaName = mainClip.name
        state.mainMediaUri = mainClip.uri
        state.mainMediaType = "Photo"
        state.positionX = 12f
        state.positionY = -18f
        state.overlayClips = listOf(ovClip)
        state.overlayMediaName = ovClip.name
        state.overlayMediaUri = ovClip.uri
        state.overlayMediaType = "Photo"
        state.selectedTrackType = "main"
        state.selectedClipId = mainClip.id

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(400.dp, 820.dp)) {
                    EditorScreen(
                        initialRatio = "9:16",
                        externalState = state,
                        onNavigateBack = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val boundsBeforeCrop = composeTestRule.onNodeWithTag("video_preview_frame", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Expected full viewport canvas height, got ${boundsBeforeCrop.height}", boundsBeforeCrop.height > 200f)
        composeTestRule.onNodeWithTag("fullscreen_toggle", useUnmergedTree = true).assertExists()

        // 1. Open Crop from real bottom bar
        composeTestRule.onNodeWithTag("bottom_tool_crop", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()

        val boundsDuringCrop = composeTestRule.onNodeWithTag("video_preview_frame", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val posXWhenOpened = state.positionX
        val posYWhenOpened = state.positionY
        assertEquals("Canvas width must NOT change when Crop opens", boundsBeforeCrop.width, boundsDuringCrop.width, 0.5f)
        assertEquals("Canvas height must NOT change when Crop opens", boundsBeforeCrop.height, boundsDuringCrop.height, 0.5f)

        // Single confirm flow: fullscreen_toggle is hidden and no duplicate "Done" button exists
        composeTestRule.onAllNodesWithTag("fullscreen_toggle", useUnmergedTree = true).assertCountEquals(0)
        composeTestRule.onAllNodesWithText("Done", useUnmergedTree = true).assertCountEquals(0)
        composeTestRule.onNodeWithTag("tool_drawer_apply_button", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("tool_drawer_discard_button", useUnmergedTree = true).assertExists()

        // 2. Select 1:1 preset then press Discard -> must restore BOTH bounds (0..100) AND activeCropPreset ("Free")
        composeTestRule.onNodeWithTag("crop_preset_1:1", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals("1:1", state.activeCropPreset)
        assertTrue(state.cropTop > 10f)

        composeTestRule.onNodeWithTag("tool_drawer_discard_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals(0f, state.cropTop, 0.01f)
        assertEquals(100f, state.cropBottom, 0.01f)
        assertEquals("Free", state.activeCropPreset)
        assertEquals("Layer posX must NOT drift across Crop cancel", posXWhenOpened, state.positionX, 0.05f)
        assertEquals("Layer posY must NOT drift across Crop cancel", posYWhenOpened, state.positionY, 0.05f)
        composeTestRule.onNodeWithTag("fullscreen_toggle", useUnmergedTree = true).assertExists()

        // 3. Re-open Crop and drag ALL 4 CORNERS + MOVE_BOX directly on canvas
        composeTestRule.onNodeWithTag("bottom_tool_crop", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals("Crop", state.activeToolSetting)
        assertEquals("Free", state.activeCropPreset)

        val previewNode = composeTestRule.onNodeWithTag("video_preview_frame", useUnmergedTree = true)
        val pBounds = previewNode.fetchSemanticsNode().boundsInRoot
        val w = pBounds.width
        val h = pBounds.height
        val layerRight = (w - 4f + state.positionX).coerceIn(2f, w - 2f)
        val layerBottom = (h - 4f + state.positionY).coerceIn(2f, h - 2f)
        val layerLeft = (4f + state.positionX).coerceIn(2f, w - 2f)
        val layerTop = (4f + state.positionY).coerceIn(2f, h - 2f)

        // Bottom-Right corner inward (previously hijacked by fullscreen_toggle!)
        previewNode.performTouchInput {
            down(Offset(layerRight, layerBottom))
            moveBy(Offset(-w * 0.18f, -h * 0.16f))
            up()
        }
        composeTestRule.waitForIdle()
        assertFalse("Dragging bottom-right corner must NEVER open fullscreen", state.isFullScreenPreviewActive)
        assertTrue("Bottom-right corner drag must crop right (${state.cropRight})", state.cropRight < 88f)
        assertTrue("Bottom-right corner drag must crop bottom (${state.cropBottom})", state.cropBottom < 88f)

        // Top-Left corner inward
        previewNode.performTouchInput {
            down(Offset(layerLeft, layerTop))
            moveBy(Offset(w * 0.15f, h * 0.14f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Top-left corner drag must crop left (${state.cropLeft})", state.cropLeft > 10f)
        assertTrue("Top-left corner drag must crop top (${state.cropTop})", state.cropTop > 10f)

        // Top-Right corner inward (current right/top handle position)
        val trX = (w * (state.cropRight / 100f) + state.positionX).coerceIn(2f, w - 2f)
        val trY = (h * (state.cropTop / 100f) + state.positionY).coerceIn(2f, h - 2f)
        val rightBeforeTR = state.cropRight
        val topBeforeTR = state.cropTop
        previewNode.performTouchInput {
            down(Offset(trX, trY))
            moveBy(Offset(-w * 0.08f, h * 0.08f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Top-right corner drag must reduce right (${state.cropRight} < $rightBeforeTR)", state.cropRight < rightBeforeTR - 3f)
        assertTrue("Top-right corner drag must increase top (${state.cropTop} > $topBeforeTR)", state.cropTop > topBeforeTR + 3f)

        // Bottom-Left corner inward (current left/bottom handle position)
        val blX = (w * (state.cropLeft / 100f) + state.positionX).coerceIn(2f, w - 2f)
        val blY = (h * (state.cropBottom / 100f) + state.positionY).coerceIn(2f, h - 2f)
        val leftBeforeBL = state.cropLeft
        val bottomBeforeBL = state.cropBottom
        previewNode.performTouchInput {
            down(Offset(blX, blY))
            moveBy(Offset(w * 0.08f, -h * 0.08f))
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("Bottom-left corner drag must increase left (${state.cropLeft} > $leftBeforeBL)", state.cropLeft > leftBeforeBL + 3f)
        assertTrue("Bottom-left corner drag must reduce bottom (${state.cropBottom} < $bottomBeforeBL)", state.cropBottom < bottomBeforeBL - 3f)

        // Move center of crop frame without resizing
        val midX = (w * ((state.cropLeft + state.cropRight) * 0.5f / 100f) + state.positionX).coerceIn(2f, w - 2f)
        val midY = (h * ((state.cropTop + state.cropBottom) * 0.5f / 100f) + state.positionY).coerceIn(2f, h - 2f)
        val spanWBeforeMove = state.cropRight - state.cropLeft
        val spanHBeforeMove = state.cropBottom - state.cropTop
        val leftBeforeMove = state.cropLeft
        previewNode.performTouchInput {
            down(Offset(midX, midY))
            moveBy(Offset(w * 0.06f, h * 0.05f))
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals("Moving crop frame must preserve width", spanWBeforeMove, state.cropRight - state.cropLeft, 0.5f)
        assertEquals("Moving crop frame must preserve height", spanHBeforeMove, state.cropBottom - state.cropTop, 0.5f)
        assertTrue("Moving crop frame must shift box right", state.cropLeft > leftBeforeMove + 2f)

        // Apply via single drawer button -> canvas dimensions stay identical
        composeTestRule.onNodeWithTag("tool_drawer_apply_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()

        val boundsAfterCrop = composeTestRule.onNodeWithTag("video_preview_frame", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(boundsBeforeCrop.width, boundsAfterCrop.width, 0.5f)
        assertEquals(boundsBeforeCrop.height, boundsAfterCrop.height, 0.5f)
        assertEquals(state.cropLeft, state.mainClips.first().cropLeft, 0.01f)
        assertEquals(0f, state.overlayClips.first().cropLeft, 0.01f)

        // Undo & Redo
        val appliedRight = state.cropRight
        state.performUndo()
        assertEquals(0f, state.cropLeft, 0.01f)
        assertEquals(100f, state.cropRight, 0.01f)
        state.performRedo()
        assertEquals(appliedRight, state.cropRight, 0.01f)
    }

    @Test
    fun `TextureView outline provider clips rectangular flipped and 1-to-1 circle crop accurately`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tv = TextureView(ctx)
        tv.layout(0, 0, 200, 400)

        // Flipped-H rectangular crop [10%..70%, 20%..80%] -> in flipped TV space: [30%..90%] = [60..180]
        applyTextureViewCropOutline(
            textureView = tv,
            hasCrop = true,
            isCropToolActive = false,
            cropLeft = 10f,
            cropTop = 20f,
            cropRight = 70f,
            cropBottom = 80f,
            isCircle = false,
            circleCenterX = 0.5f,
            circleCenterY = 0.5f,
            circleSizePct = 80f,
            flipH = true,
            flipV = false
        )
        assertTrue(tv.clipToOutline)
        val rectOutline = AndroidOutline()
        tv.outlineProvider.getOutline(tv, rectOutline)
        val outRect = android.graphics.Rect()
        assertTrue(rectOutline.getRect(outRect))
        assertEquals(60, outRect.left)
        assertEquals(80, outRect.top)
        assertEquals(180, outRect.right)
        assertEquals(320, outRect.bottom)

        // 1:1 Circle crop (size 50% of min(200,400)=100px diameter)
        applyTextureViewCropOutline(
            textureView = tv,
            hasCrop = true,
            isCropToolActive = false,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 100f,
            cropBottom = 100f,
            isCircle = true,
            circleCenterX = 0.25f,
            circleCenterY = 0.5f,
            circleSizePct = 50f,
            flipH = false,
            flipV = false
        )
        val circleOutline = AndroidOutline()
        tv.outlineProvider.getOutline(tv, circleOutline)
        val circleRect = android.graphics.Rect()
        assertTrue(circleOutline.getRect(circleRect))
        assertEquals("TextureView circle outline width must equal height (1:1)", circleRect.width(), circleRect.height())
        assertEquals(100, circleRect.width())
        assertEquals(50, circleRect.centerX())
        assertEquals(200, circleRect.centerY())

        // Disabled while actively cropping
        applyTextureViewCropOutline(
            textureView = tv,
            hasCrop = true,
            isCropToolActive = true,
            cropLeft = 10f,
            cropTop = 20f,
            cropRight = 70f,
            cropBottom = 80f,
            isCircle = false,
            circleCenterX = 0.5f,
            circleCenterY = 0.5f,
            circleSizePct = 80f,
            flipH = false,
            flipV = false
        )
        assertFalse(tv.clipToOutline)
    }

    @Test
    fun `single mismatched-aspect main layer exports proportionally without stretching`() {
        // 16:9 main photo rendered in 9:16 export even if config.videoDisplayWidth had stale 9:16 dims
        val src16x9 = createSolidBitmap(320, 180, Color.MAGENTA)
        val proj = Media3VideoExporter.CanvasProjection(vpW = 180f, vpH = 320f, vidDispW = 180f, vidDispH = 320f)
        val cfg = Media3VideoExporter.ExportConfig(
            canvasViewportWidth = 180f,
            canvasViewportHeight = 320f,
            videoDisplayWidth = 180f,
            videoDisplayHeight = 320f,
            trackOrder = listOf("main"),
            layers = listOf(
                Media3VideoExporter.LayerExportSpec(
                    clipId = "m_16_9",
                    trackType = "main",
                    mediaType = "Photo",
                    startSecs = 0f,
                    durationSecs = 5f,
                    cropLeft = 0f,
                    cropTop = 0f,
                    cropRight = 100f,
                    cropBottom = 100f
                )
            )
        )
        val out = Media3VideoExporter.renderMultiLayerFrameBitmap(
            targetW = 180,
            targetH = 320,
            projectTimeSecs = 0.5f,
            layerBitmaps = mapOf("m_16_9" to src16x9),
            config = cfg,
            proj = proj
        )
        // Height of fitted 16:9 inside 180px wide = 101.25px => centered around y=160 [109..211]
        // Center is MAGENTA; top/bottom letterbox areas (y=40, y=280) must be BLACK (not stretched to fill height!)
        assertEquals(Color.MAGENTA, out.getPixel(90, 160))
        assertEquals(Color.BLACK, out.getPixel(90, 40))
        assertEquals(Color.BLACK, out.getPixel(90, 280))
    }

    @Test
    fun `FullscreenPreviewOverlay composes cropped main photo and overlay without errors`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainPhotoFile = createTempImageFile("fs_crop_main.png", 180, 320, Color.BLUE)
        val ovPhotoFile = createTempImageFile("fs_crop_ov.png", 160, 160, Color.RED)
        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        state.mainClips = listOf(
            TimelineClip(
                id = "m_fs",
                trackType = "main",
                name = "Main",
                uri = Uri.fromFile(mainPhotoFile),
                mediaType = "Photo",
                cropLeft = 15f,
                cropTop = 10f,
                cropRight = 85f,
                cropBottom = 90f
            )
        )
        state.overlayClips = listOf(
            TimelineClip(
                id = "o_fs",
                trackType = "overlay",
                name = "Ov",
                uri = Uri.fromFile(ovPhotoFile),
                mediaType = "Photo",
                isCircleCrop = true,
                circleCenterX = 0.5f,
                circleCenterY = 0.5f,
                circleSizePct = 60f
            )
        )
        state.selectedTrackType = "main"
        state.selectedClipId = "m_fs"
        state.cropLeft = 15f
        state.cropTop = 10f
        state.cropRight = 85f
        state.cropBottom = 90f

        composeTestRule.setContent {
            MyApplicationTheme {
                FullscreenPreviewOverlay(
                    currentRatio = state.currentRatio,
                    customRatioValue = state.customRatioValue,
                    mainMediaName = "Main",
                    mainMediaUri = Uri.fromFile(mainPhotoFile),
                    mainMediaType = "Photo",
                    isPlaying = false,
                    currentTimeSecs = 0f,
                    maxProjectDurationSecs = 10f,
                    speedMultiplier = 1f,
                    positionX = 0f,
                    positionY = 0f,
                    hasTextLayer = false,
                    textLayerContent = "",
                    overlayMediaName = "Ov",
                    overlayMediaUri = Uri.fromFile(ovPhotoFile),
                    overlayMediaType = "Photo",
                    overlayPositionX = 0f,
                    overlayPositionY = 0f,
                    selectedTrackType = state.selectedTrackType,
                    onPlayPauseToggle = {},
                    onSeek = {},
                    onRewind = {},
                    onClose = {},
                    onAddMediaClick = {},
                    editorState = state
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("FULLSCREEN CINEMATIC PREVIEW", useUnmergedTree = true).assertExists()
    }
}
