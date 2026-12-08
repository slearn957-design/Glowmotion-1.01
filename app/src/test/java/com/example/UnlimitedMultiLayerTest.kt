package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.EditorStateHolder
import com.example.ui.screens.VideoEditorState
import com.example.utils.ProjectPersistenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnlimitedMultiLayerTest {

    private lateinit var context: Context
    private val createdFiles = mutableListOf<File>()
    private val createdProjectIds = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdFiles.forEach { runCatching { it.delete() } }
        createdFiles.clear()
        createdProjectIds.forEach { ProjectPersistenceManager.deleteProject(context, it) }
        createdProjectIds.clear()
    }

    private fun createTempMediaUri(fileName: String, content: ByteArray = ByteArray(64) { 1 }): Uri {
        val file = File(context.filesDir, "uml_test_$fileName")
        file.parentFile?.mkdirs()
        file.writeBytes(content)
        createdFiles.add(file)
        return Uri.fromFile(file)
    }

    // Scenario 1: Add 5 Photos -> all 5 remain independently
    @Test
    fun scenario1_addFivePhotos_allFiveRemainIndependently() {
        val state = VideoEditorState()
        val holder = EditorStateHolder(state)
        state.currentTimeSecs = 0f

        val photoIds = (1..5).map { idx ->
            val uri = createTempMediaUri("photo_$idx.png")
            val clip = state.importPhotoMedia(uri = uri, name = "photo_$idx.png", durationSecs = 6f)
            state.selectClip("overlay", clip.id)
            holder.onOverlayPositionXChange(idx * 25f)
            holder.onOverlayScaleChange(0.5f + idx * 0.1f)
            holder.onOverlayRotationChange(idx * 10f)
            clip.id
        }

        assertEquals("Adding photos should not populate mainClips", 0, state.mainClips.size)
        assertEquals("All 5 photo layers must coexist", 5, state.overlayClips.size)
        assertEquals("All 5 IDs must be unique", 5, photoIds.toSet().size)
        assertEquals("All 5 URIs must be distinct", 5, state.overlayClips.map { it.uri }.toSet().size)
        assertEquals("All 5 lane indices must be distinct", 5, state.overlayClips.map { it.laneIndex }.toSet().size)
        assertTrue(state.overlayClips.all { it.mediaType == "Photo" })

        val activeAtPlayhead = state.getAllActiveOverlayClips()
        assertEquals("All 5 concurrent photos should be active at 0s", 5, activeAtPlayhead.size)

        photoIds.forEachIndexed { idx, id ->
            val n = idx + 1
            val t = state.computeOverlayTransforms(id)
            assertEquals("Photo $n posX should be isolated", n * 25f, t.x, 0.01f)
            assertEquals("Photo $n scale should be isolated", 0.5f + n * 0.1f, t.scale, 0.01f)
            assertEquals("Photo $n rotation should be isolated", n * 10f, t.rotation, 0.01f)
        }
    }

    // Scenario 2: Add 5 Audio files -> all 5 remain independently
    @Test
    fun scenario2_addFiveAudioFiles_allFiveRemainIndependently() {
        val state = VideoEditorState()
        state.currentTimeSecs = 0f

        val audioIds = (1..5).map { idx ->
            val uri = createTempMediaUri("audio_$idx.m4a")
            val clip = state.importAudioMedia(uri = uri, name = "track_$idx.m4a", durationSecs = 12f + idx)
            state.audioClips = state.audioClips.map {
                if (it.id == clip.id) it.copy(volume = 0.2f * idx) else it
            }
            state.currentTimeSecs = idx * 0.5f
            state.toggleOrUpdateKeyframe("audio", clip.id)
            clip.id
        }

        assertEquals("All 5 audio clips must remain", 5, state.audioClips.size)
        assertEquals("Audio clip IDs must be unique", 5, audioIds.toSet().size)
        assertEquals("Audio lane indices must be unique", 5, state.audioClips.map { it.laneIndex }.toSet().size)
        assertEquals("Audio URIs must be distinct", 5, state.audioClips.map { it.uri }.toSet().size)
        audioIds.forEachIndexed { idx, id ->
            val clip = state.audioClips.first { it.id == id }
            assertEquals(0.2f * (idx + 1), clip.volume, 0.01f)
            assertEquals("Audio clip $id must have 1 scoped keyframe", 1, state.customKeyframesList.count { it.clipId == id })
        }
    }

    // Scenario 3: Add 5 Overlay videos -> all 5 remain independently
    @Test
    fun scenario3_addFiveOverlayVideos_allFiveRemainIndependently() {
        val state = VideoEditorState()
        state.currentTimeSecs = 0f

        val overlayIds = (1..5).map { idx ->
            val uri = createTempMediaUri("ov_vid_$idx.mp4")
            val clip = state.importOverlayMedia(uri = uri, name = "ov_$idx.mp4", mediaType = "Video", durationSecs = 8f + idx)
            clip.id
        }

        assertEquals(5, state.overlayClips.size)
        assertEquals(5, overlayIds.toSet().size)
        assertEquals(5, state.overlayClips.map { it.mediaIdentity }.toSet().size)
        assertEquals(5, state.overlayClips.map { it.uri }.toSet().size)
        assertTrue(state.overlayClips.all { it.mediaType == "Video" })
        assertEquals(5, state.getAllActiveOverlayClips().size)
    }

    // Scenario 4: Add 5 Text layers -> all 5 remain independently
    @Test
    fun scenario4_addFiveTextLayers_allFiveRemainIndependently() {
        val state = VideoEditorState()
        val holder = EditorStateHolder(state)
        state.currentTimeSecs = 0f
        val fonts = listOf("SansSerif", "Serif", "Monospace", "Cursive", "SansSerif")

        val textIds = (1..5).map { idx ->
            val clip = state.addNewTextLayer(content = "Line $idx", durationSecs = 4f)
            state.selectClip("text", clip.id)
            holder.onTextFontStyleChange(fonts[idx - 1])
            state.textClips = state.textClips.map {
                if (it.id == clip.id) it.copy(posX = idx * 15f, posY = -idx * 10f, scale = 1f + idx * 0.1f) else it
            }
            clip.id
        }

        assertTrue(state.hasTextLayer)
        assertEquals(5, state.textClips.size)
        assertEquals(5, textIds.toSet().size)
        assertEquals(5, state.textClips.map { it.laneIndex }.toSet().size)

        textIds.forEachIndexed { idx, id ->
            val n = idx + 1
            val clip = state.textClips.first { it.id == id }
            assertEquals("Line $n", clip.textContent)
            assertEquals(fonts[idx], clip.textFontStyle)
            val tr = state.computeTextTransforms(clip)
            assertEquals(n * 15f, tr.x, 0.01f)
            assertEquals(-n * 10f, tr.y, 0.01f)
            assertEquals(1f + n * 0.1f, tr.scale, 0.01f)
        }
    }

    // Scenario 5: Add 3 Photos, delete the 2nd -> 1st and 3rd remain intact
    @Test
    fun scenario5_addThreePhotos_deleteSecond_firstAndThirdRemainIntact() {
        val state = VideoEditorState()
        val holder = EditorStateHolder(state)
        state.currentTimeSecs = 0f

        val p1 = state.importPhotoMedia(createTempMediaUri("p1.jpg"), "p1.jpg", durationSecs = 5f)
        state.selectClip("overlay", p1.id)
        holder.onOverlayPositionXChange(-120f)
        state.toggleOrUpdateKeyframe("overlay", p1.id)

        val p2 = state.importPhotoMedia(createTempMediaUri("p2.jpg"), "p2.jpg", durationSecs = 5f)
        state.selectClip("overlay", p2.id)
        holder.onOverlayPositionXChange(0f)
        state.toggleOrUpdateKeyframe("overlay", p2.id)

        val p3 = state.importPhotoMedia(createTempMediaUri("p3.jpg"), "p3.jpg", durationSecs = 5f)
        state.selectClip("overlay", p3.id)
        holder.onOverlayPositionXChange(140f)
        state.toggleOrUpdateKeyframe("overlay", p3.id)

        assertEquals(3, state.overlayClips.size)
        assertTrue(state.deleteClipById(p2.id))

        assertEquals(2, state.overlayClips.size)
        assertFalse(state.overlayClips.any { it.id == p2.id })
        assertTrue(p2.mediaIdentity in state.deletedMediaIdentities)
        assertFalse(state.customKeyframesList.any { it.clipId == p2.id })

        val r1 = state.overlayClips.first { it.id == p1.id }
        val r3 = state.overlayClips.first { it.id == p3.id }
        assertEquals(-120f, r1.posX, 0.01f)
        assertEquals(140f, r3.posX, 0.01f)
        assertEquals(1, state.customKeyframesList.count { it.clipId == p1.id })
        assertEquals(1, state.customKeyframesList.count { it.clipId == p3.id })
    }

    // Scenario 6: Mixed layer types coexist; deleting Main Video leaves Overlays/Photos/Audio/Text intact
    @Test
    fun scenario6_mixedLayerTypesCoexist_perClipPropertiesIsolated_deletingMainPreservesNonMain() {
        val state = VideoEditorState()
        val holder = EditorStateHolder(state)

        val mainClip = state.importMainMedia(createTempMediaUri("main.mp4"), "main.mp4", "Video", 15f)
        val photoClip = state.importPhotoMedia(createTempMediaUri("sticker.png"), "sticker.png", 6f)
        val ovVideoClip = state.importOverlayMedia(createTempMediaUri("broll.mp4"), "broll.mp4", "Video", 8f)
        val audioClip = state.importAudioMedia(createTempMediaUri("bgm.mp3"), "bgm.mp3", 15f)
        val textClip = state.addNewTextLayer("Title Card", 5f)

        // Customize properties independently
        state.selectClip("overlay", photoClip.id)
        holder.onOverlayBlendModeChange("Screen")
        holder.onMaskShapeChange("Circle")
        holder.onIsOverlayFlippedHChange(true)

        state.selectClip("overlay", ovVideoClip.id)
        holder.onOverlayBlendModeChange("Multiply")
        holder.onIsOverlayFlippedVChange(true)

        assertEquals(1, state.mainClips.size)
        assertEquals(2, state.overlayClips.size)
        assertEquals(1, state.audioClips.size)
        assertEquals(1, state.textClips.size)

        val updatedPhoto = state.overlayClips.first { it.id == photoClip.id }
        val updatedOv = state.overlayClips.first { it.id == ovVideoClip.id }
        assertEquals("Screen", updatedPhoto.blendMode)
        assertEquals("Circle", updatedPhoto.maskShape)
        assertTrue(updatedPhoto.isFlippedH)
        assertEquals("Multiply", updatedOv.blendMode)
        assertEquals("None", updatedOv.maskShape)
        assertTrue(updatedOv.isFlippedV)
        assertFalse(updatedOv.isFlippedH)

        // Delete Main Video -> non-Main layers must survive untouched
        assertTrue(state.deleteClipById(mainClip.id))
        assertEquals(0, state.mainClips.size)
        assertFalse(state.hasMainVideo())
        assertEquals(2, state.overlayClips.size)
        assertEquals(1, state.audioClips.size)
        assertEquals(1, state.textClips.size)
    }

    // Scenario 7: Save & Reopen preserves all layers, per-layer properties, targetLayerIds, and scoped keyframes
    @Test
    fun scenario7_saveAndReopen_preservesAllLayersPropertiesAndKeyframes() {
        val original = VideoEditorState()
        val holder = EditorStateHolder(original)
        createdProjectIds.add(original.projectId)

        val mainClip = original.importMainMedia(createTempMediaUri("save_main.mp4"), "save_main.mp4", "Video", 20f)
        val p1 = original.importPhotoMedia(createTempMediaUri("save_p1.png"), "save_p1.png", 5f)
        val p2 = original.importPhotoMedia(createTempMediaUri("save_p2.png"), "save_p2.png", 7f)
        val ov1 = original.importOverlayMedia(createTempMediaUri("save_ov1.mp4"), "save_ov1.mp4", "Video", 9f)
        val a1 = original.importAudioMedia(createTempMediaUri("save_a1.mp3"), "save_a1.mp3", 14f)
        val a2 = original.importAudioMedia(createTempMediaUri("save_a2.mp3"), "save_a2.mp3", 11f)
        val t1 = original.addNewTextLayer("Hello World", 4f)
        val t2 = original.addNewTextLayer("Subtitle Two", 6f)

        original.selectClip("overlay", p1.id)
        holder.onOverlayBlendModeChange("Overlay")
        original.overlayClips = original.overlayClips.map {
            if (it.id == p1.id) it.copy(isHidden = true, targetLayerIds = listOf(mainClip.id)) else it
        }
        original.selectClip("text", t2.id)
        holder.onTextFontStyleChange("Monospace")

        original.customKeyframesList = original.customKeyframesList + listOf(
            CustomKeyframe(timeSecs = 1.0f, target = "overlay", posX = 42f, clipId = p1.id),
            CustomKeyframe(timeSecs = 2.0f, target = "overlay", posX = -84f, clipId = p2.id),
            CustomKeyframe(timeSecs = 1.5f, target = "text", posY = 55f, clipId = t2.id)
        )

        assertTrue(ProjectPersistenceManager.saveProject(context, original))

        val restored = VideoEditorState()
        val result = ProjectPersistenceManager.loadProject(context, original.projectId, restored)
        assertTrue(result.loaded)
        assertTrue(result.missingMediaNames.isEmpty())

        assertEquals(1, restored.mainClips.size)
        assertEquals(3, restored.overlayClips.size)
        assertEquals(2, restored.audioClips.size)
        assertEquals(2, restored.textClips.size)
        assertTrue(restored.hasTextLayer)

        val rp1 = restored.overlayClips.first { it.id == p1.id }
        assertEquals("Overlay", rp1.blendMode)
        assertTrue(rp1.isHidden)
        assertEquals(listOf(mainClip.id), rp1.targetLayerIds)

        val rp2 = restored.overlayClips.first { it.id == p2.id }
        assertEquals("Normal", rp2.blendMode)
        assertFalse(rp2.isHidden)

        val rt2 = restored.textClips.first { it.id == t2.id }
        assertEquals("Subtitle Two", rt2.textContent)
        assertEquals("Monospace", rt2.textFontStyle)

        assertEquals(1, restored.customKeyframesList.count { it.clipId == p1.id && it.posX == 42f })
        assertEquals(1, restored.customKeyframesList.count { it.clipId == p2.id && it.posX == -84f })
        assertEquals(1, restored.customKeyframesList.count { it.clipId == t2.id && it.posY == 55f })
        // Suppress unused warnings
        assertNotNull(ov1)
        assertNotNull(a1)
        assertNotNull(a2)
        assertNotNull(t1)
    }

    // Scenario 8: Adding 2nd Main Video triggers 1-max guard; cancel keeps #1, confirm replaces ONLY Main Video
    @Test
    fun scenario8_secondMainVideo_neverDuplicatesOrSilentlyReplaces_confirmationReplacesOnlyMain() {
        val state = VideoEditorState()
        val uri1 = createTempMediaUri("main_one.mp4")
        val uri2 = createTempMediaUri("main_two.mp4")
        val ovClip = state.importOverlayMedia(createTempMediaUri("keep_ov.png"), "keep_ov.png", "Photo", 5f)
        val txtClip = state.addNewTextLayer("Keep Me", 5f)

        val firstMain = state.importMainMedia(uri1, "main_one.mp4", "Video", 12f)
        assertEquals(1, state.mainClips.size)
        assertTrue(state.hasMainVideo())

        // Attempt adding a 2nd Main Video without explicit replacement permission
        val blockedReturn = state.importMainMedia(uri2, "main_two.mp4", "Video", 18f)
        assertEquals("Must still have exactly 1 Main Video", 1, state.mainClips.size)
        assertEquals("Existing Main Video must remain untouched", firstMain.id, state.mainClips.first().id)
        assertEquals(uri1, state.mainClips.first().uri)
        assertEquals(firstMain.id, blockedReturn.id)
        assertEquals("Pending replacement URI must be staged for confirmation", uri2, state.pendingMainVideoReplacementUri)

        // Dismissing confirmation leaves Main Video #1 intact
        state.dismissPendingMainVideoReplacement()
        assertNull(state.pendingMainVideoReplacementUri)
        assertEquals(1, state.mainClips.size)
        assertEquals(uri1, state.mainClips.first().uri)

        // Re-request & Confirm replacement -> replaces ONLY Main Video while keeping Overlays & Text intact
        state.importMainMedia(uri2, "main_two.mp4", "Video", 18f)
        val replaced = state.confirmPendingMainVideoReplacement()
        assertNotNull(replaced)
        assertNull(state.pendingMainVideoReplacementUri)
        assertEquals(1, state.mainClips.size)
        assertNotEquals(firstMain.id, state.mainClips.first().id)
        assertEquals(uri2, state.mainClips.first().uri)
        assertTrue(firstMain.mediaIdentity in state.deletedMediaIdentities)

        // Non-main layers must remain untouched
        assertEquals(1, state.overlayClips.size)
        assertEquals(ovClip.id, state.overlayClips.first().id)
        assertEquals(1, state.textClips.size)
        assertEquals(txtClip.id, state.textClips.first().id)
    }

    // Scenario 9: 5 mixed layers -> selecting and unselecting one layer keeps every layer's transform isolated
    @Test
    fun scenario9_fiveLayers_selectAndUnselect_preservesAllLayerTransformsWithoutStealing() {
        val state = VideoEditorState()
        val holder = EditorStateHolder(state)
        state.currentTimeSecs = 0f

        val mainClip = state.importMainMedia(createTempMediaUri("m5.mp4"), "m5.mp4", "Video", 10f)
        val ov1 = state.importOverlayMedia(createTempMediaUri("ov1.mp4"), "ov1.mp4", "Video", 10f)
        val ov2 = state.importOverlayMedia(createTempMediaUri("ov2.mp4"), "ov2.mp4", "Video", 10f)
        val photo = state.importPhotoMedia(createTempMediaUri("ph1.png"), "ph1.png", 10f)
        val text = state.addNewTextLayer("Five Layers", 5f)

        // Position each layer distinctly
        state.selectClip("main", mainClip.id)
        holder.onPositionXChange(15f)
        holder.onMainMediaScaleChange(1.1f)

        state.selectClip("overlay", ov1.id)
        holder.onOverlayPositionXChange(-90f)
        holder.onOverlayScaleChange(0.85f)
        holder.onMaskShapeChange("Circle")

        state.selectClip("overlay", ov2.id)
        holder.onOverlayPositionXChange(110f)
        holder.onOverlayScaleChange(0.55f)
        holder.onMaskShapeChange("None")

        state.selectClip("overlay", photo.id)
        holder.onOverlayPositionYChange(-75f)
        holder.onOverlayScaleChange(0.65f)

        // Unselect all layers (tap outside) -> NO layer may steal another layer's live transform
        state.selectedTrackType = null
        state.selectedClipId = null

        val mT = state.computeMainTransforms(mainClip.id)
        val o1T = state.computeOverlayTransforms(ov1.id)
        val o2T = state.computeOverlayTransforms(ov2.id)
        val pT = state.computeOverlayTransforms(photo.id)
        val tT = state.computeTextTransforms(text)

        assertEquals(15f, mT.x, 0.01f)
        assertEquals(1.1f, mT.scale, 0.01f)
        assertEquals(-90f, o1T.x, 0.01f)
        assertEquals(0.85f, o1T.scale, 0.01f)
        assertEquals(110f, o2T.x, 0.01f)
        assertEquals(0.55f, o2T.scale, 0.01f)
        assertEquals(-75f, pT.y, 0.01f)
        assertEquals(0.65f, pT.scale, 0.01f)
        assertNotNull(tT)

        // Re-select ov2 and unselect again -> ov1 must still hold its own transform, never photo's or ov2's
        state.selectClip("overlay", ov2.id)
        state.selectedTrackType = null
        state.selectedClipId = null

        val o1After = state.computeOverlayTransforms(ov1.id)
        assertEquals(-90f, o1After.x, 0.01f)
        assertEquals(0.85f, o1After.scale, 0.01f)
        assertEquals("Circle", state.overlayClips.first { it.id == ov1.id }.maskShape)
        assertEquals("None", state.mainClips.first { it.id == mainClip.id }.maskShape)
    }
}
