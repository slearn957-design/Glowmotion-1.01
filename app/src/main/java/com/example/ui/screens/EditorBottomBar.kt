package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.border
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.width
import com.example.ui.theme.*
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterHdr
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import java.util.UUID

fun getBottomToolIcon(toolName: String): ImageVector {
    return when (toolName.lowercase()) {
        "split" -> Icons.Default.ContentCut
        "trim" -> Icons.Default.ContentCut
        "crop" -> Icons.Default.Crop
        "sound", "volume", "add sound", "enhance voice" -> Icons.Default.VolumeUp
        "main video", "main" -> Icons.Default.Videocam
        "overlay" -> Icons.Default.FlipToFront
        "add" -> Icons.Default.Add
        "filter" -> Icons.Default.FilterHdr
        "effects" -> Icons.Default.AutoAwesome
        "animation" -> Icons.Default.Animation
        "speed" -> Icons.Default.Speed
        "blend" -> Icons.Default.ColorLens
        "replace" -> Icons.Default.SwapHoriz
        "delete" -> Icons.Default.Delete
        "fit" -> Icons.Default.FitScreen
        "text" -> Icons.Default.TextFields
        "canvas", "ratio", "canvas/ratio" -> Icons.Default.AspectRatio
        "move", "position" -> Icons.Default.OpenWith
        "adjustment", "arjectment" -> Icons.Default.Tune
        "chroma", "chroma key" -> Icons.Default.Colorize
        "motion blur" -> Icons.Default.BlurOn
        "motion track", "motion tracker", "motion tracking" -> Icons.Default.CenterFocusStrong
        "layers", "layer" -> Icons.Default.Layers
        "keyframe" -> Icons.Default.AutoAwesome
        "cutout" -> Icons.Default.Lock
        "mask" -> Icons.Default.Crop
        "edit" -> Icons.Default.Edit
        "voice fx" -> Icons.Default.Mic
        else -> Icons.Default.Tune
    }
}

@Composable
fun EditorBottomBar(
    state: VideoEditorState,
    onSaveHistory: (String) -> Unit,
    onPerformSplit: () -> Unit,
    onPerformDelete: () -> Unit,
    onShowAddActionSheet: () -> Unit,
    onShowCanvasRatioDialog: () -> Unit,
    onLaunchMainMedia: () -> Unit,
    onLaunchOverlayMedia: () -> Unit,
    onLaunchAudioMedia: () -> Unit,
    onLaunchMainPhoto: () -> Unit = onLaunchMainMedia,
    mainExoPlayer: ExoPlayer? = null,
    modifier: Modifier = Modifier
) {
    val themeState = LocalAppThemeState.current
    val isDark = state.isDarkTheme
    val barBg = if (isDark) Color(0xFF0B0D12) else Color(0xFFF8FAFC)
    val panelBg = if (isDark) Color(0xFF141721) else Color(0xFFFFFFFF)
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val iconBtnTint = themeState.activeGlowColor
    val iconBtnBg = if (isDark) Color(0xFF1E2330) else Color(0xFFF1F5F9)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(barBg)
    ) {
        if (state.activeToolSetting == null) {
            val showingToolsList = remember(state.selectedTrackType) {
                when (state.selectedTrackType) {
                    "null_layer" -> listOf(
                        "Camera", "Move", "Presets", "Layers", "Keyframe", "Delete"
                    )
                    "camera" -> listOf(
                        "Camera", "Move", "Layers", "Keyframe", "Delete"
                    )
                    "audio" -> listOf(
                        "Split", "Trim", "Sound", "Speed", "Replace", "Delete"
                    )
                    "overlay" -> listOf(
                        "Split", "Trim", "Layers", "Crop", "Move", "Mask", "Chroma", "Blend", "Filter", "Effects", "Adjustment", "Sound", "Speed", "Cutout", "Motion Blur", "Motion Track", "Replace", "Delete"
                    )
                    "main" -> listOf(
                        "Split", "Trim", "Layers", "Crop", "Move", "Mask", "Chroma", "Filter", "Effects", "Adjustment", "Fit", "Sound", "Speed", "Cutout", "Motion Blur", "Motion Track", "Replace", "Delete"
                    )
                    "text" -> listOf(
                        "Edit", "Text", "Layers", "Split", "Trim", "Move", "Effects", "Delete"
                    )
                    "effect" -> listOf(
                        "Adjustment", "Layers", "LAYER", "Delete", "Keyframe"
                    )
                    else -> listOf(
                        "Add", "Overlay", "Layers", "Sound", "Text", "Null Camera", "Split", "Trim", "Ratio", "Filter", "Effects", "Adjustment", "Speed", "Crop", "Motion Track", "Motion Blur", "Auto CC", "Delete"
                    )
                }
            }

            LazyRow(
                state = state.bottomToolsScrollState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(top = 2.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(showingToolsList, key = { it }) { toolName ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("bottom_tool_${toolName.lowercase().replace(" ", "_")}")
                            .clip(RoundedCornerShape(8.dp))
                            .background(iconBtnBg)
                            .clickable {
                                if (toolName.lowercase() == "delete") {
                                    onPerformDelete()
                                } else if (toolName == "Split") {
                                    onPerformSplit()
                                } else if (toolName == "Trim") {
                                    val activeTrack = state.selectedTrackType ?: "main"
                                    val currentClips = when (activeTrack) {
                                        "main" -> state.mainClips
                                        "audio" -> state.audioClips
                                        "overlay" -> state.overlayClips
                                        "text" -> state.textClips
                                        else -> state.mainClips
                                    }
                                    val targetClip = (if (state.selectedClipId != null) currentClips.find { it.id == state.selectedClipId } else null)
                                        ?: currentClips.find { state.currentTimeSecs >= it.startSecs && state.currentTimeSecs <= it.startSecs + it.durationSecs }
                                        ?: currentClips.firstOrNull()

                                    if (targetClip != null) {
                                        state.trimStartSecs = targetClip.startSecs
                                        state.trimEndSecs = (targetClip.startSecs + targetClip.durationSecs).coerceAtMost(state.maxProjectDurationSecs)
                                        state.alertToastMessage = "Trimming '${targetClip.name}': Adjust in/out points & tap Apply Trim"
                                    } else {
                                        state.trimStartSecs = 0f
                                        state.trimEndSecs = state.maxProjectDurationSecs
                                        state.alertToastMessage = "Trim mode opened: Adjust start & end points"
                                    }
                                    state.beginToolSession("Trim")
                                    state.activeToolSetting = "Trim"
                                    state.showToastNotification = true
                                } else if (toolName == "Add") {
                                    onShowAddActionSheet()
                                } else if (toolName == "Fit") {
                                    onSaveHistory("Fit Canvas")
                                    state.positionX = 0f
                                    state.positionY = 0f
                                    state.mainMediaScale = 1.0f
                                    state.positionZRotation = 0f
                                    state.getSelectedClip()?.takeIf { it.trackType == "main" }?.let {
                                        it.posX = 0f
                                        it.posY = 0f
                                        it.scale = 1.0f
                                        it.rotation = 0f
                                    }
                                    state.alertToastMessage = "Fitted to canvas"
                                    state.showToastNotification = true
                                } else if (toolName == "Replace") {
                                    val activeTrack = state.selectedTrackType ?: "main"
                                    val clipId = state.selectedClipId ?: when (activeTrack) {
                                        "main" -> state.mainClips.firstOrNull()?.id
                                        "overlay" -> state.overlayClips.firstOrNull()?.id
                                        "audio" -> state.audioClips.firstOrNull()?.id
                                        else -> null
                                    }
                                    state.isReplacingClipId = clipId
                                    state.isReplacingTrackType = activeTrack
                                    if (activeTrack == "overlay") {
                                        onLaunchOverlayMedia()
                                    } else if (activeTrack == "audio") {
                                        onLaunchAudioMedia()
                                    } else if (activeTrack == "main") {
                                        val targetMain = (clipId?.let { id -> state.mainClips.find { it.id == id } }
                                            ?: state.mainClips.firstOrNull())
                                        if (targetMain?.mediaType.equals("Photo", ignoreCase = true)) {
                                            onLaunchMainPhoto()
                                        } else {
                                            onLaunchMainMedia()
                                        }
                                    } else {
                                        onShowAddActionSheet()
                                    }
                                } else if (toolName == "Overlay") {
                                    onLaunchOverlayMedia()
                                } else if (toolName == "Main Video" || toolName == "Main") {
                                    onLaunchMainMedia()
                                } else if (toolName == "Sound" || toolName == "Add Sound" || toolName == "Volume" || toolName == "Enhance Voice") {
                                    state.beginToolSession("Sound")
                                    state.activeToolSetting = "Sound"
                                    if (state.selectedTrackType != null) {
                                        val currentClip = when (state.selectedTrackType) {
                                            "main" -> state.mainClips.find { it.id == state.selectedClipId } ?: state.mainClips.firstOrNull()
                                            "audio" -> state.audioClips.find { it.id == state.selectedClipId } ?: state.audioClips.firstOrNull()
                                            "overlay" -> state.overlayClips.find { it.id == state.selectedClipId } ?: state.overlayClips.firstOrNull()
                                            "text" -> state.textClips.find { it.id == state.selectedClipId } ?: state.textClips.firstOrNull()
                                            else -> null
                                        }
                                        val name = currentClip?.name ?: if (state.selectedTrackType == "main") (state.mainMediaName ?: "Main Video") else "${state.selectedTrackType?.uppercase()} Layer"
                                        state.alertToastMessage = "Sound & Voice FX: $name"
                                    } else {
                                        state.alertToastMessage = "Master Audio & All Layers Sound Mixer"
                                    }
                                    state.showToastNotification = true
                                } else if (toolName == "Canvas" || toolName == "Ratio" || toolName == "Canvas/Ratio") {
                                    onShowCanvasRatioDialog()
                                } else if (toolName == "Text") {
                                    state.addNewTextLayer()
                                } else if (toolName == "Motion Track" || toolName == "Motion Tracking" || toolName == "Motion Tracker") {
                                    if (!state.isTrackingProcessing) {
                                        state.autoSelectLayerForMotionTrack()
                                        state.beginToolSession("Motion Track")
                                    }
                                    state.isMotionTrackMinimizedInBackground = false
                                    state.activeToolSetting = "Motion Track"
                                } else if (toolName == "Crop") {
                                    state.beginToolSession("Crop")
                                    state.activeToolSetting = "Crop"
                                } else if (toolName == "Null Camera" || toolName == "Camera" || toolName == "Presets") {
                                    if (!state.hasNullLayer) {
                                        state.toggleNullCameraLayer()
                                    }
                                    state.beginToolSession("Camera")
                                    state.activeToolSetting = "Camera"
                                } else if (toolName == "Move") {
                                    if (state.selectedTrackType == null) {
                                        state.selectedTrackType = if (state.mainClips.isNotEmpty() || state.mainMediaUri != null) "main" else if (state.overlayClips.isNotEmpty()) "overlay" else null
                                    }
                                    state.beginToolSession("Position")
                                    state.activeToolSetting = "Position"
                                } else if (toolName == "Mask") {
                                    state.beginToolSession("Mask")
                                    state.activeToolSetting = "Mask"
                                } else if (toolName == "Chroma") {
                                    state.beginToolSession("Chroma Key")
                                    state.activeToolSetting = "Chroma Key"
                                } else if (toolName == "Cutout") {
                                    if (!state.isCutoutBaking) {
                                        state.beginToolSession("Cutout")
                                    } else {
                                        state.detectCutoutPreviewMask()
                                    }
                                    state.isCutoutMinimizedInBackground = false
                                    state.activeToolSetting = "Cutout"
                                } else if (toolName == "Blend") {
                                    state.beginToolSession("Blend")
                                    state.activeToolSetting = "Blend"
                                } else if (toolName == "LAYER") {
                                    state.effectTargetLayerDialogClipId = state.selectedClipId ?: state.effectClips.firstOrNull()?.id
                                } else if (toolName == "Keyframe") {
                                    val target = state.selectedTrackType ?: "effect"
                                    state.toggleOrUpdateKeyframe(target, state.selectedClipId)
                                } else if (toolName == "Adjustment" || toolName == "Arjectment") {
                                    state.beginToolSession("Adjustment")
                                    state.activeToolSetting = "Adjustment"
                                } else if (toolName.equals("Layers", ignoreCase = true) || toolName.equals("Layer", ignoreCase = true)) {
                                    state.beginToolSession("Layers")
                                    state.activeToolSetting = "Layers"
                                } else {
                                    state.beginToolSession(toolName)
                                    state.activeToolSetting = toolName
                                    state.alertToastMessage = "$toolName opened"
                                    state.showToastNotification = true
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = getBottomToolIcon(toolName),
                            contentDescription = toolName,
                            tint = iconBtnTint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = toolName,
                            color = iconBtnTint,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        } else {
            // When tool settings are active, ToolSettingsDrawerContent manages its own single, clean Apply button
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}
