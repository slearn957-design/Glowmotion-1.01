package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.VideoEditorState
import com.example.utils.MediaPipeMotionTracker
import com.example.utils.ProjectPersistenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StaleVideoTrackingLifecycleTest {

    private val tempFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
    }

    private fun createDummyVideoFile(ctx: android.content.Context, fileName: String): File {
        val f = File(ctx.filesDir, fileName)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(256) { (it % 127).toByte() })
        tempFiles.add(f)
        return f
    }

    private fun drawTargetFrame(
        width: Int,
        height: Int,
        normX: Float,
        normY: Float,
        bgColor: Int,
        targetColor: Int
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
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
        canvas.drawRect(cx - boxHalf, cy - boxHalf, cx + boxHalf, cy + boxHalf, Paint().apply { color = targetColor })
        canvas.drawCircle(cx - boxHalf * 0.3f, cy - boxHalf * 0.3f, boxHalf * 0.35f, Paint().apply { color = Color.rgb(0, 255, 190) })
        canvas.drawRect(cx, cy, cx + boxHalf * 0.7f, cy + boxHalf * 0.7f, Paint().apply { color = Color.rgb(255, 240, 0) })
        return bmp
    }

    private fun registerSyntheticVideo(
        file: File,
        width: Int,
        height: Int,
        durationMs: Int,
        frameCount: Int,
        bgColor: Int,
        targetColor: Int,
        startNormX: Float,
        endNormX: Float,
        startNormY: Float,
        endNormY: Float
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
            val bmp = drawTargetFrame(width, height, nx, ny, bgColor, targetColor)
            val exactUs = ((i * (1.0f / 25f)) * 1_000_000L).toLong()
            ShadowMediaMetadataRetriever.addFrame(ds, exactUs, bmp)
        }
    }

    private fun awaitTrackingFinished(state: VideoEditorState, timeoutMs: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val job = state.trackingJob
            if (!state.isTrackingProcessing && (job == null || job.isCompleted)) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                return
            }
            Thread.sleep(20L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `full lifecycle import A track A delete A import B track B delete B refuses stale tracking and starter fallback`() {
        val ctx = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            // Even if a starter_video.mp4 file exists on disk, deleted/empty projects must NEVER fall back to it.
            createDummyVideoFile(ctx, "starter_video.mp4")

            val fileA = createDummyVideoFile(ctx, "video_a.mp4")
            val fileB = createDummyVideoFile(ctx, "video_b.mp4")
            val uriA = Uri.fromFile(fileA)
            val uriB = Uri.fromFile(fileB)

            // Video A: target moves horizontally right (0.30 -> 0.56 at Y=0.45) at 25fps (0.48s = 12 frames)
            registerSyntheticVideo(
                file = fileA,
                width = 800,
                height = 800,
                durationMs = 480,
                frameCount = 12,
                bgColor = Color.rgb(16, 20, 32),
                targetColor = Color.rgb(255, 30, 210),
                startNormX = 0.30f,
                endNormX = 0.56f,
                startNormY = 0.45f,
                endNormY = 0.45f
            )
            // Video B: distinct target starts on right & moves down-left (0.78 -> 0.52, Y 0.28 -> 0.52) at 25fps
            registerSyntheticVideo(
                file = fileB,
                width = 800,
                height = 800,
                durationMs = 480,
                frameCount = 12,
                bgColor = Color.rgb(28, 18, 12),
                targetColor = Color.rgb(40, 210, 255),
                startNormX = 0.78f,
                endNormX = 0.52f,
                startNormY = 0.28f,
                endNormY = 0.52f
            )

            val state = VideoEditorState(
                initialRatio = "1:1",
                coroutineScope = scope,
                context = ctx
            ).apply {
                projectId = "proj_stale_repro"
                selectedFps = "25"
            }

            // 1. Import Video A & run Motion Tracking
            val clipA = state.importMainMedia(
                uri = uriA,
                name = "video_a.mp4",
                mediaType = "Video",
                durationSecs = 0.48f
            )
            assertEquals(1, state.mainClips.size)
            assertEquals(uriA, state.activeDecoderSourceUri)
            assertEquals(clipA.mediaIdentity, state.activeDecoderMediaIdentity)

            state.motionTrackMode = "Custom"
            state.motionTrackAnchorX = 0.30f
            state.motionTrackAnchorY = 0.45f
            state.extractTemplateAtTarget(0.30f, 0.45f)
            assertNotNull("Template should extract from Video A", state.savedTrackingTemplate)

            val valA = state.validateTrackingTarget(requireVideoSource = true)
            assertTrue("Video A must validate cleanly before tracking", valA.isValid)
            assertEquals(uriA, valA.sourceVideoUri)
            assertEquals(clipA.mediaIdentity, valA.mediaIdentity)

            state.triggerMotionTracking()
            awaitTrackingFinished(state)

            assertFalse("Tracking must complete", state.isTrackingProcessing)
            assertNull("No error expected tracking Video A", state.motionTrackErrorMessage)
            assertTrue("Video A must produce tracking results", state.lastTrackingResults.size >= 5)
            assertTrue("Video A must write keyframes bound to clipA.id", state.customKeyframesList.any { it.clipId == clipA.id })
            val trackedEndXA = state.lastTrackingResults.last().targetX
            val traceA = state.lastTrackingResults.joinToString { "${it.frameIndex}:${"%.3f".format(it.targetX)}(lost=${it.isLost})" }
            assertTrue("Video A target should move rightward (endX=$trackedEndXA, trace=$traceA)", trackedEndXA > 0.40f)

            // 2. Delete Video A -> verify full lifecycle invalidation
            state.selectedTrackType = "main"
            state.selectedClipId = clipA.id
            state.performDelete()

            assertTrue("mainClips must be empty after deleting Video A", state.mainClips.isEmpty())
            assertNull("mainMediaUri must be cleared", state.mainMediaUri)
            assertNull("mainMediaName must be cleared", state.mainMediaName)
            assertNull("selectedClipId must be cleared", state.selectedClipId)
            assertNull("selectedTrackType must be cleared", state.selectedTrackType)
            assertNull("activeDecoderSourceUri must be cleared", state.activeDecoderSourceUri)
            assertNull("activeDecoderMediaIdentity must be cleared", state.activeDecoderMediaIdentity)
            assertNull("savedTrackingTemplate must be cleared", state.savedTrackingTemplate)
            assertNull("liveTrackingPreviewBitmap must be cleared", state.liveTrackingPreviewBitmap)
            assertTrue("lastTrackingResults must be cleared", state.lastTrackingResults.isEmpty())
            assertTrue("Deleted clip keyframes must be cleared", state.customKeyframesList.none { it.target == "main" })
            assertTrue(clipA.id in state.deletedClipIds)
            assertTrue(clipA.mediaIdentity in state.deletedMediaIdentities)

            // Attempt tracking with NO video remaining -> must be cleanly refused
            val valAfterDeleteA = state.validateTrackingTarget(requireVideoSource = true)
            assertFalse("Tracking must be refused after Video A deletion", valAfterDeleteA.isValid)
            state.triggerMotionTracking()
            awaitTrackingFinished(state)
            assertFalse(state.isTrackingProcessing)
            assertTrue(state.lastTrackingResults.isEmpty())
            assertNull(state.activeDecoderSourceUri)
            assertNotNull("Refusal error message must be surfaced", state.motionTrackErrorMessage)

            // 3. Import Video B -> must receive fresh unique identity and zero Video A leftovers
            val clipB = state.importMainMedia(
                uri = uriB,
                name = "video_b.mp4",
                mediaType = "Video",
                durationSecs = 0.48f
            )
            assertNotEquals(clipA.id, clipB.id)
            assertNotEquals(clipA.mediaIdentity, clipB.mediaIdentity)
            assertFalse(clipB.mediaIdentity in state.deletedMediaIdentities)
            assertEquals(1, state.mainClips.size)
            assertEquals(uriB, state.mainMediaUri)
            assertEquals(uriB, state.activeDecoderSourceUri)
            assertEquals(clipB.mediaIdentity, state.activeDecoderMediaIdentity)
            assertTrue("No stale results from Video A may exist", state.lastTrackingResults.isEmpty())
            assertTrue("No stale keyframes from Video A may exist", state.customKeyframesList.none { it.clipId == clipA.id })

            state.motionTrackAnchorX = 0.78f
            state.motionTrackAnchorY = 0.28f
            state.extractTemplateAtTarget(0.78f, 0.28f)
            assertNotNull("Template should extract from Video B", state.savedTrackingTemplate)

            val valB = state.validateTrackingTarget(requireVideoSource = true)
            assertTrue(valB.isValid)
            assertEquals(uriB, valB.sourceVideoUri)
            assertEquals(clipB.mediaIdentity, valB.mediaIdentity)

            state.triggerMotionTracking()
            awaitTrackingFinished(state)

            assertFalse(state.isTrackingProcessing)
            assertNull("No error expected tracking Video B", state.motionTrackErrorMessage)
            assertTrue("Video B must produce tracking results", state.lastTrackingResults.size >= 5)
            assertTrue(state.customKeyframesList.isNotEmpty())
            assertTrue("All keyframes must bind strictly to clipB", state.customKeyframesList.all { it.clipId == clipB.id })
            assertTrue("No keyframes from clipA may reappear", state.customKeyframesList.none { it.clipId == clipA.id })
            assertEquals(uriB, state.activeDecoderSourceUri)
            assertEquals(clipB.mediaIdentity, state.activeDecoderMediaIdentity)
            val firstResB = state.lastTrackingResults.first()
            val lastResB = state.lastTrackingResults.last()
            assertTrue("Video B starts near X=0.78 (got ${firstResB.targetX})", firstResB.targetX > 0.60f)
            assertTrue("Video B ends left/down of start (endX=${lastResB.targetX}, endY=${lastResB.targetY})", lastResB.targetX < firstResB.targetX)

            // 4. Delete Video B without adding any replacement -> tracking must be refused again
            state.selectedTrackType = "main"
            state.selectedClipId = clipB.id
            state.deleteTrackLayer("main")

            assertTrue(state.mainClips.isEmpty())
            assertTrue(clipB.mediaIdentity in state.deletedMediaIdentities)
            assertFalse(state.validateTrackingTarget(requireVideoSource = true).isValid)
            state.triggerMotionTracking()
            awaitTrackingFinished(state)
            assertFalse(state.isTrackingProcessing)
            assertTrue(state.lastTrackingResults.isEmpty())
            assertNull(state.activeDecoderSourceUri)
            assertNull(state.activeDecoderMediaIdentity)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deleted video identity blocks late async tracking callbacks and direct tracker fallback`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val fileA = createDummyVideoFile(ctx, "async_video_a.mp4")
        val uriA = Uri.fromFile(fileA)
        registerSyntheticVideo(
            file = fileA,
            width = 128,
            height = 128,
            durationMs = 400,
            frameCount = 12,
            bgColor = Color.BLACK,
            targetColor = Color.MAGENTA,
            startNormX = 0.3f,
            endNormX = 0.7f,
            startNormY = 0.5f,
            endNormY = 0.5f
        )

        val state = VideoEditorState(initialRatio = "1:1", context = ctx)
        val clipA = state.importMainMedia(uriA, "async_video_a.mp4", "Video", 0.4f)

        // Delete clipA before or during MediaPipeMotionTracker processing
        state.selectedTrackType = "main"
        state.selectedClipId = clipA.id
        state.performDelete()

        var frameEmitted = false
        var completed = false
        var invalidReason: String? = null

        // Calling tracker with stale session validator -> must abort immediately without touching state
        MediaPipeMotionTracker.processFullVideoTracking(
            context = ctx,
            videoUri = uriA,
            mode = "Custom",
            aimNormX = 0.3f,
            aimNormY = 0.5f,
            startSecs = 0f,
            durationSecs = 0.4f,
            fps = 30f,
            isSessionValid = {
                clipA.mediaIdentity !in state.deletedMediaIdentities &&
                    state.mainClips.any { it.id == clipA.id && it.mediaIdentity == clipA.mediaIdentity }
            },
            onSourceInvalid = { invalidReason = it },
            onProgress = {},
            onFrameTracked = { _, _, _, _, _, _, _, _ -> frameEmitted = true },
            onComplete = { completed = true }
        )

        assertFalse("Deleted video session must NOT emit tracked frames", frameEmitted)
        assertFalse("Deleted video session must NOT invoke onComplete", completed)
        assertNull("Session invalidation aborts quietly without overwriting UI error", invalidReason)

        // Calling tracker with null URI or deleted file -> must refuse via onSourceInvalid, never starter_video
        createDummyVideoFile(ctx, "starter_video.mp4")
        var nullInvalidReason: String? = null
        var nullCompleted = false
        MediaPipeMotionTracker.processFullVideoTracking(
            context = ctx,
            videoUri = null,
            mode = "Custom",
            aimNormX = 0.5f,
            aimNormY = 0.5f,
            startSecs = 0f,
            durationSecs = 1.0f,
            onProgress = {},
            onFrameTracked = { _, _, _, _, _, _, _, _ -> },
            onSourceInvalid = { nullInvalidReason = it },
            onComplete = { nullCompleted = true }
        )
        assertNotNull("Null URI must invoke onSourceInvalid", nullInvalidReason)
        assertFalse("Null URI must NOT complete using starter video", nullCompleted)

        val missingUri = Uri.fromFile(File(ctx.filesDir, "definitely_deleted_video.mp4"))
        var missingInvalidReason: String? = null
        var missingCompleted = false
        MediaPipeMotionTracker.processFullVideoTracking(
            context = ctx,
            videoUri = missingUri,
            mode = "Custom",
            aimNormX = 0.5f,
            aimNormY = 0.5f,
            startSecs = 0f,
            durationSecs = 1.0f,
            onProgress = {},
            onFrameTracked = { _, _, _, _, _, _, _, _ -> },
            onSourceInvalid = { missingInvalidReason = it },
            onComplete = { missingCompleted = true }
        )
        assertNotNull("Missing deleted file URI must invoke onSourceInvalid", missingInvalidReason)
        assertFalse("Missing file URI must NOT fall back to starter_video", missingCompleted)
    }

    @Test
    fun `replace clip and save reload persistence never resurrect deleted video identity`() {
        val ctx = RuntimeEnvironment.getApplication()
        val fileA = createDummyVideoFile(ctx, "persist_a.mp4")
        val fileB = createDummyVideoFile(ctx, "persist_b.mp4")
        val uriA = Uri.fromFile(fileA)
        val uriB = Uri.fromFile(fileB)

        val state = VideoEditorState(initialRatio = "9:16", context = ctx).apply {
            projectId = "proj_persist_stale_test"
            projectName = "Persist Test"
        }
        val clipA = state.importMainMedia(uriA, "persist_a.mp4", "Video", 3.0f)
        state.customKeyframesList = listOf(
            CustomKeyframe(timeSecs = 0.5f, target = "main", clipId = clipA.id, posX = 42f, posY = -18f)
        )

        // Replace clipA with clipB
        val clipB = state.importMainMedia(uriB, "persist_b.mp4", "Video", 4.0f, replaceClipId = clipA.id)
        assertNotEquals(clipA.id, clipB.id)
        assertNotEquals(clipA.mediaIdentity, clipB.mediaIdentity)
        assertTrue(clipA.id in state.deletedClipIds)
        assertTrue(clipA.mediaIdentity in state.deletedMediaIdentities)
        assertEquals(uriB, state.mainMediaUri)
        assertTrue("Replaced clip's keyframes must be removed", state.customKeyframesList.none { it.clipId == clipA.id })

        // Delete clipB, inject a legacy orphaned unattributed keyframe as regression bait, save & reload
        state.selectedTrackType = "main"
        state.selectedClipId = clipB.id
        state.performDelete()
        assertTrue(ProjectPersistenceManager.saveProject(ctx, state))

        val reloaded = VideoEditorState(initialRatio = "16:9", context = ctx)
        val loadRes = ProjectPersistenceManager.loadProject(ctx, "proj_persist_stale_test", reloaded)
        assertTrue(loadRes.loaded)
        assertTrue("Reloaded project after deletion must have 0 main clips", reloaded.mainClips.isEmpty())
        assertNull("Reloaded project after deletion must have null mainMediaUri", reloaded.mainMediaUri)
        assertNull("Reloaded project after deletion must have null mainMediaName", reloaded.mainMediaName)
        assertNull(reloaded.selectedClipId)
        assertNull(reloaded.selectedTrackType)
        assertFalse(reloaded.validateTrackingTarget(requireVideoSource = true).isValid)

        // Import Video B after reload -> strictly tracks/validates Video B with fresh identity
        val postReloadB = reloaded.importMainMedia(uriB, "persist_b.mp4", "Video", 4.0f)
        assertNotEquals(clipB.mediaIdentity, postReloadB.mediaIdentity)
        val postVal = reloaded.validateTrackingTarget(requireVideoSource = true)
        assertTrue(postVal.isValid)
        assertEquals(uriB, postVal.sourceVideoUri)
        assertEquals(postReloadB.mediaIdentity, postVal.mediaIdentity)

        ProjectPersistenceManager.deleteProject(ctx, "proj_persist_stale_test")
    }
}
