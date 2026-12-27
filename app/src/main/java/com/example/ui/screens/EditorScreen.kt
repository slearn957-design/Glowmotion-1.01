package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lens
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import com.example.ui.theme.*
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.example.R
import com.example.ui.theme.AccentPrimary
import com.example.ui.theme.PurpleDark
import com.example.ui.theme.PurpleLight
import com.example.utils.ProjectPersistenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

fun getFileNameFromUri(context: Context, uri: Uri): String? {
    var result: String? = null
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        result = cursor.getString(nameIndex)
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) {
            result = result?.substring(cut + 1)
        }
    }
    return result
}

fun getMediaDurationSecs(context: Context, uri: Uri): Float? {
    val retriever = android.media.MediaMetadataRetriever()
    return try {
        var opened = false
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = java.io.File(uri.path!!)
            if (f.exists() && f.length() > 0L) {
                retriever.setDataSource(f.absolutePath)
                opened = true
            }
        }
        if (!opened) {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    retriever.setDataSource(pfd.fileDescriptor)
                    opened = true
                }
            } catch (_: Exception) { }
        }
        if (!opened) {
            retriever.setDataSource(context, uri)
        }
        val time = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
        time?.toLongOrNull()?.let { (it / 1000f).coerceAtLeast(0.5f) }
    } catch (_: Exception) {
        null
    } finally {
        try { retriever.release() } catch (_: Exception) {}
    }
}

data class CustomKeyframe(
    val timeSecs: Float,
    val target: String,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scale: Float = 1.0f,
    val rotation: Float = 0f,
    val opacity: Float = 1.0f,
    val volume: Float = 1.0f,
    val clipId: String? = null,
    val isManual: Boolean = false,
    val isLost: Boolean = false,
    val isScaleAnchor: Boolean = false,
    val isRotationAnchor: Boolean = false,
    val isOpacityAnchor: Boolean = false
)

/** Camera pose at [time]: linear blend of "camera" keyframes, else [fallback]. */
fun cameraPoseAt(keyframes: List<CustomKeyframe>, time: Float, fallback: CustomKeyframe): CustomKeyframe {
    val keys = keyframes.filter { it.target == "camera" }.sortedBy { it.timeSecs }
    if (keys.isEmpty()) return fallback
    if (time <= keys.first().timeSecs) return keys.first()
    if (time >= keys.last().timeSecs) return keys.last()
    val i = keys.indexOfLast { it.timeSecs <= time }
    val a = keys[i]
    val b = keys[i + 1]
    val p = (time - a.timeSecs) / (b.timeSecs - a.timeSecs).coerceAtLeast(0.0001f)
    fun mix(x: Float, y: Float) = x + (y - x) * p
    return a.copy(timeSecs = time, posX = mix(a.posX, b.posX), posY = mix(a.posY, b.posY),
        scale = mix(a.scale, b.scale), rotation = mix(a.rotation, b.rotation))
}

data class EditorHistoryState(
    val mainClips: List<TimelineClip> = emptyList(),
    val audioClips: List<TimelineClip> = emptyList(),
    val overlayClips: List<TimelineClip> = emptyList(),
    val textClips: List<TimelineClip> = emptyList(),
    val effectClips: List<TimelineClip> = emptyList(),
    val adjustmentClips: List<TimelineClip> = emptyList(),
    val globalColorAdjust: com.example.utils.ColorAdjustParams = com.example.utils.ColorAdjustParams(),
    val mainMediaName: String? = null,
    val mainMediaUri: Uri? = null,
    val mainMediaType: String = "Video",
    val overlayMediaName: String? = null,
    val overlayMediaUri: Uri? = null,
    val overlayMediaType: String = "Video",
    val hasTextLayer: Boolean = false,
    val textLayerContent: String = "",
    val hasNullLayer: Boolean = false,
    val customKeyframesList: List<CustomKeyframe> = emptyList(),
    val selectedClipId: String? = null,
    val selectedTrackType: String? = null,
    val trackOrder: List<String> = listOf("main", "overlay", "audio", "text"),
    val layerOrder: List<String> = emptyList(),
    val hasCustomPerLayerOrder: Boolean = false,
    val lockedTracks: Set<String> = emptySet(),
    val hiddenTracks: Set<String> = emptySet(),
    val positionX: Float = 0f,
    val positionY: Float = 0f,
    val positionZRotation: Float = 0f,
    val mainMediaScale: Float = 1.0f,
    val mainMediaOpacity: Float = 1.0f,
    val isMainFlippedH: Boolean = false,
    val isMainFlippedV: Boolean = false,
    val overlayPositionX: Float = 0f,
    val overlayPositionY: Float = 0f,
    val overlayScale: Float = 1.2f,
    val overlayRotation: Float = 0.0f,
    val overlayOpacity: Float = 1.0f,
    val isOverlayFlippedH: Boolean = false,
    val isOverlayFlippedV: Boolean = false,
    val anchorPointX: Float = 0.5f,
    val anchorPointY: Float = 0.5f,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 100f,
    val cropBottom: Float = 100f,
    val isCircleCrop: Boolean = false,
    val circleCenterX: Float = 0.5f,
    val circleCenterY: Float = 0.5f,
    val circleSizePct: Float = 80f,
    val activeCropPreset: String = "Free",
    val overlayCropLeft: Float = 0f,
    val overlayCropTop: Float = 0f,
    val overlayCropRight: Float = 100f,
    val overlayCropBottom: Float = 100f,
    val isOverlayCircleCrop: Boolean = false,
    val overlayCircleCenterX: Float = 0.5f,
    val overlayCircleCenterY: Float = 0.5f,
    val overlayCircleSizePct: Float = 80f,
    val overlayCropPreset: String = "Free",
    val speedMultiplier: Float = 1.0f,
    val speedCurveType: String = "Hero Montage",
    val selectedFilterName: String = "None",
    val filterIntensity: Float = 0f,
    val selectedEffectName: String = "None",
    val effectIntensity: Float = 0f,
    val colorBrightnessValue: Float = 50f,
    val colorContrastValue: Float = 50f,
    val colorSaturationValue: Float = 60f,
    val imageSharpnessValue: Float = 0f,
    val chromaKeyEnabled: Boolean = false,
    val chromaKeyColor: String = "Green",
    val chromaCustomColorArgb: Int = 0xFF10B981.toInt(),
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
    val aiCutoutCustomPoints: List<CutoutPromptPoint> = emptyList(),
    val masterVolume: Float = 1.0f,
    val isMasterMuted: Boolean = false,
    val mainTrackVolume: Float = 1.0f,
    val audioTrackVolume: Float = 1.0f,
    val overlayTrackVolume: Float = 1.0f,
    val audioDuckingEnabled: Boolean = false,
    val noiseReductionEnabled: Boolean = false,
    val motionBlurEnabled: Boolean = false,
    val motionBlurAmount: Float = 50f,
    val motionBlurAngle: Float = 0f,
    val currentRatio: String = "9:16",
    val maskShape: String = "None",
    val maskSize: Float = 100f,
    val maskFeather: Float = 0f,
    val maskRotation: Float = 0f,
    val isMaskInverted: Boolean = false,
    val overlayBlendMode: String = "Normal",
    val isShakeEffectEnabled: Boolean = false,
    val shakeIntensity: Float = 50f,
    val shakeSpeed: Float = 50f,
    val shakeType: String = "Handheld Cam",
    val blurEffectAmount: Float = 0f,
    val nullCameraPanX: Float = 0f,
    val nullCameraPanY: Float = 0f,
    val nullCameraZoom: Float = 1.0f,
    val nullCameraRotation: Float = 0f,
    val nullCamera3DTilt: Float = 0f,
    val actionDescription: String = "Action"
)

data class TrueCircleCropRect(
    val centerX: Float,
    val centerY: Float,
    val radius: Float
) {
    val left: Float get() = centerX - radius
    val top: Float get() = centerY - radius
    val right: Float get() = centerX + radius
    val bottom: Float get() = centerY + radius
    val diameter: Float get() = radius * 2f
}

fun computeTrueCircleCropRect(
    layerWidthPx: Float,
    layerHeightPx: Float,
    circleCenterX: Float,
    circleCenterY: Float,
    circleSizePct: Float
): TrueCircleCropRect {
    val w = layerWidthPx.coerceAtLeast(2f)
    val h = layerHeightPx.coerceAtLeast(2f)
    val minDim = minOf(w, h)
    val diameter = minDim * (circleSizePct.coerceIn(10f, 100f) / 100f)
    val radius = (diameter * 0.5f).coerceAtLeast(1f)
    val maxCx = (w - radius).coerceAtLeast(radius)
    val maxCy = (h - radius).coerceAtLeast(radius)
    val cx = (circleCenterX.coerceIn(0f, 1f) * w).coerceIn(radius.coerceAtMost(w * 0.5f), maxCx)
    val cy = (circleCenterY.coerceIn(0f, 1f) * h).coerceIn(radius.coerceAtMost(h * 0.5f), maxCy)
    return TrueCircleCropRect(centerX = cx, centerY = cy, radius = radius)
}

class CropPercentageShape(
    val leftPct: Float,
    val topPct: Float,
    val rightPct: Float,
    val bottomPct: Float,
    val isCircle: Boolean = false,
    val circleCenterX: Float = 0.5f,
    val circleCenterY: Float = 0.5f,
    val circleSizePct: Float = 80f
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        return if (isCircle) {
            val circle = computeTrueCircleCropRect(
                layerWidthPx = size.width,
                layerHeightPx = size.height,
                circleCenterX = circleCenterX,
                circleCenterY = circleCenterY,
                circleSizePct = circleSizePct
            )
            val circleRect = androidx.compose.ui.geometry.Rect(
                circle.left,
                circle.top,
                circle.right,
                circle.bottom
            )
            val path = androidx.compose.ui.graphics.Path().apply {
                addOval(circleRect)
            }
            androidx.compose.ui.graphics.Outline.Generic(path)
        } else {
            val l = size.width * (leftPct.coerceIn(0f, 95f) / 100f)
            val t = size.height * (topPct.coerceIn(0f, 95f) / 100f)
            val r = size.width * (rightPct.coerceIn(leftPct + 1f, 100f) / 100f)
            val b = size.height * (bottomPct.coerceIn(topPct + 1f, 100f) / 100f)
            val rect = androidx.compose.ui.geometry.Rect(l, t, r, b)
            androidx.compose.ui.graphics.Outline.Rectangle(rect)
        }
    }
}

val HumanSilhouetteShape = object : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        val path = androidx.compose.ui.graphics.Path().apply {
            val w = size.width
            val h = size.height
            addOval(androidx.compose.ui.geometry.Rect(w * 0.33f, h * 0.08f, w * 0.67f, h * 0.42f))
            moveTo(w * 0.15f, h * 0.95f)
            quadraticTo(w * 0.15f, h * 0.52f, w * 0.32f, h * 0.48f)
            lineTo(w * 0.68f, h * 0.48f)
            quadraticTo(w * 0.85f, h * 0.52f, w * 0.85f, h * 0.95f)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

@Composable
fun KeyframeIcon(
    isKeyframePresent: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val themeState = LocalAppThemeState.current
    val primaryColor = if (!enabled) {
        Color.Gray.copy(alpha = 0.35f)
    } else if (isKeyframePresent) {
        Color(0xFFEF4444)
    } else {
        themeState.activeGlowColor
    }
    val outlineColor = if (!enabled) {
        Color.DarkGray.copy(alpha = 0.25f)
    } else if (isKeyframePresent) {
        Color(0xFF991B1B)
    } else {
        themeState.activeGlowColor.copy(alpha = 0.7f)
    }
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        val cx = width / 2f
        val cy = height / 2f
        
        val diamondPath = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx, 1f)
            lineTo(width - 1f, cy)
            lineTo(cx, height - 1f)
            lineTo(1f, cy)
            close()
        }
        
        // Fill diamond
        drawPath(path = diamondPath, color = primaryColor)
        
        // Outline stroke for high contrast
        drawPath(
            path = diamondPath,
            color = outlineColor,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
        )
        
        if (isKeyframePresent) {
            // Minus indicator (-) when keyframe is present (tap to remove keyframe)
            drawLine(
                color = Color.White,
                start = Offset(cx - width * 0.22f, cy),
                end = Offset(cx + width * 0.22f, cy),
                strokeWidth = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        } else {
            // Plus indicator (+) in crisp white over purple diamond (tap to add keyframe)
            drawLine(
                color = Color.White,
                start = Offset(cx - width * 0.20f, cy),
                end = Offset(cx + width * 0.20f, cy),
                strokeWidth = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = Color.White,
                start = Offset(cx, cy - height * 0.20f),
                end = Offset(cx, cy + height * 0.20f),
                strokeWidth = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
    }
}

fun getToolIconLocal(name: String): ImageVector {
    return when (name) {
        "Split" -> Icons.Default.ContentCut
        "Trim" -> Icons.Default.ContentCut
        "Overlay" -> Icons.Default.FlipToFront
        "Speed" -> Icons.Default.Speed
        "Effects", "Effect" -> Icons.Default.FlashOn
        "Animation" -> Icons.Default.AutoAwesome
        "Adjustment" -> Icons.Default.Tune
        "Filter", "Filters" -> Icons.Default.ColorLens
        "Fit" -> Icons.Default.AspectRatio
        "Sound", "Add Sound", "Volume" -> Icons.Default.MusicNote
        "Crop" -> Icons.Default.Crop
        "Position", "Transform", "Rotate", "Scale", "Zoom" -> Icons.Default.Transform
        "Chroma Key", "Chroma" -> Icons.Default.Colorize
        "Cutout" -> Icons.Default.Person
        "Motion Blur" -> Icons.Default.BlurOn
        "Motion Track", "Motion Tracking", "Motion Tracker" -> Icons.Default.Star
        "Replace" -> Icons.Default.Refresh
        "Delete" -> Icons.Default.Delete
        "Mask" -> Icons.Default.Lens
        "Layers" -> Icons.Default.Layers
        "Main Video", "Main" -> Icons.Default.Videocam
        "Edit" -> Icons.Default.Edit
        "Enhance Voice" -> Icons.Default.Mic
        "Add Beat" -> Icons.Default.GraphicEq
        "Text" -> Icons.Default.Title
        "Add" -> Icons.Default.Add
        "Ratio", "Canvas", "Canvas/Ratio" -> Icons.Default.AspectRatio
        "Auto CC" -> Icons.Default.ClosedCaption
        else -> Icons.Default.Tune
    }
}

suspend fun PointerInputScope.detectTransformGesturesWithHistory(
    panZoomLock: Boolean = false,
    onGestureStart: () -> Unit = {},
    onGesture: (centroid: Offset, pan: Offset, zoom: Float, rotation: Float) -> Unit,
    onGestureEnd: () -> Unit = {}
) {
    awaitEachGesture {
        var rotation = 0f
        var zoom = 1f
        var pan = Offset.Zero
        var pastTouchSlop = false
        val touchSlop = viewConfiguration.touchSlop
        var lockedToPanZoom = false
        var gestureStarted = false

        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            val canceled = event.changes.any { it.isConsumed }
            if (!canceled) {
                val zoomChange = event.calculateZoom()
                val rotationChange = event.calculateRotation()
                val panChange = event.calculatePan()

                if (!pastTouchSlop) {
                    zoom *= zoomChange
                    rotation += rotationChange
                    pan += panChange

                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                    val zoomMotion = kotlin.math.abs(1 - zoom) * centroidSize
                    val rotationMotion = kotlin.math.abs(rotation * kotlin.math.PI.toFloat() * centroidSize / 180f)
                    val panMotion = pan.getDistance()

                    if (zoomMotion > touchSlop ||
                        rotationMotion > touchSlop ||
                        panMotion > touchSlop
                    ) {
                        pastTouchSlop = true
                        lockedToPanZoom = panZoomLock && rotationMotion < touchSlop
                        if (!gestureStarted) {
                            gestureStarted = true
                            onGestureStart()
                        }
                    }
                }

                if (pastTouchSlop) {
                    if (!gestureStarted) {
                        gestureStarted = true
                        onGestureStart()
                    }
                    val centroid = event.calculateCentroid(useCurrent = false)
                    val effectiveRotation = if (lockedToPanZoom) 0f else rotationChange
                    if (effectiveRotation != 0f ||
                        zoomChange != 1f ||
                        panChange != Offset.Zero
                    ) {
                        onGesture(centroid, panChange, zoomChange, effectiveRotation)
                    }
                    event.changes.forEach {
                        if (it.positionChanged()) {
                            it.consume()
                        }
                    }
                }
            }
        } while (!canceled && event.changes.any { it.pressed })
        if (gestureStarted) {
            onGestureEnd()
        }
    }
}

suspend fun PointerInputScope.detectTimelineMultiDirectionalZoom(
    onZoomChange: (zoomFactor: Float) -> Unit
) {
    awaitPointerEventScope {
        while (true) {
            awaitFirstDown(requireUnconsumed = false)
            var prevDistance = -1f
            var prevDistanceX = -1f
            var prevDistanceY = -1f

            while (true) {
                val event = awaitPointerEvent()
                val pressedPointers = event.changes.filter { it.pressed }

                if (pressedPointers.size >= 2) {
                    val p1 = pressedPointers[0].position
                    val p2 = pressedPointers[1].position

                    val currentDistX = kotlin.math.abs(p1.x - p2.x)
                    val currentDistY = kotlin.math.abs(p1.y - p2.y)
                    val currentDist = (p1 - p2).getDistance()

                    if (prevDistance > 0f) {
                        val zoomEuclidean = if (prevDistance > 5f) currentDist / prevDistance else 1f
                        val zoomX = if (prevDistanceX > 5f) currentDistX / prevDistanceX else 1f
                        val zoomY = if (prevDistanceY > 5f) currentDistY / prevDistanceY else 1f

                        val deltaY = kotlin.math.abs(zoomY - 1f)
                        val deltaX = kotlin.math.abs(zoomX - 1f)
                        val deltaE = kotlin.math.abs(zoomEuclidean - 1f)

                        val activeZoom = when {
                            deltaY > 0.003f && deltaY >= deltaX -> zoomY
                            deltaX > 0.003f -> zoomX
                            deltaE > 0.003f -> zoomEuclidean
                            else -> 1f
                        }

                        if (activeZoom != 1f && !activeZoom.isNaN() && !activeZoom.isInfinite()) {
                            onZoomChange(activeZoom)
                            pressedPointers.forEach { it.consume() }
                        }
                    }

                    prevDistance = currentDist
                    prevDistanceX = currentDistX
                    prevDistanceY = currentDistY
                } else {
                    prevDistance = -1f
                    prevDistanceX = -1f
                    prevDistanceY = -1f
                }

                if (event.changes.none { it.pressed }) {
                    break
                }
            }
        }
    }
}

fun getStarterDemoUri(context: Context): Uri {
    return try {
        val file = File(context.filesDir, "starter_demo.mp4")
        if (!file.exists() || file.length() == 0L) {
            try {
                val rawId = context.resources.getIdentifier("starter_video", "raw", context.packageName)
                if (rawId != 0) {
                    context.resources.openRawResource(rawId).use { input ->
                        file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    context.assets.open("starter_video.mp4").use { input ->
                        file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            } catch (e: Throwable) {
                try {
                    context.assets.open("starter_video.mp4").use { input ->
                        file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                } catch (e2: Throwable) {
                    android.util.Log.w("EditorScreen", "getStarterDemoUri fallback failed: ${e2.message}", e2)
                }
            }
        }
        Uri.fromFile(file)
    } catch (t: Throwable) {
        android.util.Log.e("EditorScreen", "getStarterDemoUri failed: ${t.message}", t)
        Uri.EMPTY
    }
}

@Composable
fun ResolutionSettingsDialog(
    currentRes: String,
    currentFps: String,
    currentBitrate: String,
    onConfirm: (res: String, fps: String, bitrate: String) -> Unit,
    onDismiss: () -> Unit
) {
    var res by remember { mutableStateOf(currentRes) }
    var fps by remember { mutableStateOf(currentFps) }
    var bitrate by remember { mutableStateOf(currentBitrate) }

    val resolutions = listOf("420p", "720p", "1080p", "2K", "4K")
    val fpsOptions = listOf("10", "20", "24", "30", "60")

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Specs Configuration",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                Divider(color = MaterialTheme.colorScheme.outlineVariant)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Output Quality Target",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        resolutions.take(4).forEach { item ->
                            ResolutionChip(
                                label = item,
                                selected = res.lowercase() == item.lowercase(),
                                onClick = { res = item },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Frame Rate Target (FPS)",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fpsOptions.take(4).forEach { item ->
                            ResolutionChip(
                                label = item,
                                selected = fps == item,
                                onClick = { fps = item },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onConfirm(res, fps, bitrate) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save Specs", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun ResolutionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val borderModifier = if (selected) {
        Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
    } else {
        Modifier.background(bg, RoundedCornerShape(8.dp))
    }

    Box(
        modifier = modifier
            .then(borderModifier)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = contentColor
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    initialRatio: String = "9:16",
    projectId: String? = null,
    initialTool: String? = null,
    presetId: String? = null,
    externalState: VideoEditorState? = null,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var editorInitError by remember { mutableStateOf<String?>(null) }

    fun reportEditorInitError(stage: String, throwable: Throwable) {
        if (throwable is kotlin.coroutines.cancellation.CancellationException ||
            throwable.cause is kotlin.coroutines.cancellation.CancellationException
        ) {
            return
        }
        android.util.Log.e("EditorScreen", "$stage failed: ${throwable.message}", throwable)
        val detail = "$stage: ${throwable.javaClass.simpleName}: ${throwable.message ?: "Unknown error"}"
        editorInitError = if (editorInitError.isNullOrBlank()) detail else "${editorInitError}\n$detail"
    }

    var stateInitFailure by remember { mutableStateOf<Throwable?>(null) }
    val stateOrNull: VideoEditorState? = remember(externalState) {
        try {
            externalState ?: VideoEditorState()
        } catch (t: Throwable) {
            android.util.Log.e("EditorScreen", "VideoEditorState setup failed: ${t.message}", t)
            stateInitFailure = t
            null
        }
    }
    if (stateOrNull == null) {
        val errText = buildString {
            appendLine("VideoEditorState setup failed:")
            appendLine(stateInitFailure?.let { "${it.javaClass.name}: ${it.message}" } ?: "Unknown error")
            stateInitFailure?.stackTraceToString()?.let { appendLine(it) }
        }
        AlertDialog(
            onDismissRequest = onNavigateBack,
            modifier = Modifier.testTag("editor_init_error_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.editor_init_error_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            text = errText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = onNavigateBack) {
                    Text(stringResource(R.string.editor_init_error_dismiss))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Glowmotion Editor Error", errText))
                        Toast.makeText(context, context.getString(R.string.crash_dialog_copied), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(stringResource(R.string.editor_init_error_copy))
                }
            }
        )
        return
    }
    val state = stateOrNull
    try {
        state.coroutineScope = coroutineScope
        state.context = context.applicationContext
    } catch (t: Throwable) {
        reportEditorInitError("VideoEditorState context binding", t)
    }

    LaunchedEffect(initialRatio, projectId, initialTool, presetId) {
        if (projectId == null) {
            try {
                state.currentRatio = initialRatio
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                reportEditorInitError("Initial ratio setup", t)
            }
        } else {
            try {
                val res = withContext(Dispatchers.IO) {
                    ProjectPersistenceManager.loadProject(context, projectId, state)
                }
                if (!res.loaded) {
                    reportEditorInitError("Load project", IllegalStateException("Project '$projectId' could not be loaded"))
                } else if (res.missingMediaNames.isNotEmpty()) {
                    state.missingMediaWarning = "Missing source file(s): ${res.missingMediaNames.joinToString(", ")}"
                    state.notify("Loaded with missing media: ${res.missingMediaNames.first()}")
                }
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                reportEditorInitError("Load project", t)
            }
        }
        if (presetId != null) {
            try {
                val preset = withContext(Dispatchers.IO) {
                    ProjectPersistenceManager.listPresets(context).find { it.id == presetId }
                }
                if (preset != null) {
                    preset.params["ratio"]?.takeIf { it.isNotBlank() }?.let { r -> state.currentRatio = r }
                    preset.params["filter"]?.let { f -> state.selectedFilterName = f; state.filterIntensity = 80f }
                    preset.params["effect"]?.let { e -> state.selectedEffectName = e; state.effectIntensity = 70f }
                    preset.params["brightness"]?.toFloatOrNull()?.let { state.colorBrightnessValue = it }
                    preset.params["contrast"]?.toFloatOrNull()?.let { state.colorContrastValue = it }
                    preset.params["saturation"]?.toFloatOrNull()?.let { state.colorSaturationValue = it }
                    preset.params["sharpness"]?.toFloatOrNull()?.let { state.imageSharpnessValue = it }
                    preset.params["adjustJson"]?.takeIf { it.isNotBlank() }?.let { raw ->
                        val parsed = com.example.utils.ColorAdjustmentEngine.fromJson(raw)
                        if (!parsed.isNeutral()) {
                            state.applyColorAdjustParamsToTarget(parsed)
                        }
                    }
                    preset.params["speed"]?.toFloatOrNull()?.let { state.speedMultiplier = it }
                    preset.params["text"]?.takeIf { it.isNotBlank() }?.let { txt ->
                        state.textLayerContent = txt
                        if (state.textClips.isEmpty()) {
                            val tid = UUID.randomUUID().toString()
                            state.textClips = listOf(
                                TimelineClip(
                                    id = tid,
                                    trackType = "text",
                                    name = "Preset Text",
                                    startSecs = 0f,
                                    durationSecs = 4.0f,
                                    textContent = txt
                                )
                            )
                            state.hasTextLayer = true
                        }
                    }
                    state.notify("Applied preset '${preset.name}'")
                }
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                reportEditorInitError("Load preset", t)
            }
        }
        if (!initialTool.isNullOrBlank()) {
            try {
                state.beginToolSession(initialTool)
                state.activeToolSetting = initialTool
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                reportEditorInitError("Initial tool '$initialTool'", t)
            }
        }
        coroutineScope.launch(Dispatchers.IO) {
            com.example.utils.Sam2ModelManager.prewarmBundledModelsInBackground(context)
        }
    }

    LaunchedEffect(
        state.projectId,
        state.projectName,
        state.currentRatio,
        state.mainClips,
        state.overlayClips,
        state.audioClips,
        state.textClips,
        state.effectClips,
        state.adjustmentClips,
        state.globalColorAdjust,
        state.customKeyframesList,
        state.trackOrder,
        state.layerOrder,
        state.hasCustomPerLayerOrder,
        state.hiddenTracks,
        state.lockedTracks,
        state.hasNullLayer,
        state.selectedFilterName,
        state.filterIntensity,
        state.selectedEffectName,
        state.effectIntensity,
        state.colorBrightnessValue,
        state.colorContrastValue,
        state.colorSaturationValue,
        state.imageSharpnessValue,
        state.speedMultiplier,
        state.isShakeEffectEnabled,
        state.shakeIntensity,
        state.shakeSpeed,
        state.blurEffectAmount,
        state.motionBlurEnabled,
        state.positionX,
        state.positionY,
        state.mainMediaScale,
        state.positionZRotation,
        state.mainMediaOpacity,
        state.isMainFlippedH,
        state.isMainFlippedV,
        state.overlayPositionX,
        state.overlayPositionY,
        state.overlayScale,
        state.overlayRotation,
        state.overlayOpacity,
        state.overlayBlendMode,
        state.cropLeft,
        state.cropTop,
        state.cropRight,
        state.cropBottom,
        state.isCircleCrop,
        state.maskShape,
        state.aiCutoutEnabled,
        state.chromaKeyEnabled,
        state.nullCameraPanX,
        state.nullCameraPanY,
        state.nullCameraZoom,
        state.nullCameraRotation,
        state.textLayerContent,
        state.textFontStyle,
        state.masterVolume,
        state.isMasterMuted
    ) {
        if (state.hasAnyMedia || state.hasNullLayer) {
            delay(650L)
            try {
                val targetProjectId = state.projectId
                val jsonPayload = ProjectPersistenceManager.buildProjectJsonString(state)
                if (jsonPayload != null) {
                    withContext(Dispatchers.IO) {
                        ProjectPersistenceManager.writeProjectJsonString(context, targetProjectId, jsonPayload)
                    }
                }
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                reportEditorInitError("Auto-save project", t)
            }
        }
    }

    fun buildSafeExoPlayer(label: String): ExoPlayer? {
        return try {
            ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = false
                setSeekParameters(SeekParameters.EXACT)
            }
        } catch (t: Throwable) {
            reportEditorInitError("$label ExoPlayer init", t)
            null
        }
    }

    // Create ONE ExoPlayer lazily first; create overlay & audio players only when overlay/audio media is added
    val mainExoPlayer = remember(context) { buildSafeExoPlayer("Main") }
    var overlayExoPlayer by remember(context) { mutableStateOf<ExoPlayer?>(null) }
    var audioExoPlayer by remember(context) { mutableStateOf<ExoPlayer?>(null) }
    val secondaryAudioPlayers = remember(context) { androidx.compose.runtime.mutableStateMapOf<String, ExoPlayer>() }

    val hasOverlayMedia = state.overlayClips.isNotEmpty() || state.overlayMediaUri != null
    val hasAudioMedia = state.audioClips.isNotEmpty()

    LaunchedEffect(hasOverlayMedia) {
        if (hasOverlayMedia && overlayExoPlayer == null) {
            overlayExoPlayer = buildSafeExoPlayer("Overlay")
        }
    }

    LaunchedEffect(hasAudioMedia) {
        if (hasAudioMedia && audioExoPlayer == null) {
            audioExoPlayer = buildSafeExoPlayer("Audio")
        }
    }

    LaunchedEffect(state.audioClips) {
        val validAudioIds = state.audioClips.filter { it.mediaIdentity !in state.deletedMediaIdentities }.map { it.id }.toSet()
        val staleIds = secondaryAudioPlayers.keys.filter { it !in validAudioIds }
        staleIds.forEach { staleId ->
            secondaryAudioPlayers.remove(staleId)?.let { p ->
                try {
                    p.playWhenReady = false
                    p.stop()
                    p.release()
                } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(mainExoPlayer) {
        val player = mainExoPlayer
        if (player == null) {
            onDispose {}
        } else {
            val mainListener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        player.playWhenReady = false
                        player.pause()
                        val effectiveDuration = if (state.totalProjectDuration > 0f) state.totalProjectDuration else state.maxProjectDurationSecs
                        if (state.currentTimeSecs >= effectiveDuration - 0.15f) {
                            state.currentTimeSecs = effectiveDuration
                            state.isPlaying = false
                        }
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.w("EditorScreen", "Main ExoPlayer playback error: ${error.message}")
                    reportEditorInitError("Main playback", error)
                }
            }
            player.addListener(mainListener)
            onDispose {
                try {
                    player.removeListener(mainListener)
                    player.release()
                } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(overlayExoPlayer) {
        val player = overlayExoPlayer
        if (player == null) {
            onDispose {}
        } else {
            val overlayListener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        player.playWhenReady = false
                        player.pause()
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.w("EditorScreen", "Overlay ExoPlayer playback error: ${error.message}")
                    reportEditorInitError("Overlay playback", error)
                }
            }
            player.addListener(overlayListener)
            onDispose {
                try {
                    player.removeListener(overlayListener)
                    player.release()
                } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(audioExoPlayer) {
        val player = audioExoPlayer
        if (player == null) {
            onDispose {}
        } else {
            val audioListener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        player.playWhenReady = false
                        player.pause()
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.w("EditorScreen", "Audio ExoPlayer playback error: ${error.message}")
                    reportEditorInitError("Audio playback", error)
                }
            }
            player.addListener(audioListener)
            onDispose {
                try {
                    player.removeListener(audioListener)
                    player.release()
                } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            state.isPlaying = false
            secondaryAudioPlayers.values.forEach { p ->
                try {
                    p.playWhenReady = false
                    p.stop()
                    p.release()
                } catch (_: Throwable) {}
            }
            secondaryAudioPlayers.clear()
            if (!state.isCutoutBaking) {
                try {
                    com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession()
                } catch (_: Throwable) {}
            }
            if (state.hasAnyMedia || state.hasNullLayer) {
                try {
                    val appCtx = context.applicationContext ?: context
                    val targetProjectId = state.projectId
                    val jsonPayload = ProjectPersistenceManager.buildProjectJsonString(state)
                    if (jsonPayload != null) {
                        kotlinx.coroutines.CoroutineScope(
                            kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
                        ).launch {
                            ProjectPersistenceManager.writeProjectJsonString(appCtx, targetProjectId, jsonPayload)
                        }
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    // Immediate stop guard: When timeline stops or is paused, unconditionally stop all players and clear playWhenReady
    LaunchedEffect(state.isPlaying) {
        if (!state.isPlaying) {
            try { mainExoPlayer?.playWhenReady = false; mainExoPlayer?.pause() } catch (_: Throwable) {}
            try { overlayExoPlayer?.playWhenReady = false; overlayExoPlayer?.pause() } catch (_: Throwable) {}
            try { audioExoPlayer?.playWhenReady = false; audioExoPlayer?.pause() } catch (_: Throwable) {}
            secondaryAudioPlayers.values.forEach { p ->
                try { p.playWhenReady = false; p.pause() } catch (_: Throwable) {}
            }
        }
    }

    // Synchronize ExoPlayer with active main video clip strictly from project state
    LaunchedEffect(state.mainMediaUri, state.mainClips, mainExoPlayer) {
        val player = mainExoPlayer ?: return@LaunchedEffect
        val uri = state.getActiveMainClip()?.takeIf { it.mediaType == "Video" }?.uri
            ?: state.mainClips.firstOrNull { it.mediaType == "Video" }?.uri
        if (uri != null) {
            try {
                if (uri.scheme == "file") {
                    val file = java.io.File(uri.path ?: "")
                    if (!file.exists() || file.length() == 0L) {
                        player.playWhenReady = false
                        player.stop()
                        player.clearMediaItems()
                        return@LaunchedEffect
                    }
                }
                val currentUri = player.currentMediaItem?.localConfiguration?.uri
                val needsMediaLoad = currentUri != uri || player.playbackState == Player.STATE_IDLE
                if (needsMediaLoad) {
                    player.playWhenReady = state.isPlaying
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                }
                val activeMainClip = state.getActiveMainClip()
                val clipLocalSec = if (activeMainClip != null) {
                    (state.currentTimeSecs - activeMainClip.startSecs).coerceAtLeast(0f) *
                        activeMainClip.speedMultiplier.coerceIn(0.1f, 8f) + activeMainClip.sourceOffsetSecs
                } else {
                    state.currentTimeSecs
                }
                val targetMs = (clipLocalSec * 1000).toLong()
                if (needsMediaLoad || kotlin.math.abs(player.currentPosition - targetMs) > 25L) {
                    player.seekTo(targetMs)
                }
                if (!state.isPlaying) {
                    player.playWhenReady = false
                    player.pause()
                }
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (e: Throwable) {
                reportEditorInitError("Load main video", e)
            }
        } else {
            try {
                player.playWhenReady = false
                player.stop()
                player.clearMediaItems()
            } catch (_: Throwable) {}
        }
    }

    // Synchronize ExoPlayer with active overlay video clip strictly from project state
    LaunchedEffect(state.overlayMediaUri, state.overlayClips, state.selectedClipId, overlayExoPlayer) {
        val player = overlayExoPlayer ?: return@LaunchedEffect
        val activeOverlayVideoClip = state.overlayClips
            .filter {
                it.mediaType == "Video" &&
                    !it.isHidden &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    state.currentTimeSecs >= it.startSecs - 0.02f &&
                    state.currentTimeSecs <= (it.startSecs + it.durationSecs + 0.02f)
            }
            .let { list -> list.find { it.id == state.selectedClipId } ?: list.firstOrNull() }
            ?: state.overlayClips.firstOrNull { it.mediaType == "Video" && !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities }
        val uri = activeOverlayVideoClip?.uri
        if (uri != null) {
            try {
                if (uri.scheme == "file") {
                    val file = java.io.File(uri.path ?: "")
                    if (!file.exists() || file.length() == 0L) {
                        player.playWhenReady = false
                        player.stop()
                        player.clearMediaItems()
                        return@LaunchedEffect
                    }
                }
                val currentUri = player.currentMediaItem?.localConfiguration?.uri
                val needsMediaLoad = currentUri != uri || player.playbackState == Player.STATE_IDLE
                if (needsMediaLoad) {
                    player.playWhenReady = state.isPlaying
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                }
                val clipLocalSec = (state.currentTimeSecs - activeOverlayVideoClip.startSecs).coerceAtLeast(0f) *
                    activeOverlayVideoClip.speedMultiplier.coerceIn(0.1f, 8f) + activeOverlayVideoClip.sourceOffsetSecs
                val targetMs = (clipLocalSec * 1000).toLong()
                if (needsMediaLoad || kotlin.math.abs(player.currentPosition - targetMs) > 25L) {
                    player.seekTo(targetMs)
                }
                if (!state.isPlaying) {
                    player.playWhenReady = false
                    player.pause()
                }
            } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                throw ce
            } catch (e: Throwable) {
                reportEditorInitError("Load overlay video", e)
            }
        } else {
            try {
                player.playWhenReady = false
                player.stop()
                player.clearMediaItems()
            } catch (_: Throwable) {}
        }
    }

    // Playback loop ticker: smoothly advances timeline and synchronizes with master player clock
    LaunchedEffect(state.isPlaying, state.speedMultiplier, state.hasAnyMedia) {
        if (!state.hasAnyMedia) {
            state.isPlaying = false
            return@LaunchedEffect
        }
        var lastWallTime = System.currentTimeMillis()
        while (state.isPlaying) {
            androidx.compose.runtime.withFrameNanos {
                val now = System.currentTimeMillis()
                val dtSecs = ((now - lastWallTime).coerceIn(1L, 100L) / 1000f) * state.speedMultiplier
                lastWallTime = now

                val effectiveDuration = if (state.totalProjectDuration > 0f) state.totalProjectDuration else state.maxProjectDurationSecs
                val activeMainClip = state.getActiveMainClip()?.takeIf { !it.isHidden }

                if (activeMainClip != null && activeMainClip.mediaType == "Video" && mainExoPlayer?.isPlaying == true) {
                    // Video player is active master clock: frame-accurate vsync sync between Canvas and Timeline
                    val playerRawSec = mainExoPlayer.currentPosition / 1000f
                    val expectedMinSrc = (activeMainClip.sourceOffsetSecs - 0.15f).coerceAtLeast(0f)
                    val playerPosSecs = if (playerRawSec >= expectedMinSrc) {
                        ((playerRawSec - activeMainClip.sourceOffsetSecs).coerceAtLeast(0f) /
                            activeMainClip.speedMultiplier.coerceIn(0.1f, 8f)) + activeMainClip.startSecs
                    } else {
                        state.currentTimeSecs + dtSecs
                    }
                    val clipEndSecs = activeMainClip.startSecs + activeMainClip.durationSecs
                    if (playerPosSecs >= clipEndSecs || playerPosSecs >= effectiveDuration) {
                        val nextTime = clipEndSecs + 0.01f
                        if (nextTime >= effectiveDuration) {
                            state.currentTimeSecs = effectiveDuration
                            state.isPlaying = false
                            mainExoPlayer.playWhenReady = false
                            mainExoPlayer.pause()
                        } else {
                            state.currentTimeSecs = nextTime
                        }
                    } else {
                        state.currentTimeSecs = playerPosSecs
                    }
                } else {
                    // Fallback ticker for photo clips, audio clips, gaps, or while player is preparing
                    val newTime = state.currentTimeSecs + dtSecs
                    if (newTime >= effectiveDuration) {
                        state.currentTimeSecs = effectiveDuration
                        state.isPlaying = false
                        mainExoPlayer?.playWhenReady = false
                        mainExoPlayer?.pause()
                    } else {
                        state.currentTimeSecs = newTime
                    }
                }
            }
        }
    }

    // Volume & Speed Sync: Collects via snapshotFlow so currentTimeSecs ticks never recompose EditorScreen
    LaunchedEffect(mainExoPlayer, overlayExoPlayer, audioExoPlayer) {
        data class ActiveVolumeSyncSnapshot(
            val speed: Float,
            val masterVol: Float,
            val masterMuted: Boolean,
            val mainTrackVol: Float,
            val overlayTrackVol: Float,
            val audioTrackVol: Float,
            val ducking: Boolean,
            val mainVol: Float,
            val mainMuted: Boolean,
            val ovVol: Float,
            val ovMuted: Boolean,
            val audioVol: Float,
            val audioMuted: Boolean,
            val extraClips: List<Triple<String, Float, Boolean>>
        )

        snapshotFlow {
            val curTime = state.currentTimeSecs
            val activeMain = state.getActiveMainClip()?.takeIf { !it.isHidden }
            val activeOvList = state.overlayClips.filter {
                it.mediaType == "Video" &&
                    !it.isHidden &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs - 0.02f &&
                    curTime <= (it.startSecs + it.durationSecs + 0.02f)
            }
            val activeOv = activeOvList.find { it.id == state.selectedClipId } ?: activeOvList.firstOrNull()
            val activeAudList = state.audioClips.filter {
                !it.isHidden &&
                    it.uri != null &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs &&
                    curTime <= (it.startSecs + it.durationSecs)
            }
            val activeAud = activeAudList.firstOrNull()
            val extraAud = if (activeAudList.size > 1) {
                activeAudList.drop(1).map { Triple(it.id, it.volume, it.isMuted) }
            } else {
                emptyList()
            }
            ActiveVolumeSyncSnapshot(
                speed = state.speedMultiplier,
                masterVol = state.masterVolume,
                masterMuted = state.isMasterMuted,
                mainTrackVol = state.mainTrackVolume,
                overlayTrackVol = state.overlayTrackVolume,
                audioTrackVol = state.audioTrackVolume,
                ducking = state.audioDuckingEnabled,
                mainVol = activeMain?.volume ?: 1f,
                mainMuted = activeMain?.isMuted == true,
                ovVol = activeOv?.volume ?: 1f,
                ovMuted = activeOv?.isMuted == true,
                audioVol = activeAud?.volume ?: 1f,
                audioMuted = activeAud?.isMuted == true,
                extraClips = extraAud
            )
        }.distinctUntilChanged().collect { snap ->
            val anyAudioActiveUnmuted = (snap.audioMuted.not() && (state.audioClips.any {
                !it.isHidden && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities && !it.isMuted &&
                    state.currentTimeSecs >= it.startSecs && state.currentTimeSecs <= (it.startSecs + it.durationSecs)
            }))
            val duckFactor = if (snap.ducking && anyAudioActiveUnmuted) 0.35f else 1.0f
            val effectiveMainVolume = if (snap.masterMuted || snap.mainMuted) 0f
            else (snap.mainVol * snap.mainTrackVol * snap.masterVol * duckFactor).coerceIn(0f, 1f)
            try {
                mainExoPlayer?.volume = effectiveMainVolume
                mainExoPlayer?.setPlaybackSpeed(snap.speed)
            } catch (_: Throwable) {}

            val effectiveOverlayVolume = if (snap.masterMuted || snap.ovMuted) 0f
            else (snap.ovVol * snap.overlayTrackVol * snap.masterVol).coerceIn(0f, 1f)
            try {
                overlayExoPlayer?.volume = effectiveOverlayVolume
                overlayExoPlayer?.setPlaybackSpeed(snap.speed)
            } catch (_: Throwable) {}

            val effectiveAudioVolume = if (snap.masterMuted || snap.audioMuted) 0f
            else (snap.audioVol * snap.audioTrackVol * snap.masterVol).coerceIn(0f, 1f)
            try {
                audioExoPlayer?.volume = effectiveAudioVolume
                audioExoPlayer?.setPlaybackSpeed(snap.speed)
            } catch (_: Throwable) {}

            snap.extraClips.forEach { (clipId, clipVol, clipMuted) ->
                val extraPlayer = secondaryAudioPlayers[clipId]
                if (extraPlayer != null) {
                    val vol = if (snap.masterMuted || clipMuted) 0f
                    else (clipVol * snap.audioTrackVol * snap.masterVol).coerceIn(0f, 1f)
                    try {
                        extraPlayer.volume = vol
                        extraPlayer.setPlaybackSpeed(snap.speed)
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    // Playback Transition Handler (tracks play/pause and mid-playback clip entries/exits across gaps without root recomposition)
    LaunchedEffect(mainExoPlayer, overlayExoPlayer, audioExoPlayer) {
        data class PlaybackTransitionKey(
            val isPlaying: Boolean,
            val mainClipId: String?,
            val overlayClipId: String?,
            val audioClipIds: List<String>
        )

        snapshotFlow {
            val curTime = state.currentTimeSecs
            val activeMain = state.getActiveMainClip()?.takeIf { !it.isHidden }
            val activeOvList = state.overlayClips.filter {
                it.mediaType == "Video" &&
                    !it.isHidden &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs - 0.02f &&
                    curTime <= (it.startSecs + it.durationSecs + 0.02f)
            }
            val activeOv = activeOvList.find { it.id == state.selectedClipId } ?: activeOvList.firstOrNull()
            val activeAudList = state.audioClips.filter {
                !it.isHidden &&
                    it.uri != null &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs &&
                    curTime <= (it.startSecs + it.durationSecs)
            }
            PlaybackTransitionKey(
                isPlaying = state.isPlaying,
                mainClipId = activeMain?.id,
                overlayClipId = activeOv?.id,
                audioClipIds = activeAudList.map { it.id }
            )
        }.distinctUntilChanged().collect { key ->
            val curTime = state.currentTimeSecs
            val activeMainClipAtTime = state.getActiveMainClip()?.takeIf { !it.isHidden }
            val activeOverlayVideoClipsAtTime = state.overlayClips.filter {
                it.mediaType == "Video" &&
                    !it.isHidden &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs - 0.02f &&
                    curTime <= (it.startSecs + it.durationSecs + 0.02f)
            }
            val activeOverlayClipAtTime = activeOverlayVideoClipsAtTime.find { it.id == state.selectedClipId }
                ?: activeOverlayVideoClipsAtTime.firstOrNull()
            val activeAudioClipsAtTime = state.audioClips.filter {
                !it.isHidden &&
                    it.uri != null &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs &&
                    curTime <= (it.startSecs + it.durationSecs)
            }
            val activeAudioClipAtTime = activeAudioClipsAtTime.firstOrNull()
            val extraActiveAudioClips = if (activeAudioClipsAtTime.size > 1) activeAudioClipsAtTime.drop(1) else emptyList()

            if (key.isPlaying) {
                val activeMainClip = activeMainClipAtTime
                val mainUri = activeMainClip?.uri
                val hasAnyPlayableMainVideo = state.mainClips.any { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
                if (mainExoPlayer != null && activeMainClip != null && activeMainClip.mediaType == "Video" && mainUri != null && activeMainClip.mediaIdentity !in state.deletedMediaIdentities) {
                    try {
                        val clipLocalSec = (curTime - activeMainClip.startSecs).coerceAtLeast(0f) * activeMainClip.speedMultiplier.coerceIn(0.1f, 8f) + activeMainClip.sourceOffsetSecs
                        val posMs = (clipLocalSec * 1000).toLong()
                        val currentUri = mainExoPlayer.currentMediaItem?.localConfiguration?.uri
                        if (currentUri != mainUri) {
                            mainExoPlayer.setMediaItem(MediaItem.fromUri(mainUri))
                            mainExoPlayer.prepare()
                        }
                        if (kotlin.math.abs(mainExoPlayer.currentPosition - posMs) > 60L || !mainExoPlayer.isPlaying) {
                            mainExoPlayer.seekTo(posMs)
                        }
                        mainExoPlayer.playWhenReady = true
                        mainExoPlayer.play()
                    } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        reportEditorInitError("Main playback start", t)
                    }
                } else {
                    try {
                        mainExoPlayer?.playWhenReady = false
                        if (!hasAnyPlayableMainVideo && (mainExoPlayer?.mediaItemCount ?: 0) > 0) {
                            mainExoPlayer?.stop()
                            mainExoPlayer?.clearMediaItems()
                        } else {
                            mainExoPlayer?.pause()
                        }
                    } catch (_: Throwable) {}
                }

                val activeOverlayClip = activeOverlayClipAtTime
                val overlayUri = activeOverlayClip?.uri
                val hasAnyPlayableOverlayVideo = state.overlayClips.any { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
                val ovPlayer = overlayExoPlayer
                if (ovPlayer != null && activeOverlayClip != null && activeOverlayClip.mediaType == "Video" && overlayUri != null && activeOverlayClip.mediaIdentity !in state.deletedMediaIdentities) {
                    try {
                        val clipLocalSec = (curTime - activeOverlayClip.startSecs).coerceAtLeast(0f) * activeOverlayClip.speedMultiplier.coerceIn(0.1f, 8f) + activeOverlayClip.sourceOffsetSecs
                        val posMs = (clipLocalSec * 1000).toLong()
                        val currentUri = ovPlayer.currentMediaItem?.localConfiguration?.uri
                        if (currentUri != overlayUri) {
                            ovPlayer.setMediaItem(MediaItem.fromUri(overlayUri))
                            ovPlayer.prepare()
                        }
                        if (kotlin.math.abs(ovPlayer.currentPosition - posMs) > 60L || !ovPlayer.isPlaying) {
                            ovPlayer.seekTo(posMs)
                        }
                        ovPlayer.playWhenReady = true
                        ovPlayer.play()
                    } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        reportEditorInitError("Overlay playback start", t)
                    }
                } else {
                    try {
                        ovPlayer?.playWhenReady = false
                        if (!hasAnyPlayableOverlayVideo && (ovPlayer?.mediaItemCount ?: 0) > 0) {
                            ovPlayer?.stop()
                            ovPlayer?.clearMediaItems()
                        } else {
                            ovPlayer?.pause()
                        }
                    } catch (_: Throwable) {}
                }

                val activeAudioClip = activeAudioClipAtTime
                val audioUri = activeAudioClip?.uri
                val hasAnyPlayableAudio = state.audioClips.any { it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
                val audPlayer = audioExoPlayer
                if (audPlayer != null && activeAudioClip != null && audioUri != null && activeAudioClip.mediaIdentity !in state.deletedMediaIdentities) {
                    try {
                        val clipLocalSec = (curTime - activeAudioClip.startSecs).coerceAtLeast(0f) * activeAudioClip.speedMultiplier.coerceIn(0.1f, 8f) + activeAudioClip.sourceOffsetSecs
                        val posMs = (clipLocalSec * 1000).toLong()
                        val currentUri = audPlayer.currentMediaItem?.localConfiguration?.uri
                        if (currentUri != audioUri) {
                            audPlayer.setMediaItem(MediaItem.fromUri(audioUri))
                            audPlayer.prepare()
                        }
                        if (kotlin.math.abs(audPlayer.currentPosition - posMs) > 80L || !audPlayer.isPlaying) {
                            audPlayer.seekTo(posMs)
                        }
                        audPlayer.playWhenReady = true
                        audPlayer.play()
                    } catch (ce: kotlin.coroutines.cancellation.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        reportEditorInitError("Audio playback start", t)
                    }
                } else {
                    try {
                        audPlayer?.playWhenReady = false
                        if (!hasAnyPlayableAudio && (audPlayer?.mediaItemCount ?: 0) > 0) {
                            audPlayer?.stop()
                            audPlayer?.clearMediaItems()
                        } else {
                            audPlayer?.pause()
                        }
                    } catch (_: Throwable) {}
                }

                // Concurrent additional active audio clips
                val activeExtraIds = extraActiveAudioClips.map { it.id }.toSet()
                secondaryAudioPlayers.forEach { (clipId, player) ->
                    if (clipId !in activeExtraIds) {
                        try {
                            player.playWhenReady = false
                            player.pause()
                        } catch (_: Throwable) {}
                    }
                }
                extraActiveAudioClips.forEach { extraClip ->
                    val extraUri = extraClip.uri ?: return@forEach
                    val extraPlayer = secondaryAudioPlayers.getOrPut(extraClip.id) {
                        buildSafeExoPlayer("Audio ${extraClip.name}") ?: return@forEach
                    }
                    try {
                        val clipLocalSec = (curTime - extraClip.startSecs).coerceAtLeast(0f) * extraClip.speedMultiplier.coerceIn(0.1f, 8f) + extraClip.sourceOffsetSecs
                        val posMs = (clipLocalSec * 1000).toLong()
                        val currentUri = extraPlayer.currentMediaItem?.localConfiguration?.uri
                        if (currentUri != extraUri) {
                            extraPlayer.setMediaItem(MediaItem.fromUri(extraUri))
                            extraPlayer.prepare()
                        }
                        if (kotlin.math.abs(extraPlayer.currentPosition - posMs) > 80L || !extraPlayer.isPlaying) {
                            extraPlayer.seekTo(posMs)
                        }
                        val vol = if (state.isMasterMuted || extraClip.isMuted) 0f
                        else (extraClip.volume * state.audioTrackVolume * state.masterVolume).coerceIn(0f, 1f)
                        extraPlayer.volume = vol
                        extraPlayer.setPlaybackSpeed(state.speedMultiplier)
                        extraPlayer.playWhenReady = true
                        extraPlayer.play()
                    } catch (_: Throwable) {}
                }
            } else {
                try {
                    mainExoPlayer?.playWhenReady = false
                    if (state.mainClips.none { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities } && (mainExoPlayer?.mediaItemCount ?: 0) > 0) {
                        mainExoPlayer?.stop()
                        mainExoPlayer?.clearMediaItems()
                    } else {
                        mainExoPlayer?.pause()
                    }
                } catch (_: Throwable) {}
                try {
                    overlayExoPlayer?.playWhenReady = false
                    if (state.overlayClips.none { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities } && (overlayExoPlayer?.mediaItemCount ?: 0) > 0) {
                        overlayExoPlayer?.stop()
                        overlayExoPlayer?.clearMediaItems()
                    } else {
                        overlayExoPlayer?.pause()
                    }
                } catch (_: Throwable) {}
                try {
                    audioExoPlayer?.playWhenReady = false
                    if (state.audioClips.none { it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities } && (audioExoPlayer?.mediaItemCount ?: 0) > 0) {
                        audioExoPlayer?.stop()
                        audioExoPlayer?.clearMediaItems()
                    } else {
                        audioExoPlayer?.pause()
                    }
                } catch (_: Throwable) {}
                secondaryAudioPlayers.values.forEach { p ->
                    try { p.playWhenReady = false; p.pause() } catch (_: Throwable) {}
                }
            }
        }
    }

    // Scrubbing / Timeline Seek Sync: Only emits when paused/scrubbing so 60fps playback never restarts coroutines or recomposes EditorScreen
    LaunchedEffect(mainExoPlayer, overlayExoPlayer, audioExoPlayer) {
        data class PausedSeekSnapshot(
            val timeSecs: Float,
            val isScrubbingBar: Boolean,
            val activeTool: String?,
            val mainClipsSig: List<TimelineClip>,
            val overlayClipsSig: List<TimelineClip>,
            val audioClipsSig: List<TimelineClip>,
            val selectedClipId: String?
        )

        snapshotFlow {
            if (state.isPlaying || state.isTrackingProcessing) {
                null
            } else {
                PausedSeekSnapshot(
                    timeSecs = state.currentTimeSecs,
                    isScrubbingBar = state.isScrubbingThumbnailBar,
                    activeTool = state.activeToolSetting,
                    mainClipsSig = state.mainClips,
                    overlayClipsSig = state.overlayClips,
                    audioClipsSig = state.audioClips,
                    selectedClipId = state.selectedClipId
                )
            }
        }.distinctUntilChanged().collect { snap ->
            if (snap == null) return@collect
            val curTime = snap.timeSecs
            val targetSeekParams = SeekParameters.EXACT

            // Main video player seek
            val activeMainClip = state.getActiveMainClip()?.takeIf { !it.isHidden }
            val mainUri = activeMainClip?.uri
            val hasAnyPlayableMainVideo = snap.mainClipsSig.any { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
            if (mainExoPlayer != null && activeMainClip != null && activeMainClip.mediaType == "Video" && mainUri != null && activeMainClip.mediaIdentity !in state.deletedMediaIdentities) {
                try {
                    mainExoPlayer.setSeekParameters(targetSeekParams)
                    val clipLocalSec = (curTime - activeMainClip.startSecs).coerceAtLeast(0f) *
                        activeMainClip.speedMultiplier.coerceIn(0.1f, 8f) + activeMainClip.sourceOffsetSecs
                    val posMs = (clipLocalSec * 1000).toLong()
                    val currentUri = mainExoPlayer.currentMediaItem?.localConfiguration?.uri
                    if (currentUri != mainUri || mainExoPlayer.playbackState == Player.STATE_IDLE) {
                        mainExoPlayer.setMediaItem(MediaItem.fromUri(mainUri))
                        mainExoPlayer.prepare()
                        mainExoPlayer.seekTo(posMs)
                    } else {
                        if (kotlin.math.abs(mainExoPlayer.currentPosition - posMs) > 2L) {
                            mainExoPlayer.seekTo(posMs)
                        }
                    }
                } catch (_: Throwable) {}
            } else {
                try {
                    mainExoPlayer?.playWhenReady = false
                    if (!hasAnyPlayableMainVideo && (mainExoPlayer?.mediaItemCount ?: 0) > 0) {
                        mainExoPlayer?.stop()
                        mainExoPlayer?.clearMediaItems()
                    } else {
                        mainExoPlayer?.pause()
                    }
                } catch (_: Throwable) {}
            }

            // Overlay video player seek
            val activeOverlayVideoCandidates = snap.overlayClipsSig.filter {
                it.mediaType == "Video" &&
                    !it.isHidden &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs &&
                    curTime <= (it.startSecs + it.durationSecs)
            }
            val activeOverlayClip = activeOverlayVideoCandidates.find { it.id == snap.selectedClipId }
                ?: activeOverlayVideoCandidates.firstOrNull()
            val overlayUri = activeOverlayClip?.uri
            val hasAnyPlayableOverlayVideo = snap.overlayClipsSig.any { it.mediaType == "Video" && it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
            val ovPlayer = overlayExoPlayer
            if (ovPlayer != null && activeOverlayClip != null && overlayUri != null) {
                try {
                    ovPlayer.setSeekParameters(targetSeekParams)
                    val clipLocalSec = (curTime - activeOverlayClip.startSecs).coerceAtLeast(0f) * activeOverlayClip.speedMultiplier.coerceIn(0.1f, 8f) + activeOverlayClip.sourceOffsetSecs
                    val posMs = (clipLocalSec * 1000).toLong()
                    val currentUri = ovPlayer.currentMediaItem?.localConfiguration?.uri
                    if (currentUri != overlayUri) {
                        ovPlayer.setMediaItem(MediaItem.fromUri(overlayUri))
                        ovPlayer.prepare()
                        ovPlayer.seekTo(posMs)
                    } else {
                        if (kotlin.math.abs(ovPlayer.currentPosition - posMs) > 2L) {
                            ovPlayer.seekTo(posMs)
                        }
                    }
                } catch (_: Throwable) {}
            } else {
                try {
                    ovPlayer?.playWhenReady = false
                    if (!hasAnyPlayableOverlayVideo && (ovPlayer?.mediaItemCount ?: 0) > 0) {
                        ovPlayer?.stop()
                        ovPlayer?.clearMediaItems()
                    } else {
                        ovPlayer?.pause()
                    }
                } catch (_: Throwable) {}
            }

            // Audio player seek
            val activeAudioList = snap.audioClipsSig.filter {
                !it.isHidden &&
                    it.uri != null &&
                    it.mediaIdentity !in state.deletedMediaIdentities &&
                    curTime >= it.startSecs &&
                    curTime <= (it.startSecs + it.durationSecs)
            }
            val activeAudioClip = activeAudioList.firstOrNull()
            val audioUri = activeAudioClip?.uri
            val hasAnyPlayableAudio = snap.audioClipsSig.any { it.uri != null && it.mediaIdentity !in state.deletedMediaIdentities }
            val audPlayer = audioExoPlayer
            if (audPlayer != null && activeAudioClip != null && audioUri != null) {
                try {
                    val clipLocalSec = (curTime - activeAudioClip.startSecs).coerceAtLeast(0f) * activeAudioClip.speedMultiplier.coerceIn(0.1f, 8f) + activeAudioClip.sourceOffsetSecs
                    val posMs = (clipLocalSec * 1000).toLong()
                    val currentUri = audPlayer.currentMediaItem?.localConfiguration?.uri
                    if (currentUri != audioUri) {
                        audPlayer.setMediaItem(MediaItem.fromUri(audioUri))
                        audPlayer.prepare()
                        audPlayer.seekTo(posMs)
                    } else {
                        if (kotlin.math.abs(audPlayer.currentPosition - posMs) > 10L) {
                            audPlayer.seekTo(posMs)
                        }
                    }
                } catch (_: Throwable) {}
            } else {
                try {
                    audPlayer?.playWhenReady = false
                    if (!hasAnyPlayableAudio && (audPlayer?.mediaItemCount ?: 0) > 0) {
                        audPlayer?.stop()
                        audPlayer?.clearMediaItems()
                    } else {
                        audPlayer?.pause()
                    }
                } catch (_: Throwable) {}
            }

            if (activeAudioList.size > 1) {
                activeAudioList.drop(1).forEach { extraClip ->
                    val extraUri = extraClip.uri ?: return@forEach
                    val extraPlayer = secondaryAudioPlayers[extraClip.id] ?: return@forEach
                    try {
                        val clipLocalSec = (curTime - extraClip.startSecs).coerceAtLeast(0f) * extraClip.speedMultiplier.coerceIn(0.1f, 8f) + extraClip.sourceOffsetSecs
                        val posMs = (clipLocalSec * 1000).toLong()
                        if (extraPlayer.currentMediaItem?.localConfiguration?.uri != extraUri) {
                            extraPlayer.setMediaItem(MediaItem.fromUri(extraUri))
                            extraPlayer.prepare()
                        }
                        if (kotlin.math.abs(extraPlayer.currentPosition - posMs) > 10L) {
                            extraPlayer.seekTo(posMs)
                        }
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    var lastLauncherInvokeMs by remember { mutableStateOf(0L) }
    fun guardPickerLaunch(block: () -> Unit) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLauncherInvokeMs > 500L) {
            lastLauncherInvokeMs = now
            block()
        }
    }

    // Activity Result Launchers (OpenDocument supports Drive/third-party providers & audio formats on Android 11-15)
    val launcherMainMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { pickedUri ->
            val replaceId = state.isReplacingClipId
            state.isReplacingClipId = null
            state.isReplacingTrackType = null

            coroutineScope.launch {
                val (resolvedName, validation) = withContext(Dispatchers.IO) {
                    val nameGuess = ProjectPersistenceManager.getDisplayName(context, pickedUri)
                        ?: getFileNameFromUri(context, pickedUri)
                        ?: "imported_video.mp4"
                    val valRes = ProjectPersistenceManager.validateVisualMediaUri(context, pickedUri, nameGuess)
                    nameGuess to valRes
                }
                if (!validation.isValid) {
                    state.notify(validation.errorMessage ?: "Selected file cannot be opened as video or photo")
                    return@launch
                }
                val (localUri, realDur) = withContext(Dispatchers.IO) {
                    val imported = ProjectPersistenceManager.importMediaToProjectStorage(context, state.projectId, pickedUri, resolvedName)
                    val dur = if (validation.mediaType == "Photo") 10.0f else (getMediaDurationSecs(context, imported) ?: validation.durationSecs)
                    imported to dur
                }
                if (validation.mediaType == "Photo") {
                    state.importPhotoMedia(
                        uri = localUri,
                        name = resolvedName,
                        durationSecs = 10.0f,
                        replaceClipId = replaceId
                    )
                } else if (replaceId == null && state.hasMainVideo()) {
                    state.requestMainVideoReplacement(localUri, resolvedName, realDur)
                } else {
                    state.importMainMedia(
                        uri = localUri,
                        name = resolvedName,
                        mediaType = "Video",
                        durationSecs = realDur,
                        replaceClipId = replaceId
                    )
                }
            }
        }
    }

    val launcherMainPhoto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { pickedUri ->
            val replaceId = state.isReplacingClipId
            state.isReplacingClipId = null
            state.isReplacingTrackType = null

            coroutineScope.launch {
                val (resolvedName, validation) = withContext(Dispatchers.IO) {
                    val nameGuess = ProjectPersistenceManager.getDisplayName(context, pickedUri)
                        ?: getFileNameFromUri(context, pickedUri)
                        ?: "imported_photo.jpg"
                    val valRes = ProjectPersistenceManager.validateVisualMediaUri(context, pickedUri, nameGuess)
                    nameGuess to valRes
                }
                if (!validation.isValid) {
                    state.notify(validation.errorMessage ?: "Selected file is not a readable image")
                    return@launch
                }
                val (localUri, realDur) = withContext(Dispatchers.IO) {
                    val imported = ProjectPersistenceManager.importMediaToProjectStorage(context, state.projectId, pickedUri, resolvedName)
                    val dur = if (validation.mediaType == "Video") (getMediaDurationSecs(context, imported) ?: validation.durationSecs) else 10.0f
                    imported to dur
                }
                if (validation.mediaType == "Video") {
                    if (replaceId == null && state.hasMainVideo()) {
                        state.requestMainVideoReplacement(localUri, resolvedName, realDur)
                    } else {
                        state.importMainMedia(
                            uri = localUri,
                            name = resolvedName,
                            mediaType = "Video",
                            durationSecs = realDur,
                            replaceClipId = replaceId
                        )
                    }
                } else {
                    state.importPhotoMedia(
                        uri = localUri,
                        name = resolvedName,
                        durationSecs = 10.0f,
                        replaceClipId = replaceId
                    )
                }
            }
        }
    }

    val launcherOverlayMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { pickedUri ->
            val replaceId = state.isReplacingClipId
            state.isReplacingClipId = null
            state.isReplacingTrackType = null

            coroutineScope.launch {
                val (resolvedName, validation) = withContext(Dispatchers.IO) {
                    val nameGuess = ProjectPersistenceManager.getDisplayName(context, pickedUri)
                        ?: getFileNameFromUri(context, pickedUri)
                        ?: "overlay_media"
                    val valRes = ProjectPersistenceManager.validateVisualMediaUri(context, pickedUri, nameGuess)
                    nameGuess to valRes
                }
                if (!validation.isValid) {
                    state.notify(validation.errorMessage ?: "Overlay track supports video or image files only")
                    return@launch
                }
                val (localUri, realDur) = withContext(Dispatchers.IO) {
                    val imported = ProjectPersistenceManager.importMediaToProjectStorage(context, state.projectId, pickedUri, resolvedName)
                    val dur = if (validation.mediaType == "Photo") 10.0f else (getMediaDurationSecs(context, imported) ?: validation.durationSecs)
                    imported to dur
                }
                state.importOverlayMedia(
                    uri = localUri,
                    name = resolvedName,
                    mediaType = validation.mediaType,
                    durationSecs = realDur,
                    replaceClipId = replaceId
                )
            }
        }
    }

    val launcherAudioMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { pickedUri ->
            val replaceId = state.isReplacingClipId
            state.isReplacingClipId = null
            state.isReplacingTrackType = null

            coroutineScope.launch {
                val (name, validation) = withContext(Dispatchers.IO) {
                    val resolvedName = ProjectPersistenceManager.getDisplayName(context, pickedUri)
                        ?: getFileNameFromUri(context, pickedUri)
                        ?: "audio_track"
                    val valRes = ProjectPersistenceManager.validateAudioUri(context, pickedUri, resolvedName)
                    resolvedName to valRes
                }
                if (!validation.isValid) {
                    state.notify(validation.errorMessage ?: "Invalid audio file selected")
                    return@launch
                }
                val localUri = ProjectPersistenceManager.importMediaToProjectStorage(context, state.projectId, pickedUri, name)
                val realDur = validation.durationSecs.coerceAtLeast(0.5f)
                state.importAudioMedia(
                    uri = localUri,
                    name = name,
                    durationSecs = realDur,
                    replaceClipId = replaceId
                )
            }
        }
    }

    val launchMainVideoPicker: () -> Unit = {
        guardPickerLaunch { launcherMainMedia.launch(arrayOf("video/*", "application/octet-stream")) }
    }
    val launchMainPhotoPicker: () -> Unit = {
        guardPickerLaunch { launcherMainPhoto.launch(arrayOf("image/*", "application/octet-stream")) }
    }
    val launchOverlayPicker: () -> Unit = {
        guardPickerLaunch { launcherOverlayMedia.launch(arrayOf("video/*", "image/*", "application/octet-stream")) }
    }
    val launchAudioPicker: () -> Unit = {
        guardPickerLaunch { launcherAudioMedia.launch(arrayOf("audio/*", "application/ogg", "application/octet-stream")) }
    }

    // Auto toast dismiss
    LaunchedEffect(state.showToastNotification) {
        if (state.showToastNotification) {
            delay(2800)
            state.showToastNotification = false
        }
    }

    // Helper functions delegated to unified VideoEditorState history engine
    fun saveHistory(action: String) {
        state.saveHistorySnapshot(action)
    }

    fun performUndo() {
        state.performUndo()
    }

    fun performRedo() {
        state.performRedo()
    }

    fun performSplit() {
        state.performSplit()
    }

    fun performDelete() {
        state.performDelete()
    }

    fun moveClipToTrack(clipId: String, targetTrack: String, newStartSecs: Float = -1f) {
        val allClips = state.mainClips + state.audioClips + state.overlayClips + state.textClips
        val clip = allClips.find { it.id == clipId } ?: return
        if (targetTrack == "main" && clip.mediaType.equals("Video", ignoreCase = true) &&
            state.mainClips.any { it.id != clipId && it.mediaType.equals("Video", ignoreCase = true) && it.mediaIdentity !in state.deletedMediaIdentities }
        ) {
            state.notify("Only 1 Main Video is allowed per project. Use Replace Main Video instead.")
            return
        }
        state.invalidateTrackingSession(clearAllTrackingResults = true)

        state.mainClips = state.mainClips.filter { it.id != clipId }
        state.audioClips = state.audioClips.filter { it.id != clipId }
        state.overlayClips = state.overlayClips.filter { it.id != clipId }
        state.textClips = state.textClips.filter { it.id != clipId }

        val effectiveStart = if (newStartSecs >= 0f) newStartSecs else clip.startSecs
        val targetClips = when (targetTrack) {
            "main" -> state.mainClips
            "overlay" -> state.overlayClips
            "audio" -> state.audioClips
            "text" -> state.textClips
            else -> emptyList()
        }
        val targetLane = (targetClips.maxOfOrNull { it.laneIndex } ?: -1) + 1
        val moved = clip.copy(
            trackType = targetTrack,
            startSecs = effectiveStart,
            laneIndex = targetLane.coerceAtLeast(0),
            colorAccent = when (targetTrack) {
                "main" -> Color(0xFFFFD700)
                "overlay" -> Color(0xFFA78BFA)
                "audio" -> Color(0xFF34D399)
                "text" -> Color(0xFFF472B6)
                else -> Color(0xFF8B5CF6)
            }
        )

        when (targetTrack) {
            "main" -> {
                state.mainClips = (state.mainClips + moved).sortedBy { it.startSecs }
            }
            "overlay" -> {
                state.overlayClips = (state.overlayClips + moved).sortedBy { it.startSecs }
            }
            "audio" -> {
                state.audioClips = (state.audioClips + moved).sortedBy { it.startSecs }
            }
            "text" -> {
                state.textClips = (state.textClips + moved).sortedBy { it.startSecs }
                state.hasTextLayer = true
            }
        }
        state.ensureTokenInLayerOrder("clip:${moved.id}", targetTrack)
        state.syncTrackHeaderMetadata("main")
        state.syncTrackHeaderMetadata("overlay")
        state.selectedTrackType = targetTrack
        state.selectedClipId = moved.id
        state.alertToastMessage = "🧲 Snapped '${moved.name}' to ${targetTrack.uppercase()} track"
        state.showToastNotification = true
    }

    var measuredBottomSectionHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    BackHandler {
        if (state.isFullScreenPreviewActive) {
            state.isFullScreenPreviewActive = false
        } else if (state.isExportScreenActive) {
            state.isExportScreenActive = false
        } else if (state.activeToolSetting != null) {
            if ((state.activeToolSetting == "Motion Track" || state.activeToolSetting == "Motion Tracker") && state.isTrackingProcessing) {
                state.closeMotionTrackDrawerKeepRunning()
            } else if (state.activeToolSetting in listOf("Chroma", "Chroma Key", "Green Screen") && state.isChromaBaking) {
                state.minimizeChromaKeyInBackground()
            } else if (state.activeToolSetting == "Cutout") {
                if (state.isCutoutBaking) {
                    state.minimizeCutoutInBackground()
                } else {
                    state.cancelOrCloseCutoutDrawer()
                }
            } else {
                state.discardToolSession()
                state.activeToolSetting = null
                state.isChromaAimActive = false
                state.isChromaAimDragging = false
            }
            state.activeEffectAdjustment = null
            state.activeFilterAdjustment = null
        } else {
            state.isChromaAimActive = false
            onNavigateBack()
        }
    }

    Scaffold(
        topBar = {
            EditorTopBar(
                selectedResolution = state.selectedResolution,
                onResolutionChange = { state.selectedResolution = it },
                selectedFps = state.selectedFps,
                onFpsChange = { state.selectedFps = it },
                onNavigateBack = onNavigateBack,
                onExportClick = { state.isExportScreenActive = true }
            )
        },
        containerColor = if (state.isDarkTheme) Color(0xFF121315) else Color(0xFFF8FAFC)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (state.activeToolSetting !in listOf("Crop", "Position", "Motion Track", "Motion Tracker", "Chroma", "Chroma Key", "Green Screen", "Cutout") && !state.isTrackingProcessing) {
                        state.selectedTrackType = null
                        state.selectedClipId = null
                    }
                }
        ) {
            // Video Preview Canvas
            EditorCanvasView(
                state = state,
                mainExoPlayer = mainExoPlayer,
                overlayExoPlayer = overlayExoPlayer,
                onSaveHistory = { saveHistory(it) },
                onShowAddSheet = { state.showAddActionSheet = true },
                modifier = Modifier.weight(1f)
            )

            // Unified bottom container (Sequencer + BottomBar OR ToolDrawer + BottomBar) with locked height
            // so opening/closing Crop or other tools NEVER resizes EditorCanvasView or shifts coordinates.
            if (state.activeToolSetting == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { intSize ->
                            if (intSize.height > 0) {
                                measuredBottomSectionHeightPx = intSize.height
                            }
                        }
                ) {
                    EditorTimelineSequencer(
                        state = state,
                        onSaveHistory = { saveHistory(it) },
                        onPerformSplit = { performSplit() },
                        onPerformDelete = { performDelete() },
                        onPerformUndo = { performUndo() },
                        onPerformRedo = { performRedo() },
                        onLaunchMainMedia = launchMainVideoPicker,
                        onLaunchOverlayMedia = launchOverlayPicker,
                        onLaunchAudioMedia = launchAudioPicker,
                        onMoveClipToTrack = { clipId, _, toTrack, newStartSecs -> moveClipToTrack(clipId, toTrack, newStartSecs) },
                        onAutoScrollTimeline = { delta ->
                            state.timelineScrollState.dispatchRawDelta(delta)
                        },
                        onTrackDragStart = { _ -> },
                        onTrackDrag = { _, _ -> },
                        onTrackDragEnd = { _ -> },
                        onShowCanvasRatioDialog = { state.showCanvasRatioDialog = true }
                    )
                    EditorBottomBar(
                        state = state,
                        onSaveHistory = { saveHistory(it) },
                        onPerformSplit = { performSplit() },
                        onPerformDelete = { performDelete() },
                        onShowAddActionSheet = { state.showAddActionSheet = true },
                        onShowCanvasRatioDialog = { state.showCanvasRatioDialog = true },
                        onLaunchMainMedia = launchMainVideoPicker,
                        onLaunchOverlayMedia = launchOverlayPicker,
                        onLaunchAudioMedia = launchAudioPicker,
                        onLaunchMainPhoto = launchMainPhotoPicker,
                        mainExoPlayer = mainExoPlayer
                    )
                }
            } else {
                val lockedBottomHeightModifier = if (measuredBottomSectionHeightPx > 0) {
                    Modifier.height(with(density) { measuredBottomSectionHeightPx.toDp() })
                } else {
                    Modifier.height(291.dp)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(lockedBottomHeightModifier)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(if (state.isDarkTheme) Color(0xFF0C0E15) else Color(0xFFF8FAFC))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        val stateHolder = state.buildStateHolder()
                        ToolSettingsDrawerContent(
                            activeToolSetting = state.activeToolSetting,
                            state = stateHolder,
                            onClose = {
                                if ((state.activeToolSetting == "Motion Track" || state.activeToolSetting == "Motion Tracker") && state.isTrackingProcessing) {
                                    state.closeMotionTrackDrawerKeepRunning()
                                } else if (state.activeToolSetting in listOf("Chroma", "Chroma Key", "Green Screen") && state.isChromaBaking) {
                                    state.minimizeChromaKeyInBackground()
                                } else if (state.activeToolSetting == "Cutout") {
                                    if (state.isCutoutBaking) {
                                        state.minimizeCutoutInBackground()
                                    } else {
                                        state.cancelOrCloseCutoutDrawer()
                                    }
                                } else {
                                    state.discardToolSession()
                                    state.activeToolSetting = null
                                    state.isChromaAimActive = false
                                    state.isChromaAimDragging = false
                                }
                            },
                            onApply = {
                                val toolLabel = state.activeToolSetting ?: "Edit"
                                state.commitToolSession("Apply $toolLabel")
                                if (toolLabel in listOf("Chroma", "Chroma Key", "Green Screen") && state.isChromaBaking) {
                                    state.isChromaMinimizedInBackground = true
                                }
                                state.activeToolSetting = null
                                state.isChromaAimActive = false
                                state.isChromaAimDragging = false
                                if (toolLabel == "Crop") {
                                    state.notify("Visual crop applied!")
                                }
                            }
                        )
                    }
                    EditorBottomBar(
                        state = state,
                        onSaveHistory = { saveHistory(it) },
                        onPerformSplit = { performSplit() },
                        onPerformDelete = { performDelete() },
                        onShowAddActionSheet = { state.showAddActionSheet = true },
                        onShowCanvasRatioDialog = { state.showCanvasRatioDialog = true },
                        onLaunchMainMedia = launchMainVideoPicker,
                        onLaunchOverlayMedia = launchOverlayPicker,
                        onLaunchAudioMedia = launchAudioPicker,
                        onLaunchMainPhoto = launchMainPhotoPicker,
                        mainExoPlayer = mainExoPlayer
                    )
                }
            }
        }
    }

    // Modal dialogs
    if (state.showCanvasRatioDialog) {
        CanvasRatioDialog(
            currentRatio = state.currentRatio,
            onRatioChange = { state.currentRatio = it },
            customRatioValue = state.customRatioValue,
            onCustomRatioValueChange = { state.customRatioValue = it },
            onDismiss = { state.showCanvasRatioDialog = false },
            onApply = {
                state.showCanvasRatioDialog = false
                state.alertToastMessage = "Aspect ratio set to ${state.currentRatio}"
                state.showToastNotification = true
            }
        )
    }

    if (state.showResetConfirmationDialog) {
        ResetConfirmationDialog(
            onConfirm = {
                state.resetEntireProject()
            },
            onDismiss = {
                state.showResetConfirmationDialog = false
            }
        )
    }

    if (state.showAddActionSheet) {
        AddMediaActionSheet(
            onDismiss = { state.showAddActionSheet = false },
            onPickVideo = launchMainVideoPicker,
            onPickPhoto = launchMainPhotoPicker,
            onPickOverlay = launchOverlayPicker,
            onPickAudio = launchAudioPicker,
            onPickText = {
                state.addNewTextLayer()
            },
            onPickNullCamera = {
                if (!state.trackOrder.contains("null_layer")) {
                    state.trackOrder = listOf("null_layer") + state.trackOrder
                }
                state.selectedTrackType = "null_layer"
                state.alertToastMessage = "3D Camera / Null Layer active"
                state.showToastNotification = true
            },
            onPickAdjustmentLayer = {
                state.addAdjustmentLayerClip()
            }
        )
    }

    val effectTargetClipId = state.effectTargetLayerDialogClipId
    if (effectTargetClipId != null) {
        val effectClip = state.effectClips.find { it.id == effectTargetClipId }
        if (effectClip != null) {
            val effStart = effectClip.startSecs
            val effEnd = effectClip.startSecs + effectClip.durationSecs

            val overlappingMain = state.mainClips.filter {
                maxOf(it.startSecs, effStart) < minOf(it.startSecs + it.durationSecs, effEnd)
            }
            val overlappingOverlays = state.overlayClips.filter {
                maxOf(it.startSecs, effStart) < minOf(it.startSecs + it.durationSecs, effEnd)
            }
            val overlappingAudio = state.audioClips.filter {
                maxOf(it.startSecs, effStart) < minOf(it.startSecs + it.durationSecs, effEnd)
            }
            val overlappingText = state.textClips.filter {
                maxOf(it.startSecs, effStart) < minOf(it.startSecs + it.durationSecs, effEnd)
            }

            val candidates = mutableListOf<Pair<String, String>>()
            if (overlappingMain.isNotEmpty() || (state.mainMediaUri != null && effStart < state.totalProjectDuration)) {
                candidates.add("main" to "Main Video Layer")
            }
            overlappingOverlays.forEachIndexed { idx, clip ->
                candidates.add(clip.id to "${idx + 1} Overlay: ${clip.name}")
            }
            overlappingAudio.forEachIndexed { idx, clip ->
                candidates.add(clip.id to "${idx + 1} Sound: ${clip.name}")
            }
            overlappingText.forEachIndexed { idx, clip ->
                candidates.add(clip.id to "Text ${idx + 1}")
            }

            AlertDialog(
                onDismissRequest = { state.effectTargetLayerDialogClipId = null },
                title = {
                    Text(
                        "APPLY EFFECT TO LAYERS",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (candidates.isEmpty()) {
                            Text("No layers overlap with this effect timeline section.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            candidates.forEach { (candId, candName) ->
                                val isChecked = effectClip.targetLayerIds.contains(candId) ||
                                        (effectClip.targetLayerIds.isEmpty() && candId == "main")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                        .clickable {
                                            val currentTargets = effectClip.targetLayerIds.toMutableList()
                                            if (isChecked) {
                                                currentTargets.remove(candId)
                                            } else {
                                                currentTargets.add(candId)
                                            }
                                            state.effectClips = state.effectClips.map {
                                                if (it.id == effectClip.id) it.copy(targetLayerIds = currentTargets) else it
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = candName,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked: Boolean ->
                                            val currentTargets = effectClip.targetLayerIds.toMutableList()
                                            if (checked) currentTargets.add(candId) else currentTargets.remove(candId)
                                            state.effectClips = state.effectClips.map {
                                                if (it.id == effectClip.id) it.copy(targetLayerIds = currentTargets) else it
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { state.effectTargetLayerDialogClipId = null },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Text("Done", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            )
        }
    }

    if (state.showExportSettings) {
        ResolutionSettingsDialog(
            currentRes = state.selectedResolution,
            currentFps = state.selectedFps,
            currentBitrate = state.selectedBitrate,
            onConfirm = { r, f, b ->
                state.selectedResolution = r
                state.selectedFps = f
                state.selectedBitrate = b
                state.showExportSettings = false
            },
            onDismiss = { state.showExportSettings = false }
        )
    }

    // Fullscreen Overlay
    if (state.isFullScreenPreviewActive) {
        FullscreenPreviewOverlay(
            currentRatio = state.currentRatio,
            customRatioValue = state.customRatioValue,
            mainMediaName = state.mainMediaName,
            mainMediaUri = state.mainMediaUri,
            mainMediaType = state.mainMediaType,
            isPlaying = state.isPlaying,
            currentTimeSecs = state.currentTimeSecs,
            maxProjectDurationSecs = if (state.totalProjectDuration > 0f) state.totalProjectDuration else state.maxProjectDurationSecs,
            speedMultiplier = state.speedMultiplier,
            positionX = state.positionX,
            positionY = state.positionY,
            hasTextLayer = state.hasTextLayer,
            textLayerContent = state.textLayerContent,
            overlayMediaName = state.overlayMediaName,
            overlayMediaUri = state.overlayMediaUri,
            overlayMediaType = state.overlayMediaType,
            overlayPositionX = state.overlayPositionX,
            overlayPositionY = state.overlayPositionY,
            selectedTrackType = state.selectedTrackType,
            onPlayPauseToggle = { state.togglePlayPause() },
            onSeek = { state.currentTimeSecs = it },
            onRewind = { state.currentTimeSecs = 0f },
            onClose = { state.isFullScreenPreviewActive = false },
            onAddMediaClick = { state.showAddActionSheet = true },
            editorState = state,
            mainExoPlayer = mainExoPlayer,
            overlayExoPlayer = overlayExoPlayer
        )
    }

    // Export Studio
    if (state.isExportScreenActive) {
        val hasEdited = state.undoStack.isNotEmpty() ||
            state.overlayClips.isNotEmpty() ||
            state.audioClips.isNotEmpty() ||
            state.textClips.isNotEmpty() ||
            state.effectClips.isNotEmpty() ||
            state.adjustmentClips.isNotEmpty() ||
            !state.globalColorAdjust.isNeutral() ||
            state.trimStartSecs > 0f ||
            state.trimEndSecs > 0f ||
            state.speedMultiplier != 1.0f ||
            state.positionX != 0f ||
            state.positionY != 0f ||
            state.positionZRotation != 0f ||
            state.mainMediaScale != 1.0f ||
            state.mainMediaOpacity != 1.0f ||
            state.cropLeft > 0f ||
            state.cropRight < 100f ||
            state.cropTop > 0f ||
            state.cropBottom < 100f ||
            state.isCircleCrop ||
            state.overlayCropLeft > 0f ||
            state.overlayCropRight < 100f ||
            state.overlayCropTop > 0f ||
            state.overlayCropBottom < 100f ||
            state.isOverlayCircleCrop ||
            state.isMainFlippedH ||
            state.isMainFlippedV ||
            state.isOverlayFlippedH ||
            state.isOverlayFlippedV ||
            state.chromaKeyEnabled ||
            state.aiCutoutEnabled ||
            state.maskShape != "None" ||
            state.selectedFilterName != "None" ||
            state.selectedEffectName != "None" ||
            state.colorBrightnessValue != 50f ||
            state.colorContrastValue != 50f ||
            state.colorSaturationValue != 60f ||
            state.imageSharpnessValue != 0f ||
            state.hasNullLayer ||
            state.isShakeEffectEnabled ||
            state.blurEffectAmount > 0f ||
            state.motionBlurEnabled ||
            state.isMasterMuted ||
            state.masterVolume != 1.0f ||
            state.currentRatio != initialRatio ||
            state.mainClips.any {
                it.cropLeft > 0f || it.cropTop > 0f || it.cropRight < 100f || it.cropBottom < 100f || it.isCircleCrop ||
                    it.aiCutoutEnabled || it.chromaKeyEnabled || it.speedMultiplier != 1.0f ||
                    it.appliedFilter != "None" || it.effectName != "None" || it.maskShape != "None" ||
                    it.posX != 0f || it.posY != 0f || it.scale != 1.0f || it.rotation != 0f || it.opacity != 1.0f ||
                    it.colorBrightness != 0f || it.imageSharpness != 0f || !it.colorAdjust.isNeutral() || it.isMuted || it.volume != 1.0f ||
                    it.isShakeEffectEnabled || it.blurEffectAmount > 0f || it.isFlippedH || it.isFlippedV
            } ||
            state.overlayClips.any {
                it.cropLeft > 0f || it.cropTop > 0f || it.cropRight < 100f || it.cropBottom < 100f || it.isCircleCrop ||
                    it.aiCutoutEnabled || it.chromaKeyEnabled || it.speedMultiplier != 1.0f ||
                    it.appliedFilter != "None" || it.effectName != "None" || it.maskShape != "None" ||
                    it.posX != 0f || it.posY != 0f || it.scale != 1.0f || it.rotation != 0f || it.opacity != 1.0f ||
                    !it.colorAdjust.isNeutral() || it.isMuted || it.volume != 1.0f || it.isFlippedH || it.isFlippedV
            } ||
            state.customKeyframesList.isNotEmpty()

        val activeExportMainClip = state.getActiveMainClip() ?: state.mainClips.firstOrNull()
        val selectedMainCropClipId = if (state.selectedTrackType == "main" || state.selectedTrackType == null) {
            state.resolveActiveCropMainClip()?.id
        } else null
        val (exportVideoDisplayW, exportVideoDisplayH) = state.computeVideoDisplayBounds()
        val exportClipSpeed = if (activeExportMainClip != null && activeExportMainClip.speedMultiplier > 0.05f) {
            activeExportMainClip.speedMultiplier
        } else {
            state.speedMultiplier
        }

        val exportLayers = buildList {
            val mainList = if (state.mainClips.isNotEmpty()) state.mainClips else if (state.mainMediaUri != null) {
                listOf(
                    TimelineClip(
                        id = "main_legacy",
                        trackType = "main",
                        name = state.mainMediaName ?: "Main",
                        uri = state.mainMediaUri,
                        mediaType = state.mainMediaType,
                        durationSecs = state.totalProjectDuration.coerceAtLeast(10f),
                        posX = state.positionX,
                        posY = state.positionY,
                        scale = state.mainMediaScale,
                        rotation = state.positionZRotation,
                        opacity = state.mainMediaOpacity,
                        cropLeft = state.cropLeft,
                        cropTop = state.cropTop,
                        cropRight = state.cropRight,
                        cropBottom = state.cropBottom,
                        isCircleCrop = state.isCircleCrop,
                        circleCenterX = state.circleCenterX,
                        circleCenterY = state.circleCenterY,
                        circleSizePct = state.circleSizePct
                    )
                )
            } else emptyList()

            mainList.filter { !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities }.forEach { mc ->
                val isActiveMain = mc.id == activeExportMainClip?.id
                val useLegacyMainCrop = (mc.id == selectedMainCropClipId) || (mainList.size == 1 && mc.id == "main_legacy")
                add(
                    com.example.utils.Media3VideoExporter.LayerExportSpec(
                        trackType = "main",
                        clipId = mc.id,
                        uri = mc.uri ?: state.mainMediaUri,
                        mediaType = mc.mediaType,
                        startSecs = mc.startSecs,
                        durationSecs = mc.durationSecs,
                        sourceOffsetSecs = mc.sourceOffsetSecs,
                        speedMultiplier = mc.speedMultiplier,
                        posX = if (isActiveMain) state.positionX else mc.posX,
                        posY = if (isActiveMain) state.positionY else mc.posY,
                        scale = if (isActiveMain) state.mainMediaScale else mc.scale,
                        rotation = if (isActiveMain) state.positionZRotation else mc.rotation,
                        opacity = if (isActiveMain) state.mainMediaOpacity else mc.opacity,
                        flipH = if (isActiveMain) state.isMainFlippedH else mc.isFlippedH,
                        flipV = if (isActiveMain) state.isMainFlippedV else mc.isFlippedV,
                        cropLeft = if (useLegacyMainCrop) state.cropLeft else mc.cropLeft,
                        cropTop = if (useLegacyMainCrop) state.cropTop else mc.cropTop,
                        cropRight = if (useLegacyMainCrop) state.cropRight else mc.cropRight,
                        cropBottom = if (useLegacyMainCrop) state.cropBottom else mc.cropBottom,
                        isCircleCrop = if (useLegacyMainCrop) state.isCircleCrop else mc.isCircleCrop,
                        circleCenterX = if (useLegacyMainCrop) state.circleCenterX else mc.circleCenterX,
                        circleCenterY = if (useLegacyMainCrop) state.circleCenterY else mc.circleCenterY,
                        circleSizePct = if (useLegacyMainCrop) state.circleSizePct else mc.circleSizePct,
                        maskShape = if (isActiveMain && (state.selectedTrackType == "main" || state.selectedTrackType == null)) state.maskShape else mc.maskShape,
                        maskSize = if (isActiveMain && (state.selectedTrackType == "main" || state.selectedTrackType == null)) state.maskSize else mc.maskSize,
                        maskRotation = if (isActiveMain && (state.selectedTrackType == "main" || state.selectedTrackType == null)) state.maskRotation else mc.maskRotation,
                        isMaskInverted = if (isActiveMain && (state.selectedTrackType == "main" || state.selectedTrackType == null)) state.isMaskInverted else mc.isMaskInverted,
                        appliedFilter = mc.appliedFilter.takeIf { !it.equals("None", true) } ?: state.selectedFilterName,
                        filterIntensity = if (!mc.appliedFilter.equals("None", true)) mc.filterIntensity else state.filterIntensity,
                        effectName = mc.effectName.takeIf { !it.equals("None", true) } ?: state.selectedEffectName,
                        effectIntensity = if (!mc.effectName.equals("None", true)) mc.effectIntensity else state.effectIntensity,
                        chromaKeyEnabled = mc.chromaKeyEnabled,
                        chromaKeyColorArgb = mc.chromaCustomColor.toArgb(),
                        chromaKeyThreshold = mc.chromaKeyThreshold,
                        chromaKeyFeather = mc.chromaKeyFeather,
                        chromaKeySpill = mc.chromaKeySpill,
                        aiCutoutEnabled = mc.aiCutoutEnabled,
                        aiCutoutFeather = mc.aiCutoutFeather,
                        aiCutoutObjectAdjust = mc.aiCutoutObjectAdjust,
                        aiCutoutTargetMode = mc.aiCutoutTargetMode,
                        aiCutoutActionMode = mc.aiCutoutActionMode,
                        aiCutoutEngine = mc.aiCutoutEngine,
                        aiCutoutAnchorX = mc.aiCutoutAnchorX,
                        aiCutoutAnchorY = mc.aiCutoutAnchorY,
                        aiCutoutCustomPoints = mc.aiCutoutCustomPoints,
                        hidden = mc.isHidden || state.hiddenTracks.contains("main"),
                        colorAdjust = if (mc.id == "main_legacy" && !state.globalColorAdjust.isNeutral()) state.globalColorAdjust else mc.colorAdjust
                    )
                )
            }

            val activeSelOvId = if (state.selectedTrackType == "overlay") state.selectedClipId else state.getActiveOverlayClip()?.id
            val selectedOverlayCropClipId = if (state.selectedTrackType == "overlay") {
                state.resolveActiveCropOverlayClip()?.id
            } else null
            val ovList = if (state.overlayClips.isNotEmpty()) state.overlayClips else if (state.overlayMediaUri != null) {
                listOf(
                    TimelineClip(
                        id = "overlay_legacy",
                        trackType = "overlay",
                        name = state.overlayMediaName ?: "Overlay",
                        uri = state.overlayMediaUri,
                        mediaType = state.overlayMediaType,
                        durationSecs = state.totalProjectDuration.coerceAtLeast(10f),
                        posX = state.overlayPositionX,
                        posY = state.overlayPositionY,
                        scale = state.overlayScale,
                        rotation = state.overlayRotation,
                        opacity = state.overlayOpacity,
                        cropLeft = state.overlayCropLeft,
                        cropTop = state.overlayCropTop,
                        cropRight = state.overlayCropRight,
                        cropBottom = state.overlayCropBottom,
                        isCircleCrop = state.isOverlayCircleCrop,
                        circleCenterX = state.overlayCircleCenterX,
                        circleCenterY = state.overlayCircleCenterY,
                        circleSizePct = state.overlayCircleSizePct
                    )
                )
            } else emptyList()

            ovList.filter { !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities }.forEach { oc ->
                val isActiveOv = oc.id == activeSelOvId
                val useLegacyOvCrop = (oc.id == selectedOverlayCropClipId) || (ovList.size == 1 && oc.id == "overlay_legacy")
                add(
                    com.example.utils.Media3VideoExporter.LayerExportSpec(
                        trackType = "overlay",
                        clipId = oc.id,
                        uri = oc.uri ?: state.overlayMediaUri,
                        mediaType = oc.mediaType,
                        startSecs = oc.startSecs,
                        durationSecs = oc.durationSecs,
                        sourceOffsetSecs = oc.sourceOffsetSecs,
                        speedMultiplier = oc.speedMultiplier,
                        posX = if (isActiveOv) state.overlayPositionX else oc.posX,
                        posY = if (isActiveOv) state.overlayPositionY else oc.posY,
                        scale = if (isActiveOv) state.overlayScale else oc.scale,
                        rotation = if (isActiveOv) state.overlayRotation else oc.rotation,
                        opacity = if (isActiveOv) state.overlayOpacity else oc.opacity,
                        flipH = if (isActiveOv) state.isOverlayFlippedH else oc.isFlippedH,
                        flipV = if (isActiveOv) state.isOverlayFlippedV else oc.isFlippedV,
                        cropLeft = if (useLegacyOvCrop) state.overlayCropLeft else oc.cropLeft,
                        cropTop = if (useLegacyOvCrop) state.overlayCropTop else oc.cropTop,
                        cropRight = if (useLegacyOvCrop) state.overlayCropRight else oc.cropRight,
                        cropBottom = if (useLegacyOvCrop) state.overlayCropBottom else oc.cropBottom,
                        isCircleCrop = if (useLegacyOvCrop) state.isOverlayCircleCrop else oc.isCircleCrop,
                        circleCenterX = if (useLegacyOvCrop) state.overlayCircleCenterX else oc.circleCenterX,
                        circleCenterY = if (useLegacyOvCrop) state.overlayCircleCenterY else oc.circleCenterY,
                        circleSizePct = if (useLegacyOvCrop) state.overlayCircleSizePct else oc.circleSizePct,
                        maskShape = if (state.selectedTrackType == "overlay" && isActiveOv) state.maskShape else oc.maskShape,
                        maskSize = if (state.selectedTrackType == "overlay" && isActiveOv) state.maskSize else oc.maskSize,
                        maskRotation = if (state.selectedTrackType == "overlay" && isActiveOv) state.maskRotation else oc.maskRotation,
                        isMaskInverted = if (state.selectedTrackType == "overlay" && isActiveOv) state.isMaskInverted else oc.isMaskInverted,
                        appliedFilter = oc.appliedFilter,
                        filterIntensity = oc.filterIntensity,
                        effectName = oc.effectName,
                        effectIntensity = oc.effectIntensity,
                        blendMode = if (isActiveOv) state.overlayBlendMode else oc.blendMode,
                        chromaKeyEnabled = oc.chromaKeyEnabled,
                        chromaKeyColorArgb = oc.chromaCustomColor.toArgb(),
                        chromaKeyThreshold = oc.chromaKeyThreshold,
                        chromaKeyFeather = oc.chromaKeyFeather,
                        chromaKeySpill = oc.chromaKeySpill,
                        aiCutoutEnabled = oc.aiCutoutEnabled,
                        aiCutoutFeather = oc.aiCutoutFeather,
                        aiCutoutObjectAdjust = oc.aiCutoutObjectAdjust,
                        aiCutoutTargetMode = oc.aiCutoutTargetMode,
                        aiCutoutActionMode = oc.aiCutoutActionMode,
                        aiCutoutEngine = oc.aiCutoutEngine,
                        aiCutoutAnchorX = oc.aiCutoutAnchorX,
                        aiCutoutAnchorY = oc.aiCutoutAnchorY,
                        aiCutoutCustomPoints = oc.aiCutoutCustomPoints,
                        hidden = oc.isHidden || state.hiddenTracks.contains("overlay"),
                        colorAdjust = oc.colorAdjust
                    )
                )
            }

            state.adjustmentClips.filter { !it.isHidden && !state.hiddenTracks.contains("adjustment") }.forEach { ac ->
                add(
                    com.example.utils.Media3VideoExporter.LayerExportSpec(
                        trackType = "adjustment",
                        clipId = ac.id,
                        mediaType = "Adjustment",
                        startSecs = ac.startSecs,
                        durationSecs = ac.durationSecs,
                        hidden = ac.isHidden || state.hiddenTracks.contains("adjustment"),
                        colorAdjust = ac.colorAdjust
                    )
                )
            }

            val txList = if (state.textClips.isNotEmpty()) state.textClips else if (state.hasTextLayer) {
                listOf(TimelineClip(id = "text_legacy", trackType = "text", name = "Text", textContent = state.textLayerContent, textFontStyle = state.textFontStyle, durationSecs = state.totalProjectDuration.coerceAtLeast(10f)))
            } else emptyList()

            txList.filter { !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities }.forEach { tc ->
                val isSelectedTx = state.selectedTrackType == "text" && state.selectedClipId == tc.id
                add(
                    com.example.utils.Media3VideoExporter.LayerExportSpec(
                        trackType = "text",
                        clipId = tc.id,
                        mediaType = "Text",
                        startSecs = tc.startSecs,
                        durationSecs = tc.durationSecs,
                        posX = tc.posX,
                        posY = tc.posY,
                        scale = tc.scale,
                        rotation = tc.rotation,
                        opacity = tc.opacity,
                        textContent = tc.textContent.ifBlank { state.textLayerContent },
                        textFontStyle = if (isSelectedTx) state.textFontStyle else tc.textFontStyle,
                        hidden = tc.isHidden || state.hiddenTracks.contains("text")
                    )
                )
            }
        }

        ExportStudioView(
            selectedResolution = state.selectedResolution,
            selectedFps = state.selectedFps,
            videoUri = activeExportMainClip?.uri ?: state.mainMediaUri,
            currentTimeSecs = state.currentTimeSecs,
            speedMultiplier = exportClipSpeed,
            trimStartSecs = state.trimStartSecs,
            trimEndSecs = state.trimEndSecs,
            rotationDegrees = activeExportMainClip?.rotation ?: state.positionZRotation,
            scale = activeExportMainClip?.scale ?: state.mainMediaScale,
            flipH = state.isMainFlippedH,
            flipV = state.isMainFlippedV,
            projectDurationSecs = state.totalProjectDuration,
            hasEditedVideo = hasEdited,
            keyframes = state.customKeyframesList,
            cropLeft = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.cropLeft else activeExportMainClip.cropLeft,
            cropTop = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.cropTop else activeExportMainClip.cropTop,
            cropRight = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.cropRight else activeExportMainClip.cropRight,
            cropBottom = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.cropBottom else activeExportMainClip.cropBottom,
            autoCropRatio = state.motionAutoCropRatio,
            positionX = activeExportMainClip?.posX ?: state.positionX,
            positionY = activeExportMainClip?.posY ?: state.positionY,
            canvasViewportWidth = state.canvasViewportWidth,
            canvasViewportHeight = state.canvasViewportHeight,
            videoDisplayWidth = exportVideoDisplayW,
            videoDisplayHeight = exportVideoDisplayH,
            clipStartSecs = activeExportMainClip?.startSecs ?: 0f,
            clipSourceOffsetSecs = activeExportMainClip?.sourceOffsetSecs ?: 0f,
            targetClipId = activeExportMainClip?.id,
            targetLayer = "main",
            canvasRatio = state.currentRatio,
            hasNullLayer = state.hasNullLayer,
            nullCameraPanX = state.nullCameraPanX,
            nullCameraPanY = state.nullCameraPanY,
            nullCameraZoom = state.nullCameraZoom,
            nullCameraRotation = state.nullCameraRotation,
            isTrackingProcessing = state.isTrackingProcessing,
            isCircleCrop = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.isCircleCrop else activeExportMainClip.isCircleCrop,
            circleCenterX = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.circleCenterX else activeExportMainClip.circleCenterX,
            circleCenterY = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.circleCenterY else activeExportMainClip.circleCenterY,
            circleSizePct = if (activeExportMainClip == null || activeExportMainClip.id == selectedMainCropClipId) state.circleSizePct else activeExportMainClip.circleSizePct,
            layers = exportLayers,
            trackOrder = state.trackOrder,
            layerOrder = state.getOrderedLayerTokens(),
            hiddenTracks = state.hiddenTracks,
            maskShape = state.maskShape,
            maskSize = state.maskSize,
            maskRotation = state.maskRotation,
            isMaskInverted = state.isMaskInverted,
            appliedFilter = state.selectedFilterName,
            filterIntensity = state.filterIntensity,
            selectedEffect = state.selectedEffectName,
            onBack = { state.isExportScreenActive = false },
            onComplete = {
                state.isExportScreenActive = false
                onNavigateBack()
            },
            onShareNotify = { msg ->
                state.alertToastMessage = msg
                state.showToastNotification = true
            }
        )
    }

    if (state.pendingMainVideoReplacementUri != null) {
        val pendingName = state.pendingMainVideoReplacementName ?: "new video"
        AlertDialog(
            onDismissRequest = { state.dismissPendingMainVideoReplacement() },
            modifier = Modifier.testTag("replace_main_video_dialog"),
            title = {
                Text(
                    text = "Replace Main Video?",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    text = "Only 1 Main Video is allowed per project. Replace your current Main Video with \"$pendingName\"? Your Overlays, Photos, Audio, and Text layers will stay intact.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { state.confirmPendingMainVideoReplacement() },
                    modifier = Modifier.testTag("confirm_replace_main_video_button")
                ) {
                    Text("Replace", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { state.dismissPendingMainVideoReplacement() },
                    modifier = Modifier.testTag("cancel_replace_main_video_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    editorInitError?.let { errorMsg ->
        AlertDialog(
            onDismissRequest = { editorInitError = null },
            modifier = Modifier.testTag("editor_init_error_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.editor_init_error_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            text = errorMsg,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { editorInitError = null }) {
                    Text(stringResource(R.string.editor_init_error_dismiss))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Glowmotion Editor Error", errorMsg))
                        Toast.makeText(context, context.getString(R.string.crash_dialog_copied), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(stringResource(R.string.editor_init_error_copy))
                }
            }
        )
    }

    EditorToastOverlay(state)
}

@Composable
private fun EditorToastOverlay(state: VideoEditorState) {
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = state.showToastNotification,
            enter = fadeIn() + slideInVertically { -40 },
            exit = fadeOut() + slideOutVertically { -40 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(100f)
                .padding(top = 40.dp)
        ) {
            Surface(
                color = Color(0xFF1F2937).copy(alpha = 0.95f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, AccentPrimary.copy(alpha = 0.5f))
            ) {
                Text(
                    text = state.alertToastMessage,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}
