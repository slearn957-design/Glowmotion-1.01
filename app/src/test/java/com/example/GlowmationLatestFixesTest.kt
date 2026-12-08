package com.example

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.example.ui.screens.ChromaSettingsView
import com.example.ui.screens.EditorTimelineSequencer
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.getBottomToolIcon
import com.example.ui.screens.getToolIconLocal
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlowmationLatestFixesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `chroma key tool icons resolve to eyedropper Colorize icon`() {
        assertEquals(Icons.Default.Colorize, getBottomToolIcon("Chroma Key"))
        assertEquals(Icons.Default.Colorize, getBottomToolIcon("chroma"))
        assertEquals(Icons.Default.Colorize, getToolIconLocal("Chroma Key"))
        assertEquals(Icons.Default.Colorize, getToolIconLocal("Chroma"))
    }

    @Test
    fun `chroma key slider percentage readout and clip properties update live during drag without Apply`() {
        val mainClip = TimelineClip(
            id = "m_chroma",
            trackType = "main",
            name = "GreenClip.mp4",
            uri = Uri.parse("file:///tmp/green.mp4"),
            mediaType = "Video",
            durationSecs = 5f,
            chromaKeyEnabled = false,
            chromaKeyThreshold = 50f,
            chromaKeyFeather = 15f,
            chromaKeySpill = 20f
        )
        val state = VideoEditorState(initialRatio = "9:16").apply {
            mainClips = listOf(mainClip)
            selectedTrackType = "main"
            selectedClipId = mainClip.id
            chromaKeyThreshold = 50f
            chromaKeyFeather = 15f
            chromaKeySpill = 20f
        }
        state.beginToolSession("Chroma Key")

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(380.dp, 260.dp)) {
                    ChromaSettingsView(state = state.buildStateHolder())
                }
            }
        }
        composeTestRule.waitForIdle()

        // Initially displays 50%
        composeTestRule.onNodeWithText("50%", useUnmergedTree = true).assertIsDisplayed()

        // Touch-drag the Color Remover slider directly to the right and verify live % update without Apply
        composeTestRule.onNodeWithTag("chroma_threshold_slider", useUnmergedTree = true)
            .performTouchInput { swipeRight(startX = centerX, endX = right - 4f) }
        composeTestRule.waitForIdle()
        assertTrue(
            "Dragging Color Remover slider must raise chromaKeyThreshold live above 70% (was ${state.chromaKeyThreshold})",
            state.chromaKeyThreshold > 70f
        )
        composeTestRule.onNodeWithText("${state.chromaKeyThreshold.toInt()}%", useUnmergedTree = true).assertIsDisplayed()

        // Update all three Chroma sliders programmatically as well and verify live sync
        composeTestRule.runOnUiThread {
            state.setActiveLayerChromaEnabled(true)
            state.setActiveLayerChromaThreshold(78f)
            state.setActiveLayerChromaFeather(32f)
            state.setActiveLayerChromaSpill(64f)
        }
        composeTestRule.waitForIdle()

        // Percentage labels & immutable TimelineClip must update IMMEDIATELY without needing Apply
        composeTestRule.onNodeWithText("78%", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("32%", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("64%", useUnmergedTree = true).assertIsDisplayed()

        val updatedClip = state.mainClips.first { it.id == mainClip.id }
        assertTrue(updatedClip.chromaKeyEnabled)
        assertEquals(78f, updatedClip.chromaKeyThreshold, 0.01f)
        assertEquals(32f, updatedClip.chromaKeyFeather, 0.01f)
        assertEquals(64f, updatedClip.chromaKeySpill, 0.01f)

        // Discarding session restores original pre-session values
        composeTestRule.runOnUiThread {
            state.discardToolSession()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("50%", useUnmergedTree = true).assertIsDisplayed()
        val restoredClip = state.mainClips.first { it.id == mainClip.id }
        assertFalse(restoredClip.chromaKeyEnabled)
        assertEquals(50f, restoredClip.chromaKeyThreshold, 0.01f)
    }

    @Test
    fun `keyframes added at 0_05s intervals never delete or overwrite prior keyframes and step cleanly`() {
        val clip = TimelineClip(
            id = "m_kf",
            trackType = "main",
            name = "Main.mp4",
            durationSecs = 5f
        )
        val state = VideoEditorState(initialRatio = "9:16").apply {
            mainClips = listOf(clip)
            selectedTrackType = "main"
            selectedClipId = clip.id
        }

        val timestamps = listOf(0.00f, 0.05f, 0.10f, 0.15f, 0.20f, 0.25f)
        timestamps.forEachIndexed { idx, t ->
            state.currentTimeSecs = t
            state.positionX = idx * 10f
            state.mainMediaScale = 1f + idx * 0.1f
            assertFalse(
                "0.05s step t=$t should NOT match adjacent keyframe before adding",
                state.hasKeyframeAt("main", clip.id, t)
            )
            state.toggleOrUpdateKeyframe("main", clip.id)
        }

        assertEquals(
            "All 6 keyframes spaced 0.05s apart must be preserved without overwriting",
            6,
            state.customKeyframesList.size
        )
        assertEquals(timestamps, state.customKeyframesList.map { it.timeSecs })

        // Updating scale at 0.10s must NOT overwrite 0.05s or 0.15s keyframes
        state.currentTimeSecs = 0.10f
        state.mainMediaScale = 2.5f
        state.syncKeyframeIfPresent("main", clip.id, changedProperty = "scale")

        assertEquals(6, state.customKeyframesList.size)
        assertEquals(1.1f, state.customKeyframesList[1].scale, 0.01f) // 0.05s untouched
        assertEquals(2.5f, state.customKeyframesList[2].scale, 0.01f) // 0.10s updated
        assertEquals(1.3f, state.customKeyframesList[3].scale, 0.01f) // 0.15s untouched

        // Stepping forward & backward through 0.05s keyframes must visit every 0.05s keyframe
        state.currentTimeSecs = 0.00f
        state.jumpToNextKeyframe()
        assertEquals(0.05f, state.currentTimeSecs, 0.005f)
        state.jumpToNextKeyframe()
        assertEquals(0.10f, state.currentTimeSecs, 0.005f)
        state.jumpToPreviousKeyframe()
        assertEquals(0.05f, state.currentTimeSecs, 0.005f)

        // Toggling exactly on 0.05s removes ONLY the 0.05s keyframe
        state.toggleOrUpdateKeyframe("main", clip.id)
        assertEquals(5, state.customKeyframesList.size)
        assertFalse(state.hasKeyframeAt("main", clip.id, 0.05f))
        assertTrue(state.hasKeyframeAt("main", clip.id, 0.00f))
        assertTrue(state.hasKeyframeAt("main", clip.id, 0.10f))
    }

    @Test
    fun `timeline trim brackets render strictly outside clip start and end boundaries without overlapping clip interior`() {
        val mainClip = TimelineClip(
            id = "m_trim",
            trackType = "main",
            name = "TrimMain.mp4",
            mediaType = "Video",
            startSecs = 0f,
            durationSecs = 1.5f,
            originalDurationSecs = 4.0f
        )
        val overlayClip = TimelineClip(
            id = "ov_trim",
            trackType = "overlay",
            name = "TrimOv.png",
            mediaType = "Photo",
            startSecs = 0.2f,
            durationSecs = 1.2f
        )
        val state = VideoEditorState(initialRatio = "9:16").apply {
            mainClips = listOf(mainClip)
            overlayClips = listOf(overlayClip)
            selectedTrackType = "main"
            selectedClipId = mainClip.id
        }

        composeTestRule.setContent {
            MyApplicationTheme {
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
        composeTestRule.waitForIdle()

        val mainBounds = composeTestRule.onNodeWithTag("video_clip_${mainClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val mainStartHandleBounds = composeTestRule.onNodeWithTag("video_trim_start_${mainClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val mainEndHandleBounds = composeTestRule.onNodeWithTag("video_trim_end_${mainClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

        assertTrue(
            "Start '[' handle (${mainStartHandleBounds.left}..${mainStartHandleBounds.right}) must sit outside before clip left (${mainBounds.left})",
            mainStartHandleBounds.right <= mainBounds.left + 1.5f
        )
        assertTrue(
            "End ']' handle (${mainEndHandleBounds.left}..${mainEndHandleBounds.right}) must sit outside after clip right (${mainBounds.right})",
            mainEndHandleBounds.left >= mainBounds.right - 1.5f
        )

        // Dragging end ']' handle right extends clip duration
        composeTestRule.onNodeWithTag("video_trim_end_${mainClip.id}", useUnmergedTree = true)
            .performTouchInput { swipeRight(startX = centerX, endX = centerX + 80f) }
        composeTestRule.waitForIdle()
        assertTrue(
            "Dragging external end handle must increase clip duration",
            state.mainClips.first().durationSecs > 1.5f
        )

        // Select overlay clip and verify its brackets also sit outside overlay clip edges
        composeTestRule.runOnUiThread {
            state.selectClip("overlay", overlayClip.id)
        }
        composeTestRule.waitForIdle()

        val ovBounds = composeTestRule.onNodeWithTag("overlay_clip_${overlayClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val ovStartHandleBounds = composeTestRule.onNodeWithTag("overlay_trim_start_${overlayClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val ovEndHandleBounds = composeTestRule.onNodeWithTag("overlay_trim_end_${overlayClip.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

        assertTrue(
            "Overlay start '[' handle must sit outside before overlay left",
            ovStartHandleBounds.right <= ovBounds.left + 1.5f
        )
        assertTrue(
            "Overlay end ']' handle must sit outside after overlay right",
            ovEndHandleBounds.left >= ovBounds.right - 1.5f
        )
    }
}
