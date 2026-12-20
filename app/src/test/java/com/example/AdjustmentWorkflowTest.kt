package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.AdjustmentPanelView
import com.example.ui.screens.EditorStateHolder
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.theme.MyApplicationTheme
import com.example.utils.ColorAdjustParams
import com.example.utils.ColorAdjustmentEngine
import com.example.utils.ColorWheelZone
import com.example.utils.ColorWheelsData
import com.example.utils.CurveChannelData
import com.example.utils.CurvePoint
import com.example.utils.HslBandAdjustment
import com.example.utils.HslColorBand
import com.example.utils.Media3VideoExporter
import com.example.utils.ProjectPersistenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdjustmentWorkflowTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private val tempFiles = mutableListOf<File>()
    private val createdProjectIds = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
        createdProjectIds.forEach { ProjectPersistenceManager.deleteProject(context, it) }
        createdProjectIds.clear()
    }

    private fun makeGradientTestBitmap(width: Int = 24, height: Int = 24): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val px = when {
                    x < width / 4 -> Color.rgb(0, 0, 0)         // Pure black
                    x < width / 2 -> Color.rgb(200, 40, 40)     // Vivid red midtone
                    x < (3 * width) / 4 -> Color.rgb(120, 120, 120) // Neutral gray
                    else -> Color.rgb(235, 235, 235)            // Bright highlight
                }
                bmp.setPixel(x, y, px)
            }
        }
        return bmp
    }

    @Test
    fun `brightness lifts black uniformly while exposure preserves black anchor and boosts midtones`() {
        val src = makeGradientTestBitmap()
        val brightOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            source = src,
            params = ColorAdjustParams(brightness = 30f)
        )
        val expOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            source = src,
            params = ColorAdjustParams(exposure = 30f)
        )

        val blackOrig = src.getPixel(1, 1)
        val blackBright = brightOut.getPixel(1, 1)
        val blackExp = expOut.getPixel(1, 1)
        assertEquals(0, Color.red(blackOrig))
        assertTrue("Brightness must lift blacks uniformly", Color.red(blackBright) > 35)
        assertTrue("Exposure should keep pure blacks near 0", Color.red(blackExp) <= 4)

        val grayMid = src.getPixel(14, 12)
        val grayExp = expOut.getPixel(14, 12)
        assertTrue("Positive exposure boosts midtones", Color.red(grayExp) > Color.red(grayMid) + 25)
    }

    @Test
    fun `temperature hsl fade curves and color wheels modify expected tonal channels`() {
        val src = makeGradientTestBitmap()

        // Warm temperature increases Red relative to Blue
        val warmOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            src,
            ColorAdjustParams(temperature = 40f)
        )
        val neutralPx = warmOut.getPixel(14, 12)
        assertTrue(Color.red(neutralPx) > Color.blue(neutralPx) + 15)

        // Fade raises pure black floor
        val fadeOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            src,
            ColorAdjustParams(fade = 60f)
        )
        assertTrue(Color.red(fadeOut.getPixel(1, 1)) >= 12)

        // HSL shifting Red toward green/yellow decreases red dominance on red swatch (x=8)
        val hslOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            src,
            ColorAdjustParams(
                hsl = mapOf(HslColorBand.RED to HslBandAdjustment(hue = 45f, saturation = -10f, luminance = 10f))
            )
        )
        val shiftedRed = hslOut.getPixel(8, 12)
        assertTrue("HSL hue shift raises green component on red patch", Color.green(shiftedRed) > 75)

        // Curves lifting black point
        val liftedCurves = CurveChannelData(
            rgb = listOf(CurvePoint(0f, 0.2f), CurvePoint(0.5f, 0.55f), CurvePoint(1f, 1f))
        )
        val curveOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            src,
            ColorAdjustParams(curves = liftedCurves)
        )
        assertTrue(Color.red(curveOut.getPixel(1, 1)) > 35)

        // Color wheels warm highlights tint
        val wheelOut = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
            src,
            ColorAdjustParams(
                colorWheels = ColorWheelsData(
                    highlights = ColorWheelZone(tintX = 0.8f, tintY = 0f, luminance = 10f)
                )
            )
        )
        val highPx = wheelOut.getPixel(20, 12)
        assertTrue(Color.red(highPx) >= Color.blue(highPx))
    }

    @Test
    fun `auto adjust analyzes dark flat frame and intensity scales cleanly`() {
        val darkFlat = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        darkFlat.eraseColor(Color.rgb(42, 42, 58)) // dark and slightly cool

        val recommended = ColorAdjustmentEngine.analyzeBitmapForAutoAdjust(darkFlat)
        assertFalse("Auto Adjust should produce non-neutral params", recommended.isNeutral())
        assertTrue("Dark frame should receive positive exposure lift", recommended.exposure > 5f)
        assertTrue("Cool frame should receive warm temperature correction", recommended.temperature > 0f)

        val zeroScaled = ColorAdjustmentEngine.scaleParamsByIntensity(recommended, 0f)
        assertTrue("0% intensity should return neutral params", zeroScaled.isNeutral())

        val halfScaled = ColorAdjustmentEngine.scaleParamsByIntensity(recommended, 50f)
        assertEquals(recommended.exposure * 0.5f, halfScaled.exposure, 0.05f)
    }

    @Test
    fun `adjustment layer stacks over main clip when in range and compare original bypasses grading`() {
        val state = VideoEditorState()
        val mainClip = TimelineClip(
            id = "main_1",
            trackType = "main",
            name = "Clip1.mp4",
            startSecs = 0f,
            durationSecs = 10f,
            colorAdjust = ColorAdjustParams(brightness = 10f)
        )
        state.mainClips = listOf(mainClip)
        state.ensureTokenInLayerOrder("clip:main_1", "main")
        state.currentTimeSecs = 2f

        val adjLayer = state.addAdjustmentLayerClip("Warm Layer")
        state.applyColorAdjustParamsToTarget(ColorAdjustParams(brightness = 15f, saturation = 20f))

        // At t=2s, adjustment layer overlaps main clip and sits above it
        val combined = state.resolveEffectiveAdjustmentsForClip(mainClip, timeSecs = 2f)
        assertEquals(25f, combined.brightness, 0.1f)
        assertEquals(20f, combined.saturation, 0.1f)

        // Compare Original temporarily bypasses all color adjustments
        state.isComparingAdjustmentOriginal = true
        val compared = state.resolveEffectiveAdjustmentsForClip(mainClip, timeSecs = 2f)
        assertTrue("Compare original must return neutral params", compared.isNeutral())
        state.isComparingAdjustmentOriginal = false

        // Out of range (t=9s > start+5s) does not apply adjustment layer
        val outOfRange = state.resolveEffectiveAdjustmentsForClip(mainClip, timeSecs = 9f)
        assertEquals(10f, outOfRange.brightness, 0.1f)
        assertEquals(0f, outOfRange.saturation, 0.1f)

        // Multi-layer exporter compositor applies adjustment layer pixels onto rendered frame
        val frameBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(80, 80, 80))
        }
        val config = Media3VideoExporter.ExportConfig(
            layers = listOf(
                Media3VideoExporter.LayerExportSpec(
                    trackType = "main",
                    clipId = "main_1",
                    startSecs = 0f,
                    durationSecs = 10f,
                    colorAdjust = ColorAdjustParams(brightness = 10f)
                ),
                Media3VideoExporter.LayerExportSpec(
                    trackType = "adjustment",
                    clipId = adjLayer.id,
                    mediaType = "Adjustment",
                    startSecs = 0f,
                    durationSecs = 5f,
                    colorAdjust = ColorAdjustParams(brightness = 25f)
                )
            ),
            layerOrder = listOf("clip:${adjLayer.id}", "clip:main_1")
        )
        val rendered = Media3VideoExporter.renderMultiLayerFrameBitmap(
            targetW = 64,
            targetH = 64,
            projectTimeSecs = 1.5f,
            layerBitmaps = mapOf("main_1" to frameBmp),
            config = config,
            proj = Media3VideoExporter.CanvasProjection(64f, 64f, 64f, 64f)
        )
        val outPx = rendered.getPixel(32, 32)
        assertTrue(
            "Exported pixel should reflect clip + adjustment layer brightness lift (${Color.red(outPx)})",
            Color.red(outPx) > 125
        )
    }

    @Test
    fun `apply to all, single reset, full reset, and project persistence round-trip work end-to-end`() {
        val state = VideoEditorState()
        val f1 = File(context.filesDir, "adj_m1.mp4").apply { writeBytes(ByteArray(16) { 1 }) }
        val f2 = File(context.filesDir, "adj_m2.mp4").apply { writeBytes(ByteArray(16) { 2 }) }
        tempFiles.add(f1); tempFiles.add(f2)

        val m1 = TimelineClip(id = "m1", trackType = "main", name = "One.mp4", uri = Uri.fromFile(f1), startSecs = 0f, durationSecs = 4f)
        val m2 = TimelineClip(id = "m2", trackType = "main", name = "Two.mp4", uri = Uri.fromFile(f2), startSecs = 4f, durationSecs = 4f)
        state.mainClips = listOf(m1, m2)
        state.selectClip("main", "m1")

        // Edit m1
        state.applyColorAdjustParamsToTarget(
            ColorAdjustParams(brightness = 18f, contrast = 14f, sharpen = 35f, clarity = 22f)
        )
        assertEquals(0f, state.mainClips[1].colorAdjust.brightness, 0.01f)

        // Apply to all main clips
        state.applyCurrentAdjustmentsToAllMainClips()
        assertEquals(18f, state.mainClips[1].colorAdjust.brightness, 0.01f)
        assertEquals(35f, state.mainClips[1].colorAdjust.sharpen, 0.01f)

        // Single reset on Contrast keeps Brightness intact
        state.resetSingleAdjustmentField("Contrast")
        assertEquals(18f, state.getActiveAdjustmentParams().brightness, 0.01f)
        assertEquals(0f, state.getActiveAdjustmentParams().contrast, 0.01f)

        // Save project with adjustment layer and reload into fresh state
        val adj = state.addAdjustmentLayerClip("Look 1")
        state.applyColorAdjustParamsToTarget(ColorAdjustParams(fade = 40f, grain = 25f))
        assertTrue(ProjectPersistenceManager.saveProject(context, state))
        createdProjectIds.add(state.projectId)

        val restored = VideoEditorState()
        val loadRes = ProjectPersistenceManager.loadProject(context, state.projectId, restored)
        assertTrue(loadRes.loaded)
        assertEquals(1, restored.adjustmentClips.size)
        assertEquals(adj.id, restored.adjustmentClips[0].id)
        assertEquals(40f, restored.adjustmentClips[0].colorAdjust.fade, 0.1f)
        assertEquals(25f, restored.adjustmentClips[0].colorAdjust.grain, 0.1f)
        assertEquals(18f, restored.mainClips[0].colorAdjust.brightness, 0.1f)

        // Full Reset zeroes all parameters on active target
        restored.selectClip("adjustment", adj.id)
        restored.resetAllActiveAdjustments()
        assertTrue(restored.adjustmentClips[0].colorAdjust.isNeutral())
    }

    @Test
    fun `compose adjustment panel exercises auto, sliders, hsl, curves, wheels, layer creation, apply to all, reset, and confirm`() {
        val state = VideoEditorState()
        val m1 = TimelineClip(id = "c1", trackType = "main", name = "Main1", startSecs = 0f, durationSecs = 5f)
        val m2 = TimelineClip(id = "c2", trackType = "main", name = "Main2", startSecs = 5f, durationSecs = 5f)
        state.mainClips = listOf(m1, m2)
        state.selectClip("main", "c1")
        val holder = EditorStateHolder(state)
        var confirmed = false

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.width(360.dp).height(283.dp)) {
                    AdjustmentPanelView(
                        state = holder,
                        onClose = {},
                        onApply = { confirmed = true }
                    )
                }
            }
        }

        // Auto Adjust is first option & displayed
        composeTestRule.onNodeWithTag("adjust_tool_auto").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("adjust_auto_trigger_button").performClick()
        assertTrue(state.autoAdjustBaseParams != null)

        // Select Brightness & adjust slider to +25
        composeTestRule.onNodeWithTag("adjust_tool_brightness").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adjust_active_slider").performSemanticsAction(SemanticsActions.SetProgress) {
            it(25f)
        }
        assertEquals(25f, state.mainClips[0].colorAdjust.brightness, 0.5f)
        composeTestRule.onNodeWithText("+25").assertIsDisplayed()

        // Apply to all copies +25 onto Main2
        composeTestRule.onNodeWithTag("adjust_apply_to_all_button").performClick()
        assertEquals(25f, state.mainClips[1].colorAdjust.brightness, 0.5f)

        // Switch through HSL, Curves, Color Wheels
        composeTestRule.onNodeWithTag("adjust_tool_hsl").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adjust_hsl_hue_slider").assertIsDisplayed()

        composeTestRule.onNodeWithTag("adjust_tool_curves").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adjust_curves_canvas").assertIsDisplayed()

        composeTestRule.onNodeWithTag("adjust_tool_wheels").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adjust_wheel_canvas").assertIsDisplayed()

        // Add Adjustment Layer from panel header
        composeTestRule.onNodeWithTag("adjust_add_layer_button").performClick()
        assertEquals(1, state.adjustmentClips.size)

        // Reset All on the new layer
        composeTestRule.onNodeWithTag("adjust_reset_all_button").performClick()
        assertTrue(state.adjustmentClips[0].colorAdjust.isNeutral())

        // Confirm closes with callback
        composeTestRule.onNodeWithTag("adjust_confirm_button").performClick()
        assertTrue(confirmed)
    }
}
