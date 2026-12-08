package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.MotionTrackSettingsView
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionTrackButtonWorkflowTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val tempFiles = mutableListOf<File>()

    @After
    fun tearDown() {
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

    private fun drawMovingTargetFrame(
        width: Int,
        height: Int,
        normX: Float,
        normY: Float
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(18, 22, 34))
        val gridPaint = Paint().apply {
            color = Color.rgb(38, 46, 68)
            strokeWidth = 1f
        }
        var gx = 0
        while (gx < width) {
            canvas.drawLine(gx.toFloat(), 0f, gx.toFloat(), height.toFloat(), gridPaint)
            gx += 20
        }
        var gy = 0
        while (gy < height) {
            canvas.drawLine(0f, gy.toFloat(), width.toFloat(), gy.toFloat(), gridPaint)
            gy += 20
        }
        val cx = normX * width
        val cy = normY * height
        val boxHalf = (width * 0.08f).coerceAtLeast(14f)
        canvas.drawRect(cx - boxHalf, cy - boxHalf, cx + boxHalf, cy + boxHalf, Paint().apply { color = Color.rgb(255, 40, 200) })
        canvas.drawCircle(cx - boxHalf * 0.3f, cy - boxHalf * 0.3f, boxHalf * 0.35f, Paint().apply { color = Color.rgb(0, 255, 190) })
        canvas.drawRect(cx, cy, cx + boxHalf * 0.7f, cy + boxHalf * 0.7f, Paint().apply { color = Color.rgb(255, 240, 0) })
        return bmp
    }

    private fun registerSyntheticVideo(
        file: File,
        width: Int = 640,
        height: Int = 640,
        durationMs: Int = 480,
        frameCount: Int = 12,
        startNormX: Float = 0.28f,
        endNormX: Float = 0.62f,
        startNormY: Float = 0.46f,
        endNormY: Float = 0.46f
    ) {
        val ds = DataSource.toDataSource(file.absolutePath)
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, width.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, height.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_DURATION, durationMs.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT, frameCount.toString())
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE, "25")
        ShadowMediaMetadataRetriever.addMetadata(ds, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "0")

        for (i in 0 until frameCount) {
            val t = if (frameCount <= 1) 0f else i.toFloat() / (frameCount - 1).toFloat()
            val nx = startNormX + (endNormX - startNormX) * t
            val ny = startNormY + (endNormY - startNormY) * t
            val bmp = drawMovingTargetFrame(width, height, nx, ny)
            val exactUs = ((i * (1.0f / 25f)) * 1_000_000L).toLong()
            ShadowMediaMetadataRetriever.addFrame(ds, exactUs, bmp)
        }
    }

    private fun awaitStateIdle(state: VideoEditorState, timeoutMs: Long = 12_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()
            val tJob = state.trackingJob
            val dJob = state.detectionJob
            val trackingDone = !state.isTrackingProcessing && (tJob == null || tJob.isCompleted)
            val detectionDone = !state.isDetectingTarget && (dJob == null || dJob.isCompleted)
            if (trackingDone && detectionDone) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeTestRule.waitForIdle()
                return
            }
            Thread.sleep(20L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `clicking Start Tracking starts real tracking updates layer position generates bound keyframes and survives drawer close after Apply`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "track_btn_main.mp4")
            registerSyntheticVideo(videoFile)
            val videoUri = Uri.fromFile(videoFile)

            val state = VideoEditorState(
                initialRatio = "1:1",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_track_btn_workflow"
                selectedFps = "25"
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }

            val mainClip = state.importMainMedia(
                uri = videoUri,
                name = "track_btn_main.mp4",
                mediaType = "Video",
                durationSecs = 0.48f
            )

            // Add an unrelated overlay clip & existing overlay keyframe to ensure tracking isolates strictly to selected layer
            val unrelatedOverlayKf = CustomKeyframe(
                timeSecs = 0.10f,
                target = "overlay",
                clipId = "ov_untouched",
                posX = 42f,
                posY = -18f
            )
            state.overlayClips = listOf(
                TimelineClip(
                    id = "ov_untouched",
                    trackType = "overlay",
                    name = "ov.mp4",
                    mediaType = "Video",
                    startSecs = 0f,
                    durationSecs = 0.5f
                )
            )
            state.customKeyframesList = listOf(unrelatedOverlayKf)

            // Simulate user opening Motion Tracker while previously focused on a non-trackable "audio" layer
            state.selectedTrackType = "audio"
            state.selectedClipId = "audio_1"
            state.autoSelectLayerForMotionTrack()
            assertEquals("Audio selection must switch automatically to main video layer", "main", state.selectedTrackType)
            assertEquals(mainClip.id, state.selectedClipId)

            state.beginToolSession("Motion Track")
            state.motionTrackMode = "Custom"
            state.motionTrackAnchorX = 0.28f
            state.motionTrackAnchorY = 0.46f
            state.extractTemplateAtTarget(0.28f, 0.46f)
            assertNotNull("Template should be extracted before pressing Track", state.savedTrackingTemplate)

            composeTestRule.setContent {
                MaterialTheme {
                    MotionTrackSettingsView(
                        state = state.buildStateHolder(),
                        onClose = { state.discardToolSession() }
                    )
                }
            }
            composeTestRule.waitForIdle()

            // Press the exact Start Tracking button rendered in the sheet
            composeTestRule.onNodeWithTag("motion_track_start_button")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()

            awaitStateIdle(state)

            assertFalse("isTrackingProcessing must settle to false", state.isTrackingProcessing)
            assertNull("No error expected when tracking valid video: ${state.motionTrackErrorMessage}", state.motionTrackErrorMessage)
            assertEquals(100f, state.motionTrackProgress, 0.1f)
            assertTrue("Tracking must auto-lock on valid target without manual Apply", state.isTrackingLocked)
            assertNull("Motion tracking must auto-apply without leaving pending Apply Track prompt", state.pendingMotionTrackKeyframes)

            val mainKeyframes = state.customKeyframesList.filter { it.clipId == mainClip.id && it.target == "main" }
            assertTrue("Expected >= 5 generated keyframes on selected clip, got ${mainKeyframes.size}", mainKeyframes.size >= 5)
            assertTrue("Unrelated overlay keyframe must remain untouched", state.customKeyframesList.any { it.clipId == "ov_untouched" && it.posX == 42f })

            // Verify ThumbnailScrubBar data source sees distinct keyframe timestamps
            val distinctTimes = state.customKeyframesList.map { it.timeSecs }.distinct()
            assertTrue("Scrub bar should receive multiple distinct keyframe timestamps", distinctTimes.size >= 5)

            // Verify selected layer transform actually moves across tracked timestamps
            state.currentTimeSecs = mainKeyframes.first().timeSecs
            val startTransform = state.computeMainTransforms(mainClip.id)
            state.currentTimeSecs = mainKeyframes.last().timeSecs
            val endTransform = state.computeMainTransforms(mainClip.id)
            val deltaX = abs(endTransform.x - startTransform.x)
            assertTrue("Tracked main layer position must change across video duration (deltaX=$deltaX)", deltaX > 5f)

            // Simulate X / Back closing the tool drawer without pressing any Apply button -> must NOT revert auto-applied keyframes!
            composeTestRule.runOnUiThread {
                state.discardToolSession()
            }
            composeTestRule.waitForIdle()

            val persistedMainKfs = state.customKeyframesList.filter { it.clipId == mainClip.id }
            assertTrue("Auto-applied tracking keyframes must survive drawer close (got ${persistedMainKfs.size})", persistedMainKfs.size >= 5)
            assertTrue("isTrackingLocked must remain true after drawer close", state.isTrackingLocked)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `explicit errors appear when no video photo undecodable or offline AI mode and tracking recovers from stale flag`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val state = VideoEditorState(
                initialRatio = "1:1",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_track_errors"
                selectedFps = "25"
            }

            // 1. No video layer selected -> explicit validation error
            state.triggerMotionTracking()
            assertFalse(state.isTrackingProcessing)
            assertTrue(state.customKeyframesList.isEmpty())
            assertTrue(
                "Expected 'No video layer selected' error, got: ${state.motionTrackErrorMessage}",
                state.motionTrackErrorMessage?.contains("No video layer selected", ignoreCase = true) == true
            )

            // 2. Photo clip selected -> explicit error
            val photoUri = Uri.fromFile(createDummyVideoFile(ctx, "still_photo.jpg"))
            val photoClip = state.importMainMedia(photoUri, "still_photo.jpg", "Photo", 3.0f)
            state.selectedTrackType = "main"
            state.selectedClipId = photoClip.id
            state.triggerMotionTracking()
            assertFalse(state.isTrackingProcessing)
            assertTrue(
                "Expected 'requires a Video clip' error, got: ${state.motionTrackErrorMessage}",
                state.motionTrackErrorMessage?.contains("Video clip", ignoreCase = true) == true
            )

            // 3. Undecodable video file -> UI click surfaces "Frame extraction failed" / "Video decoder unavailable" without fake keyframes
            val badVideoFile = createDummyVideoFile(ctx, "corrupt_unregistered.mp4")
            val badUri = Uri.fromFile(badVideoFile)
            state.mainClips = emptyList()
            val badClip = state.importMainMedia(badUri, "corrupt_unregistered.mp4", "Video", 0.5f)
            state.selectedTrackType = "main"
            state.selectedClipId = badClip.id
            state.motionTrackMode = "Custom"

            composeTestRule.setContent {
                MaterialTheme {
                    MotionTrackSettingsView(
                        state = state.buildStateHolder(),
                        onClose = {}
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("motion_track_start_button").performClick()
            awaitStateIdle(state)

            assertFalse("isTrackingProcessing must reset after decoder failure", state.isTrackingProcessing)
            assertTrue("Must NEVER generate fake keyframes when decode fails", state.customKeyframesList.isEmpty())
            val decodeErr = state.motionTrackErrorMessage
            assertNotNull("Decoder failure must set motionTrackErrorMessage", decodeErr)
            assertTrue(
                "Unexpected decode error text: $decodeErr",
                decodeErr!!.contains("Video decoder unavailable", ignoreCase = true) ||
                    decodeErr.contains("Frame extraction failed", ignoreCase = true)
            )
            composeTestRule.onNodeWithTag("motion_track_error_banner").assertIsDisplayed()

            // 4. Valid video + Face/Body mode offline -> explicit model init failure, switching to Custom recovers and tracks
            val goodFile = createDummyVideoFile(ctx, "good_offline_check.mp4")
            registerSyntheticVideo(goodFile)
            val goodUri = Uri.fromFile(goodFile)
            state.mainClips = emptyList()
            val goodClip = state.importMainMedia(goodUri, "good_offline_check.mp4", "Video", 0.48f)
            state.selectedTrackType = "main"
            state.selectedClipId = goodClip.id
            state.motionTrackErrorMessage = null
            composeTestRule.waitForIdle()

            // Click Face mode -> offline model fails cleanly with explicit message
            composeTestRule.onNodeWithTag("motion_track_mode_face").performClick()
            awaitStateIdle(state)
            assertFalse(state.isDetectingTarget)
            assertNotNull("Offline Face mode should surface clear error", state.motionTrackErrorMessage)
            assertTrue(
                "Expected offline model failure message, got: ${state.motionTrackErrorMessage}",
                state.motionTrackErrorMessage!!.contains("failed to initialize", ignoreCase = true) ||
                    state.motionTrackErrorMessage!!.contains("No face", ignoreCase = true) ||
                    state.motionTrackErrorMessage!!.contains("unavailable", ignoreCase = true)
            )

            // Pressing Start Tracking while in offline Face mode also fails cleanly instead of faking optical flow
            composeTestRule.onNodeWithTag("motion_track_start_button").performClick()
            awaitStateIdle(state)
            assertFalse(state.isTrackingProcessing)
            assertTrue("Offline Face mode must not emit fake Custom keyframes", state.customKeyframesList.isEmpty())

            // Switch to Custom mode -> clears error and recovers even from a stale isTrackingProcessing = true
            composeTestRule.onNodeWithTag("motion_track_mode_custom").performClick()
            composeTestRule.waitForIdle()
            assertNull(state.motionTrackErrorMessage)

            composeTestRule.runOnUiThread {
                state.isTrackingProcessing = true // Simulate stale stuck flag with no active Job
                state.trackingJob = null
                state.motionTrackAnchorX = 0.28f
                state.motionTrackAnchorY = 0.46f
                state.extractTemplateAtTarget(0.28f, 0.46f)
            }
            composeTestRule.waitForIdle()
            // Cancel button shown for stuck flag -> clicking Cancel recovers UI so Start Tracking works cleanly
            composeTestRule.onNodeWithTag("motion_track_cancel_button").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            assertFalse(state.isTrackingProcessing)

            composeTestRule.onNodeWithTag("motion_track_start_button").assertIsDisplayed().performClick()
            awaitStateIdle(state)
            assertFalse(state.isTrackingProcessing)
            assertNull(state.motionTrackErrorMessage)
            assertTrue("Recovered Custom track must produce real keyframes", state.customKeyframesList.count { it.clipId == goodClip.id } >= 5)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pressing Cross (X) while tracking runs keeps tracking in background displays timeline banner and live keyframes and auto-commits on completion`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val videoFile = createDummyVideoFile(ctx, "bg_track_video.mp4")
            registerSyntheticVideo(
                file = videoFile,
                width = 640,
                height = 640,
                durationMs = 800,
                frameCount = 20,
                startNormX = 0.25f,
                endNormX = 0.70f,
                startNormY = 0.48f,
                endNormY = 0.48f
            )
            val videoUri = Uri.fromFile(videoFile)

            val state = VideoEditorState(
                initialRatio = "1:1",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_bg_track"
                selectedFps = "25"
                canvasViewportWidth = 360f
                canvasViewportHeight = 360f
            }

            val mainClip = state.importMainMedia(
                uri = videoUri,
                name = "bg_track_video.mp4",
                mediaType = "Video",
                durationSecs = 0.80f
            )
            state.selectedTrackType = "main"
            state.selectedClipId = mainClip.id
            state.beginToolSession("Motion Track")
            state.activeToolSetting = "Motion Track"
            state.motionTrackMode = "Custom"
            state.motionTrackAnchorX = 0.25f
            state.motionTrackAnchorY = 0.48f
            state.extractTemplateAtTarget(0.25f, 0.48f)

            composeTestRule.setContent {
                MaterialTheme {
                    if (state.activeToolSetting == "Motion Track") {
                        MotionTrackSettingsView(
                            state = state.buildStateHolder(),
                            onClose = {
                                if (state.isTrackingProcessing) {
                                    state.closeMotionTrackDrawerKeepRunning()
                                } else {
                                    state.discardToolSession()
                                    state.activeToolSetting = null
                                }
                            }
                        )
                    } else {
                        com.example.ui.screens.EditorTimelineSequencer(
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

            // Start tracking via UI button
            composeTestRule.onNodeWithTag("motion_track_start_button").assertIsDisplayed().performClick()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()

            // Verify tracking is active before pressing Cross (X)
            assertTrue("Tracking must start when Start Tracking clicked", state.isTrackingProcessing)

            // Press Cross (X) — NOT Cancel Tracking
            composeTestRule.onNodeWithTag("motion_track_close_button").assertIsDisplayed().performClick()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.waitForIdle()

            // Drawer closed, tracking STILL running in background, Timeline Sequencer shows BG banner
            assertNull("Drawer must close when Cross pressed", state.activeToolSetting)
            assertTrue("Background tracking must KEEP running after Cross pressed", state.isTrackingProcessing)
            assertTrue(state.isMotionTrackMinimizedInBackground)
            composeTestRule.onNodeWithTag("background_tracking_banner").assertIsDisplayed()

            // Let background tracking finish completely
            awaitStateIdle(state)

            assertFalse(state.isTrackingProcessing)
            assertFalse(state.isMotionTrackMinimizedInBackground)
            assertNull("No error expected during background tracking: ${state.motionTrackErrorMessage}", state.motionTrackErrorMessage)
            assertTrue("Tracking must auto-lock on background completion", state.isTrackingLocked)
            assertNull("Background-completed track auto-commits without stranded pending prompt", state.pendingMotionTrackKeyframes)

            val trackedKfs = state.customKeyframesList.filter { it.clipId == mainClip.id }
            assertTrue("Background tracking must generate >= 10 real keyframes on clip (got ${trackedKfs.size})", trackedKfs.size >= 10)

            state.currentTimeSecs = trackedKfs.first().timeSecs
            val tStart = state.computeMainTransforms(mainClip.id)
            state.currentTimeSecs = trackedKfs.last().timeSecs
            val tEnd = state.computeMainTransforms(mainClip.id)
            assertTrue("Tracked layer position must move after background tracking", abs(tEnd.x - tStart.x) > 5f)

            // Ensure a subsequent discardToolSession (e.g. pressing Back) does NOT wipe background-applied keyframes
            composeTestRule.runOnUiThread {
                state.discardToolSession()
            }
            composeTestRule.waitForIdle()
            assertTrue("Background-committed keyframes must stay intact", state.customKeyframesList.count { it.clipId == mainClip.id } >= 10)
        } finally {
            scope.cancel()
        }
    }
}
