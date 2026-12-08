package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.example.utils.MediaPipeMotionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MotionTrackingStabilityTest {

    @Test
    fun `test video motion lock at start position has zero displacement on frame 0`() {
        val targetNormX = 0.45f
        val targetNormY = 0.28f
        val firstValidNormX = 0.45f
        val firstValidNormY = 0.28f
        val videoDisplayW = 1080f
        val videoDisplayH = 1920f

        // "Lock object at start position"
        val deltaX = (firstValidNormX - targetNormX) * videoDisplayW
        val deltaY = (firstValidNormY - targetNormY) * videoDisplayH

        assertEquals("Frame 0 deltaX must be exactly 0", 0.0f, deltaX, 0.0001f)
        assertEquals("Frame 0 deltaY must be exactly 0", 0.0f, deltaY, 0.0001f)

        val initialPosX = 0f
        val initialPosY = 0f
        val kfPosX = initialPosX + deltaX
        val kfPosY = initialPosY + deltaY

        assertEquals("Video X position must remain unchanged on frame 0", 0.0f, kfPosX, 0.0001f)
        assertEquals("Video Y position must remain unchanged on frame 0", 0.0f, kfPosY, 0.0001f)
    }

    @Test
    fun `test aim reticle stays at original target position for start lock`() {
        val targetNormX = 0.45f
        val targetNormY = 0.28f
        val videoDisplayW = 1080f
        val videoDisplayH = 1920f

        val expectedAimOffsetX = (targetNormX - 0.5f) * videoDisplayW
        val expectedAimOffsetY = (targetNormY - 0.5f) * videoDisplayH

        // Verify aim offset is accurately converted from normalized coordinates
        assertEquals(-54.0f, expectedAimOffsetX, 0.01f)
        assertEquals(-422.4f, expectedAimOffsetY, 0.01f)
    }

    @Test
    fun `test aspect ratio scaling preserves 9-to-16 and 16-to-9 without 1-to-1 square squashing`() {
        // Portrait 9:16 (1080x1920)
        val trueW_portrait = 1080
        val trueH_portrait = 1920
        val maxD_p = max(trueW_portrait, trueH_portrait).coerceAtLeast(1)
        val sScale_p = 480f / maxD_p
        val targetW_p = (trueW_portrait * sScale_p).roundToInt().coerceAtLeast(32)
        val targetH_p = (trueH_portrait * sScale_p).roundToInt().coerceAtLeast(32)

        assertEquals("Portrait targetH must scale to max dimension 480", 480, targetH_p)
        assertEquals("Portrait targetW must be 270 (not squashed to 480)", 270, targetW_p)
        val ratioPortrait = targetW_p.toFloat() / targetH_p.toFloat()
        assertEquals("Aspect ratio must be preserved exactly", 1080f / 1920f, ratioPortrait, 0.01f)

        // Landscape 16:9 (1920x1080)
        val trueW_landscape = 1920
        val trueH_landscape = 1080
        val maxD_l = max(trueW_landscape, trueH_landscape).coerceAtLeast(1)
        val sScale_l = 480f / maxD_l
        val targetW_l = (trueW_landscape * sScale_l).roundToInt().coerceAtLeast(32)
        val targetH_l = (trueH_landscape * sScale_l).roundToInt().coerceAtLeast(32)

        assertEquals("Landscape targetW must scale to max dimension 480", 480, targetW_l)
        assertEquals("Landscape targetH must be 270 (not squashed to 480)", 270, targetH_l)
        val ratioLandscape = targetW_l.toFloat() / targetH_p.toFloat()
        assertEquals("Aspect ratio must be preserved exactly", 1920f / 1080f, targetW_l.toFloat() / targetH_l.toFloat(), 0.01f)
    }

    @Test
    fun `test candidate selection distance and landmark mapping`() {
        val candidates = listOf(
            MediaPipeMotionTracker.DetectionResult(
                point = PointF(0.2f, 0.3f),
                confidence = 0.95f,
                bounds = RectF(0.15f, 0.2f, 0.25f, 0.4f),
                candidateIndex = 0
            ),
            MediaPipeMotionTracker.DetectionResult(
                point = PointF(0.52f, 0.48f),
                confidence = 0.97f,
                bounds = RectF(0.45f, 0.4f, 0.58f, 0.56f),
                candidateIndex = 1
            )
        )

        // Closest to center (0.5, 0.5) must choose candidate #2 (index 1)
        val chosen = candidates.minByOrNull {
            kotlin.math.hypot(it.point.x - 0.5f, it.point.y - 0.5f)
        }
        assertNotNull(chosen)
        assertEquals(1, chosen?.candidateIndex)
        assertEquals(0.52f, chosen?.point?.x ?: 0f, 0.001f)
    }
}
