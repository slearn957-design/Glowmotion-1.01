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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.ChromaSettingsView
import com.example.ui.screens.EditorCanvasView
import com.example.ui.screens.EditorTimelineSequencer
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.ProjectPersistenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChromaKeyVideoBakeWorkflowTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val tempFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ChromaKeyFrameBaker.clearAllCache(ctx)
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
    }

    private fun createDummyVideoFile(ctx: Context, fileName: String): File {
        val f = File(ctx.filesDir, fileName)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(256) { (it % 127).toByte() })
        tempFiles.add(f)
        return f
    }

    private fun createGreenSubjectFrame(width: Int = 200, height: Int = 200): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Left half bright green (#00FF00), right half bright red subject (#FF2020)
        canvas.drawRect(0f, 0f, width * 0.55f, height.toFloat(), Paint().apply { color = Color.rgb(0, 255, 0) })
        canvas.drawRect(width * 0.55f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.rgb(255, 32, 32) })
        return bmp
    }

    private fun registerSyntheticGreenVideo(
        file: File,
        width: Int = 200,
        height: Int = 200,
        fps: Int = 10,
        frameCount: Int = 6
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
            ShadowMediaMetadataRetriever.addFrame(ds, exactUs, createGreenSubjectFrame(width, height))
        }
    }

    private fun awaitChromaBakeIdle(state: VideoEditorState, timeoutMs: Long = 15_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()
            val job = state.chromaBakeJob
            if (!state.isChromaBaking && (job == null || job.isCompleted)) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeTestRule.waitForIdle()
                return
            }
            Thread.sleep(20L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `aim drag stays responsive without baking until release then samples color and bakes all video frames`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "chroma_aim_test.mp4")
            registerSyntheticGreenVideo(videoFile, fps = 10, frameCount = 6)
            val videoUri = Uri.fromFile(videoFile)

            val state = VideoEditorState(
                initialRatio = "1:1",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_chroma_aim"
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }

            val mainClip = state.importMainMedia(
                uri = videoUri,
                name = "chroma_aim_test.mp4",
                mediaType = "Video",
                durationSecs = 0.6f
            )
            state.selectClip("main", mainClip.id)
            state.activeToolSetting = "Chroma Key"
            state.isChromaAimActive = true

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(360.dp, 360.dp)) {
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
            Thread.sleep(150L)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()

            // Start dragging Aim reticle to the left (green region) WITHOUT releasing finger yet
            composeTestRule.onNodeWithTag("chroma_aim_reticle", useUnmergedTree = true)
                .performTouchInput {
                    down(center)
                    moveBy(androidx.compose.ui.geometry.Offset(-80f, 0f))
                }
            composeTestRule.waitForIdle()

            assertTrue("Aim drag must set isChromaAimDragging=true", state.isChromaAimDragging)
            assertFalse("Chroma baking MUST NOT start while Aim reticle is still being dragged", state.isChromaBaking)
            assertFalse("Chroma Key must stay disabled until Aim pointer release if it started OFF", state.activeLayerChromaEnabled())

            // Release finger -> samples green pixel and starts frame-by-frame video baking
            composeTestRule.onNodeWithTag("chroma_aim_reticle", useUnmergedTree = true)
                .performTouchInput { up() }
            composeTestRule.waitForIdle()

            assertFalse("Pointer release must clear isChromaAimDragging", state.isChromaAimDragging)
            assertTrue("Aim release must enable Chroma Key", state.activeLayerChromaEnabled())
            val sampled = state.chromaCustomColor.toArgb()
            assertTrue(
                "Sampled Aim color should be green-dominant (was #${Integer.toHexString(sampled)})",
                Color.green(sampled) > Color.red(sampled) && Color.green(sampled) > Color.blue(sampled)
            )

            awaitChromaBakeIdle(state)

            val sig = state.getChromaSignatureForClip(
                state.mainClips.first { it.id == mainClip.id },
                isSelected = true
            )
            assertEquals(sig, state.completedChromaSignatures[mainClip.id])
            assertTrue(
                "Full video bake must write _done.ok manifest for signature",
                ChromaKeyFrameBaker.hasBakedManifest(ctx, mainClip.id, sig)
            )
            assertEquals(6, state.chromaTotalFrames)
            assertEquals(6, state.chromaProcessedFrames)

            val bakedFrame = ChromaKeyFrameBaker.getBakedFrameForExportSync(
                context = ctx,
                clipId = mainClip.id,
                signature = sig,
                localSourceTimeSecs = 0.2f,
                sourceOffsetSecs = 0f,
                fps = 10f
            )
            assertNotNull("Baked frame PNG must be retrievable for preview and export", bakedFrame)
            val greenPixelAlpha = Color.alpha(bakedFrame!!.getPixel(25, 100))
            val redPixelAlpha = Color.alpha(bakedFrame.getPixel(170, 100))
            assertEquals("Green background pixel must become transparent", 0, greenPixelAlpha)
            assertEquals("Red foreground subject pixel must remain opaque", 255, redPixelAlpha)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `slider release triggers full-frame video bake while photo clips skip multi-frame progress UI`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "chroma_slider_test.mp4")
            registerSyntheticGreenVideo(videoFile, fps = 10, frameCount = 5)
            val videoUri = Uri.fromFile(videoFile)

            val state = VideoEditorState(
                initialRatio = "9:16",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_chroma_slider"
            }

            val videoClip = state.importMainMedia(
                uri = videoUri,
                name = "chroma_slider_test.mp4",
                mediaType = "Video",
                durationSecs = 0.5f
            )
            state.selectClip("main", videoClip.id)
            state.beginToolSession("Chroma Key")

            composeTestRule.setContent {
                MyApplicationTheme {
                    Box(modifier = Modifier.size(380.dp, 260.dp)) {
                        ChromaSettingsView(state = state.buildStateHolder())
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Swipe Color Remover slider -> onValueChangeFinished triggers bake automatically
            composeTestRule.onNodeWithTag("chroma_threshold_slider", useUnmergedTree = true)
                .performTouchInput { swipeRight(startX = centerX, endX = right - 4f) }
            composeTestRule.waitForIdle()

            awaitChromaBakeIdle(state)

            assertTrue(state.chromaKeyThreshold > 70f)
            assertEquals(5, state.chromaTotalFrames)
            assertEquals(5, state.chromaProcessedFrames)
            assertNotNull(state.completedChromaSignatures[videoClip.id])

            // Photo clip should NOT launch multi-frame progress state
            val photoClip = TimelineClip(
                id = "ov_photo",
                trackType = "overlay",
                name = "Cutout.png",
                uri = Uri.parse("file:///tmp/photo.png"),
                mediaType = "Photo",
                durationSecs = 3f,
                chromaKeyEnabled = true
            )
            composeTestRule.runOnUiThread {
                state.overlayClips = listOf(photoClip)
                state.selectClip("overlay", photoClip.id)
                state.triggerChromaKeyVideoBake(photoClip.id)
            }
            composeTestRule.waitForIdle()
            assertFalse("Photo clips must not trigger multi-frame video baking UI", state.isChromaBaking)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `minimized background Chroma Key renders progress badge on canvas and View Cancel banner on timeline`() {
        val state = VideoEditorState(initialRatio = "9:16").apply {
            isChromaBaking = true
            chromaProcessedFrames = 28
            chromaTotalFrames = 1729
            chromaProgressPercent = 1.6f
            activeChromaBakeClipId = "m_bg"
            minimizeChromaKeyInBackground()
        }

        assertTrue(state.isChromaBaking)
        assertTrue(state.isChromaMinimizedInBackground)

        composeTestRule.setContent {
            MyApplicationTheme {
                androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxWidth().height(560.dp)) {
                    EditorCanvasView(
                        state = state,
                        mainExoPlayer = null,
                        overlayExoPlayer = null,
                        onSaveHistory = {},
                        onShowAddSheet = {},
                        modifier = Modifier.fillMaxWidth().height(260.dp)
                    )
                    Box(modifier = Modifier.fillMaxWidth().height(280.dp)) {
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
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("canvas_bg_chroma_badge", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Chroma 28/1729", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("background_chroma_banner", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("BG Chroma 28/1729 fr", useUnmergedTree = true).assertIsDisplayed()

        composeTestRule.onNodeWithTag("canvas_bg_chroma_badge", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals("Chroma Key", state.activeToolSetting)
        assertFalse(state.isChromaMinimizedInBackground)

        // Minimize again and reopen via timeline View button, then cancel via banner Cancel button
        composeTestRule.runOnUiThread {
            state.minimizeChromaKeyInBackground()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("background_chroma_open_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals("Chroma Key", state.activeToolSetting)

        composeTestRule.onNodeWithTag("background_chroma_cancel_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertFalse(state.isChromaBaking)
        assertEquals(0, state.chromaTotalFrames)
    }

    @Test
    fun `per-layer up down reordering moves only selected overlay or text layer and persists across project reload`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val state = VideoEditorState(initialRatio = "9:16", context = ctx).apply {
            projectId = "proj_per_layer_order"
        }

        val mainFile = createDummyVideoFile(ctx, "order_main.mp4")
        val ov1File = createDummyVideoFile(ctx, "order_ov1.png")
        val ov2File = createDummyVideoFile(ctx, "order_ov2.png")
        val main = state.importMainMedia(Uri.fromFile(mainFile), "Main", "Video", 5f)
        val ov1 = state.importOverlayMedia(Uri.fromFile(ov1File), "Overlay 1", "Photo", 5f)
        val ov2 = state.importOverlayMedia(Uri.fromFile(ov2File), "Overlay 2", "Photo", 5f)
        val txt1 = state.addNewTextLayer("Title One", 4f)
        val txt2 = state.addNewTextLayer("Title Two", 4f)

        val initialOrder = state.getOrderedLayerTokens()
        assertTrue(initialOrder.indexOf("clip:${ov2.id}") < initialOrder.indexOf("clip:${ov1.id}"))
        assertTrue(initialOrder.indexOf("clip:${txt2.id}") < initialOrder.indexOf("clip:${txt1.id}"))
        assertTrue(initialOrder.contains("clip:${main.id}"))

        // Select ONLY Overlay 1 and move it up once -> passes Overlay 2 without disturbing Text 1/Text 2
        state.selectClip("overlay", ov1.id)
        assertTrue(state.swapLayerUp())
        val afterOvMove = state.getOrderedLayerTokens()
        assertTrue(
            "Overlay 1 must move above Overlay 2 independently",
            afterOvMove.indexOf("clip:${ov1.id}") < afterOvMove.indexOf("clip:${ov2.id}")
        )
        assertEquals(0, afterOvMove.indexOf("clip:${txt2.id}"))
        assertEquals(1, afterOvMove.indexOf("clip:${txt1.id}"))

        // Select ONLY Text 1 and move it up above Text 2
        state.selectClip("text", txt1.id)
        assertTrue(state.swapLayerUp())
        val afterTextMove = state.getOrderedLayerTokens()
        assertTrue(
            "Text 1 must move above Text 2 independently",
            afterTextMove.indexOf("clip:${txt1.id}") < afterTextMove.indexOf("clip:${txt2.id}")
        )

        // Save and reload project JSON -> custom per-layer order must round-trip cleanly
        assertTrue(ProjectPersistenceManager.saveProject(ctx, state))
        val reloaded = VideoEditorState(initialRatio = "9:16", context = ctx)
        val loadRes = ProjectPersistenceManager.loadProject(ctx, state.projectId, reloaded)
        assertTrue(loadRes.loaded)
        assertTrue(reloaded.hasCustomPerLayerOrder)
        assertEquals(afterTextMove, reloaded.getOrderedLayerTokens())
    }

    @Test
    fun `chroma key affects only selected overlay among overlapping overlays and applies to right target`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val state = VideoEditorState(initialRatio = "9:16", context = ctx)

        val main = state.importMainMedia(Uri.parse("file:///tmp/main.mp4"), "Main", "Video", 6f)
        val ov1 = state.importOverlayMedia(Uri.parse("file:///tmp/ov1.png"), "Green Overlay 1", "Photo", 5f)
        val ov2 = state.importOverlayMedia(Uri.parse("file:///tmp/ov2.png"), "Green Overlay 2", "Photo", 5f)

        // Select the second overlapping overlay explicitly at time 0
        state.currentTimeSecs = 0.5f
        state.selectClip("overlay", ov2.id)
        assertEquals("overlay", state.selectedTrackType)
        assertEquals(ov2.id, state.selectedClipId)

        // Open Chroma Key session and modify via holder (same path as ChromaSettingsView)
        state.beginToolSession("Chroma Key")
        val holder = state.buildStateHolder()
        val pickedColor = androidx.compose.ui.graphics.Color(0xFF00FF44)
        holder.onChromaKeyEnabledChange(true)
        holder.onChromaCustomColorChange(pickedColor)
        holder.onChromaKeyThresholdChange(72f)
        holder.onChromaKeyFeatherChange(24f)
        holder.onChromaKeySpillChange(33f)

        // Commit / Apply Chroma Key
        state.commitToolSession("Apply Chroma Key")
        state.activeToolSetting = null

        val updatedMain = state.mainClips.first { it.id == main.id }
        val updatedOv1 = state.overlayClips.first { it.id == ov1.id }
        val updatedOv2 = state.overlayClips.first { it.id == ov2.id }

        // ONLY ov2 must have Chroma Key applied; ov1 and main must remain untouched
        assertTrue("Selected ov2 must have chromaKeyEnabled=true", updatedOv2.chromaKeyEnabled)
        assertEquals(pickedColor.toArgb(), updatedOv2.chromaCustomColor.toArgb())
        assertEquals(72f, updatedOv2.chromaKeyThreshold, 0.01f)
        assertEquals(24f, updatedOv2.chromaKeyFeather, 0.01f)
        assertEquals(33f, updatedOv2.chromaKeySpill, 0.01f)

        assertFalse("Unselected ov1 must NOT inherit Chroma Key", updatedOv1.chromaKeyEnabled)
        assertFalse("Main clip must NOT inherit Chroma Key", updatedMain.chromaKeyEnabled)

        // Re-selecting ov1 must load ov1's own disabled Chroma state rather than ov2's values
        state.selectClip("overlay", ov1.id)
        state.beginToolSession("Chroma Key")
        assertFalse(state.chromaKeyEnabled)

        // Re-selecting ov2 must restore ov2's applied Chroma Key state
        state.discardToolSession()
        state.selectClip("overlay", ov2.id)
        state.beginToolSession("Chroma Key")
        assertTrue(state.chromaKeyEnabled)
        assertEquals(pickedColor.toArgb(), state.chromaCustomColor.toArgb())
        assertEquals(72f, state.chromaKeyThreshold, 0.01f)
    }

    @Test
    fun `multiple text layers added at same timestamp stack separately with staggered positions and isolated edits`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        state.currentTimeSecs = 1.0f

        val t1 = state.addNewTextLayer("First Title", 4f)
        val t2 = state.addNewTextLayer("Second Title", 4f)
        val t3 = state.addNewTextLayer("Third Title", 4f)

        assertEquals(3, state.textClips.size)
        // Distinct lane indices so timeline entries never collapse into one row
        assertEquals(listOf(0, 1, 2), state.textClips.map { it.laneIndex }.sorted())

        // Distinct non-overlapping vertical offsets so texts don't render directly inside each other
        assertTrue("t2 must be staggered above t1 on canvas", t2.posY < t1.posY)
        assertTrue("t3 must be staggered above t2 on canvas", t3.posY < t2.posY)

        // Stacked separately in layer order (newest text on top)
        val ordered = state.getOrderedLayerTokens()
        assertTrue(ordered.indexOf("clip:${t3.id}") < ordered.indexOf("clip:${t2.id}"))
        assertTrue(ordered.indexOf("clip:${t2.id}") < ordered.indexOf("clip:${t1.id}"))

        // Editing Text 2 via Edit / TextSettingsView holder updates ONLY Text 2
        state.selectClip("text", t2.id)
        state.beginToolSession("Edit")
        val holder = state.buildStateHolder()
        assertEquals("Second Title", holder.textLayerContent)
        holder.onTextLayerContentChange("Edited Middle Line")
        holder.onTextFontStyleChange("Monospace")

        assertEquals("First Title", state.textClips.first { it.id == t1.id }.textContent)
        assertEquals("Edited Middle Line", state.textClips.first { it.id == t2.id }.textContent)
        assertEquals("Monospace", state.textClips.first { it.id == t2.id }.textFontStyle)
        assertEquals("Third Title", state.textClips.first { it.id == t3.id }.textContent)
        assertEquals("SansSerif", state.textClips.first { it.id == t1.id }.textFontStyle)
        assertEquals("SansSerif", state.textClips.first { it.id == t3.id }.textFontStyle)
    }

    @Test
    fun `chroma ON OFF switch is compact and toggles cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        val main = state.importMainMedia(Uri.parse("file:///tmp/compact_toggle.png"), "Photo", "Photo", 4f)
        state.selectClip("main", main.id)
        state.beginToolSession("Chroma Key")

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(380.dp, 260.dp)) {
                    ChromaSettingsView(state = state.buildStateHolder())
                }
            }
        }
        composeTestRule.waitForIdle()

        val switchNode = composeTestRule.onNodeWithTag("chroma_enable_switch", useUnmergedTree = true)
        switchNode.assertIsDisplayed()
        val bounds = switchNode.getUnclippedBoundsInRoot()
        assertTrue("Chroma ON/OFF switch width (${bounds.width}) should be compact <= 36.dp", bounds.width <= 36.dp)
        assertTrue("Chroma ON/OFF switch height (${bounds.height}) should be compact <= 24.dp", bounds.height <= 24.dp)

        assertFalse(state.chromaKeyEnabled)
        switchNode.performClick()
        composeTestRule.waitForIdle()
        assertTrue(state.chromaKeyEnabled)

        switchNode.performClick()
        composeTestRule.waitForIdle()
        assertFalse(state.chromaKeyEnabled)
    }

    @Test
    fun `five layers on canvas remain all visible when selecting and unselecting a layer`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val state = VideoEditorState(initialRatio = "9:16", context = ctx)
        val mainFile = createDummyVideoFile(ctx, "five_main.mp4")
        val ov1File = createDummyVideoFile(ctx, "five_ov1.mp4")
        val ov2File = createDummyVideoFile(ctx, "five_ov2.mp4")
        val phFile = createDummyVideoFile(ctx, "five_photo.png")
        val ov2Uri = Uri.fromFile(ov2File)
        val ov1Uri = Uri.fromFile(ov1File)
        val mainUri = Uri.fromFile(mainFile)
        val phUri = Uri.fromFile(phFile)

        // Register deterministic frame bitmaps for all video files
        registerSyntheticGreenVideo(mainFile)
        registerSyntheticGreenVideo(ov1File)
        registerSyntheticGreenVideo(ov2File)

        state.importMainMedia(mainUri, "Main5.mp4", "Video", 8f)
        state.importOverlayMedia(ov1Uri, "Overlay1.mp4", "Video", 8f)
        val ov2 = state.importOverlayMedia(ov2Uri, "Overlay2.mp4", "Video", 8f)
        state.importPhotoMedia(phUri, "Sticker.png", 8f)
        state.addNewTextLayer("Layer 5 Text", 6f)

        state.currentTimeSecs = 0f
        state.selectClip("overlay", ov2.id)

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(380.dp, 460.dp)) {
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
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.onAllNodesWithContentDescription("Overlay Video Frame", useUnmergedTree = true).fetchSemanticsNodes().size == 2
        }

        // While ov2 is selected, all 5 layers must render (1 Main + 2 Video Overlays + 1 Photo Overlay + 1 Text)
        composeTestRule.onNodeWithText("Layer 5 Text", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            "Both video overlays must remain rendered while ov2 is selected",
            2,
            composeTestRule.onAllNodesWithContentDescription("Overlay Video Frame", useUnmergedTree = true).fetchSemanticsNodes().size
        )
        composeTestRule.onAllNodesWithContentDescription("Overlay Photo Track", useUnmergedTree = true)[0].assertIsDisplayed()

        // Unselect all layers -> every single one of the 5 layers must stay rendered
        composeTestRule.runOnUiThread {
            state.selectedTrackType = null
            state.selectedClipId = null
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.onAllNodesWithContentDescription("Overlay Video Frame", useUnmergedTree = true).fetchSemanticsNodes().size == 2
        }

        composeTestRule.onNodeWithText("Layer 5 Text", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            "Both video overlays must remain rendered after unselecting",
            2,
            composeTestRule.onAllNodesWithContentDescription("Overlay Video Frame", useUnmergedTree = true).fetchSemanticsNodes().size
        )
        composeTestRule.onAllNodesWithContentDescription("Overlay Photo Track", useUnmergedTree = true)[0].assertIsDisplayed()
    }
}

