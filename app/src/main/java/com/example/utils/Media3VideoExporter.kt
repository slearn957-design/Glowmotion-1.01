package com.example.utils

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.example.ui.screens.computeTrueCircleCropRect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Unified Video Export Engine combining Media3 Transformer for single-layer linear exports
 * and a true Multi-Layer Per-Frame Compositor (Canvas + MediaCodec + MediaMuxer) matching
 * EditorCanvasView Z-order, transforms, layer-local 4-edge & true 1:1 Circle crop, masks,
 * filters, text overlays, and AAC audio muxing.
 */
object Media3VideoExporter {

    private const val TAG = "Media3VideoExporter"

    data class VideoMetadata(
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val frameRate: Float,
        val rotation: Int,
        val bitrate: Long
    )

    data class KeyframePoint(
        val timeSecs: Float,
        val target: String,
        val posX: Float = 0f,
        val posY: Float = 0f,
        val scale: Float = 1.0f,
        val rotation: Float = 0f,
        val opacity: Float = 1.0f,
        val clipId: String? = null
    )

    data class LayerExportSpec(
        val trackType: String, // "main", "overlay", "text"
        val clipId: String,
        val uri: Uri? = null,
        val mediaType: String = "Video", // "Video", "Photo", "Text"
        val startSecs: Float = 0f,
        val durationSecs: Float = 10f,
        val sourceOffsetSecs: Float = 0f,
        val speedMultiplier: Float = 1.0f,
        val posX: Float = 0f,
        val posY: Float = 0f,
        val scale: Float = 1.0f,
        val rotation: Float = 0f,
        val opacity: Float = 1.0f,
        val flipH: Boolean = false,
        val flipV: Boolean = false,
        val cropLeft: Float = 0f,
        val cropTop: Float = 0f,
        val cropRight: Float = 100f,
        val cropBottom: Float = 100f,
        val isCircleCrop: Boolean = false,
        val circleCenterX: Float = 0.5f,
        val circleCenterY: Float = 0.5f,
        val circleSizePct: Float = 80f,
        val maskShape: String = "None",
        val maskSize: Float = 100f,
        val maskRotation: Float = 0f,
        val isMaskInverted: Boolean = false,
        val appliedFilter: String = "None",
        val filterIntensity: Float = 80f,
        val effectName: String = "None",
        val effectIntensity: Float = 70f,
        val blendMode: String = "Normal",
        val textContent: String = "",
        val textFontStyle: String = "SansSerif",
        val hidden: Boolean = false,
        val chromaKeyEnabled: Boolean = false,
        val chromaKeyColorArgb: Int = 0xFF10B981.toInt(),
        val chromaKeyThreshold: Float = 50f,
        val chromaKeyFeather: Float = 15f,
        val chromaKeySpill: Float = 20f,
        val aiCutoutEnabled: Boolean = false,
        val aiCutoutFeather: Float = 0f,
        val aiCutoutObjectAdjust: Float = 50f,
        val aiCutoutTargetMode: String = "Object",
        val aiCutoutActionMode: String = "KEEP_OBJECT",
        val aiCutoutEngine: String = "SAM_3_1",
        val aiCutoutAnchorX: Float = 0.5f,
        val aiCutoutAnchorY: Float = 0.5f,
        val aiCutoutCustomPoints: List<com.example.ui.screens.CutoutPromptPoint> = emptyList(),
        val colorAdjust: ColorAdjustParams = ColorAdjustParams()
    )

    data class ExportConfig(
        val resolution: String = "1080P",
        val fps: String = "60",
        val speedMultiplier: Float = 1.0f,
        val trimStartSecs: Float = 0f,
        val trimEndSecs: Float = 0f,
        val rotationDegrees: Float = 0f,
        val scale: Float = 1.0f,
        val flipHorizontal: Boolean = false,
        val flipVertical: Boolean = false,
        val cropLeft: Float = 0f,
        val cropTop: Float = 0f,
        val cropRight: Float = 100f,
        val cropBottom: Float = 100f,
        val autoCropRatio: String = "Off",
        val defaultPosX: Float = 0f,
        val defaultPosY: Float = 0f,
        val canvasViewportWidth: Float = 0f,
        val canvasViewportHeight: Float = 0f,
        val keyframes: List<KeyframePoint> = emptyList(),
        val videoDisplayWidth: Float = 0f,
        val videoDisplayHeight: Float = 0f,
        val clipStartSecs: Float = 0f,
        val clipSourceOffsetSecs: Float = 0f,
        val targetClipId: String? = null,
        val targetLayer: String = "main",
        val canvasRatio: String = "",
        val nullCameraPanX: Float = 0f,
        val nullCameraPanY: Float = 0f,
        val nullCameraZoom: Float = 1.0f,
        val nullCameraRotation: Float = 0f,
        val hasNullLayer: Boolean = false,
        val isCircleCrop: Boolean = false,
        val circleCenterX: Float = 0.5f,
        val circleCenterY: Float = 0.5f,
        val circleSizePct: Float = 80f,
        val layers: List<LayerExportSpec> = emptyList(),
        val trackOrder: List<String> = listOf("main", "overlay", "effect", "audio", "text"),
        val layerOrder: List<String> = emptyList(),
        val hiddenTracks: Set<String> = emptySet(),
        val maskShape: String = "None",
        val maskSize: Float = 100f,
        val maskRotation: Float = 0f,
        val isMaskInverted: Boolean = false,
        val appliedFilter: String = "None",
        val filterIntensity: Float = 80f,
        val selectedEffect: String = "None",
        val formatType: String = "Video"
    )

    data class CanvasProjection(
        val vpW: Float,
        val vpH: Float,
        val vidDispW: Float,
        val vidDispH: Float
    )

    data class ExportResult(
        val success: Boolean,
        val outputFile: File?,
        val outputUri: Uri?,
        val outputResolution: String,
        val outputFps: String,
        val fileSizeBytes: Long,
        val errorMessage: String? = null
    )

    fun interpolateKeyframe(
        keyframes: List<KeyframePoint>,
        currentTimeSecs: Float,
        defaultX: Float,
        defaultY: Float,
        defaultScale: Float,
        defaultRot: Float
    ): KeyframePoint {
        if (keyframes.isEmpty()) {
            return KeyframePoint(currentTimeSecs, "main", defaultX, defaultY, defaultScale, defaultRot, 1f)
        }
        if (currentTimeSecs <= keyframes.first().timeSecs) {
            return keyframes.first()
        }
        if (currentTimeSecs >= keyframes.last().timeSecs) {
            return keyframes.last()
        }
        for (i in 0 until keyframes.size - 1) {
            val k1 = keyframes[i]
            val k2 = keyframes[i + 1]
            if (currentTimeSecs in k1.timeSecs..k2.timeSecs) {
                val span = k2.timeSecs - k1.timeSecs
                val p = if (span > 0.0001f) ((currentTimeSecs - k1.timeSecs) / span).coerceIn(0f, 1f) else 0f
                val smoothScale = (k1.scale + (k2.scale - k1.scale) * p).coerceIn(0.1f, 10f)
                val smoothRot = k1.rotation + (k2.rotation - k1.rotation) * p
                val smoothOpacity = (k1.opacity + (k2.opacity - k1.opacity) * p).coerceIn(0.05f, 1f)

                var interpPosX = k1.posX + (k2.posX - k1.posX) * p
                var interpPosY = k1.posY + (k2.posY - k1.posY) * p
                if (span <= 0.08f) {
                    val snapTol = span * 0.42f
                    val d1 = abs(currentTimeSecs - k1.timeSecs)
                    val d2 = abs(k2.timeSecs - currentTimeSecs)
                    if (d1 <= snapTol && d1 <= d2) {
                        interpPosX = k1.posX
                        interpPosY = k1.posY
                    } else if (d2 <= snapTol) {
                        interpPosX = k2.posX
                        interpPosY = k2.posY
                    }
                }
                return KeyframePoint(
                    timeSecs = currentTimeSecs,
                    target = k1.target,
                    posX = interpPosX,
                    posY = interpPosY,
                    scale = smoothScale,
                    rotation = smoothRot,
                    opacity = smoothOpacity,
                    clipId = k1.clipId ?: k2.clipId
                )
            }
        }
        return keyframes.last()
    }

    fun resolveSourceDisplayDimensions(width: Int, height: Int, rotation: Int): Pair<Int, Int> {
        val normRot = ((rotation % 360) + 360) % 360
        return if (normRot == 90 || normRot == 270) {
            Pair(height.coerceAtLeast(1), width.coerceAtLeast(1))
        } else {
            Pair(width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
    }

    fun resolveCanvasAspectRatio(canvasRatio: String): Float? {
        return when (canvasRatio.trim()) {
            "9:16" -> 9f / 16f
            "16:9" -> 16f / 9f
            "1:1" -> 1f
            "4:3" -> 4f / 3f
            else -> null
        }
    }

    fun extractVideoMetadata(context: Context, uri: Uri): VideoMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    retriever.setDataSource(pfd.fileDescriptor)
                } ?: retriever.setDataSource(context, uri)
            } catch (_: Exception) {
                retriever.setDataSource(context, uri)
            }
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L

            var fps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            } else {
                0f
            }
            if (fps <= 1f) {
                fps = extractTrackFrameRate(context, uri) ?: 30f
            }

            VideoMetadata(
                width = width,
                height = height,
                durationMs = durationMs,
                frameRate = fps,
                rotation = rotation,
                bitrate = bitrate
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract video metadata: ${e.message}")
            VideoMetadata(1920, 1080, 0L, 30f, 0, 8000000L)
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun extractTrackFrameRate(context: Context, uri: Uri): Float? {
        val extractor = MediaExtractor()
        return try {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    extractor.setDataSource(pfd.fileDescriptor)
                } ?: extractor.setDataSource(context, uri, null)
            } catch (_: Exception) {
                extractor.setDataSource(context, uri, null)
            }
            var videoTrackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrackIdx = i
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        val f = try {
                            fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                        } catch (_: Exception) {
                            try { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) } catch (_: Exception) { 0f }
                        }
                        if (f > 1f) return f
                    }
                    break
                }
            }
            if (videoTrackIdx >= 0) {
                val measured = ChromaKeyFrameBaker.measureSampleFpsFromExtractor(extractor, videoTrackIdx)
                if (measured > 1f) return measured
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    fun resolveTargetDimensions(
        resolution: String,
        sourceWidth: Int = 1920,
        sourceHeight: Int = 1080,
        rotation: Int = 0,
        targetAspectRatio: Float? = null
    ): Pair<Int, Int> {
        val (dispW, dispH) = resolveSourceDisplayDimensions(sourceWidth, sourceHeight, rotation)
        val srcAspect = if (dispH > 0) dispW.toFloat() / dispH.toFloat() else 16f / 9f
        val effAspect = if (targetAspectRatio != null && targetAspectRatio > 0.05f) targetAspectRatio else srcAspect
        val isPortrait = effAspect < 1.0f
        val targetShortSide = when (resolution.uppercase().trim()) {
            "144P" -> 144
            "240P" -> 240
            "360P" -> 360
            "420P", "480P" -> 480
            "720P" -> 720
            "1080P" -> 1080
            "2K", "1440P" -> 1440
            "4K", "2160P" -> 2160
            else -> 1080
        }
        val targetWidth: Int
        val targetHeight: Int
        if (isPortrait) {
            targetWidth = targetShortSide
            targetHeight = (targetShortSide / effAspect).roundToInt()
        } else {
            targetHeight = targetShortSide
            targetWidth = (targetShortSide * effAspect).roundToInt()
        }
        val evenW = (maxOf(targetWidth, 16) / 2) * 2
        val evenH = (maxOf(targetHeight, 16) / 2) * 2
        return Pair(evenW, evenH)
    }

    fun resolveCanvasAndVideoDisplayBounds(
        config: ExportConfig,
        sourceDispW: Int,
        sourceDispH: Int,
        targetW: Int,
        targetH: Int
    ): CanvasProjection {
        val vpW = if (config.canvasViewportWidth > 50f) config.canvasViewportWidth else targetW.toFloat()
        val vpH = if (config.canvasViewportHeight > 50f) config.canvasViewportHeight else targetH.toFloat()

        val vidDisp = if (config.videoDisplayWidth > 10f && config.videoDisplayHeight > 10f) {
            Pair(config.videoDisplayWidth, config.videoDisplayHeight)
        } else {
            val mediaAspect = sourceDispW.toFloat() / sourceDispH.coerceAtLeast(1).toFloat()
            val canvasAspect = vpW / vpH.coerceAtLeast(1f)
            if (mediaAspect > canvasAspect) {
                Pair(vpW, vpW / mediaAspect)
            } else {
                Pair(vpH * mediaAspect, vpH)
            }
        }
        return CanvasProjection(
            vpW = vpW,
            vpH = vpH,
            vidDispW = vidDisp.first,
            vidDispH = vidDisp.second
        )
    }

    fun computeOverlayDisplayBoundsForExport(canvasW: Float, canvasH: Float, overlayAspect: Float): Pair<Float, Float> {
        val safeAspect = overlayAspect.coerceIn(0.1f, 10f)
        val baseSpan = minOf(canvasW, canvasH) * 0.55f
        var w = baseSpan.coerceAtLeast(32f)
        var h = w / safeAspect
        val maxW = canvasW * 0.72f
        val maxH = canvasH * 0.72f
        if (h > maxH && h > 1f) {
            val s = maxH / h
            w *= s
            h *= s
        }
        if (w > maxW && w > 1f) {
            val s = maxW / w
            w *= s
            h *= s
        }
        return Pair(w.coerceAtLeast(16f), h.coerceAtLeast(16f))
    }

    fun selectKeyframesForConfig(config: ExportConfig): List<KeyframePoint> {
        val targetLayer = config.targetLayer.ifBlank { "main" }
        return config.keyframes.filter { kf ->
            val targetMatch = kf.target.equals(targetLayer, ignoreCase = true)
            val clipMatch = config.targetClipId == null || kf.clipId == null || kf.clipId == config.targetClipId
            targetMatch && clipMatch
        }.sortedBy { it.timeSecs }
    }

    fun computeFrameTimeSecs(
        presentationTimeUs: Long,
        effectiveTrimStartSecs: Float,
        config: ExportConfig
    ): Float {
        val speed = if (config.speedMultiplier > 0.05f) config.speedMultiplier else 1.0f
        val sourceTimeSecs = effectiveTrimStartSecs + (presentationTimeUs.coerceAtLeast(0L) / 1_000_000f)
        val deltaFromClipSource = (sourceTimeSecs - config.clipSourceOffsetSecs).coerceAtLeast(0f)
        return config.clipStartSecs + deltaFromClipSource * speed
    }

    fun evaluateTransformAtTime(
        config: ExportConfig,
        selectedKeyframes: List<KeyframePoint>,
        timeSecs: Float
    ): KeyframePoint {
        val baseKf = interpolateKeyframe(
            keyframes = selectedKeyframes,
            currentTimeSecs = timeSecs,
            defaultX = config.defaultPosX,
            defaultY = config.defaultPosY,
            defaultScale = config.scale,
            defaultRot = config.rotationDegrees
        )
        if (!config.hasNullLayer) return baseKf

        val cam = com.example.ui.screens.cameraPoseAt(
            config.keyframes.filter { it.target == "camera" }.map {
                com.example.ui.screens.CustomKeyframe(it.timeSecs, "camera", it.posX, it.posY, it.scale, it.rotation)
            }, timeSecs,
            com.example.ui.screens.CustomKeyframe(timeSecs, "camera", config.nullCameraPanX,
                config.nullCameraPanY, config.nullCameraZoom, config.nullCameraRotation)
        )
        val camX = cam.posX
        val camY = cam.posY
        val camZoom = cam.scale.coerceIn(0.1f, 10f)
        val camRot = cam.rotation
        return baseKf.copy(
            posX = (baseKf.posX + camX) * camZoom,
            posY = (baseKf.posY + camY) * camZoom,
            scale = (baseKf.scale * camZoom).coerceIn(0.1f, 10f),
            rotation = baseKf.rotation + camRot
        )
    }

    fun evaluateLayerTransformAtTime(
        layer: LayerExportSpec,
        config: ExportConfig,
        timeSecs: Float
    ): KeyframePoint {
        val layerKeyframes = config.keyframes.filter { kf ->
            kf.target.equals(layer.trackType, ignoreCase = true) &&
                (kf.clipId == null || kf.clipId == layer.clipId)
        }.sortedBy { it.timeSecs }

        val baseKf = interpolateKeyframe(
            keyframes = layerKeyframes,
            currentTimeSecs = timeSecs,
            defaultX = layer.posX,
            defaultY = layer.posY,
            defaultScale = layer.scale,
            defaultRot = layer.rotation
        ).let {
            if (layerKeyframes.isEmpty()) it.copy(opacity = layer.opacity) else it
        }

        if (!config.hasNullLayer || layer.trackType.equals("text", ignoreCase = true)) {
            return baseKf
        }

        val cam = com.example.ui.screens.cameraPoseAt(
            config.keyframes.filter { it.target == "camera" }.map {
                com.example.ui.screens.CustomKeyframe(it.timeSecs, "camera", it.posX, it.posY, it.scale, it.rotation)
            }, timeSecs,
            com.example.ui.screens.CustomKeyframe(timeSecs, "camera", config.nullCameraPanX,
                config.nullCameraPanY, config.nullCameraZoom, config.nullCameraRotation)
        )
        val camX = cam.posX
        val camY = cam.posY
        val camZoom = cam.scale.coerceIn(0.1f, 10f)
        val camRot = cam.rotation
        return baseKf.copy(
            posX = (baseKf.posX + camX) * camZoom,
            posY = (baseKf.posY + camY) * camZoom,
            scale = (baseKf.scale * camZoom).coerceIn(0.1f, 10f),
            rotation = baseKf.rotation + camRot
        )
    }

    fun buildNdcTransformMatrix(
        kf: KeyframePoint,
        config: ExportConfig,
        proj: CanvasProjection,
        targetW: Int,
        targetH: Int
    ): Matrix {
        val outScaleX = targetW.toFloat() / proj.vpW.coerceAtLeast(1f)
        val outScaleY = targetH.toFloat() / proj.vpH.coerceAtLeast(1f)
        val outVidW = proj.vidDispW * outScaleX
        val outVidH = proj.vidDispH * outScaleY

        val flipX = if (config.flipHorizontal) -1f else 1f
        val flipY = if (config.flipVertical) -1f else 1f
        val s = kf.scale.coerceIn(0.1f, 10f)

        val matrix = Matrix()
        matrix.postScale((outVidW / 2f) * s * flipX, (outVidH / 2f) * s * flipY)
        if (abs(kf.rotation) > 0.001f) {
            matrix.postRotate(-kf.rotation)
        }
        val transPxX = kf.posX * outScaleX
        val transPxY = -kf.posY * outScaleY
        matrix.postTranslate(transPxX, transPxY)
        matrix.postScale(2f / targetW.coerceAtLeast(1).toFloat(), 2f / targetH.coerceAtLeast(1).toFloat())
        return matrix
    }

    fun buildBitmapCanvasMatrix(
        srcW: Int,
        srcH: Int,
        kf: KeyframePoint,
        config: ExportConfig,
        proj: CanvasProjection,
        targetW: Int,
        targetH: Int
    ): Matrix {
        val outScaleX = targetW.toFloat() / proj.vpW.coerceAtLeast(1f)
        val outScaleY = targetH.toFloat() / proj.vpH.coerceAtLeast(1f)
        val outVidW = proj.vidDispW * outScaleX
        val outVidH = proj.vidDispH * outScaleY

        val flipX = if (config.flipHorizontal) -1f else 1f
        val flipY = if (config.flipVertical) -1f else 1f
        val s = kf.scale.coerceIn(0.1f, 10f)

        val matrix = Matrix()
        matrix.postTranslate(-srcW / 2f, -srcH / 2f)
        matrix.postScale(
            (outVidW / srcW.coerceAtLeast(1)) * s * flipX,
            (outVidH / srcH.coerceAtLeast(1)) * s * flipY
        )
        if (abs(kf.rotation) > 0.001f) {
            matrix.postRotate(kf.rotation)
        }
        matrix.postTranslate(
            targetW / 2f + kf.posX * outScaleX,
            targetH / 2f + kf.posY * outScaleY
        )
        return matrix
    }

    private fun buildMaskAndroidPath(
        w: Float,
        h: Float,
        shapeType: String,
        sizePct: Float,
        rotationDeg: Float,
        isInverted: Boolean
    ): Path {
        val cx = w / 2f
        val cy = h / 2f
        val scale = (sizePct / 100f).coerceIn(0.1f, 3.5f)
        val basePath = Path()
        when (shapeType.lowercase(Locale.US)) {
            "linear" -> {
                val halfH = (h * 0.5f * scale).coerceAtLeast(4f)
                basePath.addRect(0f, cy - halfH, w, cy + halfH, Path.Direction.CW)
            }
            "mirror" -> {
                val band = (h * 0.25f * scale).coerceAtLeast(4f)
                basePath.addRect(0f, cy - band, w, cy + band, Path.Direction.CW)
            }
            "circle" -> {
                val rx = (w / 2f) * scale
                val ry = (h / 2f) * scale
                basePath.addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW)
            }
            "rectangle" -> {
                val rw = (w * 0.8f * scale).coerceAtLeast(8f)
                val rh = (h * 0.8f * scale).coerceAtLeast(8f)
                basePath.addRoundRect(RectF(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f), 14f, 14f, Path.Direction.CW)
            }
            "star" -> {
                val rOuter = (minOf(w, h) * 0.45f * scale).coerceAtLeast(6f)
                val rInner = rOuter * 0.45f
                val points = 5
                for (i in 0 until points * 2) {
                    val angle = (i * Math.PI / points) - (Math.PI / 2.0)
                    val r = if (i % 2 == 0) rOuter else rInner
                    val x = (cx + r * cos(angle)).toFloat()
                    val y = (cy + r * sin(angle)).toFloat()
                    if (i == 0) basePath.moveTo(x, y) else basePath.lineTo(x, y)
                }
                basePath.close()
            }
            "heart" -> {
                val rw = (w * 0.7f * scale).coerceAtLeast(8f)
                val rh = (h * 0.7f * scale).coerceAtLeast(8f)
                val topY = cy - rh * 0.4f
                basePath.moveTo(cx, topY + rh * 0.3f)
                basePath.cubicTo(cx - rw * 0.5f, topY - rh * 0.2f, cx - rw * 0.5f, topY + rh * 0.45f, cx, topY + rh * 0.85f)
                basePath.cubicTo(cx + rw * 0.5f, topY + rh * 0.45f, cx + rw * 0.5f, topY - rh * 0.2f, cx, topY + rh * 0.3f)
                basePath.close()
            }
            else -> basePath.addRect(0f, 0f, w, h, Path.Direction.CW)
        }
        if (abs(rotationDeg) > 0.01f) {
            val m = Matrix().apply { postRotate(rotationDeg, cx, cy) }
            basePath.transform(m)
        }
        if (isInverted) {
            val fullPath = Path().apply { addRect(0f, 0f, w, h, Path.Direction.CW) }
            fullPath.op(basePath, Path.Op.DIFFERENCE)
            return fullPath
        }
        return basePath
    }

    private fun drawLayerFilterAndEffectOverlays(
        canvas: android.graphics.Canvas,
        layerW: Float,
        layerH: Float,
        filterName: String,
        filterIntensity: Float,
        effectName: String
    ) {
        val fInt = (filterIntensity / 100f).coerceIn(0f, 1f)
        if (!filterName.equals("None", ignoreCase = true) && fInt > 0f) {
            val fn = filterName.lowercase(Locale.US)
            val overlayColor = when {
                fn.contains("vapor") -> Color.argb((0.20f * fInt * 255).roundToInt(), 0xE0, 0x24, 0xF4)
                fn.contains("tokyo") -> Color.argb((0.22f * fInt * 255).roundToInt(), 0x1E, 0x00, 0x41)
                fn.contains("vintage") -> Color.argb((0.25f * fInt * 255).roundToInt(), 0x78, 0x35, 0x0F)
                fn.contains("blue") || fn.contains("ice") -> Color.argb((0.25f * fInt * 255).roundToInt(), 0x02, 0x84, 0xC7)
                fn.contains("emerald") || fn.contains("teal") -> Color.argb((0.25f * fInt * 255).roundToInt(), 0x0D, 0x94, 0x88)
                fn.contains("sunset") -> Color.argb((0.25f * fInt * 255).roundToInt(), 0xEA, 0x58, 0x0C)
                fn.contains("mono") || fn.contains("b&w") || fn.contains("noir") -> Color.argb((0.45f * fInt * 255).roundToInt(), 0x00, 0x00, 0x00)
                fn.contains("gold") -> Color.argb((0.22f * fInt * 255).roundToInt(), 0xD9, 0x77, 0x06)
                else -> Color.TRANSPARENT
            }
            if (overlayColor != Color.TRANSPARENT) {
                canvas.drawRect(0f, 0f, layerW, layerH, Paint().apply { color = overlayColor })
            }
        }
        if (effectName.equals("Cold Blue", ignoreCase = true)) {
            canvas.drawRect(0f, 0f, layerW, layerH, Paint().apply { color = Color.argb(50, 0x06, 0xB6, 0xD4) })
        } else if (effectName.equals("RGB Glitch", ignoreCase = true)) {
            canvas.drawRect(0f, 0f, layerW, layerH, Paint().apply { color = Color.argb(30, 255, 0, 128) })
        }
    }

    /**
     * Draws one media layer (main or overlay) into the canvas using exact layer-local
     * isotropic geometry: Transform-outer -> Crop/True-Circle/Mask-middle -> Inner Flip H/V.
     */
    fun drawLayerBitmapToCanvas(
        canvas: android.graphics.Canvas,
        sourceBitmap: Bitmap,
        outLayerW: Float,
        outLayerH: Float,
        targetW: Int,
        targetH: Int,
        kf: KeyframePoint,
        outScaleX: Float,
        outScaleY: Float,
        flipH: Boolean,
        flipV: Boolean,
        cropLeft: Float,
        cropTop: Float,
        cropRight: Float,
        cropBottom: Float,
        isCircleCrop: Boolean,
        circleCenterX: Float,
        circleCenterY: Float,
        circleSizePct: Float,
        maskShape: String = "None",
        maskSize: Float = 100f,
        maskRotation: Float = 0f,
        isMaskInverted: Boolean = false,
        filterName: String = "None",
        filterIntensity: Float = 80f,
        effectName: String = "None",
        blendMode: String = "Normal"
    ) {
        val s = kf.scale.coerceIn(0.1f, 10f)
        val outerMatrix = Matrix().apply {
            postTranslate(-outLayerW / 2f, -outLayerH / 2f)
            postScale(s, s)
            if (abs(kf.rotation) > 0.001f) {
                postRotate(kf.rotation)
            }
            postTranslate(targetW / 2f + kf.posX * outScaleX, targetH / 2f + kf.posY * outScaleY)
        }

        val xferMode = when (blendMode.lowercase(Locale.US)) {
            "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            "multiply" -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            "overlay" -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            "darken" -> PorterDuffXfermode(PorterDuff.Mode.DARKEN)
            "lighten" -> PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
            else -> null
        }

        val saveLayerCount = if (xferMode != null) {
            val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = xferMode }
            canvas.saveLayer(0f, 0f, targetW.toFloat(), targetH.toFloat(), layerPaint)
        } else {
            canvas.save()
        }

        canvas.concat(outerMatrix)

        // 1. Layer-local crop / true 1:1 circle crop BEFORE inner flip
        if (isCircleCrop) {
            val circle = computeTrueCircleCropRect(
                layerWidthPx = outLayerW,
                layerHeightPx = outLayerH,
                circleCenterX = circleCenterX,
                circleCenterY = circleCenterY,
                circleSizePct = circleSizePct
            )
            val circlePath = Path().apply {
                addCircle(circle.centerX, circle.centerY, circle.radius, Path.Direction.CW)
            }
            canvas.clipPath(circlePath)
        } else if (cropLeft > 0.05f || cropTop > 0.05f || cropRight < 99.95f || cropBottom < 99.95f) {
            val l = (cropLeft.coerceIn(0f, 99f) / 100f) * outLayerW
            val t = (cropTop.coerceIn(0f, 99f) / 100f) * outLayerH
            val r = (cropRight.coerceIn(cropLeft + 1f, 100f) / 100f) * outLayerW
            val b = (cropBottom.coerceIn(cropTop + 1f, 100f) / 100f) * outLayerH
            canvas.clipRect(l, t, r, b)
        }

        // 2. Stencil Mask
        if (!maskShape.equals("None", ignoreCase = true)) {
            val maskPath = buildMaskAndroidPath(outLayerW, outLayerH, maskShape, maskSize, maskRotation, isMaskInverted)
            canvas.clipPath(maskPath)
        }

        // 3. Inner Flip H/V & draw bitmap filling isotropic layer rect [0..outLayerW, 0..outLayerH]
        val innerMatrix = Matrix().apply {
            postScale(
                outLayerW / sourceBitmap.width.coerceAtLeast(1),
                outLayerH / sourceBitmap.height.coerceAtLeast(1)
            )
            if (flipH || flipV) {
                postScale(
                    if (flipH) -1f else 1f,
                    if (flipV) -1f else 1f,
                    outLayerW / 2f,
                    outLayerH / 2f
                )
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (kf.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawBitmap(sourceBitmap, innerMatrix, paint)
        drawLayerFilterAndEffectOverlays(canvas, outLayerW, outLayerH, filterName, filterIntensity, effectName)

        canvas.restoreToCount(saveLayerCount)
    }

    fun renderTransformedFrameBitmap(
        sourceBitmap: Bitmap,
        targetW: Int,
        targetH: Int,
        kf: KeyframePoint,
        config: ExportConfig,
        proj: CanvasProjection
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW.coerceAtLeast(2), targetH.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        drawTransformedFrameToCanvas(canvas, sourceBitmap, targetW, targetH, kf, config, proj)
        return out
    }

    fun drawTransformedFrameToCanvas(
        canvas: android.graphics.Canvas,
        sourceBitmap: Bitmap,
        targetW: Int,
        targetH: Int,
        kf: KeyframePoint,
        config: ExportConfig,
        proj: CanvasProjection
    ) {
        canvas.drawColor(Color.BLACK)
        val outScaleX = targetW.toFloat() / proj.vpW.coerceAtLeast(1f)
        val outScaleY = targetH.toFloat() / proj.vpH.coerceAtLeast(1f)
        val outVidW = proj.vidDispW * outScaleX
        val outVidH = proj.vidDispH * outScaleY

        drawLayerBitmapToCanvas(
            canvas = canvas,
            sourceBitmap = sourceBitmap,
            outLayerW = outVidW,
            outLayerH = outVidH,
            targetW = targetW,
            targetH = targetH,
            kf = kf,
            outScaleX = outScaleX,
            outScaleY = outScaleY,
            flipH = config.flipHorizontal,
            flipV = config.flipVertical,
            cropLeft = config.cropLeft,
            cropTop = config.cropTop,
            cropRight = config.cropRight,
            cropBottom = config.cropBottom,
            isCircleCrop = config.isCircleCrop,
            circleCenterX = config.circleCenterX,
            circleCenterY = config.circleCenterY,
            circleSizePct = config.circleSizePct,
            maskShape = config.maskShape,
            maskSize = config.maskSize,
            maskRotation = config.maskRotation,
            isMaskInverted = config.isMaskInverted,
            filterName = config.appliedFilter,
            filterIntensity = config.filterIntensity,
            effectName = config.selectedEffect,
            blendMode = "Normal"
        )
    }

    private fun drawTextLayerToCanvas(
        canvas: android.graphics.Canvas,
        layer: LayerExportSpec,
        kf: KeyframePoint,
        targetW: Int,
        targetH: Int,
        outScaleX: Float,
        outScaleY: Float
    ) {
        val text = layer.textContent.trim()
        if (text.isEmpty()) return

        val fontSizePx = (10f * outScaleX * 2.8f).coerceIn(18f, 140f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizePx
            typeface = when (layer.textFontStyle) {
                "Monospace" -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                "Serif" -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
                else -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            alpha = (kf.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        }
        val textW = textPaint.measureText(text)
        val fm = textPaint.fontMetrics
        val textH = (fm.descent - fm.ascent)
        val padX = fontSizePx * 0.65f
        val padY = fontSizePx * 0.28f
        val pillW = textW + padX * 2f
        val pillH = textH + padY * 2f

        val anchorCenterX = targetW / 2f + kf.posX * outScaleX
        val bottomMargin = (24f * outScaleY * 2.5f).coerceIn(16f, targetH * 0.2f)
        val anchorCenterY = targetH - bottomMargin - pillH / 2f + kf.posY * outScaleY

        canvas.save()
        canvas.translate(anchorCenterX, anchorCenterY)
        canvas.scale(kf.scale.coerceIn(0.1f, 10f), kf.scale.coerceIn(0.1f, 10f))
        if (abs(kf.rotation) > 0.001f) {
            canvas.rotate(kf.rotation)
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((0.70f * kf.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
        }
        val pillRect = RectF(-pillW / 2f, -pillH / 2f, pillW / 2f, pillH / 2f)
        canvas.drawRoundRect(pillRect, fontSizePx * 0.35f, fontSizePx * 0.35f, bgPaint)

        textPaint.shader = LinearGradient(
            -textW / 2f, 0f, textW / 2f, 0f,
            Color.rgb(0xF4, 0x72, 0xB6),
            Color.rgb(0x60, 0xA5, 0xFA),
            Shader.TileMode.CLAMP
        )
        val baseline = -(fm.ascent + fm.descent) / 2f
        canvas.drawText(text, -textW / 2f, baseline, textPaint)
        canvas.restore()
    }

    data class AlphaVerificationResult(
        val passed: Boolean,
        val totalPixels: Int,
        val transparentPixels: Int,
        val reason: String
    )

    fun buildWebmAlphaFfmpegCommand(
        pngPattern: String,
        audioSourcePath: String?,
        fps: Int,
        outWebmPath: String
    ): String {
        val safeFps = fps.coerceIn(1, 60)
        return if (!audioSourcePath.isNullOrBlank()) {
            "-y -framerate $safeFps -i \"$pngPattern\" -i \"$audioSourcePath\" " +
                "-c:v libvpx-vp9 -pix_fmt yuva420p -auto-alt-ref 0 -crf 24 -b:v 0 " +
                "-c:a libopus -b:a 128k -shortest \"$outWebmPath\""
        } else {
            "-y -framerate $safeFps -i \"$pngPattern\" " +
                "-c:v libvpx-vp9 -pix_fmt yuva420p -auto-alt-ref 0 -crf 24 -b:v 0 " +
                "-an \"$outWebmPath\""
        }
    }

    fun buildWebmAlphaVerifyCommand(
        webmPath: String,
        outPngPath: String,
        seekSecs: Float = 0f
    ): String {
        val seekPart = if (seekSecs > 0.01f) {
            "-ss ${String.format(Locale.US, "%.3f", seekSecs)} "
        } else ""
        return "-y ${seekPart}-c:v libvpx-vp9 -i \"$webmPath\" -vframes 1 -pix_fmt rgba \"$outPngPath\""
    }

    fun verifyDecodedAlphaPng(
        bitmap: Bitmap?,
        requireTransparency: Boolean = true
    ): AlphaVerificationResult {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return AlphaVerificationResult(
                passed = false,
                totalPixels = 0,
                transparentPixels = 0,
                reason = "Decoded verification frame is null or empty."
            )
        }
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        var transparentPixels = 0
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val alpha = (row[x] ushr 24) and 0xFF
                if (alpha < 250) transparentPixels++
            }
        }
        val total = w * h
        if (requireTransparency && transparentPixels == 0) {
            return AlphaVerificationResult(
                passed = false,
                totalPixels = total,
                transparentPixels = 0,
                reason = "Decoded WebM Alpha frame contains 0 transparent pixels (alpha channel missing)."
            )
        }
        return AlphaVerificationResult(
            passed = true,
            totalPixels = total,
            transparentPixels = transparentPixels,
            reason = "Verified $transparentPixels/$total transparent alpha pixels in decoded WebM frame."
        )
    }

    /**
     * Composes a multi-layer frame Bitmap respecting trackOrder Z-order, per-layer transforms,
     * crops, true 1:1 Circle crop, masks, filters, blend modes, and text overlays.
     */
    fun renderMultiLayerFrameBitmap(
        targetW: Int,
        targetH: Int,
        projectTimeSecs: Float,
        layerBitmaps: Map<String, Bitmap>,
        config: ExportConfig,
        proj: CanvasProjection,
        preBakedChromaClipIds: Set<String> = emptySet(),
        preBakedCutoutClipIds: Set<String> = emptySet(),
        appContext: Context? = null,
        transparentCanvas: Boolean = false
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW.coerceAtLeast(2), targetH.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        if (transparentCanvas) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        } else {
            canvas.drawColor(Color.BLACK)
        }

        val outScaleX = targetW.toFloat() / proj.vpW.coerceAtLeast(1f)
        val outScaleY = targetH.toFloat() / proj.vpH.coerceAtLeast(1f)

        val visibleActiveLayers = config.layers.filter { layer ->
            !layer.hidden &&
                !config.hiddenTracks.contains(layer.trackType) &&
                projectTimeSecs >= (layer.startSecs - 0.02f) &&
                projectTimeSecs <= (layer.startSecs + layer.durationSecs + 0.02f)
        }

        val orderedLayersToDraw: List<LayerExportSpec> = if (config.layerOrder.isNotEmpty()) {
            val drawnIds = mutableSetOf<String>()
            val result = mutableListOf<LayerExportSpec>()
            for (token in config.layerOrder.reversed()) {
                when {
                    token.startsWith("clip:") -> {
                        val cid = token.removePrefix("clip:")
                        val match = visibleActiveLayers.find { it.clipId == cid && it.clipId !in drawnIds }
                        if (match != null) {
                            drawnIds.add(match.clipId)
                            result.add(match)
                        }
                    }
                    token.startsWith("legacy:") -> {
                        val tKey = token.removePrefix("legacy:")
                        visibleActiveLayers.filter {
                            it.trackType.equals(tKey, ignoreCase = true) && it.clipId !in drawnIds
                        }.forEach { match ->
                            drawnIds.add(match.clipId)
                            result.add(match)
                        }
                    }
                    else -> {
                        visibleActiveLayers.filter {
                            it.trackType.equals(token, ignoreCase = true) && it.clipId !in drawnIds
                        }.forEach { match ->
                            drawnIds.add(match.clipId)
                            result.add(match)
                        }
                    }
                }
            }
            for (remaining in visibleActiveLayers) {
                if (remaining.clipId !in drawnIds) {
                    result.add(remaining)
                }
            }
            result
        } else {
            val result = mutableListOf<LayerExportSpec>()
            val drawnIds = mutableSetOf<String>()
            for (trackKey in config.trackOrder.reversed()) {
                visibleActiveLayers.filter {
                    it.trackType.equals(trackKey, ignoreCase = true) && it.clipId !in drawnIds
                }.forEach { match ->
                    drawnIds.add(match.clipId)
                    result.add(match)
                }
            }
            for (remaining in visibleActiveLayers) {
                if (remaining.clipId !in drawnIds) {
                    result.add(remaining)
                }
            }
            result
        }

        // Resolve active Adjustment Layers above visual layers in Z-order:
        // Note: orderedLayersToDraw is bottom-to-top (reversed of top-to-bottom UI layerOrder/trackOrder).
        // Therefore, adjustment layers appearing AT OR AFTER index `i` in `orderedLayersToDraw` sit ABOVE visual layer `i`.
        val activeAdjustmentSpecs = orderedLayersToDraw.mapIndexedNotNull { idx, spec ->
            if (spec.trackType.equals("adjustment", ignoreCase = true) && !spec.colorAdjust.isNeutral()) {
                idx to spec.colorAdjust
            } else null
        }

        for ((layerIdx, layer) in orderedLayersToDraw.withIndex()) {
            val trackKey = layer.trackType
            if (trackKey.equals("adjustment", ignoreCase = true)) continue
            if (trackKey.equals("text", ignoreCase = true)) {
                val kf = evaluateLayerTransformAtTime(layer, config, projectTimeSecs)
                drawTextLayerToCanvas(canvas, layer, kf, targetW, targetH, outScaleX, outScaleY)
            } else {
                val rawBmp = layerBitmaps[layer.clipId] ?: continue
                var processedBmp: Bitmap = rawBmp
                val isAlreadyChromaBaked = layer.clipId in preBakedChromaClipIds
                val isAlreadyCutoutBaked = layer.clipId in preBakedCutoutClipIds
                if (layer.aiCutoutEnabled && !isAlreadyCutoutBaked) {
                    val cutoutBmp = CutoutSegmentationHelper.generateSubjectCutoutBitmapSync(
                        inputBitmap = processedBmp,
                        featherRadius = layer.aiCutoutFeather,
                        context = appContext,
                        targetMode = layer.aiCutoutTargetMode,
                        actionMode = layer.aiCutoutActionMode,
                        anchorX = layer.aiCutoutAnchorX,
                        anchorY = layer.aiCutoutAnchorY,
                        objectAdjust = layer.aiCutoutObjectAdjust,
                        customPoints = layer.aiCutoutCustomPoints,
                        cutoutEngine = layer.aiCutoutEngine
                    )
                    if (processedBmp !== rawBmp && !processedBmp.isRecycled) processedBmp.recycle()
                    processedBmp = cutoutBmp
                }
                if (layer.chromaKeyEnabled && !isAlreadyChromaBaked) {
                    val chromaBmp = CutoutSegmentationHelper.applyChromaKeyToBitmapSync(
                        sourceBitmap = processedBmp,
                        keyColorInt = layer.chromaKeyColorArgb,
                        thresholdPercent = layer.chromaKeyThreshold,
                        featherPercent = layer.chromaKeyFeather,
                        spillSuppressionPercent = layer.chromaKeySpill
                    )
                    if (processedBmp !== rawBmp && !processedBmp.isRecycled) processedBmp.recycle()
                    processedBmp = chromaBmp
                }
                val stackedAdjAbove = activeAdjustmentSpecs
                    .filter { (adjIdx, _) -> adjIdx > layerIdx }
                    .map { it.second }
                val effectiveAdjust = ColorAdjustmentEngine.combineAdjustments(layer.colorAdjust, stackedAdjAbove)
                if (!effectiveAdjust.isNeutral()) {
                    val adjustedBmp = ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                        source = processedBmp,
                        params = effectiveAdjust,
                        frameSeed = (projectTimeSecs * 60f).roundToInt()
                    )
                    if (adjustedBmp !== processedBmp && processedBmp !== rawBmp && !processedBmp.isRecycled) {
                        processedBmp.recycle()
                    }
                    processedBmp = adjustedBmp
                }
                    try {
                        val kf = evaluateLayerTransformAtTime(layer, config, projectTimeSecs)
                        val layerAspect = processedBmp.width.toFloat() / processedBmp.height.coerceAtLeast(1).toFloat()
                        val (outW, outH) = if (trackKey.equals("main", ignoreCase = true)) {
                            val projDispAspect = proj.vidDispW / proj.vidDispH.coerceAtLeast(1f)
                            if (config.videoDisplayWidth <= 10f || abs(layerAspect - projDispAspect) > 0.03f) {
                                val vpAspect = proj.vpW / proj.vpH.coerceAtLeast(1f)
                                val (fitW, fitH) = if (layerAspect > vpAspect) {
                                    Pair(proj.vpW, proj.vpW / layerAspect.coerceAtLeast(0.05f))
                                } else {
                                    Pair(proj.vpH * layerAspect, proj.vpH)
                                }
                                Pair(fitW * outScaleX, fitH * outScaleY)
                            } else {
                                Pair(proj.vidDispW * outScaleX, proj.vidDispH * outScaleY)
                            }
                        } else {
                            val (ovVpW, ovVpH) = computeOverlayDisplayBoundsForExport(proj.vpW, proj.vpH, layerAspect)
                            Pair(ovVpW * outScaleX, ovVpH * outScaleY)
                        }
                        drawLayerBitmapToCanvas(
                            canvas = canvas,
                            sourceBitmap = processedBmp,
                            outLayerW = outW,
                            outLayerH = outH,
                            targetW = targetW,
                            targetH = targetH,
                            kf = kf,
                            outScaleX = outScaleX,
                            outScaleY = outScaleY,
                            flipH = layer.flipH,
                            flipV = layer.flipV,
                            cropLeft = layer.cropLeft,
                            cropTop = layer.cropTop,
                            cropRight = layer.cropRight,
                            cropBottom = layer.cropBottom,
                            isCircleCrop = layer.isCircleCrop,
                            circleCenterX = layer.circleCenterX,
                            circleCenterY = layer.circleCenterY,
                            circleSizePct = layer.circleSizePct,
                            maskShape = layer.maskShape,
                            maskSize = layer.maskSize,
                            maskRotation = layer.maskRotation,
                            isMaskInverted = layer.isMaskInverted,
                            filterName = layer.appliedFilter,
                            filterIntensity = layer.filterIntensity,
                            effectName = layer.effectName,
                            blendMode = layer.blendMode
                        )
                    } finally {
                        if (processedBmp !== rawBmp && !processedBmp.isRecycled) {
                            processedBmp.recycle()
                        }
                    }
            }
        }
        return out
    }

    fun requiresMultiLayerCompositor(config: ExportConfig): Boolean {
        val activeAdjustmentLayers = config.layers.filter {
            !it.hidden && it.trackType.equals("adjustment", ignoreCase = true) && !it.colorAdjust.isNeutral()
        }
        if (activeAdjustmentLayers.isNotEmpty()) return true
        val visualLayers = config.layers.filter { !it.hidden && it.trackType in listOf("main", "overlay", "text") }
        if (visualLayers.size > 1) return true
        if (visualLayers.any {
                it.trackType == "overlay" ||
                    it.trackType == "text" ||
                    it.isCircleCrop ||
                    it.cropLeft > 0.05f ||
                    it.cropTop > 0.05f ||
                    it.cropRight < 99.95f ||
                    it.cropBottom < 99.95f ||
                    it.chromaKeyEnabled ||
                    it.aiCutoutEnabled ||
                    !it.colorAdjust.isNeutral() ||
                    !it.maskShape.equals("None", ignoreCase = true) ||
                    !it.appliedFilter.equals("None", ignoreCase = true) ||
                    !it.effectName.equals("None", ignoreCase = true)
            }
        ) return true
        if (config.isCircleCrop ||
            config.cropLeft > 0.05f ||
            config.cropTop > 0.05f ||
            config.cropRight < 99.95f ||
            config.cropBottom < 99.95f
        ) return true
        if (!config.maskShape.equals("None", ignoreCase = true)) return true
        if (!config.appliedFilter.equals("None", ignoreCase = true)) return true
        if (!config.selectedEffect.equals("None", ignoreCase = true)) return true
        return false
    }

    fun estimateBitrateBps(resolution: String, fps: String): Long {
        val baseVideoBitrate = when (resolution.uppercase().trim()) {
            "144P" -> 600_000L
            "240P" -> 1_200_000L
            "360P" -> 2_500_000L
            "420P", "480P" -> 5_000_000L
            "720P" -> 14_000_000L
            "1080P" -> 28_000_000L
            "2K", "1440P" -> 42_000_000L
            "4K", "2160P" -> 65_000_000L
            else -> 28_000_000L
        }
        val targetFps = fps.toFloatOrNull() ?: 30f
        val fpsMultiplier = (targetFps / 30f).coerceIn(0.7f, 2.0f)
        val audioBitrate = 256_000L
        return (baseVideoBitrate * fpsMultiplier).toLong() + audioBitrate
    }

    fun estimateFileSizeBytes(
        resolution: String,
        fps: String,
        durationSecs: Float,
        formatType: String = "Video"
    ): Long {
        val dur = durationSecs.coerceAtLeast(0.1f)
        return when (formatType) {
            "Frame" -> when (resolution.uppercase().trim()) {
                "420P", "480P" -> 180_000L
                "720P" -> 420_000L
                "1080P" -> 780_000L
                "2K", "1440P" -> 1_500_000L
                "4K", "2160P" -> 2_900_000L
                else -> 780_000L
            }
            "GIF" -> {
                val targetFps = fps.toFloatOrNull() ?: 30f
                val gifFps = targetFps.coerceIn(10f, 30f)
                val frameCount = (dur * gifFps).coerceAtLeast(1f)
                val bytesPerFrame = when (resolution.uppercase().trim()) {
                    "420P", "480P" -> 24_000L
                    "720P" -> 55_000L
                    "1080P" -> 110_000L
                    "2K", "1440P" -> 200_000L
                    "4K", "2160P" -> 400_000L
                    else -> 55_000L
                }
                (frameCount * bytesPerFrame).toLong()
            }
            "WebM Alpha" -> {
                val bitrateBps = (estimateBitrateBps(resolution, fps) * 0.78).toLong()
                val totalBits = bitrateBps * dur
                (totalBits / 8.0).toLong()
            }
            else -> {
                val bitrateBps = estimateBitrateBps(resolution, fps)
                val totalBits = bitrateBps * dur
                (totalBits / 8.0).toLong()
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun canReadUri(context: Context, uri: Uri): Boolean {
        if (uri.scheme == "file") {
            val f = uri.path?.let { File(it) }
            return f != null && f.exists() && f.length() > 0L
        }
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun exportWithMedia3(
        context: Context,
        inputUri: Uri,
        config: ExportConfig,
        onProgress: (Float, String) -> Unit
    ): ExportResult = withContext(Dispatchers.Main) {
        val primaryReadable = canReadUri(context, inputUri)
        val hasReadableLayer = primaryReadable || config.layers.any { it.uri != null && canReadUri(context, it.uri) } ||
            config.layers.any { it.trackType == "text" && it.textContent.isNotBlank() }

        if (!hasReadableLayer) {
            return@withContext ExportResult(
                success = false,
                outputFile = null,
                outputUri = null,
                outputResolution = config.resolution,
                outputFps = config.fps,
                fileSizeBytes = 0L,
                errorMessage = "Source media file could not be read or does not exist."
            )
        }

        val hasMainLayer = config.layers.isEmpty() || config.layers.any {
            it.trackType.equals("main", ignoreCase = true) && !it.hidden
        }
        val primaryLayerMediaType = config.layers.firstOrNull {
            it.uri == inputUri || it.trackType.equals("main", ignoreCase = true)
        }?.mediaType
        val isPrimaryPhoto = CutoutSegmentationHelper.isImageMedia(context, inputUri, primaryLayerMediaType)
        val sourceMeta = if (!hasMainLayer) {
            val maxLayerDurSecs = config.layers.filter { !it.hidden }.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f
            val durSecs = maxOf(maxLayerDurSecs, config.trimEndSecs).takeIf { it > 0.1f } ?: 5f
            VideoMetadata(width = 1080, height = 1920, durationMs = (durSecs * 1000f).toLong(), frameRate = 30f, rotation = 0, bitrate = 8_000_000L)
        } else if (isPrimaryPhoto) {
            val photoBmp = decodePhotoBitmap(context, inputUri)
            val pw = photoBmp?.width?.coerceAtLeast(2) ?: 1080
            val ph = photoBmp?.height?.coerceAtLeast(2) ?: 1920
            photoBmp?.recycle()
            val maxLayerDurSecs = config.layers.filter { !it.hidden }.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f
            val primaryLayerDurSecs = config.layers.firstOrNull {
                it.uri == inputUri || it.trackType.equals("main", ignoreCase = true)
            }?.durationSecs ?: 0f
            val durSecs = maxOf(maxLayerDurSecs, primaryLayerDurSecs, config.trimEndSecs).takeIf { it > 0.1f } ?: 5f
            VideoMetadata(width = pw, height = ph, durationMs = (durSecs * 1000f).toLong(), frameRate = 30f, rotation = 0, bitrate = 8_000_000L)
        } else {
            extractVideoMetadata(context, inputUri)
        }
        val (dispW, dispH) = resolveSourceDisplayDimensions(sourceMeta.width, sourceMeta.height, sourceMeta.rotation)
        val canvasAspect = resolveCanvasAspectRatio(config.canvasRatio)
        val (targetWidth, targetHeight) = resolveTargetDimensions(
            resolution = config.resolution,
            sourceWidth = sourceMeta.width,
            sourceHeight = sourceMeta.height,
            rotation = sourceMeta.rotation,
            targetAspectRatio = canvasAspect
        )
        val proj = resolveCanvasAndVideoDisplayBounds(config, dispW, dispH, targetWidth, targetHeight)
        val selectedKeyframes = selectKeyframesForConfig(config)

        val isWebmAlpha = config.formatType.equals("WebM Alpha", ignoreCase = true)
        onProgress(
            5f,
            if (isWebmAlpha) "Preparing Transparent WebM Alpha (VP9 yuva420p) Pipeline..."
            else "Preparing Unified Video Export Pipeline..."
        )

        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val ext = if (isWebmAlpha) "webm" else "mp4"
        val outputFileName = "Glowmation_${config.resolution}_${config.fps}fps_$timeStamp.$ext"

        val moviesDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Glowmation")
        if (!moviesDir.exists()) moviesDir.mkdirs()
        val outputFile = File(moviesDir, outputFileName)

        try {
            val sourceDurSecs = if (sourceMeta.durationMs > 0L) sourceMeta.durationMs / 1000f else 0f
            val hasTrimStart = config.trimStartSecs > 0.05f
            val hasTrimEnd = config.trimEndSecs > config.trimStartSecs &&
                config.trimEndSecs > 0f &&
                (sourceDurSecs <= 0f || config.trimEndSecs < sourceDurSecs - 0.05f)
            val effectiveTrimStart = if (hasTrimStart) config.trimStartSecs else 0f

            if (isWebmAlpha) {
                val webmError = exportWebmAlphaVideo(
                    context = context,
                    primaryInputUri = inputUri,
                    outputFile = outputFile,
                    config = config,
                    sourceMeta = sourceMeta,
                    proj = proj,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    effectiveTrimStartSecs = effectiveTrimStart,
                    onProgress = onProgress
                )
                if (webmError != null || !outputFile.exists() || outputFile.length() == 0L) {
                    if (outputFile.exists()) outputFile.delete()
                    return@withContext ExportResult(
                        success = false,
                        outputFile = null,
                        outputUri = null,
                        outputResolution = config.resolution,
                        outputFps = config.fps,
                        fileSizeBytes = 0L,
                        errorMessage = webmError ?: "WebM Alpha export failed."
                    )
                }
                onProgress(96f, "Registering WebM Alpha video in Android MediaStore...")
                val publicUri = saveToPublicGallery(
                    context = context,
                    videoFile = outputFile,
                    displayName = outputFileName,
                    resolution = config.resolution,
                    fps = config.fps,
                    mimeType = "video/webm"
                )
                onProgress(100f, "WebM Alpha Export Complete!")
                return@withContext ExportResult(
                    success = true,
                    outputFile = outputFile,
                    outputUri = publicUri ?: Uri.fromFile(outputFile),
                    outputResolution = config.resolution,
                    outputFps = "${config.fps} FPS (WebM Alpha)",
                    fileSizeBytes = outputFile.length()
                )
            }

            val useUnifiedCompositor = requiresMultiLayerCompositor(config)

            if (!useUnifiedCompositor) {
                val mediaItemBuilder = MediaItem.Builder().setUri(inputUri)
                if (hasTrimStart || hasTrimEnd) {
                    val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs((effectiveTrimStart * 1000f).toLong().coerceAtLeast(0L))
                    if (hasTrimEnd) {
                        clipBuilder.setEndPositionMs((config.trimEndSecs * 1000f).toLong())
                    }
                    mediaItemBuilder.setClippingConfiguration(clipBuilder.build())
                }
                val mediaItem = mediaItemBuilder.build()

                val videoEffects = mutableListOf<androidx.media3.common.Effect>()
                val hasStaticTransform = config.rotationDegrees != 0f ||
                    abs(config.scale - 1.0f) > 0.001f ||
                    config.flipHorizontal ||
                    config.flipVertical ||
                    abs(config.defaultPosX) > 0.01f ||
                    abs(config.defaultPosY) > 0.01f ||
                    config.hasNullLayer

                if (selectedKeyframes.isNotEmpty() || hasStaticTransform) {
                    val animatedTransformEffect = object : MatrixTransformation {
                        override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(targetWidth, targetHeight)
                        override fun getMatrix(presentationTimeUs: Long): Matrix {
                            val timeSecs = computeFrameTimeSecs(presentationTimeUs, effectiveTrimStart, config)
                            val kf = evaluateTransformAtTime(config, selectedKeyframes, timeSecs)
                            return buildNdcTransformMatrix(kf, config, proj, targetWidth, targetHeight)
                        }
                    }
                    videoEffects.add(animatedTransformEffect)
                } else {
                    videoEffects.add(Presentation.createForWidthAndHeight(targetWidth, targetHeight, Presentation.LAYOUT_SCALE_TO_FIT))
                }

                val hasCrop = config.cropLeft > 0.5f || config.cropTop > 0.5f || config.cropRight < 99.5f || config.cropBottom < 99.5f
                if (hasCrop) {
                    val ndcLeft = (-1f + (config.cropLeft / 100f) * 2f).coerceIn(-1f, 0.98f)
                    val ndcRight = (-1f + (config.cropRight / 100f) * 2f).coerceIn(ndcLeft + 0.02f, 1f)
                    val ndcTop = (1f - (config.cropTop / 100f) * 2f).coerceIn(-0.98f, 1f)
                    val ndcBottom = (1f - (config.cropBottom / 100f) * 2f).coerceIn(-1f, ndcTop - 0.02f)
                    videoEffects.add(Crop(ndcLeft, ndcRight, ndcBottom, ndcTop))
                    videoEffects.add(Presentation.createForWidthAndHeight(targetWidth, targetHeight, Presentation.LAYOUT_SCALE_TO_FIT))
                }

                val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                    .setEffects(Effects(emptyList(), videoEffects))
                    .setRemoveAudio(false)
                    .build()

                var media3Success = runMedia3TransformerAttempt(
                    context = context,
                    editedMediaItem = editedMediaItem,
                    outputFile = outputFile,
                    config = config,
                    explicitBitrate = estimateBitrateBps(config.resolution, config.fps).coerceAtMost(32_000_000L).toInt(),
                    onProgress = onProgress
                )

                if (!media3Success) {
                    if (outputFile.exists()) outputFile.delete()
                    onProgress(20f, "Retrying Media3 Transformer with adaptive codec profile...")
                    media3Success = runMedia3TransformerAttempt(
                        context = context,
                        editedMediaItem = editedMediaItem,
                        outputFile = outputFile,
                        config = config,
                        explicitBitrate = null,
                        onProgress = onProgress
                    )
                }

                if (media3Success && outputFile.exists() && outputFile.length() > 0L) {
                    onProgress(95f, "Registering video in Android MediaStore...")
                    val publicUri = saveToPublicGallery(context, outputFile, outputFileName, config.resolution, config.fps)
                    onProgress(100f, "Export Complete!")
                    return@withContext ExportResult(
                        success = true,
                        outputFile = outputFile,
                        outputUri = publicUri ?: Uri.fromFile(outputFile),
                        outputResolution = config.resolution,
                        outputFps = "${config.fps} FPS",
                        fileSizeBytes = outputFile.length()
                    )
                }
                if (outputFile.exists()) outputFile.delete()
            }

            // Unified Multi-Layer Compositor (handles PIP overlays, text, true 1:1 circle crop, layer-local 4-edge crop, masks, filters, and Tier-3 fallback)
            val compositorOk = exportWithMultiLayerCompositor(
                context = context,
                primaryInputUri = inputUri,
                outputFile = outputFile,
                config = config,
                sourceMeta = sourceMeta,
                proj = proj,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                effectiveTrimStartSecs = effectiveTrimStart,
                onProgress = onProgress
            )
            if (!compositorOk || !outputFile.exists() || outputFile.length() == 0L) {
                return@withContext ExportResult(
                    success = false,
                    outputFile = null,
                    outputUri = null,
                    outputResolution = config.resolution,
                    outputFps = config.fps,
                    fileSizeBytes = 0L,
                    errorMessage = "Video compositor could not encode output frames on this device."
                )
            }

            onProgress(95f, "Registering video in Android MediaStore...")
            val publicUri = saveToPublicGallery(context, outputFile, outputFileName, config.resolution, config.fps)
            onProgress(100f, "Export Complete!")

            ExportResult(
                success = true,
                outputFile = outputFile,
                outputUri = publicUri ?: Uri.fromFile(outputFile),
                outputResolution = config.resolution,
                outputFps = "${config.fps} FPS",
                fileSizeBytes = outputFile.length()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Export exception: ${e.message}", e)
            ExportResult(
                success = false,
                outputFile = null,
                outputUri = null,
                outputResolution = config.resolution,
                outputFps = config.fps,
                fileSizeBytes = 0L,
                errorMessage = e.message ?: "Failed to export video"
            )
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runMedia3TransformerAttempt(
        context: Context,
        editedMediaItem: EditedMediaItem,
        outputFile: File,
        config: ExportConfig,
        explicitBitrate: Int?,
        onProgress: (Float, String) -> Unit
    ): Boolean {
        var isComplete = false
        var isSuccess = false

        val transformerListener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: androidx.media3.transformer.ExportResult) {
                isComplete = true
                isSuccess = true
            }

            override fun onError(
                composition: Composition,
                exportResult: androidx.media3.transformer.ExportResult,
                exportException: ExportException
            ) {
                Log.w(TAG, "Media3 Transformer attempt error: ${exportException.message}", exportException)
                isComplete = true
                isSuccess = false
            }
        }

        val encoderFactoryBuilder = DefaultEncoderFactory.Builder(context).setEnableFallback(true)
        if (explicitBitrate != null && explicitBitrate > 0) {
            encoderFactoryBuilder.setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(explicitBitrate).build()
            )
        }

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactoryBuilder.build())
            .addListener(transformerListener)
            .build()

        return try {
            onProgress(15f, "Encoding video frames (${config.fps} FPS target)...")
            transformer.start(editedMediaItem, outputFile.absolutePath)

            val progressHolder = ProgressHolder()
            var pollCount = 0
            while (!isComplete && pollCount < 1500) {
                delay(120)
                pollCount++
                val progressState = transformer.getProgress(progressHolder)
                if (progressState == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val p = (15f + (progressHolder.progress * 0.75f)).coerceIn(15f, 92f)
                    onProgress(p, "Encoding with Media3 Transformer (${p.toInt()}%)...")
                }
            }
            if (!isComplete) {
                transformer.cancel()
                false
            } else {
                isSuccess && outputFile.exists() && outputFile.length() > 0L
            }
        } catch (e: Exception) {
            Log.w(TAG, "Transformer start exception: ${e.message}", e)
            try { transformer.cancel() } catch (_: Exception) {}
            false
        }
    }

    private fun openRetrieverForUri(context: Context, uri: Uri): MediaMetadataRetriever? {
        val r = MediaMetadataRetriever()
        return try {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    r.setDataSource(pfd.fileDescriptor)
                } ?: r.setDataSource(context, uri)
            } catch (_: Exception) {
                r.setDataSource(context, uri)
            }
            r
        } catch (_: Exception) {
            try { r.release() } catch (_: Exception) {}
            null
        }
    }

    internal fun decodePhotoBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: uri.path?.let { BitmapFactory.decodeFile(it) }
            if (raw != null) CutoutSegmentationHelper.applyExifOrientationToBitmap(context, uri, raw) else null
        } catch (_: Exception) {
            null
        }
    }

    private class EncoderSurfaceRenderer private constructor(
        private val width: Int,
        private val height: Int,
        private val eglDisplay: EGLDisplay,
        private val eglContext: EGLContext,
        private val eglSurface: EGLSurface,
        private val program: Int,
        private val textureId: Int,
        private val vertexBuffer: FloatBuffer
    ) {
        private val aPosHandle = GLES20.glGetAttribLocation(program, "aPosition")
        private val aTexHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        private val uTexHandle = GLES20.glGetUniformLocation(program, "uTexture")

        fun drawBitmapFrame(bitmap: Bitmap, ptsUs: Long) {
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glUniform1i(uTexHandle, 0)

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aPosHandle)
            GLES20.glVertexAttribPointer(aPosHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            vertexBuffer.position(2)
            GLES20.glEnableVertexAttribArray(aTexHandle)
            GLES20.glVertexAttribPointer(aTexHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPosHandle)
            GLES20.glDisableVertexAttribArray(aTexHandle)

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsUs * 1000L)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        fun release() {
            runCatching {
                if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                    GLES20.glDeleteProgram(program)
                    if (eglSurface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    if (eglContext !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                    EGL14.eglTerminate(eglDisplay)
                }
            }
        }

        companion object {
            private const val EGL_RECORDABLE_ANDROID = 0x3142
            private const val VERTEX_SHADER =
                "attribute vec2 aPosition;\n" +
                "attribute vec2 aTexCoord;\n" +
                "varying vec2 vTexCoord;\n" +
                "void main() {\n" +
                "  gl_Position = vec4(aPosition, 0.0, 1.0);\n" +
                "  vTexCoord = aTexCoord;\n" +
                "}\n"
            private const val FRAGMENT_SHADER =
                "precision mediump float;\n" +
                "varying vec2 vTexCoord;\n" +
                "uniform sampler2D uTexture;\n" +
                "void main() {\n" +
                "  gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
                "}\n"

            fun tryCreate(surface: Surface, width: Int, height: Int): EncoderSurfaceRenderer? {
                if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return null
                var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
                var context: EGLContext = EGL14.EGL_NO_CONTEXT
                var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
                return try {
                    display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                    if (display === EGL14.EGL_NO_DISPLAY) return null
                    val version = IntArray(2)
                    if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

                    val attribList = intArrayOf(
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_ALPHA_SIZE, 8,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL_RECORDABLE_ANDROID, 1,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                        EGL14.EGL_NONE
                    )
                    val configs = arrayOfNulls<EGLConfig>(1)
                    val numConfigs = IntArray(1)
                    if (!EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                        EGL14.eglTerminate(display)
                        return null
                    }
                    val config = configs[0] ?: run {
                        EGL14.eglTerminate(display)
                        return null
                    }
                    val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                    context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
                    if (context === EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglTerminate(display)
                        return null
                    }
                    val surfAttribs = intArrayOf(EGL14.EGL_NONE)
                    eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, surfAttribs, 0)
                    if (eglSurface === EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroyContext(display, context)
                        EGL14.eglTerminate(display)
                        return null
                    }
                    if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
                        EGL14.eglDestroySurface(display, eglSurface)
                        EGL14.eglDestroyContext(display, context)
                        EGL14.eglTerminate(display)
                        return null
                    }

                    val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
                    val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
                    val program = GLES20.glCreateProgram()
                    GLES20.glAttachShader(program, vs)
                    GLES20.glAttachShader(program, fs)
                    GLES20.glLinkProgram(program)
                    GLES20.glDeleteShader(vs)
                    GLES20.glDeleteShader(fs)

                    val textures = IntArray(1)
                    GLES20.glGenTextures(1, textures, 0)
                    val texId = textures[0]
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

                    val coords = floatArrayOf(
                        -1f, -1f, 0f, 1f,
                         1f, -1f, 1f, 1f,
                        -1f,  1f, 0f, 0f,
                         1f,  1f, 1f, 0f
                    )
                    val vBuf = ByteBuffer.allocateDirect(coords.size * 4)
                        .order(ByteOrder.nativeOrder())
                        .asFloatBuffer()
                        .apply { put(coords); position(0) }

                    EncoderSurfaceRenderer(width, height, display, context, eglSurface, program, texId, vBuf)
                } catch (t: Throwable) {
                    Log.w(TAG, "EGL14 encoder surface init failed, falling back to Canvas lock: ${t.message}")
                    runCatching { if (eglSurface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface) }
                    runCatching { if (context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context) }
                    runCatching { if (display !== EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display) }
                    null
                }
            }

            private fun compileShader(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src)
                GLES20.glCompileShader(s)
                return s
            }
        }
    }

    internal suspend fun ensureVideoCutoutsBakedForExport(
        context: Context,
        config: ExportConfig,
        onProgress: (Float, String) -> Unit
    ) {
        val unbakedVideoLayers = config.layers.filter { layer ->
            if (layer.hidden || config.hiddenTracks.contains(layer.trackType)) return@filter false
            if (!layer.aiCutoutEnabled || layer.uri == null) return@filter false
            if (!layer.mediaType.equals("Video", ignoreCase = true)) return@filter false
            val cSig = CutoutFrameBaker.buildCutoutSignature(
                clipId = layer.clipId,
                uriString = layer.uri.toString(),
                sourceOffsetSecs = layer.sourceOffsetSecs,
                durationSecs = layer.durationSecs,
                speedMultiplier = layer.speedMultiplier,
                targetMode = layer.aiCutoutTargetMode,
                actionMode = layer.aiCutoutActionMode,
                anchorX = layer.aiCutoutAnchorX,
                anchorY = layer.aiCutoutAnchorY,
                feather = layer.aiCutoutFeather,
                objectAdjust = layer.aiCutoutObjectAdjust,
                customPoints = layer.aiCutoutCustomPoints,
                engine = layer.aiCutoutEngine
            )
            !CutoutFrameBaker.hasBakedManifest(context, layer.clipId, cSig)
        }
        if (unbakedVideoLayers.isEmpty()) return

        val layerCount = unbakedVideoLayers.size.coerceAtLeast(1)
        unbakedVideoLayers.forEachIndexed { idx, layer ->
            coroutineContext.ensureActive()
            val uri = layer.uri ?: return@forEachIndexed
            val cSig = CutoutFrameBaker.buildCutoutSignature(
                clipId = layer.clipId,
                uriString = uri.toString(),
                sourceOffsetSecs = layer.sourceOffsetSecs,
                durationSecs = layer.durationSecs,
                speedMultiplier = layer.speedMultiplier,
                targetMode = layer.aiCutoutTargetMode,
                actionMode = layer.aiCutoutActionMode,
                anchorX = layer.aiCutoutAnchorX,
                anchorY = layer.aiCutoutAnchorY,
                feather = layer.aiCutoutFeather,
                objectAdjust = layer.aiCutoutObjectAdjust,
                customPoints = layer.aiCutoutCustomPoints,
                engine = layer.aiCutoutEngine
            )
            val callerCtx = coroutineContext
            CutoutFrameBaker.bakeVideoCutoutFrames(
                context = context,
                clipId = layer.clipId,
                uri = uri,
                sourceOffsetSecs = layer.sourceOffsetSecs,
                clipDurationSecs = layer.durationSecs,
                speedMultiplier = layer.speedMultiplier,
                targetMode = layer.aiCutoutTargetMode,
                actionMode = layer.aiCutoutActionMode,
                anchorX = layer.aiCutoutAnchorX,
                anchorY = layer.aiCutoutAnchorY,
                feather = layer.aiCutoutFeather,
                objectAdjust = layer.aiCutoutObjectAdjust,
                customPoints = layer.aiCutoutCustomPoints,
                signature = cSig,
                isSessionValid = { callerCtx.isActive },
                onProgress = { processed, total, pct ->
                    val segSpan = 14f / layerCount
                    val overall = 6f + idx * segSpan + (pct / 100f) * segSpan
                    onProgress(
                        overall.coerceIn(6f, 20f),
                        "Preparing Cutout layer ${idx + 1}/$layerCount ($processed/$total frames)..."
                    )
                },
                engine = layer.aiCutoutEngine
            )
        }
    }

    private suspend fun exportWithMultiLayerCompositor(
        context: Context,
        primaryInputUri: Uri,
        outputFile: File,
        config: ExportConfig,
        sourceMeta: VideoMetadata,
        proj: CanvasProjection,
        targetWidth: Int,
        targetHeight: Int,
        effectiveTrimStartSecs: Float,
        onProgress: (Float, String) -> Unit
    ): Boolean = withContext(Dispatchers.Default) {
        val extractor = MediaExtractor()
        val retrievers = mutableMapOf<String, MediaMetadataRetriever>()
        val seqExtractors = mutableMapOf<String, CutoutFrameBaker.SequentialVideoFrameExtractor>()
        val cachedPhotos = mutableMapOf<String, Bitmap>()
        val lastDecodedVideoFrames = mutableMapOf<String, Pair<Long, Bitmap>>()
        var videoEncoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var eglRenderer: EncoderSurfaceRenderer? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val effectiveConfig = if (config.layers.isNotEmpty()) {
                config
            } else {
                val mainSpec = LayerExportSpec(
                    trackType = "main",
                    clipId = config.targetClipId ?: "main_default",
                    uri = primaryInputUri,
                    mediaType = "Video",
                    startSecs = config.clipStartSecs,
                    durationSecs = if (sourceMeta.durationMs > 0L) sourceMeta.durationMs / 1000f else 10f,
                    sourceOffsetSecs = config.clipSourceOffsetSecs,
                    speedMultiplier = config.speedMultiplier,
                    posX = config.defaultPosX,
                    posY = config.defaultPosY,
                    scale = config.scale,
                    rotation = config.rotationDegrees,
                    flipH = config.flipHorizontal,
                    flipV = config.flipVertical,
                    cropLeft = config.cropLeft,
                    cropTop = config.cropTop,
                    cropRight = config.cropRight,
                    cropBottom = config.cropBottom,
                    isCircleCrop = config.isCircleCrop,
                    circleCenterX = config.circleCenterX,
                    circleCenterY = config.circleCenterY,
                    circleSizePct = config.circleSizePct,
                    maskShape = config.maskShape,
                    maskSize = config.maskSize,
                    maskRotation = config.maskRotation,
                    isMaskInverted = config.isMaskInverted,
                    appliedFilter = config.appliedFilter,
                    filterIntensity = config.filterIntensity,
                    effectName = config.selectedEffect
                )
                config.copy(layers = listOf(mainSpec))
            }

            ensureVideoCutoutsBakedForExport(context, effectiveConfig, onProgress)

            val encWidth = (targetWidth / 2) * 2
            val encHeight = (targetHeight / 2) * 2
            val seqMaxDim = maxOf(encWidth, encHeight).coerceIn(720, 1920)

            // Prepare photo bitmaps, sequential video decoders & fallback retrievers for every visual layer
            for (layer in effectiveConfig.layers) {
                coroutineContext.ensureActive()
                val uri = layer.uri ?: continue
                if (layer.mediaType.equals("Photo", ignoreCase = true)) {
                    decodePhotoBitmap(context, uri)?.let { cachedPhotos[layer.clipId] = it }
                } else if (layer.mediaType.equals("Video", ignoreCase = true)) {
                    val hasBakedCutout = layer.aiCutoutEnabled && CutoutFrameBaker.hasBakedManifest(
                        context,
                        layer.clipId,
                        CutoutFrameBaker.buildCutoutSignature(
                            clipId = layer.clipId,
                            uriString = uri.toString(),
                            sourceOffsetSecs = layer.sourceOffsetSecs,
                            durationSecs = layer.durationSecs,
                            speedMultiplier = layer.speedMultiplier,
                            targetMode = layer.aiCutoutTargetMode,
                            actionMode = layer.aiCutoutActionMode,
                            anchorX = layer.aiCutoutAnchorX,
                            anchorY = layer.aiCutoutAnchorY,
                            feather = layer.aiCutoutFeather,
                            objectAdjust = layer.aiCutoutObjectAdjust,
                            customPoints = layer.aiCutoutCustomPoints,
                            engine = layer.aiCutoutEngine
                        )
                    )
                    if (!hasBakedCutout && layer.speedMultiplier > 0f) {
                        CutoutFrameBaker.SequentialVideoFrameExtractor.tryOpen(
                            context = context,
                            uri = uri,
                            sourceOffsetSecs = layer.sourceOffsetSecs,
                            maxDim = seqMaxDim
                        )?.let { seqExtractors[layer.clipId] = it }
                    }
                    if (!hasBakedCutout && !seqExtractors.containsKey(layer.clipId)) {
                        openRetrieverForUri(context, uri)?.let { retrievers[layer.clipId] = it }
                    }
                }
            }

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            var hasPrimaryExtractor = false
            val shouldExtractPrimaryAudio = effectiveConfig.layers.any {
                !it.hidden && it.uri == primaryInputUri && !it.mediaType.equals("Photo", ignoreCase = true)
            }
            if (shouldExtractPrimaryAudio) {
                try {
                    try {
                        context.contentResolver.openFileDescriptor(primaryInputUri, "r")?.use { pfd ->
                            extractor.setDataSource(pfd.fileDescriptor)
                        } ?: extractor.setDataSource(context, primaryInputUri, null)
                    } catch (_: Exception) {
                        extractor.setDataSource(context, primaryInputUri, null)
                    }
                    hasPrimaryExtractor = true
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                        if (mime.startsWith("audio/") && audioTrackIndex == -1) {
                            audioTrackIndex = i
                            audioFormat = fmt
                        }
                    }
                } catch (_: Exception) {
                    hasPrimaryExtractor = false
                }
            }

            val startUs = (effectiveTrimStartSecs * 1_000_000L).toLong().coerceAtLeast(0L)
            val fallbackDurMs = effectiveConfig.layers.filter { !it.hidden }.maxOfOrNull { ((it.startSecs + it.durationSecs) * 1000f).toLong() } ?: 10_000L
            val sourceEndUs = (sourceMeta.durationMs.takeIf { it > 0L } ?: fallbackDurMs) * 1000L
            val endUs = if (config.trimEndSecs > effectiveTrimStartSecs && config.trimEndSecs > 0f) {
                minOf((config.trimEndSecs * 1_000_000L).toLong(), sourceEndUs)
            } else {
                sourceEndUs
            }.coerceAtLeast(startUs + 500_000L)

            val requestedFps = (config.fps.toFloatOrNull() ?: sourceMeta.frameRate).coerceIn(10f, 60f)
            val frameCountEstimate = ChromaKeyFrameBaker.estimateTotalFrames(
                durationSecs = ((endUs - startUs).coerceAtLeast(1L) / 1_000_000f),
                speedMultiplier = 1f,
                fps = requestedFps
            )
            val framePtsList = ArrayList<Long>(frameCountEstimate)
            val reqFpsD = requestedFps.toDouble()
            for (idx in 0 until frameCountEstimate) {
                val tUs = startUs + kotlin.math.round((idx * 1_000_000.0) / reqFpsD).toLong()
                if (tUs <= endUs + 500L) {
                    framePtsList.add(tUs.coerceAtMost(endUs))
                }
            }

            val bitrate = estimateBitrateBps(config.resolution, config.fps).coerceIn(1_500_000L, 28_000_000L).toInt()
            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encWidth, encHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, requestedFps.roundToInt().coerceIn(10, 60))
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()
            eglRenderer = EncoderSurfaceRenderer.tryCreate(inputSurface, encWidth, encHeight)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerVideoTrack = -1
            var muxerAudioTrack = -1

            val bufferInfo = MediaCodec.BufferInfo()
            val drainEncoder: (Boolean) -> Unit = { endOfStream ->
                if (endOfStream) {
                    runCatching { videoEncoder?.signalEndOfInputStream() }
                }
                var done = false
                var eosSpin = 0
                while (!done) {
                    val outIdx = videoEncoder?.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 2_000L) ?: break
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) {
                                done = true
                            } else if (++eosSpin > 300 || (!muxerStarted && eosSpin > 40)) {
                                Log.w(TAG, "Encoder EOS wait capped (muxerStarted=$muxerStarted, spin=$eosSpin)")
                                done = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                muxerVideoTrack = muxer!!.addTrack(videoEncoder!!.outputFormat)
                                if (hasPrimaryExtractor && audioTrackIndex >= 0 && audioFormat != null) {
                                    try {
                                        muxerAudioTrack = muxer!!.addTrack(audioFormat)
                                    } catch (e: Exception) {
                                        muxerAudioTrack = -1
                                    }
                                }
                                muxer!!.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val encodedData = videoEncoder!!.getOutputBuffer(outIdx)
                            if (encodedData != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer!!.writeSampleData(muxerVideoTrack, encodedData, bufferInfo)
                            }
                            videoEncoder!!.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true
                        }
                    }
                }
            }

            onProgress(20f, "Compositing multi-layer frames (${framePtsList.size} frames)...")
            val totalFrames = framePtsList.size.coerceAtLeast(1)
            for ((idx, srcPtsUs) in framePtsList.withIndex()) {
                coroutineContext.ensureActive()
                val relUs = (srcPtsUs - startUs).coerceAtLeast(0L)
                val projectTimeSecs = computeFrameTimeSecs(relUs, effectiveTrimStartSecs, effectiveConfig)

                val frameLayerBitmaps = mutableMapOf<String, Bitmap>()
                val transientBitmaps = mutableListOf<Bitmap>()
                val preBakedChromaIds = mutableSetOf<String>()
                val preBakedCutoutIds = mutableSetOf<String>()

                for (layer in effectiveConfig.layers) {
                    if (layer.hidden || effectiveConfig.hiddenTracks.contains(layer.trackType)) continue
                    if (projectTimeSecs < layer.startSecs - 0.02f || projectTimeSecs > layer.startSecs + layer.durationSecs + 0.02f) continue
                    val cachedPhoto = cachedPhotos[layer.clipId]
                    if (cachedPhoto != null) {
                        frameLayerBitmaps[layer.clipId] = cachedPhoto
                    } else {
                        val localSourceSecs = (projectTimeSecs - layer.startSecs).coerceAtLeast(0f) * layer.speedMultiplier.coerceIn(0.1f, 8f) + layer.sourceOffsetSecs
                        val nativeFps = ChromaKeyFrameBaker.getCachedNativeFps(layer.uri)

                        val bakedCutoutBmp = if (layer.aiCutoutEnabled && layer.uri != null) {
                            val cSig = CutoutFrameBaker.buildCutoutSignature(
                                clipId = layer.clipId,
                                uriString = layer.uri.toString(),
                                sourceOffsetSecs = layer.sourceOffsetSecs,
                                durationSecs = layer.durationSecs,
                                speedMultiplier = layer.speedMultiplier,
                                targetMode = layer.aiCutoutTargetMode,
                                actionMode = layer.aiCutoutActionMode,
                                anchorX = layer.aiCutoutAnchorX,
                                anchorY = layer.aiCutoutAnchorY,
                                feather = layer.aiCutoutFeather,
                                objectAdjust = layer.aiCutoutObjectAdjust,
                                customPoints = layer.aiCutoutCustomPoints,
                                engine = layer.aiCutoutEngine
                            )
                            if (CutoutFrameBaker.hasBakedManifest(context, layer.clipId, cSig)) {
                                val resolvedFps = CutoutFrameBaker.resolveBakedFps(context, layer.clipId, cSig, nativeFps)
                                CutoutFrameBaker.getBakedFrameForExportSync(
                                    context = context,
                                    clipId = layer.clipId,
                                    signature = cSig,
                                    localSourceTimeSecs = localSourceSecs,
                                    sourceOffsetSecs = layer.sourceOffsetSecs,
                                    fps = resolvedFps
                                )
                            } else null
                        } else null

                        val bakedChromaBmp = if (bakedCutoutBmp == null && layer.chromaKeyEnabled && !layer.aiCutoutEnabled && layer.uri != null) {
                            val sig = ChromaKeyFrameBaker.buildChromaSignature(
                                clipId = layer.clipId,
                                uriString = layer.uri.toString(),
                                sourceOffsetSecs = layer.sourceOffsetSecs,
                                durationSecs = layer.durationSecs,
                                speedMultiplier = layer.speedMultiplier,
                                keyColorArgb = layer.chromaKeyColorArgb,
                                thresholdPercent = layer.chromaKeyThreshold,
                                featherPercent = layer.chromaKeyFeather,
                                spillPercent = layer.chromaKeySpill
                            )
                            if (ChromaKeyFrameBaker.hasBakedManifest(context, layer.clipId, sig)) {
                                ChromaKeyFrameBaker.getBakedFrameForExportSync(
                                    context = context,
                                    clipId = layer.clipId,
                                    signature = sig,
                                    localSourceTimeSecs = localSourceSecs,
                                    sourceOffsetSecs = layer.sourceOffsetSecs,
                                    fps = nativeFps
                                )
                            } else null
                        } else null

                        if (bakedCutoutBmp != null && !bakedCutoutBmp.isRecycled) {
                            frameLayerBitmaps[layer.clipId] = bakedCutoutBmp
                            preBakedCutoutIds.add(layer.clipId)
                        } else if (bakedChromaBmp != null && !bakedChromaBmp.isRecycled) {
                            frameLayerBitmaps[layer.clipId] = bakedChromaBmp
                            preBakedChromaIds.add(layer.clipId)
                        } else {
                            val localUs = (localSourceSecs * 1_000_000f).toLong().coerceAtLeast(0L)
                            val cachedLayer = lastDecodedVideoFrames[layer.clipId]
                            val cachedMatch = cachedLayer?.takeIf { (qUs, b) -> kotlin.math.abs(qUs - localUs) < 4_000L && !b.isRecycled }?.second
                            if (cachedMatch != null) {
                                frameLayerBitmaps[layer.clipId] = cachedMatch
                            } else {
                                val seqExt = seqExtractors[layer.clipId]
                                val seqBmp = seqExt?.decodeFrameAt(localUs)
                                val decodedBmp = seqBmp ?: run {
                                    val r = retrievers[layer.clipId] ?: layer.uri?.let { u ->
                                        openRetrieverForUri(context, u)?.also { retrievers[layer.clipId] = it }
                                    }
                                    if (r != null) {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                            r.getScaledFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST, encWidth, encHeight)
                                                ?: r.getScaledFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, encWidth, encHeight)
                                        } else {
                                            r.getFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                                ?: r.getFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                        }
                                    } else null
                                }
                                if (decodedBmp != null && !decodedBmp.isRecycled) {
                                    lastDecodedVideoFrames.put(layer.clipId, localUs to decodedBmp)?.second?.let { stale ->
                                        if (stale !== decodedBmp && !stale.isRecycled) transientBitmaps.add(stale)
                                    }
                                    frameLayerBitmaps[layer.clipId] = decodedBmp
                                }
                            }
                        }
                    }
                }

                if (frameLayerBitmaps.isNotEmpty() || effectiveConfig.layers.any { it.trackType == "text" }) {
                    val compositeBmp = renderMultiLayerFrameBitmap(
                        targetW = encWidth,
                        targetH = encHeight,
                        projectTimeSecs = projectTimeSecs,
                        layerBitmaps = frameLayerBitmaps,
                        config = effectiveConfig,
                        proj = proj,
                        preBakedChromaClipIds = preBakedChromaIds,
                        preBakedCutoutClipIds = preBakedCutoutIds,
                        appContext = context
                    )
                    try {
                        val gl = eglRenderer
                        if (gl != null) {
                            gl.drawBitmapFrame(compositeBmp, relUs)
                        } else {
                            val canvas = inputSurface.lockCanvas(null)
                            try {
                                canvas.drawBitmap(compositeBmp, 0f, 0f, null)
                            } finally {
                                inputSurface.unlockCanvasAndPost(canvas)
                            }
                        }
                    } finally {
                        if (!compositeBmp.isRecycled) compositeBmp.recycle()
                        transientBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                    }
                    drainEncoder(false)
                } else {
                    transientBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                }

                val pct = 20f + ((idx + 1).toFloat() / totalFrames.toFloat()) * 65f
                onProgress(pct, "Compositing frame ${idx + 1}/$totalFrames...")
            }

            onProgress(86f, "Finalizing video encoder stream...")
            drainEncoder(true)

            if (hasPrimaryExtractor && muxerStarted && audioTrackIndex >= 0 && muxerAudioTrack >= 0) {
                extractor.selectTrack(audioTrackIndex)
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                var lastAudioPtsUs = -1L
                while (coroutineContext.isActive) {
                    val sampleSize = extractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) break
                    val pts = extractor.sampleTime
                    if (pts > endUs) break
                    if (pts >= startUs) {
                        val rawAudioPts = (pts - startUs).coerceAtLeast(0L)
                        val monoAudioPts = if (lastAudioPtsUs >= 0L && rawAudioPts <= lastAudioPtsUs) {
                            lastAudioPtsUs + 1L
                        } else {
                            rawAudioPts
                        }
                        lastAudioPtsUs = monoAudioPts
                        audioInfo.offset = 0
                        audioInfo.size = sampleSize
                        audioInfo.presentationTimeUs = monoAudioPts
                        val sampleFlags = extractor.sampleFlags
                        var codecFlags = 0
                        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                        audioInfo.flags = codecFlags
                        muxer?.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                    }
                    if (!extractor.advance()) break
                }
            }

            outputFile.exists() && outputFile.length() > 0L
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Multi-layer compositor export failed: ${e.message}", e)
            false
        } finally {
            cachedPhotos.values.forEach { if (!it.isRecycled) it.recycle() }
            lastDecodedVideoFrames.values.forEach { (_, bmp) -> if (!bmp.isRecycled) bmp.recycle() }
            seqExtractors.values.forEach { runCatching { it.close() } }
            retrievers.values.forEach { try { it.release() } catch (_: Exception) {} }
            try { videoEncoder?.stop() } catch (_: Exception) {}
            try { videoEncoder?.release() } catch (_: Exception) {}
            try { eglRenderer?.release() } catch (_: Exception) {}
            try { inputSurface?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private suspend fun exportWebmAlphaVideo(
        context: Context,
        primaryInputUri: Uri,
        outputFile: File,
        config: ExportConfig,
        sourceMeta: VideoMetadata,
        proj: CanvasProjection,
        targetWidth: Int,
        targetHeight: Int,
        effectiveTrimStartSecs: Float,
        onProgress: (Float, String) -> Unit
    ): String? = withContext(Dispatchers.Default) {
        val retrievers = mutableMapOf<String, MediaMetadataRetriever>()
        val seqExtractors = mutableMapOf<String, CutoutFrameBaker.SequentialVideoFrameExtractor>()
        val cachedPhotos = mutableMapOf<String, Bitmap>()
        val lastDecodedVideoFrames = mutableMapOf<String, Pair<Long, Bitmap>>()
        val tmpDir = File(context.cacheDir, "webm_alpha_tmp_${System.currentTimeMillis()}").apply { mkdirs() }
        var tempCopiedAudioFile: File? = null
        try {
            val effectiveConfig = if (config.layers.isNotEmpty()) {
                config
            } else {
                val mainSpec = LayerExportSpec(
                    trackType = "main",
                    clipId = config.targetClipId ?: "main_default",
                    uri = primaryInputUri,
                    mediaType = "Video",
                    startSecs = config.clipStartSecs,
                    durationSecs = if (sourceMeta.durationMs > 0L) sourceMeta.durationMs / 1000f else 10f,
                    sourceOffsetSecs = config.clipSourceOffsetSecs,
                    speedMultiplier = config.speedMultiplier,
                    posX = config.defaultPosX,
                    posY = config.defaultPosY,
                    scale = config.scale,
                    rotation = config.rotationDegrees,
                    flipH = config.flipHorizontal,
                    flipV = config.flipVertical,
                    cropLeft = config.cropLeft,
                    cropTop = config.cropTop,
                    cropRight = config.cropRight,
                    cropBottom = config.cropBottom,
                    isCircleCrop = config.isCircleCrop,
                    circleCenterX = config.circleCenterX,
                    circleCenterY = config.circleCenterY,
                    circleSizePct = config.circleSizePct,
                    maskShape = config.maskShape,
                    maskSize = config.maskSize,
                    maskRotation = config.maskRotation,
                    isMaskInverted = config.isMaskInverted,
                    appliedFilter = config.appliedFilter,
                    filterIntensity = config.filterIntensity,
                    effectName = config.selectedEffect
                )
                config.copy(layers = listOf(mainSpec))
            }

            ensureVideoCutoutsBakedForExport(context, effectiveConfig, onProgress)

            val encWidth = (targetWidth / 2) * 2
            val encHeight = (targetHeight / 2) * 2
            val seqMaxDim = maxOf(encWidth, encHeight).coerceIn(720, 1920)

            for (layer in effectiveConfig.layers) {
                coroutineContext.ensureActive()
                val uri = layer.uri ?: continue
                if (layer.mediaType.equals("Photo", ignoreCase = true)) {
                    decodePhotoBitmap(context, uri)?.let { cachedPhotos[layer.clipId] = it }
                } else if (layer.mediaType.equals("Video", ignoreCase = true)) {
                    val hasBakedCutout = layer.aiCutoutEnabled && CutoutFrameBaker.hasBakedManifest(
                        context,
                        layer.clipId,
                        CutoutFrameBaker.buildCutoutSignature(
                            clipId = layer.clipId,
                            uriString = uri.toString(),
                            sourceOffsetSecs = layer.sourceOffsetSecs,
                            durationSecs = layer.durationSecs,
                            speedMultiplier = layer.speedMultiplier,
                            targetMode = layer.aiCutoutTargetMode,
                            actionMode = layer.aiCutoutActionMode,
                            anchorX = layer.aiCutoutAnchorX,
                            anchorY = layer.aiCutoutAnchorY,
                            feather = layer.aiCutoutFeather,
                            objectAdjust = layer.aiCutoutObjectAdjust,
                            customPoints = layer.aiCutoutCustomPoints,
                            engine = layer.aiCutoutEngine
                        )
                    )
                    if (!hasBakedCutout && layer.speedMultiplier > 0f) {
                        CutoutFrameBaker.SequentialVideoFrameExtractor.tryOpen(
                            context = context,
                            uri = uri,
                            sourceOffsetSecs = layer.sourceOffsetSecs,
                            maxDim = seqMaxDim
                        )?.let { seqExtractors[layer.clipId] = it }
                    }
                    if (!hasBakedCutout && !seqExtractors.containsKey(layer.clipId)) {
                        openRetrieverForUri(context, uri)?.let { retrievers[layer.clipId] = it }
                    }
                }
            }

            val startUs = (effectiveTrimStartSecs * 1_000_000L).toLong().coerceAtLeast(0L)
            val fallbackDurMs = effectiveConfig.layers.filter { !it.hidden }
                .maxOfOrNull { ((it.startSecs + it.durationSecs) * 1000f).toLong() } ?: 10_000L
            val sourceEndUs = (sourceMeta.durationMs.takeIf { it > 0L } ?: fallbackDurMs) * 1000L
            val endUs = if (config.trimEndSecs > effectiveTrimStartSecs && config.trimEndSecs > 0f) {
                minOf((config.trimEndSecs * 1_000_000L).toLong(), sourceEndUs)
            } else {
                sourceEndUs
            }.coerceAtLeast(startUs + 500_000L)

            val requestedFps = (config.fps.toFloatOrNull() ?: sourceMeta.frameRate).coerceIn(10f, 60f)
            val frameCountEstimate = ChromaKeyFrameBaker.estimateTotalFrames(
                durationSecs = ((endUs - startUs).coerceAtLeast(1L) / 1_000_000f),
                speedMultiplier = 1f,
                fps = requestedFps
            )
            val framePtsList = ArrayList<Long>(frameCountEstimate)
            val reqFpsD = requestedFps.toDouble()
            for (idx in 0 until frameCountEstimate) {
                val tUs = startUs + kotlin.math.round((idx * 1_000_000.0) / reqFpsD).toLong()
                if (tUs <= endUs + 500L) {
                    framePtsList.add(tUs.coerceAtMost(endUs))
                }
            }

            val totalFrames = framePtsList.size.coerceAtLeast(1)
            var firstAlphaFrameIdx = -1
            var anyAlphaExpectation = effectiveConfig.layers.any {
                !it.hidden && (it.aiCutoutEnabled || it.chromaKeyEnabled || it.isCircleCrop || !it.maskShape.equals("None", ignoreCase = true))
            }

            onProgress(15f, "Rendering $totalFrames RGBA frames with transparent canvas...")
            for ((idx, srcPtsUs) in framePtsList.withIndex()) {
                coroutineContext.ensureActive()
                val relUs = (srcPtsUs - startUs).coerceAtLeast(0L)
                val projectTimeSecs = computeFrameTimeSecs(relUs, effectiveTrimStartSecs, effectiveConfig)
                val frameLayerBitmaps = mutableMapOf<String, Bitmap>()
                val transientBitmaps = mutableListOf<Bitmap>()
                val preBakedChromaIds = mutableSetOf<String>()
                val preBakedCutoutIds = mutableSetOf<String>()

                for (layer in effectiveConfig.layers) {
                    if (layer.hidden || effectiveConfig.hiddenTracks.contains(layer.trackType)) continue
                    if (projectTimeSecs < layer.startSecs - 0.02f || projectTimeSecs > layer.startSecs + layer.durationSecs + 0.02f) continue
                    val cachedPhoto = cachedPhotos[layer.clipId]
                    if (cachedPhoto != null) {
                        frameLayerBitmaps[layer.clipId] = cachedPhoto
                    } else {
                        val localSourceSecs = (projectTimeSecs - layer.startSecs).coerceAtLeast(0f) * layer.speedMultiplier.coerceIn(0.1f, 8f) + layer.sourceOffsetSecs
                        val nativeFps = ChromaKeyFrameBaker.getCachedNativeFps(layer.uri)

                        val bakedCutoutBmp = if (layer.aiCutoutEnabled && layer.uri != null) {
                            val cSig = CutoutFrameBaker.buildCutoutSignature(
                                clipId = layer.clipId,
                                uriString = layer.uri.toString(),
                                sourceOffsetSecs = layer.sourceOffsetSecs,
                                durationSecs = layer.durationSecs,
                                speedMultiplier = layer.speedMultiplier,
                                targetMode = layer.aiCutoutTargetMode,
                                actionMode = layer.aiCutoutActionMode,
                                anchorX = layer.aiCutoutAnchorX,
                                anchorY = layer.aiCutoutAnchorY,
                                feather = layer.aiCutoutFeather,
                                objectAdjust = layer.aiCutoutObjectAdjust,
                                customPoints = layer.aiCutoutCustomPoints,
                                engine = layer.aiCutoutEngine
                            )
                            if (CutoutFrameBaker.hasBakedManifest(context, layer.clipId, cSig)) {
                                val resolvedFps = CutoutFrameBaker.resolveBakedFps(context, layer.clipId, cSig, nativeFps)
                                CutoutFrameBaker.getBakedFrameForExportSync(
                                    context = context,
                                    clipId = layer.clipId,
                                    signature = cSig,
                                    localSourceTimeSecs = localSourceSecs,
                                    sourceOffsetSecs = layer.sourceOffsetSecs,
                                    fps = resolvedFps
                                )
                            } else null
                        } else null

                        val bakedChromaBmp = if (bakedCutoutBmp == null && layer.chromaKeyEnabled && !layer.aiCutoutEnabled && layer.uri != null) {
                            val sig = ChromaKeyFrameBaker.buildChromaSignature(
                                clipId = layer.clipId,
                                uriString = layer.uri.toString(),
                                sourceOffsetSecs = layer.sourceOffsetSecs,
                                durationSecs = layer.durationSecs,
                                speedMultiplier = layer.speedMultiplier,
                                keyColorArgb = layer.chromaKeyColorArgb,
                                thresholdPercent = layer.chromaKeyThreshold,
                                featherPercent = layer.chromaKeyFeather,
                                spillPercent = layer.chromaKeySpill
                            )
                            if (ChromaKeyFrameBaker.hasBakedManifest(context, layer.clipId, sig)) {
                                ChromaKeyFrameBaker.getBakedFrameForExportSync(
                                    context = context,
                                    clipId = layer.clipId,
                                    signature = sig,
                                    localSourceTimeSecs = localSourceSecs,
                                    sourceOffsetSecs = layer.sourceOffsetSecs,
                                    fps = nativeFps
                                )
                            } else null
                        } else null

                        if (bakedCutoutBmp != null && !bakedCutoutBmp.isRecycled) {
                            frameLayerBitmaps[layer.clipId] = bakedCutoutBmp
                            preBakedCutoutIds.add(layer.clipId)
                        } else if (bakedChromaBmp != null && !bakedChromaBmp.isRecycled) {
                            frameLayerBitmaps[layer.clipId] = bakedChromaBmp
                            preBakedChromaIds.add(layer.clipId)
                        } else {
                            val localUs = (localSourceSecs * 1_000_000f).toLong().coerceAtLeast(0L)
                            val cachedLayer = lastDecodedVideoFrames[layer.clipId]
                            val cachedMatch = cachedLayer?.takeIf { (qUs, b) -> kotlin.math.abs(qUs - localUs) < 4_000L && !b.isRecycled }?.second
                            if (cachedMatch != null) {
                                frameLayerBitmaps[layer.clipId] = cachedMatch
                            } else {
                                val seqExt = seqExtractors[layer.clipId]
                                val seqBmp = seqExt?.decodeFrameAt(localUs)
                                val decodedBmp = seqBmp ?: run {
                                    val r = retrievers[layer.clipId] ?: layer.uri?.let { u ->
                                        openRetrieverForUri(context, u)?.also { retrievers[layer.clipId] = it }
                                    }
                                    if (r != null) {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                            r.getScaledFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST, encWidth, encHeight)
                                                ?: r.getScaledFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, encWidth, encHeight)
                                        } else {
                                            r.getFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                                ?: r.getFrameAtTime(localUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                        }
                                    } else null
                                }
                                if (decodedBmp != null && !decodedBmp.isRecycled) {
                                    lastDecodedVideoFrames.put(layer.clipId, localUs to decodedBmp)?.second?.let { stale ->
                                        if (stale !== decodedBmp && !stale.isRecycled) transientBitmaps.add(stale)
                                    }
                                    frameLayerBitmaps[layer.clipId] = decodedBmp
                                }
                            }
                        }
                    }
                }

                val compositeBmp = renderMultiLayerFrameBitmap(
                    targetW = encWidth,
                    targetH = encHeight,
                    projectTimeSecs = projectTimeSecs,
                    layerBitmaps = frameLayerBitmaps,
                    config = effectiveConfig,
                    proj = proj,
                    preBakedChromaClipIds = preBakedChromaIds,
                    preBakedCutoutClipIds = preBakedCutoutIds,
                    appContext = context,
                    transparentCanvas = true
                )
                try {
                    if (firstAlphaFrameIdx < 0) {
                        val checkAlpha = verifyDecodedAlphaPng(compositeBmp, requireTransparency = true)
                        if (checkAlpha.passed) {
                            firstAlphaFrameIdx = idx
                            anyAlphaExpectation = true
                        }
                    }
                    val frameOut = File(tmpDir, "frame_%06d.png".format(Locale.US, idx))
                    FileOutputStream(frameOut).use { fos ->
                        compositeBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                } finally {
                    if (!compositeBmp.isRecycled) compositeBmp.recycle()
                    transientBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                }
                val pct = 15f + ((idx + 1).toFloat() / totalFrames.toFloat()) * 45f
                onProgress(pct, "Rendering RGBA PNG ${idx + 1}/$totalFrames...")
            }

            // Resolve optional audio track from primary video when present & has audio stream
            val shouldExtractAudio = effectiveConfig.layers.any {
                !it.hidden && it.uri == primaryInputUri && !it.mediaType.equals("Photo", ignoreCase = true)
            }
            val audioInputPath: String? = if (shouldExtractAudio && hasAudioTrack(context, primaryInputUri)) {
                if (primaryInputUri.scheme.equals("file", ignoreCase = true) &&
                    primaryInputUri.path?.let { File(it).exists() } == true
                ) {
                    primaryInputUri.path
                } else {
                    try {
                        val copyFile = File(tmpDir, "src_audio_input.mp4")
                        context.contentResolver.openInputStream(primaryInputUri)?.use { input ->
                            FileOutputStream(copyFile).use { output -> input.copyTo(output) }
                        }
                        if (copyFile.exists() && copyFile.length() > 0L) {
                            tempCopiedAudioFile = copyFile
                            copyFile.absolutePath
                        } else null
                    } catch (_: Exception) {
                        null
                    }
                }
            } else null

            onProgress(65f, "Encoding WebM Alpha (VP9 yuva420p) with FFmpeg...")
            val pngPattern = File(tmpDir, "frame_%06d.png").absolutePath
            val encodeCmd = buildWebmAlphaFfmpegCommand(
                pngPattern = pngPattern,
                audioSourcePath = audioInputPath,
                fps = requestedFps.roundToInt().coerceIn(10, 60),
                outWebmPath = outputFile.absolutePath
            )
            val encodeSession = FFmpegKit.execute(encodeCmd)
            if (!ReturnCode.isSuccess(encodeSession.returnCode) || !outputFile.exists() || outputFile.length() == 0L) {
                val tail = encodeSession.output?.takeLast(300).orEmpty()
                return@withContext "FFmpeg WebM Alpha encode failed (rc=${encodeSession.returnCode}): $tail"
            }

            // Mandatory Post-Encode Decode + Alpha Verification
            onProgress(88f, "Verifying encoded WebM VP9 alpha channel...")
            val verifySeekSecs = if (firstAlphaFrameIdx > 0) firstAlphaFrameIdx.toFloat() / requestedFps.toFloat() else 0f
            val verifyPng = File(tmpDir, "verify_alpha.png")
            val verifyCmd = buildWebmAlphaVerifyCommand(
                webmPath = outputFile.absolutePath,
                outPngPath = verifyPng.absolutePath,
                seekSecs = verifySeekSecs
            )
            val verifySession = FFmpegKit.execute(verifyCmd)
            if (!ReturnCode.isSuccess(verifySession.returnCode) || !verifyPng.exists() || verifyPng.length() == 0L) {
                return@withContext "WebM Alpha decode verification failed (rc=${verifySession.returnCode})."
            }
            val decodedVerifyBmp = BitmapFactory.decodeFile(
                verifyPng.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )
            val verifyRes = try {
                verifyDecodedAlphaPng(decodedVerifyBmp, requireTransparency = anyAlphaExpectation)
            } finally {
                if (decodedVerifyBmp != null && !decodedVerifyBmp.isRecycled) decodedVerifyBmp.recycle()
            }
            if (!verifyRes.passed) {
                return@withContext verifyRes.reason
            }
            Log.i(TAG, verifyRes.reason)
            null
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "WebM Alpha export failed: ${t.message}", t)
            t.message ?: "WebM Alpha export failed"
        } finally {
            cachedPhotos.values.forEach { if (!it.isRecycled) it.recycle() }
            lastDecodedVideoFrames.values.forEach { (_, bmp) -> if (!bmp.isRecycled) bmp.recycle() }
            seqExtractors.values.forEach { runCatching { it.close() } }
            retrievers.values.forEach { try { it.release() } catch (_: Exception) {} }
            try { tempCopiedAudioFile?.delete() } catch (_: Exception) {}
            try { tmpDir.deleteRecursively() } catch (_: Exception) {}
        }
    }

    private fun hasAudioTrack(context: Context, uri: Uri): Boolean {
        val ext = MediaExtractor()
        return try {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    ext.setDataSource(pfd.fileDescriptor)
                } ?: ext.setDataSource(context, uri, null)
            } catch (_: Exception) {
                ext.setDataSource(context, uri, null)
            }
            for (i in 0 until ext.trackCount) {
                val mime = ext.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) return true
            }
            false
        } catch (_: Exception) {
            false
        } finally {
            try { ext.release() } catch (_: Exception) {}
        }
    }

    fun saveToPublicGallery(
        context: Context,
        videoFile: File,
        displayName: String,
        resolution: String,
        fps: String,
        mimeType: String = "video/mp4"
    ): Uri? {
        if (!videoFile.exists() || videoFile.length() == 0L) return null
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                put(MediaStore.Video.Media.TITLE, "Glowmation Edited Video ($resolution @ $fps FPS)")
                put(MediaStore.Video.Media.DESCRIPTION, "Exported with Glowmation Video Editor")
                put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                put(MediaStore.Video.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Glowmation")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }

            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    FileInputStream(videoFile).use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    contentValues.clear()
                    contentValues.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, contentValues, null, null)
                }
                uri
            } else {
                Uri.fromFile(videoFile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saving to MediaStore: ${e.message}", e)
            Uri.fromFile(videoFile)
        }
    }

    suspend fun exportCurrentFrameAsPng(
        context: Context,
        inputUri: Uri,
        timeSecs: Float,
        onProgress: (Float, String) -> Unit
    ): ExportResult = withContext(Dispatchers.IO) {
        onProgress(20f, "Locating frame at ${String.format(Locale.US, "%.2f", timeSecs)}s...")
        val retriever = MediaMetadataRetriever()
        try {
            onProgress(50f, "Extracting pristine bitmap frame...")
            val isImage = CutoutSegmentationHelper.isImageMedia(context, inputUri, null)
            val bitmap: Bitmap? = if (isImage) {
                CutoutSegmentationHelper.getMediaBitmap(context, inputUri, "Photo", timeSecs, 1920)
            } else {
                var opened = false
                if (inputUri.scheme == "file" && !inputUri.path.isNullOrBlank()) {
                    val f = File(inputUri.path!!)
                    if (f.exists() && f.length() > 0L) {
                        retriever.setDataSource(f.absolutePath)
                        opened = true
                    }
                }
                if (!opened) {
                    try {
                        context.contentResolver.openFileDescriptor(inputUri, "r")?.use { pfd ->
                            retriever.setDataSource(pfd.fileDescriptor)
                            opened = true
                        }
                    } catch (_: Exception) { }
                }
                if (!opened) {
                    retriever.setDataSource(context, inputUri)
                }
                val timeUs = (timeSecs.coerceAtLeast(0f) * 1_000_000L).toLong()
                val extracted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, 1920, 1080)
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                extracted ?: CutoutSegmentationHelper.getMediaBitmap(context, inputUri, null, timeSecs, 1920)
            }
            if (bitmap == null) {
                return@withContext ExportResult(
                    success = false,
                    outputFile = null,
                    outputUri = null,
                    outputResolution = "0x0",
                    outputFps = "1 Frame (PNG)",
                    fileSizeBytes = 0L,
                    errorMessage = "Could not decode frame or image from selected file"
                )
            }

            onProgress(80f, "Encoding lossless PNG image...")
            val outputFileName = "Frame_${System.currentTimeMillis()}_${String.format(Locale.US, "%.1fs", timeSecs)}.png"
            val outputFile = File(context.cacheDir, outputFileName)
            FileOutputStream(outputFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            onProgress(95f, "Saving PNG to Pictures/Glowmation...")
            val publicUri = saveImageToPublicGallery(context, outputFile, outputFileName)
            onProgress(100f, "Frame export complete!")

            ExportResult(
                success = true,
                outputFile = outputFile,
                outputUri = publicUri ?: Uri.fromFile(outputFile),
                outputResolution = "${bitmap.width}x${bitmap.height}",
                outputFps = "1 Frame (PNG)",
                fileSizeBytes = outputFile.length()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Frame export error: ${e.message}", e)
            ExportResult(
                success = false,
                outputFile = null,
                outputUri = null,
                outputResolution = "0x0",
                outputFps = "1 Frame (PNG)",
                fileSizeBytes = 0L,
                errorMessage = e.message ?: "Failed to export frame"
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun saveImageToPublicGallery(
        context: Context,
        imageFile: File,
        displayName: String
    ): Uri? {
        if (!imageFile.exists() || imageFile.length() == 0L) return null
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.TITLE, "Glowmation Snapshot Frame")
                put(MediaStore.Images.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                put(MediaStore.Images.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Glowmation")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                    FileInputStream(imageFile).use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    contentValues.clear()
                    contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, contentValues, null, null)
                }
                uri
            } else {
                Uri.fromFile(imageFile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saving image to MediaStore: ${e.message}", e)
            Uri.fromFile(imageFile)
        }
    }
}
