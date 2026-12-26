package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Undo
import com.example.ui.theme.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.ceil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun EditorTimelineSequencer(
    state: VideoEditorState,
    onSaveHistory: (String) -> Unit,
    onPerformSplit: () -> Unit,
    onPerformDelete: () -> Unit,
    onPerformUndo: () -> Unit,
    onPerformRedo: () -> Unit,
    onLaunchMainMedia: () -> Unit,
    onLaunchOverlayMedia: () -> Unit,
    onLaunchAudioMedia: () -> Unit,
    onMoveClipToTrack: ((clipId: String, fromTrack: String, toTrack: String, newStartSecs: Float) -> Unit)? = null,
    onAutoScrollTimeline: ((Float) -> Unit)? = null,
    onTrackDragStart: ((String) -> Unit)? = null,
    onTrackDrag: ((String, Float) -> Unit)? = null,
    onTrackDragEnd: ((String) -> Unit)? = null,
    onShowCanvasRatioDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = state.isDarkTheme
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val timelineScale = com.example.astra.PreviewPolicy.zoom(
        state.timelineZoomScale, state.totalProjectDuration, density.density
    )
    val tickWidthPx = with(density) { (110 * timelineScale).dp.toPx() }
    var activeDraggingTrack by remember { mutableStateOf<String?>(null) }
    var isScrubbingPlayhead by remember { mutableStateOf(false) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // 1 & 2. Synchronize timeline scroll position with currentTimeSecs cleanly without restarting LaunchedEffect every frame
    LaunchedEffect(tickWidthPx) {
        snapshotFlow { Pair(state.currentTimeSecs, state.isPlaying) }
            .distinctUntilChanged()
            .collect { (curSecs, playing) ->
                if (tickWidthPx <= 0f) return@collect
                val targetScroll = (curSecs * tickWidthPx).roundToInt().coerceAtLeast(0)
                if (playing) {
                    if (kotlin.math.abs(state.timelineScrollState.value - targetScroll) > 1) {
                        isProgrammaticScroll = true
                        try {
                            state.timelineScrollState.scrollTo(targetScroll)
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                } else if (!state.timelineScrollState.isScrollInProgress && !isScrubbingPlayhead && activeDraggingTrack == null && state.activeDraggingClipId == null) {
                    if (kotlin.math.abs(state.timelineScrollState.value - targetScroll) > 0) {
                        isProgrammaticScroll = true
                        try {
                            state.timelineScrollState.scrollTo(targetScroll)
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                }
            }
    }

    // 3. Fluidly synchronize currentTimeSecs continuously when user scrolls or scrubs timeline
    LaunchedEffect(tickWidthPx) {
        snapshotFlow { state.timelineScrollState.value }
            .collect { scrollVal ->
                if (state.timelineScrollState.isScrollInProgress && !isProgrammaticScroll && !state.isPlaying && activeDraggingTrack == null && state.activeDraggingClipId == null && tickWidthPx > 0f) {
                    val calculatedSecs = (scrollVal / tickWidthPx).coerceAtLeast(0f)
                    val maxClipEnd = listOf(
                        state.mainClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                        state.overlayClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                        state.audioClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                        state.textClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                        state.effectClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                        state.adjustmentClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f
                    ).maxOrNull() ?: 0f
                    val maxDur = maxOf(maxClipEnd + 120f, state.currentTimeSecs + 120f, state.totalProjectDuration + 60f, state.maxProjectDurationSecs, 300f)
                    val clampedSecs = calculatedSecs.coerceIn(0f, maxDur)
                    if (kotlin.math.abs(state.currentTimeSecs - clampedSecs) > 0.002f) {
                        state.currentTimeSecs = clampedSecs
                    }
                }
            }
    }

    val themeState = LocalAppThemeState.current
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFFACB3BC) else Color(0xFF334155)
    val iconBtnTint = themeState.activeGlowColor
    val playBtnBg = themeState.activeGlowColor
    val playBtnTint = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White

    Column(modifier = modifier.fillMaxWidth()) {
        var showResetAllConfirmDialog by remember { mutableStateOf(false) }

        // Horizontally scrollable professional control bar with all playback, editing & reset tools
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Isolated SMPTE timecode ticker so 60fps playback only recomposes this badge
            TimelineTimecodeBadge(state = state, isDark = isDark)

            // Quick interactive timeline zoom indicator & reset badge
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isDark) Color(0xFF1E212B) else Color(0xFFE2E8F0))
                    .border(1.dp, if (isDark) Color(0xFF2C3140) else Color(0xFFCBD5E1), RoundedCornerShape(6.dp))
                    .clickable {
                        state.timelineZoomScale = when {
                            state.timelineZoomScale < 0.75f -> 1.0f
                            state.timelineZoomScale < 1.25f -> 1.5f
                            else -> 0.5f
                        }
                        state.alertToastMessage = "Zoom: ${(state.timelineZoomScale * 100).toInt()}%"
                        state.showToastNotification = true
                    }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${(state.timelineZoomScale * 100).toInt()}%",
                    color = themeState.activeGlowColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Play/Pause button
            IconButton(
                onClick = { state.togglePlayPause() },
                modifier = Modifier
                    .size(30.dp)
                    .enchantedGlow(
                        glowColor = themeState.activeGlowColor,
                        radius = 8.dp,
                        enabled = themeState.isGlowEnabled
                    )
                    .background(playBtnBg, CircleShape)
                    .testTag("play_pause_button")
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play Control",
                    tint = playBtnTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Undo action
            IconButton(
                onClick = onPerformUndo,
                modifier = Modifier.size(26.dp).testTag("undo_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Undo,
                    contentDescription = "Undo",
                    tint = if (state.undoStack.isNotEmpty()) iconBtnTint else iconBtnTint.copy(alpha = 0.35f),
                    modifier = Modifier.size(16.dp)
                )
            }

            // Redo action
            IconButton(
                onClick = onPerformRedo,
                modifier = Modifier.size(26.dp).testTag("redo_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Redo,
                    contentDescription = "Redo",
                    tint = if (state.redoStack.isNotEmpty()) iconBtnTint else iconBtnTint.copy(alpha = 0.35f),
                    modifier = Modifier.size(16.dp)
                )
            }

            // Jump Previous Keyframe / Marker (<)
            val isLayerSelected = state.selectedTrackType != null || state.selectedClipId != null

            IconButton(
                onClick = { if (isLayerSelected) state.jumpToPreviousKeyframe() else state.jumpPrevious() },
                modifier = Modifier
                    .size(26.dp)
                    .testTag("jump_prev_keyframe_button")
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronLeft,
                    contentDescription = "Previous Point / Keyframe",
                    tint = iconBtnTint,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Isolated Keyframe Add / Remove diamond button
            TimelineQuickKeyframeButton(state = state)

            // Jump Next Keyframe / Marker (>)
            IconButton(
                onClick = { if (isLayerSelected) state.jumpToNextKeyframe() else state.jumpNext() },
                modifier = Modifier
                    .size(26.dp)
                    .testTag("jump_next_keyframe_button")
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Next Point / Keyframe",
                    tint = iconBtnTint,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Quick Split action
            IconButton(
                onClick = onPerformSplit,
                modifier = Modifier.size(26.dp).testTag("quick_split_button")
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCut,
                    contentDescription = "Split / Cut Clip",
                    tint = iconBtnTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Delete action (Deletes selected clip, Camera / Null layer, or track)
            IconButton(
                onClick = onPerformDelete,
                modifier = Modifier.size(26.dp).testTag("quick_delete_button")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete Selected Clip or Layer",
                    tint = if (state.selectedClipId != null || state.selectedTrackType != null || state.hasNullLayer) Color(0xFFEF4444) else iconBtnTint,
                    modifier = Modifier.size(17.dp)
                )
            }

            // Format / Canvas Ratio Trigger
            IconButton(
                onClick = onShowCanvasRatioDialog,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AspectRatio,
                    contentDescription = "Format Trigger",
                    tint = iconBtnTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            // 50% / 100% Track Height Scale Toggle
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (state.trackHeightScale <= 0.6f) themeState.activeGlowColor.copy(alpha = 0.25f) else Color.Transparent)
                    .border(
                        width = 1.dp,
                        color = if (state.trackHeightScale <= 0.6f) themeState.activeGlowColor else iconBtnTint.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(4.dp)
                    )
                    .clickable { state.toggleTrackHeightScale() }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (state.trackHeightScale <= 0.6f) "50%" else "100%",
                    color = if (state.trackHeightScale <= 0.6f) themeState.activeGlowColor else iconBtnTint,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Layer Reorder Up
            IconButton(
                onClick = {
                    state.swapLayerUp()
                },
                modifier = Modifier.size(26.dp).testTag("move_layer_up_button")
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = "Move Layer Up",
                    tint = iconBtnTint,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Layer Reorder Down
            IconButton(
                onClick = {
                    state.swapLayerDown()
                },
                modifier = Modifier.size(26.dp).testTag("move_layer_down_button")
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Move Layer Down",
                    tint = iconBtnTint,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Lock / Unlock Selected Track
            IconButton(
                onClick = {
                    val target = state.selectedTrackType ?: "main"
                    val isLocked = state.lockedTracks.contains(target)
                    state.lockedTracks = if (isLocked) {
                        state.lockedTracks - target
                    } else {
                        state.lockedTracks + target
                    }
                    state.alertToastMessage = if (!isLocked) "Locked ${target.uppercase()} track edits" else "Unlocked ${target.uppercase()} track"
                    state.showToastNotification = true
                },
                modifier = Modifier.size(26.dp)
            ) {
                val target = state.selectedTrackType ?: "main"
                val isLocked = state.lockedTracks.contains(target)
                Icon(
                    imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = "Lock / Unlock Track",
                    tint = if (isLocked) Color(0xFFFFB749) else iconBtnTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Reset Transforms of current selected layer
            IconButton(
                onClick = {
                    val target = state.selectedTrackType ?: "main"
                    onSaveHistory("Reset Transforms")
                    if (target == "main") {
                        state.positionX = 0f
                        state.positionY = 0f
                        state.mainMediaScale = 1.0f
                        state.positionZRotation = 0f
                        state.isMainFlippedH = false
                        state.isMainFlippedV = false
                    } else if (target == "overlay") {
                        state.overlayPositionX = 0f
                        state.overlayPositionY = 0f
                        state.overlayScale = 1.0f
                        state.overlayRotation = 0f
                        state.isOverlayFlippedH = false
                        state.isOverlayFlippedV = false
                    }
                    state.alertToastMessage = "Reset transforms for ${target.uppercase()} track"
                    state.showToastNotification = true
                },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Replay,
                    contentDescription = "Reset Layer Transforms",
                    tint = iconBtnTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Full Project Reset Button (Sleek professional Cinema Gold styling, non-alarming)
            IconButton(
                onClick = {
                    state.showResetConfirmationDialog = true
                },
                modifier = Modifier.size(26.dp).testTag("reset_project_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isDark) Color(0xFF282B2F) else Color(0xFFF1F5F9))
                        .border(1.dp, if (isDark) BorderDark else BorderLight, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = "Reset Project",
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Active Layer Name Banner above Timeline Tracks in Editing Core
        val activeLayerTitle = when (state.selectedTrackType) {
            "main" -> "MAIN VIDEO LAYER"
            "overlay" -> "OVERLAY PIP LAYER"
            "audio" -> "AUDIO SYNC LAYER"
            "text" -> "TITLE & SUBTITLE LAYER"
            "effect" -> "DYNAMIC EFFECTS LAYER"
            "null_layer" -> "NULL CAMERA LAYER"
            else -> "SEQUENCE TIMELINE • ALL LAYERS"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(themeState.activeGlowColor)
                )
                Text(
                    text = activeLayerTitle,
                    color = themeState.activeGlowColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (state.isTrackingProcessing || state.isChromaBaking || state.isCutoutBaking) {
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.isCutoutBaking) {
                        Row(
                            modifier = Modifier.testTag("background_cutout_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "BG Cutout ${state.cutoutProcessedFrames}/${state.cutoutTotalFrames.coerceAtLeast(1)} fr",
                                color = Color(0xFFFACC15),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("background_cutout_progress_text")
                            )
                            LinearProgressIndicator(
                                progress = { (state.cutoutProgressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = Color(0xFFFACC15),
                                trackColor = if (isDark) Color(0xFF26263A) else Color(0xFFCBD5E1)
                            )
                            Text(
                                text = "View",
                                color = themeState.activeGlowColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_cutout_open_button")
                                    .clickable {
                                        state.isCutoutMinimizedInBackground = false
                                        state.activeToolSetting = "Cutout"
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                            Text(
                                text = "Cancel",
                                color = Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_cutout_cancel_button")
                                    .clickable {
                                        state.cancelCutoutBake(deleteCachedFrames = true, showNotification = true)
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (state.isChromaBaking) {
                        Row(
                            modifier = Modifier.testTag("background_chroma_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "BG Chroma ${state.chromaProcessedFrames}/${state.chromaTotalFrames.coerceAtLeast(1)} fr",
                                color = Color(0xFFA78BFA),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("background_chroma_progress_text")
                            )
                            LinearProgressIndicator(
                                progress = { (state.chromaProgressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = Color(0xFFA78BFA),
                                trackColor = if (isDark) Color(0xFF26263A) else Color(0xFFCBD5E1)
                            )
                            Text(
                                text = "View",
                                color = themeState.activeGlowColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_chroma_open_button")
                                    .clickable {
                                        state.isChromaMinimizedInBackground = false
                                        state.activeToolSetting = "Chroma Key"
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                            Text(
                                text = "Cancel",
                                color = Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_chroma_cancel_button")
                                    .clickable {
                                        state.cancelChromaKeyBake(deleteCachedFrames = true, showNotification = true)
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (state.isTrackingProcessing) {
                        Row(
                            modifier = Modifier
                                .testTag("background_tracking_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "BG Track ${state.motionTrackProgress.toInt()}% • ${state.customKeyframesList.size} KF",
                                color = Color(0xFF25F4EE),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("background_tracking_progress_text")
                            )
                            LinearProgressIndicator(
                                progress = { (state.motionTrackProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = Color(0xFF25F4EE),
                                trackColor = if (isDark) Color(0xFF26263A) else Color(0xFFCBD5E1)
                            )
                            Text(
                                text = "View",
                                color = themeState.activeGlowColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_tracking_open_button")
                                    .clickable {
                                        state.isMotionTrackMinimizedInBackground = false
                                        state.activeToolSetting = "Motion Track"
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                            Text(
                                text = "Cancel",
                                color = Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .testTag("background_tracking_cancel_button")
                                    .clickable {
                                        state.cancelMotionTracking()
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            } else if (state.selectedTrackType != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ACTIVE LAYER",
                    color = themeState.activeGlowColor,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(themeState.activeGlowColor.copy(alpha = 0.15f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // Multi-track Sequencer (Vertically and Horizontally Scrollable)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .padding(vertical = 0.dp)
        ) {
            val sequencerContainerHeight = 175.dp
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(sequencerContainerHeight)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.size >= 2 && state.activeDraggingClipId == null) {
                                    val p0 = event.changes[0]
                                    val p1 = event.changes[1]
                                    val currDx = abs(p0.position.x - p1.position.x)
                                    val prevDx = abs(p0.previousPosition.x - p1.previousPosition.x)

                                    // Two-finger Horizontal Pinch/Spread: Adjust timeline horizontal time zoom
                                    if (prevDx > 15f && currDx > 15f) {
                                        val ratioX = currDx / prevDx
                                        if (abs(ratioX - 1f) > 0.008f) {
                                            state.timelineZoomScale = (state.timelineZoomScale * ratioX).coerceIn(0.25f, 3.5f)
                                            p0.consume()
                                            p1.consume()
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                // Dynamic professional track heights - scaleable to 50% compact mode
                val scale = state.trackHeightScale.coerceIn(0.45f, 1.2f)
                val dynamicTrackHeight = (36 * scale).dp.coerceAtLeast(18.dp)
                val dynamicAudioTrackHeight = (32 * scale).dp.coerceAtLeast(16.dp)
                val dynamicTextTrackHeight = (30 * scale).dp.coerceAtLeast(15.dp)
                val halfWidth = maxWidth / 2
                val viewportWidthPx = with(density) { maxWidth.toPx() }
                val timelineTracksVerticalScrollState = rememberScrollState()
                val effectiveMaxSecs by remember {
                    derivedStateOf {
                        val maxClipEnd = listOf(
                            state.mainClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                            state.overlayClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                            state.audioClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                            state.textClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                            state.effectClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f,
                            state.adjustmentClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f
                        ).maxOrNull() ?: 0f
                        val quantizedPlayhead = ceil((state.currentTimeSecs + 15f) / 5f) * 5f
                        maxOf(maxClipEnd + 20f, quantizedPlayhead, state.totalProjectDuration + 10f, 30f)
                    }
                }

                fun splitClipsToLanes(clips: List<TimelineClip>): List<List<TimelineClip>> {
                    if (clips.isEmpty()) return listOf(emptyList())
                    val maxLane = (clips.maxOfOrNull { it.laneIndex } ?: 0).coerceAtLeast(0)
                    val lanes = MutableList(maxLane + 1) { mutableListOf<TimelineClip>() }
                    for (clip in clips.sortedBy { it.startSecs }) {
                        val targetLane = clip.laneIndex.coerceIn(0, maxLane)
                        lanes[targetLane].add(clip)
                    }
                    return lanes.map { it.toList() }.ifEmpty { listOf(emptyList()) }
                }

                val overlayLanes = splitClipsToLanes(state.overlayClips)
                val audioLanes = splitClipsToLanes(state.audioClips)
                val effectLanes = if (state.effectClips.isEmpty()) emptyList() else splitClipsToLanes(state.effectClips)
                val textLanes = if (state.textClips.isEmpty()) {
                    if (state.hasTextLayer) listOf(emptyList()) else emptyList()
                } else {
                    splitClipsToLanes(state.textClips)
                }

                // Multi-track Horizontal Scroll Row
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Press) {
                                        if (state.isPlaying) {
                                            state.isPlaying = false
                                        }
                                    }
                                }
                            }
                        }
                        .horizontalScroll(state.timelineScrollState, enabled = activeDraggingTrack == null && state.activeDraggingClipId == null),
                    verticalAlignment = Alignment.Top
                ) {
                    val trackStartPadding = 20.dp
                    Spacer(modifier = Modifier.width((halfWidth - trackStartPadding).coerceAtLeast(0.dp)))

                    // Container holding all stacked layers and checkpoint vertical markers
                    Box(
                        modifier = Modifier
                            .width((effectiveMaxSecs * 110 * timelineScale).dp + trackStartPadding)
                            .fillMaxHeight()
                    ) {
                        // Unified column holding all stacked layers - completely fluid vertical scroll without gesture blockage
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(timelineTracksVerticalScrollState, enabled = activeDraggingTrack == null)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    state.selectedTrackType = null
                                    state.selectedClipId = null
                                },
                            verticalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                        // Single-Canvas viewport-culled timeline ruler ticks
                        val rulerTextMeasurer = rememberTextMeasurer()
                        val rulerLabelStyle = remember(textColor) {
                            TextStyle(
                                color = textColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = trackStartPadding, top = 2.dp, bottom = 2.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .pointerInput(tickWidthPx, effectiveMaxSecs) {
                                        detectTapGestures { offset ->
                                            if (state.isPlaying) state.isPlaying = false
                                            if (tickWidthPx > 0f) {
                                                val clickedSec = (offset.x / tickWidthPx).coerceIn(0f, effectiveMaxSecs)
                                                state.currentTimeSecs = clickedSec
                                            }
                                        }
                                    }
                            ) {
                                if (tickWidthPx <= 0f) return@Canvas
                                val scrollPx = state.timelineScrollState.value.toFloat()
                                val maxSecInt = effectiveMaxSecs.toInt()
                                val firstVisibleSec = (((scrollPx - viewportWidthPx) / tickWidthPx).toInt() - 1).coerceAtLeast(0)
                                val lastVisibleSec = (((scrollPx + viewportWidthPx) / tickWidthPx).toInt() + 2).coerceAtMost(maxSecInt)
                                val zoom = state.timelineZoomScale
                                val majorWidthPx = 2.dp.toPx()
                                val majorHeightPx = 8.dp.toPx()
                                val minorWidthPx = 1.dp.toPx()
                                val minorHeightPx = 4.dp.toPx()
                                val minorColor = subTextColor.copy(alpha = 0.5f)
                                val subStepPx = tickWidthPx / 4f
                                val tickBottomY = size.height

                                for (time in firstVisibleSec..lastVisibleSec) {
                                    val xBase = time * tickWidthPx
                                    val showTickLabel = when {
                                        zoom < 0.35f -> (time % 5 == 0)
                                        zoom < 0.65f -> (time % 2 == 0)
                                        else -> true
                                    }
                                    if (showTickLabel) {
                                        drawText(
                                            textMeasurer = rulerTextMeasurer,
                                            text = "${time}s",
                                            topLeft = Offset(xBase, 0f),
                                            style = rulerLabelStyle
                                        )
                                    }
                                    drawLine(
                                        color = subTextColor,
                                        start = Offset(xBase + majorWidthPx * 0.5f, tickBottomY - majorHeightPx),
                                        end = Offset(xBase + majorWidthPx * 0.5f, tickBottomY),
                                        strokeWidth = majorWidthPx
                                    )
                                    if (time < maxSecInt) {
                                        for (sub in 1..4) {
                                            val sx = xBase + sub * subStepPx
                                            drawLine(
                                                color = minorColor,
                                                start = Offset(sx, tickBottomY - minorHeightPx),
                                                end = Offset(sx, tickBottomY),
                                                strokeWidth = minorWidthPx
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Multi-clip track rows supporting independent per-layer Up/Down ordering
                        data class TimelineRenderEntry(
                            val key: String,
                            val trackType: String,
                            val laneIndex: Int,
                            val clips: List<TimelineClip>
                        )
                        val timelineRenderEntries = remember(
                            state.layerOrder,
                            state.hasCustomPerLayerOrder,
                            state.trackOrder,
                            state.mainClips,
                            state.overlayClips,
                            state.audioClips,
                            state.textClips,
                            state.effectClips,
                            state.adjustmentClips,
                            state.hasNullLayer,
                            state.hasTextLayer,
                            state.mainMediaUri,
                            state.overlayMediaUri
                        ) {
                            val entries = mutableListOf<TimelineRenderEntry>()
                            val orderedTokens = state.getOrderedLayerTokens()
                            val representedTypes = mutableSetOf<String>()

                            for (tok in orderedTokens) {
                                when {
                                    tok == "null_layer" -> {
                                        representedTypes.add("null_layer")
                                        entries.add(TimelineRenderEntry("null_layer", "null_layer", 0, emptyList()))
                                    }
                                    tok == "legacy:main" -> {
                                        representedTypes.add("main")
                                        entries.add(TimelineRenderEntry("legacy:main", "main", 0, emptyList()))
                                    }
                                    tok == "legacy:overlay" -> {
                                        representedTypes.add("overlay")
                                        entries.add(TimelineRenderEntry("legacy:overlay", "overlay", 0, emptyList()))
                                    }
                                    tok == "legacy:text" -> {
                                        representedTypes.add("text")
                                        entries.add(TimelineRenderEntry("legacy:text", "text", 0, emptyList()))
                                    }
                                    tok.startsWith("clip:") -> {
                                        val clip = state.resolveClipByLayerToken(tok) ?: continue
                                        val tType = clip.trackType.lowercase()
                                        representedTypes.add(tType)
                                        val prev = entries.lastOrNull()
                                        val overlapsPrev = prev != null && prev.clips.any {
                                            clip.startSecs < it.startSecs + it.durationSecs - 0.01f &&
                                                clip.startSecs + clip.durationSecs > it.startSecs + 0.01f
                                        }
                                        if (prev != null && prev.trackType == tType && prev.laneIndex == clip.laneIndex && prev.clips.isNotEmpty() && !overlapsPrev) {
                                            entries[entries.lastIndex] = prev.copy(
                                                clips = (prev.clips + clip).sortedBy { it.startSecs }
                                            )
                                        } else {
                                            entries.add(
                                                TimelineRenderEntry(
                                                    key = tok,
                                                    trackType = tType,
                                                    laneIndex = clip.laneIndex,
                                                    clips = listOf(clip)
                                                )
                                            )
                                        }
                                    }
                                }
                            }

                            // Keep empty placeholder rows for core tracks so users can tap "+" or drop onto them
                            for (fallbackTrack in state.trackOrder) {
                                val tKey = fallbackTrack.lowercase()
                                if (tKey in listOf("main", "overlay", "audio") && tKey !in representedTypes) {
                                    val emptyEntry = TimelineRenderEntry("empty:$tKey", tKey, 0, emptyList())
                                    if (tKey == "audio") {
                                        entries.add(emptyEntry)
                                    } else {
                                        val audioIdx = entries.indexOfFirst { it.trackType == "audio" }
                                        if (audioIdx != -1) entries.add(audioIdx, emptyEntry) else entries.add(emptyEntry)
                                    }
                                    representedTypes.add(tKey)
                                }
                            }
                            entries
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 0.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            timelineRenderEntries.forEach { entry ->
                                key(entry.key) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .zIndex(if (activeDraggingTrack == entry.trackType) 100f else 1f)
                                    ) {
                                    when (entry.trackType) {
                                        "main" -> {
                                            VideoClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "main") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("main", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("main", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration, newSourceOffset ->
                                                    state.clearToolSession()
                                                    state.mainClips = state.mainClips.map {
                                                        if (it.id == clipId) {
                                                            val safeOffset = newSourceOffset.coerceAtLeast(0f)
                                                            val maxDur = if (it.mediaType != "Photo" && it.originalDurationSecs > 0f) {
                                                                (it.originalDurationSecs - safeOffset).coerceAtLeast(0.2f)
                                                            } else {
                                                                newDuration
                                                            }
                                                            val trimmed = it.copy(
                                                                startSecs = newStart,
                                                                durationSecs = newDuration.coerceIn(0.2f, maxDur),
                                                                sourceOffsetSecs = safeOffset
                                                            )
                                                            if (it.aiCutoutEnabled) {
                                                                state.inheritBakedCutoutSlice(sourceClip = it, destClip = trimmed)
                                                            }
                                                            trimmed
                                                        } else it
                                                    }
                                                    if (state.totalProjectDuration > 0f && state.currentTimeSecs > state.totalProjectDuration) {
                                                        state.currentTimeSecs = state.totalProjectDuration.coerceAtLeast(0f)
                                                    }
                                                },
                                                onUploadClick = onLaunchMainMedia,
                                                onMoveToTrack = onMoveClipToTrack,
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                keyframes = state.customKeyframesList,
                                                currentTimeSecsProvider = { state.currentTimeSecs },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "audio" -> {
                                            AudioClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "audio") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicAudioTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("audio", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("audio", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration, newSourceOffset ->
                                                    state.audioClips = state.audioClips.map {
                                                        if (it.id == clipId) {
                                                            val maxDur = if (it.originalDurationSecs > 0f) {
                                                                (it.originalDurationSecs - newSourceOffset).coerceAtLeast(0.3f)
                                                            } else {
                                                                newDuration
                                                            }
                                                            it.copy(
                                                                startSecs = newStart,
                                                                durationSecs = newDuration.coerceIn(0.3f, maxDur),
                                                                sourceOffsetSecs = newSourceOffset.coerceAtLeast(0f)
                                                            )
                                                        } else it
                                                    }
                                                },
                                                onUploadClick = onLaunchAudioMedia,
                                                onMoveToTrack = onMoveClipToTrack,
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                keyframes = state.customKeyframesList,
                                                currentTimeSecsProvider = { state.currentTimeSecs },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "overlay" -> {
                                            OverlayClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "overlay") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("overlay", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("overlay", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration, newSourceOffset ->
                                                    state.overlayClips = state.overlayClips.map {
                                                        if (it.id == clipId) {
                                                            val safeOffset = newSourceOffset.coerceAtLeast(0f)
                                                            val maxDur = if (it.mediaType != "Photo" && it.originalDurationSecs > 0f) {
                                                                (it.originalDurationSecs - safeOffset).coerceAtLeast(0.3f)
                                                            } else {
                                                                newDuration
                                                            }
                                                            val trimmed = it.copy(
                                                                startSecs = newStart,
                                                                durationSecs = newDuration.coerceIn(0.3f, maxDur),
                                                                sourceOffsetSecs = safeOffset
                                                            )
                                                            if (it.aiCutoutEnabled) {
                                                                state.inheritBakedCutoutSlice(sourceClip = it, destClip = trimmed)
                                                            }
                                                            trimmed
                                                        } else it
                                                    }
                                                },
                                                onUploadClick = onLaunchOverlayMedia,
                                                onMoveToTrack = onMoveClipToTrack,
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                keyframes = state.customKeyframesList,
                                                currentTimeSecsProvider = { state.currentTimeSecs },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "text" -> {
                                            TextClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "text") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicTextTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("text", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("text", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration, _ ->
                                                    state.textClips = state.textClips.map {
                                                        if (it.id == clipId) it.copy(
                                                            startSecs = newStart,
                                                            durationSecs = newDuration.coerceAtLeast(0.3f)
                                                        ) else it
                                                    }
                                                },
                                                onAddTextClick = {
                                                    state.addNewTextLayer()
                                                },
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                keyframes = state.customKeyframesList,
                                                currentTimeSecsProvider = { state.currentTimeSecs },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "effect" -> {
                                            OverlayClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "effect") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicTextTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("effect", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("effect", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration, _ ->
                                                    state.effectClips = state.effectClips.map {
                                                        if (it.id == clipId) it.copy(
                                                            startSecs = newStart,
                                                            durationSecs = newDuration.coerceAtLeast(0.3f)
                                                        ) else it
                                                    }
                                                },
                                                onUploadClick = { },
                                                onMoveToTrack = onMoveClipToTrack,
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                keyframes = state.customKeyframesList,
                                                currentTimeSecsProvider = { state.currentTimeSecs },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "adjustment" -> {
                                            AdjustmentClipsTrackRow(
                                                clips = entry.clips,
                                                selectedClipId = if (state.selectedTrackType == "adjustment") state.selectedClipId else null,
                                                selectedTrackType = state.selectedTrackType,
                                                tickWidthPx = tickWidthPx,
                                                trackHeight = dynamicTextTrackHeight,
                                                isDark = isDark,
                                                state = state,
                                                onSelectClip = { clip ->
                                                    state.selectClip("adjustment", clip.id)
                                                },
                                                onMoveClip = { clipId, newStart ->
                                                    state.updateClipStart("adjustment", clipId, newStart)
                                                },
                                                onTrimClip = { clipId, newStart, newDuration ->
                                                    state.adjustmentClips = state.adjustmentClips.map {
                                                        if (it.id == clipId) it.copy(
                                                            startSecs = newStart,
                                                            durationSecs = newDuration.coerceAtLeast(0.3f)
                                                        ) else it
                                                    }
                                                },
                                                onAutoScrollTimeline = onAutoScrollTimeline,
                                                onTrackDragStart = { t ->
                                                    activeDraggingTrack = t
                                                    onTrackDragStart?.invoke(t)
                                                },
                                                onTrackDrag = onTrackDrag,
                                                onTrackDragEnd = { t ->
                                                    activeDraggingTrack = null
                                                    state.activeDraggingClipId = null
                                                    state.activeDraggingTrackType = null
                                                    onTrackDragEnd?.invoke(t)
                                                },
                                                startPadding = trackStartPadding
                                            )
                                        }
                                        "null_layer" -> {
                                            if (state.hasNullLayer) {
                                                Box(modifier = Modifier.padding(start = trackStartPadding)) {
                                                    NullCameraTrackRow(
                                                        tickWidthPx = tickWidthPx,
                                                        isDark = isDark,
                                                        isSelected = state.selectedTrackType == "null_layer",
                                                        durationSecs = state.totalProjectDuration.coerceAtLeast(state.maxProjectDurationSecs),
                                                        trackHeight = dynamicTextTrackHeight,
                                                        state = state,
                                                        onSelect = {
                                                            state.selectedTrackType = "null_layer"
                                                            state.selectedClipId = null
                                                            state.activeToolSetting = "Camera"
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }

                    // Green Checkpoint vertical overlay lines
                    state.checkpoints.forEach { cpSecs ->
                        val xOffset = trackStartPadding + (cpSecs * (tickWidthPx / density.density)).dp
                        Box(
                            modifier = Modifier
                                .offset(x = xOffset - 10.dp)
                                .fillMaxHeight()
                                .width(20.dp)
                                .zIndex(50f),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            // Green top dot marker (tappable to remove checkpoint)
                            Box(
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(18.dp)
                                    .pointerInput(cpSecs) {
                                        detectTapGestures(
                                            onTap = {
                                                state.removeCheckpoint(cpSecs)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF10B981))
                                )
                            }
                            // Green thin vertical checkpoint line (pure visual decoration, not intercepting touch)
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(1.5.dp)
                                    .padding(top = 18.dp)
                                    .background(Color(0xFF10B981))
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(halfWidth))
            }

            TimelineCenterPlayhead(
                state = state,
                themeState = themeState,
                haptic = haptic,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            }
        }
    }
}

@Composable
private fun TimelineTimecodeBadge(state: VideoEditorState, isDark: Boolean) {
    val totalCentis = (state.currentTimeSecs.coerceAtLeast(0f) * 100f).roundToInt()
    val mins = totalCentis / 6000
    val secs = (totalCentis / 100) % 60
    val centis = totalCentis % 100
    val fmtTime = String.format(java.util.Locale.US, "%02d:%02d.%02d", mins, secs, centis)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isDark) Color(0xFF202226) else Color(0xFFE2E8F0))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = fmtTime,
            color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
    }
}

@Composable
private fun TimelineQuickKeyframeButton(state: VideoEditorState) {
    val isLayerSelected = state.selectedTrackType != null || state.selectedClipId != null
    val activeTarget = state.selectedTrackType
    val activeClipId = state.selectedClipId
    val hasKeyframeHere = isLayerSelected && state.hasKeyframeAt(activeTarget, activeClipId, state.currentTimeSecs)
    IconButton(
        onClick = {
            if (isLayerSelected) {
                val target = activeTarget ?: "main"
                val clipId = activeClipId ?: state.getActiveTargetClip()?.id
                state.toggleOrUpdateKeyframe(target, clipId)
            } else {
                state.toggleCheckpoint()
            }
        },
        modifier = Modifier
            .size(26.dp)
            .testTag("quick_keyframe_button")
    ) {
        KeyframeIcon(
            isKeyframePresent = hasKeyframeHere,
            enabled = true,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun TimelineCenterPlayhead(
    state: VideoEditorState,
    themeState: AppThemeState,
    haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
    modifier: Modifier = Modifier
) {
    val isAtCheckpoint = state.checkpoints.any { kotlin.math.abs(it - state.currentTimeSecs) <= 0.05f }
    val playheadLineColor = if (isAtCheckpoint) Color(0xFF10B981) else Color.White
    val playheadAccentColor = if (isAtCheckpoint) Color(0xFF10B981) else themeState.activeGlowColor

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(48.dp)
            .zIndex(150f),
        contentAlignment = Alignment.TopCenter
    ) {
        // Top scrubber diamond handle (ONLY top diamond handle toggles checkpoint on tap)
        Box(
            modifier = Modifier
                .size(width = 28.dp, height = 24.dp)
                .align(Alignment.TopCenter)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            state.toggleCheckpoint()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(width = 12.dp, height = 14.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (isAtCheckpoint) Color(0xFF10B981) else Color.White)
                    .border(1.dp, playheadAccentColor, RoundedCornerShape(3.dp))
            ) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (isAtCheckpoint) Color.White else playheadAccentColor)
                        .align(Alignment.Center)
                )
            }
        }

        // Soft shadow (pure visual indicator, passes touches through)
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(4.dp)
                .padding(top = 22.dp)
                .background(Color.Black.copy(alpha = 0.45f))
                .align(Alignment.Center)
        )

        // Sharp center needle (Turns green when at checkpoint, pure visual indicator)
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(2.dp)
                .padding(top = 22.dp)
                .background(playheadLineColor)
                .align(Alignment.Center)
        )
    }
}
