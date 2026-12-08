package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.theme.LocalAppThemeState
import com.example.util.VideoThumbnailHelper
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class ExoPlayerScrubState(
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackState: Int = Player.STATE_IDLE,
    val isPlaying: Boolean = false,
    val hasMediaItem: Boolean = false
)

data class ScrubFilmstripSlot(
    val slotIndex: Int,
    val timelineSecs: Float,
    val uri: Uri?,
    val mediaType: String,
    val sourceTimeUs: Long
)

fun resolveTimelineScrubDurationSecs(
    exoDurationMs: Long,
    totalProjectDurationSecs: Float,
    maxProjectDurationSecs: Float,
    mainClips: List<TimelineClip>
): Float {
    val clipEnd = mainClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f
    val exoSecs = if (exoDurationMs != C.TIME_UNSET && exoDurationMs > 0L) exoDurationMs / 1000f else 0f
    return when {
        totalProjectDurationSecs > 0.05f -> maxOf(totalProjectDurationSecs, clipEnd)
        clipEnd > 0.05f -> clipEnd
        exoSecs > 0.05f -> exoSecs
        maxProjectDurationSecs > 0.05f -> maxProjectDurationSecs
        else -> 1f
    }
}

fun mapTimelineTimeToClipSourceMs(
    timelineSecs: Float,
    mainClips: List<TimelineClip>,
    fallbackDurationSecs: Float
): Long {
    val clampedT = timelineSecs.coerceIn(0f, fallbackDurationSecs.coerceAtLeast(0.05f))
    val activeClip = mainClips.find { clampedT >= it.startSecs && clampedT <= (it.startSecs + it.durationSecs) }
        ?: mainClips.minByOrNull { kotlin.math.abs(it.startSecs - clampedT) }
    val sourceSecs = if (activeClip != null) {
        ((clampedT - activeClip.startSecs).coerceIn(0f, activeClip.durationSecs) + activeClip.sourceOffsetSecs).coerceAtLeast(0f)
    } else {
        clampedT
    }
    return (sourceSecs * 1000f).roundToLong().coerceAtLeast(0L)
}

fun mapClipSourceMsToTimelineSecs(
    sourcePositionMs: Long,
    clip: TimelineClip?
): Float {
    val srcSecs = (sourcePositionMs.coerceAtLeast(0L)) / 1000f
    return if (clip != null) {
        (srcSecs - clip.sourceOffsetSecs).coerceIn(0f, clip.durationSecs) + clip.startSecs
    } else {
        srcSecs
    }
}

fun computeScrubTimeFromOffsetPx(
    xPx: Float,
    widthPx: Float,
    totalDurationSecs: Float,
    fps: Float = 30f,
    snapToFrame: Boolean = true
): Float {
    val safeW = widthPx.coerceAtLeast(1f)
    val safeDur = totalDurationSecs.coerceAtLeast(0.05f)
    val rawSecs = ((xPx / safeW).coerceIn(0f, 1f)) * safeDur
    if (!snapToFrame) return rawSecs
    val safeFps = fps.coerceIn(10f, 120f)
    val frameDur = 1f / safeFps
    val frameIdx = (rawSecs / frameDur).roundToInt()
    return (frameIdx * frameDur).coerceIn(0f, safeDur)
}

fun stepByFrames(
    currentTimeSecs: Float,
    frameDelta: Int,
    fps: Float = 30f,
    totalDurationSecs: Float
): Float {
    val safeFps = fps.coerceIn(10f, 120f)
    val safeDur = totalDurationSecs.coerceAtLeast(0.05f)
    val frameDur = 1f / safeFps
    val currentFrame = (currentTimeSecs.coerceIn(0f, safeDur) / frameDur).roundToInt()
    val targetFrame = (currentFrame + frameDelta).coerceAtLeast(0)
    return (targetFrame * frameDur).coerceIn(0f, safeDur)
}

fun computeFrameNumber(timeSecs: Float, fps: Float = 30f): Int {
    val safeFps = fps.coerceIn(10f, 120f)
    return (timeSecs.coerceAtLeast(0f) * safeFps).roundToInt().coerceAtLeast(0)
}

fun formatFrameAccurateTimecode(timeSecs: Float, fps: Float = 30f): String {
    val safeT = timeSecs.coerceAtLeast(0f)
    val safeFps = fps.coerceIn(10f, 120f).roundToInt().coerceAtLeast(1)
    val totalFrames = (safeT * safeFps).roundToInt().coerceAtLeast(0)
    val framesPart = totalFrames % safeFps
    val totalWholeSecs = totalFrames / safeFps
    val secsPart = totalWholeSecs % 60
    val minsPart = totalWholeSecs / 60
    return String.format(Locale.US, "%02d:%02d:%02d", minsPart, secsPart, framesPart)
}

fun sampleFilmstripSlots(
    totalDurationSecs: Float,
    mainClips: List<TimelineClip>,
    fallbackUri: Uri?,
    fallbackMediaType: String,
    slotCount: Int
): List<ScrubFilmstripSlot> {
    val count = slotCount.coerceIn(1, 32)
    val dur = totalDurationSecs.coerceAtLeast(0.05f)
    val step = dur / count.toFloat()
    return (0 until count).map { idx ->
        val tSecs = ((idx + 0.5f) * step).coerceIn(0f, dur)
        val clip = mainClips.find { tSecs >= it.startSecs && tSecs <= (it.startSecs + it.durationSecs) }
            ?: mainClips.minByOrNull { kotlin.math.abs(it.startSecs - tSecs) }
        val slotUri = clip?.uri ?: fallbackUri
        val slotType = clip?.mediaType ?: fallbackMediaType
        val localSecs = if (clip != null) {
            ((tSecs - clip.startSecs).coerceIn(0f, clip.durationSecs) + clip.sourceOffsetSecs).coerceAtLeast(0f)
        } else {
            tSecs
        }
        ScrubFilmstripSlot(
            slotIndex = idx,
            timelineSecs = tSecs,
            uri = slotUri,
            mediaType = slotType,
            sourceTimeUs = (localSecs * 1_000_000f).roundToLong().coerceAtLeast(0L)
        )
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun FrameAccurateThumbnailScrubBar(
    state: VideoEditorState,
    mainExoPlayer: ExoPlayer?,
    onShowAddActionSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val themeState = LocalAppThemeState.current
    val isDark = state.isDarkTheme
    val accentColor = themeState.activeGlowColor
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val mutedColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val trackBg = if (isDark) Color(0xFF141824) else Color(0xFFE2E8F0)

    var exoState by remember(mainExoPlayer) {
        mutableStateOf(
            if (mainExoPlayer != null) {
                ExoPlayerScrubState(
                    currentPositionMs = mainExoPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = mainExoPlayer.duration,
                    playbackState = mainExoPlayer.playbackState,
                    isPlaying = mainExoPlayer.isPlaying,
                    hasMediaItem = mainExoPlayer.currentMediaItem != null
                )
            } else {
                ExoPlayerScrubState()
            }
        )
    }

    DisposableEffect(mainExoPlayer) {
        if (mainExoPlayer == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                private fun sync() {
                    exoState = ExoPlayerScrubState(
                        currentPositionMs = mainExoPlayer.currentPosition.coerceAtLeast(0L),
                        durationMs = mainExoPlayer.duration,
                        playbackState = mainExoPlayer.playbackState,
                        isPlaying = mainExoPlayer.isPlaying,
                        hasMediaItem = mainExoPlayer.currentMediaItem != null
                    )
                }

                override fun onPlaybackStateChanged(playbackState: Int) = sync()
                override fun onIsPlayingChanged(isPlaying: Boolean) = sync()
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int
                ) = sync()

                override fun onTimelineChanged(timeline: Timeline, reason: Int) = sync()
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = sync()
            }
            mainExoPlayer.addListener(listener)
            onDispose {
                mainExoPlayer.removeListener(listener)
            }
        }
    }

    LaunchedEffect(mainExoPlayer, exoState.isPlaying, state.isPlaying) {
        if (mainExoPlayer != null && (exoState.isPlaying || state.isPlaying)) {
            while (exoState.isPlaying || state.isPlaying) {
                val livePos = mainExoPlayer.currentPosition.coerceAtLeast(0L)
                val liveDur = mainExoPlayer.duration
                if (livePos != exoState.currentPositionMs || liveDur != exoState.durationMs) {
                    exoState = exoState.copy(
                        currentPositionMs = livePos,
                        durationMs = liveDur,
                        playbackState = mainExoPlayer.playbackState,
                        isPlaying = mainExoPlayer.isPlaying,
                        hasMediaItem = mainExoPlayer.currentMediaItem != null
                    )
                }
                delay(32L)
            }
        }
    }

    val fps = (state.selectedFps.toFloatOrNull() ?: 30f).coerceIn(10f, 120f)
    val totalDurationSecs = resolveTimelineScrubDurationSecs(
        exoDurationMs = exoState.durationMs,
        totalProjectDurationSecs = state.totalProjectDuration,
        maxProjectDurationSecs = state.maxProjectDurationSecs,
        mainClips = state.mainClips
    )

    val activeMainClipAtCurrent = state.mainClips.find {
        state.currentTimeSecs >= it.startSecs && state.currentTimeSecs <= (it.startSecs + it.durationSecs)
    } ?: state.getActiveMainClip()

    val effectiveTimeSecs = if (
        exoState.isPlaying &&
        exoState.hasMediaItem &&
        !state.isScrubbingThumbnailBar &&
        activeMainClipAtCurrent?.mediaType == "Video"
    ) {
        mapClipSourceMsToTimelineSecs(exoState.currentPositionMs, activeMainClipAtCurrent)
    } else {
        state.currentTimeSecs
    }.coerceIn(0f, totalDurationSecs)

    val playheadFraction = (effectiveTimeSecs / totalDurationSecs.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
    val hasVisualSource = state.mainClips.any { it.uri != null || it.mediaType == "Video" || it.mediaType == "Photo" } ||
        (state.mainClips.isEmpty() && state.mainMediaUri != null)

    fun seekExoAndTimelineExact(targetSecs: Float) {
        val clamped = targetSecs.coerceIn(0f, totalDurationSecs)
        state.currentTimeSecs = clamped
        if (mainExoPlayer != null) {
            val targetMs = mapTimelineTimeToClipSourceMs(clamped, state.mainClips, totalDurationSecs)
            try {
                mainExoPlayer.setSeekParameters(SeekParameters.EXACT)
                mainExoPlayer.seekTo(targetMs)
                exoState = exoState.copy(currentPositionMs = targetMs)
            } catch (_: Exception) {
            }
        }
    }

    var isActivelyDragging by remember { mutableStateOf(false) }
    var liveScrubPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var lastFrameSampledKey by remember { mutableLongStateOf(-1L) }

    val activeScrubClip = state.mainClips.find {
        effectiveTimeSecs >= it.startSecs && effectiveTimeSecs <= (it.startSecs + it.durationSecs)
    } ?: activeMainClipAtCurrent
    val activePreviewUri = activeScrubClip?.uri ?: if (state.mainClips.isEmpty()) state.mainMediaUri else null
    val activePreviewMediaType = activeScrubClip?.mediaType ?: if (state.mainClips.isEmpty()) state.mainMediaType else "Video"
    val activePreviewSourceUs = mapTimelineTimeToClipSourceMs(effectiveTimeSecs, state.mainClips, totalDurationSecs) * 1000L

    LaunchedEffect(
        isActivelyDragging,
        activePreviewUri,
        activePreviewMediaType,
        activePreviewSourceUs,
        activeScrubClip?.mediaIdentity,
        hasVisualSource
    ) {
        if (isActivelyDragging && hasVisualSource && activePreviewUri != null && activePreviewMediaType == "Video") {
            val frameBucket = activePreviewSourceUs / 33_333L
            if (frameBucket != lastFrameSampledKey) {
                lastFrameSampledKey = frameBucket
                val frameBmp = VideoThumbnailHelper.getFrameThumbnail(context, activePreviewUri, activePreviewSourceUs)
                if (frameBmp != null) {
                    liveScrubPreviewBitmap = frameBmp
                }
            }
        } else {
            lastFrameSampledKey = -1L
            liveScrubPreviewBitmap = null
        }
    }

    val statusDotColor = when {
        exoState.playbackState == Player.STATE_BUFFERING -> Color(0xFFF59E0B)
        exoState.isPlaying -> Color(0xFF10B981)
        exoState.playbackState == Player.STATE_READY || exoState.hasMediaItem -> accentColor
        else -> mutedColor.copy(alpha = 0.5f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("thumbnail_scrub_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // -1 Frame Step Button
        IconButton(
            onClick = {
                state.isPlaying = false
                mainExoPlayer?.playWhenReady = false
                mainExoPlayer?.pause()
                val stepped = stepByFrames(effectiveTimeSecs, -1, fps, totalDurationSecs)
                seekExoAndTimelineExact(stepped)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            enabled = hasVisualSource || state.hasAnyMedia,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("scrub_prev_frame_button")
        ) {
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = stringResource(R.string.scrub_bar_step_prev_frame),
                tint = if (hasVisualSource || state.hasAnyMedia) accentColor else mutedColor.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
        }

        // Filmstrip Scrubbing Track
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
            contentAlignment = Alignment.Center
        ) {
            val trackWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(48f)
            val slotCount = remember(trackWidthPx) {
                (trackWidthPx / with(density) { 28.dp.toPx() }.coerceAtLeast(24f)).roundToInt().coerceIn(8, 18)
            }
            val filmstripSlots = remember(
                totalDurationSecs,
                state.mainClips,
                state.mainMediaUri,
                state.mainMediaType,
                slotCount
            ) {
                sampleFilmstripSlots(
                    totalDurationSecs = totalDurationSecs,
                    mainClips = state.mainClips,
                    fallbackUri = state.mainMediaUri,
                    fallbackMediaType = state.mainMediaType,
                    slotCount = slotCount
                )
            }

            val cachedThumbnails = remember { mutableStateMapOf<Int, Bitmap>() }
            var lastRequestedKey by remember { mutableStateOf("") }
            val clipIdentitySignature = state.mainClips.joinToString(",") { "${it.id}:${it.mediaIdentity}:${it.uri}" }
            val slotsRequestKey = remember(filmstripSlots, clipIdentitySignature) {
                clipIdentitySignature + "#" + filmstripSlots.joinToString("|") { "${it.slotIndex}:${it.uri}:${it.sourceTimeUs / 50_000L}" }
            }

            LaunchedEffect(slotsRequestKey) {
                if (slotsRequestKey != lastRequestedKey) {
                    lastRequestedKey = slotsRequestKey
                    cachedThumbnails.clear()
                    val videoByUri = filmstripSlots
                        .filter { it.uri != null && it.mediaType == "Video" }
                        .groupBy { it.uri!! }
                    if (videoByUri.isNotEmpty()) {
                        videoByUri.forEach { (uri, group) ->
                            val times = group.map { it.sourceTimeUs }
                            val resultMap = VideoThumbnailHelper.getFrameThumbnailsBatch(
                                context = context,
                                uri = uri,
                                timeUsList = times,
                                targetHeight = 64
                            )
                            if (slotsRequestKey == lastRequestedKey) {
                                group.forEach { slot ->
                                    resultMap[slot.sourceTimeUs]?.let { bmp ->
                                        cachedThumbnails[slot.slotIndex] = bmp
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!hasVisualSource && !state.hasAnyMedia) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(trackBg.copy(alpha = 0.65f))
                        .border(1.dp, mutedColor.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                        .clickable { onShowAddActionSheet() }
                        .testTag("scrub_bar_empty_state"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.scrub_bar_empty_prompt),
                            color = mutedColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                // Floating Live Frame Preview Popup above active playhead during scrub
                if (isActivelyDragging) {
                    val needleX = (playheadFraction * trackWidthPx).roundToInt()
                    val popupWidthPx = with(density) { 88.dp.roundToPx() }
                    val offsetX = (needleX - popupWidthPx / 2).coerceIn(0, (trackWidthPx.roundToInt() - popupWidthPx).coerceAtLeast(0))
                    val popupYOffset = with(density) { (-96).dp.roundToPx() }
                    Popup(
                        alignment = Alignment.TopStart,
                        offset = IntOffset(offsetX, popupYOffset),
                        properties = PopupProperties(focusable = false)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isDark) Color(0xFF0E121D) else Color.White,
                            tonalElevation = 8.dp,
                            shadowElevation = 10.dp,
                            modifier = Modifier
                                .width(88.dp)
                                .border(1.5.dp, accentColor, RoundedCornerShape(10.dp))
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val previewBmp = liveScrubPreviewBitmap
                                    if (previewBmp != null) {
                                        Image(
                                            bitmap = previewBmp.asImageBitmap(),
                                            contentDescription = stringResource(R.string.scrub_bar_preview_frame),
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else if (activePreviewUri != null && activePreviewMediaType == "Photo") {
                                        AsyncImage(
                                            model = activePreviewUri,
                                            contentDescription = stringResource(R.string.scrub_bar_preview_frame),
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Text(
                                            text = "F${computeFrameNumber(effectiveTimeSecs, fps)}",
                                            color = accentColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = formatFrameAccurateTimecode(effectiveTimeSecs, fps),
                                    color = textColor,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "F${computeFrameNumber(effectiveTimeSecs, fps)} • EXACT",
                                    color = accentColor,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pointerInput(totalDurationSecs, fps, state.mainClips, mainExoPlayer) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val wasPlaying = state.isPlaying || (mainExoPlayer?.isPlaying == true)
                                state.isScrubbingThumbnailBar = true
                                isActivelyDragging = true
                                if (wasPlaying) {
                                    state.isPlaying = false
                                    mainExoPlayer?.playWhenReady = false
                                    mainExoPlayer?.pause()
                                }
                                var lastHapticFrame = -1
                                val initialSecs = computeScrubTimeFromOffsetPx(
                                    xPx = down.position.x,
                                    widthPx = size.width.toFloat(),
                                    totalDurationSecs = totalDurationSecs,
                                    fps = fps,
                                    snapToFrame = true
                                )
                                seekExoAndTimelineExact(initialSecs)
                                down.consume()

                                do {
                                    val event = awaitPointerEvent()
                                    val activeChange = event.changes.firstOrNull() ?: break
                                    if (activeChange.pressed) {
                                        val nextSecs = computeScrubTimeFromOffsetPx(
                                            xPx = activeChange.position.x,
                                            widthPx = size.width.toFloat(),
                                            totalDurationSecs = totalDurationSecs,
                                            fps = fps,
                                            snapToFrame = true
                                        )
                                        val nextFrame = computeFrameNumber(nextSecs, fps)
                                        if (nextFrame != lastHapticFrame) {
                                            lastHapticFrame = nextFrame
                                            seekExoAndTimelineExact(nextSecs)
                                        }
                                        activeChange.consume()
                                    }
                                } while (event.changes.any { it.pressed })

                                isActivelyDragging = false
                                state.isScrubbingThumbnailBar = false
                                if (wasPlaying) {
                                    state.isPlaying = true
                                }
                            }
                        }
                        .testTag("scrub_bar_filmstrip_track"),
                    contentAlignment = Alignment.Center
                ) {
                    // Inner visual filmstrip rail
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(trackBg)
                            .border(
                                width = if (isActivelyDragging) 1.5.dp else 1.dp,
                                color = if (isActivelyDragging) accentColor else accentColor.copy(alpha = 0.28f),
                                shape = RoundedCornerShape(8.dp)
                            )
                    ) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            filmstripSlots.forEach { slot ->
                                val bmp = cachedThumbnails[slot.slotIndex]
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                ) {
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else if (slot.uri != null && slot.mediaType == "Photo") {
                                        AsyncImage(
                                            model = slot.uri,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(
                                                            accentColor.copy(alpha = 0.14f),
                                                            trackBg
                                                        )
                                                    )
                                                )
                                        )
                                    }
                                }
                            }
                        }

                        // Subtle vignette + keyframe ticks + glowing playhead needle
                        val keyframeTimes = remember(state.customKeyframesList) {
                            state.customKeyframesList.map { it.timeSecs }.distinct()
                        }
                        val diamondPath = remember { Path() }
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Subtle vertical frame divider ticks
                            val tickCount = slotCount
                            for (t in 1 until tickCount) {
                                val tx = (t.toFloat() / tickCount.toFloat()) * size.width
                                drawLine(
                                    color = Color.Black.copy(alpha = 0.35f),
                                    start = Offset(tx, 0f),
                                    end = Offset(tx, size.height),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }

                            // Dimmed unplayed future half slightly so current scrub spot pops
                            val needleX = (playheadFraction * size.width).coerceIn(1f, size.width - 1f)
                            if (needleX < size.width - 1f) {
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.22f),
                                    topLeft = Offset(needleX, 0f),
                                    size = androidx.compose.ui.geometry.Size(size.width - needleX, size.height)
                                )
                            }

                            // Keyframe diamonds along the bottom edge of the scrub strip
                            keyframeTimes.forEach { kfTime ->
                                val kfFrac = (kfTime / totalDurationSecs.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
                                val kx = kfFrac * size.width
                                val ky = size.height - 4.dp.toPx()
                                val r = 2.6.dp.toPx()
                                diamondPath.reset()
                                diamondPath.moveTo(kx, ky - r)
                                diamondPath.lineTo(kx + r, ky)
                                diamondPath.lineTo(kx, ky + r)
                                diamondPath.lineTo(kx - r, ky)
                                diamondPath.close()
                                drawPath(diamondPath, color = Color(0xFFF59E0B))
                            }

                            // Glowing Playhead Needle
                            drawLine(
                                color = accentColor.copy(alpha = 0.45f),
                                start = Offset(needleX, 0f),
                                end = Offset(needleX, size.height),
                                strokeWidth = 5.dp.toPx()
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(needleX, 0f),
                                end = Offset(needleX, size.height),
                                strokeWidth = 2.dp.toPx()
                            )
                            drawCircle(
                                color = accentColor,
                                radius = 4.dp.toPx(),
                                center = Offset(needleX, 4.dp.toPx())
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 2.dp.toPx(),
                                center = Offset(needleX, 4.dp.toPx())
                            )
                        }
                    }
                }
            }
        }

        // Compact SMPTE MM:SS:FF + Media3 ExoPlayer state indicator
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .testTag("scrub_bar_timecode_label")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Text(
                    text = formatFrameAccurateTimecode(effectiveTimeSecs, fps),
                    color = textColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "F${computeFrameNumber(effectiveTimeSecs, fps)}",
                color = accentColor,
                fontSize = 8.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // +1 Frame Step Button
        IconButton(
            onClick = {
                state.isPlaying = false
                mainExoPlayer?.playWhenReady = false
                mainExoPlayer?.pause()
                val stepped = stepByFrames(effectiveTimeSecs, +1, fps, totalDurationSecs)
                seekExoAndTimelineExact(stepped)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            enabled = hasVisualSource || state.hasAnyMedia,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("scrub_next_frame_button")
        ) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = stringResource(R.string.scrub_bar_step_next_frame),
                tint = if (hasVisualSource || state.hasAnyMedia) accentColor else mutedColor.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
