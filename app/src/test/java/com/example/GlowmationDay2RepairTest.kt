package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.graphics.Color as ComposeColor
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.buildTimeSyncedCaptions
import com.example.ui.screens.enhanceBitmapPixels
import com.example.ui.screens.enhancePcmSamples
import com.example.ui.screens.formatCuesAsSrt
import com.example.ui.screens.parseTemplatePresetCode
import com.example.utils.CutoutSegmentationHelper
import com.example.utils.MediaPipeCutoutEngine
import com.example.utils.OnDeviceObjectProposalHelper
import com.example.utils.ProjectPersistenceManager
import com.example.utils.Sam2Backend
import com.example.utils.Sam2DecodedMask
import com.example.utils.Sam2OnnxEngine
import com.example.utils.Sam2PromptGroup
import com.example.utils.Sam2PromptPoint
import com.example.utils.Sam2VisionFeatures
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
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlowmationDay2RepairTest {

    // =========================================================================
    // 1. Audio Validation & Project Persistence
    // =========================================================================

    @Test
    fun `validateAudioUri rejects image files and missing paths safely`() {
        val ctx = RuntimeEnvironment.getApplication()
        val imgFile = File(ctx.cacheDir, "sample_photo.png").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val imgRes = ProjectPersistenceManager.validateAudioUri(ctx, Uri.fromFile(imgFile), "sample_photo.png")
        assertFalse("Images must NEVER be accepted as audio layers", imgRes.isValid)
        assertNotNull(imgRes.errorMessage)

        val missingUri = Uri.fromFile(File(ctx.cacheDir, "does_not_exist.mp3"))
        val missingRes = ProjectPersistenceManager.validateAudioUri(ctx, missingUri, "does_not_exist.mp3")
        assertFalse("Missing audio files must fail safely", missingRes.isValid)
        assertNotNull(missingRes.errorMessage)

        imgFile.delete()
    }

    @Test
    fun `resolveVisualMediaType classifies photos and videos accurately`() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals(
            "Photo",
            ProjectPersistenceManager.resolveVisualMediaType(ctx, Uri.parse("file:///tmp/frame.png"), "frame.png")
        )
        assertEquals(
            "Video",
            ProjectPersistenceManager.resolveVisualMediaType(ctx, Uri.parse("file:///tmp/clip.mp4"), "clip.mp4")
        )
    }

    @Test
    fun `saveProject loadProject renameProject and deleteProject round-trip real data cleanly`() {
        val ctx = RuntimeEnvironment.getApplication()
        val mediaFile = File(ctx.filesDir, "test_main_clip.png").apply {
            writeBytes(byteArrayOf(10, 20, 30, 40))
        }
        val mediaUri = Uri.fromFile(mediaFile)

        val state = VideoEditorState(initialRatio = "16:9", context = ctx).apply {
            projectId = "proj_day2_test"
            projectName = "Night Glow Edit"
            mainMediaName = "test_main_clip.png"
            mainMediaUri = mediaUri
            mainMediaType = "Photo"
            mainClips = listOf(
                TimelineClip(
                    id = "m1",
                    trackType = "main",
                    name = "Intro Photo",
                    uri = mediaUri,
                    mediaType = "Photo",
                    durationSecs = 6f,
                    chromaKeyEnabled = true,
                    chromaKeySpill = 64f,
                    aiCutoutEnabled = true,
                    aiCutoutFeather = 14f
                )
            )
            customKeyframesList = listOf(
                CustomKeyframe(timeSecs = 1.5f, target = "main", posX = 12f, posY = -8f, scale = 1.25f, clipId = "m1")
            )
        }

        assertTrue(ProjectPersistenceManager.saveProject(ctx, state))
        val listed = ProjectPersistenceManager.listProjects(ctx)
        assertTrue(listed.any { it.id == "proj_day2_test" && it.name == "Night Glow Edit" && it.ratio == "16:9" })

        assertTrue(ProjectPersistenceManager.renameProject(ctx, "proj_day2_test", "Renamed Glow Edit"))

        val reloaded = VideoEditorState(initialRatio = "9:16", context = ctx)
        val loadRes = ProjectPersistenceManager.loadProject(ctx, "proj_day2_test", reloaded)
        assertTrue(loadRes.loaded)
        assertTrue(loadRes.missingMediaNames.isEmpty())
        assertEquals("Renamed Glow Edit", reloaded.projectName)
        assertEquals("16:9", reloaded.currentRatio)
        assertEquals(1, reloaded.mainClips.size)
        assertEquals(64f, reloaded.mainClips.first().chromaKeySpill, 0.01f)
        assertTrue(reloaded.mainClips.first().aiCutoutEnabled)
        assertEquals(1, reloaded.customKeyframesList.size)

        // Delete backing media file and ensure loadProject reports missing media safely instead of crashing
        mediaFile.delete()
        val afterDelete = VideoEditorState(initialRatio = "9:16", context = ctx)
        val missingRes = ProjectPersistenceManager.loadProject(ctx, "proj_day2_test", afterDelete)
        assertTrue(missingRes.loaded)
        assertTrue(missingRes.missingMediaNames.isNotEmpty())

        ProjectPersistenceManager.deleteProject(ctx, "proj_day2_test")
        assertFalse(ProjectPersistenceManager.listProjects(ctx).any { it.id == "proj_day2_test" })
    }

    // =========================================================================
    // 2. Layer Panel Truthfulness & Per-Layer Cutout/Chroma Scoping
    // =========================================================================

    @Test
    fun `getLayerSummaries shows only active real layers and never ghost layers`() {
        val state = VideoEditorState()
        assertTrue("Fresh empty project must show 0 layers", state.getLayerSummaries().isEmpty())

        state.mainClips = listOf(TimelineClip(id = "m1", trackType = "main", name = "Main Clip"))
        state.overlayClips = listOf(TimelineClip(id = "o1", trackType = "overlay", name = "Sticker PIP"))
        val summaries = state.getLayerSummaries()
        assertEquals(listOf("main", "overlay"), summaries.map { it.trackKey })
        assertFalse("audio must not appear unless audioClips exist", summaries.any { it.trackKey == "audio" })
        assertFalse("null_layer must not appear unless activated", summaries.any { it.trackKey == "null_layer" })

        state.renameLayer("overlay", "Hero PIP")
        assertEquals("Hero PIP", state.overlayClips.first().name)

        state.selectedTrackType = "overlay"
        state.selectedClipId = "o1"
        state.deleteTrackLayer("overlay")
        assertTrue(state.overlayClips.isEmpty())
        assertNull(state.overlayMediaUri)
        assertNull(state.selectedTrackType)
        assertEquals(listOf("main"), state.getLayerSummaries().map { it.trackKey })
    }

    @Test
    fun `cutout and chroma settings stay isolated per clip across main and overlay`() {
        val state = VideoEditorState()
        val mainClip = TimelineClip(id = "m1", trackType = "main", name = "Main", aiCutoutEnabled = false, chromaKeySpill = 15f)
        val ovClip = TimelineClip(id = "o1", trackType = "overlay", name = "Overlay", aiCutoutEnabled = false, chromaKeySpill = 20f)
        state.mainClips = listOf(mainClip)
        state.overlayClips = listOf(ovClip)

        // Select overlay and enable Cutout + Chroma + custom spill
        state.selectedTrackType = "overlay"
        state.selectedClipId = "o1"
        state.beginToolSession("Cutout")
        state.setActiveLayerAiCutoutEnabled(true)
        state.setActiveLayerAiCutoutFeather(22f)
        state.setActiveLayerChromaEnabled(true)
        state.setActiveLayerChromaSpill(75f)
        state.setActiveLayerChromaCustomColor(ComposeColor(0xFF00AAFF))

        val updatedOv = state.overlayClips.first()
        val updatedMain = state.mainClips.first()
        assertTrue(updatedOv.aiCutoutEnabled)
        assertEquals(22f, updatedOv.aiCutoutFeather, 0.01f)
        assertTrue(updatedOv.chromaKeyEnabled)
        assertEquals(75f, updatedOv.chromaKeySpill, 0.01f)
        assertFalse("Main clip must NOT inherit overlay cutout", updatedMain.aiCutoutEnabled)
        assertFalse("Main clip must NOT inherit overlay chroma key", updatedMain.chromaKeyEnabled)
        assertEquals(15f, updatedMain.chromaKeySpill, 0.01f)

        // Switching to Main and opening Cutout restores mainClip's own values cleanly
        state.selectedTrackType = "main"
        state.selectedClipId = "m1"
        state.beginToolSession("Cutout")
        assertFalse(state.aiCutoutEnabled)
        assertFalse(state.chromaKeyEnabled)
        assertEquals(15f, state.chromaKeySpill, 0.01f)
    }

    // =========================================================================
    // 3. Chroma Key Continuous Spill Suppression & Subject Cutout Helper
    // =========================================================================

    @Test
    fun `applyChromaKeyToBitmapSync keys green screen and suppresses edge green spill continuously`() {
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        // Left strip pure chroma green -> should become transparent
        // Right strip greenish skin tint (outside full key distance) -> green channel reduced when spill=100 vs spill=0
        for (y in 0 until 40) {
            for (x in 0 until 40) {
                val c = if (x < 20) {
                    Color.rgb(0, 230, 0)
                } else {
                    Color.rgb(160, 200, 120)
                }
                bmp.setPixel(x, y, c)
            }
        }

        val noSpill = CutoutSegmentationHelper.applyChromaKeyToBitmapSync(
            sourceBitmap = bmp,
            keyColorInt = Color.rgb(0, 230, 0),
            thresholdPercent = 35f,
            featherPercent = 10f,
            spillSuppressionPercent = 0f
        )
        val fullSpill = CutoutSegmentationHelper.applyChromaKeyToBitmapSync(
            sourceBitmap = bmp,
            keyColorInt = Color.rgb(0, 230, 0),
            thresholdPercent = 35f,
            featherPercent = 10f,
            spillSuppressionPercent = 100f
        )

        assertEquals("Pure key background must become transparent", 0, Color.alpha(fullSpill.getPixel(5, 20)))
        val edgePixelNoSpill = noSpill.getPixel(30, 20)
        val edgePixelFullSpill = fullSpill.getPixel(30, 20)
        assertTrue("Foreground pixel must remain opaque", Color.alpha(edgePixelFullSpill) > 200)
        assertTrue(
            "100% spill suppression must reduce green channel vs 0% spill (${Color.green(edgePixelFullSpill)} vs ${Color.green(edgePixelNoSpill)})",
            Color.green(edgePixelFullSpill) < Color.green(edgePixelNoSpill)
        )
    }

    @Test
    fun `generateSubjectCutoutBitmapSync preserves centered foreground and clears uniform background`() {
        val bmp = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Uniform dark blue backdrop
        canvas.drawColor(Color.rgb(15, 25, 60))
        // Bright centered foreground box
        canvas.drawRect(18f, 15f, 42f, 42f, Paint().apply { color = Color.rgb(220, 140, 120) })

        val sz = 512
        val mockBackend = object : Sam2Backend {
            override val imageSize: Int = sz
            override val memoryFrames: Int = 7
            override val memoryTemporalPosEnc: Array<FloatArray> = Array(7) { FloatArray(64) }
            override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures {
                val scaled = Bitmap.createScaledBitmap(bitmap, sz, sz, true)
                val feats0 = FloatArray(sz * sz * 3)
                val px = IntArray(sz * sz)
                scaled.getPixels(px, 0, sz, 0, 0, sz, sz)
                for (i in px.indices) {
                    feats0[i * 3] = Color.red(px[i]).toFloat()
                    feats0[i * 3 + 1] = Color.green(px[i]).toFloat()
                    feats0[i * 3 + 2] = Color.blue(px[i]).toFloat()
                }
                if (scaled !== bitmap) scaled.recycle()
                return Sam2VisionFeatures(bitmap.width, bitmap.height, feats0, FloatArray(1024 * 64), FloatArray(1024 * 256), FloatArray(1024 * 256), FloatArray(1024 * 256))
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
                val mask = FloatArray(sz * sz)
                for (y in 0 until sz) {
                    for (x in 0 until sz) {
                        val off = (y * sz + x) * 3
                        val isFg = feats0[off] > 120f
                        mask[y * sz + x] = if (isFg) 4.0f else -4.0f
                    }
                }
                return Sam2DecodedMask(objectId, FloatArray(256 * 256), mask, 0.95f, 3.5f, FloatArray(256))
            }
            override fun encodeMemory(feats2: FloatArray, highResMask512: FloatArray, objectScoreLogit: Float, binarize: Float) =
                FloatArray(1024 * 64) to FloatArray(1024 * 64)
            override fun attendMemory(currentVisionFeatures: FloatArray, currentVisionPos: FloatArray, memory: FloatArray, memoryPos: FloatArray) =
                currentVisionFeatures
            override fun encodePointerTemporalPos(normalizedDiffs16: FloatArray) = FloatArray(16 * 256)
            override fun close() {}
        }

        val prevFactory = Sam2OnnxEngine.testBackendFactory
        val prevPropFactory = OnDeviceObjectProposalHelper.testSessionFactory
        Sam2OnnxEngine.testBackendFactory = { mockBackend }
        OnDeviceObjectProposalHelper.testSessionFactory = {
            object : OnDeviceObjectProposalHelper.ProposalSession {
                override fun proposeObjectMode(bitmap: Bitmap, anchorX: Float, anchorY: Float) =
                    listOf(Sam2PromptGroup(1, listOf(Sam2PromptPoint(1, anchorX, anchorY, true))))
                override fun proposeBodyMode(bitmap: Bitmap, anchorX: Float, anchorY: Float, previousPersonCentroids: Map<Int, Pair<Float, Float>>) =
                    listOf(Sam2PromptGroup(1, listOf(Sam2PromptPoint(1, anchorX, anchorY, true)))) to mapOf(1 to (anchorX to anchorY))
                override fun close() {}
            }
        }
        MediaPipeCutoutEngine.clearPreviewCaches()
        try {
            val cutout = CutoutSegmentationHelper.generateSubjectCutoutBitmapSync(
                bmp,
                featherRadius = 2f,
                context = RuntimeEnvironment.getApplication()
            )
            assertEquals("Background corner must be transparent", 0, Color.alpha(cutout.getPixel(2, 2)))
            assertTrue("Centered subject pixel must remain opaque", Color.alpha(cutout.getPixel(30, 28)) > 200)
        } finally {
            Sam2OnnxEngine.testBackendFactory = prevFactory
            OnDeviceObjectProposalHelper.testSessionFactory = prevPropFactory
            MediaPipeCutoutEngine.clearPreviewCaches()
        }
    }

    // =========================================================================
    // 4. Undo / Redo Snapshot Completeness
    // =========================================================================

    @Test
    fun `undo and redo restore keyframes chroma colors and audio mixer settings`() {
        val state = VideoEditorState()
        state.chromaKeyColor = "Green"
        state.chromaCustomColor = ComposeColor(0xFF10B981)
        state.masterVolume = 1.0f
        state.audioTrackVolume = 0.8f
        state.isMasterMuted = false
        state.customKeyframesList = listOf(CustomKeyframe(0.5f, "main", 10f, 10f))

        state.saveHistorySnapshot("Mixer & Keyframe Edit")
        state.chromaKeyColor = "Custom"
        state.chromaCustomColor = ComposeColor(0xFFFF0055)
        state.masterVolume = 0.3f
        state.audioTrackVolume = 0.2f
        state.isMasterMuted = true
        state.customKeyframesList = emptyList()

        state.performUndo()
        assertEquals("Green", state.chromaKeyColor)
        assertEquals(ComposeColor(0xFF10B981), state.chromaCustomColor)
        assertEquals(1.0f, state.masterVolume, 0.001f)
        assertEquals(0.8f, state.audioTrackVolume, 0.001f)
        assertFalse(state.isMasterMuted)
        assertEquals(1, state.customKeyframesList.size)

        state.performRedo()
        assertEquals("Custom", state.chromaKeyColor)
        assertEquals(0.3f, state.masterVolume, 0.001f)
        assertTrue(state.isMasterMuted)
        assertTrue(state.customKeyframesList.isEmpty())
    }

    // =========================================================================
    // 5. Creator Studio Template Code Parser & AI Studio On-Device DSP Helpers
    // =========================================================================

    @Test
    fun `parseTemplatePresetCode handles XML JSON key-value and rejects invalid snippets`() {
        val xml = parseTemplatePresetCode("""<preset name="Cyber Edit" filter="Vapor" effect="Cold Blue" speed="1.25" ratio="9:16" />""")
        assertNotNull(xml)
        assertEquals("Cyber Edit", xml!!.name)
        assertEquals("Vapor", xml.params["filter"])
        assertEquals("1.25", xml.params["speed"])

        val json = parseTemplatePresetCode("""{"name":"Warm Glow","filter":"Warm","brightness":"62"}""")
        assertNotNull(json)
        assertEquals("Warm Glow", json!!.name)
        assertEquals("62", json.params["brightness"])

        val kv = parseTemplatePresetCode("name=Slow Motion\nspeed=0.5\nsharpness=80")
        assertNotNull(kv)
        assertEquals("Slow Motion", kv!!.name)
        assertEquals("0.5", kv.params["speed"])

        assertNull(parseTemplatePresetCode("   "))
        assertNull(parseTemplatePresetCode("random non-preset prose without parameters"))
    }

    @Test
    fun `enhancePcmSamples attenuates noise floor and levels speech peaks safely`() {
        val input = ShortArray(200) { i ->
            if (i < 100) 200.toShort() else 6000.toShort()
        }
        val cleaned = enhancePcmSamples(input, noiseGate = true, deReverb = false)
        assertEquals(input.size, cleaned.size)
        val quietAvg = cleaned.take(50).map { abs(it.toInt()) }.average()
        val speechAvg = cleaned.drop(120).map { abs(it.toInt()) }.average()
        assertTrue("Speech energy must far exceed gated noise floor ($speechAvg vs $quietAvg)", speechAvg > quietAvg * 8.0)
    }

    @Test
    fun `buildTimeSyncedCaptions and formatCuesAsSrt generate valid non-overlapping SRT`() {
        val cues = buildTimeSyncedCaptions("First sentence here. Second caption line!", totalDurationSecs = 6f)
        assertEquals(2, cues.size)
        assertTrue(cues[0].endSecs <= cues[1].startSecs + 0.001f)
        val srt = formatCuesAsSrt(cues)
        assertTrue(srt.contains("1\n00:00:00,000 -->"))
        assertTrue(srt.contains("First sentence here."))
        assertTrue(srt.contains("Second caption line!"))
        assertTrue(buildTimeSyncedCaptions("   ", 5f).isEmpty())
    }

    @Test
    fun `enhanceBitmapPixels upscales cleanly within cap without mutating input`() {
        val src = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(100, 120, 140))
        }
        val out = enhanceBitmapPixels(src, targetScale = 1.5f)
        assertEquals(120, out.width)
        assertEquals(90, out.height)
        assertFalse(src.isRecycled)
    }

    @Test
    fun `theme font choices map cleanly without removed font assets`() {
        val choices = com.example.ui.theme.AppFontChoice.values()
        assertEquals(4, choices.size)
        choices.forEach { choice ->
            val typography = com.example.ui.theme.createCustomTypography(choice)
            assertNotNull(typography.bodyLarge.fontFamily)
        }
    }

    @Test
    fun `custom motion tracker initializes cleanly without bundled task assets`() {
        val ctx = RuntimeEnvironment.getApplication()
        val session = com.example.utils.MediaPipeMotionTracker.initializeMotionTracker(ctx, "Custom")
        assertTrue("Custom SAD tracker must remain ready even before Face/Pose models are downloaded", session.isReady)
        session.close()
    }
}
