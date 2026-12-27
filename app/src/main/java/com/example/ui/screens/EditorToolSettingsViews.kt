package com.example.ui.screens

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*

public class EditorStateHolder(
    private val backing: VideoEditorState
) {
    val trackOrder: List<String> get() = backing.trackOrder
    val onTrackOrderChange: (List<String>) -> Unit = { backing.trackOrder = it }
    val orderedLayerTokens: List<String> get() = backing.getOrderedLayerTokens()
    val onReorderLayerTokens: (List<String>) -> Unit = { backing.reorderLayerTokens(it) }
    val lockedTracks: Set<String> get() = backing.lockedTracks
    val onLockedTracksChange: (Set<String>) -> Unit = { backing.lockedTracks = it }
    val hiddenTracks: Set<String> get() = backing.hiddenTracks
    val onHiddenTracksChange: (Set<String>) -> Unit = { backing.hiddenTracks = it }
    val selectedClipId: String? get() = backing.selectedClipId
    val selectedClipName: String? get() = backing.getSelectedClip()?.name
    val isChromaProcessing: Boolean get() = backing.isChromaProcessing
    val chromaProcessingProgress: Float get() = backing.chromaProcessingProgress
    val isChromaBaking: Boolean get() = backing.isChromaBaking
    val isChromaMinimizedInBackground: Boolean get() = backing.isChromaMinimizedInBackground
    val chromaProcessedFrames: Int get() = backing.chromaProcessedFrames
    val chromaTotalFrames: Int get() = backing.chromaTotalFrames
    val chromaProgressPercent: Float get() = backing.chromaProgressPercent
    val onTriggerChromaBake: () -> Unit = { backing.triggerChromaKeyVideoBake() }
    val onChromaSliderReleased: () -> Unit = { backing.onChromaSliderReleased() }
    val onCancelChromaBake: () -> Unit = { backing.cancelChromaKeyBake(deleteCachedFrames = true, showNotification = true) }
    val onMinimizeChromaBake: () -> Unit = { backing.minimizeChromaKeyInBackground() }
    val onAddNewTextLayer: () -> Unit = { backing.addNewTextLayer() }
    val positionX: Float get() = backing.positionX
    val onPositionXChange: (Float) -> Unit = { v ->
        backing.positionX = v
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(posX = v) else it }
        backing.clearPreTrackingIfNoKeyframes("main")
        backing.syncKeyframeIfPresent("main", cid, changedProperty = "position")
    }
    val positionY: Float get() = backing.positionY
    val onPositionYChange: (Float) -> Unit = { v ->
        backing.positionY = v
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(posY = v) else it }
        backing.clearPreTrackingIfNoKeyframes("main")
        backing.syncKeyframeIfPresent("main", cid, changedProperty = "position")
    }
    val overlayPositionX: Float get() = backing.overlayPositionX
    val onOverlayPositionXChange: (Float) -> Unit = { v ->
        backing.overlayPositionX = v
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(posX = v) else it }
        backing.clearPreTrackingIfNoKeyframes("overlay")
        backing.syncKeyframeIfPresent("overlay", cid, changedProperty = "position")
    }
    val overlayPositionY: Float get() = backing.overlayPositionY
    val onOverlayPositionYChange: (Float) -> Unit = { v ->
        backing.overlayPositionY = v
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(posY = v) else it }
        backing.clearPreTrackingIfNoKeyframes("overlay")
        backing.syncKeyframeIfPresent("overlay", cid, changedProperty = "position")
    }
    val positionZRotation: Float get() = backing.positionZRotation
    val onPositionZRotationChange: (Float) -> Unit = { v ->
        backing.positionZRotation = v
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(rotation = v) else it }
        backing.clearPreTrackingIfNoKeyframes("main")
        backing.syncKeyframeIfPresent("main", cid, changedProperty = "rotation")
    }
    val mainMediaScale: Float get() = backing.mainMediaScale
    val onMainMediaScaleChange: (Float) -> Unit = { v ->
        backing.mainMediaScale = v
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(scale = v) else it }
        backing.clearPreTrackingIfNoKeyframes("main")
        backing.syncKeyframeIfPresent("main", cid, changedProperty = "scale")
    }
    val overlayScale: Float get() = backing.overlayScale
    val onOverlayScaleChange: (Float) -> Unit = { v ->
        backing.overlayScale = v
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(scale = v) else it }
        backing.clearPreTrackingIfNoKeyframes("overlay")
        backing.syncKeyframeIfPresent("overlay", cid, changedProperty = "scale")
    }
    val overlayRotation: Float get() = backing.overlayRotation
    val onOverlayRotationChange: (Float) -> Unit = { v ->
        backing.overlayRotation = v
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(rotation = v) else it }
        backing.clearPreTrackingIfNoKeyframes("overlay")
        backing.syncKeyframeIfPresent("overlay", cid, changedProperty = "rotation")
    }
    val mainMediaOpacity: Float get() = backing.mainMediaOpacity
    val onMainMediaOpacityChange: (Float) -> Unit = { v ->
        backing.mainMediaOpacity = v
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(opacity = v) else it }
        backing.syncKeyframeIfPresent("main", cid, changedProperty = "opacity")
    }
    val overlayOpacity: Float get() = backing.overlayOpacity
    val onOverlayOpacityChange: (Float) -> Unit = { v ->
        backing.overlayOpacity = v
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(opacity = v) else it }
        backing.syncKeyframeIfPresent("overlay", cid, changedProperty = "opacity")
    }
    val chromaKeyEnabled: Boolean get() = backing.activeLayerChromaEnabled()
    val onChromaKeyEnabledChange: (Boolean) -> Unit = { backing.setActiveLayerChromaEnabled(it) }
    val chromaKeyThreshold: Float get() = backing.activeLayerChromaThreshold()
    val onChromaKeyThresholdChange: (Float) -> Unit = { backing.setActiveLayerChromaThreshold(it) }
    val chromaKeyFeather: Float get() = backing.activeLayerChromaFeather()
    val onChromaKeyFeatherChange: (Float) -> Unit = { backing.setActiveLayerChromaFeather(it) }
    val chromaKeySpill: Float get() = backing.activeLayerChromaSpill()
    val onChromaKeySpillChange: (Float) -> Unit = { backing.setActiveLayerChromaSpill(it) }
    val aiCutoutEnabled: Boolean get() = backing.activeLayerAiCutoutEnabled()
    val onAiCutoutEnabledChange: (Boolean) -> Unit = { backing.setActiveLayerAiCutoutEnabled(it) }
    val aiCutoutFeather: Float get() = backing.activeLayerAiCutoutFeather()
    val onAiCutoutFeatherChange: (Float) -> Unit = { backing.setActiveLayerAiCutoutFeather(it) }
    val aiCutoutObjectAdjust: Float get() = backing.activeLayerAiCutoutObjectAdjust()
    val onAiCutoutObjectAdjustChange: (Float) -> Unit = { backing.setActiveLayerAiCutoutObjectAdjust(it) }
    val aiCutoutTargetMode: String get() = backing.aiCutoutTargetMode
    val activeCutoutClip: TimelineClip? get() = backing.getActiveVisualClipForCutoutChroma()
    val aiCutoutActionMode: String get() = backing.aiCutoutActionMode
    val aiCutoutEngine: String get() = backing.aiCutoutEngine
    val aiCutoutAnchorX: Float get() = backing.aiCutoutAnchorX
    val aiCutoutAnchorY: Float get() = backing.aiCutoutAnchorY
    val aiCutoutCustomPoints: List<CutoutPromptPoint> get() = backing.aiCutoutCustomPoints
    val sam2InstallStatusText: String? get() = backing.sam2InstallStatusText
    val isSam2ModelInstalling: Boolean get() = backing.isSam2ModelInstalling
    val sam2InstallProgress: Float get() = backing.sam2InstallProgress
    val isCutoutPreviewDetecting: Boolean get() = backing.isCutoutPreviewDetecting
    val isCutoutBaking: Boolean get() = backing.isCutoutBaking
    val isCutoutMinimizedInBackground: Boolean get() = backing.isCutoutMinimizedInBackground
    val cutoutProcessedFrames: Int get() = backing.cutoutProcessedFrames
    val cutoutTotalFrames: Int get() = backing.cutoutTotalFrames
    val cutoutProgressPercent: Float get() = backing.cutoutProgressPercent
    val cutoutBakeErrorMessage: String? get() = backing.cutoutBakeErrorMessage
    val onSelectCutoutTargetMode: (String) -> Unit = { backing.selectCutoutTargetMode(it) }
    val onSelectCutoutActionMode: (String) -> Unit = { backing.selectCutoutActionMode(it) }
    val onSelectCutoutEngine: (String) -> Unit = { backing.selectCutoutEngine(it) }
    val onCutoutFeatherFinished: () -> Unit = { backing.detectCutoutPreviewMask() }
    val onCutoutObjectAdjustFinished: () -> Unit = { backing.detectCutoutPreviewMask() }
    val onApplyCutout: () -> Unit = { backing.applyCutoutAndBake() }
    val onMinimizeCutoutBake: () -> Unit = { backing.minimizeCutoutInBackground() }
    val onCancelCutoutBake: () -> Unit = { backing.cancelCutoutBake(deleteCachedFrames = true, showNotification = true) }
    val onCancelOrCloseCutout: () -> Unit = { backing.cancelOrCloseCutoutDrawer() }
    val onClearCutout: () -> Unit = { backing.clearCutoutOnSelectedClip() }
    val colorBrightnessValue: Float get() = backing.getSelectedClip()?.colorBrightness?.takeIf { it != 0f } ?: backing.colorBrightnessValue
    val onColorBrightnessValueChange: (Float) -> Unit = { v ->
        backing.colorBrightnessValue = v
        backing.updateActiveClip { it.copy(colorBrightness = v) }
    }
    val imageSharpnessValue: Float get() = backing.getSelectedClip()?.imageSharpness?.takeIf { it != 0f } ?: backing.imageSharpnessValue
    val onImageSharpnessValueChange: (Float) -> Unit = { v ->
        backing.imageSharpnessValue = v
        backing.updateActiveClip { it.copy(imageSharpness = v) }
    }
    val textFontStyle: String
        get() = backing.textClips.find { it.id == backing.selectedClipId }?.textFontStyle ?: backing.textFontStyle
    val onTextFontStyleChange: (String) -> Unit = { font ->
        val cid = backing.textClips.find { it.id == backing.selectedClipId }?.id ?: backing.textClips.firstOrNull()?.id
        if (cid == null || backing.textClips.size <= 1) {
            backing.textFontStyle = font
        }
        if (cid != null) backing.textClips = backing.textClips.map { if (it.id == cid) it.copy(textFontStyle = font) else it }
    }
    val selectedCameraMode: String get() = backing.selectedCameraMode
    val onSelectedCameraModeChange: (String) -> Unit = { backing.selectedCameraMode = it }
    val isMainFlippedH: Boolean
        get() = (backing.mainClips.find { it.id == backing.selectedClipId } ?: backing.getActiveMainClip())?.isFlippedH ?: backing.isMainFlippedH
    val onIsMainFlippedHChange: (Boolean) -> Unit = { flipped ->
        backing.isMainFlippedH = flipped
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(isFlippedH = flipped) else it }
    }
    val isMainFlippedV: Boolean
        get() = (backing.mainClips.find { it.id == backing.selectedClipId } ?: backing.getActiveMainClip())?.isFlippedV ?: backing.isMainFlippedV
    val onIsMainFlippedVChange: (Boolean) -> Unit = { flipped ->
        backing.isMainFlippedV = flipped
        val cid = backing.mainClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveMainClip()?.id
        if (cid != null) backing.mainClips = backing.mainClips.map { if (it.id == cid) it.copy(isFlippedV = flipped) else it }
    }
    val isOverlayFlippedH: Boolean
        get() = (backing.overlayClips.find { it.id == backing.selectedClipId } ?: backing.getActiveOverlayClip())?.isFlippedH ?: backing.isOverlayFlippedH
    val onIsOverlayFlippedHChange: (Boolean) -> Unit = { flipped ->
        backing.isOverlayFlippedH = flipped
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(isFlippedH = flipped) else it }
    }
    val isOverlayFlippedV: Boolean
        get() = (backing.overlayClips.find { it.id == backing.selectedClipId } ?: backing.getActiveOverlayClip())?.isFlippedV ?: backing.isOverlayFlippedV
    val onIsOverlayFlippedVChange: (Boolean) -> Unit = { flipped ->
        backing.isOverlayFlippedV = flipped
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(isFlippedV = flipped) else it }
    }
    val cropLeft: Float get() = backing.activeLayerCropLeft()
    val onCropLeftChange: (Float) -> Unit = { backing.setActiveLayerCropLeft(it) }
    val cropTop: Float get() = backing.activeLayerCropTop()
    val onCropTopChange: (Float) -> Unit = { backing.setActiveLayerCropTop(it) }
    val cropRight: Float get() = backing.activeLayerCropRight()
    val cropRightChange: (Float) -> Unit = { backing.setActiveLayerCropRight(it) }
    val cropBottom: Float get() = backing.activeLayerCropBottom()
    val onCropBottomChange: (Float) -> Unit = { backing.setActiveLayerCropBottom(it) }
    val isCircleCrop: Boolean get() = backing.activeLayerIsCircleCrop()
    val onIsCircleCropChange: (Boolean) -> Unit = { backing.setActiveLayerCircleCrop(it) }
    val circleCenterX: Float get() = backing.activeLayerCircleCenterX()
    val onCircleCenterXChange: (Float) -> Unit = { backing.setActiveLayerCircleCenter(it, backing.activeLayerCircleCenterY()) }
    val circleCenterY: Float get() = backing.activeLayerCircleCenterY()
    val onCircleCenterYChange: (Float) -> Unit = { backing.setActiveLayerCircleCenter(backing.activeLayerCircleCenterX(), it) }
    val circleSizePct: Float get() = backing.activeLayerCircleSizePct()
    val onCircleSizePctChange: (Float) -> Unit = { backing.setActiveLayerCircleSizePct(it) }
    val activeCropPreset: String get() = if (backing.isOverlayCropTarget()) backing.overlayCropPreset else backing.activeCropPreset
    val onActiveCropPresetChange: (String) -> Unit = { backing.applyCropPresetToSelectedLayer(it) }
    val onCropPresetFreeQuiet: () -> Unit = { backing.setCropPresetFreeQuiet() }
    val onApplyCrop: () -> Unit = {
        backing.commitToolSession("Crop ${if (backing.isOverlayCropTarget()) "Overlay" else "Main"}")
        backing.activeToolSetting = null
        backing.notify("Visual crop applied!")
    }
    val onResetCrop: () -> Unit = { backing.resetActiveLayerCropOnly() }
    val currentRatio: String get() = backing.currentRatio
    val onCurrentRatioChange: (String) -> Unit = { backing.currentRatio = it }
    val speedMultiplier: Float get() = backing.speedMultiplier
    val onSpeedMultiplierChange: (Float) -> Unit = { newSpeed ->
        backing.speedMultiplier = newSpeed
        val cId = backing.selectedClipId
        if (cId != null) {
            backing.updateActiveClip { c ->
                val currentSpeed = if (c.speedMultiplier <= 0f) 1f else c.speedMultiplier
                val baseDuration = c.durationSecs * currentSpeed
                val newDur = (baseDuration / newSpeed).coerceIn(0.2f, 60f)
                c.copy(speedMultiplier = newSpeed, durationSecs = newDur)
            }
        }
    }
    val isTrackingInProgress: Boolean get() = backing.isTrackingInProgress
    val onIsTrackingInProgressChange: (Boolean) -> Unit = { backing.isTrackingInProgress = it }
    val isTrackingLocked: Boolean get() = backing.isTrackingLocked
    val onIsTrackingLockedChange: (Boolean) -> Unit = { backing.isTrackingLocked = it }
    val isTrackingProcessing: Boolean get() = backing.isTrackingProcessing
    val onIsTrackingProcessingChange: (Boolean) -> Unit = { backing.isTrackingProcessing = it }
    val motionTrackProgress: Float get() = backing.motionTrackProgress
    val onMotionTrackProgressChange: (Float) -> Unit = { backing.motionTrackProgress = it }
    val onApplyMotionTrack: () -> Unit = { backing.triggerMotionTracking() }
    val onCancelMotionTrack: () -> Unit = { backing.cancelMotionTracking() }
    val motionTrackMode: String get() = backing.motionTrackMode
    val onMotionTrackModeChange: (String) -> Unit = { newMode ->
        backing.motionTrackMode = newMode
        if (newMode == "Custom") {
            backing.candidateTargets = emptyList()
            backing.selectedCandidateIndex = 0
            backing.lastTrackingResults = emptyList()
            backing.pendingMotionTrackKeyframes = null
            backing.isTrackingLocked = false
            backing.trackingLossDetected = false
            backing.motionTrackErrorMessage = null
        }
    }
    val isDetectingTarget: Boolean get() = backing.isDetectingTarget
    val onDetectInitialTarget: (String) -> Unit = { mode -> backing.detectAndLockInitialTarget(mode) }
    val motionTrackObjectSize: Float get() = backing.motionTrackObjectSize
    val onMotionTrackObjectSizeChange: (Float) -> Unit = { backing.motionTrackObjectSize = it }
    val trackTargetX: Float get() = backing.trackTargetX
    val onTrackTargetXChange: (Float) -> Unit = { backing.trackTargetX = it }
    val trackTargetY: Float get() = backing.trackTargetY
    val onTrackTargetYChange: (Float) -> Unit = { backing.trackTargetY = it }
    val isStabilizeTrackMode: Boolean get() = backing.isStabilizeTrackMode
    val onIsStabilizeTrackModeChange: (Boolean) -> Unit = { backing.isStabilizeTrackMode = it }
    val motionVideoBehavior: String get() = backing.motionVideoBehavior
    val onMotionVideoBehaviorChange: (String) -> Unit = { backing.updateMotionTrackingBehavior(it) }
    val onRetrackFromCurrentFrame: () -> Unit = { backing.retrackFromCurrentFrame() }
    val onJumpToNextLostFrame: () -> Unit = { backing.jumpToNextLostFrame() }
    val onJumpToPreviousLostFrame: () -> Unit = { backing.jumpToPreviousLostFrame() }
    val hasTrackingData: Boolean get() = backing.lastTrackingResults.isNotEmpty()
    val hasLostFrames: Boolean get() = backing.lastTrackingResults.any { it.isLost }
    val isFullScreenTrackingActive: Boolean get() = backing.isFullScreenTrackingActive
    val onToggleFullScreenTracking: () -> Unit = { backing.toggleFullScreenTracking() }
    val onStepMotionTrackFrame: (Int) -> Unit = { delta -> backing.stepMotionTrackFrame(delta) }
    val currentTrackFrameLabel: String get() = backing.getCurrentMotionTrackFrameLabel()
    val onAdjustTrackedVideoUniformly: (Float, Float, Float, Boolean) -> Unit = { px, py, zoom, isStart ->
        backing.adjustTrackedVideoUniformly(px, py, zoom, isStart)
    }
    val onUpdateManualTrackingKeyframeAtCurrentTime: (Float, Float) -> Unit = { x, y ->
        backing.updateManualTrackingKeyframeAtCurrentTime(x, y)
    }
    val canvasViewportWidth: Float get() = backing.canvasViewportWidth
    val onCanvasViewportWidthChange: (Float) -> Unit = { backing.canvasViewportWidth = it }
    val canvasViewportHeight: Float get() = backing.canvasViewportHeight
    val onCanvasViewportHeightChange: (Float) -> Unit = { backing.canvasViewportHeight = it }
    val motionTrackErrorMessage: String? get() = backing.motionTrackErrorMessage
    val onClearMotionTrackError: () -> Unit = { backing.motionTrackErrorMessage = null }
    val darkenTrackingRestValue: Boolean get() = backing.darkenTrackingRestValue
    val onDarkenTrackingRestValueChange: (Boolean) -> Unit = { backing.darkenTrackingRestValue = it }
    val hasTextLayer: Boolean get() = backing.hasTextLayer || backing.textClips.isNotEmpty()
    val onHasTextLayerChange: (Boolean) -> Unit = { enabled ->
        backing.hasTextLayer = enabled
        if (enabled && backing.textClips.isEmpty()) {
            backing.addNewTextLayer()
        }
    }
    val textLayerContent: String
        get() = backing.textClips.find { it.id == backing.selectedClipId }?.textContent
            ?: backing.textLayerContent
    val onTextLayerContentChange: (String) -> Unit = { txt ->
        val cid = backing.textClips.find { it.id == backing.selectedClipId }?.id ?: backing.textClips.firstOrNull()?.id
        if (cid == null || backing.textClips.size <= 1) {
            backing.textLayerContent = txt
        }
        if (cid != null) {
            backing.textClips = backing.textClips.map { if (it.id == cid) it.copy(textContent = txt) else it }
        }
    }
    val alertToastMessage: String get() = backing.alertToastMessage
    val onAlertToastMessageChange: (String) -> Unit = { backing.alertToastMessage = it }
    val showToastNotification: Boolean get() = backing.showToastNotification
    val onShowToastNotificationChange: (Boolean) -> Unit = { backing.showToastNotification = it }
    val selectedTrackType: String? get() = backing.selectedTrackType
    val anchorPointX: Float get() = backing.anchorPointX
    val onAnchorPointXChange: (Float) -> Unit = { backing.anchorPointX = it }
    val anchorPointY: Float get() = backing.anchorPointY
    val onAnchorPointYChange: (Float) -> Unit = { backing.anchorPointY = it }
    val motionBlurAngle: Float get() = backing.motionBlurAngle
    val onMotionBlurAngleChange: (Float) -> Unit = { backing.motionBlurAngle = it }
    val motionBlurAmount: Float get() = backing.motionBlurAmount
    val onMotionBlurAmountChange: (Float) -> Unit = {
        backing.motionBlurAmount = it
        if (it > 0f) backing.motionBlurEnabled = true
    }
    val motionBlurEnabled: Boolean get() = backing.motionBlurEnabled
    val onMotionBlurEnabledChange: (Boolean) -> Unit = { backing.motionBlurEnabled = it }
    val isMotionBlurProcessing: Boolean get() = false
    val motionBlurProgress: Float get() = 100f
    val showMotionBlurSuccessBadge: Boolean get() = false
    val onApplyMotionBlur: () -> Unit = { backing.motionBlurEnabled = true }
    val onCancelMotionBlur: () -> Unit = {
        backing.motionBlurEnabled = false
        backing.motionBlurAmount = 0f
    }
    val trimStartSecs: Float get() = backing.trimStartSecs
    val onTrimStartSecsChange: (Float) -> Unit = {
        backing.trimStartSecs = it
        backing.currentTimeSecs = it
    }
    val trimEndSecs: Float get() = backing.trimEndSecs
    val onTrimEndSecsChange: (Float) -> Unit = {
        backing.trimEndSecs = it
        backing.currentTimeSecs = it
    }
    val maxProjectDurationSecs: Float get() = backing.maxProjectDurationSecs
    val onTrimStartToPlayhead: () -> Unit = {
        backing.trimStartSecs = backing.currentTimeSecs.coerceAtMost(backing.trimEndSecs - 0.2f)
        backing.notify(String.format("Trim In point set to %.1fs", backing.trimStartSecs))
    }
    val onTrimEndToPlayhead: () -> Unit = {
        backing.trimEndSecs = backing.currentTimeSecs.coerceAtLeast(backing.trimStartSecs + 0.2f)
        backing.notify(String.format("Trim Out point set to %.1fs", backing.trimEndSecs))
    }
    val onTrimReset: () -> Unit = {
        backing.trimStartSecs = 0.0f
        backing.trimEndSecs = backing.maxProjectDurationSecs
        backing.notify("Video trim reset to full project duration")
    }
    val onApplyTrim: () -> Unit = {
        backing.applyTrim(backing.trimStartSecs, backing.trimEndSecs)
        backing.activeToolSetting = null
    }
    val activeClipName: String
        get() = backing.getActiveTargetClip()?.name
            ?: (if (backing.selectedTrackType == "main") (backing.mainMediaName ?: "Main Video") else "${backing.selectedTrackType?.uppercase() ?: "MAIN"} Layer")
    val selectedClipVolume: Float get() = backing.getActiveTargetClip()?.volume ?: 1.0f
    val onSelectedClipVolumeChange: (Float) -> Unit = { newVol ->
        backing.updateActiveClip { it.copy(volume = newVol) }
    }
    val selectedClipPitch: Float get() = backing.getActiveTargetClip()?.pitch ?: 1.0f
    val onSelectedClipPitchChange: (Float) -> Unit = { newPitch ->
        backing.updateActiveClip { it.copy(pitch = newPitch) }
    }
    val selectedClipVoiceFilter: String get() = backing.getActiveTargetClip()?.voiceFilter ?: "None"
    val onSelectedClipVoiceFilterChange: (String) -> Unit = { newFilter ->
        backing.updateActiveClip { it.copy(voiceFilter = newFilter) }
    }
    val selectedClipIsMuted: Boolean get() = backing.getActiveTargetClip()?.isMuted ?: false
    val onSelectedClipIsMutedChange: (Boolean) -> Unit = { newMuted ->
        backing.updateActiveClip { it.copy(isMuted = newMuted) }
    }
    val selectedClipFadeInSecs: Float get() = backing.getActiveTargetClip()?.fadeDurationSecs ?: 0f
    val onSelectedClipFadeInSecsChange: (Float) -> Unit = { newFade ->
        backing.updateActiveClip { it.copy(fadeDurationSecs = newFade) }
    }
    val selectedClipFadeOutSecs: Float get() = backing.getActiveTargetClip()?.fadeDurationSecs ?: 0f
    val onSelectedClipFadeOutSecsChange: (Float) -> Unit = { newFade ->
        backing.updateActiveClip { it.copy(fadeDurationSecs = newFade) }
    }
    val masterVolume: Float get() = backing.masterVolume
    val onMasterVolumeChange: (Float) -> Unit = { backing.masterVolume = it }
    val mainTrackVolume: Float get() = backing.mainTrackVolume
    val onMainTrackVolumeChange: (Float) -> Unit = { backing.mainTrackVolume = it; backing.syncKeyframeIfPresent("main") }
    val audioTrackVolume: Float get() = backing.audioTrackVolume
    val onAudioTrackVolumeChange: (Float) -> Unit = { backing.audioTrackVolume = it; backing.syncKeyframeIfPresent("audio") }
    val overlayTrackVolume: Float get() = backing.overlayTrackVolume
    val onOverlayTrackVolumeChange: (Float) -> Unit = { backing.overlayTrackVolume = it; backing.syncKeyframeIfPresent("overlay") }
    val isMasterMuted: Boolean get() = backing.isMasterMuted
    val onIsMasterMutedChange: (Boolean) -> Unit = { backing.isMasterMuted = it }
    val audioDuckingEnabled: Boolean get() = backing.audioDuckingEnabled
    val onAudioDuckingEnabledChange: (Boolean) -> Unit = { backing.audioDuckingEnabled = it }
    val noiseReductionEnabled: Boolean get() = backing.noiseReductionEnabled
    val onNoiseReductionEnabledChange: (Boolean) -> Unit = { backing.noiseReductionEnabled = it }
    val maskShape: String get() = backing.getSelectedClip()?.maskShape ?: backing.maskShape
    val onMaskShapeChange: (String) -> Unit = { v ->
        backing.maskShape = v
        backing.updateActiveClip { it.copy(maskShape = v) }
    }
    val maskSize: Float get() = backing.getSelectedClip()?.maskSize ?: backing.maskSize
    val onMaskSizeChange: (Float) -> Unit = { v ->
        backing.maskSize = v
        backing.updateActiveClip { it.copy(maskSize = v) }
    }
    val maskFeather: Float get() = backing.getSelectedClip()?.maskFeather ?: backing.maskFeather
    val onMaskFeatherChange: (Float) -> Unit = { v ->
        backing.maskFeather = v
        backing.updateActiveClip { it.copy(maskFeather = v) }
    }
    val maskRotation: Float get() = backing.getSelectedClip()?.maskRotation ?: backing.maskRotation
    val onMaskRotationChange: (Float) -> Unit = { v ->
        backing.maskRotation = v
        backing.updateActiveClip { it.copy(maskRotation = v) }
    }
    val isMaskInverted: Boolean get() = backing.getSelectedClip()?.isMaskInverted ?: backing.isMaskInverted
    val onIsMaskInvertedChange: (Boolean) -> Unit = { v ->
        backing.isMaskInverted = v
        backing.updateActiveClip { it.copy(isMaskInverted = v) }
    }
    val overlayBlendMode: String
        get() = (backing.overlayClips.find { it.id == backing.selectedClipId } ?: backing.getActiveOverlayClip())?.blendMode ?: backing.overlayBlendMode
    val onOverlayBlendModeChange: (String) -> Unit = { mode ->
        backing.overlayBlendMode = mode
        val cid = backing.overlayClips.find { it.id == backing.selectedClipId }?.id ?: backing.getActiveOverlayClip()?.id
        if (cid != null) backing.overlayClips = backing.overlayClips.map { if (it.id == cid) it.copy(blendMode = mode) else it }
    }
    val chromaKeyColor: String get() = backing.activeLayerChromaColor()
    val onChromaKeyColorChange: (String) -> Unit = { backing.setActiveLayerChromaColor(it) }
    val selectedFilterName: String get() = backing.getSelectedClip()?.appliedFilter?.takeIf { it != "None" } ?: backing.selectedFilterName
    val onSelectedFilterNameChange: (String) -> Unit = { newFilter ->
        backing.selectedFilterName = newFilter
        val newIntensity = if (newFilter.equals("None", ignoreCase = true)) 0f else 80f
        backing.filterIntensity = newIntensity
        if (backing.getSelectedClip() != null) {
            backing.updateActiveClip { it.copy(appliedFilter = newFilter, filterIntensity = newIntensity) }
        } else {
            backing.applyFilterToSelectedLayer(newFilter)
        }
    }
    val filterIntensity: Float get() = backing.getSelectedClip()?.filterIntensity ?: backing.filterIntensity
    val onFilterIntensityChange: (Float) -> Unit = { newInt ->
        backing.filterIntensity = newInt
        backing.updateActiveClip { it.copy(filterIntensity = newInt) }
    }
    val selectedEffectName: String get() = backing.getSelectedClip()?.effectName?.takeIf { it != "None" } ?: backing.selectedEffectName
    val onSelectedEffectNameChange: (String) -> Unit = { newEff ->
        backing.selectedEffectName = newEff
        val newIntensity = if (newEff.equals("None", ignoreCase = true)) 0f else 70f
        backing.effectIntensity = newIntensity
        if (backing.getSelectedClip() != null) {
            backing.updateActiveClip { it.copy(effectName = newEff, effectIntensity = newIntensity) }
        } else {
            backing.applyEffectToSelectedLayer(newEff)
        }
    }
    val effectIntensity: Float get() = backing.getSelectedClip()?.effectIntensity ?: backing.effectIntensity
    val onEffectIntensityChange: (Float) -> Unit = { newInt ->
        backing.effectIntensity = newInt
        backing.updateActiveClip { it.copy(effectIntensity = newInt) }
    }
    val isShakeEffectEnabled: Boolean get() = backing.getSelectedClip()?.isShakeEffectEnabled ?: backing.isShakeEffectEnabled
    val onIsShakeEffectEnabledChange: (Boolean) -> Unit = { v ->
        backing.isShakeEffectEnabled = v
        backing.updateActiveClip { it.copy(isShakeEffectEnabled = v) }
    }
    val shakeIntensity: Float get() = backing.getSelectedClip()?.shakeIntensity ?: backing.shakeIntensity
    val onShakeIntensityChange: (Float) -> Unit = { v ->
        backing.shakeIntensity = v
        backing.updateActiveClip { it.copy(shakeIntensity = v) }
    }
    val shakeSpeed: Float get() = backing.getSelectedClip()?.shakeSpeed ?: backing.shakeSpeed
    val onShakeSpeedChange: (Float) -> Unit = { v ->
        backing.shakeSpeed = v
        backing.updateActiveClip { it.copy(shakeSpeed = v) }
    }
    val shakeType: String get() = backing.shakeType
    val onShakeTypeChange: (String) -> Unit = { backing.shakeType = it }
    val blurEffectAmount: Float get() = backing.getSelectedClip()?.blurEffectAmount ?: backing.blurEffectAmount
    val onBlurEffectAmountChange: (Float) -> Unit = { v ->
        backing.blurEffectAmount = v
        backing.updateActiveClip { it.copy(blurEffectAmount = v) }
    }
    val hasNullLayer: Boolean get() = backing.hasNullLayer
    val onHasNullLayerChange: (Boolean) -> Unit = { enabled ->
        backing.hasNullLayer = enabled
        if (enabled) {
            if (!backing.trackOrder.contains("null_layer")) {
                backing.trackOrder = listOf("null_layer") + backing.trackOrder
            }
            backing.ensureTokenInLayerOrder("null_layer", "null_layer")
        } else {
            backing.removeTokenFromLayerOrder("null_layer")
        }
    }
    val nullCameraPanX: Float get() = backing.cameraNow().posX
    val onNullCameraPanXChange: (Float) -> Unit = { v -> backing.editCamera { backing.nullCameraPanX = v } }
    val nullCameraPanY: Float get() = backing.cameraNow().posY
    val onNullCameraPanYChange: (Float) -> Unit = { v -> backing.editCamera { backing.nullCameraPanY = v } }
    val nullCameraZoom: Float get() = backing.cameraNow().scale
    val onNullCameraZoomChange: (Float) -> Unit = { v -> backing.editCamera { backing.nullCameraZoom = v } }
    val nullCameraRotation: Float get() = backing.cameraNow().rotation
    val onNullCameraRotationChange: (Float) -> Unit = { v -> backing.editCamera { backing.nullCameraRotation = v } }
    val nullCamera3DTilt: Float get() = backing.nullCamera3DTilt
    val onNullCamera3DTiltChange: (Float) -> Unit = { backing.nullCamera3DTilt = it }
    val isChromaAimActive: Boolean get() = backing.isChromaAimActive
    val onIsChromaAimActiveChange: (Boolean) -> Unit = { backing.isChromaAimActive = it }
    val chromaCustomColor: Color get() = backing.activeLayerChromaCustomColor()
    val onChromaCustomColorChange: (Color) -> Unit = { backing.setActiveLayerChromaCustomColor(it) }
    val onAddEffectLayer: (String) -> Unit = { effName -> backing.applyEffectToSelectedLayer(effName) }
    val onSaveHistory: (String) -> Unit = { backing.saveHistorySnapshot(it) }
    val activeEffectAdjustment: String? get() = backing.activeEffectAdjustment
    val onActiveEffectAdjustmentChange: (String?) -> Unit = { backing.activeEffectAdjustment = it }
    val activeFilterAdjustment: String? get() = backing.activeFilterAdjustment
    val onActiveFilterAdjustmentChange: (String?) -> Unit = { backing.activeFilterAdjustment = it }
    val hasPendingMotionTrack: Boolean get() = backing.pendingMotionTrackKeyframes != null
    val onApplyPendingMotionTrack: () -> Unit = {
        val pending = backing.pendingMotionTrackKeyframes
        if (pending != null) {
            backing.commitTrackingToSelectedLayer(pending)
        }
    }
    val onDiscardPendingMotionTrack: () -> Unit = {
        if (backing.preTrackingKeyframes.isNotEmpty()) {
            backing.customKeyframesList = backing.preTrackingKeyframes.toMutableList()
        } else {
            val pending = backing.pendingMotionTrackKeyframes
            if (pending != null) {
                backing.customKeyframesList = backing.customKeyframesList.filterNot { pending.contains(it) }.toMutableList()
            }
        }
        val restoreT = backing.preTrackingTransform
        if (restoreT != null) {
            when (backing.resolveEffectiveTrackTarget()) {
                "overlay" -> {
                    backing.overlayPositionX = restoreT.x
                    backing.overlayPositionY = restoreT.y
                    backing.overlayScale = restoreT.scale
                    backing.overlayRotation = restoreT.rotation
                    backing.overlayOpacity = restoreT.opacity
                }
                "main" -> {
                    backing.positionX = restoreT.x
                    backing.positionY = restoreT.y
                    backing.mainMediaScale = restoreT.scale
                    backing.positionZRotation = restoreT.rotation
                    backing.mainMediaOpacity = restoreT.opacity
                }
            }
        }
        backing.pendingMotionTrackKeyframes = null
        backing.isTrackingProcessing = false
        backing.isTrackingInProgress = false
        backing.isTrackingLocked = false
        backing.motionTrackProgress = 0f
        backing.alertToastMessage = "Tracking discarded"
        backing.showToastNotification = true
    }
    val motionAutoCropRatio: String get() = backing.motionAutoCropRatio
    val onMotionAutoCropRatioChange: (String) -> Unit = { ratio ->
        val (videoDisplayW, videoDisplayH) = backing.computeVideoDisplayBounds()
        val normX = ((backing.trackTargetX + backing.motionTrackBiasX) / videoDisplayW + 0.5f).coerceIn(0.1f, 0.9f)
        val normY = ((backing.trackTargetY + backing.motionTrackBiasY) / videoDisplayH + 0.5f).coerceIn(0.1f, 0.9f)
        backing.applyAutoCropToSelectedLayer(ratio, normX, normY)
    }
    val hasTrackingKeyframesOnSelectedLayer: Boolean get() = backing.hasTrackingKeyframesOnSelectedLayer()
    val onDeleteTrackingOnSelectedLayer: () -> Unit = { backing.deleteTrackingOnSelectedLayer() }
    val onSelectTargetLayer: (String) -> Unit = { layerKey ->
        val cid = when (layerKey) {
            "overlay" -> (backing.getActiveOverlayClip() ?: backing.overlayClips.firstOrNull())?.id
            "text" -> backing.selectedClipId?.takeIf { id -> backing.textClips.any { it.id == id } } ?: backing.textClips.firstOrNull()?.id
            "main" -> (backing.getActiveMainClip() ?: backing.mainClips.firstOrNull())?.id
            else -> null
        }
        if (cid != null) {
            backing.selectClip(layerKey, cid)
        } else {
            backing.selectedTrackType = layerKey
            backing.selectedClipId = null
        }
        backing.motionTrackErrorMessage = null
        val suffix = if (backing.activeToolSetting in listOf("Motion Tracker", "Motion Track")) " for tracking" else ""
        backing.alertToastMessage = "Selected ${layerKey.uppercase()}$suffix"
        backing.showToastNotification = true
    }
    val trackingLossDetected: Boolean get() = backing.trackingLossDetected
    val onRecoverTracking: () -> Unit = {
        backing.trackingLossDetected = false
        backing.trackTargetX = 0f
        backing.trackTargetY = 0f
        backing.alertToastMessage = "Target reset. Drag reticle to reposition"
        backing.showToastNotification = true
    }
    val candidateTargetsCount: Int get() = backing.candidateTargets.size
    val availableLayers: List<String> get() = backing.getAvailableLayers()
    val selectedTrackKey: String? get() = backing.selectedTrackType
    val layerSummaries: List<EditorLayerSummary> get() = backing.getLayerSummaries()
    val onSelectTrackLayer: (String) -> Unit = { trackKey ->
        val cid = when (trackKey) {
            "main" -> backing.getActiveMainClip()?.id ?: backing.mainClips.firstOrNull()?.id
            "overlay" -> backing.getActiveOverlayClip()?.id ?: backing.overlayClips.firstOrNull()?.id
            "audio" -> backing.selectedClipId?.takeIf { id -> backing.audioClips.any { it.id == id } } ?: backing.audioClips.firstOrNull()?.id
            "text" -> backing.selectedClipId?.takeIf { id -> backing.textClips.any { it.id == id } } ?: backing.textClips.firstOrNull()?.id
            "effect" -> backing.selectedClipId?.takeIf { id -> backing.effectClips.any { it.id == id } } ?: backing.effectClips.firstOrNull()?.id
            else -> null
        }
        if (cid != null) {
            backing.selectClip(trackKey, cid)
        } else {
            backing.selectedTrackType = trackKey
            backing.selectedClipId = null
        }
    }
    val onDeleteTrackLayer: (String) -> Unit = { trackKey -> backing.deleteTrackLayer(trackKey) }
    val onRenameTrackLayer: (String, String) -> Unit = { trackKey, newName -> backing.renameLayer(trackKey, newName) }
    val onSelectLayerByToken: (String, String?) -> Unit = { trackKey, cid ->
        if (cid != null) {
            backing.selectClip(trackKey, cid)
        } else {
            backing.selectedTrackType = trackKey
            backing.selectedClipId = null
        }
    }
    val onToggleLayerHidden: (String, String?) -> Unit = { trackKey, cid -> backing.toggleLayerHidden(trackKey, cid) }
    val onToggleLayerLocked: (String, String?) -> Unit = { trackKey, cid -> backing.toggleLayerLocked(trackKey, cid) }
    val onDeleteLayerByToken: (String, String?) -> Unit = { trackKey, cid ->
        if (cid != null) {
            backing.deleteClipById(cid)
        } else {
            backing.deleteTrackLayer(trackKey)
        }
    }
    val onRenameLayerByToken: (String, String?, String) -> Unit = { trackKey, cid, newName ->
        backing.renameLayer(trackKey, newName, cid)
    }
    val onSwapLayerUp: (String?, String) -> Boolean = { cid, trackKey -> backing.swapLayerUp(cid, trackKey) }
    val onSwapLayerDown: (String?, String) -> Boolean = { cid, trackKey -> backing.swapLayerDown(cid, trackKey) }

    // CapCut-style Color Adjustment & Adjustment Layer bindings
    val adjustmentClips: List<TimelineClip> get() = backing.adjustmentClips
    val activeAdjustTargetClip: TimelineClip? get() = backing.getActiveAdjustmentTargetClip()
    val currentAdjustParams: com.example.utils.ColorAdjustParams get() = backing.getActiveAdjustmentParams()
    val isComparingAdjustmentOriginal: Boolean get() = backing.isComparingAdjustmentOriginal
    val activeAdjustSubTool: String get() = backing.activeAdjustSubTool
    val onActiveAdjustSubToolChange: (String) -> Unit = { backing.activeAdjustSubTool = it }
    val autoAdjustIntensity: Float get() = backing.autoAdjustIntensity
    val onAutoAdjustIntensityChange: (Float) -> Unit = { backing.setAutoAdjustIntensityValue(it) }
    val isAutoAdjustAnalyzing: Boolean get() = backing.isAutoAdjustAnalyzing
    val autoAdjustBaseParams: com.example.utils.ColorAdjustParams? get() = backing.autoAdjustBaseParams
    val activeAdjustLookId: String? get() = backing.activeAdjustLookId
    val activeAdjustLookIntensity: Float get() = backing.activeAdjustLookIntensity
    val onSelectAdjustmentLook: (String) -> Unit = { backing.selectAdjustmentLook(it) }
    val onAdjustLookIntensityChange: (Float) -> Unit = { backing.setActiveAdjustLookIntensityValue(it) }
    val customAdjustmentPresets: List<com.example.utils.SavedEffectPreset> get() = backing.customAdjustmentPresets
    val onUpdateColorAdjustParams: (com.example.utils.ColorAdjustParams) -> Unit = {
        backing.applyColorAdjustParamsToTarget(it)
    }
    val onTriggerAutoAdjust: () -> Unit = { backing.triggerAutoAdjust() }
    val onAddAdjustmentLayer: () -> Unit = { backing.addAdjustmentLayerClip() }
    val onApplyAdjustToAll: () -> Unit = { backing.applyCurrentAdjustmentsToAllMainClips() }
    val onResetSingleAdjust: (String) -> Unit = { backing.resetSingleAdjustmentField(it) }
    val onResetAllAdjust: () -> Unit = { backing.resetAllActiveAdjustments() }
    val onSetComparingOriginal: (Boolean) -> Unit = { backing.isComparingAdjustmentOriginal = it }
    val onRefreshAdjustmentPresets: (Context) -> Unit = { backing.refreshAdjustmentPresets(it) }
    val onSaveAdjustmentPreset: (String) -> Unit = { backing.saveCurrentAdjustmentAsPreset(it) }
    val onApplyAdjustmentPreset: (com.example.utils.SavedEffectPreset) -> Unit = {
        backing.applySavedAdjustmentPreset(it)
    }
    val onDeleteAdjustmentPreset: (String) -> Unit = { backing.deleteSavedAdjustmentPreset(it) }
}

@Composable
fun MiniToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trackWidth: Dp = 32.dp,
    trackHeight: Dp = 18.dp
) {
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val trackBg = if (checked) Color(0xFF10B981) else if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1)
    val thumbSize = (trackHeight - 4.dp).coerceAtLeast(10.dp)

    Box(
        modifier = modifier
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(2.dp)
            .width(trackWidth)
            .height(trackHeight)
            .clip(RoundedCornerShape(trackHeight / 2))
            .background(trackBg)
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..100f,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = activeColor.copy(alpha = 0.25f),
    onValueChangeFinished: () -> Unit = {}
) {
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentEnabled by rememberUpdatedState(enabled)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    var isDragging by remember { mutableStateOf(false) }

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .semantics(mergeDescendants = true) {
                if (currentEnabled) {
                    setProgress { target ->
                        val clamped = target.coerceIn(valueRange.start, valueRange.endInclusive)
                        currentOnValueChange(clamped)
                        currentOnValueChangeFinished()
                        true
                    }
                }
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val thumbPadPx = 8.dp.toPx()
                    val totalW = size.width.toFloat().coerceAtLeast(1f)
                    val usableW = (totalW - thumbPadPx * 2f).coerceAtLeast(1f)
                    fun xToVal(px: Float): Float {
                        val frac = ((px - thumbPadPx) / usableW).coerceIn(0f, 1f)
                        return valueRange.start + frac * span
                    }
                    isDragging = true
                    currentOnValueChange(xToVal(down.position.x))
                    down.consume()

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            currentOnValueChange(xToVal(change.position.x))
                            change.consume()
                        }
                    } finally {
                        isDragging = false
                        currentOnValueChangeFinished()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val totalWidth = maxWidth
        val thumbSize = if (isDragging) 18.dp else 15.dp
        val trackHeight = if (isDragging) 4.5.dp else 3.5.dp
        val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        val usableDp = (totalWidth - thumbSize).coerceAtLeast(0.dp)
        val thumbOffset = usableDp * fraction
        val activeWidth = (thumbOffset + thumbSize / 2f).coerceIn(0.dp, totalWidth)

        // Background track line
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(trackHeight / 2))
                .background(inactiveColor)
        )

        // Active live progress line ending right at the thumb center
        Box(
            modifier = Modifier
                .width(activeWidth)
                .height(trackHeight)
                .clip(RoundedCornerShape(trackHeight / 2))
                .background(activeColor)
        )

        // Interactive halo while dragging for clear tactile feedback
        if (isDragging) {
            Box(
                modifier = Modifier
                    .offset(x = (thumbOffset - 5.dp).coerceAtLeast(0.dp))
                    .size(thumbSize + 10.dp)
                    .clip(CircleShape)
                    .background(activeColor.copy(alpha = 0.25f))
            )
        }

        // Draggable thumb circle
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(activeColor)
                .border(2.dp, Color.White, CircleShape)
        )
    }
}

@Composable
fun LayersSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    val currentLayerOrder by rememberUpdatedState(state.orderedLayerTokens)
    val currentOnReorderLayerTokens by rememberUpdatedState(state.onReorderLayerTokens)
    var draggingToken by remember { mutableStateOf<String?>(null) }
    var dragAccumY by remember { mutableFloatStateOf(0f) }
    var renameTargetLayer by remember { mutableStateOf<EditorLayerSummary?>(null) }
    var renameDraftText by remember { mutableStateOf("") }

    val activeLayers = state.layerSummaries

    if (renameTargetLayer != null) {
        val target = renameTargetLayer!!
        AlertDialog(
            onDismissRequest = { renameTargetLayer = null },
            title = { Text("Rename Layer", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameDraftText,
                    onValueChange = { renameDraftText = it },
                    singleLine = true,
                    label = { Text("Layer Name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = renameDraftText.trim()
                        if (cleaned.isNotEmpty()) {
                            state.onRenameLayerByToken(target.trackKey, target.clipId, cleaned)
                        }
                        renameTargetLayer = null
                    }
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetLayer = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Project Layers (${activeLayers.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
            Text("Tap to select · ↑↓ or Hold ↕", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = subTextColor)
        }

        if (activeLayers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No active layers in this project yet. Add a video, photo, audio, or text layer to manage stacking.",
                    fontSize = 10.sp,
                    color = subTextColor,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            activeLayers.forEachIndexed { visibleIdx, layer ->
                val track = layer.trackKey
                val token = layer.layerToken
                val tagSuffix = layer.clipId ?: track
                key(token) {
                    val isHidden = layer.isHidden
                    val isLocked = layer.isLocked
                    val isSelected = if (layer.clipId != null) {
                        state.selectedClipId == layer.clipId
                    } else {
                        (state.selectedTrackKey ?: state.selectedTrackType) == track && state.selectedClipId == null
                    }
                    val isBeingDragged = draggingToken == token
                    val layerIcon = when {
                        track == "audio" || layer.mediaType.equals("Audio", ignoreCase = true) -> Icons.Default.MusicNote
                        track == "text" -> Icons.Default.TextFields
                        track == "effect" -> Icons.Default.AutoFixHigh
                        layer.mediaType.equals("Photo", ignoreCase = true) -> Icons.Default.Image
                        else -> Icons.Default.Movie
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("layer_row_$tagSuffix")
                            .zIndex(if (isBeingDragged) 100f else 1f)
                            .graphicsLayer {
                                scaleX = if (isBeingDragged) 1.03f else 1.0f
                                scaleY = if (isBeingDragged) 1.03f else 1.0f
                                shadowElevation = if (isBeingDragged) 16f else 0f
                                alpha = if (isBeingDragged) 0.95f else 1.0f
                            }
                            .background(
                                when {
                                    isBeingDragged -> themeState.activeGlowColor.copy(alpha = 0.25f)
                                    isSelected -> themeState.activeGlowColor.copy(alpha = 0.14f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                },
                                RoundedCornerShape(8.dp)
                            )
                            .border(
                                width = if (isBeingDragged || isSelected) 1.5.dp else 1.dp,
                                color = if (isBeingDragged || isSelected) themeState.activeGlowColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable { state.onSelectLayerByToken(track, layer.clipId) }
                            .pointerInput(token) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingToken = token
                                        dragAccumY = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumY += dragAmount.y
                                        val rowHeightPx = with(density) { 40.dp.toPx() }

                                        while (dragAccumY > rowHeightPx) {
                                            val currentIdx = currentLayerOrder.indexOf(token)
                                            if (currentIdx != -1 && currentIdx < currentLayerOrder.lastIndex) {
                                                val list = currentLayerOrder.toMutableList()
                                                val temp = list[currentIdx]
                                                list[currentIdx] = list[currentIdx + 1]
                                                list[currentIdx + 1] = temp
                                                currentOnReorderLayerTokens(list)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                dragAccumY -= rowHeightPx
                                            } else {
                                                break
                                            }
                                        }
                                        while (dragAccumY < -rowHeightPx) {
                                            val currentIdx = currentLayerOrder.indexOf(token)
                                            if (currentIdx > 0) {
                                                val list = currentLayerOrder.toMutableList()
                                                val temp = list[currentIdx]
                                                list[currentIdx] = list[currentIdx - 1]
                                                list[currentIdx - 1] = temp
                                                currentOnReorderLayerTokens(list)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                dragAccumY += rowHeightPx
                                            } else {
                                                break
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        draggingToken = null
                                        dragAccumY = 0f
                                    },
                                    onDragCancel = {
                                        draggingToken = null
                                        dragAccumY = 0f
                                    }
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "☰",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isBeingDragged) themeState.activeGlowColor else themeState.activeGlowColor.copy(alpha = 0.7f)
                            )

                            IconButton(
                                onClick = { state.onToggleLayerHidden(track, layer.clipId) },
                                modifier = Modifier.size(24.dp).testTag("layer_visibility_$tagSuffix")
                            ) {
                                Icon(
                                    imageVector = if (isHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle Visibility",
                                    tint = if (isHidden) MaterialTheme.colorScheme.error else textColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            IconButton(
                                onClick = { state.onToggleLayerLocked(track, layer.clipId) },
                                modifier = Modifier.size(24.dp).testTag("layer_lock_$tagSuffix")
                            ) {
                                Icon(
                                    imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = "Toggle Lock",
                                    tint = if (isLocked) themeState.activeGlowColor else subTextColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            Icon(
                                imageVector = layerIcon,
                                contentDescription = layer.mediaType,
                                tint = if (isSelected) themeState.activeGlowColor else subTextColor,
                                modifier = Modifier.size(14.dp)
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = layer.displayName,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) themeState.activeGlowColor else textColor,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${layer.mediaType} · ${track.uppercase()}",
                                    fontSize = 8.sp,
                                    color = subTextColor,
                                    maxLines = 1
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    renameTargetLayer = layer
                                    renameDraftText = layer.displayName
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Rename Layer",
                                    tint = subTextColor,
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            IconButton(
                                onClick = { state.onDeleteLayerByToken(track, layer.clipId) },
                                modifier = Modifier.size(24.dp).testTag("layer_delete_$tagSuffix")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete Layer",
                                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            IconButton(
                                onClick = { state.onSwapLayerUp(layer.clipId, track) },
                                modifier = Modifier.size(24.dp).testTag("layer_up_$tagSuffix"),
                                enabled = visibleIdx > 0
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowUpward,
                                    contentDescription = "Move Layer Up",
                                    tint = if (visibleIdx > 0) textColor else subTextColor.copy(alpha = 0.35f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            IconButton(
                                onClick = { state.onSwapLayerDown(layer.clipId, track) },
                                modifier = Modifier.size(24.dp).testTag("layer_down_$tagSuffix"),
                                enabled = visibleIdx < activeLayers.lastIndex
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Move Layer Down",
                                    tint = if (visibleIdx < activeLayers.lastIndex) textColor else subTextColor.copy(alpha = 0.35f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PositionSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    var activeSubMode by remember { mutableStateOf("Move") }
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    val isOverlay = state.selectedTrackType == "overlay"
    val currentPosX = if (isOverlay) state.overlayPositionX else state.positionX
    val currentPosY = if (isOverlay) state.overlayPositionY else state.positionY
    val currentScale = if (isOverlay) state.overlayScale else state.mainMediaScale
    val currentRotation = if (isOverlay) state.overlayRotation else state.positionZRotation

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        // TOP CONTROLS: [ Move ] | [ Rotate ] | [ Zoom ] + small [ ↺ Reset ]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isDark) Color(0xFF1E202B) else Color(0xFFE2E8F0))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE
                val selectedTextColor = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White

                listOf("Move", "Rotate", "Zoom").forEach { mode ->
                    val isSelected = activeSubMode == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) themeState.activeGlowColor else Color.Transparent)
                            .clickable { activeSubMode = mode }
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                            color = if (isSelected) selectedTextColor else textColor
                        )
                    }
                }
            }

            // Small Reset Button beside the three buttons
            IconButton(
                onClick = {
                    state.onSaveHistory("Reset Transform")
                    when (activeSubMode) {
                        "Move" -> {
                            if (isOverlay) {
                                state.onOverlayPositionXChange(0f)
                                state.onOverlayPositionYChange(0f)
                            } else {
                                state.onPositionXChange(0f)
                                state.onPositionYChange(0f)
                            }
                        }
                        "Rotate" -> {
                            if (isOverlay) state.onOverlayRotationChange(0f) else state.onPositionZRotationChange(0f)
                        }
                        "Zoom" -> {
                            if (isOverlay) state.onOverlayScaleChange(1.0f) else state.onMainMediaScaleChange(1.0f)
                        }
                    }
                    state.onAlertToastMessageChange("↺ $activeSubMode reset")
                    state.onShowToastNotificationChange(true)
                },
                modifier = Modifier
                    .size(28.dp)
                    .background(if (isDark) Color(0xFF1E202B) else Color(0xFFE2E8F0), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset",
                    tint = textColor,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        // CONTENT BASED ON ACTIVE SUB-MODE (MOVE | ROTATE | ZOOM)
        when (activeSubMode) {
            "Move" -> {
                // Quick D-Pad Nudge Buttons
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        onClick = {
                            val newY = (currentPosY - 20f).coerceIn(-1000f, 1000f)
                            if (isOverlay) state.onOverlayPositionYChange(newY) else state.onPositionYChange(newY)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("Up", color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val newY = (currentPosY + 20f).coerceIn(-1000f, 1000f)
                            if (isOverlay) state.onOverlayPositionYChange(newY) else state.onPositionYChange(newY)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("Down", color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val newX = (currentPosX - 20f).coerceIn(-800f, 800f)
                            if (isOverlay) state.onOverlayPositionXChange(newX) else state.onPositionXChange(newX)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("Left", color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val newX = (currentPosX + 20f).coerceIn(-800f, 800f)
                            if (isOverlay) state.onOverlayPositionXChange(newX) else state.onPositionXChange(newX)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("Right", color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            if (isOverlay) {
                                state.onOverlayPositionXChange(0f)
                                state.onOverlayPositionYChange(0f)
                            } else {
                                state.onPositionXChange(0f)
                                state.onPositionYChange(0f)
                            }
                        },
                        modifier = Modifier.weight(0.9f).height(28.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor.copy(alpha = 0.25f))
                    ) {
                        Text("🎯 0,0", color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("X: ${currentPosX.toInt()} px", fontSize = 9.sp, color = subTextColor)
                    Text("Touch canvas with finger to move freely", fontSize = 8.sp, color = subTextColor)
                }
                Slider(
                    value = currentPosX.coerceIn(-600f, 600f),
                    onValueChange = { if (isOverlay) state.onOverlayPositionXChange(it) else state.onPositionXChange(it) },
                    valueRange = -600f..600f,
                    modifier = Modifier.height(24.dp)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Y: ${currentPosY.toInt()} px", fontSize = 9.sp, color = subTextColor)
                }
                Slider(
                    value = currentPosY.coerceIn(-600f, 600f),
                    onValueChange = { if (isOverlay) state.onOverlayPositionYChange(it) else state.onPositionYChange(it) },
                    valueRange = -600f..600f,
                    modifier = Modifier.height(24.dp)
                )
            }
            "Rotate" -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            val newRot = currentRotation - 90f
                            if (isOverlay) state.onOverlayRotationChange(newRot) else state.onPositionZRotationChange(newRot)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("⟲ -90°", fontSize = 9.sp, color = textColor)
                    }
                    Button(
                        onClick = {
                            val newRot = currentRotation + 90f
                            if (isOverlay) state.onOverlayRotationChange(newRot) else state.onPositionZRotationChange(newRot)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("⟳ +90°", fontSize = 9.sp, color = textColor)
                    }
                    Button(
                        onClick = {
                            if (isOverlay) state.onOverlayRotationChange(0f) else state.onPositionZRotationChange(0f)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor.copy(alpha = 0.25f))
                    ) {
                        Text("0° Straight", fontSize = 9.sp, color = textColor)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Rotation Angle: ${currentRotation.toInt()}°", fontSize = 9.sp, color = subTextColor)
                    Text("Rotate with 2 fingers on canvas", fontSize = 8.sp, color = subTextColor)
                }
                Slider(
                    value = currentRotation,
                    onValueChange = { if (isOverlay) state.onOverlayRotationChange(it) else state.onPositionZRotationChange(it) },
                    valueRange = -180f..180f,
                    modifier = Modifier.height(24.dp)
                )
            }
            "Zoom" -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            if (isOverlay) state.onOverlayScaleChange(1.0f) else state.onMainMediaScaleChange(1.0f)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor.copy(alpha = 0.25f))
                    ) {
                        Text("Fit 1.0x", fontSize = 9.sp, color = textColor)
                    }
                    Button(
                        onClick = {
                            if (isOverlay) state.onOverlayScaleChange(1.5f) else state.onMainMediaScaleChange(1.5f)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("1.5x", fontSize = 9.sp, color = textColor)
                    }
                    Button(
                        onClick = {
                            if (isOverlay) state.onOverlayScaleChange(2.0f) else state.onMainMediaScaleChange(2.0f)
                        },
                        modifier = Modifier.weight(1f).height(28.dp),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text("2.0x", fontSize = 9.sp, color = textColor)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Scale: ${String.format(java.util.Locale.US, "%.2f", currentScale)}x", fontSize = 9.sp, color = subTextColor)
                    Text("Pinch or drag corners/edges on canvas", fontSize = 8.sp, color = subTextColor)
                }
                Slider(
                    value = currentScale,
                    onValueChange = { if (isOverlay) state.onOverlayScaleChange(it) else state.onMainMediaScaleChange(it) },
                    valueRange = 0.25f..4.0f,
                    modifier = Modifier.height(24.dp)
                )
            }
        }
    }
}

@Composable
fun CropSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val applyTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
    val targetName = when (state.selectedTrackType) {
        "overlay" -> "Overlay Layer (PIP)"
        else -> "Main Layer (Video / Photo)"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Crop,
                    contentDescription = "Crop",
                    tint = themeState.activeGlowColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    "CROP: $targetName",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = themeState.activeGlowColor
                )
            }

            // Reset Full (single Discard / Apply actions live in ToolSettingsDrawerContent)
            OutlinedButton(
                onClick = {
                    state.onResetCrop()
                },
                modifier = Modifier.height(26.dp).testTag("crop_reset_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, themeState.activeGlowColor.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = themeState.activeGlowColor)
            ) {
                Text("Reset", fontSize = 9.sp, color = themeState.activeGlowColor)
            }
        }

        // Aspect Ratio presets (Strictly layer crop — NEVER alters project canvas currentRatio or zoom)
        Text("Aspect Ratio Presets:", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        ) {
            val presets = listOf("Free", "1:1", "9:16", "16:9", "4:3", "3:4", "2:3", "Circle")
            presets.forEach { name ->
                val isCircle = name == "Circle"
                val isSelected = if (isCircle) state.isCircleCrop else (!state.isCircleCrop && state.activeCropPreset == name)
                Box(
                    modifier = Modifier
                        .height(28.dp)
                        .testTag("crop_preset_${name.lowercase()}")
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable {
                            state.onActiveCropPresetChange(name)
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        name,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (state.isCircleCrop) {
            // Dedicated True 1:1 Circle Crop Controls (Size % + Independent Center Position)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Circle Size: ${state.circleSizePct.toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "Center: ${(state.circleCenterX * 100).toInt()}%, ${(state.circleCenterY * 100).toInt()}%",
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = state.circleSizePct.coerceIn(10f, 100f),
                    onValueChange = { state.onCircleSizePctChange(it.coerceIn(10f, 100f)) },
                    valueRange = 10f..100f,
                    modifier = Modifier.height(22.dp).testTag("circle_crop_size_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Drag circle on canvas to move freely (Always 1:1)",
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            state.onCircleCenterXChange(0.5f)
                            state.onCircleCenterYChange(0.5f)
                        },
                        modifier = Modifier.height(24.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text("Center", fontSize = 8.sp)
                    }
                }
            }
        } else {
            // Precision 4-edge crop sliders
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crop Left", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${state.cropLeft.toInt()}%", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = state.cropLeft.coerceIn(0f, 95f),
                            onValueChange = {
                                state.onCropPresetFreeQuiet()
                                state.onCropLeftChange(it.coerceIn(0f, (state.cropRight - 5f).coerceAtLeast(0f)))
                            },
                            valueRange = 0f..95f,
                            modifier = Modifier.height(20.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crop Right", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${state.cropRight.toInt()}%", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = state.cropRight.coerceIn(5f, 100f),
                            onValueChange = {
                                state.onCropPresetFreeQuiet()
                                state.cropRightChange(it.coerceIn((state.cropLeft + 5f).coerceAtMost(100f), 100f))
                            },
                            valueRange = 5f..100f,
                            modifier = Modifier.height(20.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crop Top", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${state.cropTop.toInt()}%", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = state.cropTop.coerceIn(0f, 95f),
                            onValueChange = {
                                state.onCropPresetFreeQuiet()
                                state.onCropTopChange(it.coerceIn(0f, (state.cropBottom - 5f).coerceAtLeast(0f)))
                            },
                            valueRange = 0f..95f,
                            modifier = Modifier.height(20.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crop Bottom", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${state.cropBottom.toInt()}%", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = state.cropBottom.coerceIn(5f, 100f),
                            onValueChange = {
                                state.onCropPresetFreeQuiet()
                                state.onCropBottomChange(it.coerceIn((state.cropTop + 5f).coerceAtMost(100f), 100f))
                            },
                            valueRange = 5f..100f,
                            modifier = Modifier.height(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SpeedSettingsView(state: EditorStateHolder) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Speed Multiplier", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${state.speedMultiplier}x", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = state.speedMultiplier,
            onValueChange = { state.onSpeedMultiplierChange(it) },
            onValueChangeFinished = { state.onSaveHistory("Adjust Speed to ${state.speedMultiplier}x") },
            valueRange = 0.25f..4.0f,
            modifier = Modifier.height(24.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f).forEach { s ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                        .background(
                            if (kotlin.math.abs(state.speedMultiplier - s) < 0.05f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(6.dp)
                        )
                        .clickable {
                            state.onSaveHistory("Set Speed to ${s}x")
                            state.onSpeedMultiplierChange(s)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (s == 1.0f) "1x" else "${s}x",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (kotlin.math.abs(state.speedMultiplier - s) < 0.05f) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun TrimSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val duration = (state.trimEndSecs - state.trimStartSecs).coerceAtLeast(0.1f)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Active Target & Duration Summary Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = if (state.activeClipName.isNotEmpty()) "TRIMMING: ${state.activeClipName.uppercase()}" else "ACTIVE CLIP RANGE",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    color = subTextColor,
                    maxLines = 1
                )
                Text(
                    text = String.format("In: %04.1fs  ➔  Out: %04.1fs", state.trimStartSecs, state.trimEndSecs),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = String.format("Length: %.1fs", duration),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Start Cut (In Point) Control
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).background(Color(0xFFFFD700), CircleShape))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Start Point (In Cut)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { state.onTrimStartSecsChange((state.trimStartSecs - 0.1f).coerceAtLeast(0f)) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Text("-", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(String.format("%.1fs", state.trimStartSecs), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    IconButton(
                        onClick = { state.onTrimStartSecsChange((state.trimStartSecs + 0.1f).coerceAtMost(state.trimEndSecs - 0.2f)) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Text("+", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Slider(
                value = state.trimStartSecs,
                onValueChange = { state.onTrimStartSecsChange(it) },
                valueRange = 0f..(state.trimEndSecs - 0.2f).coerceAtLeast(0.1f),
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFFFD700),
                    activeTrackColor = Color(0xFFFFD700)
                ),
                modifier = Modifier.testTag("trim_start_slider")
            )
        }

        // End Cut (Out Point) Control
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).background(Color(0xFFFFD700), CircleShape))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("End Point (Out Cut)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { state.onTrimEndSecsChange((state.trimEndSecs - 0.1f).coerceAtLeast(state.trimStartSecs + 0.2f)) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Text("-", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(String.format("%.1fs", state.trimEndSecs), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    IconButton(
                        onClick = { state.onTrimEndSecsChange((state.trimEndSecs + 0.1f).coerceAtMost(state.maxProjectDurationSecs)) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Text("+", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Slider(
                value = state.trimEndSecs,
                onValueChange = { state.onTrimEndSecsChange(it) },
                valueRange = (state.trimStartSecs + 0.2f)..state.maxProjectDurationSecs.coerceAtLeast(state.trimStartSecs + 0.2f),
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFFFD700),
                    activeTrackColor = Color(0xFFFFD700)
                ),
                modifier = Modifier.testTag("trim_end_slider")
            )
        }

        // Quick Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = { state.onTrimStartToPlayhead() },
                modifier = Modifier.weight(1f).height(32.dp),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text("Set In at Playhead", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = { state.onTrimEndToPlayhead() },
                modifier = Modifier.weight(1f).height(32.dp),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text("Set Out at Playhead", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = { state.onTrimReset() },
                modifier = Modifier.height(32.dp),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Reset Trim", modifier = Modifier.size(12.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Reset", fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Prominent Apply Trim Button
        val trimTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
        Button(
            onClick = { state.onApplyTrim() },
            modifier = Modifier.fillMaxWidth().height(36.dp).enchantedGlow(glowColor = themeState.activeGlowColor, radius = 8.dp, enabled = themeState.isGlowEnabled).testTag("apply_trim_button"),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
        ) {
            Icon(Icons.Default.ContentCut, contentDescription = "Apply Trim", tint = trimTextColor, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Apply Trim (Length: ${String.format("%.1fs", duration)})",
                color = trimTextColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun SoundSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val isLayerSelected = state.selectedTrackType != null

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        if (isLayerSelected) {
            // SINGLE LAYER / CLIP SOUND CONTROLS
            val trackLabel = when (state.selectedTrackType) {
                "main" -> "MAIN VIDEO"
                "audio" -> "AUDIO TRACK"
                "overlay" -> "OVERLAY PIP"
                "text" -> "TEXT TRACK"
                else -> "LAYER"
            }

            // Header Banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (state.selectedClipIsMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Sound",
                        tint = if (state.selectedClipIsMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = if (state.activeClipName.isNotEmpty()) state.activeClipName.uppercase() else "SELECTED LAYER",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = textColor,
                            maxLines = 1
                        )
                        Text(
                            text = "$trackLabel • ${if (state.selectedClipIsMuted) "MUTED" else "${(state.selectedClipVolume * 100).toInt()}% VOLUME"}",
                            fontSize = 9.sp,
                            color = if (state.selectedClipIsMuted) Color(0xFFEF4444) else subTextColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Mute Toggle Button
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (state.selectedClipIsMuted) Color(0xFFEF4444).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, if (state.selectedClipIsMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.clickable {
                        val newMuted = !state.selectedClipIsMuted
                        state.onSelectedClipIsMutedChange(newMuted)
                        state.onSaveHistory(if (newMuted) "Mute Layer" else "Unmute Layer")
                        state.onAlertToastMessageChange(if (newMuted) "🔇 Layer muted" else "🔊 Layer unmuted")
                        state.onShowToastNotificationChange(true)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (state.selectedClipIsMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Mute",
                            tint = if (state.selectedClipIsMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (state.selectedClipIsMuted) "Unmute" else "Mute",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (state.selectedClipIsMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Volume Slider & Quick Presets
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Layer Volume", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                    Text(
                        text = if (state.selectedClipIsMuted) "0% (Muted)" else "${(state.selectedClipVolume * 100).toInt()}%",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (state.selectedClipIsMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary
                    )
                }

                Slider(
                    value = if (state.selectedClipIsMuted) 0f else state.selectedClipVolume,
                    onValueChange = {
                        if (state.selectedClipIsMuted) state.onSelectedClipIsMutedChange(false)
                        state.onSelectedClipVolumeChange(it)
                    },
                    onValueChangeFinished = {
                        state.onSaveHistory("Adjust Volume to ${(state.selectedClipVolume * 100).toInt()}%")
                    },
                    valueRange = 0f..2.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.height(24.dp).testTag("layer_volume_slider")
                )

                // Quick Volume Presets
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val volPresets = listOf(
                        "0% (Mute)" to 0.0f,
                        "50%" to 0.5f,
                        "100%" to 1.0f,
                        "150%" to 1.5f,
                        "200% (Max)" to 2.0f
                    )
                    volPresets.forEach { (label, volVal) ->
                        val isSelected = !state.selectedClipIsMuted && kotlin.math.abs(state.selectedClipVolume - volVal) < 0.05f
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    state.onSaveHistory("Set Volume $label")
                                    if (volVal == 0f) {
                                        state.onSelectedClipIsMutedChange(true)
                                    } else {
                                        state.onSelectedClipIsMutedChange(false)
                                        state.onSelectedClipVolumeChange(volVal)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Voice Pitch & Frequency Shifter
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Voice Pitch / Tone", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                    }
                    Text(
                        text = when {
                            kotlin.math.abs(state.selectedClipPitch - 1.0f) < 0.05f -> "Original (1.0x)"
                            state.selectedClipPitch < 1.0f -> "Low Pitch (${String.format("%.2f", state.selectedClipPitch)}x)"
                            else -> "High Pitch (${String.format("%.2f", state.selectedClipPitch)}x)"
                        },
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Slider(
                    value = state.selectedClipPitch,
                    onValueChange = { state.onSelectedClipPitchChange(it) },
                    onValueChangeFinished = { state.onSaveHistory("Adjust Pitch ${state.selectedClipPitch}x") },
                    valueRange = 0.5f..1.8f,
                    colors = SliderDefaults.colors(
                        thumbColor = themeState.activeGlowColor,
                        activeTrackColor = themeState.activeGlowColor
                    ),
                    modifier = Modifier.height(24.dp).testTag("layer_pitch_slider")
                )

                // Quick Pitch Presets
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val pitchPresets = listOf(
                        "Deep (-4st)" to 0.75f,
                        "Low (-2st)" to 0.88f,
                        "Normal (1.0x)" to 1.0f,
                        "Bright (+2st)" to 1.15f,
                        "Chipmunk (+6st)" to 1.45f
                    )
                    pitchPresets.forEach { (label, pVal) ->
                        val isSelected = kotlin.math.abs(state.selectedClipPitch - pVal) < 0.05f
                        val presetTextColor = if (isSelected) {
                            if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
                        } else MaterialTheme.colorScheme.onSurfaceVariant
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) themeState.activeGlowColor else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    state.onSaveHistory("Set Pitch $label")
                                    state.onSelectedClipPitchChange(pVal)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = presetTextColor
                            )
                        }
                    }
                }
            }

            // Voice FX Filters / Changer
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.secondary)
                        Text("Voice Changer & FX Filters", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                    }
                    Text(
                        text = state.selectedClipVoiceFilter,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    val filters = listOf(
                        "None" to "Original",
                        "Deep Voice" to "🎤 Deep",
                        "Chipmunk" to "🐿️ Chipmunk",
                        "Robot" to "🤖 Robot",
                        "Echo" to "🏔️ Echo",
                        "Megaphone" to "📢 Megaphone",
                        "Studio" to "🎙️ Studio",
                        "Denoiser" to "🔇 Denoise"
                    )
                    filters.forEach { (filterKey, display) ->
                        val isSelected = state.selectedClipVoiceFilter.equals(filterKey, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .height(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    state.onSaveHistory("Voice Filter $filterKey")
                                    state.onSelectedClipVoiceFilterChange(filterKey)
                                    state.onAlertToastMessageChange("Applied $display voice effect")
                                    state.onShowToastNotificationChange(true)
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = display,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Audio Fade In / Fade Out
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Fade In
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fade In", fontSize = 8.sp, color = subTextColor)
                        Text("${String.format("%.1f", state.selectedClipFadeInSecs)}s", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = state.selectedClipFadeInSecs,
                        onValueChange = { state.onSelectedClipFadeInSecsChange(it) },
                        onValueChangeFinished = { state.onSaveHistory("Adjust Fade In") },
                        valueRange = 0f..3.0f,
                        modifier = Modifier.height(20.dp)
                    )
                }

                // Fade Out
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fade Out", fontSize = 8.sp, color = subTextColor)
                        Text("${String.format("%.1f", state.selectedClipFadeOutSecs)}s", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = state.selectedClipFadeOutSecs,
                        onValueChange = { state.onSelectedClipFadeOutSecsChange(it) },
                        onValueChangeFinished = { state.onSaveHistory("Adjust Fade Out") },
                        valueRange = 0f..3.0f,
                        modifier = Modifier.height(20.dp)
                    )
                }
            }
        } else {
            // MASTER AUDIO & ALL LAYERS MIXER (WHEN UNSELECTED)
            // Master Header Banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (state.isMasterMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.Default.Tune,
                        contentDescription = "Master Mixer",
                        tint = if (state.isMasterMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "MASTER SOUND & ALL LAYERS MIXER",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = textColor
                        )
                        Text(
                            text = if (state.isMasterMuted) "PROJECT AUDIO MUTED" else "MASTER OUTPUT: ${(state.masterVolume * 100).toInt()}%",
                            fontSize = 9.sp,
                            color = if (state.isMasterMuted) Color(0xFFEF4444) else subTextColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Master Mute Toggle
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (state.isMasterMuted) Color(0xFFEF4444).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, if (state.isMasterMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.clickable {
                        val newMuted = !state.isMasterMuted
                        state.onIsMasterMutedChange(newMuted)
                        state.onSaveHistory(if (newMuted) "Mute Master Audio" else "Unmute Master Audio")
                        state.onAlertToastMessageChange(if (newMuted) "🔇 Master project audio muted" else "🔊 Master project audio enabled")
                        state.onShowToastNotificationChange(true)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isMasterMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = if (state.isMasterMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (state.isMasterMuted) "Unmute All" else "Mute All",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (state.isMasterMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Master Volume Slider
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Master Output Level", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textColor)
                    Text("${(state.masterVolume * 100).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.secondary)
                }
                Slider(
                    value = if (state.isMasterMuted) 0f else state.masterVolume,
                    onValueChange = {
                        if (state.isMasterMuted) state.onIsMasterMutedChange(false)
                        state.onMasterVolumeChange(it)
                    },
                    onValueChangeFinished = { state.onSaveHistory("Master Volume ${(state.masterVolume * 100).toInt()}%") },
                    valueRange = 0f..2.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.secondary,
                        activeTrackColor = MaterialTheme.colorScheme.secondary
                    ),
                    modifier = Modifier.height(22.dp)
                )
            }

            // Multi-Track Mixers Grid
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Track Balance Mixers:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = subTextColor)

                // 1. Main Video Track Volume
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Main Video", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp), color = textColor)
                    Slider(
                        value = state.mainTrackVolume,
                        onValueChange = { state.onMainTrackVolumeChange(it) },
                        valueRange = 0f..2.0f,
                        modifier = Modifier.weight(1f).height(20.dp)
                    )
                    Text("${(state.mainTrackVolume * 100).toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }

                // 2. Audio Track Volume
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Audio Layer", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp), color = textColor)
                    Slider(
                        value = state.audioTrackVolume,
                        onValueChange = { state.onAudioTrackVolumeChange(it) },
                        valueRange = 0f..2.0f,
                        modifier = Modifier.weight(1f).height(20.dp)
                    )
                    Text("${(state.audioTrackVolume * 100).toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }

                // 3. Overlay Track Volume
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Overlay Layer", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp), color = textColor)
                    Slider(
                        value = state.overlayTrackVolume,
                        onValueChange = { state.onOverlayTrackVolumeChange(it) },
                        valueRange = 0f..2.0f,
                        modifier = Modifier.weight(1f).height(20.dp)
                    )
                    Text("${(state.overlayTrackVolume * 100).toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }

            // Smart Audio Processing Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Auto Ducking
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (state.audioDuckingEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            state.onAudioDuckingEnabledChange(!state.audioDuckingEnabled)
                            state.onAlertToastMessageChange(if (!state.audioDuckingEnabled) "Audio Ducking enabled" else "Audio Ducking disabled")
                            state.onShowToastNotificationChange(true)
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Hearing,
                            contentDescription = null,
                            tint = if (state.audioDuckingEnabled) MaterialTheme.colorScheme.primary else subTextColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Column {
                            Text("Voice Ducking", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = textColor)
                            Text(if (state.audioDuckingEnabled) "Active (Auto BGM duck)" else "Off", fontSize = 7.sp, color = subTextColor)
                        }
                    }
                }

                // AI Noise Reduction
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (state.noiseReductionEnabled) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            state.onNoiseReductionEnabledChange(!state.noiseReductionEnabled)
                            state.onAlertToastMessageChange(if (!state.noiseReductionEnabled) "🔇 AI Noise Reduction active" else "Noise Reduction disabled")
                            state.onShowToastNotificationChange(true)
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = if (state.noiseReductionEnabled) MaterialTheme.colorScheme.secondary else subTextColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Column {
                            Text("AI Denoiser", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = textColor)
                            Text(if (state.noiseReductionEnabled) "Active (Hiss removal)" else "Off", fontSize = 7.sp, color = subTextColor)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MotionTrackSettingsView(
    state: EditorStateHolder,
    onClose: () -> Unit = {}
) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val purpleHighlight = themeState.activeGlowColor
    val selectedTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
    val unselectedBg = if (isDark) Color(0xFF161626) else Color(0xFFE2E8F0)
    val unselectedBorder = if (isDark) Color(0xFF282840) else Color(0xFFCBD5E1)
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    val currentLayer = state.selectedTrackType
    val isLayerSelected = currentLayer != null
    val layerLabel = when (currentLayer) {
        "overlay" -> "O1 Overlay PIP"
        "text" -> "T1 Title Text"
        "null_layer" -> "3D Null Camera"
        "main" -> "V1 Main Video"
        else -> "None Selected"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // 1. Header with Title, Active Layer Badge, and Close Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "MOTION TRACKER",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = purpleHighlight,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (isLayerSelected) purpleHighlight.copy(alpha = 0.18f) else unselectedBg,
                        border = BorderStroke(1.dp, if (isLayerSelected) purpleHighlight.copy(alpha = 0.4f) else unselectedBorder)
                    ) {
                        Text(
                            text = if (isLayerSelected) layerLabel else "NO LAYER",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isLayerSelected) purpleHighlight else subTextColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        state.isTrackingProcessing -> "Tracking motion in progress (${state.motionTrackProgress.toInt()}%)"
                        isLayerSelected -> "Tracking, keyframes & crop isolate to $layerLabel"
                        else -> "Select a layer to enable motion tracking controls"
                    },
                    fontSize = 10.sp,
                    color = subTextColor
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("motion_track_close_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = subTextColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 2. Layer Switcher Row (Inline Selection & Switching)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val layers = if (state.availableLayers.isNotEmpty()) state.availableLayers else listOf("main", "overlay", "text")
            layers.forEach { layerKey ->
                val isSelected = currentLayer == layerKey
                val label = when (layerKey) {
                    "main" -> "V1 Main"
                    "overlay" -> "O1 Overlay"
                    "text" -> "T1 Text"
                    "null_layer" -> "3D Camera"
                    else -> layerKey.uppercase()
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) purpleHighlight else unselectedBg,
                    border = BorderStroke(1.dp, if (isSelected) purpleHighlight else unselectedBorder),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !state.isTrackingProcessing) {
                            state.onSelectTargetLayer(layerKey)
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = label,
                            tint = if (isSelected) selectedTextColor else subTextColor,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = label,
                            fontSize = 9.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) selectedTextColor else textColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (!isLayerSelected) {
            if (state.hasPendingMotionTrack) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { state.onDiscardPendingMotionTrack() },
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .testTag("motion_track_discard_button"),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = purpleHighlight),
                        border = BorderStroke(1.dp, purpleHighlight.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = purpleHighlight)
                        Spacer(Modifier.width(4.dp))
                        Text("Discard", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = purpleHighlight)
                    }

                    Button(
                        onClick = { state.onApplyPendingMotionTrack() },
                        modifier = Modifier
                            .weight(1.2f)
                            .height(36.dp)
                            .testTag("motion_track_apply_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = purpleHighlight),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = selectedTextColor)
                        Spacer(Modifier.width(4.dp))
                        Text("Apply Track", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = selectedTextColor)
                    }
                }
            } else if (state.isTrackingProcessing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("motion_track_progress_container"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tracking motion...",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor
                        )
                        Text(
                            text = "${state.motionTrackProgress.toInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = purpleHighlight
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.motionTrackProgress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = purpleHighlight,
                        trackColor = if (isDark) Color(0xFF26263A) else Color(0xFFE2E8F0)
                    )
                    Button(
                        onClick = { state.onCancelMotionTrack() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .testTag("motion_track_cancel_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Cancel Tracking",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            } else {
                // Disabled state warning notice
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isDark) Color(0xFF1E1B2E) else Color(0xFFF1F5F9),
                    border = BorderStroke(1.dp, unselectedBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = subTextColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Motion Tracker controls remain disabled until a valid layer is selected. Tap V1 Main, O1 Overlay, or T1 Text above to continue.",
                            fontSize = 10.sp,
                            color = subTextColor,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        } else {
            // 3. Mode Selection (FACE | BODY | CUSTOM)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val isFaceSelected = state.motionTrackMode == "Face"
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isFaceSelected) purpleHighlight else unselectedBg,
                    border = BorderStroke(1.dp, if (isFaceSelected) purpleHighlight else unselectedBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("motion_track_mode_face")
                        .clickable(enabled = !state.isTrackingProcessing && !state.isDetectingTarget) {
                            state.onClearMotionTrackError()
                            state.onDetectInitialTarget("Face")
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        if (state.isDetectingTarget && isFaceSelected) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                color = selectedTextColor,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Locating...",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = selectedTextColor
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Face,
                                contentDescription = "Face",
                                tint = if (isFaceSelected) selectedTextColor else textColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Face",
                                fontSize = 10.sp,
                                fontWeight = if (isFaceSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isFaceSelected) selectedTextColor else textColor
                            )
                        }
                    }
                }

                val isBodySelected = state.motionTrackMode == "Body"
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isBodySelected) purpleHighlight else unselectedBg,
                    border = BorderStroke(1.dp, if (isBodySelected) purpleHighlight else unselectedBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("motion_track_mode_body")
                        .clickable(enabled = !state.isTrackingProcessing && !state.isDetectingTarget) {
                            state.onClearMotionTrackError()
                            state.onDetectInitialTarget("Body")
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        if (state.isDetectingTarget && isBodySelected) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                color = selectedTextColor,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Locating...",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = selectedTextColor
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = "Body",
                                tint = if (isBodySelected) selectedTextColor else textColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Body",
                                fontSize = 10.sp,
                                fontWeight = if (isBodySelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isBodySelected) selectedTextColor else textColor
                            )
                        }
                    }
                }

                val isCustomSelected = state.motionTrackMode == "Custom"
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isCustomSelected) purpleHighlight else unselectedBg,
                    border = BorderStroke(1.dp, if (isCustomSelected) purpleHighlight else unselectedBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("motion_track_mode_custom")
                        .clickable(enabled = !state.isTrackingProcessing && !state.isDetectingTarget) {
                            state.onClearMotionTrackError()
                            state.onMotionTrackModeChange("Custom")
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusStrong,
                            contentDescription = "Custom",
                            tint = if (isCustomSelected) selectedTextColor else textColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Custom",
                            fontSize = 10.sp,
                            fontWeight = if (isCustomSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isCustomSelected) selectedTextColor else textColor
                        )
                    }
                }
            }

            // Candidate targets info when multiple detected (Checkpoint 2.B & 2.C)
            if (state.candidateTargetsCount > 1 && (state.motionTrackMode == "Face" || state.motionTrackMode == "Body")) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = purpleHighlight.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, purpleHighlight.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusStrong,
                            contentDescription = null,
                            tint = purpleHighlight,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${state.candidateTargetsCount} targets detected — tap #1-${state.candidateTargetsCount} on preview to switch",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            color = textColor
                        )
                    }
                }
            }

            // Detection failure alert banner with quick switch to Custom
            val errorMsg = state.motionTrackErrorMessage
            if (errorMsg != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFEF4444).copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("motion_track_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = errorMsg,
                                fontSize = 10.sp,
                                color = Color(0xFFEF4444),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(
                            onClick = {
                                state.onMotionTrackModeChange("Custom")
                                state.onClearMotionTrackError()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp)
                        ) {
                            Text(
                                text = "Use Custom",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFEF4444)
                            )
                        }
                    }
                }
            }

            // Custom target guidance note
            if (state.motionTrackMode == "Custom") {
                Text(
                    text = "• Drag precision corner reticle on preview to target any moving object",
                    fontSize = 9.sp,
                    color = purpleHighlight,
                    fontWeight = FontWeight.Medium
                )
            }

            // Object Size Slider (3% to 25% of video display width)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Object Size",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor
                    )
                    Text(
                        text = "${(state.motionTrackObjectSize * 100).toInt()}%",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = purpleHighlight
                    )
                }
                Slider(
                    value = state.motionTrackObjectSize,
                    onValueChange = { state.onMotionTrackObjectSizeChange(it) },
                    valueRange = 0.03f..0.25f,
                    enabled = !state.isTrackingProcessing,
                    colors = SliderDefaults.colors(
                        thumbColor = purpleHighlight,
                        activeTrackColor = purpleHighlight,
                        inactiveTrackColor = unselectedBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                )
            }

            // 4. Video Motion Behavior Options (Opposite-direction lock vs follow)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Video Motion Behavior",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val isLockStart = state.motionVideoBehavior == "Lock object at start position"
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isLockStart) purpleHighlight else unselectedBg,
                        border = BorderStroke(1.dp, if (isLockStart) purpleHighlight else unselectedBorder),
                        modifier = Modifier.weight(1f).clickable(enabled = !state.isTrackingProcessing) {
                            state.onMotionVideoBehaviorChange("Lock object at start position")
                            state.onIsStabilizeTrackModeChange(true)
                        }
                    ) {
                        Text(
                            text = "Lock at Start",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isLockStart) selectedTextColor else textColor,
                            modifier = Modifier.padding(vertical = 5.dp),
                            textAlign = TextAlign.Center
                        )
                    }

                    val isLockCenter = state.motionVideoBehavior == "Lock object at center (stabilize)"
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isLockCenter) purpleHighlight else unselectedBg,
                        border = BorderStroke(1.dp, if (isLockCenter) purpleHighlight else unselectedBorder),
                        modifier = Modifier.weight(1f).clickable(enabled = !state.isTrackingProcessing) {
                            state.onMotionVideoBehaviorChange("Lock object at center (stabilize)")
                            state.onIsStabilizeTrackModeChange(true)
                        }
                    ) {
                        Text(
                            text = "Lock Center",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isLockCenter) selectedTextColor else textColor,
                            modifier = Modifier.padding(vertical = 5.dp),
                            textAlign = TextAlign.Center
                        )
                    }

                    val isFollow = state.motionVideoBehavior == "Follow Motion"
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isFollow) purpleHighlight else unselectedBg,
                        border = BorderStroke(1.dp, if (isFollow) purpleHighlight else unselectedBorder),
                        modifier = Modifier.weight(1f).clickable(enabled = !state.isTrackingProcessing) {
                            state.onMotionVideoBehaviorChange("Follow Motion")
                            state.onIsStabilizeTrackModeChange(false)
                        }
                    ) {
                        Text(
                            text = "Follow Motion",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isFollow) selectedTextColor else textColor,
                            modifier = Modifier.padding(vertical = 5.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // 5. AUTO-CROP INSIDE MOTION TRACKER (Section 5)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isDark) Color(0xFF141424) else Color(0xFFF8FAFC))
                    .border(1.dp, unselectedBorder, RoundedCornerShape(8.dp))
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Crop,
                            contentDescription = null,
                            tint = purpleHighlight,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "AUTO-CROP TO SUBJECT",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            letterSpacing = 0.3.sp
                        )
                    }
                    val ratioBadge = when (state.motionAutoCropRatio) {
                        "9:16" -> "Reels/TikTok"
                        "1:1" -> "Square Feed"
                        "16:9" -> "YouTube"
                        else -> "Disabled"
                    }
                    Text(
                        text = ratioBadge,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.motionAutoCropRatio != "Off") purpleHighlight else subTextColor
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Off", "9:16", "1:1", "16:9").forEach { ratio ->
                        val isRatioActive = state.motionAutoCropRatio == ratio
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isRatioActive) purpleHighlight else unselectedBg,
                            border = BorderStroke(1.dp, if (isRatioActive) purpleHighlight else unselectedBorder),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !state.isTrackingProcessing) {
                                    state.onMotionAutoCropRatioChange(ratio)
                                }
                        ) {
                            Text(
                                text = ratio,
                                fontSize = 9.sp,
                                fontWeight = if (isRatioActive) FontWeight.Bold else FontWeight.Medium,
                                color = if (isRatioActive) selectedTextColor else textColor,
                                modifier = Modifier.padding(vertical = 4.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // 6. Tracking Loss Indicator Banner (Checkpoint 4)
            if (state.trackingLossDetected) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xFFEF4444).copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color(0xFFFE2C55),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "OBJECT LOST — SELECT OBJECT AGAIN",
                                fontSize = 9.sp,
                                color = Color(0xFFFE2C55),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(
                            onClick = { state.onRetrackFromCurrentFrame() },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp)
                        ) {
                            Text(
                                text = "Re-track from frame",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFE2C55)
                            )
                        }
                    }
                }
            }

            // 7. Action Controls (Apply, Discard, Start Tracking, Delete Tracking)
            if (state.hasPendingMotionTrack) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { state.onDiscardPendingMotionTrack() },
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .testTag("motion_track_discard_button"),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = purpleHighlight),
                        border = BorderStroke(1.dp, purpleHighlight.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = purpleHighlight)
                        Spacer(Modifier.width(4.dp))
                        Text("Discard", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = purpleHighlight)
                    }

                    Button(
                        onClick = { state.onApplyPendingMotionTrack() },
                        modifier = Modifier
                            .weight(1.2f)
                            .height(36.dp)
                            .testTag("motion_track_apply_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = purpleHighlight),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = selectedTextColor)
                        Spacer(Modifier.width(4.dp))
                        Text("Apply Track", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = selectedTextColor)
                    }
                }
            } else if (state.isTrackingProcessing) {
                // Single Unified Tracking Progress Indicator with Cancel button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("motion_track_progress_container"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tracking motion...",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor
                        )
                        Text(
                            text = "${state.motionTrackProgress.toInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = purpleHighlight
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.motionTrackProgress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = purpleHighlight,
                        trackColor = if (isDark) Color(0xFF26263A) else Color(0xFFE2E8F0)
                    )
                    Button(
                        onClick = { state.onCancelMotionTrack() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .testTag("motion_track_cancel_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Cancel Tracking",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { state.onApplyMotionTrack() },
                        enabled = !state.isTrackingProcessing,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .testTag("motion_track_start_button")
                            .enchantedGlow(glowColor = themeState.activeGlowColor, radius = 8.dp, enabled = themeState.isGlowEnabled),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = purpleHighlight)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp), tint = selectedTextColor)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (state.hasTrackingKeyframesOnSelectedLayer) "Re-Track Layer" else "Start Tracking",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = selectedTextColor
                        )
                    }

                    // Delete Tracking Keyframes button for selected layer only
                    if (state.hasTrackingKeyframesOnSelectedLayer) {
                        OutlinedButton(
                            onClick = { state.onDeleteTrackingOnSelectedLayer() },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Tracking",
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "Delete",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFEF4444)
                            )
                        }
                    }
                }
            }

            // 8. Frame-by-Frame Stepper, Re-tracking & Lost Frame Navigation Controls
            if (!state.isTrackingProcessing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { state.onStepMotionTrackFrame(-1) },
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .testTag("step_prev_frame_button"),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, unselectedBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = textColor),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous Frame", modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("-1 Frame", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Text(
                        text = state.currentTrackFrameLabel.ifEmpty { "FRAME" },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = purpleHighlight,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    OutlinedButton(
                        onClick = { state.onStepMotionTrackFrame(1) },
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .testTag("step_next_frame_button"),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, unselectedBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = textColor),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("+1 Frame", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Next Frame", modifier = Modifier.size(13.dp))
                    }
                }
            }

            if (state.hasTrackingData && !state.isTrackingProcessing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { state.onRetrackFromCurrentFrame() },
                        modifier = Modifier.weight(1.3f).height(32.dp),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, purpleHighlight.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = purpleHighlight),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        enabled = !state.isTrackingProcessing
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Re-track from frame", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { state.onJumpToPreviousLostFrame() },
                        modifier = Modifier.weight(0.9f).height(32.dp),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (state.hasLostFrames) Color(0xFFEF4444).copy(alpha = 0.7f) else unselectedBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (state.hasLostFrames) Color(0xFFEF4444) else subTextColor),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        enabled = !state.isTrackingProcessing && state.hasLostFrames
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("Prev lost", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = { state.onJumpToNextLostFrame() },
                        modifier = Modifier.weight(0.9f).height(32.dp),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (state.hasLostFrames) Color(0xFFEF4444).copy(alpha = 0.7f) else unselectedBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (state.hasLostFrames) Color(0xFFEF4444) else subTextColor),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        enabled = !state.isTrackingProcessing && state.hasLostFrames
                    ) {
                        Text("Next lost", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                    }
                }
            }

            // 9. Full Screen Tracking (Auto-zoom & Edge-fill)
            val isFullScreenTrackingEligible = (state.hasTrackingData || state.hasTrackingKeyframesOnSelectedLayer) && !state.isTrackingProcessing
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (state.isFullScreenTrackingActive) purpleHighlight.copy(alpha = 0.12f) else unselectedBg,
                border = BorderStroke(
                    1.dp,
                    if (state.isFullScreenTrackingActive) purpleHighlight else unselectedBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("full_screen_tracking_button")
                    .clickable(enabled = isFullScreenTrackingEligible) {
                        state.onToggleFullScreenTracking()
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (state.isFullScreenTrackingActive) purpleHighlight else if (isFullScreenTrackingEligible) purpleHighlight.copy(alpha = 0.15f) else unselectedBg,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = "Full Screen Tracking",
                                    tint = if (state.isFullScreenTrackingActive) selectedTextColor else if (isFullScreenTrackingEligible) purpleHighlight else subTextColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Full Screen Tracking",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isFullScreenTrackingEligible) textColor else subTextColor
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = when {
                                        state.isFullScreenTrackingActive -> purpleHighlight
                                        isFullScreenTrackingEligible -> Color(0xFF10B981).copy(alpha = 0.15f)
                                        else -> Color.Gray.copy(alpha = 0.12f)
                                    }
                                ) {
                                    Text(
                                        text = when {
                                            state.isFullScreenTrackingActive -> "ACTIVE"
                                            isFullScreenTrackingEligible -> "READY"
                                            else -> "TRACK FIRST"
                                        },
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = when {
                                            state.isFullScreenTrackingActive -> selectedTextColor
                                            isFullScreenTrackingEligible -> Color(0xFF10B981)
                                            else -> subTextColor
                                        },
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (state.isFullScreenTrackingActive)
                                    "Pinch & drag with 2 fingers to resize or move entire video"
                                else if (isFullScreenTrackingEligible)
                                    "Auto-zoom & unlock 2-finger whole-video resize/move"
                                else
                                    "Complete tracking first to auto-zoom and fill canvas",
                                fontSize = 9.sp,
                                color = subTextColor,
                                maxLines = 1
                            )
                        }
                    }

                    Switch(
                        checked = state.isFullScreenTrackingActive,
                        onCheckedChange = {
                            if (isFullScreenTrackingEligible) {
                                state.onToggleFullScreenTracking()
                            }
                        },
                        enabled = isFullScreenTrackingEligible,
                        modifier = Modifier.height(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ChromaSettingsView(state: EditorStateHolder) {
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    // Ensure aim reticle is dismissed when leaving Chroma Key
    DisposableEffect(Unit) {
        onDispose {
            state.onIsChromaAimActiveChange(false)
        }
    }

    var showColorPickerSubscreen by remember { mutableStateOf(false) }

    if (showColorPickerSubscreen) {
        ChromaColorPickerScreen(
            state = state,
            onBack = {
                state.onIsChromaAimActiveChange(false)
                showColorPickerSubscreen = false
            }
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
        // Top Header: Clear unclipped Chroma Key ON/OFF Switch + Status Badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Chroma Key", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textColor)
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = if (state.chromaKeyEnabled) Color(0xFF10B981).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.testTag("chroma_status_badge")
                ) {
                    Text(
                        text = if (state.chromaKeyEnabled) "ON" else "OFF",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (state.chromaKeyEnabled) Color(0xFF10B981) else subTextColor,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                if (state.isChromaBaking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .background(Color(0xFF8B5CF6).copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.5.dp,
                            color = Color(0xFFA78BFA)
                        )
                        Text(
                            text = "${state.chromaProgressPercent.toInt().coerceIn(0, 100)}%",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFA78BFA)
                        )
                    }
                } else if (state.isChromaProcessing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .background(Color(0xFF8B5CF6).copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("chroma_processing_indicator")
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.5.dp,
                            color = Color(0xFFA78BFA)
                        )
                        Text(
                            text = "${state.chromaProcessingProgress.toInt().coerceIn(0, 100)}%",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFA78BFA)
                        )
                    }
                }
            }
            MiniToggleSwitch(
                checked = state.chromaKeyEnabled,
                onCheckedChange = { enabled ->
                    state.onChromaKeyEnabledChange(enabled)
                    if (enabled) state.onTriggerChromaBake() else state.onCancelChromaBake()
                },
                trackWidth = 28.dp,
                trackHeight = 16.dp,
                modifier = Modifier.testTag("chroma_enable_switch")
            )
        }

        if (state.isChromaBaking) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF8B5CF6).copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF8B5CF6).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .testTag("chroma_processing_indicator"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chroma Key ${state.chromaProcessedFrames}/${state.chromaTotalFrames.coerceAtLeast(1)} frames",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFA78BFA),
                        modifier = Modifier.testTag("chroma_progress_text")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "${state.chromaProgressPercent.toInt().coerceIn(0, 100)}%",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFA78BFA)
                        )
                        Text(
                            text = "Cancel",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFEF4444),
                            modifier = Modifier
                                .testTag("chroma_cancel_bake_button")
                                .clickable { state.onCancelChromaBake() }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { (state.chromaProgressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = Color(0xFFA78BFA),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }

        // Two-column layout: Left column = Sliders, Right column = Colour Circle & Aim Picker
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // LEFT COLUMN: Edge Feather & Remover Range (using sleek ThinSlider)
            Column(
                modifier = Modifier.weight(1.15f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Edge Feather", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                    Text("${state.chromaKeyFeather.toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFFA78BFA))
                }
                ThinSlider(
                    value = state.chromaKeyFeather,
                    onValueChange = {
                        if (!state.chromaKeyEnabled) state.onChromaKeyEnabledChange(true)
                        state.onChromaKeyFeatherChange(it)
                    },
                    onValueChangeFinished = { state.onChromaSliderReleased() },
                    valueRange = 0f..50f,
                    activeColor = Color(0xFFA78BFA),
                    modifier = Modifier.testTag("chroma_feather_slider")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Color Remover", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                    Text("${state.chromaKeyThreshold.toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981))
                }
                ThinSlider(
                    value = state.chromaKeyThreshold,
                    onValueChange = {
                        if (!state.chromaKeyEnabled) state.onChromaKeyEnabledChange(true)
                        state.onChromaKeyThresholdChange(it)
                    },
                    onValueChangeFinished = { state.onChromaSliderReleased() },
                    valueRange = 10f..100f,
                    activeColor = Color(0xFF10B981),
                    modifier = Modifier.testTag("chroma_threshold_slider")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Spill Suppression", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                    Text("${state.chromaKeySpill.toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                }
                ThinSlider(
                    value = state.chromaKeySpill,
                    onValueChange = {
                        if (!state.chromaKeyEnabled) state.onChromaKeyEnabledChange(true)
                        state.onChromaKeySpillChange(it)
                    },
                    onValueChangeFinished = { state.onChromaSliderReleased() },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFF38BDF8),
                    modifier = Modifier.testTag("chroma_spill_slider")
                )
            }

            // RIGHT COLUMN: Colour Circle + Aim (•) Tool
            Column(
                modifier = Modifier.weight(0.85f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Interactive Color Circle: draggable white point in middle; tap opens dedicated subscreen
                var pointNormX by remember { mutableFloatStateOf(0.5f) }
                var pointNormY by remember { mutableFloatStateOf(0.5f) }

                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.sweepGradient(
                                listOf(
                                    Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red
                                )
                            )
                        )
                        .border(2.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                        .clickable { showColorPickerSubscreen = true }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val px = (pointNormX * size.width + dragAmount.x).coerceIn(4f, size.width - 4f)
                                    val py = (pointNormY * size.height + dragAmount.y).coerceIn(4f, size.height - 4f)
                                    pointNormX = px / size.width
                                    pointNormY = py / size.height

                                    val angle = Math.toDegrees(Math.atan2((py - cy).toDouble(), (px - cx).toDouble())).toFloat()
                                    val normAngle = (angle + 360f) % 360f
                                    val dist = kotlin.math.hypot(px - cx, py - cy) / (size.width / 2f).coerceAtLeast(1f)
                                    val sat = dist.coerceIn(0.1f, 1f)
                                    val hsvColor = android.graphics.Color.HSVToColor(floatArrayOf(normAngle, sat, 1f))
                                    state.onChromaCustomColorChange(Color(hsvColor))
                                    state.onChromaKeyEnabledChange(true)
                                    state.onChromaKeyColorChange("Custom")
                                },
                                onDragEnd = { state.onChromaSliderReleased() },
                                onDragCancel = { state.onChromaSliderReleased() }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val offX = ((pointNormX - 0.5f) * 38f).dp
                    val offY = ((pointNormY - 0.5f) * 38f).dp
                    Box(
                        modifier = Modifier
                            .offset(x = offX, y = offY)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(state.chromaCustomColor)
                            .border(2.dp, Color.White, CircleShape)
                    )
                }

                // Aim Button (•) to pick color from canvas: clean label with NO text underneath
                Button(
                    onClick = {
                        val next = !state.isChromaAimActive
                        state.onIsChromaAimActiveChange(next)
                        if (next) {
                            state.onChromaKeyEnabledChange(true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(28.dp).testTag("chroma_aim_button"),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isChromaAimActive) Color(0xFF8B5CF6) else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(
                        text = if (state.isChromaAimActive) "Aim (•) ON" else "Aim (•)",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (state.isChromaAimActive) Color.White else textColor
                    )
                }
            }
        }
    }
}

@Composable
fun ChromaColorPickerScreen(
    state: EditorStateHolder,
    onBack: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val applyTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)

    val currColor = state.chromaCustomColor
    var rVal by remember(currColor) { mutableFloatStateOf(currColor.red * 255f) }
    var gVal by remember(currColor) { mutableFloatStateOf(currColor.green * 255f) }
    var bVal by remember(currColor) { mutableFloatStateOf(currColor.blue * 255f) }

    var lgNormX by remember { mutableFloatStateOf(0.5f) }
    var lgNormY by remember { mutableFloatStateOf(0.5f) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Header: <- Color Picker with Back button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text("Color Picker", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
            }

            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(state.chromaCustomColor)
                    .border(2.dp, Color.White, CircleShape)
            )
        }

        // Large Color Circle (O) with draggable white point
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(92.dp)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red
                        )
                    )
                )
                .border(2.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val px = (lgNormX * size.width + dragAmount.x).coerceIn(4f, size.width - 4f)
                            val py = (lgNormY * size.height + dragAmount.y).coerceIn(4f, size.height - 4f)
                            lgNormX = px / size.width
                            lgNormY = py / size.height

                            val angle = Math.toDegrees(Math.atan2((py - cy).toDouble(), (px - cx).toDouble())).toFloat()
                            val normAngle = (angle + 360f) % 360f
                            val dist = kotlin.math.hypot(px - cx, py - cy) / (size.width / 2f).coerceAtLeast(1f)
                            val sat = dist.coerceIn(0.1f, 1f)
                            val hsvColor = android.graphics.Color.HSVToColor(floatArrayOf(normAngle, sat, 1f))
                            val c = Color(hsvColor)
                            rVal = c.red * 255f
                            gVal = c.green * 255f
                            bVal = c.blue * 255f
                            state.onChromaCustomColorChange(c)
                            state.onChromaKeyEnabledChange(true)
                            state.onChromaKeyColorChange("Custom")
                        },
                        onDragEnd = { state.onChromaSliderReleased() },
                        onDragCancel = { state.onChromaSliderReleased() }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val offX = ((lgNormX - 0.5f) * 72f).dp
            val offY = ((lgNormY - 0.5f) * 72f).dp
            Box(
                modifier = Modifier
                    .offset(x = offX, y = offY)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(state.chromaCustomColor)
                    .border(2.dp, Color.White, CircleShape)
            )
        }

        // Color sliders (Red, Green, Blue) with ThinSlider
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Red", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFFEF4444))
                Text("${rVal.toInt()}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = textColor)
            }
            ThinSlider(
                value = rVal,
                onValueChange = {
                    rVal = it
                    state.onChromaCustomColorChange(Color(rVal / 255f, gVal / 255f, bVal / 255f))
                    state.onChromaKeyEnabledChange(true)
                    state.onChromaKeyColorChange("Custom")
                },
                onValueChangeFinished = { state.onChromaSliderReleased() },
                valueRange = 0f..255f,
                activeColor = Color(0xFFEF4444)
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Green", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981))
                Text("${gVal.toInt()}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = textColor)
            }
            ThinSlider(
                value = gVal,
                onValueChange = {
                    gVal = it
                    state.onChromaCustomColorChange(Color(rVal / 255f, gVal / 255f, bVal / 255f))
                    state.onChromaKeyEnabledChange(true)
                    state.onChromaKeyColorChange("Custom")
                },
                onValueChangeFinished = { state.onChromaSliderReleased() },
                valueRange = 0f..255f,
                activeColor = Color(0xFF10B981)
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Blue", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFF3B82F6))
                Text("${bVal.toInt()}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = textColor)
            }
            ThinSlider(
                value = bVal,
                onValueChange = {
                    bVal = it
                    state.onChromaCustomColorChange(Color(rVal / 255f, gVal / 255f, bVal / 255f))
                    state.onChromaKeyEnabledChange(true)
                    state.onChromaKeyColorChange("Custom")
                },
                onValueChangeFinished = { state.onChromaSliderReleased() },
                valueRange = 0f..255f,
                activeColor = Color(0xFF3B82F6)
            )
        }

        // Apply Button (100% visible, full width)
        Button(
            onClick = {
                state.onChromaSliderReleased()
                onBack()
            },
            modifier = Modifier.fillMaxWidth().height(34.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
        ) {
            Text("Apply Color", color = applyTextColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun CutoutSettingsView(
    state: EditorStateHolder,
    onClose: () -> Unit = {}
) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val accentColor = themeState.activeGlowColor
    val highlightYellow = Color(0xFFFACC15)
    val selectedTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
    val unselectedBg = if (isDark) Color(0xFF161626) else Color(0xFFE2E8F0)
    val unselectedBorder = if (isDark) Color(0xFF282840) else Color(0xFFCBD5E1)
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    val currentLayer = state.selectedTrackType?.takeIf { it == "main" || it == "overlay" }
        ?: state.activeCutoutClip?.trackType?.takeIf { it == "main" || it == "overlay" }
    val isVisualLayerSelected = currentLayer != null
    val layerLabel = when (currentLayer) {
        "overlay" -> "O1 Overlay PIP"
        "main" -> "V1 Main Video"
        else -> "Select Video / Photo"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        // 1. Header with Title, Active Layer Badge, Minimize (during bake) and Close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "AI CUTOUT",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (isVisualLayerSelected) accentColor.copy(alpha = 0.18f) else unselectedBg,
                        border = BorderStroke(1.dp, if (isVisualLayerSelected) accentColor.copy(alpha = 0.4f) else unselectedBorder)
                    ) {
                        Text(
                            text = if (isVisualLayerSelected) layerLabel else "NO LAYER",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isVisualLayerSelected) accentColor else subTextColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (state.isCutoutPreviewDetecting && !state.isCutoutBaking) {
                        Spacer(modifier = Modifier.width(6.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.6.dp,
                            color = highlightYellow
                        )
                    }
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = when {
                        !state.sam2InstallStatusText.isNullOrBlank() -> state.sam2InstallStatusText!!
                        state.isCutoutBaking -> "Processing frame ${state.cutoutProcessedFrames}/${state.cutoutTotalFrames.coerceAtLeast(1)} (${state.cutoutProgressPercent.toInt()}%)"
                        !isVisualLayerSelected -> "Select V1 Main or O1 Overlay to run AI Cutout"
                        state.aiCutoutTargetMode == "Custom" -> "Tap adds (+), long-press excludes (-), tap pin removes"
                        state.aiCutoutTargetMode == "Body" -> "Highlights person or focused part — tap/drag aim to refine"
                        else -> "Tap any object on preview to select and track"
                    },
                    fontSize = 9.5.sp,
                    color = subTextColor
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = accentColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("cutout_engine_selector")
                ) {
                    Text(
                        text = "SAM 3.1",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .testTag("cutout_engine_sam3")
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (state.isCutoutBaking) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .testTag("cutout_minimize_button")
                            .clickable { state.onMinimizeCutoutBake() }
                    ) {
                        Text(
                            text = "Minimize",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("cutout_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Cutout",
                        tint = subTextColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. Visual Layer Switcher Row (V1 Main / O1 Overlay)
        val visualLayers = state.availableLayers.filter { it == "main" || it == "overlay" }
            .ifEmpty { listOf("main", "overlay") }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            visualLayers.forEach { layerKey ->
                val isSelected = currentLayer == layerKey
                val label = if (layerKey == "overlay") "O1 Overlay" else "V1 Main"
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) accentColor else unselectedBg,
                    border = BorderStroke(1.dp, if (isSelected) accentColor else unselectedBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("cutout_layer_$layerKey")
                        .clickable(enabled = !state.isCutoutBaking) {
                            state.onSelectTargetLayer(layerKey)
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = label,
                            tint = if (isSelected) selectedTextColor else subTextColor,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = label,
                            fontSize = 9.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) selectedTextColor else textColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 3. Top 3 Detection Target Modes: Object | Body | Custom
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val modes = listOf(
                Triple("Object", "Object", Icons.Default.AutoFixHigh),
                Triple("Body", "Body", Icons.Default.Person),
                Triple("Custom", "Custom", Icons.Default.CenterFocusStrong)
            )
            modes.forEach { (modeKey, modeLabel, modeIcon) ->
                val isModeSelected = state.aiCutoutTargetMode.equals(modeKey, ignoreCase = true)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isModeSelected) accentColor else unselectedBg,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isModeSelected) accentColor else unselectedBorder
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("cutout_mode_${modeKey.lowercase()}")
                        .clickable(enabled = isVisualLayerSelected && !state.isCutoutBaking) {
                            state.onSelectCutoutTargetMode(modeKey)
                        }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = modeIcon,
                            contentDescription = modeLabel,
                            tint = if (isModeSelected) selectedTextColor else textColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = modeLabel,
                            fontSize = 10.sp,
                            fontWeight = if (isModeSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isModeSelected) selectedTextColor else textColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 4. Two English Action Options Below Target Modes: Keep Only Object | Remove Object
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val isKeepSelected = state.aiCutoutActionMode != "REMOVE_OBJECT"
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isKeepSelected) Color(0xFF10B981).copy(alpha = 0.20f) else unselectedBg,
                border = BorderStroke(
                    1.dp,
                    if (isKeepSelected) Color(0xFF10B981) else unselectedBorder
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cutout_action_keep")
                    .clickable(enabled = isVisualLayerSelected && !state.isCutoutBaking) {
                        state.onSelectCutoutActionMode("KEEP_OBJECT")
                    }
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Keep Only Object",
                        tint = if (isKeepSelected) Color(0xFF10B981) else subTextColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Keep Only Object",
                        fontSize = 10.sp,
                        fontWeight = if (isKeepSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isKeepSelected) Color(0xFF10B981) else textColor,
                        maxLines = 1
                    )
                }
            }

            val isRemoveSelected = state.aiCutoutActionMode == "REMOVE_OBJECT"
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isRemoveSelected) Color(0xFFEF4444).copy(alpha = 0.18f) else unselectedBg,
                border = BorderStroke(
                    1.dp,
                    if (isRemoveSelected) Color(0xFFEF4444) else unselectedBorder
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cutout_action_remove")
                    .clickable(enabled = isVisualLayerSelected && !state.isCutoutBaking) {
                        state.onSelectCutoutActionMode("REMOVE_OBJECT")
                    }
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = "Remove Object",
                        tint = if (isRemoveSelected) Color(0xFFEF4444) else subTextColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Remove Object",
                        fontSize = 10.sp,
                        fontWeight = if (isRemoveSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isRemoveSelected) Color(0xFFEF4444) else textColor,
                        maxLines = 1
                    )
                }
            }
        }

        // 5. Object Adjustment Slider (Shrink <-> Full Object Coverage)
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Object Adjustment", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                Text("${state.aiCutoutObjectAdjust.toInt()}%", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = highlightYellow)
            }
            ThinSlider(
                value = state.aiCutoutObjectAdjust,
                onValueChange = { state.onAiCutoutObjectAdjustChange(it) },
                onValueChangeFinished = { state.onCutoutObjectAdjustFinished() },
                valueRange = 0f..100f,
                enabled = isVisualLayerSelected && !state.isCutoutBaking,
                activeColor = highlightYellow,
                modifier = Modifier.testTag("cutout_object_adjust_slider")
            )
        }

        // 6. Edge Feather Slider
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Edge Feather", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                Text("${state.aiCutoutFeather.toInt()} px", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = accentColor)
            }
            ThinSlider(
                value = state.aiCutoutFeather,
                onValueChange = { state.onAiCutoutFeatherChange(it) },
                onValueChangeFinished = { state.onCutoutFeatherFinished() },
                valueRange = 0f..30f,
                enabled = isVisualLayerSelected && !state.isCutoutBaking,
                activeColor = accentColor,
                modifier = Modifier.testTag("cutout_feather_slider")
            )
        }

        // 6. Frame-by-frame Video Cutout Progress or Error Banner
        val bakeError = state.cutoutBakeErrorMessage
        if (bakeError != null && !state.isCutoutBaking) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xFFEF4444).copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = bakeError,
                    color = Color(0xFFEF4444),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }

        if (state.isCutoutBaking) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(highlightYellow.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                    .border(1.dp, highlightYellow.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("cutout_processing_indicator"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cutout ${state.cutoutProcessedFrames}/${state.cutoutTotalFrames.coerceAtLeast(1)} frames",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = highlightYellow,
                        modifier = Modifier.testTag("cutout_progress_text")
                    )
                    Text(
                        text = "${state.cutoutProgressPercent.toInt().coerceIn(0, 100)}%",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = highlightYellow
                    )
                }
                LinearProgressIndicator(
                    progress = { (state.cutoutProgressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = highlightYellow,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }

        // 7. Bottom Footer: Cancel & Cutout (plus Clear Cutout if already active on clip)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { state.onCancelOrCloseCutout() },
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .testTag("cutout_cancel_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (state.isCutoutBaking) Color(0xFFEF4444).copy(alpha = 0.65f) else accentColor.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (state.isCutoutBaking) Color(0xFFEF4444) else accentColor
                )
            ) {
                Text(
                    text = "Cancel",
                    color = if (state.isCutoutBaking) Color(0xFFEF4444) else accentColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (state.aiCutoutEnabled && !state.isCutoutBaking) {
                OutlinedButton(
                    onClick = { state.onClearCutout() },
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("cutout_clear_button"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444))
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Clear Cutout",
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Button(
                onClick = { state.onApplyCutout() },
                enabled = isVisualLayerSelected && !state.isCutoutBaking,
                modifier = Modifier
                    .weight(1.3f)
                    .height(34.dp)
                    .testTag("cutout_apply_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoFixHigh,
                    contentDescription = null,
                    tint = selectedTextColor,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "Cutout",
                    color = selectedTextColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun MotionBlurSettingsView(state: EditorStateHolder) {
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BlurOn,
                    contentDescription = null,
                    tint = Color(0xFFA78BFA),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    "Motion Blur (Active during motion)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor
                )
            }
            MiniToggleSwitch(
                checked = state.motionBlurEnabled,
                onCheckedChange = { state.onMotionBlurEnabledChange(it) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Blur Intensity", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
            Text("${state.motionBlurAmount.toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFFA78BFA))
        }
        ThinSlider(
            value = state.motionBlurAmount,
            onValueChange = {
                state.onMotionBlurAmountChange(it)
                if (it > 0f) state.onMotionBlurEnabledChange(true)
            },
            valueRange = 0f..100f,
            activeColor = Color(0xFFA78BFA)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Blur Angle", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
            Text("${state.motionBlurAngle.toInt()}°", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
        }
        ThinSlider(
            value = state.motionBlurAngle,
            onValueChange = { state.onMotionBlurAngleChange(it) },
            valueRange = 0f..360f,
            activeColor = Color(0xFF38BDF8)
        )

        Text(
            text = if (state.motionBlurEnabled && state.motionBlurAmount > 0f)
                "✓ Motion blur applies dynamically during video motion & playback"
            else
                "Adjust intensity to enable motion blur during playback",
            fontSize = 9.sp,
            color = if (state.motionBlurEnabled && state.motionBlurAmount > 0f) Color(0xFF10B981) else subTextColor
        )
    }
}

@Composable
fun AdjustmentSettingsView(
    state: EditorStateHolder,
    onClose: () -> Unit = {},
    onApply: () -> Unit = {}
) {
    AdjustmentPanelView(
        state = state,
        onClose = onClose,
        onApply = onApply
    )
}

@Composable
fun MaskSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Visual Stencil Mask Shape:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)

        val shapes = listOf("None", "Linear", "Mirror", "Circle", "Rectangle", "Star", "Heart")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            shapes.forEach { shapeName ->
                val isSelected = state.maskShape.equals(shapeName, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable {
                            state.onSaveHistory("Mask $shapeName")
                            state.onMaskShapeChange(shapeName)
                            state.onAlertToastMessageChange("Mask Shape: $shapeName")
                            state.onShowToastNotificationChange(true)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when (shapeName) {
                            "None" -> "None"
                            "Linear" -> "Linear"
                            "Mirror" -> "Mirror"
                            "Circle" -> "Circle"
                            "Rectangle" -> "Box"
                            "Star" -> "Star"
                            "Heart" -> "Heart"
                            else -> shapeName
                        },
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (!state.maskShape.equals("None", ignoreCase = true)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Mask Size / Coverage: ${state.maskSize.toInt()}%", fontSize = 10.sp, color = textColor)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = state.isMaskInverted,
                        onCheckedChange = { state.onIsMaskInvertedChange(it) }
                    )
                    Text("Invert Mask", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                }
            }
            ThinSlider(
                value = state.maskSize,
                onValueChange = { state.onMaskSizeChange(it) },
                valueRange = 10f..250f,
                activeColor = Color(0xFFA78BFA)
            )

            Text("Mask Rotation Angle: ${state.maskRotation.toInt()}°", fontSize = 10.sp, color = textColor)
            ThinSlider(
                value = state.maskRotation,
                onValueChange = { state.onMaskRotationChange(it) },
                valueRange = -180f..180f,
                activeColor = Color(0xFF38BDF8)
            )

            Text("Edge Softness / Feather: ${state.maskFeather.toInt()}%", fontSize = 10.sp, color = textColor)
            ThinSlider(
                value = state.maskFeather,
                onValueChange = { state.onMaskFeatherChange(it) },
                valueRange = 0f..50f,
                activeColor = Color(0xFF10B981)
            )
        }
    }
}

@Composable
fun BlendSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Layer Compositing Blend Mode:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
        Text("Controls how light and color interact between overlay and background layers.", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        val blendModes = listOf(
            Pair("Normal", "Standard alpha overlay"),
            Pair("Screen", "Clears black (sparks, lights, fire)"),
            Pair("Multiply", "Clears white (ink, shadows, texture)"),
            Pair("Overlay", "Boosts contrast and midtones"),
            Pair("Darken", "Keeps darker color values"),
            Pair("Lighten", "Keeps lighter color values"),
            Pair("Color Dodge", "Intense bright neon glow"),
            Pair("Soft Light", "Cinematic subtle film grade"),
            Pair("Difference", "Psych-solarized inverted glow")
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            blendModes.forEach { (mode, desc) ->
                val isSelected = state.overlayBlendMode.equals(mode, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, if (isSelected) themeState.activeGlowColor else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable {
                            state.onSaveHistory("Blend Mode $mode")
                            state.onOverlayBlendModeChange(mode)
                            state.onAlertToastMessageChange("Blend: $mode ($desc)")
                            state.onShowToastNotificationChange(true)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = mode,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .padding(8.dp)
        ) {
            val currentDesc = blendModes.find { it.first.equals(state.overlayBlendMode, ignoreCase = true) }?.second ?: "Composite blending mode"
            Text("Active Mode: ${state.overlayBlendMode} — $currentDesc", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = textColor)
        }
    }
}

@Composable
fun EffectSettingsView(state: EditorStateHolder) {
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    var searchQuery by remember { mutableStateOf("") }
    var selectedAdjustEffect by remember { mutableStateOf<String?>(null) }

    val allEffects = listOf(
        Pair("Shake", "Camera Shake"),
        Pair("Blur", "Optical Blur"),
        Pair("Cold Blue", "Cyan Glow"),
        Pair("RGB Glitch", "Glitch Aberration"),
        Pair("Edge Flash", "Edge Highlight"),
        Pair("Glow", "Soft Glow"),
        Pair("Vignette", "Dark Border"),
        Pair("Retro CRT", "Vintage Scanline"),
        Pair("Film Grain", "35mm Grain"),
        Pair("Zoom Blur", "Radial Warp"),
        Pair("Invert", "Invert Negative"),
        Pair("Mirror", "Dual Reflection")
    )

    val filteredEffects = remember(searchQuery) {
        if (searchQuery.isBlank()) allEffects else allEffects.filter {
            it.first.contains(searchQuery, ignoreCase = true) || it.second.contains(searchQuery, ignoreCase = true)
        }
    }

    val activeEff = state.activeEffectAdjustment

    if (activeEff != null) {
        // DEDICATED FULL SUB-PAGE FOR EFFECT ADJUSTMENTS
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Header: Back Arrow (<-), Title, Compact ON/OFF Switch (size chota), and Remove Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            state.onActiveEffectAdjustmentChange(null)
                            state.onIsChromaAimActiveChange(false)
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Effects",
                            tint = Color(0xFFA78BFA),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = activeEff,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Spacer(modifier = Modifier.width(6.dp))

                    val isEffectActive = if (activeEff == "Shake") state.isShakeEffectEnabled
                    else if (activeEff.contains("Blur", ignoreCase = true)) (state.blurEffectAmount > 0f)
                    else (state.selectedEffectName.equals(activeEff, ignoreCase = true) && state.effectIntensity > 0f)

                    // Compact mini ON/OFF Switch (small size)
                    MiniToggleSwitch(
                        checked = isEffectActive,
                        onCheckedChange = { active ->
                            if (activeEff == "Shake") {
                                state.onIsShakeEffectEnabledChange(active)
                                if (active && state.shakeIntensity <= 0f) state.onShakeIntensityChange(50f)
                            } else if (activeEff.contains("Blur", ignoreCase = true)) {
                                state.onBlurEffectAmountChange(if (active) 45f else 0f)
                            } else {
                                if (active) {
                                    state.onSelectedEffectNameChange(activeEff)
                                    if (state.effectIntensity <= 0f) state.onEffectIntensityChange(70f)
                                } else {
                                    state.onEffectIntensityChange(0f)
                                    state.onSelectedEffectNameChange("None")
                                }
                            }
                        }
                    )
                }

                TextButton(
                    onClick = {
                        state.onSaveHistory("Remove $activeEff")
                        state.onSelectedEffectNameChange("None")
                        state.onIsShakeEffectEnabledChange(false)
                        state.onBlurEffectAmountChange(0f)
                        state.onEffectIntensityChange(0f)
                        state.onActiveEffectAdjustmentChange(null)
                        state.onAlertToastMessageChange("Effect removed")
                        state.onShowToastNotificationChange(true)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Remove", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            // High-precision parameter sliders without crowding
            if (activeEff.contains("Blur", ignoreCase = true)) {
                // Blur specific sliders: Blurness, Sharpness, Intensity
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Blurness", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${state.blurEffectAmount.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFA78BFA))
                }
                ThinSlider(
                    value = state.blurEffectAmount,
                    onValueChange = { state.onBlurEffectAmountChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFFA78BFA)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Sharpness", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${state.imageSharpnessValue.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                }
                ThinSlider(
                    value = state.imageSharpnessValue,
                    onValueChange = { state.onImageSharpnessValueChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFF38BDF8)
                )
            } else if (activeEff == "Shake") {
                // Shake specific sliders: Shake Intensity, Shake Speed
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Shake Intensity", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${state.shakeIntensity.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFA78BFA))
                }
                ThinSlider(
                    value = state.shakeIntensity,
                    onValueChange = { state.onShakeIntensityChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFFA78BFA)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Shake Speed", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${state.shakeSpeed.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                }
                ThinSlider(
                    value = state.shakeSpeed,
                    onValueChange = { state.onShakeSpeedChange(it) },
                    valueRange = 10f..100f,
                    activeColor = Color(0xFF38BDF8)
                )
            } else {
                // General effect sliders: Intensity & Contrast/Sharpness
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Effect Intensity", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${(if (state.effectIntensity > 0f) state.effectIntensity else 70f).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFA78BFA))
                }
                ThinSlider(
                    value = if (state.effectIntensity > 0f) state.effectIntensity else 70f,
                    onValueChange = { state.onEffectIntensityChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFFA78BFA)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Sharpness", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Text("${state.imageSharpnessValue.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                }
                ThinSlider(
                    value = state.imageSharpnessValue,
                    onValueChange = { state.onImageSharpnessValueChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFF38BDF8)
                )
            }
        }
    } else {
        // FULL GRID CATALOG OF EFFECTS
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            // TOP ROW: Search bar + Small Reset Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isDark) Color(0xFF1E202B) else Color(0xFFE2E8F0))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (searchQuery.isEmpty()) {
                        Text("Search effects...", fontSize = 9.sp, color = subTextColor)
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = textColor
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Small Reset Button
                IconButton(
                    onClick = {
                        state.onSaveHistory("Reset Effects")
                        state.onSelectedEffectNameChange("None")
                        state.onIsShakeEffectEnabledChange(false)
                        state.onBlurEffectAmountChange(0f)
                        state.onEffectIntensityChange(0f)
                        state.onActiveEffectAdjustmentChange(null)
                        state.onAlertToastMessageChange("↺ Effects cleared")
                        state.onShowToastNotificationChange(true)
                    },
                    modifier = Modifier
                        .size(26.dp)
                        .background(if (isDark) Color(0xFF1E202B) else Color(0xFFE2E8F0), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset Effects",
                        tint = textColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // GRID OF EFFECT BOXES: 6 items per row
            val rows = filteredEffects.chunked(6)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                rows.forEach { rowEffects ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowEffects.forEach { (effName, effDesc) ->
                            val isApplied = state.selectedEffectName.equals(effName, ignoreCase = true) ||
                                    (effName == "Shake" && state.isShakeEffectEnabled) ||
                                    (effName == "Blur" && state.blurEffectAmount > 0f)

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        // Ensure single active effect: clear conflicting states
                                        state.onIsShakeEffectEnabledChange(effName == "Shake")
                                        if (effName.contains("Blur", ignoreCase = true)) {
                                            state.onBlurEffectAmountChange(45f)
                                        } else {
                                            state.onBlurEffectAmountChange(0f)
                                        }

                                        state.onSaveHistory("Apply $effName")
                                        state.onSelectedEffectNameChange(effName)

                                        // Immediately navigate to dedicated sub-page for this effect
                                        state.onActiveEffectAdjustmentChange(effName)
                                        state.onAlertToastMessageChange("$effName: adjust settings")
                                        state.onShowToastNotificationChange(true)
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp, 36.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (isApplied) Color(0xFF8B5CF6).copy(alpha = 0.35f)
                                            else if (isDark) Color(0xFF1E202B)
                                            else Color(0xFFE2E8F0)
                                        )
                                        .border(
                                            width = if (isApplied) 1.5.dp else 0.5.dp,
                                            color = if (isApplied) Color(0xFF8B5CF6) else subTextColor.copy(alpha = 0.3f),
                                            shape = RoundedCornerShape(6.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Ef",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isApplied) Color(0xFFC084FC) else textColor
                                    )

                                    if (isApplied) {
                                        Column(
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = "--•",
                                                fontSize = 6.sp,
                                                fontWeight = FontWeight.Black,
                                                color = Color(0xFF10B981)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(1.dp))
                                Text(
                                    text = effName,
                                    fontSize = 7.5.sp,
                                    fontWeight = if (isApplied) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isApplied) Color(0xFFA78BFA) else subTextColor,
                                    maxLines = 1
                                )
                            }
                        }
                        val remainingInRow = 6 - rowEffects.size
                        if (remainingInRow > 0) {
                            repeat(remainingInRow) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FilterSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    val activeFil = state.activeFilterAdjustment

    if (activeFil != null && !activeFil.equals("None", ignoreCase = true)) {
        // DEDICATED SUB-PAGE FOR FILTER ADJUSTMENTS
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Header: Back Arrow (<-), Title, and Remove Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            state.onActiveFilterAdjustmentChange(null)
                            state.onIsChromaAimActiveChange(false)
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Filters",
                            tint = themeState.activeGlowColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "$activeFil Adjustments",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = themeState.activeGlowColor
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val isFilterActive = state.filterIntensity > 0f
                    MiniToggleSwitch(
                        checked = isFilterActive,
                        onCheckedChange = { active ->
                            state.onFilterIntensityChange(if (active) 80f else 0f)
                        }
                    )
                }

                TextButton(
                    onClick = {
                        state.onSaveHistory("Remove Filter")
                        state.onSelectedFilterNameChange("None")
                        state.onFilterIntensityChange(0f)
                        state.onActiveFilterAdjustmentChange(null)
                        state.onAlertToastMessageChange("Filter removed")
                        state.onShowToastNotificationChange(true)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Remove", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Slider: Filter Color Grading Intensity
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Filter Intensity", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                Text("${state.filterIntensity.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
            }
            ThinSlider(
                value = state.filterIntensity,
                onValueChange = { state.onFilterIntensityChange(it) },
                valueRange = 0f..100f,
                activeColor = themeState.activeGlowColor
            )

            // Slider: Fine Tuning Sharpness
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Fine Tuning Sharpness", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = textColor)
                Text("${state.imageSharpnessValue.toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
            }
            ThinSlider(
                value = state.imageSharpnessValue,
                onValueChange = { state.onImageSharpnessValueChange(it) },
                valueRange = 0f..100f,
                activeColor = Color(0xFF38BDF8)
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cinematic 3D Color LUT Filters:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)

            val filters = listOf(
                Pair("None", "Original"),
                Pair("Tokyo Neon", "Cyber Violet"),
                Pair("Vintage Film", "70s Warmth"),
                Pair("Cyberpunk Vapor", "Neon Pink/Cyan"),
                Pair("Cold Blue", "Ice Glacier"),
                Pair("Emerald Teal", "Hollywood Teal"),
                Pair("Sunset Warm", "Golden Hour"),
                Pair("B&W Monochrome", "Classic Mono"),
                Pair("Dramatic Noir", "Deep Shadows"),
                Pair("Cinema Gold", "Rich Gold")
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                filters.forEach { (filterName, vibe) ->
                    val isSelected = state.selectedFilterName.equals(filterName, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, if (isSelected) themeState.activeGlowColor else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable {
                                state.onSaveHistory("Filter $filterName")
                                state.onSelectedFilterNameChange(filterName)
                                if (filterName.equals("None", ignoreCase = true)) {
                                    state.onFilterIntensityChange(0f)
                                    state.onActiveFilterAdjustmentChange(null)
                                } else {
                                    if (state.filterIntensity <= 0f) {
                                        state.onFilterIntensityChange(75f)
                                    }
                                    state.onActiveFilterAdjustmentChange(filterName)
                                }
                                state.onAlertToastMessageChange("Filter: $filterName ($vibe)")
                                state.onShowToastNotificationChange(true)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = filterName,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(text = vibe, fontSize = 7.sp, color = subTextColor)
                        }
                    }
                }
            }

            if (!state.selectedFilterName.equals("None", ignoreCase = true)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Filter Intensity: ${state.filterIntensity.toInt()}%", fontSize = 10.sp, color = textColor)
                    TextButton(
                        onClick = { state.onActiveFilterAdjustmentChange(state.selectedFilterName) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Text("More Settings", fontSize = 9.sp, color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold)
                    }
                }
                ThinSlider(
                    value = state.filterIntensity,
                    onValueChange = { state.onFilterIntensityChange(it) },
                    valueRange = 0f..100f,
                    activeColor = Color(0xFFA78BFA)
                )
            }
        }
    }
}

@Composable
fun TextSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val applyTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Editing: ${state.selectedClipName ?: "Text Layer"}",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = themeState.activeGlowColor
            )
            OutlinedButton(
                onClick = { state.onAddNewTextLayer() },
                modifier = Modifier.height(28.dp).testTag("add_new_text_layer_button"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, themeState.activeGlowColor.copy(alpha = 0.6f))
            ) {
                Text("+ Add Text Layer", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = state.hasTextLayer,
                onCheckedChange = { state.onHasTextLayerChange(it) }
            )
            Text("Enable Subtitle / Title Layer overlay", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textColor)
        }
        OutlinedTextField(
            value = state.textLayerContent,
            onValueChange = { state.onTextLayerContentChange(it) },
            label = { Text("Display Title Text Content", fontSize = 10.sp, color = subTextColor) },
            modifier = Modifier.fillMaxWidth().testTag("text_content_input"),
            enabled = state.hasTextLayer,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, color = textColor),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = themeState.activeGlowColor,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline
            )
        )
        Text("Select Vector Typography Font Style:", fontSize = 10.sp, color = textColor)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("SansSerif", "Serif", "Monospace").forEach { font ->
                Button(
                    onClick = { state.onTextFontStyleChange(font) },
                    enabled = state.hasTextLayer,
                    colors = ButtonDefaults.buttonColors(containerColor = if (state.textFontStyle == font) themeState.activeGlowColor else MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(font, fontSize = 8.sp, color = if (state.textFontStyle == font) applyTextColor else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun AutoCCSettingsView() {
    val themeState = LocalAppThemeState.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Audio Speech transcribing subtitle model", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
        Text("This on-device parser automatically reads the audio sequence and renders real-time synchronized text titles.", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(4.dp))
        Text("Transcribing speech waves locally under whisper core model...", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun CameraSettingsView(state: EditorStateHolder) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = state.hasNullLayer,
                    onCheckedChange = { state.onHasNullLayerChange(it) }
                )
                Text("Master 3D Camera / Null Layer", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = themeState.activeGlowColor)
            }
        }

        Text("Controls global coordinate space for all linked layers simultaneously.", fontSize = 9.sp, color = subTextColor)

        val camPresets = listOf(
            Pair("Dolly Zoom", { state.onNullCameraZoomChange(1.6f); state.onNullCamera3DTiltChange(12f) }),
            Pair("Handheld Drift", { state.onNullCameraPanXChange(25f); state.onNullCameraPanYChange(-15f); state.onNullCameraRotationChange(3f) }),
            Pair("Whip Pan", { state.onNullCameraPanXChange(-140f); state.onNullCameraRotationChange(-8f) }),
            Pair("Slow Push-In", { state.onNullCameraZoomChange(1.25f); state.onNullCameraPanYChange(-20f) }),
            Pair("Reset Camera", {
                state.onNullCameraPanXChange(0f)
                state.onNullCameraPanYChange(0f)
                state.onNullCameraZoomChange(1.0f)
                state.onNullCameraRotationChange(0f)
                state.onNullCamera3DTiltChange(0f)
            })
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            camPresets.forEach { (presetName, action) ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable {
                            state.onSaveHistory("Camera Preset $presetName")
                            if (!state.hasNullLayer) state.onHasNullLayerChange(true)
                            action()
                            state.onAlertToastMessageChange("Camera: $presetName")
                            state.onShowToastNotificationChange(true)
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(presetName, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (state.hasNullLayer) {
            Text("Camera 3D Zoom / FOV: ${String.format("%.2f", state.nullCameraZoom)}x", fontSize = 9.sp, color = textColor)
            Slider(
                value = state.nullCameraZoom,
                onValueChange = { state.onNullCameraZoomChange(it) },
                valueRange = 0.3f..3.5f
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Camera Pan X: ${state.nullCameraPanX.toInt()}px", fontSize = 9.sp, color = textColor)
                    Slider(
                        value = state.nullCameraPanX,
                        onValueChange = { state.onNullCameraPanXChange(it) },
                        valueRange = -400f..400f
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Camera Pan Y: ${state.nullCameraPanY.toInt()}px", fontSize = 9.sp, color = textColor)
                    Slider(
                        value = state.nullCameraPanY,
                        onValueChange = { state.onNullCameraPanYChange(it) },
                        valueRange = -400f..400f
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Camera Roll: ${state.nullCameraRotation.toInt()}°", fontSize = 9.sp, color = textColor)
                    Slider(
                        value = state.nullCameraRotation,
                        onValueChange = { state.onNullCameraRotationChange(it) },
                        valueRange = -90f..90f
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("3D Tilt (Pitch): ${state.nullCamera3DTilt.toInt()}°", fontSize = 9.sp, color = textColor)
                    Slider(
                        value = state.nullCamera3DTilt,
                        onValueChange = { state.onNullCamera3DTiltChange(it) },
                        valueRange = -45f..45f
                    )
                }
            }
        }
    }
}

@Composable
fun ToolSettingsDrawerContent(
    activeToolSetting: String?,
    state: EditorStateHolder,
    onClose: () -> Unit,
    onApply: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val applyTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White

    if (activeToolSetting == null) return

    val isEffectOrFilterSubScreen = (activeToolSetting in listOf("Effect", "Effects", "Shake", "Blur") && state.activeEffectAdjustment != null) ||
            (activeToolSetting in listOf("Filter", "Filters", "Color Filter") && state.activeFilterAdjustment != null)

    val isDedicatedCustomDrawer = activeToolSetting == "Motion Track" ||
        activeToolSetting == "Motion Tracker" ||
        activeToolSetting == "Cutout" ||
        activeToolSetting == "Adjustment"

    Column(modifier = Modifier.fillMaxSize()) {
        if (!isDedicatedCustomDrawer && !isEffectOrFilterSubScreen) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${activeToolSetting.uppercase()} SETTINGS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = themeState.activeGlowColor
                )

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = subTextColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Divider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }

        val contentContainerModifier = if (activeToolSetting == "Adjustment") {
            Modifier.fillMaxWidth().weight(1f)
        } else {
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
        }

        Box(modifier = contentContainerModifier) {
            when (activeToolSetting) {
                "Sound", "Volume", "Audio", "Voice Filter", "Pitch", "Enhance Voice", "Denoise", "Sound Settings" -> SoundSettingsView(state = state)
                "Trim" -> TrimSettingsView(state = state)
                "Layers" -> LayersSettingsView(state = state)
                "Position", "Transform", "Rotate", "Scale", "Zoom", "Compress", "Move" -> PositionSettingsView(state = state)
                "Crop", "Size" -> CropSettingsView(state = state)
                "Speed" -> SpeedSettingsView(state = state)
                "Motion Track", "Motion Tracker" -> MotionTrackSettingsView(state = state, onClose = onClose)
                "Chroma", "Chroma Key", "Green Screen" -> ChromaSettingsView(state = state)
                "Cutout" -> CutoutSettingsView(state = state, onClose = onClose)
                "Motion Blur" -> MotionBlurSettingsView(state = state)
                "Adjustment" -> AdjustmentSettingsView(state = state, onClose = onClose, onApply = onApply)
                "Effect", "Effects", "Shake", "Blur" -> EffectSettingsView(state = state)
                "Filter", "Filters", "Color Filter" -> FilterSettingsView(state = state)
                "Mask" -> MaskSettingsView(state = state)
                "Blend", "Blend Mode" -> BlendSettingsView(state = state)
                "Text", "Edit" -> TextSettingsView(state = state)
                "Auto CC" -> AutoCCSettingsView()
                "Camera", "Null Camera", "Null Layer", "3D Camera" -> CameraSettingsView(state = state)
                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                    ) {
                        Text(
                            text = "$activeToolSetting settings loaded.",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (!isDedicatedCustomDrawer) {
            Spacer(modifier = Modifier.height(6.dp))
            if (isEffectOrFilterSubScreen) {
                Button(
                    onClick = {
                        state.onActiveEffectAdjustmentChange(null)
                        state.onActiveFilterAdjustmentChange(null)
                        onApply()
                    },
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
                ) {
                    Text("Apply", color = applyTextColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onClose,
                        modifier = Modifier.weight(1f).height(30.dp).testTag("tool_drawer_discard_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, themeState.activeGlowColor.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = themeState.activeGlowColor)
                    ) {
                        Text("Discard", color = themeState.activeGlowColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onApply,
                        modifier = Modifier.weight(1.2f).height(30.dp).testTag("tool_drawer_apply_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
                    ) {
                        Text("Apply", color = applyTextColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
