package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.getStarterDemoUri
import com.example.utils.FFmpegVideoProcessor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashHandlerAndLazyInitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: android.content.Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        GlowmotionApplication.clearCrashReport(context)
    }

    @After
    fun tearDown() {
        GlowmotionApplication.clearCrashReport(context)
    }

    @Test
    fun `GlowmotionApplication writes crash report with device info and stack trace to filesDir and clears it`() {
        val testException = IllegalStateException("Simulated editor init crash", IllegalArgumentException("Root cause failure"))
        GlowmotionApplication.writeCrashReport(context, Thread.currentThread(), testException)

        val crashFile = File(context.filesDir, GlowmotionApplication.CRASH_FILE_NAME)
        assertTrue("last_crash.txt should exist in filesDir", crashFile.exists())

        val content = GlowmotionApplication.readCrashReport(context)
        assertNotNull("Crash report text should be readable", content)
        val report = content!!
        assertTrue(report.contains("=== GLOWMOTION CRASH REPORT ==="))
        assertTrue(report.contains("Android Version:"))
        assertTrue(report.contains("Primary ABI:"))
        assertTrue(report.contains("Supported ABIs:"))
        assertTrue(report.contains("Free System RAM:"))
        assertTrue(report.contains("Simulated editor init crash"))
        assertTrue(report.contains("Root cause failure"))
        assertTrue(report.contains("--- STACK TRACE ---"))

        val cleared = GlowmotionApplication.clearCrashReport(context)
        assertTrue(cleared)
        assertFalse("last_crash.txt should be removed after clearCrashReport", crashFile.exists())
        assertNull(GlowmotionApplication.readCrashReport(context))
    }

    @Test
    fun `CrashReportFullScreenDialog displays trace and invokes copy and clear actions`() {
        val sampleTrace = "=== GLOWMOTION CRASH REPORT ===\njava.lang.RuntimeException: Test boom"
        var copyCount = 0
        var visible by mutableStateOf(true)

        composeTestRule.setContent {
            MaterialTheme {
                if (visible) {
                    CrashReportFullScreenDialog(
                        crashReport = sampleTrace,
                        onCopy = { copyCount++ },
                        onClear = { visible = false }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("crash_report_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("crash_report_text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Simulated boom", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Test boom", substring = true).assertIsDisplayed()

        composeTestRule.onNodeWithTag("crash_copy_button").performClick()
        assertEquals(1, copyCount)

        composeTestRule.onNodeWithTag("crash_clear_button").performClick()
        composeTestRule.onNodeWithTag("crash_report_dialog").assertDoesNotExist()
    }

    @Test
    fun `FFmpegVideoProcessor handles native init failure safely without crashing`() = runBlocking {
        var callbackSuccess: Boolean? = null
        var callbackMessage: String? = null

        FFmpegVideoProcessor.executeCommand("-version") { success, message ->
            callbackSuccess = success
            callbackMessage = message
        }

        assertNotNull("onComplete should always be invoked even if native FFmpegKit cannot load on JVM", callbackSuccess)
        assertFalse("Expected safe failure on JVM without native .so", callbackSuccess!!)
        assertNotNull(callbackMessage)
    }

    @Test
    fun `getStarterDemoUri fails safely without throwing`() {
        val uri = getStarterDemoUri(context)
        assertNotNull(uri)
    }

    @Test
    fun `VideoEditorState buildStateHolder exposes lightweight wrapper without large constructor`() {
        val constructorCount = com.example.ui.screens.EditorStateHolder::class.java.constructors.maxOf { it.parameterCount }
        assertTrue("EditorStateHolder constructor must stay tiny for DEX verification (was $constructorCount)", constructorCount <= 2)

        val editorState = com.example.ui.screens.VideoEditorState(initialRatio = "16:9")
        val holder = editorState.buildStateHolder()
        assertEquals("16:9", holder.currentRatio)
        holder.onPositionXChange(42f)
        assertEquals(42f, holder.positionX, 0.001f)
        assertEquals(42f, editorState.positionX, 0.001f)
    }

    @Test
    fun `EditorScreen renders cleanly for a newly created project`() {
        composeTestRule.setContent {
            MaterialTheme {
                com.example.ui.screens.EditorScreen(
                    initialRatio = "9:16",
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Editing Core", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("editor_init_error_dialog").assertDoesNotExist()
    }

    @Test
    fun `EditorScreen auto-save leaving composition mid-save never triggers LeftCompositionCancellationException dialog`() {
        val state = com.example.ui.screens.VideoEditorState(initialRatio = "9:16").apply {
            projectId = "proj_autosave_cancel_test"
            mainClips = listOf(
                com.example.ui.screens.TimelineClip(
                    id = "m1",
                    trackType = "main",
                    name = "Clip.mp4",
                    mediaType = "Photo",
                    startSecs = 0f,
                    durationSecs = 3f
                )
            )
            hasNullLayer = true
        }
        var showEditor by mutableStateOf(true)

        composeTestRule.setContent {
            MaterialTheme {
                if (showEditor) {
                    com.example.ui.screens.EditorScreen(
                        initialRatio = "9:16",
                        externalState = state,
                        onNavigateBack = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Rapidly mutate tracked keyframes and exit composition right across the auto-save IO window
        composeTestRule.runOnUiThread {
            state.customKeyframesList = listOf(
                com.example.ui.screens.CustomKeyframe(timeSecs = 0.2f, target = "main", clipId = "m1", posX = 12f)
            )
        }
        composeTestRule.mainClock.advanceTimeBy(660L)
        composeTestRule.runOnUiThread {
            state.customKeyframesList = listOf(
                com.example.ui.screens.CustomKeyframe(timeSecs = 0.4f, target = "main", clipId = "m1", posX = 24f)
            )
            showEditor = false
        }
        composeTestRule.waitForIdle()

        // No error dialog should ever appear, and re-entering must load cleanly with valid saved JSON
        composeTestRule.onNodeWithTag("editor_init_error_dialog").assertDoesNotExist()

        composeTestRule.runOnUiThread { showEditor = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("editor_init_error_dialog").assertDoesNotExist()

        val saved = com.example.utils.ProjectPersistenceManager.listProjects(context)
            .find { it.id == "proj_autosave_cancel_test" }
        assertNotNull("Project JSON should still be validly saved on exit", saved)
    }

    @Test
    fun `MainActivity launches and handles window focus without blocking or throwing`() {
        val controller = org.robolectric.Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.setup().get()
        activity.onWindowFocusChanged(true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }
}
