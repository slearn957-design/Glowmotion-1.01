package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.parseTemplatePresetCode
import com.example.utils.Media3VideoExporter
import com.example.utils.ProjectPersistenceManager
import com.example.utils.SrtCueEntry
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileOpenAndEditFixesTest {

    @Test
    fun `validateVisualMediaUri accepts extensionless readable image and rejects docs and audio`() {
        val ctx = RuntimeEnvironment.getApplication()
        val pngNoExt = File(ctx.cacheDir, "extensionless_photo").apply {
            val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
            FileOutputStream(this).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        val resValid = ProjectPersistenceManager.validateVisualMediaUri(ctx, Uri.fromFile(pngNoExt), "extensionless_photo")
        assertTrue("Readable PNG without extension should open as Photo", resValid.isValid)
        assertEquals("Photo", resValid.mediaType)

        val pdfDoc = File(ctx.cacheDir, "document.pdf").apply { writeText("%PDF-1.4") }
        val resPdf = ProjectPersistenceManager.validateVisualMediaUri(ctx, Uri.fromFile(pdfDoc), "document.pdf")
        assertFalse("PDF documents must be rejected from visual tracks", resPdf.isValid)

        val audioFile = File(ctx.cacheDir, "beat.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val resAudio = ProjectPersistenceManager.validateVisualMediaUri(ctx, Uri.fromFile(audioFile), "beat.mp3")
        assertFalse("Audio files must be rejected from visual tracks", resAudio.isValid)

        pngNoExt.delete()
        pdfDoc.delete()
        audioFile.delete()
    }

    @Test
    fun `importMediaToProjectStorage copies file and isUriAccessible tracks file existence`() {
        runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val src = File(ctx.cacheDir, "source_art.png").apply {
            val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
            FileOutputStream(this).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        val importedUri = ProjectPersistenceManager.importMediaToProjectStorage(
            ctx,
            "proj_import_test",
            Uri.fromFile(src),
            "source_art.png"
        )
        assertEquals("file", importedUri.scheme)
        assertTrue(ProjectPersistenceManager.isUriAccessible(ctx, importedUri))

        val copiedFile = File(importedUri.path!!)
        assertTrue(copiedFile.exists() && copiedFile.length() > 0L)
        copiedFile.delete()
        assertFalse(ProjectPersistenceManager.isUriAccessible(ctx, importedUri))

        src.delete()
        ProjectPersistenceManager.deleteProject(ctx, "proj_import_test")
        }
    }

    @Test
    fun `parseSrtTextToCues and createProjectFromAsset open SRT files as editable timeline text`() {
        runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val bomSrt = "\uFEFF1\n00:00:00,500 --> 00:00:02,250\nFirst line\n\n2\n00:00:03.000 --> 00:00:05.500\nSecond line\n"
        val cues = ProjectPersistenceManager.parseSrtTextToCues(bomSrt)
        assertEquals(2, cues.size)
        assertEquals(0.5f, cues[0].startSecs, 0.01f)
        assertEquals("First line", cues[0].text)
        assertEquals(3.0f, cues[1].startSecs, 0.01f)
        assertEquals("Second line", cues[1].text)

        val (pid, ratio) = ProjectPersistenceManager.createProjectFromAsset(
            context = ctx,
            projectName = "Imported Captions",
            cues = cues
        )
        assertEquals("9:16", ratio)

        val loadedState = VideoEditorState(initialRatio = "9:16", context = ctx)
        val loadRes = ProjectPersistenceManager.loadProject(ctx, pid, loadedState)
        assertTrue(loadRes.loaded)
        assertEquals(2, loadedState.textClips.size)
        assertTrue(loadedState.hasTextLayer)
        assertEquals("First line", loadedState.textClips[0].textContent)
        assertEquals("Second line", loadedState.textClips[1].textContent)

        ProjectPersistenceManager.deleteProject(ctx, pid)
        }
    }

    @Test
    fun `saveProject and loadProject preserve full color filter transform camera and text styles`() {
        val ctx = RuntimeEnvironment.getApplication()
        val mediaFile = File(ctx.filesDir, "roundtrip_frame.png").apply {
            val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            FileOutputStream(this).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        val mediaUri = Uri.fromFile(mediaFile)

        val original = VideoEditorState(initialRatio = "4:3", context = ctx).apply {
            projectId = "proj_full_roundtrip"
            projectName = "Full Properties Edit"
            mainMediaUri = mediaUri
            mainMediaType = "Photo"
            mainMediaName = "roundtrip_frame.png"
            mainClips = listOf(
                TimelineClip(
                    id = "m1",
                    trackType = "main",
                    name = "roundtrip_frame.png",
                    uri = mediaUri,
                    mediaType = "Photo",
                    durationSecs = 8f
                )
            )
            selectedFilterName = "Cyber Glow"
            filterIntensity = 72f
            selectedEffectName = "VHS Glitch"
            effectIntensity = 65f
            colorBrightnessValue = 68f
            colorContrastValue = 61f
            colorSaturationValue = 82f
            imageSharpnessValue = 35f
            speedMultiplier = 1.75f
            isShakeEffectEnabled = true
            shakeIntensity = 64f
            shakeSpeed = 48f
            shakeType = "Earthquake"
            blurEffectAmount = 18f
            motionBlurEnabled = true
            motionBlurAmount = 70f
            motionBlurAngle = 45f
            positionX = 24f
            positionY = -16f
            mainMediaScale = 1.4f
            positionZRotation = 12f
            mainMediaOpacity = 0.85f
            isMainFlippedH = true
            isMainFlippedV = true
            overlayBlendMode = "Screen"
            cropLeft = 10f
            cropTop = 8f
            cropRight = 90f
            cropBottom = 92f
            isCircleCrop = true
            circleCenterX = 0.45f
            circleCenterY = 0.55f
            circleSizePct = 70f
            maskShape = "Circle"
            maskSize = 75f
            maskFeather = 15f
            maskRotation = 30f
            isMaskInverted = true
            nullCameraPanX = 14f
            nullCameraPanY = -9f
            nullCameraZoom = 1.3f
            nullCameraRotation = 6f
            nullCamera3DTilt = 18f
            textFontStyle = "Monospace"
        }

        assertTrue(ProjectPersistenceManager.saveProject(ctx, original))

        val restored = VideoEditorState(initialRatio = "9:16", context = ctx)
        val loadRes = ProjectPersistenceManager.loadProject(ctx, "proj_full_roundtrip", restored)
        assertTrue(loadRes.loaded)
        assertEquals("4:3", restored.currentRatio)
        assertEquals("Cyber Glow", restored.selectedFilterName)
        assertEquals(72f, restored.filterIntensity, 0.01f)
        assertEquals("VHS Glitch", restored.selectedEffectName)
        assertEquals(65f, restored.effectIntensity, 0.01f)
        assertEquals(68f, restored.colorBrightnessValue, 0.01f)
        assertEquals(61f, restored.colorContrastValue, 0.01f)
        assertEquals(82f, restored.colorSaturationValue, 0.01f)
        assertEquals(35f, restored.imageSharpnessValue, 0.01f)
        assertEquals(1.75f, restored.speedMultiplier, 0.01f)
        assertTrue(restored.isShakeEffectEnabled)
        assertEquals("Earthquake", restored.shakeType)
        assertEquals(18f, restored.blurEffectAmount, 0.01f)
        assertTrue(restored.motionBlurEnabled)
        assertEquals(24f, restored.positionX, 0.01f)
        assertEquals(-16f, restored.positionY, 0.01f)
        assertEquals(1.4f, restored.mainMediaScale, 0.01f)
        assertEquals(12f, restored.positionZRotation, 0.01f)
        assertEquals(0.85f, restored.mainMediaOpacity, 0.01f)
        assertTrue(restored.isMainFlippedH)
        assertTrue(restored.isMainFlippedV)
        assertEquals("Screen", restored.overlayBlendMode)
        assertTrue(restored.isCircleCrop)
        assertEquals("Circle", restored.maskShape)
        assertTrue(restored.isMaskInverted)
        assertEquals(14f, restored.nullCameraPanX, 0.01f)
        assertEquals(1.3f, restored.nullCameraZoom, 0.01f)
        assertEquals(18f, restored.nullCamera3DTilt, 0.01f)
        assertEquals("Monospace", restored.textFontStyle)

        mediaFile.delete()
        ProjectPersistenceManager.deleteProject(ctx, "proj_full_roundtrip")
    }

    @Test
    fun `parseTemplatePresetCode handles BOM comments nested JSON property tags and Alight Motion XML`() {
        val amXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!-- Exported Alight Motion preset -->
            <scene title="AM Smooth Shake" width="1080" height="1920">
                <effect id="com.alightcreative.effects.oscillate" />
                <property name="speed" value="1.35" />
            </scene>
        """.trimIndent()
        val parsedAm = parseTemplatePresetCode("\uFEFF$amXml")
        assertNotNull(parsedAm)
        assertEquals("AM Smooth Shake", parsedAm!!.name)
        assertEquals("9:16", parsedAm.params["ratio"])
        assertEquals("Oscillate", parsedAm.params["effect"])
        assertEquals("1.35", parsedAm.params["speed"])

        val nestedJson = """{"title":"Cine Look","params":{"aspectRatio":"16:9","colorFilter":"Teal Orange","speedMultiplier":"0.8"}}"""
        val parsedJson = parseTemplatePresetCode(nestedJson)
        assertNotNull(parsedJson)
        assertEquals("Cine Look", parsedJson!!.name)
        assertEquals("16:9", parsedJson.params["ratio"])
        assertEquals("Teal Orange", parsedJson.params["filter"])
        assertEquals("0.8", parsedJson.params["speed"])

        assertNull(parseTemplatePresetCode("just some random notes without parameters"))
    }

    @Test
    fun `exportCurrentFrameAsPng decodes photo files directly instead of blank canvas`() {
        runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val photoFile = File(ctx.cacheDir, "frame_source_photo.png").apply {
            val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(220, 40, 90))
            }
            FileOutputStream(this).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        val res = Media3VideoExporter.exportCurrentFrameAsPng(
            context = ctx,
            inputUri = Uri.fromFile(photoFile),
            timeSecs = 1.5f,
            onProgress = { _, _ -> }
        )
        assertTrue("Photo frame PNG export should succeed: ${res.errorMessage}", res.success)
        assertNotNull(res.outputFile)
        assertTrue(res.outputFile!!.exists() && res.outputFile!!.length() > 0L)
        assertEquals("120x80", res.outputResolution)

        photoFile.delete()
        res.outputFile?.delete()
        }
    }
}
