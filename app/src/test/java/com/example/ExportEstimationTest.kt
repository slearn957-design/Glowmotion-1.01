package com.example

import com.example.utils.Media3VideoExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportEstimationTest {

    @Test
    fun `estimate file size scales with resolution and duration`() {
        val size1080p60fps10s = Media3VideoExporter.estimateFileSizeBytes(
            resolution = "1080P",
            fps = "60",
            durationSecs = 10f,
            formatType = "Video"
        )
        val size720p60fps10s = Media3VideoExporter.estimateFileSizeBytes(
            resolution = "720P",
            fps = "60",
            durationSecs = 10f,
            formatType = "Video"
        )
        val size1080p60fps20s = Media3VideoExporter.estimateFileSizeBytes(
            resolution = "1080P",
            fps = "60",
            durationSecs = 20f,
            formatType = "Video"
        )

        // 1080P should be larger than 720P
        assertTrue("1080P should be larger than 720P", size1080p60fps10s > size720p60fps10s)

        // 20s should be approximately double the size of 10s
        assertTrue("20s should be larger than 10s", size1080p60fps20s > size1080p60fps10s)
    }

    @Test
    fun `format bytes returns readable string`() {
        val kbString = Media3VideoExporter.formatBytes(500 * 1024L)
        assertEquals("500 KB", kbString)

        val mbString = Media3VideoExporter.formatBytes(15 * 1024L * 1024L)
        assertEquals("15.0 MB", mbString)
    }

    @Test
    fun `format types calculate reasonable byte sizes`() {
        val frameSize = Media3VideoExporter.estimateFileSizeBytes(
            resolution = "1080P",
            fps = "60",
            durationSecs = 10f,
            formatType = "Frame"
        )
        // Frame is a snapshot, should be under 2MB
        assertTrue(frameSize in 100_000L..2_000_000L)

        val gifSize = Media3VideoExporter.estimateFileSizeBytes(
            resolution = "1080P",
            fps = "30",
            durationSecs = 3f,
            formatType = "GIF"
        )
        // GIF for 3s should be greater than single frame
        assertTrue(gifSize > frameSize)
    }

    @Test
    fun `resolve target dimensions handles resolutions`() {
        val (w1080, h1080) = Media3VideoExporter.resolveTargetDimensions("1080P", 1920, 1080)
        assertEquals(1920, w1080)
        assertEquals(1080, h1080)

        val (w720, h720) = Media3VideoExporter.resolveTargetDimensions("720P", 1920, 1080)
        assertEquals(1280, w720)
        assertEquals(720, h720)
    }
}
