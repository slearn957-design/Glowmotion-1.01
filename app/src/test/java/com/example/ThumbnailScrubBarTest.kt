package com.example

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.FrameAccurateThumbnailScrubBar
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import com.example.ui.screens.computeFrameNumber
import com.example.ui.screens.computeScrubTimeFromOffsetPx
import com.example.ui.screens.formatFrameAccurateTimecode
import com.example.ui.screens.mapClipSourceMsToTimelineSecs
import com.example.ui.screens.mapTimelineTimeToClipSourceMs
import com.example.ui.screens.resolveTimelineScrubDurationSecs
import com.example.ui.screens.sampleFilmstripSlots
import com.example.ui.screens.stepByFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThumbnailScrubBarTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `computeScrubTimeFromOffsetPx snaps to exact frame boundaries across fps`() {
        val width = 300f
        val duration = 10f
        val fps = 30f // frame duration = 1/30 s

        // Halfway across bar = 5.000s = frame 150
        val midSecs = computeScrubTimeFromOffsetPx(150f, width, duration, fps, snapToFrame = true)
        assertEquals(5.0f, midSecs, 0.001f)
        assertEquals(150, computeFrameNumber(midSecs, fps))

        // Arbitrary offset near frame 100 (~3.3333s -> x = 100.2f) snaps to frame 100
        val t100 = computeScrubTimeFromOffsetPx(100.2f, width, duration, fps, snapToFrame = true)
        assertEquals(100, computeFrameNumber(t100, fps))
        assertEquals(100f / 30f, t100, 0.001f)

        // Clamps out-of-bounds drags cleanly to [0f, duration]
        assertEquals(0f, computeScrubTimeFromOffsetPx(-40f, width, duration, fps), 0.0001f)
        assertEquals(duration, computeScrubTimeFromOffsetPx(500f, width, duration, fps), 0.0001f)
    }

    @Test
    fun `stepByFrames advances and rewinds single frames accurately and clamps at boundaries`() {
        val duration = 4.0f
        val fps = 30f
        val t1 = stepByFrames(0f, +1, fps, duration)
        assertEquals(1f / 30f, t1, 0.001f)
        assertEquals(1, computeFrameNumber(t1, fps))

        val t2 = stepByFrames(t1, +1, fps, duration)
        assertEquals(2f / 30f, t2, 0.001f)
        assertEquals(2, computeFrameNumber(t2, fps))

        val backTo0 = stepByFrames(t1, -1, fps, duration)
        assertEquals(0f, backTo0, 0.001f)

        val clampedZero = stepByFrames(0f, -1, fps, duration)
        assertEquals(0f, clampedZero, 0.0001f)

        val clampedEnd = stepByFrames(duration, +5, fps, duration)
        assertEquals(duration, clampedEnd, 0.0001f)
    }

    @Test
    fun `timeline to ExoPlayer source mapping handles trimmed and multi-clip timelines`() {
        val clip1 = TimelineClip(
            id = "c1",
            trackType = "main",
            name = "Clip 1",
            uri = Uri.parse("file:///tmp/clip1.mp4"),
            startSecs = 0f,
            durationSecs = 3.0f,
            sourceOffsetSecs = 2.0f
        )
        val clip2 = TimelineClip(
            id = "c2",
            trackType = "main",
            name = "Clip 2",
            uri = Uri.parse("file:///tmp/clip2.mp4"),
            startSecs = 3.0f,
            durationSecs = 4.0f,
            sourceOffsetSecs = 5.0f
        )
        val clips = listOf(clip1, clip2)

        // Timeline t=1.5s inside clip1 (start=0, sourceOffset=2) -> ExoPlayer pos 3500ms
        assertEquals(3500L, mapTimelineTimeToClipSourceMs(1.5f, clips, 7.0f))

        // Timeline t=4.2s inside clip2 (start=3, sourceOffset=5) -> ExoPlayer pos 6200ms
        assertEquals(6200L, mapTimelineTimeToClipSourceMs(4.2f, clips, 7.0f))

        // Reverse map ExoPlayer 6200ms while clip2 active -> timeline 4.2s
        assertEquals(4.2f, mapClipSourceMsToTimelineSecs(6200L, clip2), 0.001f)

        // Filmstrip slots distribute across both clips with their respective Uris & source timestamps
        val slots = sampleFilmstripSlots(7.0f, clips, null, "Video", slotCount = 7)
        assertEquals(7, slots.size)
        assertEquals(clip1.uri, slots[0].uri)
        assertEquals(clip2.uri, slots[5].uri)
        assertTrue(slots[5].sourceTimeUs >= 7_000_000L)
    }

    @Test
    fun `resolveTimelineScrubDurationSecs uses ExoPlayer duration when project duration is unset`() {
        assertEquals(12.5f, resolveTimelineScrubDurationSecs(12_500L, 0f, 60f, emptyList()), 0.01f)
        assertEquals(8.0f, resolveTimelineScrubDurationSecs(C.TIME_UNSET, 8.0f, 60f, emptyList()), 0.01f)
        assertEquals("00:02:15", formatFrameAccurateTimecode(2.5f, 30f))
        assertEquals("01:05:00", formatFrameAccurateTimecode(65.0f, 30f))
    }

    @Test
    fun `FrameAccurateThumbnailScrubBar UI renders empty state and seeks ExoPlayer via single-frame buttons`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val editorState = VideoEditorState(initialRatio = "9:16").apply {
            selectedFps = "30"
            currentTimeSecs = 0f
        }
        var addClicked = false
        val player = ExoPlayer.Builder(context).build()

        try {
            composeTestRule.setContent {
                MaterialTheme {
                    FrameAccurateThumbnailScrubBar(
                        state = editorState,
                        mainExoPlayer = player,
                        onShowAddActionSheet = { addClicked = true }
                    )
                }
            }
            composeTestRule.waitForIdle()

            // Initially no media -> shows interactive empty state
            composeTestRule.onNodeWithTag("thumbnail_scrub_bar").assertIsDisplayed()
            composeTestRule.onNodeWithTag("scrub_bar_empty_state").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            assertTrue(addClicked)

            // Add a clip -> switches to filmstrip track with active frame step controls
            composeTestRule.runOnUiThread {
                editorState.mainClips = listOf(
                    TimelineClip(
                        id = "main_1",
                        trackType = "main",
                        name = "Clip 1",
                        mediaType = "Photo",
                        startSecs = 0f,
                        durationSecs = 4.0f
                    )
                )
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("scrub_bar_filmstrip_track").assertIsDisplayed()
            composeTestRule.onNodeWithTag("scrub_bar_timecode_label").assertIsDisplayed()
            composeTestRule.onNodeWithText("00:00:00").assertIsDisplayed()
            composeTestRule.onNodeWithText("F0").assertIsDisplayed()

            // Step +1 frame -> advances timeline and updates SMPTE + frame counter to F1
            composeTestRule.onNodeWithTag("scrub_next_frame_button").assertIsEnabled().performClick()
            composeTestRule.waitForIdle()
            assertEquals(1f / 30f, editorState.currentTimeSecs, 0.002f)
            composeTestRule.onNodeWithText("00:00:01").assertIsDisplayed()
            composeTestRule.onNodeWithText("F1").assertIsDisplayed()

            // Step -1 frame -> returns to F0
            composeTestRule.onNodeWithTag("scrub_prev_frame_button").assertIsEnabled().performClick()
            composeTestRule.waitForIdle()
            assertEquals(0f, editorState.currentTimeSecs, 0.002f)
            composeTestRule.onNodeWithText("00:00:00").assertIsDisplayed()
        } finally {
            composeTestRule.runOnUiThread {
                player.release()
            }
        }
    }
}
