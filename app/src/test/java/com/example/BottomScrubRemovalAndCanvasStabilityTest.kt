package com.example

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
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
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BottomScrubRemovalAndCanvasStabilityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `bottom thumbnail scrub preview is removed and canvas height stays locked when unselecting layer during processing`() {
        val mainClip = TimelineClip(
            id = "main_1",
            trackType = "main",
            name = "MainClip.mp4",
            uri = Uri.parse("file:///tmp/main_clip.mp4"),
            mediaType = "Video",
            startSecs = 0f,
            durationSecs = 5f
        )
        val overlayClip = TimelineClip(
            id = "ov_1",
            trackType = "overlay",
            name = "OverlayClip.mp4",
            uri = Uri.parse("file:///tmp/ov_clip.mp4"),
            mediaType = "Video",
            startSecs = 0f,
            durationSecs = 3f
        )
        val state = VideoEditorState(initialRatio = "9:16").apply {
            mainClips = listOf(mainClip)
            mainMediaName = mainClip.name
            mainMediaUri = mainClip.uri
            mainMediaType = "Video"
            overlayClips = listOf(overlayClip)
            overlayMediaName = overlayClip.name
            overlayMediaUri = overlayClip.uri
            overlayMediaType = "Video"
            selectedTrackType = "main"
            selectedClipId = mainClip.id
        }

        composeTestRule.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.size(360.dp, 780.dp)) {
                    EditorScreen(
                        initialRatio = "9:16",
                        externalState = state,
                        onNavigateBack = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // 1. Bottom thumbnail + timecode scrub bar must NOT exist in EditorScreen
        composeTestRule.onAllNodesWithTag("thumbnail_scrub_bar", useUnmergedTree = true).assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("scrub_bar_empty_state", useUnmergedTree = true).assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("scrub_bar_filmstrip_track", useUnmergedTree = true).assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("scrub_bar_timecode_label", useUnmergedTree = true).assertCountEquals(0)

        // Capture baseline canvas bounds with layer selected
        val initialBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue("Expected positive canvas height, got ${initialBounds.height}", initialBounds.height > 200f)

        // 2. Unselect layer -> canvas size MUST stay identical
        composeTestRule.runOnUiThread {
            state.selectedTrackType = null
            state.selectedClipId = null
        }
        composeTestRule.waitForIdle()

        val unselectedIdleBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals("Canvas width must not change on layer unselect", initialBounds.width, unselectedIdleBounds.width, 0.5f)
        assertEquals("Canvas height must not shrink on layer unselect", initialBounds.height, unselectedIdleBounds.height, 0.5f)

        // 3. Start background Motion Track processing with layer selected, then unselect layer while % progresses
        composeTestRule.runOnUiThread {
            state.selectedTrackType = "main"
            state.selectedClipId = mainClip.id
            state.isTrackingProcessing = true
            state.isMotionTrackMinimizedInBackground = true
            state.motionTrackProgress = 42f
        }
        composeTestRule.waitForIdle()

        val selectedProcessingBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals("Canvas height must not shrink during BG tracking", initialBounds.height, selectedProcessingBounds.height, 0.5f)
        composeTestRule.onNodeWithTag("background_tracking_banner", useUnmergedTree = true).assertIsDisplayed()

        // Unselect layer while processing % updates to 68% on narrow 360dp phone!
        composeTestRule.runOnUiThread {
            state.selectedTrackType = null
            state.selectedClipId = null
            state.motionTrackProgress = 68f
        }
        composeTestRule.waitForIdle()

        val unselectedProcessingBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals("Canvas width must remain locked when unselected during processing", initialBounds.width, unselectedProcessingBounds.width, 0.5f)
        assertEquals("Canvas height must NOT shrink when unselected during processing", initialBounds.height, unselectedProcessingBounds.height, 0.5f)

        // Processing % indicator and View / Cancel controls must remain visible & unclipped even when unselected
        composeTestRule.onNodeWithTag("background_tracking_banner", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("background_tracking_progress_text", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("BG Track 68% • 0 KF", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("background_tracking_open_button", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("background_tracking_cancel_button", useUnmergedTree = true).assertIsDisplayed()

        // 4. Reopen Motion Track drawer via "View" while layer is STILL unselected -> must show % progress & Cancel button
        composeTestRule.onNodeWithTag("background_tracking_open_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()

        val drawerOpenBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals("Canvas height must remain locked when opening drawer", initialBounds.height, drawerOpenBounds.height, 0.5f)
        composeTestRule.onNodeWithTag("motion_track_progress_container", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("68%", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("motion_track_cancel_button", useUnmergedTree = true).assertIsDisplayed()

        // 5. Switch to another tool drawer (Filter) while tracking still runs in BG -> canvas overlay pill shows % with zero resize
        composeTestRule.runOnUiThread {
            state.activeToolSetting = "Filter"
        }
        composeTestRule.waitForIdle()
        val filterDrawerBounds = composeTestRule
            .onNodeWithTag("video_preview_frame", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals("Canvas height must stay locked under Filter drawer with BG tracking badge", initialBounds.height, filterDrawerBounds.height, 0.5f)
        composeTestRule.onNodeWithTag("canvas_bg_tracking_badge", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Tracking 68%", useUnmergedTree = true).assertIsDisplayed()

        // Tapping canvas badge returns to Motion Track drawer and Cancel button cancels tracking cleanly
        composeTestRule.onNodeWithTag("canvas_bg_tracking_badge", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("motion_track_cancel_button", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertFalse(state.isTrackingProcessing)
    }

    @Test
    fun `commitTrackingToSelectedLayer commits keyframes to tracked target even when layer is unselected`() {
        val mainClip = TimelineClip(id = "m_orig", trackType = "main", name = "Main.mp4", durationSecs = 4f)
        val state = VideoEditorState(initialRatio = "9:16").apply {
            mainClips = listOf(mainClip)
            selectedTrackType = null
            selectedClipId = null
        }

        val track = listOf(
            CustomKeyframe(timeSecs = 0.0f, target = "main", clipId = mainClip.id, posX = 5f, posY = 2f),
            CustomKeyframe(timeSecs = 0.5f, target = "main", clipId = mainClip.id, posX = 25f, posY = -10f)
        )
        assertTrue(state.commitTrackingToSelectedLayer(track))
        assertEquals(2, state.customKeyframesList.size)
        assertTrue(state.customKeyframesList.all { it.target == "main" && it.clipId == mainClip.id })
    }
}
