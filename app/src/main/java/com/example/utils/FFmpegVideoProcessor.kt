package com.example.utils

import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Utility class providing FFmpeg processing tasks for video editing,
 * frame-by-frame extraction, motion tracking overlay rendering, and export.
 */
object FFmpegVideoProcessor {

    private const val TAG = "FFmpegVideoProcessor"

    /**
     * Executes a raw FFmpeg command asynchronously with progress reporting.
     */
    suspend fun executeCommand(
        cmd: String,
        onProgress: (String) -> Unit = {},
        onComplete: (Boolean, String?) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Executing FFmpeg command: $cmd")
            val session: FFmpegSession = FFmpegKit.execute(cmd)

            val returnCode = session.returnCode
            val isSuccess = ReturnCode.isSuccess(returnCode)
            val failStackTrace = session.failStackTrace

            if (isSuccess) {
                Log.d(TAG, "FFmpeg command completed successfully")
                onComplete(true, session.output)
            } else {
                Log.e(TAG, "FFmpeg command failed with state ${session.state} and rc $returnCode: $failStackTrace")
                onComplete(false, failStackTrace ?: session.output)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "FFmpegKit initialization or execution failed: ${t.message}", t)
            onComplete(false, "FFmpeg error (${t.javaClass.simpleName}): ${t.message}")
        }
    }

    /**
     * Extracts video frames at specified FPS for tracking rendering and motion analysis.
     */
    suspend fun extractFramesForTracking(
        inputPath: String,
        outputDir: File,
        fps: Float = 10f,
        onComplete: (Boolean, List<File>) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        val outputPattern = File(outputDir, "frame_%04d.png").absolutePath
        val command = "-i \"$inputPath\" -vf \"fps=$fps\" \"$outputPattern\""

        executeCommand(command) { success, _ ->
            if (success) {
                val extractedFiles = outputDir.listFiles { _, name -> name.startsWith("frame_") && name.endsWith(".png") }
                    ?.sortedBy { it.name } ?: emptyList()
                onComplete(true, extractedFiles)
            } else {
                onComplete(false, emptyList())
            }
        }
    }

    /**
     * Renders tracked motion overlays (such as body/face tracking boxes or text overlays)
     * back into the video file using FFmpeg filtergraph or overlay pipeline.
     */
    suspend fun renderTrackedOverlayVideo(
        inputVideoPath: String,
        overlayImagePath: String,
        outputPath: String,
        overlayX: Float,
        overlayY: Float,
        onComplete: (Boolean, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        // Build complex filter for overlay rendering
        val command = "-i \"$inputVideoPath\" -i \"$overlayImagePath\" " +
                "-filter_complex \"[0:v][1:v]overlay=${overlayX.toInt()}:${overlayY.toInt()}[out]\" " +
                "-map \"[out]\" -map 0:a? -c:v libx264 -preset ultrafast -crf 23 \"$outputPath\""

        executeCommand(command) { success, output ->
            onComplete(success, if (success) outputPath else (output ?: "Error processing video"))
        }
    }

    /**
     * Applies speed change, rotation, and color grading filters to video clips.
     */
    suspend fun processVideoFilters(
        inputVideoPath: String,
        outputPath: String,
        speedMultiplier: Float = 1.0f,
        brightness: Float = 0.0f,
        contrast: Float = 1.0f,
        onComplete: (Boolean, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val ptsScale = 1.0f / speedMultiplier.coerceAtLeast(0.1f)
        val eqFilter = "eq=brightness=$brightness:contrast=$contrast"
        val filterGraph = "setpts=$ptsScale*PTS,$eqFilter"

        val command = "-i \"$inputVideoPath\" -filter:v \"$filterGraph\" -c:v libx264 -preset ultrafast \"$outputPath\""

        executeCommand(command) { success, output ->
            onComplete(success, if (success) outputPath else (output ?: "Filter processing failed"))
        }
    }
}
