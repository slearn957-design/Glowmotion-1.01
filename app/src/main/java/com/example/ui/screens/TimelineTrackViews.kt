package com.example.ui.screens

import com.example.ui.theme.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import com.example.util.VideoThumbnailHelper
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt

private val MILESTONE_DELTAS = listOf(
    0.5f, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 10.0f, 15.0f, 20.0f, 25.0f, 30.0f, 45.0f, 60.0f, 90.0f, 120.0f
)

internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectUnifiedClipGesture(
    onTap: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    val longPressTimeout = 280L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var isTap = false
        var userMoved = false
        var currentPos = down.position
        var upChange: PointerInputChange? = null

        try {
            withTimeoutOrNull(longPressTimeout) {
                while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed) {
                        isTap = true
                        upChange = change
                        break
                    }
                    currentPos = change.position
                    val distance = (change.position - down.position).getDistance()
                    if (distance > viewConfiguration.touchSlop) {
                        userMoved = true
                        return@withTimeoutOrNull
                    }
                }
            }

            if (isTap && !userMoved) {
                down.consume()
                upChange?.consume()
                onTap()
            } else if (!userMoved) {
                down.consume()
                onDragStart(currentPos)
                val successful = drag(down.id) { change ->
                    val changeOffset = change.positionChange()
                    onDrag(change, changeOffset)
                    change.consume()
                }
                if (successful) {
                    onDragEnd()
                } else {
                    onDragCancel()
                }
            } else {
                onDragCancel()
            }
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            onDragCancel()
            throw c
        } catch (e: Exception) {
            onDragCancel()
        }
    }
}

@Composable
private fun TimelineClipFilmstripView(
    uri: Uri?,
    mediaType: String,
    durationSecs: Float,
    sourceOffsetSecs: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbCount = ((durationSecs * 2.0f).roundToInt()).coerceIn(2, 24)
    val frameBitmaps = remember(uri, durationSecs, sourceOffsetSecs) {
        mutableStateMapOf<Int, Bitmap?>()
    }

    if (mediaType == "Video" && uri != null) {
        LaunchedEffect(uri, durationSecs, sourceOffsetSecs, thumbCount) {
            val stepSecs = durationSecs / thumbCount.toFloat()
            val timeUsList = (0 until thumbCount).map { i ->
                val timeSecs = sourceOffsetSecs + ((i + 0.5f) * stepSecs)
                (timeSecs * 1_000_000L).toLong()
            }
            val resultMap = VideoThumbnailHelper.getFrameThumbnailsBatch(context, uri, timeUsList)
            timeUsList.forEachIndexed { index, timeUs ->
                resultMap[timeUs]?.let { bmp ->
                    frameBitmaps[index] = bmp
                }
            }
        }
    }

    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.Start
    ) {
        for (i in 0 until thumbCount) {
            val bitmap = frameBitmaps[i]
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentScale = ContentScale.Crop
                )
            } else if (uri != null && mediaType == "Photo") {
                AsyncImage(
                    model = uri,
                    contentDescription = null,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (isDark) Color(0xFF1E202E) else Color(0xFFE2E8F0))
                )
            }
        }
    }
}

@Composable
private fun TimelineClipWaveformView(
    uri: Uri?,
    durationSecs: Float,
    sourceOffsetSecs: Float,
    volume: Float,
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var extractedAmplitudes by remember(uri, durationSecs) {
        mutableStateOf<FloatArray?>(null)
    }

    LaunchedEffect(uri, durationSecs) {
        if (uri != null) {
            extractedAmplitudes = VideoThumbnailHelper.extractAudioAmplitudes(context, uri, durationSecs)
        }
    }

    val samplesPerSec = 64
    val totalLines = (durationSecs * samplesPerSec).roundToInt().coerceIn(32, 8192)
    val amplitudes = extractedAmplitudes

    Canvas(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 2.dp, horizontal = 2.dp)
    ) {
        val availableWidth = size.width.coerceAtLeast(1f)
        val thinLineWidth = 1.3.dp.toPx().coerceAtLeast(1f)
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.90f
        val flatColor = if (isSelected) Color(0xFFFDE047).copy(alpha = 0.70f) else Color(0xFFEAB308).copy(alpha = 0.35f)

        val hasDecoded = amplitudes != null && amplitudes.isNotEmpty() && amplitudes.any { it > 0.01f }
        if (volume <= 0.01f || !hasDecoded) {
            // Flat baseline when muted, zero volume, or audio waveform unavailable (never synthetic)
            drawLine(
                color = flatColor,
                start = Offset(0f, centerY),
                end = Offset(availableWidth, centerY),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Square
            )
            return@Canvas
        }

        // Cap visible bar density to canvas width so long clips never lag
        val minStepPx = (thinLineWidth * 2.2f).coerceAtLeast(2.5f)
        val maxBarsByWidth = (availableWidth / minStepPx).toInt().coerceIn(16, 420)
        val drawCount = minOf(totalLines, maxBarsByWidth)
        val stepWidth = availableWidth / drawCount.toFloat()
        val decodedAmps = amplitudes!!
        val samplesPerDrawBar = (totalLines.toFloat() / drawCount.toFloat()).coerceAtLeast(1f)
        val offsetIndex = (sourceOffsetSecs * samplesPerSec).toInt().coerceAtLeast(0)

        for (i in 0 until drawCount) {
            val frameStartX = i * stepWidth
            val frameCenterX = frameStartX + stepWidth / 2f
            val bucketStart = offsetIndex + (i * samplesPerDrawBar).toInt()
            val bucketEnd = (offsetIndex + ((i + 1) * samplesPerDrawBar).toInt()).coerceAtLeast(bucketStart + 1)

            var peak = 0f
            val safeStart = bucketStart.coerceIn(0, decodedAmps.size - 1)
            val safeEnd = bucketEnd.coerceIn(safeStart + 1, decodedAmps.size)
            for (k in safeStart until safeEnd) {
                if (decodedAmps[k] > peak) peak = decodedAmps[k]
            }
            val rawAmp = peak * volume

            if (rawAmp <= 0.015f) {
                drawLine(
                    color = flatColor,
                    start = Offset(frameStartX, centerY),
                    end = Offset(frameStartX + stepWidth, centerY),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Square
                )
            } else {
                val barHeight = (maxBarHeight * rawAmp.coerceIn(0f, 1f)).coerceIn(2.dp.toPx(), maxBarHeight)
                val barColor = when {
                    rawAmp > 0.65f -> Color(0xFFFEF08A)
                    rawAmp > 0.30f -> Color(0xFFFDE047)
                    rawAmp > 0.10f -> Color(0xFFFACC15)
                    else -> Color(0xFFEAB308)
                }
                drawLine(
                    color = barColor,
                    start = Offset(frameCenterX, centerY - barHeight / 2f),
                    end = Offset(frameCenterX, centerY + barHeight / 2f),
                    strokeWidth = thinLineWidth,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * Dedicated Track Starter Box with white bracket frame `[ ]` / `{ }` and first frame preview.
 * Positioned at the start of each track (0s) and stays at the beginning when scrolling forward.
 * Tapping selects the layer immediately.
 */
@Composable
fun TrackStarterFrameBox(
    trackType: String,
    trackLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    thumbnailUri: Uri?,
    mediaType: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    boxSize: androidx.compose.ui.unit.Dp = 36.dp
) {
    val context = LocalContext.current
    var firstFrameBmp by remember(thumbnailUri) { mutableStateOf<Bitmap?>(null) }

    if (thumbnailUri != null && mediaType == "Video") {
        LaunchedEffect(thumbnailUri) {
            val bmp = VideoThumbnailHelper.getFrameThumbnail(context, thumbnailUri, 0L)
            if (bmp != null) firstFrameBmp = bmp
        }
    }

    val themeState = LocalAppThemeState.current
    val selectedBorderColor = themeState.activeGlowColor
    val idleBorderColor = Color(0xFF282C37)
    val activeBg = Color(0xFF1E222D)
    val idleBg = Color(0xFF14161C)

    Box(
        modifier = modifier
            .size(boxSize)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) activeBg else idleBg)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) selectedBorderColor else idleBorderColor,
                shape = RoundedCornerShape(6.dp)
            )
            .clickable { onClick() }
            .testTag("track_starter_${trackType}"),
        contentAlignment = Alignment.Center
    ) {
        // First frame preview thumbnail
        if (firstFrameBmp != null) {
            Image(
                bitmap = firstFrameBmp!!.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = if (isSelected) 0.85f else 0.65f
            )
        } else if (thumbnailUri != null && mediaType == "Photo") {
            AsyncImage(
                model = thumbnailUri,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = if (isSelected) 0.85f else 0.65f
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (isSelected) Color(0xFF1F2432) else Color(0xFF12141A))
            )
        }

        // Semi-transparent gradient scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.35f),
                            Color.Black.copy(alpha = 0.65f)
                        )
                    )
                )
        )

        // Professional track label badge
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) selectedBorderColor else Color(0xFFE2E8F0),
                modifier = Modifier.size((boxSize * 0.35f).coerceIn(12.dp, 18.dp))
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = trackLabel,
                color = if (isSelected) selectedBorderColor else Color(0xFFCBD5E1),
                fontSize = (boxSize.value * 0.22f).coerceIn(7f, 10f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        // Active indicator dot on top-right corner when selected
        if (isSelected) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .align(Alignment.TopEnd)
                    .offset(x = (-3).dp, y = 3.dp)
                    .clip(CircleShape)
                    .background(selectedBorderColor)
            )
        }
    }
}

@Composable
fun TimelineKeyframeMarker(
    isNearPlayhead: Boolean,
    modifier: Modifier = Modifier
) {
    val themeState = LocalAppThemeState.current
    Canvas(modifier = modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        
        val diamondPath = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx, 1f)
            lineTo(w - 1f, cy)
            lineTo(cx, h - 1f)
            lineTo(1f, cy)
            close()
        }

        // Heavy dark shadow so the diamond stands out against any video frame
        drawPath(
            path = diamondPath,
            color = Color.Black.copy(alpha = 0.8f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.2.dp.toPx())
        )
        
        if (isNearPlayhead) {
            // Glowing Red Diamond when playhead is touching keyframe
            drawPath(path = diamondPath, color = Color(0xFFEF4444))
            drawPath(
                path = diamondPath,
                color = Color.White,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
            )
            drawCircle(color = Color.White, radius = 2.5.dp.toPx(), center = Offset(cx, cy))
        } else {
            // Pure White Keyframe Diamond with theme center
            drawPath(path = diamondPath, color = Color.White)
            drawPath(
                path = diamondPath,
                color = Color(0xFF1E1B4B),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx())
            )
            drawCircle(color = themeState.activeGlowColor, radius = 2.2.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

@Composable
private fun TimelineKeyframesStripCanvas(
    clipKeyframes: List<CustomKeyframe>,
    clipStartSecs: Float,
    clipDurationSecs: Float,
    currentTimeSecs: Float = 0f,
    currentTimeSecsProvider: () -> Float = { currentTimeSecs },
    modifier: Modifier = Modifier
) {
    if (clipKeyframes.isEmpty() || clipDurationSecs <= 0f) return
    val themeState = LocalAppThemeState.current
    val activeGlow = themeState.activeGlowColor
    val path = remember { androidx.compose.ui.graphics.Path() }
    val sortedKfs = remember(clipKeyframes) {
        if (clipKeyframes.size <= 1) clipKeyframes else clipKeyframes.sortedBy { it.timeSecs }
    }
    Canvas(modifier = modifier.fillMaxSize().zIndex(80f)) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 4f) return@Canvas
        val playheadSecs = currentTimeSecsProvider()
        val r = 5.5.dp.toPx().coerceAtMost(h * 0.36f)
        val cy = h / 2f
        val minSpacingPx = 3.dp.toPx()
        val shadowStrokeW = 2.4.dp.toPx()
        val normalStrokeW = 1.4.dp.toPx()
        var lastDrawnX = -Float.MAX_VALUE
        var nearPlayheadX: Float? = null

        sortedKfs.forEachIndexed { idx, kf ->
            val frac = ((kf.timeSecs - clipStartSecs) / clipDurationSecs).coerceIn(0f, 1f)
            val kx = (frac * w).coerceIn(r + 1f, (w - r - 1f).coerceAtLeast(r + 1f))
            val isNear = kotlin.math.abs(kf.timeSecs - playheadSecs) < 0.025f
            if (isNear) {
                nearPlayheadX = kx
            }
            val isEdge = idx == 0 || idx == sortedKfs.lastIndex
            if (isEdge || (kx - lastDrawnX) >= minSpacingPx) {
                lastDrawnX = kx
                path.reset()
                path.moveTo(kx, cy - r)
                path.lineTo(kx + r, cy)
                path.lineTo(kx, cy + r)
                path.lineTo(kx - r, cy)
                path.close()
                drawPath(
                    path = path,
                    color = Color.Black.copy(alpha = 0.78f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = shadowStrokeW)
                )
                drawPath(path = path, color = Color.White)
                drawPath(
                    path = path,
                    color = Color(0xFF1E1B4B),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = normalStrokeW)
                )
                drawCircle(color = activeGlow, radius = (r * 0.36f).coerceAtLeast(1.8f), center = Offset(kx, cy))
            }
        }

        nearPlayheadX?.let { kx ->
            val hr = r * 1.15f
            path.reset()
            path.moveTo(kx, cy - hr)
            path.lineTo(kx + hr, cy)
            path.lineTo(kx, cy + hr)
            path.lineTo(kx - hr, cy)
            path.close()
            drawPath(path = path, color = Color(0xFFEF4444))
            drawPath(
                path = path,
                color = Color.White,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx())
            )
            drawCircle(color = Color.White, radius = (hr * 0.35f).coerceAtLeast(2f), center = Offset(kx, cy))
        }
    }
}

@Composable
fun VideoClipsTrackRow(
    clips: List<TimelineClip>,
    selectedClipId: String?,
    selectedTrackType: String?,
    tickWidthPx: Float,
    isDark: Boolean,
    onSelectClip: (TimelineClip) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onTrimClip: (String, Float, Float, Float) -> Unit,
    onUploadClick: () -> Unit,
    onMoveToTrack: ((clipId: String, fromTrack: String, toTrack: String, newStartSecs: Float) -> Unit)? = null,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    keyframes: List<CustomKeyframe> = emptyList(),
    currentTimeSecs: Float = 0f,
    currentTimeSecsProvider: () -> Float = { currentTimeSecs },
    trackHeight: androidx.compose.ui.unit.Dp = 36.dp,
    state: VideoEditorState? = null,
    startPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val themeState = LocalAppThemeState.current
    val haptic = LocalHapticFeedback.current

    if (clips.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .padding(start = startPadding)
        ) {
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark) Color(0xFF1E2330) else Color(0xFFE2E8F0))
                    .clickable { onUploadClick() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Add", tint = themeState.activeGlowColor, modifier = Modifier.size(13.dp))
                    Text("Add Main Video Clip", color = themeState.activeGlowColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        state?.selectedTrackType = null
                        state?.selectedClipId = null
                    })
                }
        ) {
            val density = LocalDensity.current

            clips.forEachIndexed { index, clip ->
                val isSelected = selectedTrackType == "main" && selectedClipId == clip.id
                val clipWidth = (clip.durationSecs * (tickWidthPx / density.density)).dp.coerceAtLeast(2.dp)

                val currentClip by rememberUpdatedState(clip)
                val currentTickWidthPx by rememberUpdatedState(tickWidthPx)
                val currentOnSelectClip by rememberUpdatedState(onSelectClip)
                val currentOnMoveClip by rememberUpdatedState(onMoveClip)
                val currentOnTrimClip by rememberUpdatedState(onTrimClip)
                val currentOnTrackDragStart by rememberUpdatedState(onTrackDragStart)
                val currentOnTrackDrag by rememberUpdatedState(onTrackDrag)
                val currentOnTrackDragEnd by rememberUpdatedState(onTrackDragEnd)

                var isDragging by remember(clip.id) { mutableStateOf(false) }
                var dragCurrentStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var initialClipStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var accumulatedDragSecs by remember(clip.id) { mutableStateOf(0f) }
                var edgeScrollSpeedPx by remember(clip.id) { mutableStateOf(0f) }
                var clipCoordinates by remember(clip.id) { mutableStateOf<LayoutCoordinates?>(null) }
                var lastMilestoneSecond by remember(clip.id) { mutableStateOf(-1f) }
                var accumulatedDragY by remember(clip.id) { mutableStateOf(0f) }
                var dragAxisLocked by remember(clip.id) { mutableStateOf(0) } // 0 = uncommitted, 1 = horizontal, 2 = vertical
                var gestureInitialDx by remember(clip.id) { mutableStateOf(0f) }
                var gestureInitialDy by remember(clip.id) { mutableStateOf(0f) }

                LaunchedEffect(clip.startSecs) {
                    if (!isDragging) {
                        dragCurrentStartSecs = clip.startSecs.coerceAtLeast(0f)
                        initialClipStartSecs = clip.startSecs.coerceAtLeast(0f)
                        accumulatedDragSecs = 0f
                        accumulatedDragY = 0f
                        dragAxisLocked = 0
                        gestureInitialDx = 0f
                        gestureInitialDy = 0f
                        lastMilestoneSecond = -1f
                    }
                }

                val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
                val edgeThresholdPx = with(density) { 72.dp.toPx() }

                // Auto-scroll timeline when dragging near screen edges
                LaunchedEffect(isDragging, edgeScrollSpeedPx) {
                    if (!isDragging || edgeScrollSpeedPx == 0f) return@LaunchedEffect
                    while (isDragging && edgeScrollSpeedPx != 0f) {
                        val delta = edgeScrollSpeedPx
                        onAutoScrollTimeline?.invoke(delta)
                        if (currentTickWidthPx > 0f) {
                            val deltaSecs = delta / currentTickWidthPx
                            accumulatedDragSecs += deltaSecs
                            val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                            dragCurrentStartSecs = targetStart
                            if (state != null) {
                                state.draggedClipCurrentStartSecs = targetStart
                            }
                            currentOnTrackDrag?.invoke("main", targetStart)
                        }
                        delay(16L)
                    }
                }

                val animScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.05f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "video_drag_scale"
                )
                val animElevation by animateFloatAsState(
                    targetValue = if (isDragging) 24f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "video_drag_elev"
                )

                var trimStartInitialPos by remember { mutableStateOf(0f) }
                var trimStartInitialDur by remember { mutableStateOf(0f) }
                var trimStartInitialOffset by remember { mutableStateOf(0f) }
                var trimStartAccumX by remember { mutableStateOf(0f) }

                var trimEndInitialDur by remember { mutableStateOf(0f) }
                var trimEndAccumX by remember { mutableStateOf(0f) }

                val effectiveClipStartSecs = (if (isDragging) dragCurrentStartSecs else clip.startSecs).coerceAtLeast(0f)
                val clipOffset = (effectiveClipStartSecs * (tickWidthPx / density.density)).dp

                DisposableEffect(clip.id) {
                    onDispose {
                        isDragging = false
                        if (state != null && state.activeDraggingClipId == clip.id) {
                            state.activeDraggingClipId = null
                            state.activeDraggingTrackType = null
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset)
                        .zIndex(if (isDragging) 500f else if (isSelected) 10f else 1f)
                        .graphicsLayer {
                            scaleX = animScale
                            scaleY = animScale
                            shadowElevation = animElevation
                            alpha = if (isDragging) 0.95f else 1.0f
                        }
                        .width(clipWidth)
                        .padding(horizontal = 1.dp)
                        .height(trackHeight)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isSelected) (if (isDark) Color(0xFF2A2A3E) else Color(0xFFE2E8F0))
                            else (if (isDark) Color(0xFF1A1A28) else Color(0xFFF1F5F9))
                        )
                        .border(
                            width = if (isDragging || isSelected) with(density) { 2.5f.toDp() } else 1.dp,
                            color = if (isDragging) themeState.activeGlowColor
                            else if (isSelected) themeState.activeGlowColor
                            else (if (isDark) Color(0xFF3F3F5A) else Color(0xFF94A3B8)),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .onGloballyPositioned { clipCoordinates = it }
                        .pointerInput(clip.id, tickWidthPx, clip.lockState) {
                            if (clip.lockState != ClipLockState.UNLOCKED) {
                                detectTapGestures(onTap = { currentOnSelectClip(currentClip) })
                                return@pointerInput
                            }

                            val startDrag = {
                                isDragging = true
                                initialClipStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                accumulatedDragSecs = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                edgeScrollSpeedPx = 0f
                                currentOnSelectClip(currentClip)
                                if (state != null) {
                                    state.activeDraggingClipId = currentClip.id
                                    state.activeDraggingTrackType = "main"
                                    state.draggedClipCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                }
                                currentOnTrackDragStart?.invoke("main")
                            }

                            val processDrag: (PointerInputChange, Offset) -> Unit = { change: PointerInputChange, dragAmount: Offset ->
                                if (dragAxisLocked == 0) {
                                    gestureInitialDx += dragAmount.x
                                    gestureInitialDy += dragAmount.y
                                    val dist = kotlin.math.hypot(gestureInitialDx, gestureInitialDy)
                                    val lockThreshPx = with(density) { 6.dp.toPx() }
                                    if (dist >= lockThreshPx) {
                                        dragAxisLocked = if (kotlin.math.abs(gestureInitialDx) >= kotlin.math.abs(gestureInitialDy)) 1 else 2
                                    }
                                }

                                if (dragAxisLocked == 1) {
                                    // STRICT HORIZONTAL LOCK: Move along timeline only; vertical swap locked out
                                    accumulatedDragY = 0f
                                    val windowX = clipCoordinates?.localToWindow(change.position)?.x
                                    if (windowX != null) {
                                        if (windowX > screenWidthPx - edgeThresholdPx) {
                                            val intensity = ((windowX - (screenWidthPx - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = intensity * with(density) { 14.dp.toPx() }
                                        } else if (windowX < edgeThresholdPx) {
                                            val intensity = ((edgeThresholdPx - windowX) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = -intensity * with(density) { 14.dp.toPx() }
                                        } else {
                                            edgeScrollSpeedPx = 0f
                                        }
                                    }

                                    val deltaSecs = if (currentTickWidthPx > 0f) dragAmount.x / currentTickWidthPx else 0f
                                    accumulatedDragSecs += deltaSecs
                                    val rawTarget = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)

                                    val relativeMilestones = MILESTONE_DELTAS.flatMap { d ->
                                        listOf(initialClipStartSecs + d, (initialClipStartSecs - d).coerceAtLeast(0f))
                                    }
                                    val allMilestones = (listOf(0f) + relativeMilestones + (state?.checkpoints ?: emptyList())).distinct().sorted()
                                    val breakThreshold = 0.08f
                                    val nearestMilestone = allMilestones.minByOrNull { abs(it - rawTarget) }
                                    val targetStart = if (nearestMilestone != null && abs(rawTarget - nearestMilestone) <= breakThreshold) {
                                        if (lastMilestoneSecond != nearestMilestone) {
                                            lastMilestoneSecond = nearestMilestone
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        nearestMilestone
                                    } else {
                                        lastMilestoneSecond = -1f
                                        rawTarget
                                    }

                                    dragCurrentStartSecs = targetStart
                                    if (state != null) {
                                        state.draggedClipCurrentStartSecs = targetStart
                                    }
                                    currentOnTrackDrag?.invoke("main", targetStart)
                                } else if (dragAxisLocked == 2) {
                                    // STRICT VERTICAL LOCK: Swap layers only; time movement locked out
                                    edgeScrollSpeedPx = 0f
                                    accumulatedDragY += dragAmount.y
                                    val swapThresholdPx = with(density) { 20.dp.toPx() }
                                    if (accumulatedDragY > swapThresholdPx) {
                                        val swapped = state?.swapTrackDown("main", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    } else if (accumulatedDragY < -swapThresholdPx) {
                                        val swapped = state?.swapTrackUp("main", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    }
                                }
                            }

                            val finishDrag = {
                                if (kotlin.math.abs(dragCurrentStartSecs - initialClipStartSecs) > 0.02f) {
                                    state?.saveHistorySnapshot("Move Video Clip")
                                }
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                var finalStart = dragCurrentStartSecs.coerceAtLeast(0f)
                                val nearestStep = (finalStart / 0.1f).roundToInt() * 0.1f
                                if (abs(finalStart - nearestStep) < 0.04f) {
                                    finalStart = ((nearestStep * 100f).roundToInt() / 100f).coerceAtLeast(0f)
                                }
                                if (finalStart < 0.05f) {
                                    finalStart = 0f
                                }

                                if (state != null) {
                                    state.draggedClipCurrentStartSecs = finalStart
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnMoveClip(currentClip.id, finalStart)
                                currentOnTrackDragEnd?.invoke("main")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = finalStart
                            }

                            val cancelDrag = {
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                if (state != null) {
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnTrackDragEnd?.invoke("main")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            }

                            detectUnifiedClipGesture(
                                onTap = { currentOnSelectClip(currentClip) },
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    startDrag()
                                },
                                onDrag = processDrag,
                                onDragEnd = finishDrag,
                                onDragCancel = cancelDrag
                            )
                        }
                        .testTag("video_clip_${clip.id}")
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // 1. Dynamic Video / Photo frame-accurate Cinema Filmstrip
                        TimelineClipFilmstripView(
                            uri = clip.uri,
                            mediaType = clip.mediaType,
                            durationSecs = com.example.astra.PreviewPolicy.sourceDuration(clip.durationSecs, clip.speedMultiplier),
                            sourceOffsetSecs = clip.sourceOffsetSecs,
                            isDark = isDark
                        )

                        // 2. Cinema filmstrip texture overlay
                        Canvas(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            val stepPx = 28.dp.toPx()
                            val frameCount = (size.width / stepPx).toInt().coerceIn(2, 36)
                            val frameWidth = size.width / frameCount.toFloat()
                            val h = size.height

                            // Filmstrip dark header & footer margin bars
                            val filmBorderH = 3.5.dp.toPx()
                            drawRect(
                                color = Color.Black.copy(alpha = 0.55f),
                                topLeft = Offset(0f, 0f),
                                size = androidx.compose.ui.geometry.Size(size.width, filmBorderH)
                            )
                            drawRect(
                                color = Color.Black.copy(alpha = 0.55f),
                                topLeft = Offset(0f, h - filmBorderH),
                                size = androidx.compose.ui.geometry.Size(size.width, filmBorderH)
                            )

                            for (i in 0 until frameCount) {
                                val frameStartX = i * frameWidth
                                val isSecondBoundary = (i % 4 == 0)

                                // Vertical Frame Divider Lines between each frame
                                if (i > 0) {
                                    val lineColor = if (isSecondBoundary) Color.Black.copy(alpha = 0.90f) else Color.Black.copy(alpha = 0.38f)
                                    val lineStroke = if (isSecondBoundary) 1.5.dp.toPx() else 0.8.dp.toPx()
                                    drawLine(
                                        color = lineColor,
                                        start = Offset(frameStartX, 0f),
                                        end = Offset(frameStartX, h),
                                        strokeWidth = lineStroke
                                    )
                                    if (isSecondBoundary) {
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.40f),
                                            start = Offset(frameStartX + 1.dp.toPx(), 0f),
                                            end = Offset(frameStartX + 1.dp.toPx(), h),
                                            strokeWidth = 0.6.dp.toPx()
                                        )
                                    }
                                }

                                // Cinema Sprocket perforations per frame
                                val sprocketW = (frameWidth * 0.40f).coerceIn(1.2.dp.toPx(), 3.5.dp.toPx())
                                val sprocketH = 1.8.dp.toPx()
                                val sprocketX = frameStartX + (frameWidth - sprocketW) / 2f

                                // Top sprocket hole
                                drawRoundRect(
                                    color = Color.White.copy(alpha = 0.60f),
                                    topLeft = Offset(sprocketX, 0.8.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(sprocketW, sprocketH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx())
                                )
                                // Bottom sprocket hole
                                drawRoundRect(
                                    color = Color.White.copy(alpha = 0.60f),
                                    topLeft = Offset(sprocketX, h - 2.6.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(sprocketW, sprocketH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx())
                                )
                            }
                        }

                        // 3. Compact Floating Identifier Badge at start
                        Row(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = if (clip.mediaType == "Photo") Icons.Default.Image else Icons.Default.Videocam,
                                        contentDescription = null,
                                        tint = if (isSelected) themeState.activeGlowColor else Color.White,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    if (clips.size > 1) {
                                        Text(
                                            text = "V${index + 1}",
                                            fontSize = 7.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (isSelected) themeState.activeGlowColor else Color(0xFFE2E8F0)
                                        )
                                    }
                                    if (clip.lockState != ClipLockState.UNLOCKED) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "Locked",
                                            tint = if (clip.lockState == ClipLockState.CANVAS_LOCKED) Color(0xFFEF4444) else themeState.activeGlowColor,
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Keyframe diamond markers on the video clip (single high-performance Canvas pass)
                    val clipKeyframes = keyframes.filter {
                        (it.clipId == clip.id || (it.clipId == null && it.target == "main")) &&
                        it.timeSecs >= clip.startSecs && it.timeSecs <= (clip.startSecs + clip.durationSecs)
                    }
                    TimelineKeyframesStripCanvas(
                        clipKeyframes = clipKeyframes,
                        clipStartSecs = clip.startSecs,
                        clipDurationSecs = clip.durationSecs,
                        currentTimeSecsProvider = currentTimeSecsProvider
                    )

                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .size(12.dp)
                                .offset(x = (-6).dp)
                                .background(Color(0xFF0F172A))
                                .border(1.dp, themeState.activeGlowColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCut,
                                contentDescription = "Split Seam Indicator",
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(8.dp)
                            )
                        }
                    }
                }

                // External Trim bracket handles outside the clip boundaries when selected and not locked
                if (isSelected && !isDragging && clip.lockState == ClipLockState.UNLOCKED) {
                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset - 16.dp)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimStartInitialPos = currentClip.startSecs
                                        trimStartInitialDur = currentClip.durationSecs
                                        trimStartInitialOffset = currentClip.sourceOffsetSecs
                                        trimStartAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimStartAccumX += dragAmount.x
                                        val deltaSecs = trimStartAccumX / currentTickWidthPx
                                        val minShift = if (currentClip.mediaType != "Photo") -trimStartInitialOffset else -trimStartInitialPos
                                        val maxShift = (trimStartInitialDur - 0.3f).coerceAtLeast(0f)
                                        val effectiveShift = deltaSecs.coerceIn(maxOf(-trimStartInitialPos, minShift), maxShift)
                                        val newStart = trimStartInitialPos + effectiveShift
                                        val newOffset = if (currentClip.mediaType != "Photo") (trimStartInitialOffset + effectiveShift).coerceAtLeast(0f) else 0f
                                        val newDuration = (trimStartInitialDur - effectiveShift).coerceAtLeast(0.3f)
                                        currentOnTrimClip(currentClip.id, newStart, newDuration, newOffset)
                                    }
                                )
                            }
                            .testTag("video_trim_start_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.85f)))
                            Icon(
                                imageVector = Icons.Default.ChevronLeft,
                                contentDescription = "Trim Video Start",
                                tint = Color(0xFF0F172A),
                                modifier = Modifier.size(10.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset + clipWidth)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimEndInitialDur = currentClip.durationSecs
                                        trimEndAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimEndAccumX += dragAmount.x
                                        val deltaSecs = trimEndAccumX / currentTickWidthPx
                                        val maxAllowedDur = if (currentClip.mediaType != "Photo" && currentClip.originalDurationSecs > 0f) {
                                            (currentClip.originalDurationSecs - currentClip.sourceOffsetSecs).coerceAtLeast(0.3f)
                                        } else {
                                            Float.MAX_VALUE
                                        }
                                        val newDuration = (trimEndInitialDur + deltaSecs).coerceIn(0.3f, maxAllowedDur)
                                        currentOnTrimClip(currentClip.id, currentClip.startSecs, newDuration, currentClip.sourceOffsetSecs)
                                    }
                                )
                            }
                            .testTag("video_trim_end_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "Trim Video End",
                                tint = Color(0xFF0F172A),
                                modifier = Modifier.size(10.dp)
                            )
                            Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.85f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AudioClipsTrackRow(
    clips: List<TimelineClip>,
    selectedClipId: String?,
    selectedTrackType: String?,
    tickWidthPx: Float,
    isDark: Boolean,
    onSelectClip: (TimelineClip) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onTrimClip: (String, Float, Float, Float) -> Unit,
    onUploadClick: () -> Unit,
    onMoveToTrack: ((clipId: String, fromTrack: String, toTrack: String, newStartSecs: Float) -> Unit)? = null,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    keyframes: List<CustomKeyframe> = emptyList(),
    currentTimeSecs: Float = 0f,
    currentTimeSecsProvider: () -> Float = { currentTimeSecs },
    trackHeight: androidx.compose.ui.unit.Dp = 32.dp,
    state: VideoEditorState? = null,
    startPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val haptic = LocalHapticFeedback.current

    val themeState = LocalAppThemeState.current
    if (clips.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .padding(start = startPadding)
        ) {
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark) Color(0xFF1E2330) else Color(0xFFE2E8F0))
                    .clickable { onUploadClick() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Add", tint = themeState.activeGlowColor, modifier = Modifier.size(13.dp))
                    Text("Add Audio / Sound Clip", color = themeState.activeGlowColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        state?.selectedTrackType = null
                        state?.selectedClipId = null
                    })
                }
        ) {
            val density = LocalDensity.current

            clips.forEachIndexed { index, clip ->
                val isSelected = selectedTrackType == "audio" && selectedClipId == clip.id
                val clipWidth = (clip.durationSecs * (tickWidthPx / density.density)).dp.coerceAtLeast(2.dp)

                val currentClip by rememberUpdatedState(clip)
                val currentTickWidthPx by rememberUpdatedState(tickWidthPx)
                val currentOnSelectClip by rememberUpdatedState(onSelectClip)
                val currentOnMoveClip by rememberUpdatedState(onMoveClip)
                val currentOnTrimClip by rememberUpdatedState(onTrimClip)
                val currentOnTrackDragStart by rememberUpdatedState(onTrackDragStart)
                val currentOnTrackDrag by rememberUpdatedState(onTrackDrag)
                val currentOnTrackDragEnd by rememberUpdatedState(onTrackDragEnd)

                var isDragging by remember(clip.id) { mutableStateOf(false) }
                var dragCurrentStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var initialClipStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var accumulatedDragSecs by remember(clip.id) { mutableStateOf(0f) }
                var edgeScrollSpeedPx by remember(clip.id) { mutableStateOf(0f) }
                var clipCoordinates by remember(clip.id) { mutableStateOf<LayoutCoordinates?>(null) }
                var lastMilestoneSecond by remember(clip.id) { mutableStateOf(-1f) }
                var accumulatedDragY by remember(clip.id) { mutableStateOf(0f) }
                var dragAxisLocked by remember(clip.id) { mutableStateOf(0) }
                var gestureInitialDx by remember(clip.id) { mutableStateOf(0f) }
                var gestureInitialDy by remember(clip.id) { mutableStateOf(0f) }

                LaunchedEffect(clip.startSecs) {
                    if (!isDragging) {
                        dragCurrentStartSecs = clip.startSecs.coerceAtLeast(0f)
                        initialClipStartSecs = clip.startSecs.coerceAtLeast(0f)
                        accumulatedDragSecs = 0f
                        accumulatedDragY = 0f
                        dragAxisLocked = 0
                        gestureInitialDx = 0f
                        gestureInitialDy = 0f
                        lastMilestoneSecond = -1f
                    }
                }

                val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
                val edgeThresholdPx = with(density) { 72.dp.toPx() }

                // Auto-scroll timeline when dragging near screen edges
                LaunchedEffect(isDragging, edgeScrollSpeedPx) {
                    if (!isDragging || edgeScrollSpeedPx == 0f) return@LaunchedEffect
                    while (isDragging && edgeScrollSpeedPx != 0f) {
                        val delta = edgeScrollSpeedPx
                        onAutoScrollTimeline?.invoke(delta)
                        if (currentTickWidthPx > 0f) {
                            val deltaSecs = delta / currentTickWidthPx
                            accumulatedDragSecs += deltaSecs
                            val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                            dragCurrentStartSecs = targetStart
                            if (state != null) {
                                state.draggedClipCurrentStartSecs = targetStart
                            }
                            currentOnTrackDrag?.invoke("audio", targetStart)
                        }
                        delay(16L)
                    }
                }

                val animScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.05f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "audio_drag_scale"
                )
                val animElevation by animateFloatAsState(
                    targetValue = if (isDragging) 24f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "audio_drag_elev"
                )

                var trimStartInitialPos by remember { mutableStateOf(0f) }
                var trimStartInitialDur by remember { mutableStateOf(0f) }
                var trimStartInitialOffset by remember { mutableStateOf(0f) }
                var trimStartAccumX by remember { mutableStateOf(0f) }

                var trimEndInitialDur by remember { mutableStateOf(0f) }
                var trimEndAccumX by remember { mutableStateOf(0f) }

                val effectiveClipStartSecs = (if (isDragging) dragCurrentStartSecs else clip.startSecs).coerceAtLeast(0f)
                val clipOffset = (effectiveClipStartSecs * (tickWidthPx / density.density)).dp

                DisposableEffect(clip.id) {
                    onDispose {
                        isDragging = false
                        if (state != null && state.activeDraggingClipId == clip.id) {
                            state.activeDraggingClipId = null
                            state.activeDraggingTrackType = null
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset)
                        .zIndex(if (isDragging) 500f else if (isSelected) 10f else 1f)
                        .graphicsLayer {
                            scaleX = animScale
                            scaleY = animScale
                            shadowElevation = animElevation
                            alpha = if (isDragging) 0.95f else 1.0f
                        }
                        .width(clipWidth)
                        .padding(horizontal = 1.dp)
                        .height(trackHeight)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isSelected) (if (isDark) Color(0xFF17362E) else Color(0xFFD1FAE5))
                            else (if (isDark) Color(0xFF11221E) else Color(0xFFE2E8F0))
                        )
                        .border(
                            width = if (isDragging || isSelected) with(density) { 2.5f.toDp() } else 1.dp,
                            color = if (isDragging) themeState.activeGlowColor
                            else if (isSelected) themeState.activeGlowColor
                            else (if (isDark) Color(0xFF1E4D3E) else Color(0xFF94A3B8)),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .onGloballyPositioned { clipCoordinates = it }
                        .pointerInput(clip.id, tickWidthPx, clip.lockState) {
                            if (clip.lockState != ClipLockState.UNLOCKED) {
                                detectTapGestures(onTap = { currentOnSelectClip(currentClip) })
                                return@pointerInput
                            }

                            val startDrag = {
                                isDragging = true
                                initialClipStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                accumulatedDragSecs = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                edgeScrollSpeedPx = 0f
                                currentOnSelectClip(currentClip)
                                if (state != null) {
                                    state.activeDraggingClipId = currentClip.id
                                    state.activeDraggingTrackType = "audio"
                                    state.draggedClipCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                }
                                currentOnTrackDragStart?.invoke("audio")
                            }

                            val processDrag: (PointerInputChange, Offset) -> Unit = { change: PointerInputChange, dragAmount: Offset ->
                                if (dragAxisLocked == 0) {
                                    gestureInitialDx += dragAmount.x
                                    gestureInitialDy += dragAmount.y
                                    val dist = kotlin.math.hypot(gestureInitialDx, gestureInitialDy)
                                    val lockThreshPx = with(density) { 6.dp.toPx() }
                                    if (dist >= lockThreshPx) {
                                        dragAxisLocked = if (kotlin.math.abs(gestureInitialDx) >= kotlin.math.abs(gestureInitialDy)) 1 else 2
                                    }
                                }

                                if (dragAxisLocked == 1) {
                                    // STRICT HORIZONTAL LOCK: Move along timeline only; vertical swap locked out
                                    accumulatedDragY = 0f
                                    val windowX = clipCoordinates?.localToWindow(change.position)?.x
                                    if (windowX != null) {
                                        if (windowX > screenWidthPx - edgeThresholdPx) {
                                            val intensity = ((windowX - (screenWidthPx - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = intensity * with(density) { 14.dp.toPx() }
                                        } else if (windowX < edgeThresholdPx) {
                                            val intensity = ((edgeThresholdPx - windowX) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = -intensity * with(density) { 14.dp.toPx() }
                                        } else {
                                            edgeScrollSpeedPx = 0f
                                        }
                                    }

                                    val deltaSecs = if (currentTickWidthPx > 0f) dragAmount.x / currentTickWidthPx else 0f
                                    accumulatedDragSecs += deltaSecs
                                    val rawTarget = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)

                                    val relativeMilestones = MILESTONE_DELTAS.flatMap { d ->
                                        listOf(initialClipStartSecs + d, (initialClipStartSecs - d).coerceAtLeast(0f))
                                    }
                                    val allMilestones = (listOf(0f) + relativeMilestones + (state?.checkpoints ?: emptyList())).distinct().sorted()
                                    val breakThreshold = 0.08f
                                    val nearestMilestone = allMilestones.minByOrNull { abs(it - rawTarget) }
                                    val targetStart = if (nearestMilestone != null && abs(rawTarget - nearestMilestone) <= breakThreshold) {
                                        if (lastMilestoneSecond != nearestMilestone) {
                                            lastMilestoneSecond = nearestMilestone
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        nearestMilestone
                                    } else {
                                        lastMilestoneSecond = -1f
                                        rawTarget
                                    }

                                    dragCurrentStartSecs = targetStart
                                    if (state != null) {
                                        state.draggedClipCurrentStartSecs = targetStart
                                    }
                                    currentOnTrackDrag?.invoke("audio", targetStart)
                                } else if (dragAxisLocked == 2) {
                                    // STRICT VERTICAL LOCK: Swap layers only; time movement locked out
                                    edgeScrollSpeedPx = 0f
                                    accumulatedDragY += dragAmount.y
                                    val swapThresholdPx = with(density) { 20.dp.toPx() }
                                    if (accumulatedDragY > swapThresholdPx) {
                                        val swapped = state?.swapTrackDown("audio", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    } else if (accumulatedDragY < -swapThresholdPx) {
                                        val swapped = state?.swapTrackUp("audio", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    }
                                }
                            }

                            val finishDrag = {
                                if (kotlin.math.abs(dragCurrentStartSecs - initialClipStartSecs) > 0.02f) {
                                    state?.saveHistorySnapshot("Move Audio Clip")
                                }
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                var finalStart = dragCurrentStartSecs.coerceAtLeast(0f)
                                val nearestStep = (finalStart / 0.1f).roundToInt() * 0.1f
                                if (abs(finalStart - nearestStep) < 0.04f) {
                                    finalStart = ((nearestStep * 100f).roundToInt() / 100f).coerceAtLeast(0f)
                                }
                                if (finalStart < 0.05f) {
                                    finalStart = 0f
                                }

                                if (state != null) {
                                    state.draggedClipCurrentStartSecs = finalStart
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnMoveClip(currentClip.id, finalStart)
                                currentOnTrackDragEnd?.invoke("audio")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = finalStart
                            }

                            val cancelDrag = {
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                if (state != null) {
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnTrackDragEnd?.invoke("audio")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            }

                            detectUnifiedClipGesture(
                                onTap = { currentOnSelectClip(currentClip) },
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    startDrag()
                                },
                                onDrag = processDrag,
                                onDragEnd = finishDrag,
                                onDragCancel = cancelDrag
                            )
                        }
                        .testTag("audio_clip_${clip.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = if (isSelected) themeState.activeGlowColor else Color(0xFF10B981),
                            modifier = Modifier.size(13.dp)
                        )

                        if (clips.size > 1) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSelected) themeState.activeGlowColor.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.35f))
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "A${index + 1}",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isSelected) themeState.activeGlowColor else Color(0xFF94A3B8)
                                )
                            }
                        }

                        if (clip.lockState != ClipLockState.UNLOCKED) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Locked",
                                tint = if (clip.lockState == ClipLockState.CANVAS_LOCKED) Color(0xFFEF4444) else Color(0xFF10B981),
                                modifier = Modifier.size(10.dp)
                            )
                        }

                        // Real 30-frames-per-second Audio Waveform extracted directly from file: 30 lines per 1 sec
                        val effectiveVol = if (clip.isMuted || state?.isMasterMuted == true) 0f
                        else (clip.volume * (state?.audioTrackVolume ?: 1f) * (state?.masterVolume ?: 1f)).coerceIn(0f, 1f)
                        TimelineClipWaveformView(
                            uri = clip.uri,
                            durationSecs = clip.durationSecs,
                            sourceOffsetSecs = clip.sourceOffsetSecs,
                            volume = effectiveVol,
                            isSelected = isSelected,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Keyframe diamond markers on the audio clip (single high-performance Canvas pass)
                    val clipKeyframes = keyframes.filter {
                        (it.clipId == clip.id || (it.clipId == null && it.target == "audio") || (it.target == "audio" && it.timeSecs >= clip.startSecs && it.timeSecs <= (clip.startSecs + clip.durationSecs))) &&
                        it.timeSecs >= clip.startSecs && it.timeSecs <= (clip.startSecs + clip.durationSecs)
                    }
                    TimelineKeyframesStripCanvas(
                        clipKeyframes = clipKeyframes,
                        clipStartSecs = clip.startSecs,
                        clipDurationSecs = clip.durationSecs,
                        currentTimeSecsProvider = currentTimeSecsProvider
                    )

                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .size(12.dp)
                                .offset(x = (-6).dp)
                                .background(Color(0xFF0F172A))
                                .border(1.dp, themeState.activeGlowColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCut,
                                contentDescription = "Audio Split Seam",
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(8.dp)
                            )
                        }
                    }
                }

                // External Trim bracket handles outside the clip boundaries when selected and not locked
                if (isSelected && !isDragging && clip.lockState == ClipLockState.UNLOCKED) {
                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset - 16.dp)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimStartInitialPos = currentClip.startSecs
                                        trimStartInitialDur = currentClip.durationSecs
                                        trimStartInitialOffset = currentClip.sourceOffsetSecs
                                        trimStartAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimStartAccumX += dragAmount.x
                                        val deltaSecs = trimStartAccumX / currentTickWidthPx
                                        val newStart = (trimStartInitialPos + deltaSecs).coerceAtLeast(0f)
                                        val effectiveShift = newStart - trimStartInitialPos
                                        val newOffset = (trimStartInitialOffset + effectiveShift).coerceAtLeast(0f)
                                        val maxAllowedDur = if (currentClip.originalDurationSecs > 0f) {
                                            (currentClip.originalDurationSecs - newOffset).coerceAtLeast(0.3f)
                                        } else {
                                            Float.MAX_VALUE
                                        }
                                        val newDuration = (trimStartInitialDur - effectiveShift).coerceIn(0.3f, maxAllowedDur)
                                        currentOnTrimClip(currentClip.id, newStart, newDuration, newOffset)
                                    }
                                )
                            }
                            .testTag("audio_trim_start_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Trim Audio Start",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset + clipWidth)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimEndInitialDur = currentClip.durationSecs
                                        trimEndAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimEndAccumX += dragAmount.x
                                        val deltaSecs = trimEndAccumX / currentTickWidthPx
                                        val maxAllowedDur = if (currentClip.originalDurationSecs > 0f) {
                                            (currentClip.originalDurationSecs - currentClip.sourceOffsetSecs).coerceAtLeast(0.3f)
                                        } else {
                                            Float.MAX_VALUE
                                        }
                                        val newDuration = (trimEndInitialDur + deltaSecs).coerceIn(0.3f, maxAllowedDur)
                                        currentOnTrimClip(currentClip.id, currentClip.startSecs, newDuration, currentClip.sourceOffsetSecs)
                                    }
                                )
                            }
                            .testTag("audio_trim_end_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Trim Audio End",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OverlayClipsTrackRow(
    clips: List<TimelineClip>,
    selectedClipId: String?,
    selectedTrackType: String?,
    tickWidthPx: Float,
    isDark: Boolean,
    onSelectClip: (TimelineClip) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onTrimClip: (String, Float, Float, Float) -> Unit,
    onUploadClick: () -> Unit,
    onMoveToTrack: ((clipId: String, fromTrack: String, toTrack: String, newStartSecs: Float) -> Unit)? = null,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    keyframes: List<CustomKeyframe> = emptyList(),
    currentTimeSecs: Float = 0f,
    currentTimeSecsProvider: () -> Float = { currentTimeSecs },
    trackHeight: androidx.compose.ui.unit.Dp = 36.dp,
    state: VideoEditorState? = null,
    startPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val themeState = LocalAppThemeState.current
    val haptic = LocalHapticFeedback.current

    if (clips.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .padding(start = startPadding)
        ) {
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark) Color(0xFF1E2330) else Color(0xFFE2E8F0))
                    .clickable { onUploadClick() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Add", tint = themeState.activeGlowColor, modifier = Modifier.size(13.dp))
                    Text("Add Overlay (PIP) Clip", color = themeState.activeGlowColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        state?.selectedTrackType = null
                        state?.selectedClipId = null
                    })
                }
        ) {
            val density = LocalDensity.current

            clips.forEachIndexed { index, clip ->
                val isSelected = selectedTrackType == "overlay" && selectedClipId == clip.id
                val clipWidth = (clip.durationSecs * (tickWidthPx / density.density)).dp.coerceAtLeast(2.dp)

                val currentClip by rememberUpdatedState(clip)
                val currentTickWidthPx by rememberUpdatedState(tickWidthPx)
                val currentOnSelectClip by rememberUpdatedState(onSelectClip)
                val currentOnMoveClip by rememberUpdatedState(onMoveClip)
                val currentOnTrimClip by rememberUpdatedState(onTrimClip)
                val currentOnTrackDragStart by rememberUpdatedState(onTrackDragStart)
                val currentOnTrackDrag by rememberUpdatedState(onTrackDrag)
                val currentOnTrackDragEnd by rememberUpdatedState(onTrackDragEnd)

                var isDragging by remember(clip.id) { mutableStateOf(false) }
                var dragCurrentStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var initialClipStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var accumulatedDragSecs by remember(clip.id) { mutableStateOf(0f) }
                var edgeScrollSpeedPx by remember(clip.id) { mutableStateOf(0f) }
                var clipCoordinates by remember(clip.id) { mutableStateOf<LayoutCoordinates?>(null) }
                var lastMilestoneSecond by remember(clip.id) { mutableStateOf(-1f) }
                var accumulatedDragY by remember(clip.id) { mutableStateOf(0f) }
                var dragAxisLocked by remember(clip.id) { mutableStateOf(0) }
                var gestureInitialDx by remember(clip.id) { mutableStateOf(0f) }
                var gestureInitialDy by remember(clip.id) { mutableStateOf(0f) }

                LaunchedEffect(clip.startSecs) {
                    if (!isDragging) {
                        dragCurrentStartSecs = clip.startSecs.coerceAtLeast(0f)
                        initialClipStartSecs = clip.startSecs.coerceAtLeast(0f)
                        accumulatedDragSecs = 0f
                        accumulatedDragY = 0f
                        dragAxisLocked = 0
                        gestureInitialDx = 0f
                        gestureInitialDy = 0f
                        lastMilestoneSecond = -1f
                    }
                }

                val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
                val edgeThresholdPx = with(density) { 72.dp.toPx() }

                // Auto-scroll timeline when dragging near screen edges
                LaunchedEffect(isDragging, edgeScrollSpeedPx) {
                    if (!isDragging || edgeScrollSpeedPx == 0f) return@LaunchedEffect
                    while (isDragging && edgeScrollSpeedPx != 0f) {
                        val delta = edgeScrollSpeedPx
                        onAutoScrollTimeline?.invoke(delta)
                        if (currentTickWidthPx > 0f) {
                            val deltaSecs = delta / currentTickWidthPx
                            accumulatedDragSecs += deltaSecs
                            val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                            dragCurrentStartSecs = targetStart
                            if (state != null) {
                                state.draggedClipCurrentStartSecs = targetStart
                            }
                            currentOnTrackDrag?.invoke("overlay", targetStart)
                        }
                        delay(16L)
                    }
                }

                val animScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.05f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "overlay_drag_scale"
                )
                val animElevation by animateFloatAsState(
                    targetValue = if (isDragging) 24f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "overlay_drag_elev"
                )

                var trimStartInitialPos by remember { mutableStateOf(0f) }
                var trimStartInitialDur by remember { mutableStateOf(0f) }
                var trimStartInitialOffset by remember { mutableStateOf(0f) }
                var trimStartAccumX by remember { mutableStateOf(0f) }

                var trimEndInitialDur by remember { mutableStateOf(0f) }
                var trimEndAccumX by remember { mutableStateOf(0f) }

                val effectiveClipStartSecs = (if (isDragging) dragCurrentStartSecs else clip.startSecs).coerceAtLeast(0f)
                val clipOffset = (effectiveClipStartSecs * (tickWidthPx / density.density)).dp

                DisposableEffect(clip.id) {
                    onDispose {
                        isDragging = false
                        if (state != null && state.activeDraggingClipId == clip.id) {
                            state.activeDraggingClipId = null
                            state.activeDraggingTrackType = null
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset)
                        .zIndex(if (isDragging) 500f else if (isSelected) 10f else 1f)
                        .graphicsLayer {
                            scaleX = animScale
                            scaleY = animScale
                            shadowElevation = animElevation
                            alpha = if (isDragging) 0.95f else 1.0f
                        }
                        .width(clipWidth)
                        .padding(horizontal = 1.dp)
                        .height(trackHeight)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isSelected) (if (isDark) Color(0xFF2E1C4E) else Color(0xFFEDE9FE))
                            else (if (isDark) Color(0xFF1D1432) else Color(0xFFE2E8F0))
                        )
                        .border(
                            width = if (isDragging || isSelected) with(density) { 2.5f.toDp() } else 1.dp,
                            color = if (isDragging) themeState.activeGlowColor
                            else if (isSelected) themeState.activeGlowColor
                            else (if (isDark) Color(0xFF4C307A) else Color(0xFF94A3B8)),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .onGloballyPositioned { clipCoordinates = it }
                        .pointerInput(clip.id, tickWidthPx, clip.lockState) {
                            if (clip.lockState != ClipLockState.UNLOCKED) {
                                detectTapGestures(onTap = { currentOnSelectClip(currentClip) })
                                return@pointerInput
                            }

                            val startDrag = {
                                isDragging = true
                                initialClipStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                accumulatedDragSecs = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                edgeScrollSpeedPx = 0f
                                currentOnSelectClip(currentClip)
                                if (state != null) {
                                    state.activeDraggingClipId = currentClip.id
                                    state.activeDraggingTrackType = "overlay"
                                    state.draggedClipCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                }
                                currentOnTrackDragStart?.invoke("overlay")
                            }

                            val processDrag: (PointerInputChange, Offset) -> Unit = { change: PointerInputChange, dragAmount: Offset ->
                                if (dragAxisLocked == 0) {
                                    gestureInitialDx += dragAmount.x
                                    gestureInitialDy += dragAmount.y
                                    val dist = kotlin.math.hypot(gestureInitialDx, gestureInitialDy)
                                    val lockThreshPx = with(density) { 6.dp.toPx() }
                                    if (dist >= lockThreshPx) {
                                        dragAxisLocked = if (kotlin.math.abs(gestureInitialDx) >= kotlin.math.abs(gestureInitialDy)) 1 else 2
                                    }
                                }

                                if (dragAxisLocked == 1) {
                                    // STRICT HORIZONTAL LOCK: Move along timeline only; vertical swap locked out
                                    accumulatedDragY = 0f
                                    val windowX = clipCoordinates?.localToWindow(change.position)?.x
                                    if (windowX != null) {
                                        if (windowX > screenWidthPx - edgeThresholdPx) {
                                            val intensity = ((windowX - (screenWidthPx - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = intensity * with(density) { 14.dp.toPx() }
                                        } else if (windowX < edgeThresholdPx) {
                                            val intensity = ((edgeThresholdPx - windowX) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = -intensity * with(density) { 14.dp.toPx() }
                                        } else {
                                            edgeScrollSpeedPx = 0f
                                        }
                                    }

                                    val deltaSecs = if (currentTickWidthPx > 0f) dragAmount.x / currentTickWidthPx else 0f
                                    accumulatedDragSecs += deltaSecs
                                    val rawTarget = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)

                                    val relativeMilestones = MILESTONE_DELTAS.flatMap { d ->
                                        listOf(initialClipStartSecs + d, (initialClipStartSecs - d).coerceAtLeast(0f))
                                    }
                                    val allMilestones = (listOf(0f) + relativeMilestones + (state?.checkpoints ?: emptyList())).distinct().sorted()
                                    val breakThreshold = 0.08f
                                    val nearestMilestone = allMilestones.minByOrNull { abs(it - rawTarget) }
                                    val targetStart = if (nearestMilestone != null && abs(rawTarget - nearestMilestone) <= breakThreshold) {
                                        if (lastMilestoneSecond != nearestMilestone) {
                                            lastMilestoneSecond = nearestMilestone
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        nearestMilestone
                                    } else {
                                        lastMilestoneSecond = -1f
                                        rawTarget
                                    }

                                    dragCurrentStartSecs = targetStart
                                    if (state != null) {
                                        state.draggedClipCurrentStartSecs = targetStart
                                    }
                                    currentOnTrackDrag?.invoke("overlay", targetStart)
                                } else if (dragAxisLocked == 2) {
                                    // STRICT VERTICAL LOCK: Swap layers only; time movement locked out
                                    edgeScrollSpeedPx = 0f
                                    accumulatedDragY += dragAmount.y
                                    val swapThresholdPx = with(density) { 20.dp.toPx() }
                                    if (accumulatedDragY > swapThresholdPx) {
                                        val swapped = state?.swapTrackDown("overlay", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    } else if (accumulatedDragY < -swapThresholdPx) {
                                        val swapped = state?.swapTrackUp("overlay", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    }
                                }
                            }

                            val finishDrag = {
                                if (kotlin.math.abs(dragCurrentStartSecs - initialClipStartSecs) > 0.02f) {
                                    state?.saveHistorySnapshot("Move Overlay Clip")
                                }
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                var finalStart = dragCurrentStartSecs.coerceAtLeast(0f)
                                val nearestStep = (finalStart / 0.1f).roundToInt() * 0.1f
                                if (abs(finalStart - nearestStep) < 0.04f) {
                                    finalStart = ((nearestStep * 100f).roundToInt() / 100f).coerceAtLeast(0f)
                                }
                                if (finalStart < 0.05f) {
                                    finalStart = 0f
                                }

                                if (state != null) {
                                    state.draggedClipCurrentStartSecs = finalStart
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnMoveClip(currentClip.id, finalStart)
                                currentOnTrackDragEnd?.invoke("overlay")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = finalStart
                            }

                            val cancelDrag = {
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                if (state != null) {
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnTrackDragEnd?.invoke("overlay")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            }

                            detectUnifiedClipGesture(
                                onTap = { currentOnSelectClip(currentClip) },
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    startDrag()
                                },
                                onDrag = processDrag,
                                onDragEnd = finishDrag,
                                onDragCancel = cancelDrag
                            )
                        }
                        .testTag("overlay_clip_${clip.id}")
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // 1. Dynamic Video / Photo frame-accurate Cinema Filmstrip
                        TimelineClipFilmstripView(
                            uri = clip.uri,
                            mediaType = clip.mediaType,
                            durationSecs = com.example.astra.PreviewPolicy.sourceDuration(clip.durationSecs, clip.speedMultiplier),
                            sourceOffsetSecs = clip.sourceOffsetSecs,
                            isDark = isDark
                        )

                        // 2. Cinema filmstrip texture overlay
                        Canvas(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            val stepPx = 28.dp.toPx()
                            val frameCount = (size.width / stepPx).toInt().coerceIn(2, 36)
                            val frameWidth = size.width / frameCount.toFloat()
                            val h = size.height

                            // Filmstrip dark header & footer margin bars
                            val filmBorderH = 3.5.dp.toPx()
                            drawRect(
                                color = Color.Black.copy(alpha = 0.55f),
                                topLeft = Offset(0f, 0f),
                                size = androidx.compose.ui.geometry.Size(size.width, filmBorderH)
                            )
                            drawRect(
                                color = Color.Black.copy(alpha = 0.55f),
                                topLeft = Offset(0f, h - filmBorderH),
                                size = androidx.compose.ui.geometry.Size(size.width, filmBorderH)
                            )

                            for (i in 0 until frameCount) {
                                val frameStartX = i * frameWidth
                                val isSecondBoundary = (i % 4 == 0)

                                // Vertical Frame Divider Lines between frames
                                if (i > 0) {
                                    val lineColor = if (isSecondBoundary) Color.Black.copy(alpha = 0.90f) else Color.Black.copy(alpha = 0.38f)
                                    val lineStroke = if (isSecondBoundary) 1.5.dp.toPx() else 0.8.dp.toPx()
                                    drawLine(
                                        color = lineColor,
                                        start = Offset(frameStartX, 0f),
                                        end = Offset(frameStartX, h),
                                        strokeWidth = lineStroke
                                    )
                                    if (isSecondBoundary) {
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.40f),
                                            start = Offset(frameStartX + 1.dp.toPx(), 0f),
                                            end = Offset(frameStartX + 1.dp.toPx(), h),
                                            strokeWidth = 0.6.dp.toPx()
                                        )
                                    }
                                }

                                // Cinema Sprocket perforations per frame
                                val sprocketW = (frameWidth * 0.40f).coerceIn(1.2.dp.toPx(), 3.5.dp.toPx())
                                val sprocketH = 1.8.dp.toPx()
                                val sprocketX = frameStartX + (frameWidth - sprocketW) / 2f

                                // Top sprocket hole
                                drawRoundRect(
                                    color = Color.White.copy(alpha = 0.60f),
                                    topLeft = Offset(sprocketX, 0.8.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(sprocketW, sprocketH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx())
                                )
                                // Bottom sprocket hole
                                drawRoundRect(
                                    color = Color.White.copy(alpha = 0.60f),
                                    topLeft = Offset(sprocketX, h - 2.6.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(sprocketW, sprocketH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx())
                                )
                            }
                        }

                        // 3. Compact Floating Identifier Badge at start
                        Row(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FlipToFront,
                                        contentDescription = null,
                                        tint = if (isSelected) themeState.activeGlowColor else Color.White,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    if (clips.size > 1) {
                                        Text(
                                            text = "O${index + 1}",
                                            fontSize = 7.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (isSelected) themeState.activeGlowColor else Color(0xFFE2E8F0)
                                        )
                                    }
                                    if (clip.lockState != ClipLockState.UNLOCKED) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "Locked",
                                            tint = if (clip.lockState == ClipLockState.CANVAS_LOCKED) Color(0xFFEF4444) else themeState.activeGlowColor,
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Keyframe diamond markers on the overlay clip (single high-performance Canvas pass)
                    val clipKeyframes = keyframes.filter {
                        (it.clipId == clip.id || (it.clipId == null && it.target == "overlay")) &&
                        it.timeSecs >= clip.startSecs && it.timeSecs <= (clip.startSecs + clip.durationSecs)
                    }
                    TimelineKeyframesStripCanvas(
                        clipKeyframes = clipKeyframes,
                        clipStartSecs = clip.startSecs,
                        clipDurationSecs = clip.durationSecs,
                        currentTimeSecsProvider = currentTimeSecsProvider
                    )

                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .size(12.dp)
                                .offset(x = (-6).dp)
                                .background(Color(0xFF0F172A))
                                .border(1.dp, themeState.activeGlowColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCut,
                                contentDescription = "Overlay Split Seam",
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(8.dp)
                            )
                        }
                    }
                }

                // External Trim bracket handles outside the clip boundaries when selected and not locked
                if (isSelected && !isDragging && clip.lockState == ClipLockState.UNLOCKED) {
                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset - 16.dp)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimStartInitialPos = currentClip.startSecs
                                        trimStartInitialDur = currentClip.durationSecs
                                        trimStartInitialOffset = currentClip.sourceOffsetSecs
                                        trimStartAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimStartAccumX += dragAmount.x
                                        val deltaSecs = trimStartAccumX / currentTickWidthPx
                                        val newStart = (trimStartInitialPos + deltaSecs).coerceAtLeast(0f)
                                        val effectiveShift = newStart - trimStartInitialPos
                                        val newOffset = (trimStartInitialOffset + effectiveShift).coerceAtLeast(0f)
                                        val maxAllowedDur = if (currentClip.mediaType != "Photo" && currentClip.originalDurationSecs > 0f) {
                                            (currentClip.originalDurationSecs - newOffset).coerceAtLeast(0.3f)
                                        } else {
                                            Float.MAX_VALUE
                                        }
                                        val newDuration = (trimStartInitialDur - effectiveShift).coerceIn(0.3f, maxAllowedDur)
                                        currentOnTrimClip(currentClip.id, newStart, newDuration, newOffset)
                                    }
                                )
                            }
                            .testTag("overlay_trim_start_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Trim Overlay Start",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset + clipWidth)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimEndInitialDur = currentClip.durationSecs
                                        trimEndAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimEndAccumX += dragAmount.x
                                        val deltaSecs = trimEndAccumX / currentTickWidthPx
                                        val maxAllowedDur = if (currentClip.mediaType != "Photo" && currentClip.originalDurationSecs > 0f) {
                                            (currentClip.originalDurationSecs - currentClip.sourceOffsetSecs).coerceAtLeast(0.3f)
                                        } else {
                                            Float.MAX_VALUE
                                        }
                                        val newDuration = (trimEndInitialDur + deltaSecs).coerceIn(0.3f, maxAllowedDur)
                                        currentOnTrimClip(currentClip.id, currentClip.startSecs, newDuration, currentClip.sourceOffsetSecs)
                                    }
                                )
                            }
                            .testTag("overlay_trim_end_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Trim Overlay End",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TextClipsTrackRow(
    clips: List<TimelineClip>,
    selectedClipId: String?,
    selectedTrackType: String?,
    tickWidthPx: Float,
    isDark: Boolean,
    onSelectClip: (TimelineClip) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onTrimClip: (String, Float, Float, Float) -> Unit,
    onAddTextClick: () -> Unit,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    keyframes: List<CustomKeyframe> = emptyList(),
    currentTimeSecs: Float = 0f,
    currentTimeSecsProvider: () -> Float = { currentTimeSecs },
    trackHeight: androidx.compose.ui.unit.Dp = 30.dp,
    state: VideoEditorState? = null,
    startPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val themeState = LocalAppThemeState.current
    val haptic = LocalHapticFeedback.current

    if (clips.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .padding(start = startPadding)
        ) {
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark) Color(0xFF181826) else Color(0xFFE2E8F0))
                    .clickable { onAddTextClick() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text("Add Subtitle / Text Clip", color = themeState.activeGlowColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        state?.selectedTrackType = null
                        state?.selectedClipId = null
                    })
                }
        ) {
            val density = LocalDensity.current

            clips.forEachIndexed { index, clip ->
                val isSelected = selectedTrackType == "text" && selectedClipId == clip.id
                val clipWidth = (clip.durationSecs * (tickWidthPx / density.density)).dp.coerceAtLeast(2.dp)

                val currentClip by rememberUpdatedState(clip)
                val currentTickWidthPx by rememberUpdatedState(tickWidthPx)
                val currentOnSelectClip by rememberUpdatedState(onSelectClip)
                val currentOnMoveClip by rememberUpdatedState(onMoveClip)
                val currentOnTrimClip by rememberUpdatedState(onTrimClip)
                val currentOnTrackDragStart by rememberUpdatedState(onTrackDragStart)
                val currentOnTrackDrag by rememberUpdatedState(onTrackDrag)
                val currentOnTrackDragEnd by rememberUpdatedState(onTrackDragEnd)

                var isDragging by remember(clip.id) { mutableStateOf(false) }
                var dragCurrentStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var initialClipStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
                var accumulatedDragSecs by remember(clip.id) { mutableStateOf(0f) }
                var edgeScrollSpeedPx by remember(clip.id) { mutableStateOf(0f) }
                var clipCoordinates by remember(clip.id) { mutableStateOf<LayoutCoordinates?>(null) }
                var lastMilestoneSecond by remember(clip.id) { mutableStateOf(-1f) }
                var accumulatedDragY by remember(clip.id) { mutableStateOf(0f) }
                var dragAxisLocked by remember(clip.id) { mutableStateOf(0) }
                var gestureInitialDx by remember(clip.id) { mutableStateOf(0f) }
                var gestureInitialDy by remember(clip.id) { mutableStateOf(0f) }

                LaunchedEffect(clip.startSecs) {
                    if (!isDragging) {
                        dragCurrentStartSecs = clip.startSecs.coerceAtLeast(0f)
                        initialClipStartSecs = clip.startSecs.coerceAtLeast(0f)
                        accumulatedDragSecs = 0f
                        accumulatedDragY = 0f
                        dragAxisLocked = 0
                        gestureInitialDx = 0f
                        gestureInitialDy = 0f
                        lastMilestoneSecond = -1f
                    }
                }

                val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
                val edgeThresholdPx = with(density) { 72.dp.toPx() }

                // Auto-scroll timeline when dragging near screen edges
                LaunchedEffect(isDragging, edgeScrollSpeedPx) {
                    if (!isDragging || edgeScrollSpeedPx == 0f) return@LaunchedEffect
                    while (isDragging && edgeScrollSpeedPx != 0f) {
                        val delta = edgeScrollSpeedPx
                        onAutoScrollTimeline?.invoke(delta)
                        if (currentTickWidthPx > 0f) {
                            val deltaSecs = delta / currentTickWidthPx
                            accumulatedDragSecs += deltaSecs
                            val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                            dragCurrentStartSecs = targetStart
                            if (state != null) {
                                state.draggedClipCurrentStartSecs = targetStart
                            }
                            currentOnTrackDrag?.invoke("text", targetStart)
                        }
                        delay(16L)
                    }
                }

                val animScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.05f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "text_drag_scale"
                )
                val animElevation by animateFloatAsState(
                    targetValue = if (isDragging) 24f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "text_drag_elev"
                )

                var trimStartInitialPos by remember { mutableStateOf(0f) }
                var trimStartInitialDur by remember { mutableStateOf(0f) }
                var trimStartInitialOffset by remember { mutableStateOf(0f) }
                var trimStartAccumX by remember { mutableStateOf(0f) }

                var trimEndInitialDur by remember { mutableStateOf(0f) }
                var trimEndAccumX by remember { mutableStateOf(0f) }

                val effectiveClipStartSecs = (if (isDragging) dragCurrentStartSecs else clip.startSecs).coerceAtLeast(0f)
                val clipOffset = (effectiveClipStartSecs * (tickWidthPx / density.density)).dp

                DisposableEffect(clip.id) {
                    onDispose {
                        isDragging = false
                        if (state != null && state.activeDraggingClipId == clip.id) {
                            state.activeDraggingClipId = null
                            state.activeDraggingTrackType = null
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset)
                        .zIndex(if (isDragging) 200f else if (isSelected) 10f else 1f)
                        .graphicsLayer {
                            scaleX = animScale
                            scaleY = animScale
                            shadowElevation = animElevation
                            alpha = if (isDragging) 0.95f else 1.0f
                        }
                        .width(clipWidth)
                        .padding(horizontal = 1.dp)
                        .height(trackHeight)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isSelected) (if (isDark) Color(0xFF163244) else Color(0xFFE0F2FE))
                            else (if (isDark) Color(0xFF10212E) else Color(0xFFE2E8F0))
                        )
                        .border(
                            width = if (isDragging || isSelected) with(density) { 2.5f.toDp() } else 1.dp,
                            color = if (isDragging) themeState.activeGlowColor else if (isSelected) themeState.activeGlowColor else (if (isDark) Color(0xFF225170) else Color(0xFF94A3B8)),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .onGloballyPositioned { clipCoordinates = it }
                        .pointerInput(clip.id, tickWidthPx, clip.lockState) {
                            if (clip.lockState != ClipLockState.UNLOCKED) {
                                detectTapGestures(onTap = { currentOnSelectClip(currentClip) })
                                return@pointerInput
                            }

                            val startDrag = {
                                isDragging = true
                                initialClipStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                accumulatedDragSecs = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                edgeScrollSpeedPx = 0f
                                currentOnSelectClip(currentClip)
                                if (state != null) {
                                    state.activeDraggingClipId = currentClip.id
                                    state.activeDraggingTrackType = "text"
                                    state.draggedClipCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                                }
                                currentOnTrackDragStart?.invoke("text")
                            }

                            val processDrag: (PointerInputChange, Offset) -> Unit = { change: PointerInputChange, dragAmount: Offset ->
                                if (dragAxisLocked == 0) {
                                    gestureInitialDx += dragAmount.x
                                    gestureInitialDy += dragAmount.y
                                    val dist = kotlin.math.hypot(gestureInitialDx, gestureInitialDy)
                                    val lockThreshPx = with(density) { 6.dp.toPx() }
                                    if (dist >= lockThreshPx) {
                                        dragAxisLocked = if (kotlin.math.abs(gestureInitialDx) >= kotlin.math.abs(gestureInitialDy)) 1 else 2
                                    }
                                }

                                if (dragAxisLocked == 1) {
                                    // STRICT HORIZONTAL LOCK: Move along timeline only; vertical swap locked out
                                    accumulatedDragY = 0f
                                    val windowX = clipCoordinates?.localToWindow(change.position)?.x
                                    if (windowX != null) {
                                        if (windowX > screenWidthPx - edgeThresholdPx) {
                                            val intensity = ((windowX - (screenWidthPx - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = intensity * with(density) { 14.dp.toPx() }
                                        } else if (windowX < edgeThresholdPx) {
                                            val intensity = ((edgeThresholdPx - windowX) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            edgeScrollSpeedPx = -intensity * with(density) { 14.dp.toPx() }
                                        } else {
                                            edgeScrollSpeedPx = 0f
                                        }
                                    }

                                    val deltaSecs = if (currentTickWidthPx > 0f) dragAmount.x / currentTickWidthPx else 0f
                                    accumulatedDragSecs += deltaSecs
                                    val rawTarget = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)

                                    val relativeMilestones = MILESTONE_DELTAS.flatMap { d ->
                                        listOf(initialClipStartSecs + d, (initialClipStartSecs - d).coerceAtLeast(0f))
                                    }
                                    val allMilestones = (listOf(0f) + relativeMilestones + (state?.checkpoints ?: emptyList())).distinct().sorted()
                                    val breakThreshold = 0.08f
                                    val nearestMilestone = allMilestones.minByOrNull { abs(it - rawTarget) }
                                    val targetStart = if (nearestMilestone != null && abs(rawTarget - nearestMilestone) <= breakThreshold) {
                                        if (lastMilestoneSecond != nearestMilestone) {
                                            lastMilestoneSecond = nearestMilestone
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        nearestMilestone
                                    } else {
                                        lastMilestoneSecond = -1f
                                        rawTarget
                                    }

                                    dragCurrentStartSecs = targetStart
                                    if (state != null) {
                                        state.draggedClipCurrentStartSecs = targetStart
                                    }
                                    currentOnTrackDrag?.invoke("text", targetStart)
                                } else if (dragAxisLocked == 2) {
                                    // STRICT VERTICAL LOCK: Swap layers only; time movement locked out
                                    edgeScrollSpeedPx = 0f
                                    accumulatedDragY += dragAmount.y
                                    val swapThresholdPx = with(density) { 20.dp.toPx() }
                                    if (accumulatedDragY > swapThresholdPx) {
                                        val swapped = state?.swapTrackDown("text", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    } else if (accumulatedDragY < -swapThresholdPx) {
                                        val swapped = state?.swapTrackUp("text", currentClip.id) ?: false
                                        if (swapped) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            accumulatedDragY = 0f
                                        }
                                    }
                                }
                            }

                            val finishDrag = {
                                if (kotlin.math.abs(dragCurrentStartSecs - initialClipStartSecs) > 0.02f) {
                                    state?.saveHistorySnapshot("Move Text Clip")
                                }
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                var finalStart = dragCurrentStartSecs.coerceAtLeast(0f)
                                val nearestStep = (finalStart / 0.1f).roundToInt() * 0.1f
                                if (abs(finalStart - nearestStep) < 0.04f) {
                                    finalStart = ((nearestStep * 100f).roundToInt() / 100f).coerceAtLeast(0f)
                                }
                                if (finalStart < 0.05f) {
                                    finalStart = 0f
                                }

                                if (state != null) {
                                    state.draggedClipCurrentStartSecs = finalStart
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnMoveClip(currentClip.id, finalStart)
                                currentOnTrackDragEnd?.invoke("text")
                                isDragging = false
                                accumulatedDragSecs = 0f
                                dragCurrentStartSecs = finalStart
                            }

                            val cancelDrag = {
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY = 0f
                                dragAxisLocked = 0
                                gestureInitialDx = 0f
                                gestureInitialDy = 0f
                                lastMilestoneSecond = -1f
                                if (state != null) {
                                    state.activeDraggingClipId = null
                                    state.activeDraggingTrackType = null
                                }
                                currentOnTrackDragEnd?.invoke("text")
                                isDragging = false
                                accumulatedDragSecs = 0f
                            }

                            detectUnifiedClipGesture(
                                onTap = { currentOnSelectClip(currentClip) },
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    startDrag()
                                },
                                onDrag = processDrag,
                                onDragEnd = finishDrag,
                                onDragCancel = cancelDrag
                            )
                        }
                        .testTag("text_clip_${clip.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.Title, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(13.dp))
                        if (clips.size > 1) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSelected) themeState.activeGlowColor.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.35f))
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "T${index + 1}",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isSelected) themeState.activeGlowColor else Color(0xFF94A3B8)
                                )
                            }
                        }
                        if (clip.lockState != ClipLockState.UNLOCKED) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Locked",
                                tint = if (clip.lockState == ClipLockState.CANVAS_LOCKED) Color(0xFFEF4444) else themeState.activeGlowColor,
                                modifier = Modifier.size(10.dp)
                            )
                        }
                        Text(
                            text = clip.textContent.takeIf { it.isNotBlank() }?.take(16)
                                ?: if (clip.name.contains("/") || clip.name.contains(".")) "Text Overlay" else clip.name.take(16),
                            color = if (isSelected) themeState.activeGlowColor else (if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Keyframe diamond markers on the text clip (single high-performance Canvas pass)
                    val clipKeyframes = keyframes.filter {
                        (it.clipId == clip.id || (it.clipId == null && it.target == "text")) &&
                        it.timeSecs >= clip.startSecs && it.timeSecs <= (clip.startSecs + clip.durationSecs)
                    }
                    TimelineKeyframesStripCanvas(
                        clipKeyframes = clipKeyframes,
                        clipStartSecs = clip.startSecs,
                        clipDurationSecs = clip.durationSecs,
                        currentTimeSecsProvider = currentTimeSecsProvider
                    )

                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .size(12.dp)
                                .offset(x = (-6).dp)
                                .background(Color(0xFF0F172A))
                                .border(1.dp, themeState.activeGlowColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCut,
                                contentDescription = "Text Split Seam",
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(8.dp)
                            )
                        }
                    }
                }

                // External Trim bracket handles outside the clip boundaries when selected and not locked
                if (isSelected && !isDragging && clip.lockState == ClipLockState.UNLOCKED) {
                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset - 16.dp)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimStartInitialPos = currentClip.startSecs
                                        trimStartInitialDur = currentClip.durationSecs
                                        trimStartInitialOffset = currentClip.sourceOffsetSecs
                                        trimStartAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimStartAccumX += dragAmount.x
                                        val deltaSecs = trimStartAccumX / currentTickWidthPx
                                        val newStart = (trimStartInitialPos + deltaSecs).coerceAtLeast(0f)
                                        val effectiveShift = newStart - trimStartInitialPos
                                        val newDuration = (trimStartInitialDur - effectiveShift).coerceAtLeast(0.3f)
                                        val newOffset = (trimStartInitialOffset + effectiveShift).coerceAtLeast(0f)
                                        currentOnTrimClip(currentClip.id, newStart, newDuration, newOffset)
                                    }
                                )
                            }
                            .testTag("text_trim_start_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Trim Text Start",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = startPadding + clipOffset + clipWidth)
                            .zIndex(25f)
                            .width(16.dp)
                            .height(trackHeight)
                            .background(themeState.activeGlowColor, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                            .pointerInput(clip.id, tickWidthPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        trimEndInitialDur = currentClip.durationSecs
                                        trimEndAccumX = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        trimEndAccumX += dragAmount.x
                                        val deltaSecs = trimEndAccumX / currentTickWidthPx
                                        val newDuration = (trimEndInitialDur + deltaSecs).coerceAtLeast(0.3f)
                                        currentOnTrimClip(currentClip.id, currentClip.startSecs, newDuration, currentClip.sourceOffsetSecs)
                                    }
                                )
                            }
                            .testTag("text_trim_end_${clip.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Trim Text End",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AdjustmentClipsTrackRow(
    clips: List<TimelineClip>,
    selectedClipId: String?,
    selectedTrackType: String?,
    tickWidthPx: Float,
    isDark: Boolean,
    onSelectClip: (TimelineClip) -> Unit,
    onMoveClip: (String, Float) -> Unit,
    onTrimClip: (String, Float, Float) -> Unit,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    trackHeight: androidx.compose.ui.unit.Dp = 30.dp,
    state: VideoEditorState? = null,
    startPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val themeState = LocalAppThemeState.current
    val haptic = LocalHapticFeedback.current
    val accentPurple = Color(0xFFA855F7)

    if (clips.isEmpty()) return

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(trackHeight)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    state?.selectedTrackType = null
                    state?.selectedClipId = null
                })
            }
    ) {
        val density = LocalDensity.current
        clips.forEachIndexed { index, clip ->
            val isSelected = selectedTrackType == "adjustment" && selectedClipId == clip.id
            val clipWidth = (clip.durationSecs * (tickWidthPx / density.density)).dp.coerceAtLeast(2.dp)

            val currentClip by rememberUpdatedState(clip)
            val currentTickWidthPx by rememberUpdatedState(tickWidthPx)
            val currentOnSelectClip by rememberUpdatedState(onSelectClip)
            val currentOnMoveClip by rememberUpdatedState(onMoveClip)
            val currentOnTrimClip by rememberUpdatedState(onTrimClip)
            val currentOnTrackDragStart by rememberUpdatedState(onTrackDragStart)
            val currentOnTrackDrag by rememberUpdatedState(onTrackDrag)
            val currentOnTrackDragEnd by rememberUpdatedState(onTrackDragEnd)

            var isDragging by remember(clip.id) { mutableStateOf(false) }
            var dragCurrentStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
            var initialClipStartSecs by remember(clip.id) { mutableStateOf(clip.startSecs.coerceAtLeast(0f)) }
            var accumulatedDragSecs by remember(clip.id) { mutableStateOf(0f) }
            var edgeScrollSpeedPx by remember(clip.id) { mutableStateOf(0f) }
            var clipCoordinates by remember(clip.id) { mutableStateOf<LayoutCoordinates?>(null) }
            var lastMilestoneSecond by remember(clip.id) { mutableStateOf(-1f) }
            var accumulatedDragY by remember(clip.id) { mutableStateOf(0f) }
            var dragAxisLocked by remember(clip.id) { mutableStateOf(0) }
            var gestureInitialDx by remember(clip.id) { mutableStateOf(0f) }
            var gestureInitialDy by remember(clip.id) { mutableStateOf(0f) }

            LaunchedEffect(clip.startSecs) {
                if (!isDragging) {
                    dragCurrentStartSecs = clip.startSecs.coerceAtLeast(0f)
                    initialClipStartSecs = clip.startSecs.coerceAtLeast(0f)
                    accumulatedDragSecs = 0f
                    accumulatedDragY = 0f
                    dragAxisLocked = 0
                    gestureInitialDx = 0f
                    gestureInitialDy = 0f
                    lastMilestoneSecond = -1f
                }
            }

            val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
            val edgeThresholdPx = with(density) { 72.dp.toPx() }

            LaunchedEffect(isDragging, edgeScrollSpeedPx) {
                if (!isDragging || edgeScrollSpeedPx == 0f) return@LaunchedEffect
                while (isDragging && edgeScrollSpeedPx != 0f) {
                    val delta = edgeScrollSpeedPx
                    onAutoScrollTimeline?.invoke(delta)
                    if (currentTickWidthPx > 0f) {
                        val deltaSecs = delta / currentTickWidthPx
                        accumulatedDragSecs += deltaSecs
                        val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                        dragCurrentStartSecs = targetStart
                        if (state != null) {
                            state.draggedClipCurrentStartSecs = targetStart
                        }
                        currentOnTrackDrag?.invoke("adjustment", targetStart)
                    }
                    delay(16L)
                }
            }

            var trimStartInitialPos by remember { mutableStateOf(0f) }
            var trimStartInitialDur by remember { mutableStateOf(0f) }
            var trimStartAccumX by remember { mutableStateOf(0f) }
            var trimEndInitialDur by remember { mutableStateOf(0f) }
            var trimEndAccumX by remember { mutableStateOf(0f) }

            val effectiveClipStartSecs = (if (isDragging) dragCurrentStartSecs else clip.startSecs).coerceAtLeast(0f)
            val clipOffset = (effectiveClipStartSecs * (tickWidthPx / density.density)).dp

            DisposableEffect(clip.id) {
                onDispose {
                    isDragging = false
                    if (state != null && state.activeDraggingClipId == clip.id) {
                        state.activeDraggingClipId = null
                        state.activeDraggingTrackType = null
                    }
                }
            }

            Box(
                modifier = Modifier
                    .offset(x = startPadding + clipOffset)
                    .zIndex(if (isDragging) 500f else if (isSelected) 10f else 1f)
                    .width(clipWidth)
                    .padding(horizontal = 1.dp)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (isSelected) (if (isDark) Color(0xFF3B1D5E) else Color(0xFFF3E8FF))
                        else (if (isDark) Color(0xFF231138) else Color(0xFFEDE9FE))
                    )
                    .border(
                        width = if (isDragging || isSelected) with(density) { 2.5f.toDp() } else 1.dp,
                        color = if (isDragging || isSelected) themeState.activeGlowColor else accentPurple.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(6.dp)
                    )
                    .onGloballyPositioned { clipCoordinates = it }
                    .pointerInput(clip.id, tickWidthPx, clip.lockState) {
                        if (clip.lockState != ClipLockState.UNLOCKED) {
                            detectTapGestures(onTap = { currentOnSelectClip(currentClip) })
                            return@pointerInput
                        }

                        val startDrag = {
                            isDragging = true
                            initialClipStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            accumulatedDragSecs = 0f
                            accumulatedDragY = 0f
                            dragAxisLocked = 0
                            gestureInitialDx = 0f
                            gestureInitialDy = 0f
                            lastMilestoneSecond = -1f
                            dragCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            edgeScrollSpeedPx = 0f
                            currentOnSelectClip(currentClip)
                            if (state != null) {
                                state.activeDraggingClipId = currentClip.id
                                state.activeDraggingTrackType = "adjustment"
                                state.draggedClipCurrentStartSecs = currentClip.startSecs.coerceAtLeast(0f)
                            }
                            currentOnTrackDragStart?.invoke("adjustment")
                        }

                        val processDrag: (PointerInputChange, Offset) -> Unit = { change, dragAmount ->
                            if (dragAxisLocked == 0) {
                                gestureInitialDx += dragAmount.x
                                gestureInitialDy += dragAmount.y
                                val dist = kotlin.math.hypot(gestureInitialDx, gestureInitialDy)
                                val lockThreshPx = with(density) { 6.dp.toPx() }
                                if (dist >= lockThreshPx) {
                                    dragAxisLocked = if (kotlin.math.abs(gestureInitialDx) >= kotlin.math.abs(gestureInitialDy)) 1 else 2
                                }
                            }

                            if (dragAxisLocked == 1) {
                                accumulatedDragY = 0f
                                val windowX = clipCoordinates?.localToWindow(change.position)?.x
                                if (windowX != null) {
                                    edgeScrollSpeedPx = when {
                                        windowX > screenWidthPx - edgeThresholdPx -> {
                                            val intensity = ((windowX - (screenWidthPx - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            intensity * with(density) { 14.dp.toPx() }
                                        }
                                        windowX < edgeThresholdPx -> {
                                            val intensity = ((edgeThresholdPx - windowX) / edgeThresholdPx).coerceIn(0.15f, 1.0f)
                                            -intensity * with(density) { 14.dp.toPx() }
                                        }
                                        else -> 0f
                                    }
                                }
                                val deltaSecs = if (currentTickWidthPx > 0f) dragAmount.x / currentTickWidthPx else 0f
                                accumulatedDragSecs += deltaSecs
                                val targetStart = (initialClipStartSecs + accumulatedDragSecs).coerceAtLeast(0f)
                                dragCurrentStartSecs = targetStart
                                if (state != null) {
                                    state.draggedClipCurrentStartSecs = targetStart
                                }
                                currentOnTrackDrag?.invoke("adjustment", targetStart)
                            } else if (dragAxisLocked == 2) {
                                edgeScrollSpeedPx = 0f
                                accumulatedDragY += dragAmount.y
                                val swapThresholdPx = with(density) { 20.dp.toPx() }
                                if (accumulatedDragY > swapThresholdPx) {
                                    if (state?.swapTrackDown("adjustment", currentClip.id) == true) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        accumulatedDragY = 0f
                                    }
                                } else if (accumulatedDragY < -swapThresholdPx) {
                                    if (state?.swapTrackUp("adjustment", currentClip.id) == true) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        accumulatedDragY = 0f
                                    }
                                }
                            }
                        }

                        val finishDrag = {
                            if (kotlin.math.abs(dragCurrentStartSecs - initialClipStartSecs) > 0.02f) {
                                state?.saveHistorySnapshot("Move Adjustment Layer")
                            }
                            edgeScrollSpeedPx = 0f
                            accumulatedDragY = 0f
                            dragAxisLocked = 0
                            gestureInitialDx = 0f
                            gestureInitialDy = 0f
                            lastMilestoneSecond = -1f
                            val finalStart = dragCurrentStartSecs.coerceAtLeast(0f)
                            if (state != null) {
                                state.draggedClipCurrentStartSecs = finalStart
                                state.activeDraggingClipId = null
                                state.activeDraggingTrackType = null
                            }
                            currentOnMoveClip(currentClip.id, finalStart)
                            currentOnTrackDragEnd?.invoke("adjustment")
                            isDragging = false
                            accumulatedDragSecs = 0f
                            dragCurrentStartSecs = finalStart
                        }

                        val cancelDrag = {
                            edgeScrollSpeedPx = 0f
                            accumulatedDragY = 0f
                            dragAxisLocked = 0
                            gestureInitialDx = 0f
                            gestureInitialDy = 0f
                            lastMilestoneSecond = -1f
                            if (state != null) {
                                state.activeDraggingClipId = null
                                state.activeDraggingTrackType = null
                            }
                            currentOnTrackDragEnd?.invoke("adjustment")
                            isDragging = false
                            accumulatedDragSecs = 0f
                        }

                        detectUnifiedClipGesture(
                            onTap = { currentOnSelectClip(currentClip) },
                            onDragStart = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                startDrag()
                            },
                            onDrag = processDrag,
                            onDragEnd = finishDrag,
                            onDragCancel = cancelDrag
                        )
                    }
                    .testTag("adjustment_clip_${clip.id}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = accentPurple,
                        modifier = Modifier.size(12.dp)
                    )
                    if (clips.size > 1) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.Black.copy(alpha = 0.35f))
                                .padding(horizontal = 3.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "ADJ${index + 1}",
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Black,
                                color = accentPurple
                            )
                        }
                    }
                    Text(
                        text = if (clip.colorAdjust.isNeutral()) clip.name else "${clip.name} • Graded",
                        color = if (isSelected) themeState.activeGlowColor else (if (isDark) Color(0xFFF3E8FF) else Color(0xFF4C1D95)),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isSelected && !isDragging && clip.lockState == ClipLockState.UNLOCKED) {
                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset - 16.dp)
                        .zIndex(25f)
                        .width(16.dp)
                        .height(trackHeight)
                        .background(accentPurple, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
                        .pointerInput(clip.id, tickWidthPx) {
                            detectDragGestures(
                                onDragStart = {
                                    trimStartInitialPos = currentClip.startSecs
                                    trimStartInitialDur = currentClip.durationSecs
                                    trimStartAccumX = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    trimStartAccumX += dragAmount.x
                                    val deltaSecs = trimStartAccumX / currentTickWidthPx
                                    val newStart = (trimStartInitialPos + deltaSecs).coerceAtLeast(0f)
                                    val effectiveShift = newStart - trimStartInitialPos
                                    val newDuration = (trimStartInitialDur - effectiveShift).coerceAtLeast(0.3f)
                                    currentOnTrimClip(currentClip.id, newStart, newDuration)
                                }
                            )
                        }
                        .testTag("adjustment_trim_start_${clip.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = "Trim Adjustment Start",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .offset(x = startPadding + clipOffset + clipWidth)
                        .zIndex(25f)
                        .width(16.dp)
                        .height(trackHeight)
                        .background(accentPurple, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                        .pointerInput(clip.id, tickWidthPx) {
                            detectDragGestures(
                                onDragStart = {
                                    trimEndInitialDur = currentClip.durationSecs
                                    trimEndAccumX = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    trimEndAccumX += dragAmount.x
                                    val deltaSecs = trimEndAccumX / currentTickWidthPx
                                    val newDuration = (trimEndInitialDur + deltaSecs).coerceAtLeast(0.3f)
                                    currentOnTrimClip(currentClip.id, currentClip.startSecs, newDuration)
                                }
                            )
                        }
                        .testTag("adjustment_trim_end_${clip.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "Trim Adjustment End",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun NullCameraTrackRow(
    tickWidthPx: Float,
    isDark: Boolean,
    isSelected: Boolean,
    durationSecs: Float,
    trackHeight: androidx.compose.ui.unit.Dp = 30.dp,
    state: VideoEditorState,
    onSelect: () -> Unit
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val trackWidthDp = (durationSecs.coerceAtLeast(5f) * (tickWidthPx / density.density)).dp
    val themeState = LocalAppThemeState.current
    val cyanColor = themeState.activeGlowColor

    val nullBorderDp = with(LocalDensity.current) { 2.5f.toDp() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(trackHeight),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Track Starter Frame Badge (Obsidian Cyan Studio Tag)
        Box(
            modifier = Modifier
                .width(56.dp)
                .fillMaxHeight()
                .padding(vertical = 2.dp, horizontal = 2.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) cyanColor.copy(alpha = 0.20f) else Color(0xFF131A26))
                .border(
                    width = if (isSelected) nullBorderDp else 1.dp,
                    color = if (isSelected) cyanColor else Color(0xFF1E293B),
                    shape = RoundedCornerShape(6.dp)
                )
                .clickable { onSelect() },
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = "Null Camera",
                    tint = cyanColor,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = "3D CAM",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) Color.White else cyanColor
                )
            }
        }

        // Camera Track Bar with keyframe diamonds
        Box {
        Box(
            modifier = Modifier
                .width(trackWidthDp)
                .fillMaxHeight()
                .padding(vertical = 2.dp, horizontal = 1.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) cyanColor.copy(alpha = 0.25f) else Color(0xFF0F1E2E))
                .border(
                    width = if (isSelected) nullBorderDp else 1.dp,
                    color = if (isSelected) cyanColor else Color(0xFF164E63),
                    shape = RoundedCornerShape(6.dp)
                )
                .clickable { onSelect() }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Master 3D Camera (${String.format("%.1f", state.nullCameraZoom)}x)",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
        state.customKeyframesList.filter { it.target == "camera" }.forEach { kf ->
            val x = (kf.timeSecs * (tickWidthPx / density.density)).dp
            Text(
                text = "\u25C6",
                fontSize = 14.sp,
                color = Color.Yellow,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = x - 5.dp)
                    .clickable {
                        onSelect()
                        state.currentTimeSecs = kf.timeSecs
                    }
            )
        }
        }
    }
}
