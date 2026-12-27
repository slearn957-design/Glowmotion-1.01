package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import java.io.File
import kotlin.math.roundToInt
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.CutoutSegmentationHelper
import com.example.utils.MediaPipeMotionTracker
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.example.util.VideoThumbnailHelper
import kotlinx.coroutines.isActive
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

enum class HeavyEffectType(val displayName: String) {
    CHROMA_KEY("Chroma Key"),
    AI_CUTOUT("AI Cutout"),
    MOTION_BLUR("Motion Blur")
}

data class HeavyEffectJobState(
    val effectType: HeavyEffectType = HeavyEffectType.CHROMA_KEY,
    val isProcessing: Boolean = false,
    val isMinimizedInBackground: Boolean = false,
    val processedFrames: Int = 0,
    val totalFrames: Int = 0,
    val progressPercent: Float = 0f,
    val targetClipId: String? = null,
    val signature: String? = null,
    val errorMessage: String? = null
)

data class EditorLayerSummary(
    val trackKey: String,
    val displayName: String,
    val clipCount: Int,
    val mediaType: String,
    val previewUri: Uri?,
    val isHidden: Boolean,
    val isLocked: Boolean,
    val clipId: String? = null,
    val layerToken: String = trackKey
)

data class TransformValues(
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotation: Float,
    val opacity: Float
)

public class VideoEditorState(
    initialRatio: String = "9:16",
    var coroutineScope: CoroutineScope? = null,
    var context: Context? = null
) {
    var isDarkTheme by mutableStateOf(true)
    val timelineScrollState = ScrollState(0)
    val bottomToolsScrollState = LazyListState(0)

    var selectedResolution by mutableStateOf("1080P")
    var selectedFps by mutableStateOf("60")
    var selectedBitrate by mutableStateOf("Recommended")
    var showExportSettings by mutableStateOf(false)

    var isFullScreenPreviewActive by mutableStateOf(false)
    var isExportScreenActive by mutableStateOf(false)

    // Project Persistence Identity
    var projectId by mutableStateOf(UUID.randomUUID().toString())
    var projectName by mutableStateOf("Untitled Project")
    var missingMediaWarning by mutableStateOf<String?>(null)

    // Media slots
    var mainMediaName by mutableStateOf<String?>(null)
    var mainMediaUri by mutableStateOf<Uri?>(null)
    var overlayMediaUri by mutableStateOf<Uri?>(null)
    var mainMediaType by mutableStateOf<String>("Video") // "Video" or "Photo"
    var overlayMediaName by mutableStateOf<String?>(null)
    var overlayMediaType by mutableStateOf<String>("Video")

    // Multi-clip Timeline State
    var mainClips by mutableStateOf(emptyList<TimelineClip>())
    var audioClips by mutableStateOf(emptyList<TimelineClip>())
    var overlayClips by mutableStateOf(emptyList<TimelineClip>())
    var textClips by mutableStateOf(emptyList<TimelineClip>())
    var effectClips by mutableStateOf(emptyList<TimelineClip>())
    var adjustmentClips by mutableStateOf(emptyList<TimelineClip>())
    var selectedClipId by mutableStateOf<String?>(null)
    var isReplacingClipId by mutableStateOf<String?>(null)
    var isReplacingTrackType by mutableStateOf<String?>(null)
    var pendingMainVideoReplacementUri by mutableStateOf<Uri?>(null)
    var pendingMainVideoReplacementName by mutableStateOf<String?>(null)
    var pendingMainVideoReplacementDuration by mutableFloatStateOf(10f)

    // Interactivity States
    var isPlaying by mutableStateOf(false)
    var currentTimeSecs by mutableStateOf(0.0f)
    var maxProjectDurationSecs by mutableStateOf(60.0f)
    var trimStartSecs by mutableStateOf(0.0f)
    var trimEndSecs by mutableStateOf(60.0f)
    var currentRatio by mutableStateOf(initialRatio)
    var activeToolSetting by mutableStateOf<String?>(null)
    var timelineZoomScale by mutableStateOf(1.0f)
    var isScrubbingThumbnailBar by mutableStateOf(false)

    // Move Sub-mode ("move", "rotate", "zoom")
    var moveSubMode by mutableStateOf("move")

    // Chroma Aim Target Reticle on Canvas
    var isChromaAimActive by mutableStateOf(false)
    var chromaAimX by mutableStateOf(0f)
    var chromaAimY by mutableStateOf(0f)
    var chromaCustomColor by mutableStateOf(androidx.compose.ui.graphics.Color(0xFF10B981))
    var effectTargetLayerDialogClipId by mutableStateOf<String?>(null)
    var activeEffectAdjustment by mutableStateOf<String?>(null)
    var activeFilterAdjustment by mutableStateOf<String?>(null)
    var pendingMotionTrackKeyframes by mutableStateOf<List<CustomKeyframe>?>(null)

    // Green checkpoint marks along the timeline
    var checkpoints by mutableStateOf<List<Float>>(emptyList())

    val hasAnyMedia: Boolean
        get() = mainClips.isNotEmpty() ||
                overlayClips.isNotEmpty() ||
                audioClips.isNotEmpty() ||
                textClips.isNotEmpty() ||
                effectClips.isNotEmpty() ||
                adjustmentClips.isNotEmpty() ||
                mainMediaUri != null ||
                overlayMediaUri != null

    fun getSelectedClip(): TimelineClip? {
        val clipId = selectedClipId ?: return null
        return when (selectedTrackType) {
            "main" -> mainClips.find { it.id == clipId }
            "overlay" -> overlayClips.find { it.id == clipId }
            "audio" -> audioClips.find { it.id == clipId }
            "text" -> textClips.find { it.id == clipId }
            "effect" -> effectClips.find { it.id == clipId }
            "adjustment" -> adjustmentClips.find { it.id == clipId }
            else -> null
        } ?: mainClips.find { it.id == clipId }
          ?: overlayClips.find { it.id == clipId }
          ?: audioClips.find { it.id == clipId }
          ?: textClips.find { it.id == clipId }
          ?: effectClips.find { it.id == clipId }
          ?: adjustmentClips.find { it.id == clipId }
    }

    val totalProjectDuration: Float
        get() {
            var maxEnd = 0f
            mainClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            overlayClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            audioClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            textClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            effectClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            adjustmentClips.forEach { maxEnd = maxOf(maxEnd, it.startSecs + it.durationSecs) }
            if (maxEnd <= 0f) {
                if (mainMediaUri != null || overlayMediaUri != null) {
                    return maxProjectDurationSecs
                }
                return 0f
            }
            return maxEnd
        }

    fun togglePlayPause(): Boolean {
        if (!hasAnyMedia) {
            isPlaying = false
            alertToastMessage = "No layers added! Please add video, audio, or text first."
            showToastNotification = true
            return false
        }
        val selClip = getSelectedClip()
        if (selClip != null) {
            val clipStart = selClip.startSecs
            val clipEnd = selClip.startSecs + selClip.durationSecs
            if (!isPlaying) {
                if (currentTimeSecs < clipStart || currentTimeSecs >= clipEnd - 0.04f) {
                    currentTimeSecs = clipStart
                }
            }
        } else {
            val effectiveDuration = if (totalProjectDuration > 0f) totalProjectDuration else maxProjectDurationSecs
            if (!isPlaying) {
                if (currentTimeSecs >= effectiveDuration - 0.04f) {
                    currentTimeSecs = 0f
                }
            }
        }
        isPlaying = !isPlaying
        return isPlaying
    }

    fun jumpPrevious() {
        if (isPlaying) return
        val selClip = getSelectedClip()
        val curr = currentTimeSecs

        if (selClip != null) {
            // LAYER SELECTED:
            // Snap backwards to previous keyframes of this clip, checkpoints, or clip start
            val clipStart = selClip.startSecs
            val clipEnd = selClip.startSecs + selClip.durationSecs
            val kfPoints = customKeyframesList.filter { kf ->
                val belongs = (kf.clipId == selClip.id) || 
                    (kf.target.equals(selClip.trackType, ignoreCase = true) && kf.timeSecs >= (clipStart - 0.05f) && kf.timeSecs <= (clipEnd + 0.05f))
                belongs
            }.map { it.timeSecs }
            val cpPoints = checkpoints.filter { it >= clipStart - 0.05f && it <= clipEnd + 0.05f }
            val candidates = (listOf(clipStart) + kfPoints + cpPoints).distinct().sorted()
            val earlier = candidates.filter { it < curr - 0.02f }
            currentTimeSecs = if (earlier.isNotEmpty()) {
                earlier.maxOrNull() ?: clipStart
            } else {
                clipStart
            }
        } else {
            // UNSELECTED TIMELINE:
            // Jumps backward towards 0s:
            // Candidates: previous green checkpoints, clip boundaries, previous minute boundary, 0s
            val allClips = mainClips + overlayClips + audioClips + textClips + adjustmentClips + effectClips
            val clipBounds = allClips.flatMap { listOf(it.startSecs, it.startSecs + it.durationSecs) }
            val cpPoints = checkpoints
            val prevMinute = if (curr > 60f) {
                val currentMinStart = kotlin.math.floor(curr / 60f) * 60f
                if (curr - currentMinStart > 0.1f) currentMinStart else (currentMinStart - 60f).coerceAtLeast(0f)
            } else 0f

            val candidates = (listOf(0f, prevMinute) + cpPoints + clipBounds).distinct().sorted()
            val earlier = candidates.filter { it < curr - 0.02f }
            currentTimeSecs = earlier.maxOrNull() ?: 0f
        }
    }

    fun jumpNext() {
        if (isPlaying) return
        val selClip = getSelectedClip()
        val curr = currentTimeSecs

        if (selClip != null) {
            // LAYER SELECTED:
            // Snap forward to next keyframes of this clip, checkpoints, or clip end
            val clipStart = selClip.startSecs
            val clipEnd = selClip.startSecs + selClip.durationSecs
            val kfPoints = customKeyframesList.filter { kf ->
                val belongs = (kf.clipId == selClip.id) || 
                    (kf.target.equals(selClip.trackType, ignoreCase = true) && kf.timeSecs >= (clipStart - 0.05f) && kf.timeSecs <= (clipEnd + 0.05f))
                belongs
            }.map { it.timeSecs }
            val cpPoints = checkpoints.filter { it >= clipStart - 0.05f && it <= clipEnd + 0.05f }
            val candidates = (listOf(clipEnd) + kfPoints + cpPoints).distinct().sorted()
            val later = candidates.filter { it > curr + 0.02f }
            currentTimeSecs = if (later.isNotEmpty()) {
                later.minOrNull() ?: clipEnd
            } else {
                clipEnd
            }
        } else {
            // UNSELECTED TIMELINE:
            // Timeline has no end!
            // First destination ahead is the end of the longest layer (media end)
            // If already at or past longest layer end, destination is next whole minute start (60s, 120s, 180s, etc.)
            // But if there is any green line (checkpoint) before reaching that destination, stop at the green line first!
            val allClips = mainClips + overlayClips + audioClips + textClips + adjustmentClips + effectClips
            val clipEndMax = allClips.maxOfOrNull { it.startSecs + it.durationSecs } ?: 0f

            val primaryTarget = if (curr < clipEndMax - 0.05f) {
                clipEndMax
            } else {
                val nextMin = ((kotlin.math.floor(curr / 60f).toInt() + 1) * 60).toFloat()
                nextMin
            }

            val intermediateGreen = checkpoints.filter { it > curr + 0.05f && it <= primaryTarget }.minOrNull()
            currentTimeSecs = intermediateGreen ?: primaryTarget
        }
    }

    fun toggleCheckpoint(): Boolean {
        val curr = currentTimeSecs
        val nearest = checkpoints.minByOrNull { kotlin.math.abs(it - curr) }
        return if (nearest != null && kotlin.math.abs(nearest - curr) <= 0.05f) {
            checkpoints = checkpoints.filter { it != nearest }
            alertToastMessage = "Checkpoint removed"
            showToastNotification = true
            false
        } else {
            checkpoints = (checkpoints + curr).sorted()
            alertToastMessage = "Checkpoint added at 00:${String.format(java.util.Locale.US, "%04.1f", curr)}s"
            showToastNotification = true
            true
        }
    }

    fun removeCheckpoint(atSecs: Float) {
        val nearest = checkpoints.minByOrNull { kotlin.math.abs(it - atSecs) }
        if (nearest != null && kotlin.math.abs(nearest - atSecs) <= 0.05f) {
            checkpoints = checkpoints.filter { it != nearest }
            alertToastMessage = "Checkpoint removed"
            showToastNotification = true
        }
    }

    // Selection states
    var selectedTrackType by mutableStateOf<String?>(null)
    var hasNullLayer by mutableStateOf(false)
    var hasTextLayer by mutableStateOf(false)
    var textLayerContent by mutableStateOf("Trending Sound Sync Effect Words")
    var showCanvasRatioDialog by mutableStateOf(false)
    var showAddActionSheet by mutableStateOf(false)
    var showResetConfirmationDialog by mutableStateOf(false)
    var customRatioValue by mutableStateOf(1.2f)

    // Sound & Volume Mixer States
    var masterVolume by mutableFloatStateOf(1.0f)
    var isMasterMuted by mutableStateOf(false)
    var mainTrackVolume by mutableFloatStateOf(1.0f)
    var audioTrackVolume by mutableFloatStateOf(1.0f)
    var overlayTrackVolume by mutableFloatStateOf(1.0f)
    var audioDuckingEnabled by mutableStateOf(false)
    var noiseReductionEnabled by mutableStateOf(false)

    // Adjustable Parameters
    var isMotionBlurProcessing by mutableStateOf(false)
    var motionBlurProgress by mutableStateOf(0f)
    var showMotionBlurSuccessBadge by mutableStateOf(false)
    var motionBlurAngle by mutableStateOf(0f)
    var motionBlurAmount by mutableStateOf(50f)
    var motionBlurEnabled by mutableStateOf(false)
    var motionBlurMultiplier by mutableStateOf(40f)
    var motionBlurSamples by mutableStateOf("16 Samples")
    var motionTrackMode by mutableStateOf("Custom")
    var motionTrackObjectSize by mutableFloatStateOf(0.08f)
    var motionVideoBehavior by mutableStateOf("Lock object at start position")
    var isDetectingTarget by mutableStateOf(false)
    var candidateTargets by mutableStateOf<List<MediaPipeMotionTracker.DetectionResult>>(emptyList())
    var selectedCandidateIndex by mutableStateOf(0)
    var savedTrackingTemplate: MediaPipeMotionTracker.TemplateKernel? = null
    var lastTrackingResults by mutableStateOf<List<MediaPipeMotionTracker.TrackingResult>>(emptyList())
    var motionTrackPrecision by mutableStateOf(85f)
    var motionTrackBiasX by mutableStateOf(0f)
    var motionTrackBiasY by mutableStateOf(0f)
    var motionAutoCropRatio by mutableStateOf("Off") // "Off", "9:16", "1:1", "16:9"
    var trackingLossDetected by mutableStateOf(false)
    internal var preTrackingKeyframes: List<CustomKeyframe> = emptyList()
    internal var preTrackingTransform: TransformValues? = null
    private var preTrackingHistorySnapshot: EditorHistoryState? = null
    private var preFullScreenBoostFactor: Float? = null
    var cutoutMethod by mutableStateOf("Smart Portrait")
    var cutoutFeather by mutableStateOf(30f)
    var speedCurveType by mutableStateOf("Hero Montage")
    var speedMultiplier by mutableStateOf(1.0f)
    var colorContrastValue by mutableStateOf(50f)
    var colorSaturationValue by mutableStateOf(60f)

    // Dynamic state parameters
    var selectedEffectName by mutableStateOf("None")
    var effectIntensity by mutableStateOf(0f)
    var selectedFilterName by mutableStateOf("None")
    var filterIntensity by mutableStateOf(0f)
    var subtitleLanguage by mutableStateOf("English Auto Detect")
    var selectedCameraMode by mutableStateOf("Cinematic Gyro Focus")

    // Position Offsets
    var isSecondaryControlsMode by mutableStateOf(false)
    var positionX by mutableStateOf(0f)
    var positionY by mutableStateOf(0f)
    var overlayPositionX by mutableStateOf(0f)
    var overlayPositionY by mutableStateOf(0f)
    var positionZRotation by mutableStateOf(0f)

    // Engine Transforms
    var mainMediaScale by mutableStateOf(1.0f)
    var overlayScale by mutableStateOf(1.2f)
    var overlayRotation by mutableStateOf(0.0f)

    var anchorPointX by mutableStateOf(0.5f)
    var anchorPointY by mutableStateOf(0.5f)

    var isMainFlippedH by mutableStateOf(false)
    var isMainFlippedV by mutableStateOf(false)
    var isOverlayFlippedH by mutableStateOf(false)
    var isOverlayFlippedV by mutableStateOf(false)

    var mainMediaOpacity by mutableStateOf(1.0f)
    var overlayOpacity by mutableStateOf(1.0f)

    var chromaKeyEnabled by mutableStateOf(false)
    var chromaKeyColor by mutableStateOf("Green")
    var chromaKeyThreshold by mutableStateOf(50f)
    var chromaKeyFeather by mutableStateOf(15f)
    var chromaKeySpill by mutableStateOf(20f)
    var isChromaProcessing by mutableStateOf(false)
    var chromaProcessingProgress by mutableFloatStateOf(0f)

    // Frame-by-frame Chroma Key Video Baking & Reusable Heavy-Effect Job State
    var isChromaAimDragging by mutableStateOf(false)
    var isChromaBaking by mutableStateOf(false)
    var isChromaMinimizedInBackground by mutableStateOf(false)
    var chromaProcessedFrames by mutableIntStateOf(0)
    var chromaTotalFrames by mutableIntStateOf(0)
    var chromaProgressPercent by mutableFloatStateOf(0f)
    var activeChromaBakeClipId by mutableStateOf<String?>(null)
    var activeChromaBakeSignature by mutableStateOf<String?>(null)
    var completedChromaSignatures by mutableStateOf<Map<String, String>>(emptyMap())
    var chromaBakeVersion by mutableIntStateOf(0)
    var chromaBakeErrorMessage by mutableStateOf<String?>(null)
    var chromaBakeJob by mutableStateOf<Job?>(null)
    @Volatile var activeChromaSessionId: Long = 0L

    val activeHeavyEffectJob: HeavyEffectJobState
        get() = if (isCutoutBaking) {
            HeavyEffectJobState(
                effectType = HeavyEffectType.AI_CUTOUT,
                isProcessing = isCutoutBaking,
                isMinimizedInBackground = isCutoutMinimizedInBackground,
                processedFrames = cutoutProcessedFrames,
                totalFrames = cutoutTotalFrames,
                progressPercent = cutoutProgressPercent,
                targetClipId = activeCutoutBakeClipId,
                signature = activeCutoutBakeSignature,
                errorMessage = cutoutBakeErrorMessage
            )
        } else {
            HeavyEffectJobState(
                effectType = HeavyEffectType.CHROMA_KEY,
                isProcessing = isChromaBaking,
                isMinimizedInBackground = isChromaMinimizedInBackground,
                processedFrames = chromaProcessedFrames,
                totalFrames = chromaTotalFrames,
                progressPercent = chromaProgressPercent,
                targetClipId = activeChromaBakeClipId,
                signature = activeChromaBakeSignature,
                errorMessage = chromaBakeErrorMessage
            )
        }

    // Mask Tool States
    var maskShape by mutableStateOf("None")
    var maskSize by mutableFloatStateOf(100f)
    var maskFeather by mutableFloatStateOf(0f)
    var maskRotation by mutableFloatStateOf(0f)
    var isMaskInverted by mutableStateOf(false)

    // Blend Mode
    var overlayBlendMode by mutableStateOf("Normal")

    // Effects (Shake, Blur, etc.)
    var isShakeEffectEnabled by mutableStateOf(false)
    var shakeIntensity by mutableFloatStateOf(50f)
    var shakeSpeed by mutableFloatStateOf(50f)
    var shakeType by mutableStateOf("Handheld Cam")
    var blurEffectAmount by mutableFloatStateOf(0f)

    // Null Object & Camera Layer
    var nullCameraPanX by mutableFloatStateOf(0f)
    var nullCameraPanY by mutableFloatStateOf(0f)
    var nullCameraZoom by mutableFloatStateOf(1.0f)
    var nullCameraRotation by mutableFloatStateOf(0f)
    var nullCamera3DTilt by mutableFloatStateOf(0f)

    fun cameraNow(): CustomKeyframe = cameraPoseAt(
        customKeyframesList, currentTimeSecs,
        CustomKeyframe(currentTimeSecs, "camera", nullCameraPanX, nullCameraPanY, nullCameraZoom, nullCameraRotation)
    )

    private fun cameraKeyIndexAtPlayhead(): Int = customKeyframesList.indexOfFirst {
        it.target == "camera" && kotlin.math.abs(it.timeSecs - currentTimeSecs) <= 0.05f
    }

    /** Edit camera values; once the camera is animated, the edit is keyed at the playhead. */
    fun editCamera(change: () -> Unit) {
        val now = cameraNow()
        nullCameraPanX = now.posX
        nullCameraPanY = now.posY
        nullCameraZoom = now.scale
        nullCameraRotation = now.rotation
        change()
        if (customKeyframesList.none { it.target == "camera" }) return
        val key = CustomKeyframe(currentTimeSecs, "camera", nullCameraPanX, nullCameraPanY,
            nullCameraZoom, nullCameraRotation, isManual = true)
        val list = customKeyframesList.toMutableList()
        val i = cameraKeyIndexAtPlayhead()
        if (i >= 0) list[i] = key.copy(timeSecs = list[i].timeSecs) else list.add(key)
        customKeyframesList = list.sortedBy { it.timeSecs }
    }

    private fun removeCameraKeyAtPlayhead(): Boolean {
        val i = cameraKeyIndexAtPlayhead()
        if (i < 0) return false
        saveHistorySnapshot("Remove Camera Keyframe")
        customKeyframesList = customKeyframesList.toMutableList().also { it.removeAt(i) }
        notify("Camera keyframe deleted")
        return true
    }

    var aiCutoutEnabled by mutableStateOf(false)
    var aiCutoutFeather by mutableFloatStateOf(0f)
    var aiCutoutObjectAdjust by mutableFloatStateOf(50f)
    var aiCutoutTargetMode by mutableStateOf("Object") // "Object", "Body", "Custom"
    var aiCutoutActionMode by mutableStateOf("KEEP_OBJECT") // "KEEP_OBJECT", "REMOVE_OBJECT"
    var aiCutoutEngine by mutableStateOf(com.example.utils.MediaPipeCutoutEngine.ENGINE_SAM3_1) // "SAM_3_1", "MEDIAPIPE"
    var aiCutoutAnchorX by mutableFloatStateOf(0.5f)
    var aiCutoutAnchorY by mutableFloatStateOf(0.5f)
    var aiCutoutCustomPoints by mutableStateOf<List<CutoutPromptPoint>>(emptyList())
    var sam2InstallStatusText by mutableStateOf<String?>(null)
    var isSam2ModelInstalling by mutableStateOf(false)
    var sam2InstallProgress by mutableFloatStateOf(0f)

    // Frame-by-frame AI Cutout Video Baking & Live Yellow Object Highlight State
    var isCutoutAimDragging by mutableStateOf(false)
    var isCutoutPreviewDetecting by mutableStateOf(false)
    var cutoutPreviewMaskBitmap by mutableStateOf<android.graphics.Bitmap?>(null)
    var cutoutPreviewClipId by mutableStateOf<String?>(null)
    var isCutoutBaking by mutableStateOf(false)
    var isCutoutMinimizedInBackground by mutableStateOf(false)
    var cutoutProcessedFrames by mutableIntStateOf(0)
    var cutoutTotalFrames by mutableIntStateOf(0)
    var cutoutProgressPercent by mutableFloatStateOf(0f)
    var activeCutoutBakeClipId by mutableStateOf<String?>(null)
    var activeCutoutBakeSignature by mutableStateOf<String?>(null)
    var completedCutoutSignatures by mutableStateOf<Map<String, String>>(emptyMap())
    var cutoutBakeVersion by mutableIntStateOf(0)
    var cutoutBakeErrorMessage by mutableStateOf<String?>(null)
    var cutoutBakeJob by mutableStateOf<Job?>(null)
    var cutoutDetectJob by mutableStateOf<Job?>(null)
    var cutoutPreviewDebounceJob by mutableStateOf<Job?>(null)
    private var cutoutPrewarmJob by mutableStateOf<Job?>(null)
    @Volatile var activeCutoutSessionId: Long = 0L
    @Volatile var activeCutoutDetectSeq: Long = 0L
    private var lastRequestedCutoutPreviewKey: String? = null
    private var lastCompletedCutoutPreviewKey: String? = null
    private var lastPrewarmedCutoutSignature: String? = null
    private var lastCutoutWorkerJob: Job? = null

    var colorBrightnessValue by mutableStateOf(50f)
    var imageSharpnessValue by mutableStateOf(0f)
    var textFontStyle by mutableStateOf("SansSerif")

    // CapCut-style Color Adjustment & Adjustment Layer State
    var globalColorAdjust by mutableStateOf(com.example.utils.ColorAdjustParams())
    var isComparingAdjustmentOriginal by mutableStateOf(false)
    var activeAdjustSubTool by mutableStateOf("Auto")
    var autoAdjustBaseParams by mutableStateOf<com.example.utils.ColorAdjustParams?>(null)
    var autoAdjustIntensity by mutableFloatStateOf(100f)
    var isAutoAdjustAnalyzing by mutableStateOf(false)
    var activeAdjustLookId by mutableStateOf<String?>(null)
    var activeAdjustLookIntensity by mutableFloatStateOf(100f)
    var customAdjustmentPresets by mutableStateOf<List<com.example.utils.SavedEffectPreset>>(emptyList())

    fun getActiveAdjustmentTargetClip(): TimelineClip? {
        val cid = selectedClipId
        return when (selectedTrackType?.lowercase()) {
            "adjustment" -> (if (cid != null) adjustmentClips.find { it.id == cid } else null)
                ?: adjustmentClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                ?: adjustmentClips.firstOrNull()
            "overlay" -> (if (cid != null) overlayClips.find { it.id == cid } else null)
                ?: getActiveOverlayClip()
                ?: overlayClips.firstOrNull()
            "main" -> (if (cid != null) mainClips.find { it.id == cid } else null)
                ?: getActiveMainClip()
                ?: mainClips.firstOrNull()
            else -> getActiveMainClip()
                ?: mainClips.firstOrNull()
                ?: getActiveOverlayClip()
                ?: overlayClips.firstOrNull()
                ?: adjustmentClips.firstOrNull()
        }
    }

    fun getActiveAdjustmentParams(): com.example.utils.ColorAdjustParams {
        val target = getActiveAdjustmentTargetClip()
        return target?.colorAdjust ?: globalColorAdjust
    }

    fun applyColorAdjustParamsToTarget(newParams: com.example.utils.ColorAdjustParams) {
        val target = getActiveAdjustmentTargetClip()
        if (target != null) {
            when (target.trackType.lowercase()) {
                "main" -> {
                    mainClips = mainClips.map {
                        if (it.id == target.id) it.copy(
                            colorAdjust = newParams,
                            colorBrightness = newParams.brightness,
                            imageSharpness = newParams.sharpen
                        ) else it
                    }
                    colorBrightnessValue = 50f + newParams.brightness
                    colorContrastValue = 50f + newParams.contrast
                    colorSaturationValue = 60f + newParams.saturation
                    imageSharpnessValue = newParams.sharpen
                }
                "overlay" -> {
                    overlayClips = overlayClips.map {
                        if (it.id == target.id) it.copy(
                            colorAdjust = newParams,
                            colorBrightness = newParams.brightness,
                            imageSharpness = newParams.sharpen
                        ) else it
                    }
                }
                "adjustment" -> {
                    adjustmentClips = adjustmentClips.map {
                        if (it.id == target.id) it.copy(colorAdjust = newParams) else it
                    }
                }
            }
        } else {
            globalColorAdjust = newParams
            colorBrightnessValue = 50f + newParams.brightness
            colorContrastValue = 50f + newParams.contrast
            colorSaturationValue = 60f + newParams.saturation
            imageSharpnessValue = newParams.sharpen
        }
    }

    fun addAdjustmentLayerClip(name: String = "Adjustment ${adjustmentClips.size + 1}"): TimelineClip {
        saveHistorySnapshot("Add Adjustment Layer")
        val nextLane = if (adjustmentClips.isEmpty()) 0 else (adjustmentClips.maxOf { it.laneIndex } + 1)
        val totalDur = totalProjectDuration.takeIf { it > 0.5f } ?: 10f
        val start = currentTimeSecs.coerceIn(0f, (totalDur - 0.5f).coerceAtLeast(0f))
        val dur = 5.0f.coerceAtMost((totalDur - start).coerceAtLeast(1.0f))
        val newClip = TimelineClip(
            id = java.util.UUID.randomUUID().toString(),
            trackType = "adjustment",
            name = name,
            startSecs = start,
            durationSecs = dur,
            mediaType = "Adjustment",
            colorAccent = androidx.compose.ui.graphics.Color(0xFFA855F7),
            laneIndex = nextLane
        )
        adjustmentClips = adjustmentClips + newClip
        if (!_trackOrder.contains("adjustment")) {
            _trackOrder = listOf("adjustment") + _trackOrder
        }
        ensureTokenInLayerOrder("clip:${newClip.id}", "adjustment")
        selectedTrackType = "adjustment"
        selectedClipId = newClip.id
        autoAdjustBaseParams = null
        autoAdjustIntensity = 100f
        activeAdjustLookId = null
        activeAdjustLookIntensity = 100f
        activeToolSetting = "Adjustment"
        beginToolSession("Adjustment")
        notify("Added Adjustment Layer '$name'")
        return newClip
    }

    fun applyCurrentAdjustmentsToAllMainClips() {
        val current = getActiveAdjustmentParams()
        saveHistorySnapshot("Apply Adjustments to All Clips")
        globalColorAdjust = current
        mainClips = mainClips.map {
            it.copy(
                colorAdjust = current,
                colorBrightness = current.brightness,
                imageSharpness = current.sharpen
            )
        }
        colorBrightnessValue = 50f + current.brightness
        colorContrastValue = 50f + current.contrast
        colorSaturationValue = 60f + current.saturation
        imageSharpnessValue = current.sharpen
        val count = mainClips.size.coerceAtLeast(1)
        notify("Applied adjustments to all $count main clip${if (count == 1) "" else "s"}")
    }

    fun resetSingleAdjustmentField(subTool: String = activeAdjustSubTool) {
        val cur = getActiveAdjustmentParams()
        val updated = when (subTool) {
            "Brightness" -> cur.copy(brightness = 0f)
            "Contrast" -> cur.copy(contrast = 0f)
            "Saturation" -> cur.copy(saturation = 0f)
            "Exposure" -> cur.copy(exposure = 0f)
            "Temperature" -> cur.copy(temperature = 0f)
            "Highlights" -> cur.copy(highlights = 0f)
            "Shadows" -> cur.copy(shadows = 0f)
            "Sharpen" -> cur.copy(sharpen = 0f)
            "Clarity" -> cur.copy(clarity = 0f)
            "Fade" -> cur.copy(fade = 0f)
            "Particles" -> cur.copy(grain = 0f)
            "HDR Detail" -> cur.copy(hdr = 0f)
            "Glow" -> cur.copy(bloom = 0f, bloomWarmth = 0f)
            "Blur" -> cur.copy(blur = 0f)
            "CC 1", "CC 2", "CC 3", "HDR" -> {
                if (activeAdjustLookId == subTool) {
                    activeAdjustLookId = null
                    activeAdjustLookIntensity = 100f
                }
                com.example.utils.ColorAdjustParams()
            }
            "HSL" -> cur.copy(hsl = emptyMap())
            "Curves" -> cur.copy(curves = com.example.utils.CurveChannelData())
            "Color Wheels" -> cur.copy(colorWheels = com.example.utils.ColorWheelsData())
            "Auto" -> {
                autoAdjustBaseParams = null
                autoAdjustIntensity = 100f
                com.example.utils.ColorAdjustParams()
            }
            else -> cur
        }
        applyColorAdjustParamsToTarget(updated)
        notify("Reset $subTool to 0")
    }

    fun selectAdjustmentLook(lookId: String) {
        val preset = com.example.utils.AdjustmentLookPreset.fromId(lookId) ?: return
        activeAdjustSubTool = preset.id
        autoAdjustBaseParams = null
        autoAdjustIntensity = 100f
        if (activeAdjustLookId != preset.id || getActiveAdjustmentParams().isNeutral()) {
            activeAdjustLookId = preset.id
            activeAdjustLookIntensity = 100f
            applyColorAdjustParamsToTarget(preset.baseParams)
            notify("${preset.label} (${preset.subtitle}) applied")
        }
    }

    fun setActiveAdjustLookIntensityValue(intensityPct: Float) {
        val lookId = activeAdjustLookId ?: activeAdjustSubTool
        val preset = com.example.utils.AdjustmentLookPreset.fromId(lookId) ?: return
        val clamped = intensityPct.coerceIn(0f, 100f)
        activeAdjustLookId = preset.id
        activeAdjustLookIntensity = clamped
        val scaled = com.example.utils.ColorAdjustmentEngine.scaleParamsByIntensity(preset.baseParams, clamped)
        applyColorAdjustParamsToTarget(scaled)
    }

    fun resetAllActiveAdjustments() {
        autoAdjustBaseParams = null
        autoAdjustIntensity = 100f
        activeAdjustLookId = null
        activeAdjustLookIntensity = 100f
        isComparingAdjustmentOriginal = false
        applyColorAdjustParamsToTarget(com.example.utils.ColorAdjustParams())
        notify("All adjustments reset to 0")
    }

    fun setAutoAdjustIntensityValue(intensityPct: Float) {
        val clamped = intensityPct.coerceIn(0f, 100f)
        autoAdjustIntensity = clamped
        val base = autoAdjustBaseParams ?: return
        applyColorAdjustParamsToTarget(com.example.utils.ColorAdjustmentEngine.scaleParamsByIntensity(base, clamped))
    }

    fun triggerAutoAdjust() {
        activeAdjustSubTool = "Auto"
        val scope = coroutineScope
        val ctx = context
        val visualClip = when (selectedTrackType?.lowercase()) {
            "overlay" -> getActiveOverlayClip() ?: overlayClips.firstOrNull()
            else -> getActiveMainClip() ?: mainClips.firstOrNull() ?: getActiveOverlayClip() ?: overlayClips.firstOrNull()
        }
        val uri = visualClip?.uri ?: mainMediaUri ?: overlayMediaUri
        val mediaType = visualClip?.mediaType ?: mainMediaType
        val localSecs = if (visualClip != null) {
            ((currentTimeSecs - visualClip.startSecs).coerceAtLeast(0f) * visualClip.speedMultiplier + visualClip.sourceOffsetSecs)
        } else {
            currentTimeSecs.coerceAtLeast(0f)
        }
        if (ctx != null && uri != null && scope != null) {
            isAutoAdjustAnalyzing = true
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        com.example.utils.CutoutSegmentationHelper.getMediaBitmap(ctx, uri, mediaType, localSecs, 480)
                    }.getOrNull()
                }
                val computed = com.example.utils.ColorAdjustmentEngine.analyzeBitmapForAutoAdjust(bmp)
                autoAdjustBaseParams = computed
                autoAdjustIntensity = 100f
                applyColorAdjustParamsToTarget(com.example.utils.ColorAdjustmentEngine.scaleParamsByIntensity(computed, 100f))
                isAutoAdjustAnalyzing = false
                notify("Auto Adjust applied")
            }
        } else {
            val computed = com.example.utils.ColorAdjustmentEngine.analyzeBitmapForAutoAdjust(null)
            autoAdjustBaseParams = computed
            autoAdjustIntensity = 100f
            applyColorAdjustParamsToTarget(computed)
            notify("Auto Adjust applied")
        }
    }

    fun refreshAdjustmentPresets(ctx: android.content.Context) {
        customAdjustmentPresets = com.example.utils.ProjectPersistenceManager
            .listPresets(ctx)
            .filter { it.source == "Adjust" || it.params.containsKey("adjustJson") }
    }

    fun saveCurrentAdjustmentAsPreset(presetName: String) {
        val ctx = context ?: return
        val clean = presetName.trim().ifBlank { "Grade ${customAdjustmentPresets.size + 1}" }
        val params = getActiveAdjustmentParams()
        val preset = com.example.utils.SavedEffectPreset(
            id = java.util.UUID.randomUUID().toString(),
            name = clean,
            source = "Adjust",
            params = com.example.utils.ColorAdjustmentEngine.toPresetMap(params),
            createdAtMs = System.currentTimeMillis()
        )
        if (com.example.utils.ProjectPersistenceManager.savePreset(ctx, preset)) {
            refreshAdjustmentPresets(ctx)
            notify("Saved preset '$clean'")
        }
    }

    fun applySavedAdjustmentPreset(preset: com.example.utils.SavedEffectPreset) {
        val parsed = com.example.utils.ColorAdjustmentEngine.fromPresetMap(preset.params)
        applyColorAdjustParamsToTarget(parsed)
        notify("Applied preset '${preset.name}'")
    }

    fun deleteSavedAdjustmentPreset(presetId: String) {
        val ctx = context ?: return
        com.example.utils.ProjectPersistenceManager.deletePreset(ctx, presetId)
        refreshAdjustmentPresets(ctx)
    }

    fun resolveEffectiveAdjustmentsForClip(
        clip: TimelineClip?,
        timeSecs: Float = currentTimeSecs,
        ignoreWhenComparing: Boolean = true
    ): com.example.utils.ColorAdjustParams {
        if (ignoreWhenComparing && isComparingAdjustmentOriginal) {
            return com.example.utils.ColorAdjustParams()
        }
        val base = clip?.colorAdjust ?: globalColorAdjust
        if (adjustmentClips.isEmpty() || hiddenTracks.contains("adjustment")) {
            return base
        }
        val tokens = getOrderedLayerTokens()
        val targetTok = when {
            clip != null && "clip:${clip.id}" in tokens -> "clip:${clip.id}"
            clip != null -> "legacy:${clip.trackType}"
            else -> "legacy:main"
        }
        val targetIdx = tokens.indexOf(targetTok).let { if (it >= 0) it else tokens.size }

        // In UI tokens (top-to-bottom), smaller index = higher Z-order (above).
        // Adjustment layers at index < targetIdx sit ABOVE this visual clip, applied bottom-to-top.
        val activeAbove = adjustmentClips
            .filter { ac ->
                !ac.isHidden &&
                    timeSecs >= ac.startSecs - 0.02f &&
                    timeSecs <= ac.startSecs + ac.durationSecs + 0.02f &&
                    !ac.colorAdjust.isNeutral()
            }
            .mapNotNull { ac ->
                val idx = tokens.indexOf("clip:${ac.id}")
                if (idx in 0 until targetIdx) idx to ac.colorAdjust else null
            }
            .sortedByDescending { it.first }
            .map { it.second }

        return com.example.utils.ColorAdjustmentEngine.combineAdjustments(base, activeAbove)
    }

    var lockedTracks by mutableStateOf(setOf<String>())
    var hiddenTracks by mutableStateOf(setOf<String>())
    var customKeyframesList by mutableStateOf(listOf<CustomKeyframe>())
    var isDraggingAnchor by mutableStateOf(false)

    // Timeline Clip Dragging Coordination
    var activeDraggingClipId: String? by mutableStateOf(null)
    var activeDraggingTrackType: String? by mutableStateOf(null)
    var draggedClipCurrentStartSecs: Float by mutableStateOf(0f)

    fun updateClipStart(trackType: String, clipId: String, newStart: Float) {
        val clamped = newStart.coerceAtLeast(0f)
        val oldClip = when (trackType.lowercase()) {
            "main" -> mainClips.find { it.id == clipId }
            "audio" -> audioClips.find { it.id == clipId }
            "overlay" -> overlayClips.find { it.id == clipId }
            "text" -> textClips.find { it.id == clipId }
            "effect" -> effectClips.find { it.id == clipId }
            "adjustment" -> adjustmentClips.find { it.id == clipId }
            else -> null
        }
        val oldStart = oldClip?.startSecs ?: clamped
        val delta = clamped - oldStart

        when (trackType.lowercase()) {
            "main" -> mainClips = mainClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
            "audio" -> audioClips = audioClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
            "overlay" -> overlayClips = overlayClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
            "text" -> textClips = textClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
            "effect" -> effectClips = effectClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
            "adjustment" -> adjustmentClips = adjustmentClips.map { if (it.id == clipId) it.copy(startSecs = clamped) else it }
        }

        // Move all keyframes belonging to this layer along with it as it moves on the timeline
        if (kotlin.math.abs(delta) > 0.0001f) {
            val clipDuration = oldClip?.durationSecs ?: 9999f
            customKeyframesList = customKeyframesList.map { kf ->
                val belongsToClip = (kf.clipId == clipId) ||
                    (kf.clipId == null && kf.target.equals(trackType, ignoreCase = true) &&
                     kf.timeSecs >= (oldStart - 0.08f) && kf.timeSecs <= (oldStart + clipDuration + 0.08f))
                if (belongsToClip) {
                    kf.copy(clipId = clipId, timeSecs = (kf.timeSecs + delta).coerceAtLeast(0f))
                } else {
                    kf
                }
            }
        }
    }

    // Visual Crop (Main + Overlay + Circle geometry)
    var cropLeft by mutableStateOf(0f)
    var cropTop by mutableStateOf(0f)
    var cropRight by mutableStateOf(100f)
    var cropBottom by mutableStateOf(100f)
    var isCircleCrop by mutableStateOf(false)
    var circleCenterX by mutableFloatStateOf(0.5f)
    var circleCenterY by mutableFloatStateOf(0.5f)
    var circleSizePct by mutableFloatStateOf(80f)
    var activeCropPreset by mutableStateOf("Free")

    var overlayCropLeft by mutableStateOf(0f)
    var overlayCropTop by mutableStateOf(0f)
    var overlayCropRight by mutableStateOf(100f)
    var overlayCropBottom by mutableStateOf(100f)
    var isOverlayCircleCrop by mutableStateOf(false)
    var overlayCircleCenterX by mutableFloatStateOf(0.5f)
    var overlayCircleCenterY by mutableFloatStateOf(0.5f)
    var overlayCircleSizePct by mutableFloatStateOf(80f)
    var overlayCropPreset by mutableStateOf("Free")

    // Tool Session Snapshot (supports exact Apply / Discard restore without zoom or coordinate loss)
    private var toolSessionSnapshot: EditorHistoryState? = null
    private var toolSessionName: String? = null

    fun clearToolSession() {
        toolSessionSnapshot = null
        toolSessionName = null
    }

    fun isInToolSession(toolName: String): Boolean =
        toolSessionSnapshot != null && toolSessionName.equals(toolName, ignoreCase = true)

    fun beginToolSession(toolName: String) {
        if (toolName.equals("Crop", ignoreCase = true)) {
            when (selectedTrackType) {
                "overlay" -> {
                    val hasValidOverlay = overlayClips.any { it.id == selectedClipId }
                    if (!hasValidOverlay) {
                        selectedClipId = getActiveOverlayClip()?.id ?: overlayClips.firstOrNull()?.id
                    }
                    if (selectedClipId == null && overlayClips.isEmpty() && overlayMediaUri == null) {
                        if (mainClips.isNotEmpty() || mainMediaUri != null) {
                            selectedTrackType = "main"
                            selectedClipId = getActiveMainClip()?.id ?: mainClips.firstOrNull()?.id
                        }
                    }
                }
                "main" -> {
                    val hasValidMain = mainClips.any { it.id == selectedClipId }
                    if (!hasValidMain) {
                        selectedClipId = getActiveMainClip()?.id ?: mainClips.firstOrNull()?.id
                    }
                }
                else -> {
                    val activeMain = getActiveMainClip()
                    val activeOv = getActiveOverlayClip()
                    if (activeMain != null) {
                        selectedTrackType = "main"
                        selectedClipId = activeMain.id
                    } else if (activeOv != null) {
                        selectedTrackType = "overlay"
                        selectedClipId = activeOv.id
                    } else if (mainClips.isNotEmpty() || mainMediaUri != null) {
                        selectedTrackType = "main"
                        selectedClipId = mainClips.firstOrNull()?.id
                    } else if (overlayClips.isNotEmpty() || overlayMediaUri != null) {
                        selectedTrackType = "overlay"
                        selectedClipId = overlayClips.firstOrNull()?.id
                    }
                }
            }
        }
        if (toolName in listOf("Chroma", "Chroma Key", "Green Screen", "Cutout", "Position", "Transform", "Rotate", "Scale", "Zoom", "Move")) {
            val hasValidVisualSel = (selectedTrackType == "main" && mainClips.any { it.id == selectedClipId }) ||
                (selectedTrackType == "overlay" && overlayClips.any { it.id == selectedClipId })
            if (!hasValidVisualSel) {
                getActiveVisualClipForCutoutChroma()?.let { autoClip ->
                    selectedTrackType = autoClip.trackType
                    selectedClipId = autoClip.id
                }
            }
        }
        if (toolName.equals("Adjustment", ignoreCase = true)) {
            isComparingAdjustmentOriginal = false
            val validAdjTarget = (selectedTrackType == "adjustment" && adjustmentClips.any { it.id == selectedClipId }) ||
                (selectedTrackType == "main" && mainClips.any { it.id == selectedClipId }) ||
                (selectedTrackType == "overlay" && overlayClips.any { it.id == selectedClipId })
            if (!validAdjTarget) {
                val autoTarget = getActiveMainClip()
                    ?: mainClips.firstOrNull()
                    ?: getActiveOverlayClip()
                    ?: overlayClips.firstOrNull()
                    ?: adjustmentClips.firstOrNull()
                if (autoTarget != null) {
                    selectedTrackType = autoTarget.trackType
                    selectedClipId = autoTarget.id
                }
            }
            context?.let { refreshAdjustmentPresets(it) }
        }
        val liveClipsSignature = (mainClips + overlayClips + audioClips + textClips + adjustmentClips).map { it.id to it.mediaIdentity }
        val snapClipsSignature = toolSessionSnapshot?.let { s ->
            (s.mainClips + s.overlayClips + s.audioClips + s.textClips + s.adjustmentClips).map { it.id to it.mediaIdentity }
        }
        val snapHasDeletedClip = toolSessionSnapshot?.let { s ->
            (s.mainClips + s.overlayClips + s.audioClips + s.textClips + s.adjustmentClips).any {
                it.id in deletedClipIds || it.mediaIdentity in deletedMediaIdentities
            }
        } ?: false
        if (toolSessionSnapshot == null ||
            !toolSessionName.equals(toolName, ignoreCase = true) ||
            !activeToolSetting.equals(toolName, ignoreCase = true) ||
            liveClipsSignature != snapClipsSignature ||
            snapHasDeletedClip
        ) {
            toolSessionSnapshot = captureCurrentState("Edit $toolName")
            toolSessionName = toolName
        }
        // Sync selected clip properties into active legacy state properties
        val sel = when {
            toolName.equals("Crop", ignoreCase = true) -> {
                if (isOverlayCropTarget()) resolveActiveCropOverlayClip() else resolveActiveCropMainClip()
            }
            toolName in listOf("Chroma", "Chroma Key", "Green Screen", "Cutout") -> {
                getActiveVisualClipForCutoutChroma() ?: getSelectedClip()
            }
            else -> getSelectedClip()
        }
        if (sel != null) {
            if (sel.trackType == "overlay") {
                overlayCropLeft = sel.cropLeft
                overlayCropTop = sel.cropTop
                overlayCropRight = sel.cropRight
                overlayCropBottom = sel.cropBottom
                isOverlayCircleCrop = sel.isCircleCrop
                overlayCircleCenterX = sel.circleCenterX
                overlayCircleCenterY = sel.circleCenterY
                overlayCircleSizePct = sel.circleSizePct
                overlayCropPreset = if (sel.isCircleCrop) "Circle" else "Free"
                overlayPositionX = sel.posX
                overlayPositionY = sel.posY
                overlayScale = sel.scale
                overlayRotation = sel.rotation
                overlayOpacity = sel.opacity
                chromaKeyEnabled = sel.chromaKeyEnabled
                chromaKeyColor = sel.chromaKeyColor
                chromaCustomColor = sel.chromaCustomColor
                chromaKeyThreshold = sel.chromaKeyThreshold
                chromaKeyFeather = sel.chromaKeyFeather
                chromaKeySpill = sel.chromaKeySpill
                aiCutoutEnabled = sel.aiCutoutEnabled
                aiCutoutFeather = sel.aiCutoutFeather
                aiCutoutObjectAdjust = sel.aiCutoutObjectAdjust
                aiCutoutTargetMode = sel.aiCutoutTargetMode
                aiCutoutActionMode = sel.aiCutoutActionMode
                aiCutoutEngine = sel.aiCutoutEngine
                aiCutoutAnchorX = sel.aiCutoutAnchorX
                aiCutoutAnchorY = sel.aiCutoutAnchorY
                aiCutoutCustomPoints = sel.aiCutoutCustomPoints
            } else if (sel.trackType == "main") {
                cropLeft = sel.cropLeft
                cropTop = sel.cropTop
                cropRight = sel.cropRight
                cropBottom = sel.cropBottom
                isCircleCrop = sel.isCircleCrop
                circleCenterX = sel.circleCenterX
                circleCenterY = sel.circleCenterY
                circleSizePct = sel.circleSizePct
                activeCropPreset = if (sel.isCircleCrop) "Circle" else "Free"
                positionX = sel.posX
                positionY = sel.posY
                mainMediaScale = sel.scale
                positionZRotation = sel.rotation
                mainMediaOpacity = sel.opacity
                chromaKeyEnabled = sel.chromaKeyEnabled
                chromaKeyColor = sel.chromaKeyColor
                chromaCustomColor = sel.chromaCustomColor
                chromaKeyThreshold = sel.chromaKeyThreshold
                chromaKeyFeather = sel.chromaKeyFeather
                chromaKeySpill = sel.chromaKeySpill
                aiCutoutEnabled = sel.aiCutoutEnabled
                aiCutoutFeather = sel.aiCutoutFeather
                aiCutoutObjectAdjust = sel.aiCutoutObjectAdjust
                aiCutoutTargetMode = sel.aiCutoutTargetMode
                aiCutoutActionMode = sel.aiCutoutActionMode
                aiCutoutEngine = sel.aiCutoutEngine
                aiCutoutAnchorX = sel.aiCutoutAnchorX
                aiCutoutAnchorY = sel.aiCutoutAnchorY
                aiCutoutCustomPoints = sel.aiCutoutCustomPoints
            }
        }
        if (toolName.equals("Cutout", ignoreCase = true)) {
            detectCutoutPreviewMask()
        }
    }

    fun discardToolSession() {
        val snapshot = toolSessionSnapshot
        val wasChroma = toolSessionName in listOf("Chroma", "Chroma Key", "Green Screen")
        val wasCutout = toolSessionName.equals("Cutout", ignoreCase = true)
        if (wasChroma && !isChromaMinimizedInBackground) {
            cancelChromaKeyBake(deleteCachedFrames = false)
        }
        if (wasCutout) {
            cutoutPreviewDebounceJob?.cancel()
            cutoutPreviewDebounceJob = null
            cutoutDetectJob?.cancel()
            cutoutDetectJob = null
            cutoutPrewarmJob?.cancel()
            cutoutPrewarmJob = null
            lastPrewarmedCutoutSignature = null
            cutoutPreviewMaskBitmap = null
            cutoutPreviewClipId = null
            lastRequestedCutoutPreviewKey = null
            lastCompletedCutoutPreviewKey = null
            isCutoutPreviewDetecting = false
            isCutoutAimDragging = false
            if (isCutoutBaking && !isCutoutMinimizedInBackground) {
                cancelCutoutBake(deleteCachedFrames = false)
            }
            if (!isCutoutBaking) {
                try {
                    com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession(coroutineScope)
                } catch (_: Throwable) {}
            }
        }
        if (snapshot != null) {
            val snapClips = snapshot.mainClips + snapshot.overlayClips + snapshot.audioClips + snapshot.textClips + snapshot.adjustmentClips
            val referencesDeleted = snapClips.any {
                it.id in deletedClipIds || it.mediaIdentity in deletedMediaIdentities
            }
            val liveSig = (mainClips + overlayClips + audioClips + textClips + adjustmentClips).map { it.id to it.mediaIdentity }
            val snapSig = snapClips.map { it.id to it.mediaIdentity }
            // Never restore structural media lists from a stale tool snapshot if clips were deleted, added, or replaced
            if (!referencesDeleted && liveSig == snapSig) {
                applyState(snapshot)
                notify("Changes discarded")
            } else {
                // Only sync tool parameters back from live clip state without touching media timelines
                val liveClip = getActiveVisualClipForCutoutChroma() ?: getSelectedClip()
                if (liveClip != null) {
                    aiCutoutEnabled = liveClip.aiCutoutEnabled
                    aiCutoutFeather = liveClip.aiCutoutFeather
                    aiCutoutObjectAdjust = liveClip.aiCutoutObjectAdjust
                    aiCutoutTargetMode = liveClip.aiCutoutTargetMode
                    aiCutoutActionMode = liveClip.aiCutoutActionMode
                    aiCutoutEngine = liveClip.aiCutoutEngine
                    aiCutoutAnchorX = liveClip.aiCutoutAnchorX
                    aiCutoutAnchorY = liveClip.aiCutoutAnchorY
                    aiCutoutCustomPoints = liveClip.aiCutoutCustomPoints
                    chromaKeyEnabled = liveClip.chromaKeyEnabled
                    chromaKeyColor = liveClip.chromaKeyColor
                    chromaCustomColor = liveClip.chromaCustomColor
                    chromaKeyThreshold = liveClip.chromaKeyThreshold
                    chromaKeyFeather = liveClip.chromaKeyFeather
                    chromaKeySpill = liveClip.chromaKeySpill
                }
            }
            clearToolSession()
            if (!isChromaBaking) {
                isChromaProcessing = false
                chromaProcessingProgress = 0f
            }
            isChromaAimActive = false
            isChromaAimDragging = false
            isComparingAdjustmentOriginal = false
        }
    }

    fun commitToolSession(actionDesc: String? = null) {
        val wasChroma = toolSessionName in listOf("Chroma", "Chroma Key", "Green Screen")
        if (wasChroma) {
            updateActiveVisualClipForCutoutChroma { clip ->
                clip.copy(
                    chromaKeyEnabled = chromaKeyEnabled,
                    chromaKeyColor = chromaKeyColor,
                    chromaCustomColor = chromaCustomColor,
                    chromaKeyThreshold = chromaKeyThreshold,
                    chromaKeyFeather = chromaKeyFeather,
                    chromaKeySpill = chromaKeySpill
                )
            }
        }
        val snapshot = toolSessionSnapshot
        if (snapshot != null) {
            val labelled = if (actionDesc != null) snapshot.copy(actionDescription = actionDesc) else snapshot
            undoStack = (undoStack + labelled).takeLast(40)
            redoStack = emptyList()
            toolSessionSnapshot = null
            toolSessionName = null
        }
    }

    internal fun getActiveVisualClipForCutoutChroma(): TimelineClip? {
        val explicitlySelected = getSelectedClip()?.takeIf { it.trackType == "main" || it.trackType == "overlay" }
        if (explicitlySelected != null) return explicitlySelected
        return when (selectedTrackType) {
            "overlay" -> getActiveOverlayClip() ?: overlayClips.firstOrNull()
            "main" -> getActiveMainClip() ?: mainClips.firstOrNull()
            else -> getActiveMainClip()
                ?: mainClips.firstOrNull()
                ?: getActiveOverlayClip()
                ?: overlayClips.firstOrNull()
        }
    }

    private fun updateActiveVisualClipForCutoutChroma(transform: (TimelineClip) -> TimelineClip) {
        val target = getActiveVisualClipForCutoutChroma() ?: return
        when (target.trackType.lowercase()) {
            "main" -> mainClips = mainClips.map { if (it.id == target.id) transform(it) else it }
            "overlay" -> overlayClips = overlayClips.map { if (it.id == target.id) transform(it) else it }
        }
    }

    fun getChromaSignatureForClip(clip: TimelineClip, isSelected: Boolean): String {
        val keyColor = if (isSelected) chromaCustomColor.toArgb() else clip.chromaCustomColor.toArgb()
        val thresh = if (isSelected) chromaKeyThreshold else clip.chromaKeyThreshold
        val feather = if (isSelected) chromaKeyFeather else clip.chromaKeyFeather
        val spill = if (isSelected) chromaKeySpill else clip.chromaKeySpill
        return ChromaKeyFrameBaker.buildChromaSignature(
            clipId = clip.id,
            uriString = clip.uri?.toString().orEmpty(),
            sourceOffsetSecs = clip.sourceOffsetSecs,
            durationSecs = clip.durationSecs,
            speedMultiplier = clip.speedMultiplier,
            keyColorArgb = keyColor,
            thresholdPercent = thresh,
            featherPercent = feather,
            spillPercent = spill
        )
    }

    fun triggerChromaKeyVideoBake(targetClipId: String? = null) {
        val clip = if (targetClipId != null) {
            (overlayClips + mainClips).find { it.id == targetClipId }
        } else {
            getActiveVisualClipForCutoutChroma()
        } ?: return

        val isSelected = clip.id == getActiveVisualClipForCutoutChroma()?.id
        val enabled = if (isSelected) activeLayerChromaEnabled() else clip.chromaKeyEnabled
        if (!enabled) return

        // Photo clips render single-frame instantly without launching multi-frame progress UI
        if (!clip.mediaType.equals("Video", ignoreCase = true)) {
            if (isChromaBaking && activeChromaBakeClipId == clip.id) {
                cancelChromaKeyBake(deleteCachedFrames = false)
            }
            chromaBakeVersion++
            return
        }

        val uri = clip.uri ?: return
        val ctx = context ?: return
        val scope = coroutineScope ?: return

        val signature = getChromaSignatureForClip(clip, isSelected)
        if (completedChromaSignatures[clip.id] == signature &&
            ChromaKeyFrameBaker.hasBakedManifest(ctx, clip.id, signature)
        ) {
            chromaBakeVersion++
            return
        }
        if (isChromaBaking &&
            activeChromaBakeClipId == clip.id &&
            activeChromaBakeSignature == signature &&
            chromaBakeJob?.isActive == true
        ) {
            return
        }

        activeChromaSessionId++
        chromaBakeJob?.cancel()
        val sessionId = activeChromaSessionId

        val clipId = clip.id
        val sourceOffset = clip.sourceOffsetSecs.coerceAtLeast(0f)
        val duration = clip.durationSecs.coerceAtLeast(0.1f)
        val speed = clip.speedMultiplier.coerceIn(0.1f, 8f)
        val keyColorArgb = if (isSelected) chromaCustomColor.toArgb() else clip.chromaCustomColor.toArgb()
        val thresh = if (isSelected) chromaKeyThreshold else clip.chromaKeyThreshold
        val feather = if (isSelected) chromaKeyFeather else clip.chromaKeyFeather
        val spill = if (isSelected) chromaKeySpill else clip.chromaKeySpill

        val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(uri)
        val estTotal = ChromaKeyFrameBaker.estimateTotalFrames(duration, speed, cachedFps)

        isChromaBaking = true
        isChromaProcessing = true
        chromaProcessingProgress = 0f
        chromaProcessedFrames = 0
        chromaTotalFrames = estTotal
        chromaProgressPercent = 0f
        activeChromaBakeClipId = clipId
        activeChromaBakeSignature = signature
        chromaBakeErrorMessage = null

        chromaBakeJob = scope.launch {
            try {
                val videoProps = withContext(Dispatchers.IO) {
                    ChromaKeyFrameBaker.resolveVideoProperties(ctx, uri, duration)
                }
                if (sessionId != activeChromaSessionId ||
                    (mainClips + overlayClips).none { it.id == clipId }
                ) {
                    return@launch
                }

                val exactTotal = ChromaKeyFrameBaker.estimateTotalFrames(duration, speed, videoProps.fps)
                chromaTotalFrames = exactTotal

                val result = ChromaKeyFrameBaker.bakeVideoChromaFrames(
                    context = ctx,
                    clipId = clipId,
                    uri = uri,
                    sourceOffsetSecs = sourceOffset,
                    clipDurationSecs = duration,
                    speedMultiplier = speed,
                    keyColorArgb = keyColorArgb,
                    thresholdPercent = thresh,
                    featherPercent = feather,
                    spillPercent = spill,
                    signature = signature,
                    videoProps = videoProps,
                    isSessionValid = {
                        sessionId == activeChromaSessionId &&
                            (mainClips + overlayClips).any { it.id == clipId }
                    },
                    onProgress = { processed, total, pct ->
                        if (sessionId == activeChromaSessionId) {
                            chromaProcessedFrames = processed
                            chromaTotalFrames = total
                            chromaProgressPercent = pct
                            chromaProcessingProgress = pct
                        }
                    }
                )

                if (sessionId != activeChromaSessionId ||
                    (mainClips + overlayClips).none { it.id == clipId }
                ) {
                    return@launch
                }

                if (result.success) {
                    completedChromaSignatures = completedChromaSignatures + (clipId to signature)
                    chromaProcessedFrames = result.totalFrames
                    chromaTotalFrames = result.totalFrames
                    chromaProgressPercent = 100f
                    isChromaBaking = false
                    isChromaProcessing = false
                    chromaProcessingProgress = 0f
                    isChromaMinimizedInBackground = false
                    activeChromaBakeClipId = null
                    activeChromaBakeSignature = null
                    chromaBakeErrorMessage = null
                    chromaBakeVersion++
                    notify("Chroma Key ready (${result.bakedFrames}/${result.totalFrames} frames)")
                } else {
                    isChromaBaking = false
                    isChromaProcessing = false
                    chromaProcessingProgress = 0f
                    isChromaMinimizedInBackground = false
                    activeChromaBakeClipId = null
                    activeChromaBakeSignature = null
                    if (result.errorMessage != "Cancelled") {
                        chromaBakeErrorMessage = result.errorMessage
                        notify(result.errorMessage ?: "Chroma bake failed")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (sessionId == activeChromaSessionId) {
                    isChromaBaking = false
                    isChromaProcessing = false
                    chromaProcessingProgress = 0f
                    isChromaMinimizedInBackground = false
                    activeChromaBakeClipId = null
                    activeChromaBakeSignature = null
                    chromaBakeErrorMessage = t.message ?: "Chroma bake failed"
                    notify(chromaBakeErrorMessage ?: "Chroma bake failed")
                }
            }
        }
    }

    fun onChromaSliderReleased() {
        if (activeLayerChromaEnabled()) {
            triggerChromaKeyVideoBake()
        }
    }

    fun minimizeChromaKeyInBackground() {
        isChromaMinimizedInBackground = true
        if (toolSessionName in listOf("Chroma", "Chroma Key", "Green Screen")) {
            toolSessionSnapshot = null
            toolSessionName = null
        }
        activeToolSetting = null
        isChromaAimActive = false
        isChromaAimDragging = false
        notify("Chroma Key baking in background...")
    }

    fun cancelChromaKeyBake(deleteCachedFrames: Boolean = true, showNotification: Boolean = false) {
        val clipId = activeChromaBakeClipId
        val sig = activeChromaBakeSignature
        activeChromaSessionId++
        chromaBakeJob?.cancel()
        chromaBakeJob = null
        isChromaBaking = false
        isChromaMinimizedInBackground = false
        isChromaProcessing = false
        chromaProcessingProgress = 0f
        chromaProcessedFrames = 0
        chromaTotalFrames = 0
        chromaProgressPercent = 0f
        activeChromaBakeClipId = null
        activeChromaBakeSignature = null
        chromaBakeErrorMessage = null
        if (deleteCachedFrames && clipId != null && sig != null) {
            ChromaKeyFrameBaker.clearCacheForSignature(context, clipId, sig)
            if (completedChromaSignatures[clipId] == sig) {
                completedChromaSignatures = completedChromaSignatures - clipId
            }
        }
        if (showNotification) {
            notify("Chroma Key baking cancelled")
        }
    }

    fun activeLayerChromaEnabled(): Boolean {
        val fallback = chromaKeyEnabled
        return getActiveVisualClipForCutoutChroma()?.chromaKeyEnabled ?: fallback
    }
    fun activeLayerChromaColor(): String {
        val fallback = chromaKeyColor
        return getActiveVisualClipForCutoutChroma()?.chromaKeyColor ?: fallback
    }
    fun activeLayerChromaCustomColor(): androidx.compose.ui.graphics.Color {
        val fallback = chromaCustomColor
        return getActiveVisualClipForCutoutChroma()?.chromaCustomColor ?: fallback
    }
    fun activeLayerChromaThreshold(): Float {
        val fallback = chromaKeyThreshold
        return getActiveVisualClipForCutoutChroma()?.chromaKeyThreshold ?: fallback
    }
    fun activeLayerChromaFeather(): Float {
        val fallback = chromaKeyFeather
        return getActiveVisualClipForCutoutChroma()?.chromaKeyFeather ?: fallback
    }
    fun activeLayerChromaSpill(): Float {
        val fallback = chromaKeySpill
        return getActiveVisualClipForCutoutChroma()?.chromaKeySpill ?: fallback
    }
    fun activeLayerAiCutoutEnabled(): Boolean {
        val fallback = aiCutoutEnabled
        return getActiveVisualClipForCutoutChroma()?.aiCutoutEnabled ?: fallback
    }
    fun activeLayerAiCutoutFeather(): Float {
        if (activeToolSetting == "Cutout") return aiCutoutFeather
        val fallback = aiCutoutFeather
        return getActiveVisualClipForCutoutChroma()?.aiCutoutFeather ?: fallback
    }
    fun activeLayerAiCutoutObjectAdjust(): Float {
        if (activeToolSetting == "Cutout") return aiCutoutObjectAdjust
        val fallback = aiCutoutObjectAdjust
        return getActiveVisualClipForCutoutChroma()?.aiCutoutObjectAdjust ?: fallback
    }
    fun activeLayerAiCutoutTargetMode(): String = aiCutoutTargetMode
    fun activeLayerAiCutoutActionMode(): String = aiCutoutActionMode
    fun activeLayerAiCutoutAnchorX(): Float = aiCutoutAnchorX
    fun activeLayerAiCutoutAnchorY(): Float = aiCutoutAnchorY

    fun setActiveLayerChromaEnabled(v: Boolean) {
        chromaKeyEnabled = v
        val targetId = getActiveVisualClipForCutoutChroma()?.id
        updateActiveVisualClipForCutoutChroma { it.copy(chromaKeyEnabled = v) }
        if (!v && isChromaBaking && activeChromaBakeClipId == targetId) {
            cancelChromaKeyBake(deleteCachedFrames = false)
        }
    }

    fun setActiveLayerChromaColor(v: String) {
        chromaKeyColor = v
        updateActiveVisualClipForCutoutChroma { it.copy(chromaKeyColor = v) }
    }

    fun setActiveLayerChromaCustomColor(c: androidx.compose.ui.graphics.Color) {
        chromaCustomColor = c
        updateActiveVisualClipForCutoutChroma { it.copy(chromaCustomColor = c) }
    }

    fun setActiveLayerChromaThreshold(v: Float) {
        val clamped = v.coerceIn(5f, 100f)
        chromaKeyThreshold = clamped
        updateActiveVisualClipForCutoutChroma { it.copy(chromaKeyThreshold = clamped) }
    }

    fun setActiveLayerChromaFeather(v: Float) {
        val clamped = v.coerceIn(0f, 50f)
        chromaKeyFeather = clamped
        updateActiveVisualClipForCutoutChroma { it.copy(chromaKeyFeather = clamped) }
    }

    fun setActiveLayerChromaSpill(v: Float) {
        val clamped = v.coerceIn(0f, 100f)
        chromaKeySpill = clamped
        updateActiveVisualClipForCutoutChroma { it.copy(chromaKeySpill = clamped) }
    }

    fun setActiveLayerAiCutoutEnabled(v: Boolean) {
        aiCutoutEnabled = v
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutEnabled = v) }
    }

    fun setActiveLayerAiCutoutFeather(v: Float) {
        val clamped = v.coerceIn(0f, 30f)
        aiCutoutFeather = clamped
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutFeather = clamped) }
        scheduleLiveCutoutPreviewRefresh()
    }

    fun setActiveLayerAiCutoutObjectAdjust(v: Float) {
        val clamped = v.coerceIn(0f, 100f)
        aiCutoutObjectAdjust = clamped
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutObjectAdjust = clamped) }
        scheduleLiveCutoutPreviewRefresh()
    }

    private fun scheduleLiveCutoutPreviewRefresh() {
        if (isCutoutBaking) return
        val scope = coroutineScope ?: return
        cutoutPreviewDebounceJob?.cancel()
        cutoutPreviewDebounceJob = scope.launch {
            delay(45L)
            if (!isCutoutBaking) {
                detectCutoutPreviewMask()
            }
        }
    }

    fun selectCutoutTargetMode(mode: String) {
        val normalized = com.example.utils.MediaPipeCutoutEngine.normalizeTargetMode(mode)
        aiCutoutTargetMode = normalized
        if (normalized == com.example.utils.MediaPipeCutoutEngine.TARGET_OBJECT) {
            aiCutoutAnchorX = 0.5f
            aiCutoutAnchorY = 0.5f
        }
        val recommendedEngine = com.example.utils.MediaPipeCutoutEngine.ENGINE_SAM3_1
        aiCutoutEngine = recommendedEngine
        updateActiveVisualClipForCutoutChroma {
            it.copy(
                aiCutoutTargetMode = normalized,
                aiCutoutEngine = recommendedEngine,
                aiCutoutAnchorX = aiCutoutAnchorX,
                aiCutoutAnchorY = aiCutoutAnchorY
            )
        }
        detectCutoutPreviewMask()
    }

    fun selectCutoutActionMode(actionMode: String) {
        val normalized = com.example.utils.MediaPipeCutoutEngine.normalizeActionMode(actionMode)
        if (aiCutoutActionMode == normalized) return
        aiCutoutActionMode = normalized
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutActionMode = normalized) }
        val clip = getActiveVisualClipForCutoutChroma() ?: return
        val uri = clip.uri ?: return
        val ctx = context ?: return
        val scope = coroutineScope ?: return
        if (!clip.mediaType.equals("Video", ignoreCase = true) && cutoutPreviewMaskBitmap != null) {
            schedulePhotoCutoutPrewarm(ctx, scope, clip, uri)
        }
    }

    fun selectCutoutEngine(engine: String) {
        val normalized = com.example.utils.MediaPipeCutoutEngine.normalizeEngine(engine)
        if (aiCutoutEngine == normalized) return
        aiCutoutEngine = normalized
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutEngine = normalized) }
        detectCutoutPreviewMask(force = true)
    }

    fun updateCutoutAnchorAndDetect(normX: Float, normY: Float) {
        aiCutoutAnchorX = normX.coerceIn(0.01f, 0.99f)
        aiCutoutAnchorY = normY.coerceIn(0.01f, 0.99f)
        updateActiveVisualClipForCutoutChroma {
            it.copy(aiCutoutAnchorX = aiCutoutAnchorX, aiCutoutAnchorY = aiCutoutAnchorY)
        }
        detectCutoutPreviewMask()
    }

    fun addCustomCutoutPoint(
        normX: Float,
        normY: Float,
        isPositive: Boolean,
        preferredObjectId: Int? = null,
        frameTimeSecs: Float? = if (getActiveVisualClipForCutoutChroma()?.mediaType.equals("Video", ignoreCase = true)) currentTimeSecs else null
    ) {
        val nx = normX.coerceIn(0.01f, 0.99f)
        val ny = normY.coerceIn(0.01f, 0.99f)
        val existing = aiCutoutCustomPoints
        val resolvedObjectId = if (preferredObjectId != null) {
            preferredObjectId.coerceAtLeast(1)
        } else if (isPositive) {
            (existing.maxOfOrNull { it.objectId } ?: 0) + 1
        } else {
            val nearestAny = existing
                .minByOrNull { kotlin.math.hypot((it.normX - nx).toDouble(), (it.normY - ny).toDouble()) }
            nearestAny?.objectId ?: 1
        }
        val newPoint = CutoutPromptPoint(
            id = "pt_${System.currentTimeMillis()}_${existing.size}",
            objectId = resolvedObjectId,
            normX = nx,
            normY = ny,
            isPositive = isPositive,
            frameTimeSecs = frameTimeSecs
        )
        val updated = existing + newPoint
        aiCutoutCustomPoints = updated
        if (isPositive) {
            aiCutoutAnchorX = nx
            aiCutoutAnchorY = ny
        }
        updateActiveVisualClipForCutoutChroma {
            it.copy(
                aiCutoutAnchorX = aiCutoutAnchorX,
                aiCutoutAnchorY = aiCutoutAnchorY,
                aiCutoutCustomPoints = updated
            )
        }
        detectCutoutPreviewMask()
    }

    fun removeCustomCutoutPoint(pointId: String) {
        val updated = aiCutoutCustomPoints.filterNot { it.id == pointId }
        if (updated.size == aiCutoutCustomPoints.size) return
        aiCutoutCustomPoints = updated
        updated.lastOrNull { it.isPositive }?.let { lastPos ->
            aiCutoutAnchorX = lastPos.normX
            aiCutoutAnchorY = lastPos.normY
        }
        updateActiveVisualClipForCutoutChroma {
            it.copy(
                aiCutoutAnchorX = aiCutoutAnchorX,
                aiCutoutAnchorY = aiCutoutAnchorY,
                aiCutoutCustomPoints = updated
            )
        }
        detectCutoutPreviewMask()
    }

    fun moveCustomCutoutPoint(
        pointId: String?,
        normX: Float,
        normY: Float,
        detect: Boolean = true
    ) {
        val nx = normX.coerceIn(0.01f, 0.99f)
        val ny = normY.coerceIn(0.01f, 0.99f)
        val currentPoints = aiCutoutCustomPoints
        val targetIndex = if (currentPoints.isEmpty()) {
            -1
        } else if (pointId != null) {
            currentPoints.indexOfFirst { it.id == pointId }.let { idx ->
                if (idx >= 0) idx else currentPoints.indexOfLast { it.isPositive }
                    .let { posIdx -> if (posIdx >= 0) posIdx else currentPoints.lastIndex }
            }
        } else {
            currentPoints.indexOfLast { it.isPositive }
                .let { posIdx -> if (posIdx >= 0) posIdx else currentPoints.lastIndex }
        }
        val movedPt = if (targetIndex >= 0) {
            currentPoints[targetIndex].copy(normX = nx, normY = ny)
        } else null
        val updated = if (targetIndex >= 0 && movedPt != null) {
            currentPoints.mapIndexed { idx, pt -> if (idx == targetIndex) movedPt else pt }
        } else currentPoints

        if (movedPt == null || movedPt.isPositive) {
            aiCutoutAnchorX = nx
            aiCutoutAnchorY = ny
        }
        aiCutoutCustomPoints = updated
        updateActiveVisualClipForCutoutChroma {
            it.copy(
                aiCutoutAnchorX = aiCutoutAnchorX,
                aiCutoutAnchorY = aiCutoutAnchorY,
                aiCutoutCustomPoints = updated
            )
        }
        if (detect) {
            detectCutoutPreviewMask()
        }
    }

    fun clearCustomCutoutPoints() {
        if (aiCutoutCustomPoints.isEmpty()) return
        aiCutoutCustomPoints = emptyList()
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutCustomPoints = emptyList()) }
        detectCutoutPreviewMask()
    }

    private suspend fun ensureSam2ModelsReady(
        ctx: android.content.Context,
        targetMode: String = aiCutoutTargetMode,
        engine: String? = aiCutoutEngine
    ): Boolean {
        val alreadyVerified = withContext(Dispatchers.IO) {
            com.example.utils.MediaPipeCutoutEngine.areModelsReadyForMode(ctx, targetMode, engine)
        }
        if (alreadyVerified) {
            isSam2ModelInstalling = false
            sam2InstallProgress = 1f
            sam2InstallStatusText = null
            return true
        }
        val brainLabel = if (com.example.utils.MediaPipeCutoutEngine.shouldUseMediaPipeEngine(targetMode, engine)) {
            "MediaPipe"
        } else {
            "SAM 3.1"
        }
        isSam2ModelInstalling = true
        sam2InstallStatusText = "Checking offline $brainLabel models..."
        val result = com.example.utils.Sam2ModelManager.ensureModelsInstalledForEngine(ctx, targetMode, engine) { state ->
            when (state) {
                is com.example.utils.Sam2ModelManager.InstallState.Checking -> {
                    isSam2ModelInstalling = true
                    sam2InstallStatusText = "Verifying $brainLabel AI models..."
                }
                is com.example.utils.Sam2ModelManager.InstallState.Extracting -> {
                    isSam2ModelInstalling = true
                    sam2InstallProgress = (state.overallPercent / 100f).coerceIn(0f, 1f)
                    sam2InstallStatusText = "Preparing offline ${state.artifactId} (${state.componentIndex}/${state.totalComponents}) ${state.overallPercent.toInt()}%"
                }
                is com.example.utils.Sam2ModelManager.InstallState.Downloading -> {
                    isSam2ModelInstalling = true
                    sam2InstallProgress = (state.overallPercent / 100f).coerceIn(0f, 1f)
                    sam2InstallStatusText = "Downloading ${state.artifactId} (${state.componentIndex}/${state.totalComponents}) ${state.overallPercent.toInt()}%"
                }
                is com.example.utils.Sam2ModelManager.InstallState.Verifying -> {
                    isSam2ModelInstalling = true
                    sam2InstallStatusText = "Verifying ${state.artifactId} SHA-256..."
                }
                is com.example.utils.Sam2ModelManager.InstallState.Ready -> {
                    isSam2ModelInstalling = false
                    sam2InstallProgress = 1f
                    sam2InstallStatusText = null
                }
                is com.example.utils.Sam2ModelManager.InstallState.Failed -> {
                    isSam2ModelInstalling = false
                    sam2InstallStatusText = state.message
                }
                else -> {}
            }
        }
        return if (result is com.example.utils.Sam2ModelManager.InstallState.Ready) {
            cutoutBakeErrorMessage = null
            true
        } else {
            val msg = (result as? com.example.utils.Sam2ModelManager.InstallState.Failed)?.message
                ?: "$brainLabel models are not verified on device"
            cutoutBakeErrorMessage = msg
            notify(msg)
            false
        }
    }

    fun getCutoutSignatureForClip(clip: TimelineClip, isSelected: Boolean): String {
        val targetMode = if (isSelected) aiCutoutTargetMode else clip.aiCutoutTargetMode
        val actionMode = if (isSelected) aiCutoutActionMode else clip.aiCutoutActionMode
        val engine = if (isSelected) aiCutoutEngine else clip.aiCutoutEngine
        val anchorX = if (isSelected) aiCutoutAnchorX else clip.aiCutoutAnchorX
        val anchorY = if (isSelected) aiCutoutAnchorY else clip.aiCutoutAnchorY
        val feather = if (isSelected) aiCutoutFeather else clip.aiCutoutFeather
        val objectAdjust = if (isSelected) aiCutoutObjectAdjust else clip.aiCutoutObjectAdjust
        val customPoints = if (isSelected) aiCutoutCustomPoints else clip.aiCutoutCustomPoints
        return com.example.utils.CutoutFrameBaker.buildCutoutSignature(
            clipId = clip.id,
            uriString = clip.uri?.toString().orEmpty(),
            sourceOffsetSecs = clip.sourceOffsetSecs,
            durationSecs = clip.durationSecs,
            speedMultiplier = clip.speedMultiplier,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = anchorX,
            anchorY = anchorY,
            feather = feather,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            engine = engine
        )
    }

    private fun buildCutoutPreviewRequestKey(
        clip: TimelineClip,
        uri: android.net.Uri,
        targetMode: String,
        ax: Float,
        ay: Float,
        feather: Float,
        objectAdjust: Float,
        timestamp: Float,
        customPoints: List<CutoutPromptPoint>,
        engine: String = aiCutoutEngine
    ): String {
        val isImg = clip.mediaType.equals("Photo", ignoreCase = true) || clip.mediaType.equals("Image", ignoreCase = true)
        val frameBucket = if (isImg) -1L else (timestamp.coerceAtLeast(0f) * 15f).toLong()
        val normEngine = com.example.utils.MediaPipeCutoutEngine.normalizeEngine(engine)
        val customSig = if (customPoints.isEmpty()) "" else customPoints.joinToString(";") {
            "${it.objectId}:${(it.normX * 1000f).toInt()}:${(it.normY * 1000f).toInt()}:${it.isPositive}:${it.frameTimeSecs?.let { t -> (t * 100f).toInt() } ?: -1}"
        }
        return "${clip.id}|$uri|$frameBucket|$normEngine|$targetMode|${(ax * 1000f).toInt()}|${(ay * 1000f).toInt()}|${feather.toInt()}|${objectAdjust.toInt()}|$customSig"
    }

    fun detectCutoutPreviewMask(force: Boolean = false) {
        if (isCutoutBaking) return
        val clip = getActiveVisualClipForCutoutChroma() ?: return
        val uri = clip.uri ?: return
        val ctx = context ?: return
        val scope = coroutineScope ?: return

        val targetMode = com.example.utils.MediaPipeCutoutEngine.normalizeTargetMode(aiCutoutTargetMode)
        val engine = com.example.utils.MediaPipeCutoutEngine.normalizeEngine(aiCutoutEngine)
        val customPoints = aiCutoutCustomPoints.toList()
        if (targetMode == com.example.utils.MediaPipeCutoutEngine.TARGET_CUSTOM &&
            customPoints.none { it.isPositive }
        ) {
            cutoutDetectJob?.cancel()
            cutoutDetectJob = null
            lastRequestedCutoutPreviewKey = null
            lastCompletedCutoutPreviewKey = null
            cutoutPreviewMaskBitmap = null
            cutoutPreviewClipId = clip.id
            cutoutBakeErrorMessage = null
            isCutoutPreviewDetecting = false
            return
        }

        val ax = aiCutoutAnchorX
        val ay = aiCutoutAnchorY
        val feather = aiCutoutFeather
        val objectAdjust = aiCutoutObjectAdjust
        val timestamp = currentTimeSecs
        val mediaType = clip.mediaType
        val requestKey = buildCutoutPreviewRequestKey(
            clip = clip,
            uri = uri,
            targetMode = targetMode,
            ax = ax,
            ay = ay,
            feather = feather,
            objectAdjust = objectAdjust,
            timestamp = timestamp,
            customPoints = customPoints,
            engine = engine
        )

        if (!force) {
            if (cutoutDetectJob?.isActive == true && lastRequestedCutoutPreviewKey == requestKey) {
                return
            }
            if (lastCompletedCutoutPreviewKey == requestKey &&
                cutoutPreviewClipId == clip.id &&
                cutoutPreviewMaskBitmap?.let { !it.isRecycled } == true
            ) {
                return
            }
        }

        lastRequestedCutoutPreviewKey = requestKey
        cutoutPrewarmJob?.cancel()
        cutoutPrewarmJob = null
        lastPrewarmedCutoutSignature = null
        val prevWorker = lastCutoutWorkerJob?.takeIf { !it.isCompleted }
        val seq = ++activeCutoutDetectSeq
        cutoutDetectJob?.cancel()
        isCutoutPreviewDetecting = true

        val newDetectJob = scope.launch {
            try {
                prevWorker?.cancelAndJoin()
                if (seq != activeCutoutDetectSeq) return@launch

                val modelsOk = ensureSam2ModelsReady(ctx, targetMode, engine)
                if (!modelsOk) {
                    if (seq == activeCutoutDetectSeq) {
                        lastRequestedCutoutPreviewKey = null
                        isCutoutPreviewDetecting = false
                    }
                    return@launch
                }
                val bmp = com.example.utils.CutoutSegmentationHelper.generateYellowHighlightPreview(
                    context = ctx,
                    uri = uri,
                    mediaType = mediaType,
                    timestampSecs = timestamp,
                    targetMode = targetMode,
                    anchorX = ax,
                    anchorY = ay,
                    featherRadius = feather,
                    objectAdjust = objectAdjust,
                    maxPreviewDim = if (mediaType.equals("Video", ignoreCase = true)) {
                        com.example.utils.CutoutSegmentationHelper.MAX_CUTOUT_PREVIEW_DIM
                    } else {
                        com.example.utils.CutoutSegmentationHelper.MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM
                    },
                    customPoints = customPoints,
                    cutoutEngine = engine
                )
                if (seq == activeCutoutDetectSeq) {
                    cutoutPreviewMaskBitmap = bmp
                    cutoutPreviewClipId = clip.id
                    lastCompletedCutoutPreviewKey = if (bmp != null) requestKey else null
                    cutoutBakeErrorMessage = null
                    isCutoutPreviewDetecting = false
                    if (bmp != null && !mediaType.equals("Video", ignoreCase = true)) {
                        schedulePhotoCutoutPrewarm(ctx, scope, clip, uri)
                    }
                }
            } catch (ce: CancellationException) {
                if (seq == activeCutoutDetectSeq) {
                    isCutoutPreviewDetecting = false
                }
                throw ce
            } catch (t: Throwable) {
                if (seq == activeCutoutDetectSeq) {
                    lastRequestedCutoutPreviewKey = null
                    lastCompletedCutoutPreviewKey = null
                    isCutoutPreviewDetecting = false
                    if (t is com.example.utils.Sam2ModelNotReadyException ||
                        t is com.example.utils.UnsupportedOnnxOperatorException
                    ) {
                        cutoutBakeErrorMessage = t.message
                    }
                }
            }
        }
        cutoutDetectJob = newDetectJob
        lastCutoutWorkerJob = newDetectJob
    }

    private fun schedulePhotoCutoutPrewarm(
        ctx: android.content.Context,
        scope: CoroutineScope,
        clip: TimelineClip,
        uri: android.net.Uri
    ) {
        val targetMode = com.example.utils.MediaPipeCutoutEngine.normalizeTargetMode(aiCutoutTargetMode)
        val actionMode = com.example.utils.MediaPipeCutoutEngine.normalizeActionMode(aiCutoutActionMode)
        val engine = com.example.utils.MediaPipeCutoutEngine.normalizeEngine(aiCutoutEngine)
        val ax = aiCutoutAnchorX.coerceIn(0.01f, 0.99f)
        val ay = aiCutoutAnchorY.coerceIn(0.01f, 0.99f)
        val feather = aiCutoutFeather.coerceIn(0f, 30f)
        val objectAdjust = aiCutoutObjectAdjust.coerceIn(0f, 100f)
        val customPoints = aiCutoutCustomPoints.toList()
        if (targetMode == com.example.utils.MediaPipeCutoutEngine.TARGET_CUSTOM &&
            customPoints.none { it.isPositive }
        ) {
            return
        }
        val prewarmSig = com.example.utils.CutoutFrameBaker.buildCutoutSignature(
            clipId = clip.id,
            uriString = uri.toString(),
            sourceOffsetSecs = clip.sourceOffsetSecs,
            durationSecs = clip.durationSecs,
            speedMultiplier = clip.speedMultiplier,
            targetMode = targetMode,
            actionMode = actionMode,
            anchorX = ax,
            anchorY = ay,
            feather = feather,
            objectAdjust = objectAdjust,
            customPoints = customPoints,
            engine = engine
        )
        if (lastPrewarmedCutoutSignature == prewarmSig &&
            (cutoutPrewarmJob?.isActive == true || com.example.utils.CutoutSegmentationHelper.getPrewarmedPhotoCutout(prewarmSig) != null)
        ) {
            return
        }
        cutoutPrewarmJob?.cancel()
        lastPrewarmedCutoutSignature = prewarmSig
        val enableChroma = chromaKeyEnabled
        val chromaColor = chromaCustomColor.toArgb()
        val chromaThresh = chromaKeyThreshold
        val chromaFeather = chromaKeyFeather
        val chromaSpill = chromaKeySpill
        val mediaType = clip.mediaType
        val clipId = clip.id

        cutoutPrewarmJob = scope.launch(Dispatchers.Default) {
            runCatching {
                com.example.utils.CutoutSegmentationHelper.prewarmPhotoCutout(
                    context = ctx,
                    clipId = clipId,
                    uri = uri,
                    mediaType = mediaType,
                    targetMode = targetMode,
                    actionMode = actionMode,
                    anchorX = ax,
                    anchorY = ay,
                    feather = feather,
                    objectAdjust = objectAdjust,
                    customPoints = customPoints,
                    signature = prewarmSig,
                    enableChroma = enableChroma,
                    chromaKeyColorInt = chromaColor,
                    chromaThreshold = chromaThresh,
                    chromaFeather = chromaFeather,
                    chromaSpill = chromaSpill,
                    cutoutEngine = engine
                )
            }
        }
    }

    private fun restoreClipCutoutEnabledFlag(clipId: String, prevEnabled: Boolean) {
        mainClips = mainClips.map { if (it.id == clipId) it.copy(aiCutoutEnabled = prevEnabled) else it }
        overlayClips = overlayClips.map { if (it.id == clipId) it.copy(aiCutoutEnabled = prevEnabled) else it }
        if (getActiveVisualClipForCutoutChroma()?.id == clipId) {
            aiCutoutEnabled = prevEnabled
        }
    }

    private fun cancelCutoutWorkForMediaChange(reason: String) {
        Log.d("CutoutLifecycle", "cancelCutoutWorkForMediaChange reason=$reason")
        activeCutoutSessionId++
        activeCutoutDetectSeq++
        cutoutPreviewDebounceJob?.cancel()
        cutoutPreviewDebounceJob = null
        cutoutDetectJob?.cancel()
        cutoutDetectJob = null
        cutoutPrewarmJob?.cancel()
        cutoutPrewarmJob = null
        lastPrewarmedCutoutSignature = null
        cutoutBakeJob?.cancel()
        cutoutBakeJob = null
        if (lastCutoutWorkerJob?.isCompleted == true) {
            lastCutoutWorkerJob = null
        }
        cutoutPreviewMaskBitmap = null
        cutoutPreviewClipId = null
        lastRequestedCutoutPreviewKey = null
        lastCompletedCutoutPreviewKey = null
        isCutoutPreviewDetecting = false
        isCutoutAimDragging = false
        isCutoutBaking = false
        isCutoutMinimizedInBackground = false
        cutoutProcessedFrames = 0
        cutoutTotalFrames = 0
        cutoutProgressPercent = 0f
        activeCutoutBakeClipId = null
        activeCutoutBakeSignature = null
        cutoutBakeErrorMessage = null
        try {
            com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession(coroutineScope)
        } catch (_: Throwable) {}
    }

    fun applyCutoutAndBake() {
        val clip = getActiveVisualClipForCutoutChroma() ?: run {
            Log.w("CutoutExecution", "button_click aborted: no active visual clip")
            notify("Select a video or photo layer first")
            return
        }
        val uri = clip.uri ?: run {
            Log.w("CutoutExecution", "button_click aborted: clip=${clip.id} has null uri")
            notify("No media loaded on selected layer")
            return
        }

        val normTarget = com.example.utils.MediaPipeCutoutEngine.normalizeTargetMode(aiCutoutTargetMode)
        val normAction = com.example.utils.MediaPipeCutoutEngine.normalizeActionMode(aiCutoutActionMode)
        val normEngine = com.example.utils.MediaPipeCutoutEngine.normalizeEngine(aiCutoutEngine)
        val ax = aiCutoutAnchorX.coerceIn(0.01f, 0.99f)
        val ay = aiCutoutAnchorY.coerceIn(0.01f, 0.99f)
        val feather = aiCutoutFeather.coerceIn(0f, 30f)
        val objectAdjust = aiCutoutObjectAdjust.coerceIn(0f, 100f)
        val customPoints = aiCutoutCustomPoints.toList()
        Log.d(
            "CutoutExecution",
            "button_click clip=${clip.id} track=${clip.trackType} type=${clip.mediaType} target=$normTarget action=$normAction engine=$normEngine customPts=${customPoints.size}"
        )
        if (normTarget == com.example.utils.MediaPipeCutoutEngine.TARGET_CUSTOM &&
            customPoints.none { it.isPositive }
        ) {
            Log.w("CutoutExecution", "validation_failed clip=${clip.id}: no positive point in Custom mode")
            notify("Tap an object in preview to select first")
            return
        }

        val prevCutoutEnabled = clip.aiCutoutEnabled
        val hadToolSessionSnapshot = toolSessionSnapshot != null && toolSessionName.equals("Cutout", ignoreCase = true)
        if (!hadToolSessionSnapshot) {
            saveHistorySnapshot("AI Cutout (${clip.name})")
        }

        aiCutoutTargetMode = normTarget
        aiCutoutActionMode = normAction
        aiCutoutEngine = normEngine
        aiCutoutAnchorX = ax
        aiCutoutAnchorY = ay
        aiCutoutFeather = feather
        aiCutoutObjectAdjust = objectAdjust

        val isVideoClip = clip.mediaType.equals("Video", ignoreCase = true)
        // Enable live compositing immediately for video bake; for photo, enable once verified RGBA cutout is saved
        val updatedClip = clip.copy(
            aiCutoutEnabled = if (isVideoClip) true else prevCutoutEnabled,
            aiCutoutFeather = feather,
            aiCutoutObjectAdjust = objectAdjust,
            aiCutoutTargetMode = normTarget,
            aiCutoutActionMode = normAction,
            aiCutoutEngine = normEngine,
            aiCutoutAnchorX = ax,
            aiCutoutAnchorY = ay,
            aiCutoutCustomPoints = customPoints
        )
        if (isVideoClip) {
            isPlaying = false
            aiCutoutEnabled = true
        }
        when (clip.trackType.lowercase()) {
            "main" -> mainClips = mainClips.map { if (it.id == clip.id) updatedClip else it }
            "overlay" -> overlayClips = overlayClips.map { if (it.id == clip.id) updatedClip else it }
        }

        // Dismiss the yellow preview overlay once Cutout execution starts
        cutoutPreviewDebounceJob?.cancel()
        cutoutPreviewDebounceJob = null
        activeCutoutDetectSeq++
        cutoutDetectJob?.cancel()
        cutoutDetectJob = null
        cutoutPreviewMaskBitmap = null
        cutoutPreviewClipId = null
        lastRequestedCutoutPreviewKey = null
        lastCompletedCutoutPreviewKey = null
        isCutoutPreviewDetecting = false
        isCutoutAimDragging = false

        if (!isVideoClip) {
            triggerCutoutPhotoBake(updatedClip, prevCutoutEnabled)
            return
        }

        triggerCutoutVideoBake(updatedClip.id, rollbackEnabledOnFail = prevCutoutEnabled)
    }

    private fun triggerCutoutPhotoBake(clip: TimelineClip, prevCutoutEnabled: Boolean) {
        val uri = clip.uri ?: return
        val ctx = context ?: run {
            restoreClipCutoutEnabledFlag(clip.id, prevCutoutEnabled)
            return
        }
        val scope = coroutineScope ?: run {
            restoreClipCutoutEnabledFlag(clip.id, prevCutoutEnabled)
            return
        }
        val signature = getCutoutSignatureForClip(clip, isSelected = true)
        val prewarmed = com.example.utils.CutoutSegmentationHelper.getPrewarmedPhotoCutout(signature)
        if ((completedCutoutSignatures[clip.id] == signature &&
                com.example.utils.CutoutFrameBaker.hasBakedManifest(ctx, clip.id, signature)) ||
            (prewarmed != null && prewarmed.bitmap != null)
        ) {
            if (prewarmed?.bitmap != null) {
                com.example.utils.CutoutFrameBaker.enqueueAsyncPhotoCutoutSave(ctx, clip.id, signature, prewarmed.bitmap)
            }
            completedCutoutSignatures = completedCutoutSignatures + (clip.id to signature)
            aiCutoutEnabled = true
            mainClips = mainClips.map { if (it.id == clip.id) it.copy(aiCutoutEnabled = true) else it }
            overlayClips = overlayClips.map { if (it.id == clip.id) it.copy(aiCutoutEnabled = true) else it }
            cutoutBakeErrorMessage = null
            cutoutBakeVersion++
            if (toolSessionName.equals("Cutout", ignoreCase = true)) {
                commitToolSession("AI Cutout (${clip.name})")
            }
            if (activeToolSetting == "Cutout") {
                activeToolSetting = null
            }
            Log.d("CutoutExecution", "photo_instant_ram_hit clip=${clip.id} sig=$signature prewarmed=${prewarmed != null}")
            notify("✓ Cutout applied to photo")
            return
        }

        val matchingPrewarmActive = lastPrewarmedCutoutSignature == signature && cutoutPrewarmJob?.isActive == true
        if (!matchingPrewarmActive) {
            cutoutPrewarmJob?.cancel()
            cutoutPrewarmJob = null
        }
        val prevWorker = lastCutoutWorkerJob?.takeIf { !it.isCompleted }
        activeCutoutSessionId++
        cutoutBakeJob?.cancel()
        val sessionId = activeCutoutSessionId
        val clipId = clip.id
        val targetMode = aiCutoutTargetMode
        val actionMode = aiCutoutActionMode
        val engine = aiCutoutEngine
        val anchorX = aiCutoutAnchorX
        val anchorY = aiCutoutAnchorY
        val feather = aiCutoutFeather
        val objectAdjust = aiCutoutObjectAdjust
        val customPoints = aiCutoutCustomPoints.toList()
        val enableChroma = chromaKeyEnabled
        val chromaColorArgb = chromaCustomColor.toArgb()
        val chromaThreshold = chromaKeyThreshold
        val chromaFeather = chromaKeyFeather
        val chromaSpill = chromaKeySpill

        isCutoutBaking = true
        cutoutProcessedFrames = 0
        cutoutTotalFrames = 1
        cutoutProgressPercent = 0f
        activeCutoutBakeClipId = clipId
        activeCutoutBakeSignature = signature
        cutoutBakeErrorMessage = null

        val newPhotoBakeJob = scope.launch {
            try {
                prevWorker?.cancelAndJoin()
                if (sessionId != activeCutoutSessionId || (mainClips + overlayClips).none { it.id == clipId }) {
                    return@launch
                }
                val modelsOk = ensureSam2ModelsReady(ctx, targetMode, engine)
                if (!modelsOk) {
                    if (sessionId == activeCutoutSessionId) {
                        isCutoutBaking = false
                        activeCutoutBakeClipId = null
                        activeCutoutBakeSignature = null
                        restoreClipCutoutEnabledFlag(clipId, prevCutoutEnabled)
                    }
                    return@launch
                }

                val res = com.example.utils.CutoutSegmentationHelper.executeInstantPhotoCutout(
                    context = ctx,
                    clipId = clipId,
                    uri = uri,
                    mediaType = clip.mediaType,
                    targetMode = targetMode,
                    actionMode = actionMode,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    feather = feather,
                    objectAdjust = objectAdjust,
                    customPoints = customPoints,
                    signature = signature,
                    enableChroma = enableChroma,
                    chromaKeyColorInt = chromaColorArgb,
                    chromaThreshold = chromaThreshold,
                    chromaFeather = chromaFeather,
                    chromaSpill = chromaSpill,
                    cutoutEngine = engine
                )

                if (sessionId != activeCutoutSessionId || (mainClips + overlayClips).none { it.id == clipId }) {
                    return@launch
                }

                if (res.success) {
                    completedCutoutSignatures = completedCutoutSignatures + (clipId to signature)
                    mainClips = mainClips.map { if (it.id == clipId) it.copy(aiCutoutEnabled = true) else it }
                    overlayClips = overlayClips.map { if (it.id == clipId) it.copy(aiCutoutEnabled = true) else it }
                    if (getActiveVisualClipForCutoutChroma()?.id == clipId) {
                        aiCutoutEnabled = true
                    }
                    cutoutProcessedFrames = 1
                    cutoutTotalFrames = 1
                    cutoutProgressPercent = 100f
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    cutoutBakeErrorMessage = null
                    cutoutBakeVersion++
                    if (toolSessionName.equals("Cutout", ignoreCase = true)) {
                        commitToolSession("AI Cutout (${clip.name})")
                    }
                    if (activeToolSetting == "Cutout") {
                        activeToolSetting = null
                    }
                    Log.d("CutoutExecution", "timeline_update_photo clip=$clipId aiCutoutEnabled=true out=${res.outputPath}")
                    notify("✓ Cutout applied to photo")
                } else {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    restoreClipCutoutEnabledFlag(clipId, prevCutoutEnabled)
                    val msg = res.errorMessage ?: "Photo cutout failed"
                    cutoutBakeErrorMessage = msg
                    Log.w("CutoutExecution", "photo_bake_failed clip=$clipId reason=$msg")
                    notify(msg)
                }
            } catch (ce: CancellationException) {
                if (sessionId == activeCutoutSessionId) {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    restoreClipCutoutEnabledFlag(clipId, prevCutoutEnabled)
                }
                throw ce
            } catch (t: Throwable) {
                if (sessionId == activeCutoutSessionId) {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    restoreClipCutoutEnabledFlag(clipId, prevCutoutEnabled)
                    cutoutBakeErrorMessage = t.message ?: "Photo cutout failed"
                    Log.e("CutoutExecution", "photo_bake_exception clip=$clipId", t)
                    notify(cutoutBakeErrorMessage ?: "Photo cutout failed")
                }
            }
        }
        cutoutBakeJob = newPhotoBakeJob
        lastCutoutWorkerJob = newPhotoBakeJob
    }

    fun triggerCutoutVideoBake(targetClipId: String? = null, rollbackEnabledOnFail: Boolean = false) {
        val clip = if (targetClipId != null) {
            (overlayClips + mainClips).find { it.id == targetClipId }
        } else {
            getActiveVisualClipForCutoutChroma()
        } ?: return

        val uri = clip.uri ?: return
        val ctx = context ?: return
        val scope = coroutineScope ?: return

        val isSelected = clip.id == getActiveVisualClipForCutoutChroma()?.id
        val signature = getCutoutSignatureForClip(clip, isSelected)
        if (completedCutoutSignatures[clip.id] == signature &&
            com.example.utils.CutoutFrameBaker.hasBakedManifest(ctx, clip.id, signature)
        ) {
            cutoutBakeVersion++
            commitToolSession("AI Cutout (${clip.name})")
            activeToolSetting = null
            Log.d("CutoutExecution", "video_cache_hit clip=${clip.id} sig=$signature")
            notify("✓ Cutout ready")
            return
        }
        if (isCutoutBaking &&
            activeCutoutBakeClipId == clip.id &&
            activeCutoutBakeSignature == signature &&
            cutoutBakeJob?.isActive == true
        ) {
            return
        }

        val prevWorker = lastCutoutWorkerJob?.takeIf { !it.isCompleted }
        activeCutoutSessionId++
        cutoutBakeJob?.cancel()
        val sessionId = activeCutoutSessionId

        val clipId = clip.id
        val sourceOffset = clip.sourceOffsetSecs.coerceAtLeast(0f)
        val duration = clip.durationSecs.coerceAtLeast(0.1f)
        val speed = clip.speedMultiplier.coerceIn(0.1f, 8f)
        val targetMode = if (isSelected) aiCutoutTargetMode else clip.aiCutoutTargetMode
        val actionMode = if (isSelected) aiCutoutActionMode else clip.aiCutoutActionMode
        val engine = if (isSelected) aiCutoutEngine else clip.aiCutoutEngine
        val anchorX = if (isSelected) aiCutoutAnchorX else clip.aiCutoutAnchorX
        val anchorY = if (isSelected) aiCutoutAnchorY else clip.aiCutoutAnchorY
        val feather = if (isSelected) aiCutoutFeather else clip.aiCutoutFeather
        val objectAdjust = if (isSelected) aiCutoutObjectAdjust else clip.aiCutoutObjectAdjust
        val customPoints = if (isSelected) aiCutoutCustomPoints else clip.aiCutoutCustomPoints

        val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(uri)
        val estTotal = ChromaKeyFrameBaker.estimateTotalFrames(duration, speed, cachedFps)

        isCutoutBaking = true
        cutoutProcessedFrames = 0
        cutoutTotalFrames = estTotal
        cutoutProgressPercent = 0f
        activeCutoutBakeClipId = clipId
        activeCutoutBakeSignature = signature
        cutoutBakeErrorMessage = null

        val newBakeJob = scope.launch {
            try {
                prevWorker?.cancelAndJoin()
                if (sessionId != activeCutoutSessionId || (mainClips + overlayClips).none { it.id == clipId }) {
                    return@launch
                }

                val modelsOk = ensureSam2ModelsReady(ctx, targetMode, engine)
                if (!modelsOk) {
                    if (sessionId == activeCutoutSessionId) {
                        isCutoutBaking = false
                        isCutoutMinimizedInBackground = false
                        activeCutoutBakeClipId = null
                        activeCutoutBakeSignature = null
                        if (!rollbackEnabledOnFail && completedCutoutSignatures[clipId] == null) {
                            restoreClipCutoutEnabledFlag(clipId, false)
                        }
                    }
                    return@launch
                }
                val videoProps = withContext(Dispatchers.IO) {
                    ChromaKeyFrameBaker.resolveVideoProperties(ctx, uri, duration)
                }
                if (sessionId != activeCutoutSessionId ||
                    (mainClips + overlayClips).none { it.id == clipId }
                ) {
                    return@launch
                }
                cutoutTotalFrames = ChromaKeyFrameBaker.estimateTotalFrames(duration, speed, videoProps.fps)

                val result = com.example.utils.CutoutFrameBaker.bakeVideoCutoutFrames(
                    context = ctx,
                    clipId = clipId,
                    uri = uri,
                    sourceOffsetSecs = sourceOffset,
                    clipDurationSecs = duration,
                    speedMultiplier = speed,
                    targetMode = targetMode,
                    actionMode = actionMode,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    feather = feather,
                    objectAdjust = objectAdjust,
                    customPoints = customPoints,
                    signature = signature,
                    videoProps = videoProps,
                    isSessionValid = {
                        sessionId == activeCutoutSessionId &&
                            (mainClips + overlayClips).any { it.id == clipId }
                    },
                    onProgress = { processed, total, pct ->
                        if (sessionId == activeCutoutSessionId) {
                            cutoutProcessedFrames = processed
                            cutoutTotalFrames = total
                            cutoutProgressPercent = pct
                        }
                    },
                    engine = engine
                )

                if (sessionId != activeCutoutSessionId ||
                    (mainClips + overlayClips).none { it.id == clipId }
                ) {
                    return@launch
                }

                if (result.success) {
                    completedCutoutSignatures = completedCutoutSignatures + (clipId to signature)
                    cutoutProcessedFrames = result.totalFrames
                    cutoutTotalFrames = result.totalFrames
                    cutoutProgressPercent = 100f
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    cutoutBakeErrorMessage = null
                    cutoutBakeVersion++
                    if (toolSessionName.equals("Cutout", ignoreCase = true)) {
                        commitToolSession("AI Cutout (${clip.name})")
                    }
                    if (activeToolSetting == "Cutout") {
                        activeToolSetting = null
                    }
                    Log.d("CutoutExecution", "timeline_update_video clip=$clipId frames=${result.bakedFrames}/${result.totalFrames}")
                    notify("✓ Cutout ready (${result.bakedFrames}/${result.totalFrames} frames)")
                } else {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    if (!rollbackEnabledOnFail && completedCutoutSignatures[clipId] == null) {
                        restoreClipCutoutEnabledFlag(clipId, false)
                    }
                    if (toolSessionName.equals("Cutout", ignoreCase = true)) {
                        clearToolSession()
                    }
                    if (result.errorMessage != "Cancelled") {
                        cutoutBakeErrorMessage = result.errorMessage
                        notify(result.errorMessage ?: "Cutout bake failed")
                    }
                }
            } catch (ce: CancellationException) {
                if (sessionId == activeCutoutSessionId) {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    if (!rollbackEnabledOnFail && completedCutoutSignatures[clipId] == null) {
                        restoreClipCutoutEnabledFlag(clipId, false)
                    }
                }
                throw ce
            } catch (t: Throwable) {
                if (sessionId == activeCutoutSessionId) {
                    isCutoutBaking = false
                    isCutoutMinimizedInBackground = false
                    activeCutoutBakeClipId = null
                    activeCutoutBakeSignature = null
                    if (!rollbackEnabledOnFail && completedCutoutSignatures[clipId] == null) {
                        restoreClipCutoutEnabledFlag(clipId, false)
                    }
                    if (toolSessionName.equals("Cutout", ignoreCase = true)) {
                        clearToolSession()
                    }
                    cutoutBakeErrorMessage = t.message ?: "Cutout bake failed"
                    notify(cutoutBakeErrorMessage ?: "Cutout bake failed")
                }
            }
        }
        cutoutBakeJob = newBakeJob
        lastCutoutWorkerJob = newBakeJob
    }

    fun clearCutoutOnSelectedClip() {
        val clip = getActiveVisualClipForCutoutChroma() ?: return
        saveHistorySnapshot("Remove Cutout (${clip.name})")
        if (isCutoutBaking && activeCutoutBakeClipId == clip.id) {
            cancelCutoutBake(deleteCachedFrames = true)
        } else {
            context?.let { com.example.utils.CutoutFrameBaker.clearCacheForClip(it, clip.id) }
            completedCutoutSignatures = completedCutoutSignatures - clip.id
        }
        aiCutoutEnabled = false
        updateActiveVisualClipForCutoutChroma { it.copy(aiCutoutEnabled = false) }
        cutoutBakeVersion++
        detectCutoutPreviewMask(force = true)
        notify("Cutout removed for ${clip.name}")
    }

    fun minimizeCutoutInBackground() {
        isCutoutMinimizedInBackground = true
        if (toolSessionName.equals("Cutout", ignoreCase = true)) {
            toolSessionSnapshot = null
            toolSessionName = null
        }
        activeToolSetting = null
        cutoutPreviewMaskBitmap = null
        isCutoutAimDragging = false
        notify("AI Cutout running in background...")
    }

    fun cancelCutoutBake(deleteCachedFrames: Boolean = true, showNotification: Boolean = false) {
        val clipId = activeCutoutBakeClipId
        val sig = activeCutoutBakeSignature
        activeCutoutSessionId++
        cutoutBakeJob?.cancel()
        cutoutBakeJob = null
        isCutoutBaking = false
        isCutoutMinimizedInBackground = false
        cutoutProcessedFrames = 0
        cutoutTotalFrames = 0
        cutoutProgressPercent = 0f
        activeCutoutBakeClipId = null
        activeCutoutBakeSignature = null
        cutoutBakeErrorMessage = null
        if (deleteCachedFrames && clipId != null && sig != null) {
            context?.let { com.example.utils.CutoutFrameBaker.clearCacheForSignature(it, clipId, sig) }
            if (completedCutoutSignatures[clipId] == sig) {
                completedCutoutSignatures = completedCutoutSignatures - clipId
            }
        }
        if (showNotification) {
            notify("AI Cutout cancelled")
        }
    }

    fun cancelOrCloseCutoutDrawer() {
        cutoutPreviewDebounceJob?.cancel()
        cutoutPreviewDebounceJob = null
        cutoutDetectJob?.cancel()
        cutoutDetectJob = null
        cutoutPrewarmJob?.cancel()
        cutoutPrewarmJob = null
        lastPrewarmedCutoutSignature = null
        cutoutPreviewMaskBitmap = null
        cutoutPreviewClipId = null
        lastRequestedCutoutPreviewKey = null
        lastCompletedCutoutPreviewKey = null
        isCutoutPreviewDetecting = false
        isCutoutAimDragging = false
        try {
            com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession(coroutineScope)
        } catch (_: Throwable) {}
        if (isCutoutBaking) {
            cancelCutoutBake(deleteCachedFrames = true, showNotification = true)
        } else {
            discardToolSession()
        }
        activeToolSetting = null
    }

    internal fun isOverlayCropTarget(): Boolean = selectedTrackType == "overlay"

    fun resolveActiveCropOverlayClip(): TimelineClip? {
        val selId = selectedClipId
        if (selectedTrackType == "overlay" && selId != null) {
            overlayClips.find { it.id == selId }?.let { return it }
        }
        return getActiveOverlayClip() ?: overlayClips.firstOrNull()
    }

    fun resolveActiveCropMainClip(): TimelineClip? {
        val selId = selectedClipId
        if ((selectedTrackType == "main" || selectedTrackType == null) && selId != null) {
            mainClips.find { it.id == selId }?.let { return it }
        }
        return getActiveMainClip() ?: mainClips.firstOrNull()
    }

    private inline fun mutateActiveCropMainClip(transform: (TimelineClip) -> TimelineClip) {
        val target = resolveActiveCropMainClip() ?: return
        val updated = transform(target)
        mainClips = mainClips.map { if (it.id == target.id) updated else it }
    }

    private inline fun mutateActiveCropOverlayClip(transform: (TimelineClip) -> TimelineClip) {
        val target = resolveActiveCropOverlayClip() ?: return
        val updated = transform(target)
        overlayClips = overlayClips.map { if (it.id == target.id) updated else it }
    }

    fun activeLayerCropLeft(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.cropLeft ?: overlayCropLeft) else (resolveActiveCropMainClip()?.cropLeft ?: cropLeft)
    fun activeLayerCropTop(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.cropTop ?: overlayCropTop) else (resolveActiveCropMainClip()?.cropTop ?: cropTop)
    fun activeLayerCropRight(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.cropRight ?: overlayCropRight) else (resolveActiveCropMainClip()?.cropRight ?: cropRight)
    fun activeLayerCropBottom(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.cropBottom ?: overlayCropBottom) else (resolveActiveCropMainClip()?.cropBottom ?: cropBottom)
    fun activeLayerIsCircleCrop(): Boolean = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.isCircleCrop ?: isOverlayCircleCrop) else (resolveActiveCropMainClip()?.isCircleCrop ?: isCircleCrop)
    fun activeLayerCircleCenterX(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.circleCenterX ?: overlayCircleCenterX) else (resolveActiveCropMainClip()?.circleCenterX ?: circleCenterX)
    fun activeLayerCircleCenterY(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.circleCenterY ?: overlayCircleCenterY) else (resolveActiveCropMainClip()?.circleCenterY ?: circleCenterY)
    fun activeLayerCircleSizePct(): Float = if (isOverlayCropTarget()) (resolveActiveCropOverlayClip()?.circleSizePct ?: overlayCircleSizePct) else (resolveActiveCropMainClip()?.circleSizePct ?: circleSizePct)

    fun setActiveLayerCropBounds(left: Float, top: Float, right: Float, bottom: Float) {
        val l = left.coerceIn(0f, 95f)
        val t = top.coerceIn(0f, 95f)
        val r = right.coerceIn((l + 5f).coerceAtMost(100f), 100f)
        val b = bottom.coerceIn((t + 5f).coerceAtMost(100f), 100f)
        if (isOverlayCropTarget()) {
            overlayCropLeft = l
            overlayCropTop = t
            overlayCropRight = r
            overlayCropBottom = b
            mutateActiveCropOverlayClip {
                it.copy(cropLeft = l, cropTop = t, cropRight = r, cropBottom = b)
            }
        } else {
            cropLeft = l
            cropTop = t
            cropRight = r
            cropBottom = b
            mutateActiveCropMainClip {
                it.copy(cropLeft = l, cropTop = t, cropRight = r, cropBottom = b)
            }
        }
    }

    fun setActiveLayerCropLeft(v: Float) {
        if (isOverlayCropTarget()) {
            val clamped = v.coerceIn(0f, (activeLayerCropRight() - 5f).coerceAtLeast(0f))
            overlayCropLeft = clamped
            mutateActiveCropOverlayClip { it.copy(cropLeft = clamped) }
        } else {
            val clamped = v.coerceIn(0f, (activeLayerCropRight() - 5f).coerceAtLeast(0f))
            cropLeft = clamped
            mutateActiveCropMainClip { it.copy(cropLeft = clamped) }
        }
    }

    fun setActiveLayerCropTop(v: Float) {
        if (isOverlayCropTarget()) {
            val clamped = v.coerceIn(0f, (activeLayerCropBottom() - 5f).coerceAtLeast(0f))
            overlayCropTop = clamped
            mutateActiveCropOverlayClip { it.copy(cropTop = clamped) }
        } else {
            val clamped = v.coerceIn(0f, (activeLayerCropBottom() - 5f).coerceAtLeast(0f))
            cropTop = clamped
            mutateActiveCropMainClip { it.copy(cropTop = clamped) }
        }
    }

    fun setActiveLayerCropRight(v: Float) {
        if (isOverlayCropTarget()) {
            val clamped = v.coerceIn((activeLayerCropLeft() + 5f).coerceAtMost(100f), 100f)
            overlayCropRight = clamped
            mutateActiveCropOverlayClip { it.copy(cropRight = clamped) }
        } else {
            val clamped = v.coerceIn((activeLayerCropLeft() + 5f).coerceAtMost(100f), 100f)
            cropRight = clamped
            mutateActiveCropMainClip { it.copy(cropRight = clamped) }
        }
    }

    fun setActiveLayerCropBottom(v: Float) {
        if (isOverlayCropTarget()) {
            val clamped = v.coerceIn((activeLayerCropTop() + 5f).coerceAtMost(100f), 100f)
            overlayCropBottom = clamped
            mutateActiveCropOverlayClip { it.copy(cropBottom = clamped) }
        } else {
            val clamped = v.coerceIn((activeLayerCropTop() + 5f).coerceAtMost(100f), 100f)
            cropBottom = clamped
            mutateActiveCropMainClip { it.copy(cropBottom = clamped) }
        }
    }

    fun setActiveLayerCircleCrop(enabled: Boolean) {
        if (isOverlayCropTarget()) {
            isOverlayCircleCrop = enabled
            mutateActiveCropOverlayClip { it.copy(isCircleCrop = enabled) }
        } else {
            isCircleCrop = enabled
            mutateActiveCropMainClip { it.copy(isCircleCrop = enabled) }
        }
    }

    fun setActiveLayerCircleCenter(cx: Float, cy: Float) {
        val cX = cx.coerceIn(0f, 1f)
        val cY = cy.coerceIn(0f, 1f)
        if (isOverlayCropTarget()) {
            overlayCircleCenterX = cX
            overlayCircleCenterY = cY
            mutateActiveCropOverlayClip { it.copy(circleCenterX = cX, circleCenterY = cY) }
        } else {
            circleCenterX = cX
            circleCenterY = cY
            mutateActiveCropMainClip { it.copy(circleCenterX = cX, circleCenterY = cY) }
        }
    }

    fun setActiveLayerCircleSizePct(sizePct: Float) {
        val clamped = sizePct.coerceIn(10f, 100f)
        if (isOverlayCropTarget()) {
            overlayCircleSizePct = clamped
            mutateActiveCropOverlayClip { it.copy(circleSizePct = clamped) }
        } else {
            circleSizePct = clamped
            mutateActiveCropMainClip { it.copy(circleSizePct = clamped) }
        }
    }

    fun resetActiveLayerCropOnly() {
        if (isOverlayCropTarget()) {
            overlayCropLeft = 0f
            overlayCropTop = 0f
            overlayCropRight = 100f
            overlayCropBottom = 100f
            isOverlayCircleCrop = false
            overlayCircleCenterX = 0.5f
            overlayCircleCenterY = 0.5f
            overlayCircleSizePct = 80f
            overlayCropPreset = "Free"
            mutateActiveCropOverlayClip {
                it.copy(
                    cropLeft = 0f,
                    cropTop = 0f,
                    cropRight = 100f,
                    cropBottom = 100f,
                    isCircleCrop = false,
                    circleCenterX = 0.5f,
                    circleCenterY = 0.5f,
                    circleSizePct = 80f
                )
            }
        } else {
            cropLeft = 0f
            cropTop = 0f
            cropRight = 100f
            cropBottom = 100f
            isCircleCrop = false
            circleCenterX = 0.5f
            circleCenterY = 0.5f
            circleSizePct = 80f
            activeCropPreset = "Free"
            mutateActiveCropMainClip {
                it.copy(
                    cropLeft = 0f,
                    cropTop = 0f,
                    cropRight = 100f,
                    cropBottom = 100f,
                    isCircleCrop = false,
                    circleCenterX = 0.5f,
                    circleCenterY = 0.5f,
                    circleSizePct = 80f
                )
            }
        }
        notify("Crop reset to 100% full frame")
    }

    fun setCropPresetFreeQuiet() {
        setActiveLayerCircleCrop(false)
        if (isOverlayCropTarget()) overlayCropPreset = "Free" else activeCropPreset = "Free"
    }

    fun applyCropPresetToSelectedLayer(preset: String, showToast: Boolean = true) {
        val isOv = isOverlayCropTarget()
        if (preset == "Circle") {
            setActiveLayerCircleCrop(true)
            if (isOv) overlayCropPreset = "Circle" else activeCropPreset = "Circle"
            if (showToast) notify("1:1 Circle crop activated")
            return
        }
        setActiveLayerCircleCrop(false)
        if (isOv) overlayCropPreset = preset else activeCropPreset = preset
        if (preset == "Free") {
            if (showToast) notify("Free crop mode active")
            return
        }

        val targetAspect = when (preset) {
            "1:1" -> 1f
            "9:16" -> 9f / 16f
            "16:9" -> 16f / 9f
            "4:3" -> 4f / 3f
            "3:4" -> 3f / 4f
            "2:3" -> 2f / 3f
            else -> return
        }
        val layerAspect = if (isOv) {
            val ovClip = resolveActiveCropOverlayClip()
            val ctx = context
            if (ctx != null) {
                CutoutSegmentationHelper.getMediaAspectRatio(ctx, ovClip?.uri ?: overlayMediaUri, ovClip?.mediaType ?: overlayMediaType) ?: (9f / 16f)
            } else (9f / 16f)
        } else {
            val mainClip = resolveActiveCropMainClip()
            val ctx = context
            val mediaAsp = if (ctx != null) {
                CutoutSegmentationHelper.getMediaAspectRatio(ctx, mainClip?.uri ?: mainMediaUri, mainClip?.mediaType ?: mainMediaType)
            } else null
            if (mediaAsp != null) {
                mediaAsp.coerceIn(0.1f, 10f)
            } else {
                val (mw, mh) = computeVideoDisplayBounds()
                (mw / mh.coerceAtLeast(1f)).coerceIn(0.1f, 10f)
            }
        }

        val rel = targetAspect / layerAspect.coerceAtLeast(0.05f)
        val fw: Float
        val fh: Float
        if (rel <= 1f) {
            fh = 1f
            fw = rel.coerceIn(0.05f, 1f)
        } else {
            fw = 1f
            fh = (1f / rel).coerceIn(0.05f, 1f)
        }
        val left = ((1f - fw) * 50f).coerceIn(0f, 95f)
        val right = ((1f + fw) * 50f).coerceIn(left + 5f, 100f)
        val top = ((1f - fh) * 50f).coerceIn(0f, 95f)
        val bottom = ((1f + fh) * 50f).coerceIn(top + 5f, 100f)

        setActiveLayerCropBounds(left, top, right, bottom)
        if (showToast) notify("Crop set to $preset")
    }

    /**
     * Scales stored layer pixel offsets proportionally whenever the canvas viewport size
     * genuinely changes (e.g. Fullscreen or aspect ratio switch), preserving exact relative composition.
     */
    fun onCanvasViewportSizeChanged(newW: Float, newH: Float) {
        if (newW <= 50f || newH <= 50f) return
        val oldW = canvasViewportWidth
        val oldH = canvasViewportHeight
        if (oldW > 50f && oldH > 50f && (kotlin.math.abs(newW - oldW) > 1.5f || kotlin.math.abs(newH - oldH) > 1.5f)) {
            val sx = newW / oldW
            val sy = newH / oldH
            positionX *= sx
            positionY *= sy
            overlayPositionX *= sx
            overlayPositionY *= sy
            nullCameraPanX *= sx
            nullCameraPanY *= sy
            trackTargetX *= sx
            trackTargetY *= sy
            mainClips.forEach { c ->
                c.posX *= sx
                c.posY *= sy
            }
            overlayClips.forEach { c ->
                c.posX *= sx
                c.posY *= sy
            }
            textClips.forEach { c ->
                c.posX *= sx
                c.posY *= sy
            }
            if (customKeyframesList.isNotEmpty()) {
                customKeyframesList = customKeyframesList.map { kf ->
                    kf.copy(posX = kf.posX * sx, posY = kf.posY * sy)
                }.toMutableList()
            }
        }
        canvasViewportWidth = newW
        canvasViewportHeight = newH
    }

    /**
     * Computes overlay PIP box dimensions proportionally to canvas size while strictly
     * preserving the source overlay aspect ratio (never distorting with fixed dp clamps).
     */
    fun computeOverlayDisplayBounds(canvasW: Float, canvasH: Float, overlayAspect: Float): Pair<Float, Float> {
        val safeAspect = overlayAspect.coerceIn(0.1f, 10f)
        val baseSpan = minOf(canvasW, canvasH) * 0.55f
        var w = baseSpan.coerceAtLeast(48f)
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
        return Pair(w.coerceAtLeast(32f), h.coerceAtLeast(32f))
    }

    // Tracking
    var trackTargetX by mutableStateOf(0f)
    var trackTargetY by mutableStateOf(0f)
    var motionTrackAnchorX by mutableStateOf(0.5f)
    var motionTrackAnchorY by mutableStateOf(0.5f)
    var trackTargetWidth by mutableStateOf(100f)
    var trackTargetHeight by mutableStateOf(100f)
    var isTrackingInProgress by mutableStateOf(false)
    var isTrackingLocked by mutableStateOf(false)
    var isTrackingProcessing by mutableStateOf(false)
    var isMotionTrackMinimizedInBackground by mutableStateOf(false)
    var motionTrackProgress by mutableStateOf(0f)
    var trackingJob by mutableStateOf<Job?>(null)
    var darkenTrackingRestValue by mutableStateOf(false)
    var isStabilizeTrackMode by mutableStateOf(true)
    var canvasViewportWidth by mutableStateOf(360f)
    var canvasViewportHeight by mutableStateOf(480f)
    var motionTrackErrorMessage by mutableStateOf<String?>(null)
    var isFullScreenTrackingActive by mutableStateOf(false)
    var motionTrackDetectedFps by mutableFloatStateOf(30f)
    var liveTrackingPreviewBitmap by mutableStateOf<ImageBitmap?>(null)
    @Volatile var activeTrackingSessionId: Long = 0L
    @Volatile var activeDetectionSessionId: Long = 0L
    var detectionJob by mutableStateOf<Job?>(null)
    private var templateExtractJob: Job? = null
    val deletedClipIds = mutableSetOf<String>()
    val deletedMediaIdentities = mutableSetOf<String>()
    var activeDecoderMediaIdentity by mutableStateOf<String?>(null)
    var activeDecoderSourceUri by mutableStateOf<Uri?>(null)

    data class TrackingTargetValidation(
        val isValid: Boolean,
        val trackType: String? = null,
        val clip: TimelineClip? = null,
        val decoderClipId: String? = null,
        val sourceVideoUri: Uri? = null,
        val mediaIdentity: String? = null,
        val errorMessage: String? = null
    )

    fun evictMediaCaches(uri: Uri?) {
        lastRequestedCutoutPreviewKey = null
        lastCompletedCutoutPreviewKey = null
        try {
            VideoThumbnailHelper.clearCacheForUri(uri)
        } catch (_: Throwable) {}
        try {
            CutoutSegmentationHelper.clearAspectRatioCache(uri)
        } catch (_: Throwable) {}
        try {
            com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession(coroutineScope)
        } catch (_: Throwable) {}
    }

    private fun evictMediaCachesIfUnused(uri: Uri?) {
        if (uri == null) return
        val stillReferenced = (mainClips + overlayClips + audioClips).any { it.uri == uri } ||
            mainMediaUri == uri || overlayMediaUri == uri
        if (!stillReferenced) {
            evictMediaCaches(uri)
        }
    }

    fun syncTrackHeaderMetadata(trackType: String) {
        when (trackType.lowercase()) {
            "main" -> {
                if (mainClips.isEmpty()) {
                    mainMediaName = null
                    mainMediaUri = null
                    mainMediaType = "Video"
                } else {
                    val active = getActiveMainClip() ?: mainClips.first()
                    mainMediaName = active.name
                    mainMediaUri = active.uri
                    mainMediaType = active.mediaType
                }
            }
            "overlay" -> {
                if (overlayClips.isEmpty()) {
                    overlayMediaName = null
                    overlayMediaUri = null
                    overlayMediaType = "Video"
                } else {
                    val active = getActiveOverlayClip() ?: overlayClips.first()
                    overlayMediaName = active.name
                    overlayMediaUri = active.uri
                    overlayMediaType = active.mediaType
                }
            }
        }
    }

    fun invalidateTrackingSession(
        clearAllTrackingResults: Boolean = true,
        preservePreTrackingTransform: Boolean = false
    ) {
        activeTrackingSessionId++
        activeDetectionSessionId++
        trackingJob?.cancel()
        trackingJob = null
        detectionJob?.cancel()
        detectionJob = null
        templateExtractJob?.cancel()
        templateExtractJob = null
        isTrackingProcessing = false
        isMotionTrackMinimizedInBackground = false
        isDetectingTarget = false
        isTrackingInProgress = false
        isTrackingLocked = false
        trackingLossDetected = false
        motionTrackProgress = 0f
        isFullScreenTrackingActive = false
        preFullScreenBoostFactor = null
        liveTrackingPreviewBitmap = null
        pendingMotionTrackKeyframes = null
        motionTrackErrorMessage = null
        candidateTargets = emptyList()
        selectedCandidateIndex = 0
        savedTrackingTemplate = null
        activeDecoderMediaIdentity = null
        activeDecoderSourceUri = null
        if (clearAllTrackingResults) {
            lastTrackingResults = emptyList()
            preTrackingKeyframes = emptyList()
            if (!preservePreTrackingTransform) {
                preTrackingTransform = null
            }
            trackTargetX = 0f
            trackTargetY = 0f
            motionTrackAnchorX = 0.5f
            motionTrackAnchorY = 0.5f
        }
    }

    private fun invalidateMediaClipLifecycle(clip: TimelineClip) {
        deletedClipIds.add(clip.id)
        deletedMediaIdentities.add(clip.mediaIdentity)
        if (isChromaBaking && activeChromaBakeClipId == clip.id) {
            cancelChromaKeyBake(deleteCachedFrames = true)
        } else {
            ChromaKeyFrameBaker.clearCacheForClip(context, clip.id)
        }
        if (clip.id in completedChromaSignatures) {
            completedChromaSignatures = completedChromaSignatures - clip.id
        }
        if (isCutoutBaking && activeCutoutBakeClipId == clip.id) {
            cancelCutoutBake(deleteCachedFrames = true)
        } else {
            context?.let { com.example.utils.CutoutFrameBaker.clearCacheForClip(it, clip.id) }
        }
        if (clip.id in completedCutoutSignatures) {
            completedCutoutSignatures = completedCutoutSignatures - clip.id
        }
        if (cutoutPreviewClipId == clip.id) {
            cutoutPreviewMaskBitmap = null
            cutoutPreviewClipId = null
        }
        if (clip.trackType == "main" || clip.trackType == "overlay" || clip.trackType == "text") {
            invalidateTrackingSession(clearAllTrackingResults = true)
        }
        evictMediaCachesIfUnused(clip.uri)
    }

    fun hasMainVideo(): Boolean {
        return mainClips.any { it.mediaType.equals("Video", ignoreCase = true) && it.mediaIdentity !in deletedMediaIdentities }
    }

    fun requestMainVideoReplacement(uri: Uri, name: String, durationSecs: Float) {
        pendingMainVideoReplacementUri = uri
        pendingMainVideoReplacementName = name
        pendingMainVideoReplacementDuration = durationSecs.coerceAtLeast(0.5f)
    }

    fun dismissPendingMainVideoReplacement() {
        pendingMainVideoReplacementUri = null
        pendingMainVideoReplacementName = null
        pendingMainVideoReplacementDuration = 10f
    }

    fun confirmPendingMainVideoReplacement(): TimelineClip? {
        val uri = pendingMainVideoReplacementUri ?: return null
        val name = pendingMainVideoReplacementName ?: "main_video.mp4"
        val dur = pendingMainVideoReplacementDuration
        dismissPendingMainVideoReplacement()
        val existingMain = mainClips.firstOrNull {
            it.mediaType.equals("Video", ignoreCase = true) && it.mediaIdentity !in deletedMediaIdentities
        }
        return importMainMedia(
            uri = uri,
            name = name,
            mediaType = "Video",
            durationSecs = dur,
            replaceClipId = existingMain?.id,
            allowReplaceExistingMain = true
        )
    }

    fun selectClip(trackType: String, clipId: String) {
        val normType = trackType.lowercase()
        selectedTrackType = normType
        selectedClipId = clipId
        when (normType) {
            "main" -> {
                val clip = mainClips.find { it.id == clipId } ?: return
                positionX = clip.posX
                positionY = clip.posY
                mainMediaScale = clip.scale
                positionZRotation = clip.rotation
                mainMediaOpacity = clip.opacity
                isMainFlippedH = clip.isFlippedH
                isMainFlippedV = clip.isFlippedV
                cropLeft = clip.cropLeft
                cropTop = clip.cropTop
                cropRight = clip.cropRight
                cropBottom = clip.cropBottom
                isCircleCrop = clip.isCircleCrop
                circleCenterX = clip.circleCenterX
                circleCenterY = clip.circleCenterY
                circleSizePct = clip.circleSizePct
                activeCropPreset = if (clip.isCircleCrop) "Circle" else "Free"
                maskShape = clip.maskShape
                maskSize = clip.maskSize
                maskFeather = clip.maskFeather
                maskRotation = clip.maskRotation
                isMaskInverted = clip.isMaskInverted
                selectedFilterName = clip.appliedFilter
                filterIntensity = clip.filterIntensity
                selectedEffectName = clip.effectName
                effectIntensity = clip.effectIntensity
                isShakeEffectEnabled = clip.isShakeEffectEnabled
                shakeIntensity = clip.shakeIntensity
                shakeSpeed = clip.shakeSpeed
                blurEffectAmount = clip.blurEffectAmount
                chromaKeyEnabled = clip.chromaKeyEnabled
                chromaKeyColor = clip.chromaKeyColor
                chromaCustomColor = clip.chromaCustomColor
                chromaKeyThreshold = clip.chromaKeyThreshold
                chromaKeyFeather = clip.chromaKeyFeather
                chromaKeySpill = clip.chromaKeySpill
                aiCutoutEnabled = clip.aiCutoutEnabled
                aiCutoutFeather = clip.aiCutoutFeather
                aiCutoutObjectAdjust = clip.aiCutoutObjectAdjust
                aiCutoutTargetMode = clip.aiCutoutTargetMode
                aiCutoutActionMode = clip.aiCutoutActionMode
                aiCutoutEngine = clip.aiCutoutEngine
                aiCutoutAnchorX = clip.aiCutoutAnchorX
                aiCutoutAnchorY = clip.aiCutoutAnchorY
                aiCutoutCustomPoints = clip.aiCutoutCustomPoints
                if (activeToolSetting == "Cutout") detectCutoutPreviewMask()
                syncTrackHeaderMetadata("main")
                recordLiveTransformSnapshot("main", clipId)
            }
            "overlay" -> {
                val clip = overlayClips.find { it.id == clipId } ?: return
                overlayPositionX = clip.posX
                overlayPositionY = clip.posY
                overlayScale = clip.scale
                overlayRotation = clip.rotation
                overlayOpacity = clip.opacity
                isOverlayFlippedH = clip.isFlippedH
                isOverlayFlippedV = clip.isFlippedV
                overlayCropLeft = clip.cropLeft
                overlayCropTop = clip.cropTop
                overlayCropRight = clip.cropRight
                overlayCropBottom = clip.cropBottom
                isOverlayCircleCrop = clip.isCircleCrop
                overlayCircleCenterX = clip.circleCenterX
                overlayCircleCenterY = clip.circleCenterY
                overlayCircleSizePct = clip.circleSizePct
                overlayCropPreset = if (clip.isCircleCrop) "Circle" else "Free"
                overlayBlendMode = clip.blendMode
                maskShape = clip.maskShape
                maskSize = clip.maskSize
                maskFeather = clip.maskFeather
                maskRotation = clip.maskRotation
                isMaskInverted = clip.isMaskInverted
                selectedFilterName = clip.appliedFilter
                filterIntensity = clip.filterIntensity
                selectedEffectName = clip.effectName
                effectIntensity = clip.effectIntensity
                isShakeEffectEnabled = clip.isShakeEffectEnabled
                shakeIntensity = clip.shakeIntensity
                shakeSpeed = clip.shakeSpeed
                blurEffectAmount = clip.blurEffectAmount
                chromaKeyEnabled = clip.chromaKeyEnabled
                chromaKeyColor = clip.chromaKeyColor
                chromaCustomColor = clip.chromaCustomColor
                chromaKeyThreshold = clip.chromaKeyThreshold
                chromaKeyFeather = clip.chromaKeyFeather
                chromaKeySpill = clip.chromaKeySpill
                aiCutoutEnabled = clip.aiCutoutEnabled
                aiCutoutFeather = clip.aiCutoutFeather
                aiCutoutObjectAdjust = clip.aiCutoutObjectAdjust
                aiCutoutTargetMode = clip.aiCutoutTargetMode
                aiCutoutActionMode = clip.aiCutoutActionMode
                aiCutoutEngine = clip.aiCutoutEngine
                aiCutoutAnchorX = clip.aiCutoutAnchorX
                aiCutoutAnchorY = clip.aiCutoutAnchorY
                aiCutoutCustomPoints = clip.aiCutoutCustomPoints
                if (activeToolSetting == "Cutout") detectCutoutPreviewMask()
                syncTrackHeaderMetadata("overlay")
                recordLiveTransformSnapshot("overlay", clipId)
            }
            "text" -> {
                val clip = textClips.find { it.id == clipId } ?: return
                if (clip.textContent.isNotBlank()) {
                    textLayerContent = clip.textContent
                }
                textFontStyle = clip.textFontStyle
                selectedFilterName = clip.appliedFilter
                filterIntensity = clip.filterIntensity
                selectedEffectName = clip.effectName
                effectIntensity = clip.effectIntensity
                recordLiveTransformSnapshot("text", clipId)
            }
            "effect" -> {
                val clip = effectClips.find { it.id == clipId } ?: return
                selectedEffectName = clip.effectName
                effectIntensity = clip.effectIntensity
                selectedFilterName = clip.appliedFilter
                filterIntensity = clip.filterIntensity
            }
            "adjustment" -> {
                val clip = adjustmentClips.find { it.id == clipId } ?: return
                autoAdjustBaseParams = null
                autoAdjustIntensity = 100f
                if (activeToolSetting == null) {
                    activeToolSetting = "Adjustment"
                    beginToolSession("Adjustment")
                }
                notify("Selected Adjustment Layer '${clip.name}'")
            }
        }
    }

    fun importMainMedia(
        uri: Uri,
        name: String,
        mediaType: String = "Video",
        durationSecs: Float = 10.0f,
        replaceClipId: String? = null,
        allowReplaceExistingMain: Boolean = false
    ): TimelineClip {
        if (mediaType.equals("Video", ignoreCase = true) && replaceClipId == null && hasMainVideo()) {
            val existingMainVideo = mainClips.first {
                it.mediaType.equals("Video", ignoreCase = true) && it.mediaIdentity !in deletedMediaIdentities
            }
            if (!allowReplaceExistingMain) {
                requestMainVideoReplacement(uri, name, durationSecs)
                notify("Only 1 Main Video allowed per project. Confirm replacement.")
                return existingMainVideo
            } else {
                return importMainMedia(
                    uri = uri,
                    name = name,
                    mediaType = "Video",
                    durationSecs = durationSecs,
                    replaceClipId = existingMainVideo.id,
                    allowReplaceExistingMain = false
                )
            }
        }

        isPlaying = false
        cancelCutoutWorkForMediaChange("importMainMedia")
        clearToolSession()
        invalidateTrackingSession(clearAllTrackingResults = true)
        evictMediaCaches(uri)

        val wasProjectEmpty = mainClips.isEmpty() && overlayClips.isEmpty() && audioClips.isEmpty() && textClips.isEmpty()
        val existingTarget = if (replaceClipId != null) mainClips.find { it.id == replaceClipId } else null

        if (existingTarget != null) {
            saveHistorySnapshot(if (mediaType == "Photo") "Replace Photo Clip" else "Replace Video Clip")
            deletedClipIds.add(existingTarget.id)
            deletedMediaIdentities.add(existingTarget.mediaIdentity)
            val newClipId = UUID.randomUUID().toString()
            val newIdentity = UUID.randomUUID().toString()
            val safeDur = if (mediaType == "Photo") 10.0f else durationSecs.coerceAtLeast(0.5f)
            val replacement = TimelineClip(
                id = newClipId,
                mediaIdentity = newIdentity,
                trackType = "main",
                laneIndex = existingTarget.laneIndex,
                name = name,
                startSecs = existingTarget.startSecs,
                durationSecs = safeDur,
                originalDurationSecs = if (mediaType == "Photo") 0f else safeDur,
                uri = uri,
                mediaType = mediaType,
                colorAccent = if (mediaType == "Photo") androidx.compose.ui.graphics.Color(0xFFF472B6) else androidx.compose.ui.graphics.Color(0xFFFFD700)
            )
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == existingTarget.id || (mainClips.size <= 1 && it.clipId == null && it.target.equals("main", true))
            }.toMutableList()
            mainClips = mainClips.map { if (it.id == existingTarget.id) replacement else it }
            replaceTokenInLayerOrder("clip:${existingTarget.id}", "clip:${replacement.id}", "main")
            resetClipEditsToDefault("main", existingTarget.id)
            evictMediaCachesIfUnused(existingTarget.uri)
            mainMediaName = name
            mainMediaUri = uri
            mainMediaType = mediaType
            selectedTrackType = "main"
            selectedClipId = replacement.id
            activeDecoderSourceUri = if (mediaType == "Video") uri else null
            activeDecoderMediaIdentity = if (mediaType == "Video") newIdentity else null
            if (currentTimeSecs < replacement.startSecs || currentTimeSecs > replacement.startSecs + replacement.durationSecs) {
                currentTimeSecs = replacement.startSecs
            }
            notify("Replaced with '$name'")
            return replacement
        } else {
            saveHistorySnapshot(if (mediaType == "Photo") "Import Main Photo" else "Import Main Video")
            val insertStartSecs = if (mainClips.isEmpty()) 0f else currentTimeSecs
            if (mainClips.isEmpty()) {
                currentTimeSecs = 0f
                customKeyframesList = customKeyframesList.filterNot {
                    it.target.equals("main", true) && (wasProjectEmpty || it.clipId == null)
                }.toMutableList()
            }
            val safeDur = if (mediaType == "Photo") 10.0f else durationSecs.coerceAtLeast(0.5f)
            val newClip = TimelineClip(
                id = UUID.randomUUID().toString(),
                mediaIdentity = UUID.randomUUID().toString(),
                trackType = "main",
                name = name,
                startSecs = insertStartSecs,
                durationSecs = safeDur,
                originalDurationSecs = if (mediaType == "Photo") 0f else safeDur,
                uri = uri,
                mediaType = mediaType,
                colorAccent = if (mediaType == "Photo") androidx.compose.ui.graphics.Color(0xFFF472B6) else androidx.compose.ui.graphics.Color(0xFFFFD700)
            )
            mainClips = mainClips + newClip
            ensureTokenInLayerOrder("clip:${newClip.id}", "main")
            resetClipEditsToDefault("main", newClip.id)
            mainMediaName = name
            mainMediaUri = uri
            mainMediaType = mediaType
            selectedTrackType = "main"
            selectedClipId = newClip.id
            activeDecoderSourceUri = if (mediaType == "Video") uri else null
            activeDecoderMediaIdentity = if (mediaType == "Video") newClip.mediaIdentity else null
            val desc = if (mediaType == "Photo") {
                "Imported photo '$name' (10s default, expandable)"
            } else {
                "Imported '$name' (${safeDur.roundToInt()}s)"
            }
            notify(desc)
            return newClip
        }
    }

    fun importPhotoMedia(
        uri: Uri,
        name: String,
        durationSecs: Float = 10.0f,
        replaceClipId: String? = null
    ): TimelineClip {
        if (replaceClipId != null && mainClips.any { it.id == replaceClipId }) {
            return importMainMedia(
                uri = uri,
                name = name,
                mediaType = "Photo",
                durationSecs = durationSecs,
                replaceClipId = replaceClipId
            )
        }
        return importOverlayMedia(
            uri = uri,
            name = name,
            mediaType = "Photo",
            durationSecs = durationSecs,
            replaceClipId = replaceClipId
        )
    }

    fun importAudioMedia(
        uri: Uri,
        name: String,
        durationSecs: Float = 10.0f,
        replaceClipId: String? = null
    ): TimelineClip {
        clearToolSession()
        val realDur = durationSecs.coerceAtLeast(0.5f)
        val existingTarget = if (replaceClipId != null) audioClips.find { it.id == replaceClipId } else null
        if (existingTarget != null) {
            saveHistorySnapshot("Replace Audio Clip")
            deletedClipIds.add(existingTarget.id)
            deletedMediaIdentities.add(existingTarget.mediaIdentity)
            val newAudioId = UUID.randomUUID().toString()
            val replacement = TimelineClip(
                id = newAudioId,
                mediaIdentity = UUID.randomUUID().toString(),
                trackType = "audio",
                laneIndex = existingTarget.laneIndex,
                name = name,
                startSecs = existingTarget.startSecs,
                durationSecs = realDur,
                originalDurationSecs = realDur,
                uri = uri,
                mediaType = "Audio",
                colorAccent = androidx.compose.ui.graphics.Color(0xFF34D399)
            )
            customKeyframesList = customKeyframesList.filterNot { it.clipId == existingTarget.id }.toMutableList()
            audioClips = audioClips.map { if (it.id == existingTarget.id) replacement else it }
            replaceTokenInLayerOrder("clip:${existingTarget.id}", "clip:${newAudioId}", "audio")
            selectedTrackType = "audio"
            selectedClipId = newAudioId
            evictMediaCaches(uri)
            evictMediaCachesIfUnused(existingTarget.uri)
            notify("Replaced sound with '$name' (${realDur.roundToInt()}s)")
            return replacement
        } else {
            saveHistorySnapshot("Import Audio")
            val nextAudioLane = if (audioClips.isEmpty()) 0 else ((audioClips.maxOfOrNull { it.laneIndex } ?: 0) + 1)
            val displayName = if (audioClips.isEmpty()) name else "${nextAudioLane + 1} Sound: $name"
            val newClip = TimelineClip(
                id = UUID.randomUUID().toString(),
                mediaIdentity = UUID.randomUUID().toString(),
                trackType = "audio",
                laneIndex = nextAudioLane,
                name = displayName,
                startSecs = currentTimeSecs,
                durationSecs = realDur,
                originalDurationSecs = realDur,
                uri = uri,
                mediaType = "Audio",
                colorAccent = androidx.compose.ui.graphics.Color(0xFF34D399)
            )
            audioClips = audioClips + newClip
            ensureTokenInLayerOrder("clip:${newClip.id}", "audio")
            selectedTrackType = "audio"
            selectedClipId = newClip.id
            notify("Imported sound layer '$displayName' (${realDur.roundToInt()}s)")
            return newClip
        }
    }

    fun addNewTextLayer(content: String? = null, durationSecs: Float = 3.0f): TimelineClip {
        clearToolSession()
        saveHistorySnapshot("Add Text Layer")
        val nextLane = if (textClips.isEmpty()) 0 else ((textClips.maxOfOrNull { it.laneIndex } ?: 0) + 1)
        val resolvedContent = content?.takeIf { it.isNotBlank() }
            ?: if (textClips.isEmpty()) textLayerContent else "Text ${textClips.size + 1}"
        val overlappingTextCount = textClips.count {
            currentTimeSecs >= it.startSecs && currentTimeSecs <= (it.startSecs + it.durationSecs)
        }
        val initialPosY = if (overlappingTextCount > 0) -(overlappingTextCount * 36f) else 0f
        val newId = UUID.randomUUID().toString()
        val newClip = TimelineClip(
            id = newId,
            mediaIdentity = UUID.randomUUID().toString(),
            trackType = "text",
            laneIndex = nextLane,
            name = "TEXT ${textClips.size + 1}",
            startSecs = currentTimeSecs,
            durationSecs = durationSecs.coerceAtLeast(0.3f),
            mediaType = "Text",
            posY = initialPosY,
            textContent = resolvedContent,
            textFontStyle = "SansSerif"
        )
        textClips = textClips + newClip
        ensureTokenInLayerOrder("clip:$newId", "text")
        hasTextLayer = true
        textLayerContent = resolvedContent
        textFontStyle = newClip.textFontStyle
        selectedTrackType = "text"
        selectedClipId = newId
        recordLiveTransformSnapshot("text", newId)
        notify("Added Text Layer (${newClip.name})")
        return newClip
    }

    fun importOverlayMedia(
        uri: Uri,
        name: String,
        mediaType: String = "Video",
        durationSecs: Float = 10.0f,
        replaceClipId: String? = null
    ): TimelineClip {
        isPlaying = false
        cancelCutoutWorkForMediaChange("importOverlayMedia")
        clearToolSession()
        invalidateTrackingSession(clearAllTrackingResults = true)
        evictMediaCaches(uri)

        val isPhoto = mediaType == "Photo"
        val existingTarget = if (replaceClipId != null) overlayClips.find { it.id == replaceClipId } else null

        if (existingTarget != null) {
            saveHistorySnapshot("Replace Overlay Clip")
            deletedClipIds.add(existingTarget.id)
            deletedMediaIdentities.add(existingTarget.mediaIdentity)
            val newClipId = UUID.randomUUID().toString()
            val newIdentity = UUID.randomUUID().toString()
            val safeDur = if (isPhoto) 10.0f else durationSecs.coerceAtLeast(0.5f)
            val replacement = TimelineClip(
                id = newClipId,
                mediaIdentity = newIdentity,
                trackType = "overlay",
                laneIndex = existingTarget.laneIndex,
                name = name,
                startSecs = existingTarget.startSecs,
                durationSecs = safeDur,
                originalDurationSecs = if (isPhoto) 0f else safeDur,
                uri = uri,
                mediaType = mediaType,
                colorAccent = if (isPhoto) androidx.compose.ui.graphics.Color(0xFFF472B6) else androidx.compose.ui.graphics.Color(0xFFA78BFA)
            )
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == existingTarget.id || (overlayClips.size <= 1 && it.clipId == null && it.target.equals("overlay", true))
            }.toMutableList()
            overlayClips = overlayClips.map { if (it.id == existingTarget.id) replacement else it }
            replaceTokenInLayerOrder("clip:${existingTarget.id}", "clip:${replacement.id}", "overlay")
            resetClipEditsToDefault("overlay", existingTarget.id)
            evictMediaCachesIfUnused(existingTarget.uri)
            overlayMediaName = name
            overlayMediaUri = uri
            overlayMediaType = mediaType
            selectedTrackType = "overlay"
            selectedClipId = replacement.id
            activeDecoderSourceUri = if (!isPhoto) uri else null
            activeDecoderMediaIdentity = if (!isPhoto) newIdentity else null
            notify("Replaced overlay with '$name'")
            return replacement
        } else {
            saveHistorySnapshot(if (isPhoto) "Add Photo Layer" else "Import Overlay")
            val nextOverlayLane = if (overlayClips.isEmpty()) 0 else ((overlayClips.maxOfOrNull { it.laneIndex } ?: 0) + 1)
            val displayName = if (overlayClips.isEmpty()) {
                name
            } else if (isPhoto) {
                "${nextOverlayLane + 1} Photo: $name"
            } else {
                "${nextOverlayLane + 1} Overlay: $name"
            }
            val insertStartSecs = if (overlayClips.isEmpty() && mainClips.isEmpty()) {
                currentTimeSecs = 0f
                0f
            } else {
                currentTimeSecs
            }
            if (overlayClips.isEmpty()) {
                customKeyframesList = customKeyframesList.filterNot {
                    it.clipId == null && it.target.equals("overlay", true)
                }.toMutableList()
            }
            val safeDur = if (isPhoto) 10.0f else durationSecs.coerceAtLeast(0.5f)
            val newClip = TimelineClip(
                id = UUID.randomUUID().toString(),
                mediaIdentity = UUID.randomUUID().toString(),
                trackType = "overlay",
                laneIndex = nextOverlayLane,
                name = displayName,
                startSecs = insertStartSecs,
                durationSecs = safeDur,
                originalDurationSecs = if (isPhoto) 0f else safeDur,
                uri = uri,
                mediaType = mediaType,
                colorAccent = if (isPhoto) androidx.compose.ui.graphics.Color(0xFFF472B6) else androidx.compose.ui.graphics.Color(0xFFA78BFA)
            )
            overlayClips = overlayClips + newClip
            ensureTokenInLayerOrder("clip:${newClip.id}", "overlay")
            resetClipEditsToDefault("overlay", newClip.id)
            overlayMediaName = displayName
            overlayMediaUri = uri
            overlayMediaType = mediaType
            selectedTrackType = "overlay"
            selectedClipId = newClip.id
            activeDecoderSourceUri = if (!isPhoto) uri else null
            activeDecoderMediaIdentity = if (!isPhoto) newClip.mediaIdentity else null
            notify("Imported layer '$displayName'")
            return newClip
        }
    }

    fun validateTrackingTarget(requireVideoSource: Boolean = true): TrackingTargetValidation {
        if (projectId.isBlank()) {
            return TrackingTargetValidation(false, errorMessage = "No video layer selected: open or create a project first")
        }

        if (selectedTrackType in listOf("audio", "effect", "null_layer", "camera")) {
            return TrackingTargetValidation(
                false,
                trackType = selectedTrackType,
                errorMessage = "No video layer selected: choose V1 Main, O1 Overlay, or T1 Text to track."
            )
        }

        val resolvedTrack: String? = when (selectedTrackType) {
            "main" -> if (mainClips.isNotEmpty()) "main" else null
            "overlay" -> if (overlayClips.isNotEmpty()) "overlay" else null
            "text" -> if (textClips.isNotEmpty() || hasTextLayer) "text" else null
            else -> when {
                getActiveMainClip() != null || mainClips.isNotEmpty() -> "main"
                getActiveOverlayClip() != null || overlayClips.isNotEmpty() -> "overlay"
                textClips.isNotEmpty() || hasTextLayer -> "text"
                else -> null
            }
        }

        if (resolvedTrack == null) {
            return TrackingTargetValidation(
                false,
                errorMessage = "No video layer selected. Import a video before starting Motion Tracking."
            )
        }

        val selectedValidClip: TimelineClip? = when (resolvedTrack) {
            "main" -> selectedClipId?.let { id -> mainClips.find { it.id == id } }
                ?: getActiveMainClip()
                ?: mainClips.firstOrNull()
            "overlay" -> selectedClipId?.let { id -> overlayClips.find { it.id == id } }
                ?: getActiveOverlayClip()
                ?: overlayClips.firstOrNull()
            "text" -> selectedClipId?.let { id -> textClips.find { it.id == id } }
                ?: textClips.firstOrNull()
            else -> null
        }

        if (selectedClipId != null && selectedValidClip == null) {
            return TrackingTargetValidation(
                false,
                trackType = resolvedTrack,
                errorMessage = "Selected layer was deleted or removed from project"
            )
        }

        if (selectedValidClip != null &&
            (selectedValidClip.id in deletedClipIds || selectedValidClip.mediaIdentity in deletedMediaIdentities)
        ) {
            return TrackingTargetValidation(
                false,
                trackType = resolvedTrack,
                errorMessage = "Deleted media cannot be tracked"
            )
        }

        val decoderClip: TimelineClip? = when (resolvedTrack) {
            "main" -> selectedValidClip
            "overlay" -> selectedValidClip
            "text" -> (getActiveMainClip() ?: mainClips.firstOrNull())?.takeIf { it.mediaType == "Video" && it.uri != null }
                ?: (getActiveOverlayClip() ?: overlayClips.firstOrNull())?.takeIf { it.mediaType == "Video" && it.uri != null }
            else -> null
        }

        if (resolvedTrack != "text" && selectedValidClip == null && requireVideoSource) {
            return TrackingTargetValidation(
                false,
                trackType = resolvedTrack,
                errorMessage = "No active video clip exists on ${resolvedTrack.uppercase()} track"
            )
        }

        if (decoderClip != null &&
            (decoderClip.id in deletedClipIds || decoderClip.mediaIdentity in deletedMediaIdentities)
        ) {
            return TrackingTargetValidation(
                false,
                trackType = resolvedTrack,
                errorMessage = "Video source was deleted"
            )
        }

        val sourceUri = decoderClip?.uri
        if (requireVideoSource) {
            if (decoderClip == null || sourceUri == null || sourceUri == Uri.EMPTY) {
                return TrackingTargetValidation(
                    false,
                    trackType = resolvedTrack,
                    clip = selectedValidClip,
                    errorMessage = "No valid video source available. Import a video first."
                )
            }
            if (decoderClip.mediaType != "Video") {
                return TrackingTargetValidation(
                    false,
                    trackType = resolvedTrack,
                    clip = selectedValidClip,
                    errorMessage = "Motion tracking requires a Video clip (selected clip is ${decoderClip.mediaType})"
                )
            }
            if (sourceUri.scheme == "file") {
                val f = File(sourceUri.path ?: "")
                if (!f.exists() || f.length() <= 0L) {
                    return TrackingTargetValidation(
                        false,
                        trackType = resolvedTrack,
                        clip = selectedValidClip,
                        errorMessage = "Video file is missing or deleted from storage"
                    )
                }
            }
        }

        return TrackingTargetValidation(
            isValid = true,
            trackType = resolvedTrack,
            clip = selectedValidClip ?: decoderClip,
            decoderClipId = decoderClip?.id,
            sourceVideoUri = sourceUri,
            mediaIdentity = decoderClip?.mediaIdentity ?: selectedValidClip?.mediaIdentity
        )
    }

    private var _trackOrder by mutableStateOf(listOf("adjustment", "main", "overlay", "effect", "audio", "text"))
    var trackOrder: List<String>
        get() = _trackOrder
        set(value) {
            _trackOrder = value
            hasCustomPerLayerOrder = false
            rebuildLayerOrderFromTrackOrder(value)
        }

    var layerOrder by mutableStateOf(listOf<String>())
    var hasCustomPerLayerOrder by mutableStateOf(false)
    var trackHeightScale by mutableStateOf(1.0f)

    fun toggleTrackHeightScale() {
        trackHeightScale = if (trackHeightScale >= 0.75f) 0.5f else 1.0f
        alertToastMessage = if (trackHeightScale <= 0.6f) "Track height: 50% (Compact)" else "Track height: 100% (Normal)"
        showToastNotification = true
    }

    private fun activeLayerTokensInTrackOrder(order: List<String> = _trackOrder): List<String> {
        val result = mutableListOf<String>()
        for (rawKey in order) {
            when (rawKey.lowercase()) {
                "null_layer" -> if (hasNullLayer) result.add("null_layer")
                "adjustment" -> {
                    adjustmentClips.sortedByDescending { it.laneIndex }.forEach { result.add("clip:${it.id}") }
                }
                "main" -> {
                    if (mainClips.isNotEmpty()) {
                        mainClips.forEach { result.add("clip:${it.id}") }
                    } else if (mainMediaUri != null) {
                        result.add("legacy:main")
                    }
                }
                "overlay" -> {
                    if (overlayClips.isNotEmpty()) {
                        overlayClips.sortedByDescending { it.laneIndex }.forEach { result.add("clip:${it.id}") }
                    } else if (overlayMediaUri != null) {
                        result.add("legacy:overlay")
                    }
                }
                "text" -> {
                    if (textClips.isNotEmpty()) {
                        textClips.sortedByDescending { it.laneIndex }.forEach { result.add("clip:${it.id}") }
                    } else if (hasTextLayer) {
                        result.add("legacy:text")
                    }
                }
                "effect" -> {
                    effectClips.sortedByDescending { it.laneIndex }.forEach { result.add("clip:${it.id}") }
                }
                "audio" -> {
                    audioClips.sortedByDescending { it.laneIndex }.forEach { result.add("clip:${it.id}") }
                }
            }
        }
        if (hasNullLayer && "null_layer" !in result) result.add(0, "null_layer")
        adjustmentClips.sortedByDescending { it.laneIndex }.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        mainClips.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        overlayClips.sortedByDescending { it.laneIndex }.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        textClips.sortedByDescending { it.laneIndex }.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        effectClips.sortedByDescending { it.laneIndex }.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        audioClips.sortedByDescending { it.laneIndex }.forEach { if ("clip:${it.id}" !in result) result.add("clip:${it.id}") }
        return result.distinct()
    }

    fun getOrderedLayerTokens(): List<String> {
        val canonical = activeLayerTokensInTrackOrder(_trackOrder)
        if (!hasCustomPerLayerOrder || layerOrder.isEmpty()) {
            return canonical
        }
        val activeSet = canonical.toSet()
        val kept = layerOrder.filter { it in activeSet }.toMutableList()
        val missing = canonical.filter { it !in kept }
        for (token in missing) {
            val clip = resolveClipByLayerToken(token)
            val tType = clip?.trackType ?: token.removePrefix("legacy:")
            when (tType) {
                "null_layer" -> kept.add(0, token)
                "adjustment", "overlay", "text", "effect" -> {
                    val insertIdx = if (kept.firstOrNull() == "null_layer") 1 else 0
                    kept.add(insertIdx.coerceAtMost(kept.size), token)
                }
                "audio" -> kept.add(token)
                else -> {
                    val firstAudioIdx = kept.indexOfFirst { tok ->
                        val c = resolveClipByLayerToken(tok)
                        c?.trackType == "audio" || tok == "legacy:audio"
                    }
                    if (firstAudioIdx != -1) kept.add(firstAudioIdx, token) else kept.add(token)
                }
            }
        }
        return kept.distinct()
    }

    internal fun rebuildLayerOrderFromTrackOrder(order: List<String> = _trackOrder) {
        layerOrder = activeLayerTokensInTrackOrder(order)
    }

    internal fun ensureTokenInLayerOrder(token: String, trackType: String) {
        hasCustomPerLayerOrder = true
        val current = getOrderedLayerTokens().filterNot {
            it == token || (trackType == "main" && it == "legacy:main") ||
                (trackType == "overlay" && it == "legacy:overlay") ||
                (trackType == "text" && it == "legacy:text")
        }.toMutableList()
        when (trackType.lowercase()) {
            "null_layer" -> current.add(0, token)
            "adjustment", "overlay", "text", "effect" -> {
                val insertIdx = if (current.firstOrNull() == "null_layer") 1 else 0
                current.add(insertIdx.coerceAtMost(current.size), token)
            }
            "audio" -> current.add(token)
            else -> {
                val firstAudioIdx = current.indexOfFirst { tok ->
                    resolveClipByLayerToken(tok)?.trackType == "audio" || tok == "legacy:audio"
                }
                if (firstAudioIdx != -1) current.add(firstAudioIdx, token) else current.add(token)
            }
        }
        layerOrder = current.distinct()
    }

    internal fun replaceTokenInLayerOrder(oldToken: String, newToken: String, trackType: String) {
        val current = getOrderedLayerTokens().toMutableList()
        val idx = current.indexOf(oldToken)
        if (idx != -1) {
            current[idx] = newToken
            hasCustomPerLayerOrder = true
            layerOrder = current.distinct()
        } else {
            ensureTokenInLayerOrder(newToken, trackType)
        }
    }

    internal fun removeTokenFromLayerOrder(token: String) {
        if (layerOrder.contains(token)) {
            layerOrder = layerOrder.filterNot { it == token }
        }
    }

    fun resolveClipByLayerToken(token: String): TimelineClip? {
        if (!token.startsWith("clip:")) return null
        val cid = token.removePrefix("clip:")
        return mainClips.find { it.id == cid }
            ?: overlayClips.find { it.id == cid }
            ?: textClips.find { it.id == cid }
            ?: effectClips.find { it.id == cid }
            ?: adjustmentClips.find { it.id == cid }
            ?: audioClips.find { it.id == cid }
    }

    fun resolveLayerToken(targetClipId: String? = selectedClipId, targetTrackType: String? = selectedTrackType): String? {
        val tokens = getOrderedLayerTokens()
        if (targetClipId != null) {
            val clipToken = "clip:$targetClipId"
            if (clipToken in tokens) return clipToken
        }
        val normType = targetTrackType?.lowercase()
        if (normType == "null_layer" && "null_layer" in tokens) return "null_layer"
        if (normType != null) {
            tokens.firstOrNull { tok ->
                val clip = resolveClipByLayerToken(tok)
                clip?.trackType.equals(normType, ignoreCase = true) || tok == "legacy:$normType"
            }?.let { return it }
        }
        return tokens.firstOrNull()
    }

    fun reorderLayerTokens(newTokens: List<String>) {
        hasCustomPerLayerOrder = true
        layerOrder = newTokens.distinct()
        val derivedTracks = newTokens.mapNotNull { tok ->
            when {
                tok == "null_layer" -> "null_layer"
                tok.startsWith("legacy:") -> tok.removePrefix("legacy:")
                else -> resolveClipByLayerToken(tok)?.trackType
            }
        }
        val mergedTracks = (derivedTracks + _trackOrder).distinct()
        _trackOrder = mergedTracks
    }

    fun swapLayerDown(targetClipId: String? = selectedClipId, targetTrackType: String? = selectedTrackType): Boolean {
        val tokens = getOrderedLayerTokens().toMutableList()
        val targetToken = resolveLayerToken(targetClipId, targetTrackType) ?: return false
        val idx = tokens.indexOf(targetToken)
        if (idx != -1 && idx < tokens.lastIndex) {
            val label = resolveClipByLayerToken(targetToken)?.name ?: (targetTrackType ?: "Layer")
            saveHistorySnapshot("Move Layer Down ($label)")
            val tmp = tokens[idx]
            tokens[idx] = tokens[idx + 1]
            tokens[idx + 1] = tmp
            reorderLayerTokens(tokens)
            notify("Moved $label down")
            return true
        }
        return false
    }

    fun swapLayerUp(targetClipId: String? = selectedClipId, targetTrackType: String? = selectedTrackType): Boolean {
        val tokens = getOrderedLayerTokens().toMutableList()
        val targetToken = resolveLayerToken(targetClipId, targetTrackType) ?: return false
        val idx = tokens.indexOf(targetToken)
        if (idx > 0) {
            val label = resolveClipByLayerToken(targetToken)?.name ?: (targetTrackType ?: "Layer")
            saveHistorySnapshot("Move Layer Up ($label)")
            val tmp = tokens[idx]
            tokens[idx] = tokens[idx - 1]
            tokens[idx - 1] = tmp
            reorderLayerTokens(tokens)
            notify("Moved $label up")
            return true
        }
        return false
    }

    fun swapTrackDown(trackType: String, clipId: String? = null): Boolean {
        val key = trackType.lowercase()
        val matchingClipId = clipId ?: selectedClipId?.takeIf { selectedTrackType.equals(key, ignoreCase = true) }
        if (hasCustomPerLayerOrder || matchingClipId != null) {
            return swapLayerDown(matchingClipId, key)
        }
        val idx = _trackOrder.indexOf(key)
        if (idx != -1 && idx < _trackOrder.size - 1) {
            saveHistorySnapshot("Move Layer Down ($key)")
            val list = _trackOrder.toMutableList()
            val temp = list[idx]
            list[idx] = list[idx + 1]
            list[idx + 1] = temp
            _trackOrder = list
            rebuildLayerOrderFromTrackOrder(list)
            val other = list[idx]
            alertToastMessage = "Moved ${key.uppercase()} down past ${other.uppercase()}"
            showToastNotification = true
            return true
        }
        return false
    }

    fun swapTrackUp(trackType: String, clipId: String? = null): Boolean {
        val key = trackType.lowercase()
        val matchingClipId = clipId ?: selectedClipId?.takeIf { selectedTrackType.equals(key, ignoreCase = true) }
        if (hasCustomPerLayerOrder || matchingClipId != null) {
            return swapLayerUp(matchingClipId, key)
        }
        val idx = _trackOrder.indexOf(key)
        if (idx > 0) {
            saveHistorySnapshot("Move Layer Up ($key)")
            val list = _trackOrder.toMutableList()
            val temp = list[idx]
            list[idx] = list[idx - 1]
            list[idx - 1] = temp
            _trackOrder = list
            rebuildLayerOrderFromTrackOrder(list)
            val other = list[idx]
            alertToastMessage = "Moved ${key.uppercase()} up past ${other.uppercase()}"
            showToastNotification = true
            return true
        }
        return false
    }

    fun renameLayer(trackKey: String, newName: String, clipId: String? = null) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        saveHistorySnapshot("Rename Layer")
        when (trackKey.lowercase()) {
            "main" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "main" } ?: mainClips.firstOrNull()?.id
                mainClips = mainClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
                mainMediaName = cleanName
            }
            "overlay" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "overlay" } ?: overlayClips.firstOrNull()?.id
                overlayClips = overlayClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
                if (overlayClips.size <= 1 || targetId == overlayClips.firstOrNull()?.id) overlayMediaName = cleanName
            }
            "audio" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "audio" } ?: audioClips.firstOrNull()?.id
                audioClips = audioClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
            }
            "text" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "text" } ?: textClips.firstOrNull()?.id
                textClips = textClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
            }
            "effect" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "effect" } ?: effectClips.firstOrNull()?.id
                effectClips = effectClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
            }
            "adjustment" -> {
                val targetId = clipId ?: selectedClipId?.takeIf { selectedTrackType == "adjustment" } ?: adjustmentClips.firstOrNull()?.id
                adjustmentClips = adjustmentClips.map { if (it.id == targetId) it.copy(name = cleanName) else it }
            }
        }
        notify("Layer renamed to '$cleanName'")
    }

    fun deleteTrackLayer(trackKey: String) {
        clearToolSession()
        val key = trackKey.lowercase()
        saveHistorySnapshot("Delete Layer ($key)")
        val deadClips: List<TimelineClip> = when (key) {
            "main" -> mainClips
            "overlay" -> overlayClips
            "audio" -> audioClips
            "text" -> textClips
            "effect" -> effectClips
            "adjustment" -> adjustmentClips
            else -> emptyList()
        }
        val deadIds: Set<String> = deadClips.map { it.id }.toSet()
        if (deadIds.isNotEmpty() || key in listOf("main", "overlay", "audio", "text")) {
            customKeyframesList = customKeyframesList.filterNot { it.clipId in deadIds || (it.clipId == null && it.target.equals(key, true)) }
        }
        if (key in listOf("main", "overlay", "audio")) {
            isPlaying = false
        }
        when (key) {
            "main" -> {
                mainClips = emptyList()
                mainMediaName = null
                mainMediaUri = null
                mainMediaType = "Video"
                resetClipEditsToDefault("main", null)
            }
            "overlay" -> {
                overlayClips = emptyList()
                overlayMediaName = null
                overlayMediaUri = null
                overlayMediaType = "Video"
                resetClipEditsToDefault("overlay", null)
            }
            "audio" -> {
                audioClips = emptyList()
            }
            "text" -> {
                textClips = emptyList()
                hasTextLayer = false
            }
            "effect" -> {
                effectClips = emptyList()
                selectedEffectName = "None"
                selectedFilterName = "None"
                isShakeEffectEnabled = false
                blurEffectAmount = 0f
            }
            "adjustment" -> {
                adjustmentClips = emptyList()
            }
            "null_layer" -> {
                hasNullLayer = false
                customKeyframesList = customKeyframesList.filterNot { it.target == "camera" }
                nullCameraPanX = 0f
                nullCameraPanY = 0f
                nullCameraZoom = 1f
                nullCameraRotation = 0f
                nullCamera3DTilt = 0f
                _trackOrder = _trackOrder.filter { it != "null_layer" }
                removeTokenFromLayerOrder("null_layer")
            }
        }
        deadIds.forEach { removeTokenFromLayerOrder("clip:$it") }
        removeTokenFromLayerOrder("legacy:$key")
        deadClips.forEach { invalidateMediaClipLifecycle(it) }
        if (key in listOf("main", "overlay", "text")) {
            invalidateTrackingSession(clearAllTrackingResults = true)
        }
        hiddenTracks = hiddenTracks - key
        lockedTracks = lockedTracks - key
        if (selectedTrackType == key || selectedClipId in deadIds) {
            selectedTrackType = null
            selectedClipId = null
        }
        if (!hasAnyMedia && !hasNullLayer) {
            currentTimeSecs = 0f
        }
        notify("Removed ${key.uppercase()} layer")
    }

    fun toggleLayerHidden(trackKey: String, clipId: String? = null) {
        val key = trackKey.lowercase()
        if (clipId != null) {
            val targetClip = resolveClipByLayerToken("clip:$clipId")
            val nextHidden = !(targetClip?.isHidden ?: false)
            saveHistorySnapshot(if (nextHidden) "Hide Layer ${targetClip?.name ?: key}" else "Show Layer ${targetClip?.name ?: key}")
            when (key) {
                "main" -> mainClips = mainClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
                "overlay" -> overlayClips = overlayClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
                "audio" -> audioClips = audioClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
                "text" -> textClips = textClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
                "effect" -> effectClips = effectClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
                "adjustment" -> adjustmentClips = adjustmentClips.map { if (it.id == clipId) it.copy(isHidden = nextHidden) else it }
            }
        } else {
            val isCurrentlyHidden = hiddenTracks.contains(key)
            saveHistorySnapshot(if (isCurrentlyHidden) "Show Track $key" else "Hide Track $key")
            val next = hiddenTracks.toMutableSet()
            if (isCurrentlyHidden) next.remove(key) else next.add(key)
            hiddenTracks = next
        }
    }

    fun toggleLayerLocked(trackKey: String, clipId: String? = null) {
        val key = trackKey.lowercase()
        if (clipId != null) {
            val targetClip = resolveClipByLayerToken("clip:$clipId")
            val currentlyLocked = targetClip != null && targetClip.lockState != ClipLockState.UNLOCKED
            val nextLock = if (currentlyLocked) ClipLockState.UNLOCKED else ClipLockState.CANVAS_LOCKED
            saveHistorySnapshot(if (currentlyLocked) "Unlock Layer ${targetClip?.name ?: key}" else "Lock Layer ${targetClip?.name ?: key}")
            when (key) {
                "main" -> mainClips = mainClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
                "overlay" -> overlayClips = overlayClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
                "audio" -> audioClips = audioClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
                "text" -> textClips = textClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
                "effect" -> effectClips = effectClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
                "adjustment" -> adjustmentClips = adjustmentClips.map { if (it.id == clipId) it.copy(lockState = nextLock) else it }
            }
        } else {
            val currentlyLocked = lockedTracks.contains(key)
            saveHistorySnapshot(if (currentlyLocked) "Unlock Track $key" else "Lock Track $key")
            val next = lockedTracks.toMutableSet()
            if (currentlyLocked) next.remove(key) else next.add(key)
            lockedTracks = next
        }
    }

    fun getLayerSummaries(): List<EditorLayerSummary> {
        return getOrderedLayerTokens().mapNotNull { token ->
            when {
                token == "null_layer" -> {
                    if (!hasNullLayer) null else EditorLayerSummary(
                        trackKey = "null_layer",
                        displayName = "3D Null Camera",
                        clipCount = 1,
                        mediaType = "Camera",
                        previewUri = null,
                        isHidden = hiddenTracks.contains("null_layer"),
                        isLocked = lockedTracks.contains("null_layer"),
                        clipId = null,
                        layerToken = "null_layer"
                    )
                }
                token.startsWith("legacy:") -> {
                    val key = token.removePrefix("legacy:")
                    when (key) {
                        "main" -> if (mainMediaUri == null) null else EditorLayerSummary(
                            trackKey = "main",
                            displayName = mainMediaName ?: "Main Video",
                            clipCount = 1,
                            mediaType = mainMediaType,
                            previewUri = mainMediaUri,
                            isHidden = hiddenTracks.contains("main"),
                            isLocked = lockedTracks.contains("main"),
                            clipId = null,
                            layerToken = token
                        )
                        "overlay" -> if (overlayMediaUri == null) null else EditorLayerSummary(
                            trackKey = "overlay",
                            displayName = overlayMediaName ?: "Overlay PIP",
                            clipCount = 1,
                            mediaType = overlayMediaType,
                            previewUri = overlayMediaUri,
                            isHidden = hiddenTracks.contains("overlay"),
                            isLocked = lockedTracks.contains("overlay"),
                            clipId = null,
                            layerToken = token
                        )
                        "text" -> if (!hasTextLayer) null else EditorLayerSummary(
                            trackKey = "text",
                            displayName = textLayerContent.take(24).ifBlank { "Text Layer" },
                            clipCount = 1,
                            mediaType = "Text",
                            previewUri = null,
                            isHidden = hiddenTracks.contains("text"),
                            isLocked = lockedTracks.contains("text"),
                            clipId = null,
                            layerToken = token
                        )
                        else -> null
                    }
                }
                token.startsWith("clip:") -> {
                    val clip = resolveClipByLayerToken(token) ?: return@mapNotNull null
                    val label = if (clip.trackType == "text") {
                        clip.textContent.takeIf { it.isNotBlank() }?.take(24) ?: clip.name
                    } else {
                        clip.name
                    }
                    EditorLayerSummary(
                        trackKey = clip.trackType,
                        displayName = label,
                        clipCount = 1,
                        mediaType = clip.mediaType,
                        previewUri = clip.uri,
                        isHidden = clip.isHidden || hiddenTracks.contains(clip.trackType),
                        isLocked = clip.lockState != ClipLockState.UNLOCKED || lockedTracks.contains(clip.trackType),
                        clipId = clip.id,
                        layerToken = token
                    )
                }
                else -> null
            }
        }
    }

    var alertToastMessage by mutableStateOf("")
    var showToastNotification by mutableStateOf(false)

    fun notify(message: String) {
        alertToastMessage = message
        showToastNotification = true
    }


    fun applyEffectToSelectedLayer(effName: String) {
        saveHistorySnapshot("Apply Effect $effName")
        val targetClip = getSelectedClip()
        if (targetClip != null) {
            updateActiveClip { it.copy(effectName = effName, effectIntensity = 70f) }
            selectedEffectName = effName
            effectIntensity = 70f
            activeEffectAdjustment = effName
            notify("Applied $effName to '${targetClip.name}'")
        } else {
            val newId = java.util.UUID.randomUUID().toString()
            val nextLane = if (effectClips.isEmpty()) 0 else ((effectClips.maxOfOrNull { it.laneIndex } ?: 0) + 1)
            val newEffectClip = TimelineClip(
                id = newId,
                trackType = "effect",
                name = "FX: $effName",
                startSecs = currentTimeSecs,
                durationSecs = 5.0f,
                effectName = effName,
                effectIntensity = 70f,
                mediaType = "Effect",
                colorAccent = androidx.compose.ui.graphics.Color(0xFFF59E0B),
                laneIndex = nextLane
            )
            effectClips = effectClips + newEffectClip
            ensureTokenInLayerOrder("clip:$newId", "effect")
            selectedTrackType = "effect"
            selectedClipId = newId
            selectedEffectName = effName
            effectIntensity = 70f
            activeEffectAdjustment = effName
            notify("Added FX '$effName' Layer")
        }
    }

    fun applyFilterToSelectedLayer(filterName: String) {
        saveHistorySnapshot("Apply Filter $filterName")
        val targetClip = getSelectedClip()
        if (targetClip != null) {
            val newIntensity = if (filterName.equals("None", ignoreCase = true)) 0f else 80f
            updateActiveClip { it.copy(appliedFilter = filterName, filterIntensity = newIntensity) }
            selectedFilterName = filterName
            filterIntensity = newIntensity
            activeFilterAdjustment = if (filterName.equals("None", ignoreCase = true)) null else filterName
            notify("Applied $filterName to '${targetClip.name}'")
        } else {
            val newId = java.util.UUID.randomUUID().toString()
            val nextLane = if (effectClips.isEmpty()) 0 else ((effectClips.maxOfOrNull { it.laneIndex } ?: 0) + 1)
            val newClip = TimelineClip(
                id = newId,
                trackType = "effect",
                name = "Filter: $filterName",
                startSecs = currentTimeSecs,
                durationSecs = 5.0f,
                appliedFilter = filterName,
                filterIntensity = 80f,
                mediaType = "Effect",
                colorAccent = androidx.compose.ui.graphics.Color(0xFFF59E0B),
                laneIndex = nextLane
            )
            effectClips = effectClips + newClip
            ensureTokenInLayerOrder("clip:$newId", "effect")
            selectedTrackType = "effect"
            selectedClipId = newId
            selectedFilterName = filterName
            filterIntensity = 80f
            activeFilterAdjustment = filterName
            notify("Added Filter '$filterName' Layer")
        }
    }

    // History and Undo / Redo stacks
    var undoStack by mutableStateOf(listOf<EditorHistoryState>())
    var redoStack by mutableStateOf(listOf<EditorHistoryState>())

    fun captureCurrentState(actionDesc: String): EditorHistoryState {
        return EditorHistoryState(
            mainClips = mainClips.map { it.copy() },
            audioClips = audioClips.map { it.copy() },
            overlayClips = overlayClips.map { it.copy() },
            textClips = textClips.map { it.copy() },
            effectClips = effectClips.map { it.copy() },
            adjustmentClips = adjustmentClips.map { it.copy() },
            globalColorAdjust = globalColorAdjust,
            mainMediaName = mainMediaName,
            mainMediaUri = mainMediaUri,
            mainMediaType = mainMediaType,
            overlayMediaName = overlayMediaName,
            overlayMediaUri = overlayMediaUri,
            overlayMediaType = overlayMediaType,
            hasTextLayer = hasTextLayer,
            textLayerContent = textLayerContent,
            hasNullLayer = hasNullLayer,
            customKeyframesList = customKeyframesList.toList(),
            selectedClipId = selectedClipId,
            selectedTrackType = selectedTrackType,
            trackOrder = _trackOrder,
            layerOrder = layerOrder,
            hasCustomPerLayerOrder = hasCustomPerLayerOrder,
            lockedTracks = lockedTracks,
            hiddenTracks = hiddenTracks,
            positionX = positionX,
            positionY = positionY,
            positionZRotation = positionZRotation,
            mainMediaScale = mainMediaScale,
            mainMediaOpacity = mainMediaOpacity,
            isMainFlippedH = isMainFlippedH,
            isMainFlippedV = isMainFlippedV,
            overlayPositionX = overlayPositionX,
            overlayPositionY = overlayPositionY,
            overlayScale = overlayScale,
            overlayRotation = overlayRotation,
            overlayOpacity = overlayOpacity,
            isOverlayFlippedH = isOverlayFlippedH,
            isOverlayFlippedV = isOverlayFlippedV,
            anchorPointX = anchorPointX,
            anchorPointY = anchorPointY,
            cropLeft = cropLeft,
            cropTop = cropTop,
            cropRight = cropRight,
            cropBottom = cropBottom,
            isCircleCrop = isCircleCrop,
            circleCenterX = circleCenterX,
            circleCenterY = circleCenterY,
            circleSizePct = circleSizePct,
            activeCropPreset = activeCropPreset,
            overlayCropLeft = overlayCropLeft,
            overlayCropTop = overlayCropTop,
            overlayCropRight = overlayCropRight,
            overlayCropBottom = overlayCropBottom,
            isOverlayCircleCrop = isOverlayCircleCrop,
            overlayCircleCenterX = overlayCircleCenterX,
            overlayCircleCenterY = overlayCircleCenterY,
            overlayCircleSizePct = overlayCircleSizePct,
            overlayCropPreset = overlayCropPreset,
            speedMultiplier = speedMultiplier,
            speedCurveType = speedCurveType,
            selectedFilterName = selectedFilterName,
            filterIntensity = filterIntensity,
            selectedEffectName = selectedEffectName,
            effectIntensity = effectIntensity,
            colorBrightnessValue = colorBrightnessValue,
            colorContrastValue = colorContrastValue,
            colorSaturationValue = colorSaturationValue,
            imageSharpnessValue = imageSharpnessValue,
            chromaKeyEnabled = chromaKeyEnabled,
            chromaKeyColor = chromaKeyColor,
            chromaCustomColorArgb = chromaCustomColor.toArgb(),
            chromaKeyThreshold = chromaKeyThreshold,
            chromaKeyFeather = chromaKeyFeather,
            chromaKeySpill = chromaKeySpill,
            aiCutoutEnabled = aiCutoutEnabled,
            aiCutoutFeather = aiCutoutFeather,
            aiCutoutObjectAdjust = aiCutoutObjectAdjust,
            aiCutoutTargetMode = aiCutoutTargetMode,
            aiCutoutActionMode = aiCutoutActionMode,
            aiCutoutEngine = aiCutoutEngine,
            aiCutoutAnchorX = aiCutoutAnchorX,
            aiCutoutAnchorY = aiCutoutAnchorY,
            aiCutoutCustomPoints = aiCutoutCustomPoints.toList(),
            masterVolume = masterVolume,
            isMasterMuted = isMasterMuted,
            mainTrackVolume = mainTrackVolume,
            audioTrackVolume = audioTrackVolume,
            overlayTrackVolume = overlayTrackVolume,
            audioDuckingEnabled = audioDuckingEnabled,
            noiseReductionEnabled = noiseReductionEnabled,
            motionBlurEnabled = motionBlurEnabled,
            motionBlurAmount = motionBlurAmount,
            motionBlurAngle = motionBlurAngle,
            currentRatio = currentRatio,
            maskShape = maskShape,
            maskSize = maskSize,
            maskFeather = maskFeather,
            maskRotation = maskRotation,
            isMaskInverted = isMaskInverted,
            overlayBlendMode = overlayBlendMode,
            isShakeEffectEnabled = isShakeEffectEnabled,
            shakeIntensity = shakeIntensity,
            shakeSpeed = shakeSpeed,
            shakeType = shakeType,
            blurEffectAmount = blurEffectAmount,
            nullCameraPanX = nullCameraPanX,
            nullCameraPanY = nullCameraPanY,
            nullCameraZoom = nullCameraZoom,
            nullCameraRotation = nullCameraRotation,
            nullCamera3DTilt = nullCamera3DTilt,
            actionDescription = actionDesc
        )
    }

    fun applyState(state: EditorHistoryState) {
        cancelCutoutWorkForMediaChange("applyState")
        mainClips = state.mainClips.map { it.copy() }
        audioClips = state.audioClips.map { it.copy() }
        overlayClips = state.overlayClips.map { it.copy() }
        textClips = state.textClips.map { it.copy() }
        effectClips = state.effectClips.map { it.copy() }
        adjustmentClips = state.adjustmentClips.map { it.copy() }
        globalColorAdjust = state.globalColorAdjust
        mainMediaName = state.mainMediaName
        mainMediaUri = state.mainMediaUri
        mainMediaType = state.mainMediaType
        overlayMediaName = state.overlayMediaName
        overlayMediaUri = state.overlayMediaUri
        overlayMediaType = state.overlayMediaType
        hasTextLayer = state.hasTextLayer
        textLayerContent = state.textLayerContent
        hasNullLayer = state.hasNullLayer
        customKeyframesList = state.customKeyframesList.toList()
        selectedClipId = state.selectedClipId
        selectedTrackType = state.selectedTrackType
        _trackOrder = state.trackOrder
        layerOrder = state.layerOrder
        hasCustomPerLayerOrder = state.hasCustomPerLayerOrder
        lockedTracks = state.lockedTracks
        hiddenTracks = state.hiddenTracks
        positionX = state.positionX
        positionY = state.positionY
        positionZRotation = state.positionZRotation
        mainMediaScale = state.mainMediaScale
        mainMediaOpacity = state.mainMediaOpacity
        isMainFlippedH = state.isMainFlippedH
        isMainFlippedV = state.isMainFlippedV
        overlayPositionX = state.overlayPositionX
        overlayPositionY = state.overlayPositionY
        overlayScale = state.overlayScale
        overlayRotation = state.overlayRotation
        overlayOpacity = state.overlayOpacity
        isOverlayFlippedH = state.isOverlayFlippedH
        isOverlayFlippedV = state.isOverlayFlippedV
        anchorPointX = state.anchorPointX
        anchorPointY = state.anchorPointY
        cropLeft = state.cropLeft
        cropTop = state.cropTop
        cropRight = state.cropRight
        cropBottom = state.cropBottom
        isCircleCrop = state.isCircleCrop
        circleCenterX = state.circleCenterX
        circleCenterY = state.circleCenterY
        circleSizePct = state.circleSizePct
        activeCropPreset = state.activeCropPreset
        overlayCropLeft = state.overlayCropLeft
        overlayCropTop = state.overlayCropTop
        overlayCropRight = state.overlayCropRight
        overlayCropBottom = state.overlayCropBottom
        isOverlayCircleCrop = state.isOverlayCircleCrop
        overlayCircleCenterX = state.overlayCircleCenterX
        overlayCircleCenterY = state.overlayCircleCenterY
        overlayCircleSizePct = state.overlayCircleSizePct
        overlayCropPreset = state.overlayCropPreset
        speedMultiplier = state.speedMultiplier
        speedCurveType = state.speedCurveType
        selectedFilterName = state.selectedFilterName
        filterIntensity = state.filterIntensity
        selectedEffectName = state.selectedEffectName
        effectIntensity = state.effectIntensity
        colorBrightnessValue = state.colorBrightnessValue
        colorContrastValue = state.colorContrastValue
        colorSaturationValue = state.colorSaturationValue
        imageSharpnessValue = state.imageSharpnessValue
        chromaKeyEnabled = state.chromaKeyEnabled
        chromaKeyColor = state.chromaKeyColor
        chromaCustomColor = androidx.compose.ui.graphics.Color(state.chromaCustomColorArgb)
        chromaKeyThreshold = state.chromaKeyThreshold
        chromaKeyFeather = state.chromaKeyFeather
        chromaKeySpill = state.chromaKeySpill
        aiCutoutEnabled = state.aiCutoutEnabled
        aiCutoutFeather = state.aiCutoutFeather
        aiCutoutObjectAdjust = state.aiCutoutObjectAdjust
        aiCutoutTargetMode = state.aiCutoutTargetMode
        aiCutoutActionMode = state.aiCutoutActionMode
        aiCutoutEngine = state.aiCutoutEngine
        aiCutoutAnchorX = state.aiCutoutAnchorX
        aiCutoutAnchorY = state.aiCutoutAnchorY
        aiCutoutCustomPoints = state.aiCutoutCustomPoints.toList()
        masterVolume = state.masterVolume
        isMasterMuted = state.isMasterMuted
        mainTrackVolume = state.mainTrackVolume
        audioTrackVolume = state.audioTrackVolume
        overlayTrackVolume = state.overlayTrackVolume
        audioDuckingEnabled = state.audioDuckingEnabled
        noiseReductionEnabled = state.noiseReductionEnabled
        motionBlurEnabled = state.motionBlurEnabled
        motionBlurAmount = state.motionBlurAmount
        motionBlurAngle = state.motionBlurAngle
        currentRatio = state.currentRatio
        maskShape = state.maskShape
        maskSize = state.maskSize
        maskFeather = state.maskFeather
        maskRotation = state.maskRotation
        isMaskInverted = state.isMaskInverted
        overlayBlendMode = state.overlayBlendMode
        isShakeEffectEnabled = state.isShakeEffectEnabled
        shakeIntensity = state.shakeIntensity
        shakeSpeed = state.shakeSpeed
        shakeType = state.shakeType
        blurEffectAmount = state.blurEffectAmount
        nullCameraPanX = state.nullCameraPanX
        nullCameraPanY = state.nullCameraPanY
        nullCameraZoom = state.nullCameraZoom
        nullCameraRotation = state.nullCameraRotation
        nullCamera3DTilt = state.nullCamera3DTilt
        val liveClips = mainClips + overlayClips + audioClips + textClips + effectClips + adjustmentClips
        deletedClipIds.removeAll(liveClips.map { it.id }.toSet())
        deletedMediaIdentities.removeAll(liveClips.map { it.mediaIdentity }.toSet())
        if (isChromaBaking) {
            val bakingClip = liveClips.find { it.id == activeChromaBakeClipId }
            val expectedSig = bakingClip?.let { getChromaSignatureForClip(it, it.id == getActiveVisualClipForCutoutChroma()?.id) }
            if (bakingClip == null || expectedSig != activeChromaBakeSignature) {
                cancelChromaKeyBake(deleteCachedFrames = false)
            }
        }
        if (isCutoutBaking) {
            val bakingClip = liveClips.find { it.id == activeCutoutBakeClipId }
            val expectedSig = bakingClip?.let { getCutoutSignatureForClip(it, it.id == getActiveVisualClipForCutoutChroma()?.id) }
            if (bakingClip == null || expectedSig != activeCutoutBakeSignature) {
                cancelCutoutBake(deleteCachedFrames = false)
            }
        }
        invalidateTrackingSession(clearAllTrackingResults = false)
    }

    fun saveHistorySnapshot(actionDesc: String) {
        if (isInToolSession("Crop")) return
        val snapshot = captureCurrentState(actionDesc)
        undoStack = (undoStack + snapshot).takeLast(40)
        redoStack = emptyList()
    }

    fun performUndo() {
        if (undoStack.isNotEmpty()) {
            clearToolSession()
            val currentSnapshot = captureCurrentState("Current State")
            val lastState = undoStack.last()
            undoStack = undoStack.dropLast(1)
            redoStack = (redoStack + currentSnapshot).takeLast(40)
            applyState(lastState)
            notify("Undone: ${lastState.actionDescription}")
        } else {
            notify("Nothing to undo")
        }
    }

    fun performRedo() {
        if (redoStack.isNotEmpty()) {
            clearToolSession()
            val currentSnapshot = captureCurrentState("Current State")
            val nextState = redoStack.last()
            redoStack = redoStack.dropLast(1)
            undoStack = (undoStack + currentSnapshot).takeLast(40)
            applyState(nextState)
            notify("Redone: ${nextState.actionDescription}")
        } else {
            notify("Nothing to redo")
        }
    }

    fun getClipAtCurrentTime(trackType: String): TimelineClip? {
        val list = when (trackType.lowercase()) {
            "main" -> mainClips
            "overlay" -> overlayClips
            "audio" -> audioClips
            "text" -> textClips
            else -> emptyList()
        }
        return list.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= (it.startSecs + it.durationSecs) }
    }

    fun getActiveMainClip(): TimelineClip? {
        if (selectedTrackType == "main" && selectedClipId != null) {
            val selectedAtPlayhead = mainClips.find {
                it.id == selectedClipId && currentTimeSecs >= it.startSecs - 0.02f && currentTimeSecs <= (it.startSecs + it.durationSecs + 0.02f)
            }
            if (selectedAtPlayhead != null) return selectedAtPlayhead
        }
        val atPlayhead = mainClips.find { currentTimeSecs >= it.startSecs - 0.02f && currentTimeSecs <= (it.startSecs + it.durationSecs + 0.02f) }
        if (atPlayhead != null) return atPlayhead

        // Only preview during active manual dragging
        if (activeDraggingClipId != null && selectedTrackType == "main") {
            return mainClips.find { it.id == activeDraggingClipId }
        }
        return null
    }

    fun getActiveOverlayClip(): TimelineClip? {
        if (selectedTrackType == "overlay" && selectedClipId != null) {
            val selected = overlayClips.find { it.id == selectedClipId }
            if (selected != null) return selected
        }
        val atPlayhead = overlayClips.find { currentTimeSecs >= it.startSecs - 0.02f && currentTimeSecs <= (it.startSecs + it.durationSecs + 0.02f) }
        if (atPlayhead != null) return atPlayhead

        // Only preview during active manual dragging
        if (activeDraggingClipId != null && selectedTrackType == "overlay") {
            return overlayClips.find { it.id == activeDraggingClipId }
        }

        // When overlay track is selected, show selected or first clip
        if (selectedTrackType == "overlay") {
            val selected = if (selectedClipId != null) overlayClips.find { it.id == selectedClipId } else null
            if (selected != null) return selected
            if (overlayClips.isNotEmpty()) return overlayClips.first()
        }

        // Fallback to nearest overlay clip so canvas does not glitch or blank out
        return overlayClips.minByOrNull { kotlin.math.abs(it.startSecs - currentTimeSecs) } ?: overlayClips.firstOrNull()
    }

    fun getAllActiveOverlayClips(): List<TimelineClip> {
        val atPlayhead = overlayClips.filter { currentTimeSecs >= it.startSecs - 0.02f && currentTimeSecs <= (it.startSecs + it.durationSecs + 0.02f) }
        if (atPlayhead.isNotEmpty()) return atPlayhead

        if (activeDraggingClipId != null && selectedTrackType == "overlay") {
            val draggingClip = overlayClips.find { it.id == activeDraggingClipId }
            if (draggingClip != null) return listOf(draggingClip)
        }

        if (selectedTrackType == "overlay") {
            val selected = if (selectedClipId != null) overlayClips.find { it.id == selectedClipId } else null
            if (selected != null) return listOf(selected)
            if (overlayClips.isNotEmpty()) return listOf(overlayClips.first())
        }

        if (overlayClips.isNotEmpty()) {
            val nearest = overlayClips.minByOrNull { kotlin.math.abs(it.startSecs - currentTimeSecs) }
            if (nearest != null) return listOf(nearest)
        }
        return emptyList()
    }

    fun hasKeyframeAt(target: String?, clipId: String?, timeSecs: Float, threshold: Float = 0.02f): Boolean {
        val effTarget = (target ?: "main").lowercase()
        val effClipId = clipId ?: getActiveTargetClip()?.id
        if (effTarget == "null_layer" || effTarget == "camera") {
            return customKeyframesList.any { it.target == "camera" && kotlin.math.abs(it.timeSecs - timeSecs) <= 0.05f }
        }
        return customKeyframesList.any { kf ->
            belongPredicate(kf, effTarget, effClipId) && kotlin.math.abs(kf.timeSecs - timeSecs) <= threshold
        }
    }

    fun jumpToPreviousKeyframe() {
        val target = selectedTrackType ?: "main"
        val clipId = selectedClipId ?: getActiveTargetClip()?.id
        val relevantKeyframes = customKeyframesList.filter { kf ->
            belongPredicate(kf, target, clipId)
        }.map { it.timeSecs }

        val clipBoundaries = getSelectedClip()?.let { listOf(it.startSecs, it.startSecs + it.durationSecs) } ?: emptyList()
        val allPoints = (relevantKeyframes + clipBoundaries + checkpoints).filter { it < currentTimeSecs - 0.02f }.sorted()

        if (allPoints.isNotEmpty()) {
            val targetSecs = allPoints.last().coerceAtLeast(0f)
            currentTimeSecs = targetSecs
            notify("< Jumped to 00:${String.format(java.util.Locale.US, "%05.2f", targetSecs)}s")
        } else {
            notify("No previous point")
        }
    }

    fun jumpToNextKeyframe() {
        val target = selectedTrackType ?: "main"
        val clipId = selectedClipId ?: getActiveTargetClip()?.id
        val relevantKeyframes = customKeyframesList.filter { kf ->
            belongPredicate(kf, target, clipId)
        }.map { it.timeSecs }

        val clipBoundaries = getSelectedClip()?.let { listOf(it.startSecs, it.startSecs + it.durationSecs) } ?: emptyList()
        val allPoints = (relevantKeyframes + clipBoundaries + checkpoints).filter { it > currentTimeSecs + 0.02f }.sorted()

        if (allPoints.isNotEmpty()) {
            val targetSecs = allPoints.first().coerceAtLeast(0f)
            currentTimeSecs = targetSecs
            notify("> Jumped to 00:${String.format(java.util.Locale.US, "%05.2f", targetSecs)}s")
        } else {
            notify("No next point")
        }
    }

    private fun isDenseKeyframeTrack(kfs: List<CustomKeyframe>): Boolean {
        if (kfs.size <= 3 || kfs.none { !it.isManual }) return false
        val totalSpan = kfs.last().timeSecs - kfs.first().timeSecs
        if (totalSpan <= 0.001f) return true
        val avgDt = totalSpan / (kfs.size - 1).coerceAtLeast(1)
        return avgDt <= 0.085f
    }

    private fun interpolateByAnchors(sorted: List<CustomKeyframe>, anchorIndices: List<Int>, extractor: (CustomKeyframe) -> Float): FloatArray {
        val out = FloatArray(sorted.size) { extractor(sorted[it]) }
        if (anchorIndices.isEmpty()) return out
        val firstAnchorIdx = anchorIndices.first()
        val firstVal = extractor(sorted[firstAnchorIdx])
        for (i in 0..firstAnchorIdx) {
            out[i] = firstVal
        }
        for (a in 0 until anchorIndices.size - 1) {
            val i0 = anchorIndices[a]
            val i1 = anchorIndices[a + 1]
            val t0 = sorted[i0].timeSecs
            val t1 = sorted[i1].timeSecs
            val v0 = extractor(sorted[i0])
            val v1 = extractor(sorted[i1])
            val span = (t1 - t0).coerceAtLeast(0.0001f)
            for (i in i0..i1) {
                val p = ((sorted[i].timeSecs - t0) / span).coerceIn(0f, 1f)
                out[i] = v0 + (v1 - v0) * p
            }
        }
        val lastAnchorIdx = anchorIndices.last()
        val lastVal = extractor(sorted[lastAnchorIdx])
        for (i in lastAnchorIdx until sorted.size) {
            out[i] = lastVal
        }
        return out
    }

    private fun belongPredicate(kf: CustomKeyframe, effectiveTarget: String, effectiveClipId: String?): Boolean {
        if (effectiveTarget.lowercase() == "null_layer" || effectiveTarget.lowercase() == "camera") return kf.target == "camera"
        val trackList = when (effectiveTarget.lowercase()) {
            "main" -> mainClips
            "overlay" -> overlayClips
            "text" -> textClips
            "audio" -> audioClips
            "effect" -> effectClips
            "adjustment" -> adjustmentClips
            else -> emptyList()
        }
        return if (effectiveClipId != null) {
            if (kf.clipId != null) {
                kf.clipId == effectiveClipId
            } else {
                trackList.size <= 1 && kf.target.equals(effectiveTarget, ignoreCase = true)
            }
        } else {
            kf.target.equals(effectiveTarget, ignoreCase = true)
        }
    }

    private val lastLiveTransformSnapshot = mutableMapOf<String, TransformValues>()

    private fun readRawLiveTransform(effectiveTarget: String, effectiveClipId: String?): TransformValues {
        return when (effectiveTarget.lowercase()) {
            "main" -> TransformValues(
                positionX,
                positionY,
                mainMediaScale.coerceIn(0.1f, 10f),
                positionZRotation,
                mainMediaOpacity.coerceIn(0.05f, 1f)
            )
            "overlay" -> TransformValues(
                overlayPositionX,
                overlayPositionY,
                overlayScale.coerceIn(0.1f, 10f),
                overlayRotation,
                overlayOpacity.coerceIn(0.05f, 1f)
            )
            "text" -> {
                val clip = textClips.find { it.id == effectiveClipId }
                TransformValues(
                    clip?.posX ?: 0f,
                    clip?.posY ?: 0f,
                    (clip?.scale ?: 1f).coerceIn(0.1f, 10f),
                    clip?.rotation ?: 0f,
                    (clip?.opacity ?: 1f).coerceIn(0.05f, 1f)
                )
            }
            else -> TransformValues(0f, 0f, 1f, 0f, 1f)
        }
    }

    private fun recordLiveTransformSnapshot(effectiveTarget: String, effectiveClipId: String?) {
        val key = "${effectiveTarget.lowercase()}:${effectiveClipId ?: ""}"
        lastLiveTransformSnapshot[key] = readRawLiveTransform(effectiveTarget, effectiveClipId)
    }

    private fun resolveNewKeyframeTransform(
        effectiveTarget: String,
        effectiveClipId: String?,
        evaluated: TransformValues
    ): TransformValues {
        val existingForClip = customKeyframesList.filter { belongPredicate(it, effectiveTarget, effectiveClipId) }
        val live = readRawLiveTransform(effectiveTarget, effectiveClipId)
        if (existingForClip.isEmpty()) {
            return TransformValues(
                x = if (kotlin.math.abs(live.x) > 0.001f) live.x else evaluated.x,
                y = if (kotlin.math.abs(live.y) > 0.001f) live.y else evaluated.y,
                scale = if (kotlin.math.abs(live.scale - 1f) > 0.0005f) live.scale else evaluated.scale,
                rotation = if (kotlin.math.abs(live.rotation) > 0.001f) live.rotation else evaluated.rotation,
                opacity = if (kotlin.math.abs(live.opacity - 1f) > 0.0005f) live.opacity else evaluated.opacity
            )
        }
        val snapKey = "${effectiveTarget.lowercase()}:${effectiveClipId ?: ""}"
        val prev = lastLiveTransformSnapshot[snapKey]
        val useLiveX = if (prev != null) kotlin.math.abs(live.x - prev.x) > 0.001f else kotlin.math.abs(live.x) > 0.001f
        val useLiveY = if (prev != null) kotlin.math.abs(live.y - prev.y) > 0.001f else kotlin.math.abs(live.y) > 0.001f
        val useLiveScale = if (prev != null) kotlin.math.abs(live.scale - prev.scale) > 0.0005f else kotlin.math.abs(live.scale - 1f) > 0.0005f
        val useLiveRot = if (prev != null) kotlin.math.abs(live.rotation - prev.rotation) > 0.001f else kotlin.math.abs(live.rotation) > 0.001f
        val useLiveOp = if (prev != null) kotlin.math.abs(live.opacity - prev.opacity) > 0.0005f else kotlin.math.abs(live.opacity - 1f) > 0.0005f
        return TransformValues(
            x = if (useLiveX) live.x else evaluated.x,
            y = if (useLiveY) live.y else evaluated.y,
            scale = (if (useLiveScale) live.scale else evaluated.scale).coerceIn(0.1f, 10f),
            rotation = if (useLiveRot) live.rotation else evaluated.rotation,
            opacity = (if (useLiveOp) live.opacity else evaluated.opacity).coerceIn(0.05f, 1f)
        )
    }

    fun toggleOrUpdateKeyframe(target: String, clipId: String?) {
        val currentClip = getActiveTargetClip()
        val effectiveClipId = clipId ?: currentClip?.id
        val effectiveTarget = target.lowercase()

        if (effectiveTarget == "camera" || effectiveTarget == "null_layer" || selectedTrackType == "null_layer") {
            if (!hasNullLayer || removeCameraKeyAtPlayhead()) return
            saveHistorySnapshot("Add Camera Keyframe")
            val pose = cameraNow().copy(timeSecs = currentTimeSecs, clipId = null, isManual = true)
            customKeyframesList = (customKeyframesList + pose).sortedBy { it.timeSecs }
            notify("Camera keyframe added")
            return
        }

        // Captures modified live transform edits cleanly at 0.05s+ steps, or pins evaluated curve when untouched
        val currentTransform = when (effectiveTarget) {
            "main" -> {
                val t = resolveNewKeyframeTransform("main", effectiveClipId, computeMainTransforms(effectiveClipId))
                CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "main",
                    clipId = effectiveClipId,
                    posX = t.x,
                    posY = t.y,
                    scale = t.scale.coerceIn(0.1f, 10f),
                    rotation = t.rotation,
                    opacity = t.opacity.coerceIn(0.05f, 1f),
                    volume = mainTrackVolume,
                    isManual = true,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
            }
            "overlay" -> {
                val t = resolveNewKeyframeTransform("overlay", effectiveClipId, computeOverlayTransforms(effectiveClipId))
                CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "overlay",
                    clipId = effectiveClipId,
                    posX = t.x,
                    posY = t.y,
                    scale = t.scale.coerceIn(0.1f, 10f),
                    rotation = t.rotation,
                    opacity = t.opacity.coerceIn(0.05f, 1f),
                    volume = overlayTrackVolume,
                    isManual = true,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
            }
            "text" -> {
                val clip = textClips.find { it.id == effectiveClipId } ?: currentClip
                val evalT = if (clip != null) computeTextTransforms(clip) else TransformValues(0f, 0f, 1f, 0f, 1f)
                val t = resolveNewKeyframeTransform("text", effectiveClipId, evalT)
                CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "text",
                    clipId = effectiveClipId,
                    posX = t.x,
                    posY = t.y,
                    scale = t.scale.coerceIn(0.1f, 10f),
                    rotation = t.rotation,
                    opacity = t.opacity.coerceIn(0.05f, 1f),
                    volume = 1f,
                    isManual = true,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
            }
            "audio" -> {
                val clip = audioClips.find { it.id == effectiveClipId } ?: currentClip
                CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "audio",
                    clipId = effectiveClipId,
                    posX = 0f,
                    posY = 0f,
                    scale = 1f,
                    rotation = 0f,
                    opacity = 1f,
                    volume = clip?.volume ?: audioTrackVolume,
                    isManual = true
                )
            }
            else -> {
                val t = resolveNewKeyframeTransform(effectiveTarget, effectiveClipId, computeMainTransforms(effectiveClipId))
                CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = effectiveTarget,
                    clipId = effectiveClipId,
                    posX = t.x,
                    posY = t.y,
                    scale = t.scale.coerceIn(0.1f, 10f),
                    rotation = t.rotation,
                    opacity = t.opacity.coerceIn(0.05f, 1f),
                    volume = 1f,
                    isManual = true,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
            }
        }

        val trackKfs = customKeyframesList.filter { belongPredicate(it, effectiveTarget, effectiveClipId) }.sortedBy { it.timeSecs }
        val isDense = isDenseKeyframeTrack(trackKfs)

        val existingIndex = customKeyframesList.indexOfFirst { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId) && kotlin.math.abs(kf.timeSecs - currentTimeSecs) <= 0.02f
        }

        if (existingIndex != -1) {
            val existing = customKeyframesList[existingIndex]
            if (isDense && !existing.isScaleAnchor) {
                saveHistorySnapshot("Pin Zoom Keyframe")
                val list = customKeyframesList.toMutableList()
                list[existingIndex] = existing.copy(
                    isManual = true,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
                customKeyframesList = list
                notify("Zoom keyframe pinned at 00:${String.format(java.util.Locale.US, "%05.2f", currentTimeSecs)}s")
            } else {
                saveHistorySnapshot("Remove Keyframe")
                val list = customKeyframesList.toMutableList()
                if (isDense) {
                    list[existingIndex] = existing.copy(isScaleAnchor = false, isRotationAnchor = false, isOpacityAnchor = false)
                    val belongSorted = list.filter { belongPredicate(it, effectiveTarget, effectiveClipId) }.sortedBy { it.timeSecs }
                    val scaleAnchors = belongSorted.indices.filter { belongSorted[it].isScaleAnchor }
                    if (scaleAnchors.isNotEmpty()) {
                        val interpScales = interpolateByAnchors(belongSorted, scaleAnchors) { it.scale }
                        val reinterpolated = belongSorted.mapIndexed { idx, kf -> kf.copy(scale = interpScales[idx]) }
                        val untouched = list.filterNot { belongPredicate(it, effectiveTarget, effectiveClipId) }
                        customKeyframesList = (untouched + reinterpolated).sortedBy { it.timeSecs }
                    } else {
                        customKeyframesList = list
                    }
                } else {
                    list.removeAt(existingIndex)
                    customKeyframesList = list
                }
                notify("Keyframe removed at 00:${String.format(java.util.Locale.US, "%05.2f", currentTimeSecs)}s")
            }
        } else {
            saveHistorySnapshot("Add Keyframe")
            if (selectedTrackType == null) {
                selectedTrackType = effectiveTarget
            }
            if (selectedClipId == null && effectiveClipId != null) {
                selectedClipId = effectiveClipId
            }
            val list = customKeyframesList.toMutableList()
            list.add(currentTransform)
            customKeyframesList = list.sortedBy { it.timeSecs }
            recordLiveTransformSnapshot(effectiveTarget, effectiveClipId)
            notify("Keyframe added at 00:${String.format(java.util.Locale.US, "%05.2f", currentTimeSecs)}s for ${effectiveTarget.uppercase()}")
        }
    }

    fun syncKeyframeIfPresent(target: String, clipId: String? = null, changedProperty: String = "all") {
        val effectiveClipId = clipId ?: getActiveTargetClip()?.id
        val effectiveTarget = target.lowercase()
        recordLiveTransformSnapshot(effectiveTarget, effectiveClipId)

        val trackKfs = customKeyframesList.filter { belongPredicate(it, effectiveTarget, effectiveClipId) }.sortedBy { it.timeSecs }
        val hasAnyKeyframe = trackKfs.isNotEmpty()
        val isDense = isDenseKeyframeTrack(trackKfs)

        val nearestIdxInTrack = if (trackKfs.isNotEmpty()) {
            trackKfs.indices.minByOrNull { kotlin.math.abs(trackKfs[it].timeSecs - currentTimeSecs) } ?: -1
        } else -1
        val nearestMatchValid = nearestIdxInTrack != -1 && kotlin.math.abs(trackKfs[nearestIdxInTrack].timeSecs - currentTimeSecs) <= 0.02f

        if (isDense && effectiveTarget in listOf("main", "overlay", "text")) {
            val (curX, curY, curScale, curRot, curOpacity) = when (effectiveTarget) {
                "overlay" -> TransformValues(overlayPositionX, overlayPositionY, overlayScale.coerceIn(0.1f, 10f), overlayRotation, overlayOpacity.coerceIn(0.05f, 1f))
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId }
                    TransformValues(clip?.posX ?: 0f, clip?.posY ?: 0f, (clip?.scale ?: 1f).coerceIn(0.1f, 10f), clip?.rotation ?: 0f, (clip?.opacity ?: 1f).coerceIn(0.05f, 1f))
                }
                else -> TransformValues(positionX, positionY, mainMediaScale.coerceIn(0.1f, 10f), positionZRotation, mainMediaOpacity.coerceIn(0.05f, 1f))
            }

            val anchorIdx = if (nearestIdxInTrack != -1) nearestIdxInTrack else trackKfs.lastIndex
            val oldKf = trackKfs[anchorIdx]
            val editPos = changedProperty == "position" || changedProperty == "all" ||
                (changedProperty == "transform" && (kotlin.math.abs(curX - oldKf.posX) > 0.01f || kotlin.math.abs(curY - oldKf.posY) > 0.01f))
            val editScale = changedProperty == "scale" || changedProperty == "all" ||
                (changedProperty == "transform" && kotlin.math.abs(curScale - oldKf.scale) > 0.001f)
            val editRot = changedProperty == "rotation" || changedProperty == "all" ||
                (changedProperty == "transform" && kotlin.math.abs(curRot - oldKf.rotation) > 0.01f)
            val editOpacity = changedProperty == "opacity" || changedProperty == "all"

            val mutableTrack = trackKfs.toMutableList()

            // If user edits scale/rotation/opacity after the start of a dense tracked clip without an earlier anchor yet,
            // anchor frame 0 at its existing value so animation ramps smoothly from t0 -> currentTimeSecs across every frame.
            if (editScale && mutableTrack.none { it.isScaleAnchor } && anchorIdx > 0 &&
                currentTimeSecs > mutableTrack.first().timeSecs + 0.12f &&
                kotlin.math.abs(curScale - mutableTrack.first().scale) > 0.001f
            ) {
                mutableTrack[0] = mutableTrack[0].copy(isScaleAnchor = true)
            }
            if (editRot && mutableTrack.none { it.isRotationAnchor } && anchorIdx > 0 &&
                currentTimeSecs > mutableTrack.first().timeSecs + 0.12f &&
                kotlin.math.abs(curRot - mutableTrack.first().rotation) > 0.01f
            ) {
                mutableTrack[0] = mutableTrack[0].copy(isRotationAnchor = true)
            }
            if (editOpacity && mutableTrack.none { it.isOpacityAnchor } && anchorIdx > 0 &&
                currentTimeSecs > mutableTrack.first().timeSecs + 0.12f &&
                kotlin.math.abs(curOpacity - mutableTrack.first().opacity) > 0.01f
            ) {
                mutableTrack[0] = mutableTrack[0].copy(isOpacityAnchor = true)
            }

            mutableTrack[anchorIdx] = mutableTrack[anchorIdx].copy(
                posX = if (editPos) curX else mutableTrack[anchorIdx].posX,
                posY = if (editPos) curY else mutableTrack[anchorIdx].posY,
                scale = if (editScale) curScale else mutableTrack[anchorIdx].scale,
                rotation = if (editRot) curRot else mutableTrack[anchorIdx].rotation,
                opacity = if (editOpacity) curOpacity else mutableTrack[anchorIdx].opacity,
                isScaleAnchor = mutableTrack[anchorIdx].isScaleAnchor || editScale,
                isRotationAnchor = mutableTrack[anchorIdx].isRotationAnchor || editRot,
                isOpacityAnchor = mutableTrack[anchorIdx].isOpacityAnchor || editOpacity
            )

            val scaleAnchors = mutableTrack.indices.filter { mutableTrack[it].isScaleAnchor }
            val interpScales = if (editScale && scaleAnchors.isNotEmpty()) {
                interpolateByAnchors(mutableTrack, scaleAnchors) { it.scale }
            } else null

            val rotAnchors = mutableTrack.indices.filter { mutableTrack[it].isRotationAnchor }
            val interpRots = if (editRot && rotAnchors.isNotEmpty()) {
                interpolateByAnchors(mutableTrack, rotAnchors) { it.rotation }
            } else null

            val opAnchors = mutableTrack.indices.filter { mutableTrack[it].isOpacityAnchor }
            val interpOps = if (editOpacity && opAnchors.isNotEmpty()) {
                interpolateByAnchors(mutableTrack, opAnchors) { it.opacity }
            } else null

            val propagated = mutableTrack.mapIndexed { idx, kf ->
                kf.copy(
                    scale = interpScales?.get(idx)?.coerceIn(0.1f, 10f) ?: kf.scale,
                    rotation = interpRots?.get(idx) ?: kf.rotation,
                    opacity = interpOps?.get(idx)?.coerceIn(0.05f, 1f) ?: kf.opacity
                )
            }
            val untouched = customKeyframesList.filterNot { belongPredicate(it, effectiveTarget, effectiveClipId) }
            customKeyframesList = (untouched + propagated).sortedBy { it.timeSecs }
            return
        }

        val existingIndex = customKeyframesList.indexOfFirst { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId) && kotlin.math.abs(kf.timeSecs - currentTimeSecs) <= 0.02f
        }

        if (existingIndex != -1 && nearestMatchValid) {
            val existing = customKeyframesList[existingIndex]
            val updated = when (effectiveTarget) {
                "main" -> existing.copy(
                    posX = positionX,
                    posY = positionY,
                    scale = mainMediaScale.coerceIn(0.1f, 10f),
                    rotation = positionZRotation,
                    opacity = mainMediaOpacity.coerceIn(0.05f, 1f),
                    volume = mainTrackVolume,
                    isScaleAnchor = existing.isScaleAnchor || changedProperty == "scale" || changedProperty == "all",
                    isRotationAnchor = existing.isRotationAnchor || changedProperty == "rotation" || changedProperty == "all",
                    isOpacityAnchor = existing.isOpacityAnchor || changedProperty == "opacity" || changedProperty == "all"
                )
                "overlay" -> existing.copy(
                    posX = overlayPositionX,
                    posY = overlayPositionY,
                    scale = overlayScale.coerceIn(0.1f, 10f),
                    rotation = overlayRotation,
                    opacity = overlayOpacity.coerceIn(0.05f, 1f),
                    volume = overlayTrackVolume,
                    isScaleAnchor = existing.isScaleAnchor || changedProperty == "scale" || changedProperty == "all",
                    isRotationAnchor = existing.isRotationAnchor || changedProperty == "rotation" || changedProperty == "all",
                    isOpacityAnchor = existing.isOpacityAnchor || changedProperty == "opacity" || changedProperty == "all"
                )
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId }
                    existing.copy(
                        posX = clip?.posX ?: existing.posX,
                        posY = clip?.posY ?: existing.posY,
                        scale = (clip?.scale ?: existing.scale).coerceIn(0.1f, 10f),
                        rotation = clip?.rotation ?: existing.rotation,
                        opacity = (clip?.opacity ?: existing.opacity).coerceIn(0.05f, 1f),
                        isScaleAnchor = existing.isScaleAnchor || changedProperty == "scale" || changedProperty == "all",
                        isRotationAnchor = existing.isRotationAnchor || changedProperty == "rotation" || changedProperty == "all",
                        isOpacityAnchor = existing.isOpacityAnchor || changedProperty == "opacity" || changedProperty == "all"
                    )
                }
                "audio" -> {
                    val clip = audioClips.find { it.id == effectiveClipId }
                    existing.copy(volume = clip?.volume ?: existing.volume)
                }
                else -> existing
            }
            val list = customKeyframesList.toMutableList()
            list[existingIndex] = updated
            customKeyframesList = list
        } else if (hasAnyKeyframe) {
            val newKf = when (effectiveTarget) {
                "main" -> CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "main",
                    clipId = effectiveClipId,
                    posX = positionX,
                    posY = positionY,
                    scale = mainMediaScale.coerceIn(0.1f, 10f),
                    rotation = positionZRotation,
                    opacity = mainMediaOpacity.coerceIn(0.05f, 1f),
                    volume = mainTrackVolume,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
                "overlay" -> CustomKeyframe(
                    timeSecs = currentTimeSecs,
                    target = "overlay",
                    clipId = effectiveClipId,
                    posX = overlayPositionX,
                    posY = overlayPositionY,
                    scale = overlayScale.coerceIn(0.1f, 10f),
                    rotation = overlayRotation,
                    opacity = overlayOpacity.coerceIn(0.05f, 1f),
                    volume = overlayTrackVolume,
                    isScaleAnchor = true,
                    isRotationAnchor = true,
                    isOpacityAnchor = true
                )
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId }
                    CustomKeyframe(
                        timeSecs = currentTimeSecs,
                        target = "text",
                        clipId = effectiveClipId,
                        posX = clip?.posX ?: 0f,
                        posY = clip?.posY ?: 0f,
                        scale = (clip?.scale ?: 1f).coerceIn(0.1f, 10f),
                        rotation = clip?.rotation ?: 0f,
                        opacity = (clip?.opacity ?: 1f).coerceIn(0.05f, 1f),
                        volume = 1f,
                        isScaleAnchor = true,
                        isRotationAnchor = true,
                        isOpacityAnchor = true
                    )
                }
                "audio" -> {
                    val clip = audioClips.find { it.id == effectiveClipId }
                    CustomKeyframe(
                        timeSecs = currentTimeSecs,
                        target = "audio",
                        clipId = effectiveClipId,
                        posX = 0f,
                        posY = 0f,
                        scale = 1f,
                        rotation = 0f,
                        opacity = 1f,
                        volume = clip?.volume ?: audioTrackVolume
                    )
                }
                else -> null
            }
            if (newKf != null) {
                val list = customKeyframesList.toMutableList()
                list.add(newKf)
                customKeyframesList = list.sortedBy { it.timeSecs }
                notify("Keyframe automatically added at 00:${String.format(java.util.Locale.US, "%05.2f", currentTimeSecs)}s")
            }
        }
    }

    fun computeShakeOffsets(timeSecs: Float, intensity: Float, speed: Float, type: String): Triple<Float, Float, Float> {
        if (intensity <= 0.1f) return Triple(0f, 0f, 0f)
        val freq = 14f * (speed / 50f).coerceIn(0.2f, 4f)
        val amp = (intensity / 100f) * 26f
        val t = timeSecs * freq
        val sx = when (type) {
            "Earthquake" -> (kotlin.math.sin(t * 1.7) * kotlin.math.cos(t * 3.1) * amp * 1.6).toFloat()
            "Action Twitch" -> (if ((t.toInt() % 3) == 0) (kotlin.math.sin(t * 5.0) * amp * 1.4).toFloat() else 0f)
            "Pulse" -> (kotlin.math.sin(t * 2.0) * amp).toFloat()
            else -> (kotlin.math.sin(t * 1.3) * kotlin.math.cos(t * 0.9) * amp).toFloat()
        }
        val sy = when (type) {
            "Earthquake" -> (kotlin.math.cos(t * 2.3) * kotlin.math.sin(t * 1.9) * amp * 1.8).toFloat()
            "Action Twitch" -> (if ((t.toInt() % 4) == 0) (kotlin.math.cos(t * 4.2) * amp * 1.5).toFloat() else 0f)
            "Pulse" -> (kotlin.math.cos(t * 2.0) * amp * 0.8).toFloat()
            else -> (kotlin.math.cos(t * 1.1) * kotlin.math.sin(t * 1.4) * amp).toFloat()
        }
        val sRot = (kotlin.math.sin(t * 0.8) * (intensity / 100f) * 4.0f).toFloat()
        return Triple(sx, sy, sRot)
    }

    fun computeMainTransforms(clipId: String? = null): TransformValues {
        val targetClipId = clipId ?: getActiveMainClip()?.id
        val keyframes = customKeyframesList.filter {
            belongPredicate(it, "main", targetClipId)
        }.sortedBy { it.timeSecs }

        val activeClip = if (targetClipId != null) mainClips.find { it.id == targetClipId } else getActiveMainClip()
        val isEditingThisMain = activeClip == null ||
            (selectedTrackType == "main" &&
                (selectedClipId == null || selectedClipId == targetClipId) &&
                targetClipId == getActiveMainClip()?.id)

        val defaultX = if (isEditingThisMain) positionX else activeClip.posX
        val defaultY = if (isEditingThisMain) positionY else activeClip.posY
        val defaultScale = (if (isEditingThisMain) mainMediaScale else activeClip.scale).coerceIn(0.1f, 10f)
        val defaultRot = if (isEditingThisMain) positionZRotation else activeClip.rotation
        val defaultOpacity = (if (isEditingThisMain) mainMediaOpacity else activeClip.opacity).coerceIn(0.05f, 1f)

        val camX = if (hasNullLayer) cameraNow().posX else 0f
        val camY = if (hasNullLayer) cameraNow().posY else 0f
        val camZoom = if (hasNullLayer) cameraNow().scale else 1f
        val camRot = if (hasNullLayer) cameraNow().rotation else 0f

        val shakeEnabled = if (isEditingThisMain) (isShakeEffectEnabled || selectedEffectName.equals("Shake", ignoreCase = true))
            else (activeClip?.isShakeEffectEnabled == true || activeClip?.effectName.equals("Shake", ignoreCase = true))
        val (shakeX, shakeY, shakeRot) = if (shakeEnabled) {
            val effName = if (isEditingThisMain) selectedEffectName else (activeClip?.effectName ?: "None")
            val effInt = if (effName.equals("Shake", ignoreCase = true) && (activeClip?.effectIntensity ?: effectIntensity) > 0f) {
                if (isEditingThisMain) effectIntensity else (activeClip?.effectIntensity ?: effectIntensity)
            } else {
                if (isEditingThisMain) shakeIntensity else (activeClip?.shakeIntensity ?: shakeIntensity)
            }
            val spd = if (isEditingThisMain) shakeSpeed else (activeClip?.shakeSpeed ?: shakeSpeed)
            computeShakeOffsets(currentTimeSecs, effInt, spd, shakeType)
        } else {
            Triple(0f, 0f, 0f)
        }

        if (isTrackingProcessing && (selectedTrackType == "main" || selectedTrackType == null) &&
            (selectedClipId == null || selectedClipId == targetClipId)
        ) {
            val finalX = (defaultX + camX + shakeX) * camZoom
            val finalY = (defaultY + camY + shakeY) * camZoom
            val finalScale = (defaultScale * camZoom).coerceIn(0.1f, 10f)
            val finalRot = defaultRot + camRot + shakeRot
            return TransformValues(finalX, finalY, finalScale, finalRot, defaultOpacity)
        }

        if (keyframes.isEmpty()) {
            val finalX = (defaultX + camX + shakeX) * camZoom
            val finalY = (defaultY + camY + shakeY) * camZoom
            val finalScale = (defaultScale * camZoom).coerceIn(0.1f, 10f)
            val finalRot = defaultRot + camRot + shakeRot
            return TransformValues(finalX, finalY, finalScale, finalRot, defaultOpacity)
        }

        val frameInterval = effectiveFrameIntervalSecs()
        val baseTransform = evaluateKeyframesWithSnap(keyframes, currentTimeSecs, frameInterval)

        val finalX = (baseTransform.x + camX + shakeX) * camZoom
        val finalY = (baseTransform.y + camY + shakeY) * camZoom
        val finalScale = (baseTransform.scale * camZoom).coerceIn(0.1f, 10f)
        val finalRot = baseTransform.rotation + camRot + shakeRot
        return TransformValues(finalX, finalY, finalScale, finalRot, baseTransform.opacity)
    }

    fun computeOverlayTransforms(clipId: String? = null): TransformValues {
        val targetClipId = clipId ?: getActiveOverlayClip()?.id
        val keyframes = customKeyframesList.filter {
            belongPredicate(it, "overlay", targetClipId)
        }.sortedBy { it.timeSecs }

        val activeClip = if (targetClipId != null) overlayClips.find { it.id == targetClipId } else getActiveOverlayClip()
        val isEditingThisOverlay = activeClip == null ||
            (selectedTrackType == "overlay" &&
                (selectedClipId == targetClipId ||
                    (selectedClipId == null && targetClipId == getActiveOverlayClip()?.id)))

        val defaultX = if (isEditingThisOverlay) overlayPositionX else activeClip.posX
        val defaultY = if (isEditingThisOverlay) overlayPositionY else activeClip.posY
        val defaultScale = (if (isEditingThisOverlay) overlayScale else activeClip.scale).coerceIn(0.1f, 10f)
        val defaultRot = if (isEditingThisOverlay) overlayRotation else activeClip.rotation
        val defaultOpacity = (if (isEditingThisOverlay) overlayOpacity else activeClip.opacity).coerceIn(0.05f, 1f)

        val camX = if (hasNullLayer) cameraNow().posX else 0f
        val camY = if (hasNullLayer) cameraNow().posY else 0f
        val camZoom = if (hasNullLayer) cameraNow().scale else 1f
        val camRot = if (hasNullLayer) cameraNow().rotation else 0f

        val shakeEnabled = if (isEditingThisOverlay) (isShakeEffectEnabled || selectedEffectName.equals("Shake", ignoreCase = true))
            else (activeClip?.isShakeEffectEnabled == true || activeClip?.effectName.equals("Shake", ignoreCase = true))
        val (shakeX, shakeY, shakeRot) = if (shakeEnabled) {
            val effName = if (isEditingThisOverlay) selectedEffectName else (activeClip?.effectName ?: "None")
            val effInt = if (effName.equals("Shake", ignoreCase = true) && (activeClip?.effectIntensity ?: effectIntensity) > 0f) {
                if (isEditingThisOverlay) effectIntensity else (activeClip?.effectIntensity ?: effectIntensity)
            } else {
                if (isEditingThisOverlay) shakeIntensity else (activeClip?.shakeIntensity ?: shakeIntensity)
            }
            val spd = if (isEditingThisOverlay) shakeSpeed else (activeClip?.shakeSpeed ?: shakeSpeed)
            computeShakeOffsets(currentTimeSecs, effInt, spd, shakeType)
        } else {
            Triple(0f, 0f, 0f)
        }

        if (isTrackingProcessing && selectedTrackType == "overlay" &&
            (selectedClipId == null || selectedClipId == targetClipId)
        ) {
            val finalX = (defaultX + camX + shakeX) * camZoom
            val finalY = (defaultY + camY + shakeY) * camZoom
            val finalScale = (defaultScale * camZoom).coerceIn(0.1f, 10f)
            val finalRot = defaultRot + camRot + shakeRot
            return TransformValues(finalX, finalY, finalScale, finalRot, defaultOpacity)
        }

        if (keyframes.isEmpty()) {
            val finalX = (defaultX + camX + shakeX) * camZoom
            val finalY = (defaultY + camY + shakeY) * camZoom
            val finalScale = (defaultScale * camZoom).coerceIn(0.1f, 10f)
            val finalRot = defaultRot + camRot + shakeRot
            return TransformValues(finalX, finalY, finalScale, finalRot, defaultOpacity)
        }

        val frameInterval = effectiveFrameIntervalSecs()
        val baseTransform = evaluateKeyframesWithSnap(keyframes, currentTimeSecs, frameInterval)

        val finalX = (baseTransform.x + camX + shakeX) * camZoom
        val finalY = (baseTransform.y + camY + shakeY) * camZoom
        val finalScale = (baseTransform.scale * camZoom).coerceIn(0.1f, 10f)
        val finalRot = baseTransform.rotation + camRot + shakeRot
        return TransformValues(finalX, finalY, finalScale, finalRot, baseTransform.opacity)
    }

    fun computeTextTransforms(clip: TimelineClip): TransformValues {
        val keyframes = customKeyframesList.filter {
            belongPredicate(it, "text", clip.id)
        }.sortedBy { it.timeSecs }

        if (isTrackingProcessing && selectedTrackType == "text" &&
            (selectedClipId == null || selectedClipId == clip.id)
        ) {
            val clipMatch = textClips.find { it.id == clip.id } ?: clip
            return TransformValues(clipMatch.posX, clipMatch.posY, clipMatch.scale, clipMatch.rotation, clipMatch.opacity)
        }

        if (keyframes.isEmpty()) {
            return TransformValues(clip.posX, clip.posY, clip.scale, clip.rotation, clip.opacity)
        }

        val frameInterval = effectiveFrameIntervalSecs()
        return evaluateKeyframesWithSnap(keyframes, currentTimeSecs, frameInterval)
    }

    fun effectiveFrameIntervalSecs(): Float {
        if (lastTrackingResults.size >= 2) {
            val span = lastTrackingResults[1].timeSecs - lastTrackingResults[0].timeSecs
            if (span in 0.005f..0.1f) return span
        }
        val fpsVal = selectedFps.toFloatOrNull()?.takeIf { it in 10f..120f }
            ?: motionTrackDetectedFps.coerceIn(10f, 120f)
        return (1f / fpsVal).coerceIn(0.008f, 0.1f)
    }

    /**
     * Evaluates sorted keyframes at [timeSecs]. For dense per-frame motion tracking keyframes
     * (span <= 0.08s), snaps directly to the exact frame keyframe within 42% of the frame interval
     * (matching HTML tracker posAt(t)), eliminating sub-frame blending wobble.
     */
    fun evaluateKeyframesWithSnap(
        keyframes: List<CustomKeyframe>,
        timeSecs: Float,
        frameIntervalSecs: Float = 1f / 30f
    ): TransformValues {
        if (keyframes.isEmpty()) return TransformValues(0f, 0f, 1f, 0f, 1f)
        if (timeSecs <= keyframes.first().timeSecs) {
            val first = keyframes.first()
            return TransformValues(first.posX, first.posY, first.scale.coerceIn(0.1f, 10f), first.rotation, first.opacity.coerceIn(0.05f, 1f))
        }
        if (timeSecs >= keyframes.last().timeSecs) {
            val last = keyframes.last()
            return TransformValues(last.posX, last.posY, last.scale.coerceIn(0.1f, 10f), last.rotation, last.opacity.coerceIn(0.05f, 1f))
        }
        var k1 = keyframes.first()
        var k2 = keyframes.last()
        var lo = 0
        var hi = keyframes.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (keyframes[mid].timeSecs <= timeSecs) {
                k1 = keyframes[mid]
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val k1Idx = (lo - 1).coerceIn(0, keyframes.size - 2)
        k1 = keyframes[k1Idx]
        k2 = keyframes[k1Idx + 1]

        val span = k2.timeSecs - k1.timeSecs
        val progress = if (span > 0.0001f) ((timeSecs - k1.timeSecs) / span).coerceIn(0f, 1f) else 0f
        val interpolatedScale = (k1.scale + (k2.scale - k1.scale) * progress).coerceIn(0.1f, 10f)
        val interpolatedRot = k1.rotation + (k2.rotation - k1.rotation) * progress
        val interpolatedOpacity = (k1.opacity + (k2.opacity - k1.opacity) * progress).coerceIn(0.05f, 1f)

        var interpolatedX = k1.posX + (k2.posX - k1.posX) * progress
        var interpolatedY = k1.posY + (k2.posY - k1.posY) * progress
        if (span <= 0.08f) {
            val snapTol = kotlin.math.min(frameIntervalSecs * 0.42f, span * 0.42f)
            val d1 = kotlin.math.abs(timeSecs - k1.timeSecs)
            val d2 = kotlin.math.abs(k2.timeSecs - timeSecs)
            if (d1 <= snapTol && d1 <= d2) {
                interpolatedX = k1.posX
                interpolatedY = k1.posY
            } else if (d2 <= snapTol) {
                interpolatedX = k2.posX
                interpolatedY = k2.posY
            }
        }

        return TransformValues(interpolatedX, interpolatedY, interpolatedScale, interpolatedRot, interpolatedOpacity)
    }

    fun computeAudioVolume(clip: TimelineClip): Float {
        val keyframes = customKeyframesList.filter {
            belongPredicate(it, "audio", clip.id)
        }.sortedBy { it.timeSecs }

        if (keyframes.isEmpty()) {
            return clip.volume
        }

        if (currentTimeSecs <= keyframes.first().timeSecs) {
            return keyframes.first().volume
        }
        if (currentTimeSecs >= keyframes.last().timeSecs) {
            return keyframes.last().volume
        }

        var k1 = keyframes.first()
        var k2 = keyframes.last()
        for (i in 0 until keyframes.size - 1) {
            if (currentTimeSecs >= keyframes[i].timeSecs && currentTimeSecs <= keyframes[i + 1].timeSecs) {
                k1 = keyframes[i]
                k2 = keyframes[i + 1]
                break
            }
        }

        val span = k2.timeSecs - k1.timeSecs
        val progress = if (span > 0.0001f) ((currentTimeSecs - k1.timeSecs) / span).coerceIn(0f, 1f) else 0f

        return k1.volume + (k2.volume - k1.volume) * progress
    }

    fun performDelete() {
        clearToolSession()
        var deletedSomething = false
        var deletedDesc = ""

        // Priority 1: If Camera / Null Layer is selected or target track is null_layer / camera
        if (selectedTrackType == "null_layer" || selectedTrackType == "camera" || activeToolSetting == "Camera" || activeToolSetting == "Null Layer") {
            if (hasNullLayer && removeCameraKeyAtPlayhead()) return
            if (hasNullLayer) {
                saveHistorySnapshot("Delete Null Camera Layer")
                hasNullLayer = false
                customKeyframesList = customKeyframesList.filterNot { it.target == "camera" }
                nullCameraPanX = 0f
                nullCameraPanY = 0f
                nullCameraZoom = 1f
                nullCameraRotation = 0f
                nullCamera3DTilt = 0f
                selectedTrackType = null
                selectedClipId = null
                if (activeToolSetting == "Camera" || activeToolSetting == "Null Layer") {
                    activeToolSetting = null
                }
                trackOrder = trackOrder.filter { it != "null_layer" }
                notify("Deleted 3D Camera / Null Layer")
                return
            }
        }

        if (selectedClipId != null && deleteClipById(selectedClipId!!)) {
            return
        }

        if (!deletedSomething) {
            val targetTrack = selectedTrackType ?: run {
                if (mainClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "main"
                else if (overlayClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "overlay"
                else if (adjustmentClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "adjustment"
                else if (effectClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "effect"
                else if (audioClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "audio"
                else if (textClips.any { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }) "text"
                else null
            }

            if (targetTrack != null) {
                val clipAtPlayhead: TimelineClip? = when (targetTrack) {
                    "main" -> mainClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: mainClips.firstOrNull()
                    "audio" -> audioClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: audioClips.firstOrNull()
                    "overlay" -> overlayClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: overlayClips.firstOrNull()
                    "text" -> textClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: textClips.firstOrNull()
                    "effect" -> effectClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: effectClips.firstOrNull()
                    "adjustment" -> adjustmentClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs } ?: adjustmentClips.firstOrNull()
                    else -> null
                }

                if (clipAtPlayhead != null) {
                    saveHistorySnapshot("Delete Clip")
                    val deadId = clipAtPlayhead.id
                    if (targetTrack in listOf("main", "overlay", "audio")) {
                        isPlaying = false
                    }
                    when (targetTrack) {
                        "main" -> {
                            mainClips = mainClips.filter { it.id != deadId }
                            customKeyframesList = customKeyframesList.filterNot {
                                it.clipId == deadId || (mainClips.isEmpty() && it.clipId == null && it.target.equals("main", true))
                            }.toMutableList()
                            if (mainClips.isEmpty()) {
                                resetClipEditsToDefault("main", deadId)
                            }
                            syncTrackHeaderMetadata("main")
                            invalidateMediaClipLifecycle(clipAtPlayhead)
                        }
                        "audio" -> {
                            audioClips = audioClips.filter { it.id != deadId }
                            customKeyframesList = customKeyframesList.filterNot {
                                it.clipId == deadId || (audioClips.isEmpty() && it.clipId == null && it.target.equals("audio", true))
                            }.toMutableList()
                            invalidateMediaClipLifecycle(clipAtPlayhead)
                        }
                        "overlay" -> {
                            overlayClips = overlayClips.filter { it.id != deadId }
                            customKeyframesList = customKeyframesList.filterNot {
                                it.clipId == deadId || (overlayClips.isEmpty() && it.clipId == null && it.target.equals("overlay", true))
                            }.toMutableList()
                            if (overlayClips.isEmpty()) {
                                resetClipEditsToDefault("overlay", deadId)
                            }
                            syncTrackHeaderMetadata("overlay")
                            invalidateMediaClipLifecycle(clipAtPlayhead)
                        }
                        "text" -> {
                            textClips = textClips.filter { it.id != deadId }
                            customKeyframesList = customKeyframesList.filterNot {
                                it.clipId == deadId || (textClips.isEmpty() && it.clipId == null && it.target.equals("text", true))
                            }.toMutableList()
                            if (textClips.isEmpty()) hasTextLayer = false
                            invalidateMediaClipLifecycle(clipAtPlayhead)
                        }
                        "effect" -> {
                            effectClips = effectClips.filter { it.id != deadId }
                            deletedClipIds.add(deadId)
                        }
                        "adjustment" -> {
                            adjustmentClips = adjustmentClips.filter { it.id != deadId }
                            deletedClipIds.add(deadId)
                        }
                    }
                    deletedDesc = "'${clipAtPlayhead.name}'"
                    deletedSomething = true
                    selectedClipId = null
                    selectedTrackType = null
                } else if (targetTrack == "text" && hasTextLayer) {
                    saveHistorySnapshot("Delete Text Layer")
                    textClips = emptyList()
                    hasTextLayer = false
                    invalidateTrackingSession(clearAllTrackingResults = true)
                    selectedClipId = null
                    selectedTrackType = null
                    deletedDesc = "Text Layer"
                    deletedSomething = true
                } else if (targetTrack == "null_layer" && hasNullLayer) {
                    saveHistorySnapshot("Delete Null Layer")
                    hasNullLayer = false
                    selectedClipId = null
                    selectedTrackType = null
                    deletedDesc = "Null Layer"
                    deletedSomething = true
                }
            }
        }

        if (deletedSomething) {
            if (!hasAnyMedia && !hasNullLayer) {
                currentTimeSecs = 0f
            } else if (totalProjectDuration > 0f && currentTimeSecs > totalProjectDuration) {
                currentTimeSecs = totalProjectDuration.coerceAtLeast(0f)
            }
            notify("Deleted $deletedDesc")
        } else {
            notify("Select a clip or track on the timeline to delete")
        }
    }

    fun deleteClipById(targetClipId: String): Boolean {
        cancelCutoutWorkForMediaChange("deleteClipById")
        clearToolSession()
        val mainMatch = mainClips.find { it.id == targetClipId }
        val audioMatch = audioClips.find { it.id == targetClipId }
        val overlayMatch = overlayClips.find { it.id == targetClipId }
        val textMatch = textClips.find { it.id == targetClipId }
        val effectMatch = effectClips.find { it.id == targetClipId }
        val adjustmentMatch = adjustmentClips.find { it.id == targetClipId }
        if (mainMatch == null && audioMatch == null && overlayMatch == null && textMatch == null && effectMatch == null && adjustmentMatch == null) {
            return false
        }

        saveHistorySnapshot("Delete Clip")
        if (mainMatch != null || overlayMatch != null || audioMatch != null) {
            isPlaying = false
        }
        var deletedDesc = ""
        if (mainMatch != null) {
            mainClips = mainClips.filter { it.id != targetClipId }
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == targetClipId || (mainClips.isEmpty() && it.clipId == null && it.target.equals("main", true))
            }.toMutableList()
            deletedDesc = "Main clip '${mainMatch.name}'"
            if (mainClips.isEmpty()) {
                resetClipEditsToDefault("main", targetClipId)
            } else if (selectedClipId == targetClipId) {
                mainClips.firstOrNull()?.let { selectClip("main", it.id) }
            }
            syncTrackHeaderMetadata("main")
            invalidateMediaClipLifecycle(mainMatch)
        }
        if (audioMatch != null) {
            audioClips = audioClips.filter { it.id != targetClipId }
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == targetClipId || (audioClips.isEmpty() && it.clipId == null && it.target.equals("audio", true))
            }.toMutableList()
            deletedDesc = "Audio clip '${audioMatch.name}'"
            invalidateMediaClipLifecycle(audioMatch)
        }
        if (overlayMatch != null) {
            overlayClips = overlayClips.filter { it.id != targetClipId }
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == targetClipId || (overlayClips.isEmpty() && it.clipId == null && it.target.equals("overlay", true))
            }.toMutableList()
            deletedDesc = "Overlay clip '${overlayMatch.name}'"
            if (overlayClips.isEmpty()) {
                resetClipEditsToDefault("overlay", targetClipId)
            } else if (selectedClipId == targetClipId) {
                overlayClips.firstOrNull()?.let { selectClip("overlay", it.id) }
            }
            syncTrackHeaderMetadata("overlay")
            invalidateMediaClipLifecycle(overlayMatch)
        }
        if (textMatch != null) {
            textClips = textClips.filter { it.id != targetClipId }
            customKeyframesList = customKeyframesList.filterNot {
                it.clipId == targetClipId || (textClips.isEmpty() && it.clipId == null && it.target.equals("text", true))
            }.toMutableList()
            deletedDesc = "Text '${textMatch.name}'"
            if (textClips.isEmpty()) {
                hasTextLayer = false
            } else if (selectedClipId == targetClipId) {
                textClips.firstOrNull()?.let { selectClip("text", it.id) }
            }
            invalidateMediaClipLifecycle(textMatch)
        }
        if (effectMatch != null) {
            effectClips = effectClips.filter { it.id != targetClipId }
            deletedDesc = "Effect '${effectMatch.name}'"
            deletedClipIds.add(effectMatch.id)
        }
        if (adjustmentMatch != null) {
            adjustmentClips = adjustmentClips.filter { it.id != targetClipId }
            deletedDesc = "Adjustment '${adjustmentMatch.name}'"
            deletedClipIds.add(adjustmentMatch.id)
        }
        if (selectedClipId == targetClipId) {
            selectedClipId = null
            selectedTrackType = null
        }
        removeTokenFromLayerOrder("clip:$targetClipId")
        if (!hasAnyMedia && !hasNullLayer) {
            currentTimeSecs = 0f
        } else if (totalProjectDuration > 0f && currentTimeSecs > totalProjectDuration) {
            currentTimeSecs = totalProjectDuration.coerceAtLeast(0f)
        }
        notify("Deleted $deletedDesc")
        return true
    }

    fun resetClipEditsToDefault(trackType: String, clipId: String? = null) {
        val remainingOnTrack = when (trackType.lowercase()) {
            "main" -> mainClips.isNotEmpty()
            "overlay" -> overlayClips.isNotEmpty()
            "audio" -> audioClips.isNotEmpty()
            "text" -> textClips.isNotEmpty()
            "effect" -> effectClips.isNotEmpty()
            else -> false
        }
        customKeyframesList = customKeyframesList.filterNot { kf ->
            (clipId != null && kf.clipId == clipId) ||
            (!remainingOnTrack && kf.target.equals(trackType, ignoreCase = true) && (clipId == null || kf.clipId == null))
        }.toMutableList()
        if (trackType == "main") {
            positionX = 0f
            positionY = 0f
            mainMediaScale = 1f
            positionZRotation = 0f
            isMainFlippedH = false
            isMainFlippedV = false
            mainMediaOpacity = 1f
            selectedEffectName = "None"
            isShakeEffectEnabled = false
            blurEffectAmount = 0f
            effectIntensity = 0f
            cropLeft = 0f
            cropTop = 0f
            cropRight = 100f
            cropBottom = 100f
            isCircleCrop = false
            circleCenterX = 0.5f
            circleCenterY = 0.5f
            circleSizePct = 80f
            activeCropPreset = "Free"
            maskShape = "None"
            maskSize = 100f
            maskRotation = 0f
            isMaskInverted = false
            chromaKeyEnabled = false
            chromaKeyColor = "Green"
            chromaCustomColor = androidx.compose.ui.graphics.Color(0xFF10B981)
            chromaKeyThreshold = 50f
            chromaKeyFeather = 15f
            chromaKeySpill = 20f
            aiCutoutEnabled = false
            aiCutoutFeather = 0f
            aiCutoutObjectAdjust = 50f
            aiCutoutTargetMode = "Object"
            aiCutoutActionMode = "KEEP_OBJECT"
            aiCutoutEngine = com.example.utils.MediaPipeCutoutEngine.ENGINE_SAM3_1
            aiCutoutAnchorX = 0.5f
            aiCutoutAnchorY = 0.5f
            aiCutoutCustomPoints = emptyList()
            motionBlurEnabled = false
            motionBlurAmount = 0f
            speedMultiplier = 1.0f
            activeEffectAdjustment = null
            selectedFilterName = "None"
            filterIntensity = 100f
            activeFilterAdjustment = null
        } else if (trackType == "overlay") {
            overlayPositionX = 0f
            overlayPositionY = 0f
            overlayScale = 1f
            overlayRotation = 0f
            isOverlayFlippedH = false
            isOverlayFlippedV = false
            overlayOpacity = 1f
            overlayCropLeft = 0f
            overlayCropTop = 0f
            overlayCropRight = 100f
            overlayCropBottom = 100f
            isOverlayCircleCrop = false
            overlayCircleCenterX = 0.5f
            overlayCircleCenterY = 0.5f
            overlayCircleSizePct = 80f
            overlayCropPreset = "Free"
            overlayBlendMode = "Normal"
            maskShape = "None"
            maskSize = 100f
            maskFeather = 0f
            maskRotation = 0f
            isMaskInverted = false
            chromaKeyEnabled = false
            chromaKeyColor = "Green"
            chromaCustomColor = androidx.compose.ui.graphics.Color(0xFF10B981)
            chromaKeyThreshold = 50f
            chromaKeyFeather = 15f
            chromaKeySpill = 20f
            aiCutoutEnabled = false
            aiCutoutFeather = 0f
            aiCutoutObjectAdjust = 50f
            aiCutoutTargetMode = "Object"
            aiCutoutActionMode = "KEEP_OBJECT"
            aiCutoutEngine = com.example.utils.MediaPipeCutoutEngine.ENGINE_SAM3_1
            aiCutoutAnchorX = 0.5f
            aiCutoutAnchorY = 0.5f
            aiCutoutCustomPoints = emptyList()
            selectedFilterName = "None"
            filterIntensity = 0f
            selectedEffectName = "None"
            effectIntensity = 0f
            isShakeEffectEnabled = false
            blurEffectAmount = 0f
        }
    }

    fun performSplit() {
        clearToolSession()
        val activeTrack = selectedTrackType ?: "main"
        var currentClips = when (activeTrack) {
            "main" -> mainClips
            "audio" -> audioClips
            "overlay" -> overlayClips
            "text" -> textClips
            "effect" -> effectClips
            "adjustment" -> adjustmentClips
            else -> mainClips
        }

        if (currentClips.isEmpty() && activeTrack == "main" && mainMediaUri != null) {
            val autoClip = TimelineClip(
                id = UUID.randomUUID().toString(),
                trackType = "main",
                name = mainMediaName ?: "Main Clip",
                startSecs = 0f,
                durationSecs = maxProjectDurationSecs,
                originalDurationSecs = maxProjectDurationSecs,
                uri = mainMediaUri,
                mediaType = mainMediaType
            )
            currentClips = listOf(autoClip)
            mainClips = currentClips
        }

        if (currentClips.isEmpty()) {
            notify("No media in ${activeTrack.uppercase()} layer to split")
        } else {
            saveHistorySnapshot("Split Clip")
            val targetClip = if (selectedClipId != null) {
                currentClips.find { it.id == selectedClipId }
            } else {
                currentClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                    ?: currentClips.firstOrNull()
            } ?: currentClips.first()

            val minSlice = if (targetClip.durationSecs >= 0.25f) 0.1f else (targetClip.durationSecs * 0.4f).coerceAtLeast(0.05f)
            val splitPoint = if (currentTimeSecs > targetClip.startSecs + 0.05f &&
                currentTimeSecs < targetClip.startSecs + targetClip.durationSecs - 0.05f
            ) {
                currentTimeSecs.coerceIn(
                    targetClip.startSecs + minSlice,
                    (targetClip.startSecs + targetClip.durationSecs - minSlice).coerceAtLeast(targetClip.startSecs + minSlice)
                )
            } else {
                targetClip.startSecs + (targetClip.durationSecs / 2f)
            }

            val clip1Duration = (splitPoint - targetClip.startSecs).coerceAtLeast(0.05f)
            val clip2Duration = (targetClip.durationSecs - clip1Duration).coerceAtLeast(0.05f)
            val clip2Start = targetClip.startSecs + clip1Duration

            val baseName = targetClip.name.replace(Regex("_part\\d+$"), "")
            val name1 = "${baseName}_part1"
            val name2 = "${baseName}_part2"

            val clip1 = targetClip.copy(
                id = UUID.randomUUID().toString(),
                name = name1,
                durationSecs = clip1Duration
            )
            val clip2 = targetClip.copy(
                id = UUID.randomUUID().toString(),
                name = name2,
                startSecs = clip2Start,
                durationSecs = clip2Duration,
                sourceOffsetSecs = targetClip.sourceOffsetSecs + clip1Duration * targetClip.speedMultiplier.coerceIn(0.1f, 8f)
            )

            val updatedClips = mutableListOf<TimelineClip>()
            for (c in currentClips) {
                if (c.id == targetClip.id) {
                    updatedClips.add(clip1)
                    updatedClips.add(clip2)
                } else {
                    updatedClips.add(c)
                }
            }

            when (activeTrack) {
                "main" -> mainClips = updatedClips
                "audio" -> audioClips = updatedClips
                "overlay" -> overlayClips = updatedClips
                "text" -> textClips = updatedClips
                "effect" -> effectClips = updatedClips
                "adjustment" -> adjustmentClips = updatedClips
            }

            if (hasCustomPerLayerOrder) {
                val curOrder = getOrderedLayerTokens().toMutableList()
                val oldTok = "clip:${targetClip.id}"
                val idx = curOrder.indexOf(oldTok)
                if (idx != -1) {
                    curOrder.removeAt(idx)
                    curOrder.add(idx, "clip:${clip1.id}")
                    curOrder.add(idx + 1, "clip:${clip2.id}")
                    layerOrder = curOrder.distinct()
                }
            }

            if (targetClip.aiCutoutEnabled) {
                inheritBakedCutoutSlice(sourceClip = targetClip, destClip = clip1)
                inheritBakedCutoutSlice(sourceClip = targetClip, destClip = clip2)
            }

            selectedClipId = clip2.id
            selectedTrackType = activeTrack
            currentTimeSecs = splitPoint
            notify("Clip split into '${clip1.name}' & '${clip2.name}' at 00:${String.format("%04.1f", splitPoint)}s")
        }
    }

    internal fun inheritBakedCutoutSlice(sourceClip: TimelineClip, destClip: TimelineClip) {
        val ctx = context ?: return
        val uriStr = sourceClip.uri?.toString().orEmpty()
        if (uriStr.isEmpty()) return
        val oldSig = com.example.utils.CutoutFrameBaker.buildCutoutSignature(
            clipId = sourceClip.id,
            uriString = uriStr,
            sourceOffsetSecs = sourceClip.sourceOffsetSecs,
            durationSecs = sourceClip.durationSecs,
            speedMultiplier = sourceClip.speedMultiplier,
            targetMode = sourceClip.aiCutoutTargetMode,
            actionMode = sourceClip.aiCutoutActionMode,
            anchorX = sourceClip.aiCutoutAnchorX,
            anchorY = sourceClip.aiCutoutAnchorY,
            feather = sourceClip.aiCutoutFeather,
            objectAdjust = sourceClip.aiCutoutObjectAdjust,
            customPoints = sourceClip.aiCutoutCustomPoints,
            engine = sourceClip.aiCutoutEngine
        )
        if (!com.example.utils.CutoutFrameBaker.hasBakedManifest(ctx, sourceClip.id, oldSig)) return
        val newSig = com.example.utils.CutoutFrameBaker.buildCutoutSignature(
            clipId = destClip.id,
            uriString = destClip.uri?.toString().orEmpty(),
            sourceOffsetSecs = destClip.sourceOffsetSecs,
            durationSecs = destClip.durationSecs,
            speedMultiplier = destClip.speedMultiplier,
            targetMode = destClip.aiCutoutTargetMode,
            actionMode = destClip.aiCutoutActionMode,
            anchorX = destClip.aiCutoutAnchorX,
            anchorY = destClip.aiCutoutAnchorY,
            feather = destClip.aiCutoutFeather,
            objectAdjust = destClip.aiCutoutObjectAdjust,
            customPoints = destClip.aiCutoutCustomPoints,
            engine = destClip.aiCutoutEngine
        )
        if (com.example.utils.CutoutFrameBaker.linkBakedSlice(
                context = ctx,
                sourceClipId = sourceClip.id,
                sourceSignature = oldSig,
                sourceOffsetSecs = sourceClip.sourceOffsetSecs,
                destClipId = destClip.id,
                destSignature = newSig,
                destSourceOffsetSecs = destClip.sourceOffsetSecs,
                destDurationSecs = destClip.durationSecs
            )
        ) {
            completedCutoutSignatures = completedCutoutSignatures + (destClip.id to newSig)
            cutoutBakeVersion++
        }
    }

    fun applyTrim(inSecs: Float, outSecs: Float) {
        clearToolSession()
        saveHistorySnapshot("Trim Clip")
        val inPoint = inSecs.coerceAtLeast(0f)
        val outPoint = outSecs.coerceAtLeast(inPoint + 0.2f)
        val newDuration = outPoint - inPoint
        val activeTrack = selectedTrackType ?: "main"

        when (activeTrack) {
            "main" -> {
                if (mainClips.isNotEmpty()) {
                    val targetClip = (if (selectedClipId != null) mainClips.find { it.id == selectedClipId } else null)
                        ?: mainClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                        ?: mainClips.first()
                    val deltaStart = inPoint - targetClip.startSecs
                    mainClips = mainClips.map { c ->
                        if (c.id == targetClip.id) {
                            val trimmed = c.copy(
                                startSecs = inPoint,
                                durationSecs = newDuration,
                                sourceOffsetSecs = (c.sourceOffsetSecs + deltaStart).coerceAtLeast(0f)
                            )
                            if (c.aiCutoutEnabled) {
                                inheritBakedCutoutSlice(sourceClip = c, destClip = trimmed)
                            }
                            trimmed
                        } else c
                    }
                } else if (mainMediaUri != null) {
                    mainClips = listOf(
                        TimelineClip(
                            id = UUID.randomUUID().toString(),
                            trackType = "main",
                            name = mainMediaName ?: "Main Video",
                            startSecs = inPoint,
                            durationSecs = newDuration,
                            originalDurationSecs = maxProjectDurationSecs,
                            uri = mainMediaUri,
                            mediaType = mainMediaType,
                            sourceOffsetSecs = inPoint
                        )
                    )
                }
            }
            "audio" -> {
                val targetClip = (if (selectedClipId != null) audioClips.find { it.id == selectedClipId } else null)
                    ?: audioClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                    ?: audioClips.firstOrNull()
                if (targetClip != null) {
                    val deltaStart = inPoint - targetClip.startSecs
                    audioClips = audioClips.map { c ->
                        if (c.id == targetClip.id) {
                            c.copy(
                                startSecs = inPoint,
                                durationSecs = newDuration,
                                sourceOffsetSecs = (c.sourceOffsetSecs + deltaStart).coerceAtLeast(0f)
                            )
                        } else c
                    }
                }
            }
            "overlay" -> {
                val targetClip = (if (selectedClipId != null) overlayClips.find { it.id == selectedClipId } else null)
                    ?: overlayClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                    ?: overlayClips.firstOrNull()
                if (targetClip != null) {
                    val deltaStart = inPoint - targetClip.startSecs
                    overlayClips = overlayClips.map { c ->
                        if (c.id == targetClip.id) {
                            val trimmed = c.copy(
                                startSecs = inPoint,
                                durationSecs = newDuration,
                                sourceOffsetSecs = (c.sourceOffsetSecs + deltaStart).coerceAtLeast(0f)
                            )
                            if (c.aiCutoutEnabled) {
                                inheritBakedCutoutSlice(sourceClip = c, destClip = trimmed)
                            }
                            trimmed
                        } else c
                    }
                }
            }
            "text" -> {
                val targetClip = (if (selectedClipId != null) textClips.find { it.id == selectedClipId } else null)
                    ?: textClips.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
                    ?: textClips.firstOrNull()
                if (targetClip != null) {
                    textClips = textClips.map { c ->
                        if (c.id == targetClip.id) {
                            c.copy(
                                startSecs = inPoint,
                                durationSecs = newDuration
                            )
                        } else c
                    }
                }
            }
        }
        if (totalProjectDuration > 0f && currentTimeSecs > totalProjectDuration) {
            currentTimeSecs = totalProjectDuration.coerceAtLeast(0f)
        }
        notify("Trimmed active clip to ${String.format("%.1fs", newDuration)} (${String.format("%.1f", inPoint)}s - ${String.format("%.1f", outPoint)}s)")
    }

    fun getActiveTargetClip(): TimelineClip? {
        val activeTrack = selectedTrackType ?: "main"
        val list = when (activeTrack) {
            "main" -> mainClips
            "audio" -> audioClips
            "overlay" -> overlayClips
            "text" -> textClips
            "effect" -> effectClips
            "adjustment" -> adjustmentClips
            else -> mainClips
        }
        return (if (selectedClipId != null) list.find { it.id == selectedClipId } else null)
            ?: list.find { currentTimeSecs >= it.startSecs && currentTimeSecs <= it.startSecs + it.durationSecs }
            ?: list.firstOrNull()
    }

    fun updateActiveClip(transform: (TimelineClip) -> TimelineClip) {
        val activeTrack = selectedTrackType ?: "main"
        val target = getActiveTargetClip() ?: return
        when (activeTrack) {
            "main" -> mainClips = mainClips.map { if (it.id == target.id) transform(it) else it }
            "audio" -> audioClips = audioClips.map { if (it.id == target.id) transform(it) else it }
            "overlay" -> overlayClips = overlayClips.map { if (it.id == target.id) transform(it) else it }
            "text" -> textClips = textClips.map { if (it.id == target.id) transform(it) else it }
            "effect" -> effectClips = effectClips.map { if (it.id == target.id) transform(it) else it }
            "adjustment" -> adjustmentClips = adjustmentClips.map { if (it.id == target.id) transform(it) else it }
        }
    }

    fun addMainClip(clip: TimelineClip) {
        val withTrack = clip.copy(trackType = "main")
        mainClips = mainClips + withTrack
        ensureTokenInLayerOrder("clip:${withTrack.id}", "main")
        selectedTrackType = "main"
        selectedClipId = withTrack.id
        mainMediaName = withTrack.name
        mainMediaUri = withTrack.uri
        mainMediaType = withTrack.mediaType
    }

    fun addOverlayClip(clip: TimelineClip) {
        val nextLane = if (overlayClips.isEmpty()) 0 else (overlayClips.maxOf { it.laneIndex } + 1)
        val withLane = clip.copy(trackType = "overlay", laneIndex = nextLane)
        overlayClips = overlayClips + withLane
        ensureTokenInLayerOrder("clip:${withLane.id}", "overlay")
        selectedTrackType = "overlay"
        selectedClipId = withLane.id
    }

    fun addAudioClip(clip: TimelineClip) {
        val nextLane = if (audioClips.isEmpty()) 0 else (audioClips.maxOf { it.laneIndex } + 1)
        val withLane = clip.copy(trackType = "audio", laneIndex = nextLane)
        audioClips = audioClips + withLane
        ensureTokenInLayerOrder("clip:${withLane.id}", "audio")
        selectedTrackType = "audio"
        selectedClipId = withLane.id
    }

    fun addEffectClip(clip: TimelineClip) {
        val nextLane = if (effectClips.isEmpty()) 0 else (effectClips.maxOf { it.laneIndex } + 1)
        val withLane = clip.copy(trackType = "effect", laneIndex = nextLane)
        effectClips = effectClips + withLane
        ensureTokenInLayerOrder("clip:${withLane.id}", "effect")
        selectedTrackType = "effect"
        selectedClipId = withLane.id
    }

    fun addTextClip(clip: TimelineClip) {
        val nextLane = if (textClips.isEmpty()) 0 else (textClips.maxOf { it.laneIndex } + 1)
        val withLane = clip.copy(trackType = "text", laneIndex = nextLane)
        textClips = textClips + withLane
        ensureTokenInLayerOrder("clip:${withLane.id}", "text")
        hasTextLayer = true
        selectedTrackType = "text"
        selectedClipId = withLane.id
    }

    fun autoSelectLayerForMotionTrack() {
        // Checkpoint 2.A: Default to Custom mode whenever opening Motion Tracker
        motionTrackMode = "Custom"
        candidateTargets = emptyList()
        selectedCandidateIndex = 0
        motionTrackErrorMessage = null
        trackingLossDetected = false

        val trackableTypes = setOf("main", "overlay", "text")
        if (selectedTrackType !in trackableTypes) {
            val activeMain = getActiveMainClip() ?: mainClips.firstOrNull()
            val activeOverlay = getActiveOverlayClip() ?: overlayClips.firstOrNull()
            if (activeMain != null || mainMediaUri != null) {
                selectedTrackType = "main"
                selectedClipId = activeMain?.id
            } else if (activeOverlay != null || overlayMediaUri != null) {
                selectedTrackType = "overlay"
                selectedClipId = activeOverlay?.id
            } else if (textClips.isNotEmpty() || hasTextLayer) {
                selectedTrackType = "text"
                selectedClipId = textClips.firstOrNull()?.id
            } else {
                selectedTrackType = "main"
                selectedClipId = null
            }
        } else {
            selectedClipId = when (selectedTrackType) {
                "main" -> mainClips.find { it.id == selectedClipId }?.id
                    ?: (getActiveMainClip() ?: mainClips.firstOrNull())?.id
                "overlay" -> overlayClips.find { it.id == selectedClipId }?.id
                    ?: (getActiveOverlayClip() ?: overlayClips.firstOrNull())?.id
                "text" -> textClips.find { it.id == selectedClipId }?.id
                    ?: textClips.firstOrNull()?.id
                else -> selectedClipId
            }
        }
    }

    fun getAvailableLayers(): List<String> {
        val list = mutableListOf<String>()
        if (mainMediaUri != null || getActiveMainClip() != null || mainClips.isNotEmpty()) list.add("main")
        if (overlayMediaUri != null || getActiveOverlayClip() != null || overlayClips.isNotEmpty()) list.add("overlay")
        if (hasTextLayer || textClips.isNotEmpty()) list.add("text")
        if (hasNullLayer) list.add("null_layer")
        if (list.isEmpty()) list.add("main")
        return list
    }

    fun hasTrackingKeyframesOnSelectedLayer(): Boolean {
        val target = selectedTrackType ?: return false
        val clipId = selectedClipId
        return customKeyframesList.any { kf ->
            belongPredicate(kf, target, clipId)
        }
    }

    fun deleteTrackingOnSelectedLayer() {
        val target = selectedTrackType ?: return
        val clipId = selectedClipId
        saveHistorySnapshot("Delete Motion Tracking on ${target.uppercase()}")
        customKeyframesList = customKeyframesList.filterNot { kf ->
            belongPredicate(kf, target, clipId)
        }.toMutableList()

        val restore = preTrackingTransform ?: TransformValues(0f, 0f, 1f, 0f, 1f)
        when (target) {
            "overlay" -> {
                overlayPositionX = restore.x
                overlayPositionY = restore.y
                overlayScale = restore.scale
                overlayRotation = restore.rotation
                overlayOpacity = restore.opacity
                val ovClip = if (clipId != null) overlayClips.find { it.id == clipId } else getActiveOverlayClip()
                ovClip?.apply {
                    posX = restore.x
                    posY = restore.y
                    scale = restore.scale
                    rotation = restore.rotation
                    opacity = restore.opacity
                }
            }
            "text" -> {
                val clip = (if (clipId != null) textClips.find { it.id == clipId } else null) ?: textClips.firstOrNull()
                clip?.apply {
                    posX = restore.x
                    posY = restore.y
                    scale = restore.scale
                    rotation = restore.rotation
                    opacity = restore.opacity
                }
            }
            "main" -> {
                positionX = restore.x
                positionY = restore.y
                mainMediaScale = restore.scale
                positionZRotation = restore.rotation
                mainMediaOpacity = restore.opacity
                val mClip = if (clipId != null) mainClips.find { it.id == clipId } else getActiveMainClip()
                mClip?.apply {
                    posX = restore.x
                    posY = restore.y
                    scale = restore.scale
                    rotation = restore.rotation
                    opacity = restore.opacity
                }
            }
        }
        preTrackingTransform = null
        pendingMotionTrackKeyframes = null
        lastTrackingResults = emptyList()

        if (!customKeyframesList.any { it.target == target }) {
            isTrackingLocked = false
            isTrackingInProgress = false
            motionTrackProgress = 0f
            isFullScreenTrackingActive = false
        }

        if (motionAutoCropRatio != "Off") {
            if (target == "overlay") {
                overlayCropLeft = 0f
                overlayCropTop = 0f
                overlayCropRight = 100f
                overlayCropBottom = 100f
            } else {
                cropLeft = 0f
                cropTop = 0f
                cropRight = 100f
                cropBottom = 100f
            }
        }
        trackingLossDetected = false
        motionTrackErrorMessage = null
        if (toolSessionName == "Motion Track") {
            commitToolSession("Delete Motion Tracking on ${target.uppercase()}")
        }
        alertToastMessage = "Removed tracking keyframes on ${target.uppercase()}"
        showToastNotification = true
    }

    /**
     * Computes exact layer translation (posX, posY) so a tracked normalized point
     * (targetNormX, targetNormY) stays locked to refNorm or canvas center even when
     * the layer has zoom scale, rotation, or horizontal/vertical flips applied.
     */
    fun computeTrackedKeyframedPosition(
        targetNormX: Float,
        targetNormY: Float,
        refNormX: Float,
        refNormY: Float,
        behavior: String,
        videoDisplayW: Float,
        videoDisplayH: Float,
        initialTransform: TransformValues,
        flipH: Boolean = false,
        flipV: Boolean = false
    ): Pair<Float, Float> {
        val s = initialTransform.scale.coerceIn(0.1f, 10f)
        val sx = if (flipH) -s else s
        val sy = if (flipV) -s else s
        val rad = Math.toRadians(initialTransform.rotation.toDouble())
        val cosR = kotlin.math.cos(rad).toFloat()
        val sinR = kotlin.math.sin(rad).toFloat()

        fun localToCanvasDelta(normX: Float, normY: Float): Pair<Float, Float> {
            val u = (normX - 0.5f) * videoDisplayW * sx
            val v = (normY - 0.5f) * videoDisplayH * sy
            return Pair(
                u * cosR - v * sinR,
                u * sinR + v * cosR
            )
        }

        val (tRx, tRy) = localToCanvasDelta(targetNormX, targetNormY)
        val (rRx, rRy) = localToCanvasDelta(refNormX, refNormY)

        return when (behavior) {
            "Follow Motion" -> Pair(
                initialTransform.x + (tRx - rRx),
                initialTransform.y + (tRy - rRy)
            )
            "Lock object at center (stabilize)" -> Pair(-tRx, -tRy)
            else -> Pair(
                initialTransform.x + (rRx - tRx),
                initialTransform.y + (rRy - tRy)
            )
        }
    }

    fun resolveEffectiveTrackTarget(): String {
        selectedTrackType?.let { return it }
        if (mainMediaUri != null || getActiveMainClip() != null || mainClips.isNotEmpty()) return "main"
        if (getActiveOverlayClip() != null) return "overlay"
        if (hasTextLayer || textClips.isNotEmpty()) return "text"
        return "main"
    }

    /**
     * PHASE 2.E: commitTrackingToSelectedLayer
     * Validates that a compatible layer is selected (or auto-selects active video layer).
     * Commits valid tracking keyframes into customKeyframesList, updates history for undo/redo,
     * locks tracking, and guarantees that preview and export consume these keyframes.
     */
    fun commitTrackingToSelectedLayer(track: List<CustomKeyframe>): Boolean {
        if (track.isEmpty()) return false
        val effectiveTarget = track.firstOrNull()?.target?.takeIf { it.isNotBlank() } ?: resolveEffectiveTrackTarget()
        val effectiveClipId = track.firstOrNull()?.clipId ?: selectedClipId ?: when (effectiveTarget) {
            "overlay" -> getActiveOverlayClip()?.id
            "text" -> textClips.firstOrNull()?.id
            "main" -> getActiveMainClip()?.id
            else -> null
        }
        val trackStartSecs = track.minOfOrNull { it.timeSecs } ?: 0f
        val trackEndSecs = track.maxOfOrNull { it.timeSecs } ?: totalProjectDuration

        val existingList = customKeyframesList.filterNot { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId) &&
                kf.timeSecs >= trackStartSecs &&
                kf.timeSecs <= trackEndSecs
        }.toMutableList()

        existingList.addAll(track)
        customKeyframesList = existingList.sortedBy { it.timeSecs }.toMutableList()
        pendingMotionTrackKeyframes = null
        isTrackingProcessing = false
        isTrackingLocked = true
        isTrackingInProgress = true
        motionTrackErrorMessage = null
        val preSnap = preTrackingHistorySnapshot
        preTrackingHistorySnapshot = null
        if ((toolSessionName == "Motion Track" || toolSessionName == "Motion Tracker") && toolSessionSnapshot != null) {
            commitToolSession("Applied Motion Tracking ($motionTrackMode)")
        } else if (preSnap != null) {
            undoStack = (undoStack + preSnap.copy(actionDescription = "Applied Motion Tracking ($motionTrackMode)")).takeLast(40)
            redoStack = emptyList()
        } else {
            saveHistorySnapshot("Applied Motion Tracking ($motionTrackMode)")
        }
        if (isFullScreenTrackingActive) {
            applyFullScreenTracking()
        }
        alertToastMessage = "✓ Motion tracking locked to ${effectiveTarget.uppercase()}"
        showToastNotification = true
        return true
    }

    fun applyAutoCropToSelectedLayer(ratio: String, normCenterX: Float = 0.5f, normCenterY: Float = 0.5f, showToast: Boolean = true) {
        motionAutoCropRatio = ratio
        val target = selectedTrackType ?: "main"
        if (ratio == "Off") {
            if (target == "overlay") {
                overlayCropLeft = 0f
                overlayCropTop = 0f
                overlayCropRight = 100f
                overlayCropBottom = 100f
            } else {
                cropLeft = 0f
                cropTop = 0f
                cropRight = 100f
                cropBottom = 100f
            }
            if (showToast) {
                alertToastMessage = "Auto-Crop disabled"
                showToastNotification = true
            }
            return
        }

        // Window dimensions based on aspect ratio with dampening
        val (cropW, cropH) = when (ratio) {
            "9:16" -> Pair(50f, 88.88f)
            "1:1" -> Pair(60f, 60f)
            "16:9" -> Pair(88.88f, 50f)
            else -> Pair(60f, 60f)
        }

        val halfW = cropW / 2f
        val halfH = cropH / 2f

        val cX = normCenterX * 100f
        val cY = normCenterY * 100f

        val calculatedLeft = (cX - halfW).coerceIn(0f, 100f - cropW)
        val calculatedTop = (cY - halfH).coerceIn(0f, 100f - cropH)
        val calculatedRight = calculatedLeft + cropW
        val calculatedBottom = calculatedTop + cropH

        if (target == "overlay") {
            overlayCropLeft = calculatedLeft
            overlayCropTop = calculatedTop
            overlayCropRight = calculatedRight
            overlayCropBottom = calculatedBottom
        } else {
            cropLeft = calculatedLeft
            cropTop = calculatedTop
            cropRight = calculatedRight
            cropBottom = calculatedBottom
        }
        if (showToast) {
            alertToastMessage = "Auto-Crop $ratio active on ${target.uppercase()}"
            showToastNotification = true
        }
    }

    /**
     * One-shot initial target detection using MediaPipe (Face or Body).
     * Runs MediaPipe ONLY on the current video frame to locate the target,
     * positions the tracking aim, extracts and saves the 32x32 template block,
     * and stops immediately without starting continuous tracking.
     */
    fun detectAndLockInitialTarget(mode: String) {
        activeDetectionSessionId++
        detectionJob?.cancel()
        detectionJob = null
        motionTrackMode = mode
        motionTrackErrorMessage = null
        lastTrackingResults = emptyList()
        pendingMotionTrackKeyframes = null
        trackingLossDetected = false
        isTrackingLocked = false
        isDetectingTarget = false
        if (mode == "Custom") {
            candidateTargets = emptyList()
            selectedCandidateIndex = 0
            savedTrackingTemplate = null
            notify("Custom mode: Drag aim reticle on preview to target")
            return
        }

        val ctx = context ?: run {
            val msg = "Video decoder unavailable: editor context not ready"
            motionTrackErrorMessage = msg
            notify(msg)
            return
        }
        val scope = coroutineScope ?: run {
            val msg = "Video decoder unavailable: editor coroutine scope not ready"
            motionTrackErrorMessage = msg
            notify(msg)
            return
        }

        val validation = validateTrackingTarget(requireVideoSource = true)
        if (!validation.isValid) {
            val msg = validation.errorMessage ?: "No valid video available for $mode detection"
            motionTrackErrorMessage = msg
            notify(msg)
            return
        }

        val targetClip = validation.clip!!
        val sourceVideoUri = validation.sourceVideoUri!!
        val expectedProjectId = projectId
        val expectedDecoderClipId = validation.decoderClipId ?: targetClip.id
        val expectedIdentity = validation.mediaIdentity ?: targetClip.mediaIdentity
        val sessionToken = ++activeDetectionSessionId
        val trackingTokenAtLaunch = activeTrackingSessionId

        val decoderClip = (mainClips + overlayClips).find { it.id == expectedDecoderClipId } ?: targetClip
        val clipStartSecs = decoderClip.startSecs
        val clipSourceOffset = decoderClip.sourceOffsetSecs
        val currentPlayheadOffset = (clipSourceOffset + (currentTimeSecs - clipStartSecs).coerceAtLeast(0f))
        val timeUs = (currentPlayheadOffset * 1_000_000L).toLong().coerceAtLeast(0L)

        activeDecoderSourceUri = sourceVideoUri
        activeDecoderMediaIdentity = expectedIdentity
        isDetectingTarget = true

        fun isDetStillValid(): Boolean {
            if (sessionToken != activeDetectionSessionId) return false
            if (activeTrackingSessionId != trackingTokenAtLaunch) return false
            if (projectId != expectedProjectId) return false
            if (expectedDecoderClipId in deletedClipIds || expectedIdentity in deletedMediaIdentities) return false
            val live = (mainClips + overlayClips).find { it.id == expectedDecoderClipId } ?: return false
            return live.mediaIdentity == expectedIdentity && live.uri == sourceVideoUri
        }

        detectionJob = scope.launch(Dispatchers.Default) {
            var retriever: MediaMetadataRetriever? = null
            var frameBitmap: Bitmap? = null
            try {
                try {
                    retriever = MediaMetadataRetriever()
                    var opened = false
                    if (sourceVideoUri.scheme == "file" && !sourceVideoUri.path.isNullOrBlank()) {
                        try {
                            retriever.setDataSource(sourceVideoUri.path)
                            opened = true
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        try {
                            ctx.contentResolver.openFileDescriptor(sourceVideoUri, "r")?.use { pfd ->
                                retriever.setDataSource(pfd.fileDescriptor)
                                opened = true
                            }
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        retriever.setDataSource(ctx, sourceVideoUri)
                    }

                    if (coroutineContext.isActive && isDetStillValid()) {
                        try {
                            val rawBitmap = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
                            if (rawBitmap != null) {
                                val maxDim = maxOf(rawBitmap.width, rawBitmap.height)
                                if (maxDim > 720) {
                                    val scale = 720f / maxDim
                                    val targetW = (rawBitmap.width * scale).toInt().coerceAtLeast(1)
                                    val targetH = (rawBitmap.height * scale).toInt().coerceAtLeast(1)
                                    frameBitmap = Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
                                    if (frameBitmap != rawBitmap && !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                                        rawBitmap.recycle()
                                    }
                                } else {
                                    frameBitmap = rawBitmap
                                }
                            }
                        } catch (_: Exception) {
                            frameBitmap = null
                        }
                    }
                } catch (e: Exception) {
                    Log.w("VideoEditorState", "Error retrieving initial frame for $mode: ${e.message}")
                } finally {
                    try { retriever?.release() } catch (_: Exception) {}
                }

                if (!coroutineContext.isActive || !isDetStillValid()) {
                    return@launch
                }

                if (frameBitmap == null) {
                    withContext(Dispatchers.Main) {
                        if (!isDetStillValid()) return@withContext
                        isDetectingTarget = false
                        val msg = "Frame extraction failed: could not decode current video frame for $mode detection"
                        motionTrackErrorMessage = msg
                        notify(msg)
                    }
                    return@launch
                }

                val session = try {
                    MediaPipeMotionTracker.initializeMotionTracker(ctx, mode)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.e("VideoEditorState", "MediaPipe initialization failed for $mode: ${t.message}", t)
                    MediaPipeMotionTracker.TrackerSession(
                        mode = mode,
                        faceLandmarker = null,
                        poseLandmarker = null,
                        isReady = false,
                        errorMessage = "Tracking model failed to initialize ($mode): ${t.message}"
                    )
                }
                val initError = if (!session.isReady) session.errorMessage else null
                var candidates = emptyList<MediaPipeMotionTracker.DetectionResult>()
                try {
                    if (session.isReady && coroutineContext.isActive && isDetStillValid()) {
                        when (mode) {
                            "Face" -> {
                                candidates = MediaPipeMotionTracker.detectAllFacesWithMediaPipe(
                                    bitmap = frameBitmap!!,
                                    faceLandmarker = session.faceLandmarker
                                )
                            }
                            "Body" -> {
                                candidates = MediaPipeMotionTracker.detectAllBodiesWithMediaPipe(
                                    bitmap = frameBitmap!!,
                                    poseLandmarker = session.poseLandmarker
                                )
                            }
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.e("VideoEditorState", "MediaPipe detection failed for $mode: ${t.message}", t)
                } finally {
                    try { session.close() } catch (_: Throwable) {}
                }

                withContext(Dispatchers.Main) {
                    if (!isDetStillValid()) return@withContext
                    isDetectingTarget = false
                    candidateTargets = candidates
                    selectedCandidateIndex = 0
                    if (candidates.isNotEmpty()) {
                        motionTrackMode = mode
                        val chosen = candidates.minByOrNull {
                            kotlin.math.hypot(it.point.x - 0.5f, it.point.y - 0.5f)
                        } ?: candidates.first()
                        val chosenIdx = candidates.indexOf(chosen)
                        selectedCandidateIndex = chosenIdx

                        val normX = chosen.point.x.coerceIn(0.02f, 0.98f)
                        val normY = chosen.point.y.coerceIn(0.02f, 0.98f)
                        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
                        trackTargetX = (normX - 0.5f) * videoDisplayW
                        trackTargetY = (normY - 0.5f) * videoDisplayH
                        motionTrackAnchorX = normX
                        motionTrackAnchorY = normY

                        if (mode == "Face") {
                            motionTrackObjectSize = (chosen.appearance?.width ?: 0.08f).coerceIn(0.04f, 0.22f)
                        } else if (mode == "Body") {
                            motionTrackObjectSize = (chosen.appearance?.width ?: 0.12f).coerceIn(0.05f, 0.28f)
                        }

                        val bmp = frameBitmap!!
                        val cx = (normX * bmp.width).roundToInt()
                        val cy = (normY * bmp.height).roundToInt()
                        val kSize = (kotlin.math.min(bmp.width, bmp.height) * motionTrackObjectSize).roundToInt().coerceIn(20, 64).let { if (it % 2 != 0) it + 1 else it }
                        savedTrackingTemplate = MediaPipeMotionTracker.extractTemplate(bmp, cx, cy, kSize)

                        val countMsg = if (candidates.size > 1) {
                            "✓ ${candidates.size} $mode targets found! Tap candidate on preview to choose, or press Start Tracking."
                        } else {
                            "✓ $mode detected & aim locked. Press Start Tracking to track."
                        }
                        notify(countMsg)
                    } else {
                        savedTrackingTemplate = null
                        val failureMsg = initError ?: when (mode) {
                            "Face" -> "No subject detected: no face found. Use Custom"
                            "Body" -> "No subject detected: no body found in video. Use Custom"
                            else -> "No subject detected in video. Use Custom"
                        }
                        motionTrackErrorMessage = failureMsg
                        notify(failureMsg)
                    }
                }
            } finally {
                if (!android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                    try { frameBitmap?.recycle() } catch (_: Exception) {}
                }
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    if (sessionToken == activeDetectionSessionId && isDetectingTarget) {
                        isDetectingTarget = false
                    }
                }
            }
        }
    }

    fun selectCandidateTarget(index: Int) {
        if (index !in candidateTargets.indices) return
        selectedCandidateIndex = index
        val detection = candidateTargets[index]
        val normX = detection.point.x.coerceIn(0.02f, 0.98f)
        val normY = detection.point.y.coerceIn(0.02f, 0.98f)
        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
        trackTargetX = (normX - 0.5f) * videoDisplayW
        trackTargetY = (normY - 0.5f) * videoDisplayH
        motionTrackAnchorX = normX
        motionTrackAnchorY = normY

        if (motionTrackMode == "Face") {
            motionTrackObjectSize = (detection.appearance?.width ?: 0.08f).coerceIn(0.04f, 0.22f)
        } else if (motionTrackMode == "Body") {
            motionTrackObjectSize = (detection.appearance?.width ?: 0.12f).coerceIn(0.05f, 0.28f)
        }

        extractTemplateAtTargetAsync(normX, normY)
        notify("✓ Target #${index + 1} selected & locked. Press Start Tracking.")
    }

    fun extractTemplateAtTargetAsync(normX: Float, normY: Float) {
        val ctx = context ?: return
        val scope = coroutineScope
        val validation = validateTrackingTarget(requireVideoSource = true)
        if (!validation.isValid) {
            savedTrackingTemplate = null
            return
        }
        val sourceVideoUri = validation.sourceVideoUri ?: return
        val decoderClip = (mainClips + overlayClips).find { it.id == validation.decoderClipId } ?: validation.clip
        val clipStartSecs = decoderClip?.startSecs ?: 0f
        val clipSourceOffset = decoderClip?.sourceOffsetSecs ?: 0f
        val timeUs = ((clipSourceOffset + (currentTimeSecs - clipStartSecs).coerceAtLeast(0f)) * 1_000_000L).toLong()
        val objSize = motionTrackObjectSize
        val expectedMediaIdentity = validation.mediaIdentity
        val trackingToken = activeTrackingSessionId

        if (scope == null) {
            extractTemplateAtTarget(normX, normY)
            return
        }

        templateExtractJob?.cancel()
        templateExtractJob = scope.launch {
            val extracted = withContext(Dispatchers.IO) {
                extractTemplateBitmapInternal(ctx, sourceVideoUri, timeUs, normX, normY, objSize)
            }
            if (trackingToken == activeTrackingSessionId && activeDecoderMediaIdentity == expectedMediaIdentity) {
                savedTrackingTemplate = extracted
            }
        }
    }

    private fun extractTemplateBitmapInternal(
        ctx: Context,
        sourceVideoUri: Uri,
        timeUs: Long,
        normX: Float,
        normY: Float,
        objSize: Float
    ): MediaPipeMotionTracker.TemplateKernel? {
        val retriever = MediaMetadataRetriever()
        return try {
            var opened = false
            if (sourceVideoUri.scheme == "file" && !sourceVideoUri.path.isNullOrBlank()) {
                try {
                    retriever.setDataSource(sourceVideoUri.path)
                    opened = true
                } catch (_: Exception) {}
            }
            if (!opened) {
                try {
                    ctx.contentResolver.openFileDescriptor(sourceVideoUri, "r")?.use { pfd ->
                        retriever.setDataSource(pfd.fileDescriptor)
                        opened = true
                    }
                } catch (_: Exception) {}
            }
            if (!opened) {
                retriever.setDataSource(ctx, sourceVideoUri)
            }
            val bmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            if (bmp != null) {
                val cx = (normX * bmp.width).roundToInt()
                val cy = (normY * bmp.height).roundToInt()
                val kSize = (kotlin.math.min(bmp.width, bmp.height) * objSize).roundToInt().coerceIn(20, 64).let { if (it % 2 != 0) it + 1 else it }
                val tpl = MediaPipeMotionTracker.extractTemplate(bmp, cx, cy, kSize)
                if (!android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                    bmp.recycle()
                }
                tpl
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun extractTemplateAtTarget(normX: Float, normY: Float) {
        val ctx = context ?: return
        val validation = validateTrackingTarget(requireVideoSource = true)
        if (!validation.isValid) {
            savedTrackingTemplate = null
            return
        }
        val sourceVideoUri = validation.sourceVideoUri ?: return
        val decoderClip = (mainClips + overlayClips).find { it.id == validation.decoderClipId } ?: validation.clip
        val clipStartSecs = decoderClip?.startSecs ?: 0f
        val clipSourceOffset = decoderClip?.sourceOffsetSecs ?: 0f
        val timeUs = ((clipSourceOffset + (currentTimeSecs - clipStartSecs).coerceAtLeast(0f)) * 1_000_000L).toLong()
        savedTrackingTemplate = extractTemplateBitmapInternal(ctx, sourceVideoUri, timeUs, normX, normY, motionTrackObjectSize)
    }

    fun updateMotionTrackingBehavior(newBehavior: String) {
        motionVideoBehavior = newBehavior
        if (lastTrackingResults.isNotEmpty()) {
            val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
            val (vpW, vpH) = Pair(
                if (canvasViewportWidth > 50f) canvasViewportWidth else videoDisplayW,
                if (canvasViewportHeight > 50f) canvasViewportHeight else videoDisplayH
            )
            val effectiveTarget = resolveEffectiveTrackTarget()
            val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
                "overlay" -> getActiveOverlayClip()?.id
                "text" -> textClips.firstOrNull()?.id
                "main" -> getActiveMainClip()?.id
                else -> null
            }
            val initialTransform = preTrackingTransform ?: when (effectiveTarget) {
                "overlay" -> TransformValues(overlayPositionX, overlayPositionY, overlayScale, overlayRotation, overlayOpacity)
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                    TransformValues(clip?.posX ?: 0f, clip?.posY ?: 0f, clip?.scale ?: 1f, clip?.rotation ?: 0f, clip?.opacity ?: 1f)
                }
                else -> TransformValues(positionX, positionY, mainMediaScale, positionZRotation, mainMediaOpacity)
            }
            val flipH = when (effectiveTarget) {
                "overlay" -> isOverlayFlippedH
                "main" -> isMainFlippedH
                else -> false
            }
            val flipV = when (effectiveTarget) {
                "overlay" -> isOverlayFlippedV
                "main" -> isMainFlippedV
                else -> false
            }
            val validResults = lastTrackingResults.filter { it.isValid }
            if (validResults.isNotEmpty()) {
                val firstValid = validResults.first()
                val existingTrackKfs = customKeyframesList.filter { kf ->
                    belongPredicate(kf, effectiveTarget, effectiveClipId)
                }.sortedBy { it.timeSecs }
                val updatedKeyframes = lastTrackingResults.map { tr ->
                    val existingCurve = if (existingTrackKfs.isNotEmpty()) {
                        evaluateKeyframesWithSnap(existingTrackKfs, tr.timeSecs)
                    } else initialTransform
                    val exactMatch = existingTrackKfs.minByOrNull { kotlin.math.abs(it.timeSecs - tr.timeSecs) }
                        ?.takeIf { kotlin.math.abs(it.timeSecs - tr.timeSecs) <= 0.025f }
                    val (rawX, rawY) = computeTrackedKeyframedPosition(
                        targetNormX = tr.targetX,
                        targetNormY = tr.targetY,
                        refNormX = firstValid.targetX,
                        refNormY = firstValid.targetY,
                        behavior = motionVideoBehavior,
                        videoDisplayW = videoDisplayW,
                        videoDisplayH = videoDisplayH,
                        initialTransform = initialTransform.copy(scale = existingCurve.scale, rotation = existingCurve.rotation),
                        flipH = flipH,
                        flipV = flipV
                    )
                    val kX = rawX.coerceIn(-vpW * 2.5f, vpW * 2.5f)
                    val kY = rawY.coerceIn(-vpH * 2.5f, vpH * 2.5f)
                    CustomKeyframe(
                        timeSecs = tr.timeSecs,
                        target = effectiveTarget,
                        clipId = effectiveClipId,
                        posX = kX,
                        posY = kY,
                        scale = existingCurve.scale,
                        rotation = existingCurve.rotation,
                        opacity = existingCurve.opacity,
                        volume = exactMatch?.volume ?: 1f,
                        isManual = tr.isManual,
                        isLost = tr.isLost,
                        isScaleAnchor = exactMatch?.isScaleAnchor ?: false,
                        isRotationAnchor = exactMatch?.isRotationAnchor ?: false,
                        isOpacityAnchor = exactMatch?.isOpacityAnchor ?: false
                    )
                }
                val unaffected = customKeyframesList.filterNot { kf ->
                    belongPredicate(kf, effectiveTarget, effectiveClipId)
                }
                customKeyframesList = (unaffected + updatedKeyframes).sortedBy { it.timeSecs }.toMutableList()
                if (isFullScreenTrackingActive) {
                    applyFullScreenTracking()
                }
            }
        }
    }

    fun closeMotionTrackDrawerKeepRunning() {
        isMotionTrackMinimizedInBackground = true
        if (toolSessionName == "Motion Track" || toolSessionName == "Motion Tracker") {
            toolSessionSnapshot = null
            toolSessionName = null
        }
        activeToolSetting = null
        isChromaAimActive = false
        notify("Motion tracking continuing in background...")
    }

    fun cancelMotionTracking() {
        activeTrackingSessionId++
        activeDetectionSessionId++
        trackingJob?.cancel()
        trackingJob = null
        detectionJob?.cancel()
        detectionJob = null
        isTrackingProcessing = false
        isMotionTrackMinimizedInBackground = false
        isDetectingTarget = false
        liveTrackingPreviewBitmap = null
        motionTrackProgress = 0f
        isTrackingInProgress = false
        isTrackingLocked = false
        trackingLossDetected = false
        isFullScreenTrackingActive = false
        preFullScreenBoostFactor = null
        motionTrackErrorMessage = null
        activeDecoderMediaIdentity = null
        activeDecoderSourceUri = null
        savedTrackingTemplate = null
        candidateTargets = emptyList()
        selectedCandidateIndex = 0
        preTrackingTransform?.let { t ->
            when (selectedTrackType) {
                "overlay" -> {
                    overlayPositionX = t.x
                    overlayPositionY = t.y
                    overlayScale = t.scale
                    overlayRotation = t.rotation
                    overlayOpacity = t.opacity
                }
                "text" -> {
                    val clip = textClips.find { it.id == selectedClipId } ?: textClips.firstOrNull()
                    clip?.posX = t.x
                    clip?.posY = t.y
                }
                "main" -> {
                    positionX = t.x
                    positionY = t.y
                    mainMediaScale = t.scale
                    positionZRotation = t.rotation
                    mainMediaOpacity = t.opacity
                }
            }
        }
        preTrackingTransform = null
        preTrackingHistorySnapshot = null
        customKeyframesList = preTrackingKeyframes.toMutableList()
        pendingMotionTrackKeyframes = null
        if (toolSessionName == "Motion Track" || toolSessionName == "Motion Tracker") {
            toolSessionSnapshot = null
            toolSessionName = null
        }
        notify("Motion tracking cancelled — previous state preserved")
    }

    fun jumpToNextLostFrame() {
        if (lastTrackingResults.isEmpty()) {
            notify("No active motion tracking data")
            return
        }
        val currentT = currentTimeSecs
        val nextLost = lastTrackingResults.filter { it.timeSecs > currentT + 0.03f && it.isLost }.minByOrNull { it.timeSecs }
        if (nextLost != null) {
            currentTimeSecs = nextLost.timeSecs
            val (vW, vH) = computeVideoDisplayBounds()
            trackTargetX = (nextLost.targetX - 0.5f) * vW
            trackTargetY = (nextLost.targetY - 0.5f) * vH
            trackingLossDetected = true
            motionTrackErrorMessage = "OBJECT LOST — SELECT OBJECT AGAIN"
            notify("Jumped to lost frame at ${String.format(java.util.Locale.US, "%.2fs", nextLost.timeSecs)}")
        } else {
            notify("No more lost frames in that direction")
        }
    }

    fun jumpToPreviousLostFrame() {
        if (lastTrackingResults.isEmpty()) {
            notify("No active motion tracking data")
            return
        }
        val currentT = currentTimeSecs
        val prevLost = lastTrackingResults.filter { it.timeSecs < currentT - 0.03f && it.isLost }.maxByOrNull { it.timeSecs }
        if (prevLost != null) {
            currentTimeSecs = prevLost.timeSecs
            val (vW, vH) = computeVideoDisplayBounds()
            trackTargetX = (prevLost.targetX - 0.5f) * vW
            trackTargetY = (prevLost.targetY - 0.5f) * vH
            trackingLossDetected = true
            motionTrackErrorMessage = "OBJECT LOST — SELECT OBJECT AGAIN"
            notify("Jumped to lost frame at ${String.format(java.util.Locale.US, "%.2fs", prevLost.timeSecs)}")
        } else {
            notify("No more lost frames in that direction")
        }
    }

    /**
     * Converts a canvas tap/drag point (offset in px relative to canvas center) into underlying
     * normalized video coordinates [0.01..0.99] by inverting the layer's current rendered
     * translation, scale, rotation, and flip state (matching HTML tracker pt(e)).
     */
    fun screenOffsetToVideoNorm(
        relX: Float,
        relY: Float,
        videoDisplayW: Float,
        videoDisplayH: Float,
        transform: TransformValues,
        flipH: Boolean = false,
        flipV: Boolean = false
    ): Pair<Float, Float> {
        if (videoDisplayW <= 1f || videoDisplayH <= 1f) return Pair(0.5f, 0.5f)
        val dx = relX - transform.x
        val dy = relY - transform.y
        val rad = Math.toRadians(-transform.rotation.toDouble())
        val cosNegR = kotlin.math.cos(rad).toFloat()
        val sinNegR = kotlin.math.sin(rad).toFloat()
        val unrotX = dx * cosNegR - dy * sinNegR
        val unrotY = dx * sinNegR + dy * cosNegR
        val s = transform.scale.coerceIn(0.1f, 10f)
        val sx = if (flipH) -s else s
        val sy = if (flipV) -s else s
        val localX = unrotX / sx
        val localY = unrotY / sy
        val normX = ((localX / videoDisplayW) + 0.5f).coerceIn(0.01f, 0.99f)
        val normY = ((localY / videoDisplayH) + 0.5f).coerceIn(0.01f, 0.99f)
        return Pair(normX, normY)
    }

    fun getCurrentTargetLayerRenderTransform(): Triple<TransformValues, Boolean, Boolean> {
        val effectiveTarget = resolveEffectiveTrackTarget()
        val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
            "overlay" -> getActiveOverlayClip()?.id
            "text" -> textClips.firstOrNull()?.id
            "main" -> getActiveMainClip()?.id
            else -> null
        }
        return when (effectiveTarget) {
            "overlay" -> Triple(computeOverlayTransforms(effectiveClipId), isOverlayFlippedH, isOverlayFlippedV)
            "text" -> {
                val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                val t = if (clip != null) computeTextTransforms(clip) else TransformValues(0f, 0f, 1f, 0f, 1f)
                Triple(t, false, false)
            }
            else -> Triple(computeMainTransforms(effectiveClipId), isMainFlippedH, isMainFlippedV)
        }
    }

    fun getCurrentMotionTrackFrameLabel(): String {
        val results = lastTrackingResults
        if (results.isEmpty()) {
            val fps = selectedFps.toFloatOrNull()?.takeIf { it in 10f..120f } ?: motionTrackDetectedFps
            val fNum = (currentTimeSecs * fps).roundToInt() + 1
            return "F$fNum"
        }
        val closest = results.minByOrNull { kotlin.math.abs(it.timeSecs - currentTimeSecs) }
        val idx = (closest?.frameIndex ?: 0) + 1
        return "F$idx/${results.size}"
    }

    fun stepMotionTrackFrame(deltaFrames: Int) {
        if (isPlaying) isPlaying = false
        val results = lastTrackingResults
        if (results.isNotEmpty()) {
            val currentIdx = results.indices.minByOrNull {
                kotlin.math.abs(results[it].timeSecs - currentTimeSecs)
            } ?: 0
            val nextIdx = (currentIdx + deltaFrames).coerceIn(0, results.lastIndex)
            val targetRes = results[nextIdx]
            currentTimeSecs = targetRes.timeSecs
            trackingLossDetected = targetRes.isLost
            if (targetRes.isLost) {
                motionTrackErrorMessage = "OBJECT LOST — DRAG/TAP OBJECT TO FIX"
            } else {
                motionTrackErrorMessage = null
            }
            return
        }
        val step = effectiveFrameIntervalSecs() * deltaFrames
        val maxDur = if (totalProjectDuration > 0f) totalProjectDuration else maxProjectDurationSecs
        currentTimeSecs = (currentTimeSecs + step).coerceIn(0f, maxDur)
    }

    fun adjustTrackedVideoUniformly(
        panDeltaX: Float,
        panDeltaY: Float,
        zoomFactor: Float,
        isGestureStart: Boolean = false
    ) {
        val effectiveTarget = resolveEffectiveTrackTarget()
        val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
            "overlay" -> getActiveOverlayClip()?.id
            "text" -> textClips.firstOrNull()?.id
            "main" -> getActiveMainClip()?.id
            else -> null
        }
        if (isGestureStart) {
            saveHistorySnapshot("Full Screen Finger Zoom/Move")
        }

        val vpW = if (canvasViewportWidth > 50f) canvasViewportWidth else 360f
        val vpH = if (canvasViewportHeight > 50f) canvasViewportHeight else 480f
        val maxPanX = vpW * 3.5f
        val maxPanY = vpH * 3.5f

        val belongKfs = customKeyframesList.filter { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId)
        }

        if (belongKfs.isNotEmpty()) {
            val sampleScale = belongKfs.first().scale.coerceIn(0.1f, 10f)
            val targetSampleScale = (sampleScale * zoomFactor).coerceIn(0.35f, 5.0f)
            val actualZoom = targetSampleScale / sampleScale

            customKeyframesList = customKeyframesList.map { kf ->
                val belongs = belongPredicate(kf, effectiveTarget, effectiveClipId)
                if (belongs) {
                    val newS = (kf.scale * actualZoom).coerceIn(0.35f, 5.0f)
                    val newX = (kf.posX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                    val newY = (kf.posY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    kf.copy(posX = newX, posY = newY, scale = newS)
                } else kf
            }.toMutableList()
            preFullScreenBoostFactor = preFullScreenBoostFactor?.let { (it * actualZoom).coerceIn(0.1f, 10f) }

            when (effectiveTarget) {
                "overlay" -> {
                    overlayScale = targetSampleScale
                    overlayPositionX = (overlayPositionX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                    overlayPositionY = (overlayPositionY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    getActiveOverlayClip()?.let {
                        it.scale = overlayScale
                        it.posX = overlayPositionX
                        it.posY = overlayPositionY
                    }
                }
                "main" -> {
                    mainMediaScale = targetSampleScale
                    positionX = (positionX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                    positionY = (positionY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    getActiveMainClip()?.let {
                        it.scale = mainMediaScale
                        it.posX = positionX
                        it.posY = positionY
                    }
                }
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                    clip?.let {
                        it.scale = targetSampleScale
                        it.posX = (it.posX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                        it.posY = (it.posY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    }
                }
            }
        } else {
            when (effectiveTarget) {
                "overlay" -> {
                    val oldS = overlayScale.coerceIn(0.1f, 10f)
                    val newS = (oldS * zoomFactor).coerceIn(0.35f, 5.0f)
                    val actualZoom = newS / oldS
                    overlayScale = newS
                    overlayPositionX = (overlayPositionX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                    overlayPositionY = (overlayPositionY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    getActiveOverlayClip()?.let {
                        it.scale = overlayScale
                        it.posX = overlayPositionX
                        it.posY = overlayPositionY
                    }
                }
                else -> {
                    val oldS = mainMediaScale.coerceIn(0.1f, 10f)
                    val newS = (oldS * zoomFactor).coerceIn(0.35f, 5.0f)
                    val actualZoom = newS / oldS
                    mainMediaScale = newS
                    positionX = (positionX * actualZoom + panDeltaX).coerceIn(-maxPanX, maxPanX)
                    positionY = (positionY * actualZoom + panDeltaY).coerceIn(-maxPanY, maxPanY)
                    getActiveMainClip()?.let {
                        it.scale = mainMediaScale
                        it.posX = positionX
                        it.posY = positionY
                    }
                }
            }
        }
    }

    fun updateManualTrackingKeyframeAtCurrentTime(normX: Float, normY: Float) {
        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
        trackingLossDetected = false
        motionTrackErrorMessage = null
        if (motionTrackMode == "Custom" || !isTrackingLocked) {
            candidateTargets = emptyList()
            selectedCandidateIndex = 0
        }
        extractTemplateAtTargetAsync(normX, normY)

        if (lastTrackingResults.isNotEmpty()) {
            val currentT = currentTimeSecs
            val closest = lastTrackingResults.minByOrNull { kotlin.math.abs(it.timeSecs - currentT) }
            if (closest != null) {
                val isFirstFrame = closest.frameIndex == 0
                if (isFirstFrame) {
                    trackTargetX = (normX - 0.5f) * videoDisplayW
                    trackTargetY = (normY - 0.5f) * videoDisplayH
                    motionTrackAnchorX = normX
                    motionTrackAnchorY = normY
                }

                lastTrackingResults = lastTrackingResults.map {
                    if (it.frameIndex == closest.frameIndex) {
                        it.copy(targetX = normX, targetY = normY, isManual = true, isLost = false, isValid = true)
                    } else it
                }
                val firstValid = lastTrackingResults.firstOrNull { it.isValid } ?: closest
                val effectiveTarget = resolveEffectiveTrackTarget()
                val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
                    "overlay" -> getActiveOverlayClip()?.id
                    "text" -> textClips.firstOrNull()?.id
                    "main" -> getActiveMainClip()?.id
                    else -> null
                }
                val initTransform = preTrackingTransform ?: when (effectiveTarget) {
                    "overlay" -> TransformValues(overlayPositionX, overlayPositionY, overlayScale, overlayRotation, overlayOpacity)
                    "text" -> {
                        val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                        TransformValues(clip?.posX ?: 0f, clip?.posY ?: 0f, clip?.scale ?: 1f, clip?.rotation ?: 0f, clip?.opacity ?: 1f)
                    }
                    else -> TransformValues(positionX, positionY, mainMediaScale, positionZRotation, mainMediaOpacity)
                }
                val flipH = when (effectiveTarget) {
                    "overlay" -> isOverlayFlippedH
                    "main" -> isMainFlippedH
                    else -> false
                }
                val flipV = when (effectiveTarget) {
                    "overlay" -> isOverlayFlippedV
                    "main" -> isMainFlippedV
                    else -> false
                }

                val layerKfs = customKeyframesList.filter { kf ->
                    belongPredicate(kf, effectiveTarget, effectiveClipId)
                }.sortedBy { it.timeSecs }
                val activeKf0 = layerKfs.firstOrNull()
                val currentScale = activeKf0?.scale ?: initTransform.scale
                val currentRot = activeKf0?.rotation ?: initTransform.rotation
                val currentOpac = activeKf0?.opacity ?: initTransform.opacity
                val scaledInit = initTransform.copy(scale = currentScale, rotation = currentRot, opacity = currentOpac)

                val expected0 = computeTrackedKeyframedPosition(
                    targetNormX = firstValid.targetX,
                    targetNormY = firstValid.targetY,
                    refNormX = firstValid.targetX,
                    refNormY = firstValid.targetY,
                    behavior = motionVideoBehavior,
                    videoDisplayW = videoDisplayW,
                    videoDisplayH = videoDisplayH,
                    initialTransform = scaledInit,
                    flipH = flipH,
                    flipV = flipV
                )
                val (newRawX, newRawY) = computeTrackedKeyframedPosition(
                    targetNormX = normX,
                    targetNormY = normY,
                    refNormX = firstValid.targetX,
                    refNormY = firstValid.targetY,
                    behavior = motionVideoBehavior,
                    videoDisplayW = videoDisplayW,
                    videoDisplayH = videoDisplayH,
                    initialTransform = scaledInit,
                    flipH = flipH,
                    flipV = flipV
                )
                val panShiftX = if (activeKf0 != null) (activeKf0.posX - expected0.first) else 0f
                val panShiftY = if (activeKf0 != null) (activeKf0.posY - expected0.second) else 0f
                val newKfPosX = newRawX + panShiftX
                val newKfPosY = newRawY + panShiftY

                val snapWindow = effectiveFrameIntervalSecs() * 0.48f
                val existingKfIdx = customKeyframesList.indexOfFirst {
                    it.target == effectiveTarget &&
                    (effectiveClipId == null || it.clipId == null || it.clipId == effectiveClipId) &&
                    kotlin.math.abs(it.timeSecs - closest.timeSecs) <= maxOf(0.015f, snapWindow)
                }
                val manualKf = CustomKeyframe(
                    timeSecs = closest.timeSecs,
                    target = effectiveTarget,
                    clipId = effectiveClipId,
                    posX = newKfPosX,
                    posY = newKfPosY,
                    scale = currentScale,
                    rotation = currentRot,
                    opacity = currentOpac,
                    volume = 1f,
                    isManual = true,
                    isLost = false
                )
                val mutableKfs = customKeyframesList.toMutableList()
                if (existingKfIdx >= 0) {
                    mutableKfs[existingKfIdx] = manualKf
                } else {
                    mutableKfs.add(manualKf)
                }
                customKeyframesList = mutableKfs.sortedBy { it.timeSecs }
                currentTimeSecs = closest.timeSecs
                notify("Frame ${closest.frameIndex + 1} updated cleanly. Press Re-track from frame if needed")
                return
            }
        }
        trackTargetX = (normX - 0.5f) * videoDisplayW
        trackTargetY = (normY - 0.5f) * videoDisplayH
        motionTrackAnchorX = normX
        motionTrackAnchorY = normY
        notify("Aim position set at (${(normX * 100).toInt()}%, ${(normY * 100).toInt()}%)")
    }

    fun retrackFromCurrentFrame() {
        val validation = validateTrackingTarget(requireVideoSource = true)
        if (!validation.isValid) {
            isTrackingProcessing = false
            isTrackingInProgress = false
            isTrackingLocked = false
            motionTrackErrorMessage = validation.errorMessage
            notify(validation.errorMessage ?: "No valid video source available for motion tracking")
            return
        }
        if (lastTrackingResults.isEmpty()) {
            triggerMotionTracking()
            return
        }
        val currentT = currentTimeSecs
        val closest = lastTrackingResults.minByOrNull { kotlin.math.abs(it.timeSecs - currentT) }
        val frameIdx = closest?.frameIndex ?: 0
        triggerMotionTracking(fromFrameIndex = frameIdx)
    }

    fun triggerMotionTracking(fromFrameIndex: Int = -1) {
        if (isTrackingProcessing) {
            if (trackingJob?.isActive == true) {
                notify("Motion tracking already in progress...")
                return
            } else {
                // Recover cleanly if a prior state ever left the flag stale without an active job
                isTrackingProcessing = false
            }
        }

        // Cancel any in-flight Face/Body initial detection so it cannot race or overwrite tracking state
        activeDetectionSessionId++
        detectionJob?.cancel()
        detectionJob = null
        isDetectingTarget = false

        val validation = validateTrackingTarget(requireVideoSource = true)
        if (!validation.isValid) {
            isTrackingProcessing = false
            isTrackingInProgress = false
            isTrackingLocked = false
            trackingLossDetected = false
            liveTrackingPreviewBitmap = null
            activeDecoderMediaIdentity = null
            activeDecoderSourceUri = null
            motionTrackErrorMessage = validation.errorMessage
            notify(validation.errorMessage ?: "No video layer selected for motion tracking")
            return
        }

        val effectiveTarget = validation.trackType!!
        val targetClip = validation.clip
        val effectiveClipId = targetClip?.id ?: when (effectiveTarget) {
            "overlay" -> (getActiveOverlayClip() ?: overlayClips.firstOrNull())?.id
            "text" -> textClips.firstOrNull()?.id
            "main" -> (getActiveMainClip() ?: mainClips.firstOrNull())?.id
            else -> null
        }
        selectedTrackType = effectiveTarget
        val selectedIdValidForTrack = when (effectiveTarget) {
            "main" -> mainClips.any { it.id == selectedClipId }
            "overlay" -> overlayClips.any { it.id == selectedClipId }
            "text" -> textClips.any { it.id == selectedClipId }
            else -> selectedClipId != null
        }
        if (!selectedIdValidForTrack) {
            selectedClipId = effectiveClipId
        }

        val expectedDecoderClipId = validation.decoderClipId ?: effectiveClipId ?: ""
        val decoderClip = (mainClips + overlayClips).find { it.id == expectedDecoderClipId } ?: targetClip!!
        val sourceVideoUri = validation.sourceVideoUri!!
        val expectedDecoderIdentity = validation.mediaIdentity ?: decoderClip.mediaIdentity
        val expectedProjectId = projectId

        val clipStartSecs = decoderClip.startSecs
        val clipDurationSecs = decoderClip.durationSecs.coerceIn(0.5f, 60f)

        val fromResult = if (fromFrameIndex >= 0 && lastTrackingResults.isNotEmpty()) {
            lastTrackingResults.find { it.frameIndex == fromFrameIndex }
                ?: lastTrackingResults.minByOrNull { kotlin.math.abs(it.frameIndex - fromFrameIndex) }
        } else null

        val initialTrackSecs = if (fromResult != null) {
            fromResult.timeSecs
        } else if (currentTimeSecs >= clipStartSecs && currentTimeSecs < (clipStartSecs + clipDurationSecs - 0.5f)) {
            currentTimeSecs
        } else {
            clipStartSecs
        }
        val initialTrackDuration = ((clipStartSecs + clipDurationSecs) - initialTrackSecs).coerceIn(0.5f, 60f)
        val clipSourceOffset = decoderClip.sourceOffsetSecs
        val sourceOffsetForTrack = (clipSourceOffset + (initialTrackSecs - clipStartSecs)).coerceAtLeast(0f)

        val initialTransform = if (preTrackingTransform != null) {
            preTrackingTransform!!
        } else {
            when (effectiveTarget) {
                "overlay" -> {
                    val ovClip = overlayClips.find { it.id == effectiveClipId } ?: getActiveOverlayClip()
                    TransformValues(ovClip?.posX ?: overlayPositionX, ovClip?.posY ?: overlayPositionY, ovClip?.scale ?: overlayScale, ovClip?.rotation ?: overlayRotation, ovClip?.opacity ?: overlayOpacity)
                }
                "text" -> {
                    val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                    TransformValues(clip?.posX ?: 0f, clip?.posY ?: 0f, clip?.scale ?: 1f, clip?.rotation ?: 0f, clip?.opacity ?: 1f)
                }
                "main" -> {
                    val mClip = mainClips.find { it.id == effectiveClipId } ?: getActiveMainClip()
                    TransformValues(mClip?.posX ?: positionX, mClip?.posY ?: positionY, mClip?.scale ?: mainMediaScale, mClip?.rotation ?: positionZRotation, mClip?.opacity ?: mainMediaOpacity)
                }
                else -> TransformValues(0f, 0f, 1f, 0f, 1f)
            }
        }

        val flipH = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedH
            "main" -> isMainFlippedH
            else -> false
        }
        val flipV = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedV
            "main" -> isMainFlippedV
            else -> false
        }

        val vpW = if (canvasViewportWidth > 50f) canvasViewportWidth else 360f
        val vpH = if (canvasViewportHeight > 50f) canvasViewportHeight else 480f

        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()

        val currentAimX = ((trackTargetX + motionTrackBiasX) / videoDisplayW + 0.5f).coerceIn(0.02f, 0.98f)
        val currentAimY = ((trackTargetY + motionTrackBiasY) / videoDisplayH + 0.5f).coerceIn(0.02f, 0.98f)
        val candPt = if ((motionTrackMode == "Face" || motionTrackMode == "Body") &&
            candidateTargets.isNotEmpty() && selectedCandidateIndex in candidateTargets.indices
        ) {
            candidateTargets[selectedCandidateIndex].point
        } else null

        val aimNormX = if (fromResult != null) {
            fromResult.targetX
        } else if (candPt != null) {
            candPt.x
        } else if (motionTrackAnchorX in 0.01f..0.99f) {
            motionTrackAnchorX
        } else {
            currentAimX
        }
        val aimNormY = if (fromResult != null) {
            fromResult.targetY
        } else if (candPt != null) {
            candPt.y
        } else if (motionTrackAnchorY in 0.01f..0.99f) {
            motionTrackAnchorY
        } else {
            currentAimY
        }

        motionTrackAnchorX = aimNormX
        motionTrackAnchorY = aimNormY

        if (isPlaying) isPlaying = false
        preTrackingHistorySnapshot = toolSessionSnapshot ?: captureCurrentState("Motion Tracking ($motionTrackMode)")

        preTrackingTransform = initialTransform
        if (fromFrameIndex < 0) {
            preTrackingKeyframes = customKeyframesList.toList()
            lastTrackingResults = emptyList()
        }
        motionTrackErrorMessage = null

        trackingJob?.cancel()
        val scope = coroutineScope
        val ctx = context
        if (scope != null && ctx != null) {
            val sessionToken = ++activeTrackingSessionId
            activeDecoderSourceUri = sourceVideoUri
            activeDecoderMediaIdentity = expectedDecoderIdentity

            fun isTrackingSessionStillValid(): Boolean {
                if (sessionToken != activeTrackingSessionId) return false
                if (projectId != expectedProjectId) return false
                if (expectedDecoderClipId in deletedClipIds || expectedDecoderIdentity in deletedMediaIdentities) return false
                if (effectiveClipId != null && effectiveClipId in deletedClipIds) return false
                val liveDecoder = (mainClips + overlayClips).find { it.id == expectedDecoderClipId } ?: return false
                if (liveDecoder.mediaIdentity != expectedDecoderIdentity || liveDecoder.uri != sourceVideoUri) return false
                if (effectiveTarget == "text" && textClips.none { it.id == effectiveClipId } && !hasTextLayer) return false
                return true
            }

            isTrackingProcessing = true
            liveTrackingPreviewBitmap = null
            motionTrackProgress = 0f
            trackingLossDetected = false

            trackingJob = scope.launch(Dispatchers.Main) {
                try {
                    if (!isTrackingSessionStillValid()) {
                        if (sessionToken == activeTrackingSessionId) {
                            isTrackingProcessing = false
                        }
                        return@launch
                    }
                    motionTrackAnchorX = aimNormX
                    motionTrackAnchorY = aimNormY
                    trackTargetX = (aimNormX - 0.5f) * videoDisplayW
                    trackTargetY = (aimNormY - 0.5f) * videoDisplayH

                    val pendingPreviewBmp = AtomicReference<Bitmap?>(null)
                    val progressiveKeyframes = mutableListOf<CustomKeyframe>()
                    var firstValidNormX: Float? = if (fromFrameIndex >= 0 && lastTrackingResults.isNotEmpty()) {
                        lastTrackingResults.firstOrNull { it.isValid }?.targetX
                    } else aimNormX
                    var firstValidNormY: Float? = if (fromFrameIndex >= 0 && lastTrackingResults.isNotEmpty()) {
                        lastTrackingResults.firstOrNull { it.isValid }?.targetY
                    } else aimNormY

                    val preExistingCurveKfs = customKeyframesList.filter { kf ->
                        belongPredicate(kf, effectiveTarget, effectiveClipId)
                    }.sortedBy { it.timeSecs }
                    val hasAnimatedPreCurve = preExistingCurveKfs.map { it.scale }.distinct().size > 1 ||
                        preExistingCurveKfs.any { it.isScaleAnchor || it.isRotationAnchor || it.isOpacityAnchor }

                    val unaffectedKeyframes = customKeyframesList.filterNot { kf ->
                        belongPredicate(kf, effectiveTarget, effectiveClipId) &&
                            kf.timeSecs >= initialTrackSecs &&
                            kf.timeSecs <= (initialTrackSecs + initialTrackDuration)
                    }.toMutableList()

                    var lastProgressDispatch = -1f
                    var terminalFailureMessage: String? = null
                    var terminalResults: List<MediaPipeMotionTracker.TrackingResult>? = null
                    var objectLostTriggered = false

                    MediaPipeMotionTracker.processFullVideoTracking(
                        context = ctx,
                        videoUri = sourceVideoUri,
                        mode = motionTrackMode,
                        aimNormX = aimNormX,
                        aimNormY = aimNormY,
                        startSecs = initialTrackSecs,
                        durationSecs = initialTrackDuration,
                        sourceOffsetSecs = sourceOffsetForTrack,
                        fps = selectedFps.toFloatOrNull() ?: 30f,
                        initialTemplate = savedTrackingTemplate,
                        objectSizeFraction = motionTrackObjectSize,
                        fromFrameIndex = fromFrameIndex,
                        existingTrackingResults = lastTrackingResults,
                        pauseOnLoss = true,
                        isSessionValid = { coroutineContext.isActive && isTrackingSessionStillValid() },
                        onSourceInvalid = { reason ->
                            terminalFailureMessage = reason
                        },
                        onProgress = { progress ->
                            if (isTrackingSessionStillValid() && (kotlin.math.abs(progress - lastProgressDispatch) >= 1f || progress >= 100f || lastProgressDispatch < 0f)) {
                                lastProgressDispatch = progress
                                launch(Dispatchers.Main) {
                                    if (isTrackingSessionStillValid()) {
                                        motionTrackProgress = progress
                                    }
                                }
                            }
                        },
                        onPreviewFrame = { bmp ->
                            if (isTrackingSessionStillValid()) {
                                pendingPreviewBmp.set(bmp)
                            } else {
                                try { if (!bmp.isRecycled) bmp.recycle() } catch (_: Exception) {}
                            }
                        },
                        onFrameTracked = { _, timeSecs, targetX, targetY, isValid, _, isManual, isLost ->
                            withContext(Dispatchers.Main) {
                                if (!isTrackingSessionStillValid()) return@withContext
                                val nextBmp = pendingPreviewBmp.getAndSet(null)
                                if (nextBmp != null && !nextBmp.isRecycled) {
                                    liveTrackingPreviewBitmap = nextBmp.asImageBitmap()
                                }
                                currentTimeSecs = timeSecs
                                if (isValid) {
                                    trackingLossDetected = isLost

                                    if (firstValidNormX == null) {
                                        firstValidNormX = targetX
                                        firstValidNormY = targetY
                                    }

                                    val fvX = firstValidNormX ?: targetX
                                    val fvY = firstValidNormY ?: targetY

                                    val evalCurve = if (hasAnimatedPreCurve && preExistingCurveKfs.isNotEmpty()) {
                                        evaluateKeyframesWithSnap(preExistingCurveKfs, timeSecs)
                                    } else initialTransform
                                    val exactAnchorMatch = if (hasAnimatedPreCurve) {
                                        preExistingCurveKfs.minByOrNull { kotlin.math.abs(it.timeSecs - timeSecs) }
                                            ?.takeIf { kotlin.math.abs(it.timeSecs - timeSecs) <= 0.03f }
                                    } else null

                                    val (rawX, rawY) = computeTrackedKeyframedPosition(
                                        targetNormX = targetX,
                                        targetNormY = targetY,
                                        refNormX = fvX,
                                        refNormY = fvY,
                                        behavior = motionVideoBehavior,
                                        videoDisplayW = videoDisplayW,
                                        videoDisplayH = videoDisplayH,
                                        initialTransform = initialTransform.copy(scale = evalCurve.scale, rotation = evalCurve.rotation),
                                        flipH = flipH,
                                        flipV = flipV
                                    )

                                    val kfPosX = rawX.coerceIn(-vpW * 2.5f, vpW * 2.5f)
                                    val kfPosY = rawY.coerceIn(-vpH * 2.5f, vpH * 2.5f)

                                    when (effectiveTarget) {
                                        "overlay" -> {
                                            overlayPositionX = kfPosX
                                            overlayPositionY = kfPosY
                                        }
                                        "text" -> {
                                            val clip = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                                            clip?.posX = kfPosX
                                            clip?.posY = kfPosY
                                        }
                                        "main" -> {
                                            positionX = kfPosX
                                            positionY = kfPosY
                                        }
                                    }

                                    val newKf = CustomKeyframe(
                                        timeSecs = timeSecs,
                                        target = effectiveTarget,
                                        clipId = effectiveClipId,
                                        posX = kfPosX,
                                        posY = kfPosY,
                                        scale = evalCurve.scale,
                                        rotation = evalCurve.rotation,
                                        opacity = evalCurve.opacity,
                                        volume = exactAnchorMatch?.volume ?: 1f,
                                        isManual = isManual,
                                        isLost = isLost,
                                        isScaleAnchor = exactAnchorMatch?.isScaleAnchor ?: false,
                                        isRotationAnchor = exactAnchorMatch?.isRotationAnchor ?: false,
                                        isOpacityAnchor = exactAnchorMatch?.isOpacityAnchor ?: false
                                    )

                                    if (progressiveKeyframes.isNotEmpty() && kotlin.math.abs(progressiveKeyframes.last().timeSecs - timeSecs) < 0.008f) {
                                        progressiveKeyframes[progressiveKeyframes.lastIndex] = newKf
                                    } else {
                                        progressiveKeyframes.add(newKf)
                                    }
                                    customKeyframesList = unaffectedKeyframes + progressiveKeyframes
                                } else {
                                    trackingLossDetected = true
                                }
                            }
                        },
                        onObjectLost = { _, lostTimeSecs, lostNormX, lostNormY ->
                            objectLostTriggered = true
                            launch(Dispatchers.Main) {
                                if (!isTrackingSessionStillValid()) return@launch
                                liveTrackingPreviewBitmap = null
                                currentTimeSecs = lostTimeSecs
                                trackingLossDetected = true
                                isTrackingProcessing = false
                                isMotionTrackMinimizedInBackground = false
                                isTrackingInProgress = true
                                isTrackingLocked = false
                                trackTargetX = (lostNormX - 0.5f) * videoDisplayW
                                trackTargetY = (lostNormY - 0.5f) * videoDisplayH
                                val isDrawerOpen = activeToolSetting == "Motion Track" || activeToolSetting == "Motion Tracker"
                                val msg = if (isDrawerOpen) {
                                    "OBJECT LOST — SELECT OBJECT AGAIN"
                                } else {
                                    "OBJECT LOST — Open Motion Track to re-aim"
                                }
                                motionTrackErrorMessage = "OBJECT LOST — SELECT OBJECT AGAIN"
                                notify(msg)
                            }
                        },
                        onComplete = { trackingResults ->
                            terminalResults = trackingResults
                        }
                    )

                    if (!isTrackingSessionStillValid()) return@launch

                    val errMsg = terminalFailureMessage
                    if (errMsg != null) {
                        isTrackingProcessing = false
                        isMotionTrackMinimizedInBackground = false
                        isTrackingInProgress = false
                        isTrackingLocked = false
                        liveTrackingPreviewBitmap = null
                        motionTrackProgress = 0f
                        motionTrackErrorMessage = errMsg
                        notify(errMsg)
                    } else if (terminalResults != null) {
                        val trackingResults = terminalResults!!
                        liveTrackingPreviewBitmap = null
                        lastTrackingResults = trackingResults
                        if (trackingResults.size >= 2) {
                            val dt = trackingResults[1].timeSecs - trackingResults[0].timeSecs
                            if (dt in 0.008f..0.1f) {
                                motionTrackDetectedFps = (1f / dt).coerceIn(10f, 120f)
                            }
                        }
                        val validResults = trackingResults.filter { it.isValid }
                        when (effectiveTarget) {
                            "overlay" -> {
                                overlayPositionX = initialTransform.x
                                overlayPositionY = initialTransform.y
                            }
                            "main" -> {
                                positionX = initialTransform.x
                                positionY = initialTransform.y
                            }
                        }
                        if (validResults.isNotEmpty()) {
                            val firstValid = validResults.first()
                            val completeKeyframeList = trackingResults.map { tr ->
                                val evalCurve = if (hasAnimatedPreCurve && preExistingCurveKfs.isNotEmpty()) {
                                    evaluateKeyframesWithSnap(preExistingCurveKfs, tr.timeSecs)
                                } else initialTransform
                                val exactAnchorMatch = if (hasAnimatedPreCurve) {
                                    preExistingCurveKfs.minByOrNull { kotlin.math.abs(it.timeSecs - tr.timeSecs) }
                                        ?.takeIf { kotlin.math.abs(it.timeSecs - tr.timeSecs) <= 0.03f }
                                } else null
                                val (rawX, rawY) = computeTrackedKeyframedPosition(
                                    targetNormX = tr.targetX,
                                    targetNormY = tr.targetY,
                                    refNormX = firstValid.targetX,
                                    refNormY = firstValid.targetY,
                                    behavior = motionVideoBehavior,
                                    videoDisplayW = videoDisplayW,
                                    videoDisplayH = videoDisplayH,
                                    initialTransform = initialTransform.copy(scale = evalCurve.scale, rotation = evalCurve.rotation),
                                    flipH = flipH,
                                    flipV = flipV
                                )
                                val kX = rawX.coerceIn(-vpW * 2.5f, vpW * 2.5f)
                                val kY = rawY.coerceIn(-vpH * 2.5f, vpH * 2.5f)
                                CustomKeyframe(
                                    timeSecs = tr.timeSecs,
                                    target = effectiveTarget,
                                    clipId = effectiveClipId,
                                    posX = kX,
                                    posY = kY,
                                    scale = evalCurve.scale,
                                    rotation = evalCurve.rotation,
                                    opacity = evalCurve.opacity,
                                    volume = exactAnchorMatch?.volume ?: 1f,
                                    isManual = tr.isManual,
                                    isLost = tr.isLost,
                                    isScaleAnchor = exactAnchorMatch?.isScaleAnchor ?: false,
                                    isRotationAnchor = exactAnchorMatch?.isRotationAnchor ?: false,
                                    isOpacityAnchor = exactAnchorMatch?.isOpacityAnchor ?: false
                                )
                            }

                            customKeyframesList = (unaffectedKeyframes + completeKeyframeList).sortedBy { it.timeSecs }.toMutableList()
                            val lastValid = validResults.lastOrNull()
                            if (motionAutoCropRatio != "Off" && lastValid != null) {
                                applyAutoCropToSelectedLayer(motionAutoCropRatio, lastValid.targetX, lastValid.targetY, showToast = false)
                            }
                            val isDrawerOpen = activeToolSetting == "Motion Track" ||
                                activeToolSetting == "Motion Tracker" ||
                                isInToolSession("Motion Track") ||
                                isInToolSession("Motion Tracker")
                            val endedInLoss = objectLostTriggered || trackingResults.lastOrNull()?.isLost == true
                            if (endedInLoss) {
                                commitTrackingToSelectedLayer(completeKeyframeList)
                                trackingLossDetected = true
                                isTrackingProcessing = false
                                isMotionTrackMinimizedInBackground = false
                                isTrackingInProgress = true
                                isTrackingLocked = false
                                motionTrackErrorMessage = "OBJECT LOST — SELECT OBJECT AGAIN"
                                notify(if (isDrawerOpen) "OBJECT LOST — SELECT OBJECT AGAIN" else "OBJECT LOST — Open Motion Track to re-aim")
                            } else {
                                trackingLossDetected = false
                                isMotionTrackMinimizedInBackground = false
                                motionTrackProgress = 100f
                                commitTrackingToSelectedLayer(completeKeyframeList)
                                if (isFullScreenTrackingActive) {
                                    applyFullScreenTracking()
                                }
                                notify("✓ Motion tracking complete ($motionTrackMode: ${completeKeyframeList.size} keyframes applied)")
                            }
                        } else {
                            customKeyframesList = preTrackingKeyframes.toMutableList()
                            pendingMotionTrackKeyframes = null
                            preTrackingHistorySnapshot = null
                            isTrackingProcessing = false
                            isMotionTrackMinimizedInBackground = false
                            isTrackingInProgress = false
                            isTrackingLocked = false
                            trackingLossDetected = true
                            motionTrackProgress = 0f
                            val failureMsg = when (motionTrackMode) {
                                "Face" -> "No subject detected: no face found. Use Custom"
                                "Body" -> "No subject detected: no body found in video. Use Custom"
                                else -> "No subject detected in video. Use Custom"
                            }
                            motionTrackErrorMessage = failureMsg
                            notify(failureMsg)
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.e("VideoEditorState", "Motion tracking crashed: ${t.message}", t)
                    withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        if (isTrackingSessionStillValid()) {
                            isTrackingProcessing = false
                            isMotionTrackMinimizedInBackground = false
                            isTrackingInProgress = false
                            isTrackingLocked = false
                            liveTrackingPreviewBitmap = null
                            val err = "Tracking process failed (${t.javaClass.simpleName}): ${t.message}"
                            motionTrackErrorMessage = err
                            notify(err)
                        }
                    }
                } finally {
                    withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        if (sessionToken == activeTrackingSessionId) {
                            isTrackingProcessing = false
                            isMotionTrackMinimizedInBackground = false
                            liveTrackingPreviewBitmap = null
                        }
                    }
                }
            }
        } else {
            isTrackingInProgress = false
            isTrackingLocked = false
            isTrackingProcessing = false
            val err = "Video decoder unavailable: editor context not ready"
            motionTrackErrorMessage = err
            notify(err)
        }
    }

    /**
     * Motion-adaptive decimation using Ramer-Douglas-Peucker 2D trajectory reduction.
     * Retains keyframes only at start, end, inflection points, and locations where position
     * deviates from linear interpolation by more than tolerancePixels.
     */
    fun simplifyMotionKeyframes(
        rawKeyframes: List<CustomKeyframe>,
        tolerancePixels: Float = 2.0f
    ): List<CustomKeyframe> {
        if (rawKeyframes.size <= 2) return rawKeyframes

        fun perpendicularDistance(pt: CustomKeyframe, lineStart: CustomKeyframe, lineEnd: CustomKeyframe): Float {
            val dx = lineEnd.posX - lineStart.posX
            val dy = lineEnd.posY - lineStart.posY
            val lineLenSq = dx * dx + dy * dy
            if (lineLenSq < 1e-4f) {
                val dpx = pt.posX - lineStart.posX
                val dpy = pt.posY - lineStart.posY
                return kotlin.math.hypot(dpx, dpy)
            }
            val t = (((pt.posX - lineStart.posX) * dx + (pt.posY - lineStart.posY) * dy) / lineLenSq).coerceIn(0f, 1f)
            val projX = lineStart.posX + t * dx
            val projY = lineStart.posY + t * dy
            return kotlin.math.hypot(pt.posX - projX, pt.posY - projY)
        }

        fun rdpRecursive(points: List<CustomKeyframe>, epsilon: Float): List<CustomKeyframe> {
            if (points.size <= 2) return points
            var maxDist = 0f
            var maxIndex = 0
            val start = points.first()
            val end = points.last()

            for (i in 1 until points.size - 1) {
                val dist = perpendicularDistance(points[i], start, end)
                if (dist > maxDist) {
                    maxDist = dist
                    maxIndex = i
                }
            }

            return if (maxDist > epsilon) {
                val left = rdpRecursive(points.subList(0, maxIndex + 1), epsilon)
                val right = rdpRecursive(points.subList(maxIndex, points.size), epsilon)
                left.dropLast(1) + right
            } else {
                listOf(start, end)
            }
        }

        return rdpRecursive(rawKeyframes, tolerancePixels)
    }

    /**
     * Calculates the exact display width and height of the video within the canvas preview,
     * taking into account letterboxing or pillarboxing caused by media vs viewport aspect ratios.
     */
    fun computeVideoDisplayBounds(): Pair<Float, Float> {
        val vpW = if (canvasViewportWidth > 50f) canvasViewportWidth else 360f
        val vpH = if (canvasViewportHeight > 50f) canvasViewportHeight else 480f
        val activeMainClip = getActiveMainClip()
        val activeMediaUri = activeMainClip?.uri ?: mainMediaUri
        val activeMediaType = activeMainClip?.mediaType ?: mainMediaType
        val ctx = context
        val mediaAspect = if (ctx != null) {
            CutoutSegmentationHelper.getMediaAspectRatio(ctx, activeMediaUri, activeMediaType)
        } else null
        val aspect = mediaAspect ?: (vpW / vpH)
        val canvasAspect = vpW / vpH
        return if (aspect > canvasAspect) {
            vpW to (vpW / aspect)
        } else {
            (vpH * aspect) to vpH
        }
    }

    fun toggleFullScreenTracking() {
        if (isFullScreenTrackingActive) {
            resetFullScreenTracking()
        } else {
            applyFullScreenTracking()
        }
    }

    fun applyFullScreenTracking() {
        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
        if (videoDisplayW <= 0f || videoDisplayH <= 0f) return

        val vpW = if (canvasViewportWidth > 50f) canvasViewportWidth else 360f
        val vpH = if (canvasViewportHeight > 50f) canvasViewportHeight else 480f

        val effectiveTarget = resolveEffectiveTrackTarget()
        val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
            "overlay" -> getActiveOverlayClip()?.id
            "text" -> textClips.firstOrNull()?.id
            else -> getActiveMainClip()?.id
        }

        val relevantKfs = customKeyframesList.filter { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId)
        }.sortedBy { it.timeSecs }

        if (relevantKfs.isEmpty()) {
            notify("No motion tracking keyframes found on current layer")
            return
        }

        val minInputScaleBaseline = relevantKfs.minOf { it.scale.coerceIn(0.1f, 10f) }.coerceIn(0.1f, 10f)
        val anchorKf = relevantKfs.first()
        val baseTransform = preTrackingTransform ?: when (effectiveTarget) {
            "overlay" -> TransformValues(overlayPositionX, overlayPositionY, minInputScaleBaseline, overlayRotation, overlayOpacity)
            "text" -> TransformValues(anchorKf.posX, anchorKf.posY, minInputScaleBaseline, anchorKf.rotation, anchorKf.opacity)
            else -> TransformValues(positionX, positionY, minInputScaleBaseline, positionZRotation, mainMediaOpacity)
        }
        if (preTrackingTransform == null) {
            preTrackingTransform = baseTransform
        }

        saveHistorySnapshot("Enable Full Screen Tracking")

        // Determine the fixed aim point in canvas pixel space relative to canvas center
        val flipH = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedH
            "main" -> isMainFlippedH
            else -> false
        }
        val flipV = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedV
            "main" -> isMainFlippedV
            else -> false
        }
        val baseS = baseTransform.scale.coerceIn(0.1f, 10f)
        val firstValid = lastTrackingResults.firstOrNull { it.isValid }
        val (aimCanvasX, aimCanvasY) = if (motionVideoBehavior == "Lock object at center (stabilize)") {
            Pair(0f, 0f)
        } else if (firstValid != null) {
            val sx = if (flipH) -baseS else baseS
            val sy = if (flipV) -baseS else baseS
            val rad = Math.toRadians(baseTransform.rotation.toDouble())
            val u = (firstValid.targetX - 0.5f) * videoDisplayW * sx
            val v = (firstValid.targetY - 0.5f) * videoDisplayH * sy
            Pair(
                baseTransform.x + (u * kotlin.math.cos(rad) - v * kotlin.math.sin(rad)).toFloat(),
                baseTransform.y + (u * kotlin.math.sin(rad) + v * kotlin.math.cos(rad)).toFloat()
            )
        } else {
            Pair(0f, 0f)
        }

        // 1. Base scale required so video completely covers canvas viewport end-to-end (pure ratio without black bars)
        val baseFillScale = maxOf(vpW / videoDisplayW, vpH / videoDisplayH, baseS, 1.0f)

        // 2. Exact scale needed so scaling (posX, posY) to preserve aim alignment still covers all canvas edges across every frame:
        //    newPos(s) = aimCanvas - B * s, where B = (aimCanvas - kf.pos) / oldScale.
        //    Condition: 0.5 * vidDisp * s - 0.5 * vp >= |aimCanvas - B * s|
        var requiredScale = baseFillScale
        for (kf in relevantKfs) {
            val oldS = kf.scale.coerceIn(0.1f, 10f)
            val bX = ((aimCanvasX - kf.posX) / oldS).coerceIn(-videoDisplayW * 0.48f, videoDisplayW * 0.48f)
            val bY = ((aimCanvasY - kf.posY) / oldS).coerceIn(-videoDisplayH * 0.48f, videoDisplayH * 0.48f)

            val denomPosX = 0.5f * videoDisplayW + bX
            val denomNegX = 0.5f * videoDisplayW - bX
            val denomPosY = 0.5f * videoDisplayH + bY
            val denomNegY = 0.5f * videoDisplayH - bY

            if (denomPosX > 1f) requiredScale = maxOf(requiredScale, (0.5f * vpW + aimCanvasX) / denomPosX)
            if (denomNegX > 1f) requiredScale = maxOf(requiredScale, (0.5f * vpW - aimCanvasX) / denomNegX)
            if (denomPosY > 1f) requiredScale = maxOf(requiredScale, (0.5f * vpH + aimCanvasY) / denomPosY)
            if (denomNegY > 1f) requiredScale = maxOf(requiredScale, (0.5f * vpH - aimCanvasY) / denomNegY)
        }

        // 3. Preserve animated zoom curves proportionally while guaranteeing minimum full-screen edge fill
        val uniformGlobalScale = (requiredScale * 1.015f).coerceIn(1.02f, 4.0f)
        val minInputScale = relevantKfs.minOf { it.scale.coerceIn(0.1f, 10f) }.coerceIn(0.1f, 10f)
        val hasAnimatedZoomCurve = relevantKfs.any { kotlin.math.abs(it.scale - minInputScale) > 0.002f }
        val zoomBoostFactor = uniformGlobalScale / minInputScale

        customKeyframesList = customKeyframesList.map { kf ->
            val belongs = belongPredicate(kf, effectiveTarget, effectiveClipId)
            if (belongs) {
                val oldS = kf.scale.coerceIn(0.1f, 10f)
                val targetKfScale = if (hasAnimatedZoomCurve) {
                    (oldS * zoomBoostFactor).coerceIn(uniformGlobalScale, 5.0f)
                } else {
                    uniformGlobalScale
                }
                val ratio = targetKfScale / oldS
                val maxAllowedPanX = maxOf(0f, (videoDisplayW * targetKfScale - vpW) / 2f)
                val maxAllowedPanY = maxOf(0f, (videoDisplayH * targetKfScale - vpH) / 2f)
                val scaledX = aimCanvasX - (aimCanvasX - kf.posX) * ratio
                val scaledY = aimCanvasY - (aimCanvasY - kf.posY) * ratio
                val boundedX = if (maxAllowedPanX > 0f) scaledX.coerceIn(-maxAllowedPanX, maxAllowedPanX) else 0f
                val boundedY = if (maxAllowedPanY > 0f) scaledY.coerceIn(-maxAllowedPanY, maxAllowedPanY) else 0f
                kf.copy(
                    scale = targetKfScale,
                    posX = boundedX,
                    posY = boundedY
                )
            } else kf
        }.sortedBy { it.timeSecs }.toMutableList()

        preFullScreenBoostFactor = if (hasAnimatedZoomCurve) zoomBoostFactor else (uniformGlobalScale / minInputScale)
        isFullScreenTrackingActive = true

        // 4. Sync active layer scale to evaluated scale at current timestamp
        val evaluatedNowScale = when (effectiveTarget) {
            "overlay" -> computeOverlayTransforms(effectiveClipId).scale
            "text" -> {
                val tc = textClips.find { it.id == effectiveClipId } ?: textClips.firstOrNull()
                if (tc != null) computeTextTransforms(tc).scale else uniformGlobalScale
            }
            else -> computeMainTransforms(effectiveClipId).scale
        }
        when (effectiveTarget) {
            "overlay" -> {
                overlayScale = evaluatedNowScale
                getActiveOverlayClip()?.scale = evaluatedNowScale
            }
            "main" -> {
                mainMediaScale = evaluatedNowScale
                getActiveMainClip()?.scale = evaluatedNowScale
            }
        }

        val modeDesc = if (hasAnimatedZoomCurve) "Animated zoom preserved + scaled for full screen" else "Single uniform zoom (${"%.2f".format(uniformGlobalScale)}x)"
        notify("✓ Full Screen Tracking: $modeDesc")
    }

    fun resetFullScreenTracking() {
        val effectiveTarget = resolveEffectiveTrackTarget()
        val effectiveClipId = selectedClipId ?: when (effectiveTarget) {
            "overlay" -> getActiveOverlayClip()?.id
            "text" -> textClips.firstOrNull()?.id
            else -> getActiveMainClip()?.id
        }

        saveHistorySnapshot("Disable Full Screen Tracking")

        val baseTransform = preTrackingTransform ?: TransformValues(0f, 0f, 1.0f, 0f, 1.0f)
        val baseScale = baseTransform.scale.coerceIn(0.1f, 10f)
        val belongingKfs = customKeyframesList.filter { kf ->
            belongPredicate(kf, effectiveTarget, effectiveClipId)
        }
        val minCurrentScale = belongingKfs.minOfOrNull { it.scale.coerceIn(0.1f, 10f) } ?: baseScale
        val hasAnimatedZoomCurve = belongingKfs.any { kotlin.math.abs(it.scale - minCurrentScale) > 0.002f }
        val restoreRatioBase = preFullScreenBoostFactor?.let { 1f / it.coerceAtLeast(0.05f) }
            ?: (baseScale / minCurrentScale.coerceAtLeast(0.1f))
        preFullScreenBoostFactor = null

        val (videoDisplayW, videoDisplayH) = computeVideoDisplayBounds()
        val vpW = if (canvasViewportWidth > 50f) canvasViewportWidth else 360f
        val vpH = if (canvasViewportHeight > 50f) canvasViewportHeight else 480f
        val flipH = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedH
            "main" -> isMainFlippedH
            else -> false
        }
        val flipV = when (effectiveTarget) {
            "overlay" -> isOverlayFlippedV
            "main" -> isMainFlippedV
            else -> false
        }

        val validResults = lastTrackingResults.filter { it.isValid }
        val resultByTime = validResults.associateBy { it.timeSecs }
        val firstValid = validResults.firstOrNull()

        customKeyframesList = customKeyframesList.map { kf ->
            val belongs = belongPredicate(kf, effectiveTarget, effectiveClipId)
            if (belongs) {
                val restoredScale = if (hasAnimatedZoomCurve) {
                    (kf.scale * restoreRatioBase).coerceIn(0.1f, 10f)
                } else {
                    baseScale
                }
                val matchingResult = resultByTime[kf.timeSecs]
                if (matchingResult != null && firstValid != null) {
                    val (rawX, rawY) = computeTrackedKeyframedPosition(
                        targetNormX = matchingResult.targetX,
                        targetNormY = matchingResult.targetY,
                        refNormX = firstValid.targetX,
                        refNormY = firstValid.targetY,
                        behavior = motionVideoBehavior,
                        videoDisplayW = videoDisplayW,
                        videoDisplayH = videoDisplayH,
                        initialTransform = baseTransform.copy(scale = restoredScale),
                        flipH = flipH,
                        flipV = flipV
                    )
                    kf.copy(
                        scale = restoredScale,
                        posX = rawX.coerceIn(-vpW * 2.5f, vpW * 2.5f),
                        posY = rawY.coerceIn(-vpH * 2.5f, vpH * 2.5f)
                    )
                } else {
                    val oldS = kf.scale.coerceIn(0.1f, 10f)
                    val ratio = restoredScale / oldS
                    kf.copy(
                        scale = restoredScale,
                        posX = kf.posX * ratio,
                        posY = kf.posY * ratio
                    )
                }
            } else kf
        }.sortedBy { it.timeSecs }.toMutableList()

        val evaluatedNowScale = when (effectiveTarget) {
            "overlay" -> computeOverlayTransforms(effectiveClipId).scale
            "main" -> computeMainTransforms(effectiveClipId).scale
            else -> baseScale
        }
        when (effectiveTarget) {
            "overlay" -> {
                overlayScale = evaluatedNowScale
                getActiveOverlayClip()?.scale = evaluatedNowScale
            }
            "main" -> {
                mainMediaScale = evaluatedNowScale
                getActiveMainClip()?.scale = evaluatedNowScale
            }
        }

        isFullScreenTrackingActive = false
        notify("Full Screen Tracking Disabled: Reset to normal scale")
    }

    internal fun clearPreTrackingIfNoKeyframes(target: String) {
        if (customKeyframesList.none { it.target == target }) {
            preTrackingTransform = null
        }
    }

    private val cachedStateHolder: EditorStateHolder by lazy { EditorStateHolder(this) }

    fun buildStateHolder(): EditorStateHolder = cachedStateHolder

    fun toggleNullCameraLayer() {
        saveHistorySnapshot(if (hasNullLayer) "Remove Null Camera" else "Add Null Camera")
        hasNullLayer = !hasNullLayer
        if (hasNullLayer) {
            if (!_trackOrder.contains("null_layer")) {
                _trackOrder = listOf("null_layer") + _trackOrder
            }
            ensureTokenInLayerOrder("null_layer", "null_layer")
            selectedTrackType = "null_layer"
            notify("3D Camera / Null Layer Activated!")
        } else {
            removeTokenFromLayerOrder("null_layer")
            notify("3D Camera Layer Removed")
        }
    }

    fun resetEntireProject() {
        saveHistorySnapshot("Reset All Edits")
        isPlaying = false
        currentTimeSecs = 0f
        val allRemoved = mainClips + overlayClips + audioClips + textClips + effectClips + adjustmentClips
        allRemoved.forEach { c ->
            deletedClipIds.add(c.id)
            deletedMediaIdentities.add(c.mediaIdentity)
        }
        invalidateTrackingSession(clearAllTrackingResults = true)
        evictMediaCaches(null)
        lastLiveTransformSnapshot.clear()
        mainClips = emptyList()
        audioClips = emptyList()
        overlayClips = emptyList()
        textClips = emptyList()
        effectClips = emptyList()
        adjustmentClips = emptyList()
        globalColorAdjust = com.example.utils.ColorAdjustParams()
        isComparingAdjustmentOriginal = false
        autoAdjustBaseParams = null
        autoAdjustIntensity = 100f
        mainMediaName = null
        mainMediaUri = null
        mainMediaType = "Video"
        overlayMediaName = null
        overlayMediaUri = null
        overlayMediaType = "Video"
        hasTextLayer = false
        hasNullLayer = false
        customKeyframesList = emptyList()
        selectedClipId = null
        selectedTrackType = null
        lockedTracks = emptySet()
        hiddenTracks = emptySet()
        checkpoints = emptyList()
        _trackOrder = listOf("null_layer", "effect", "text", "overlay", "main", "audio")
        layerOrder = emptyList()
        hasCustomPerLayerOrder = false

        positionX = 0f
        positionY = 0f
        positionZRotation = 0f
        mainMediaScale = 1.0f
        mainMediaOpacity = 1.0f
        isMainFlippedH = false
        isMainFlippedV = false

        overlayPositionX = 0f
        overlayPositionY = 0f
        overlayScale = 1.0f
        overlayRotation = 0f
        overlayOpacity = 1.0f
        isOverlayFlippedH = false
        isOverlayFlippedV = false

        cropLeft = 0f
        cropTop = 0f
        cropRight = 100f
        cropBottom = 100f
        isCircleCrop = false
        circleCenterX = 0.5f
        circleCenterY = 0.5f
        circleSizePct = 80f
        activeCropPreset = "Free"
        overlayCropLeft = 0f
        overlayCropTop = 0f
        overlayCropRight = 100f
        overlayCropBottom = 100f
        isOverlayCircleCrop = false
        overlayCircleCenterX = 0.5f
        overlayCircleCenterY = 0.5f
        overlayCircleSizePct = 80f
        overlayCropPreset = "Free"

        speedMultiplier = 1.0f
        selectedFilterName = "None"
        filterIntensity = 0f
        selectedEffectName = "None"
        effectIntensity = 0f
        colorBrightnessValue = 50f
        colorContrastValue = 50f
        colorSaturationValue = 60f
        imageSharpnessValue = 50f
        chromaKeyEnabled = false
        cancelChromaKeyBake(deleteCachedFrames = false)
        completedChromaSignatures = emptyMap()
        ChromaKeyFrameBaker.clearAllCache(context)
        isChromaProcessing = false
        chromaProcessingProgress = 0f
        isChromaAimActive = false
        isChromaAimDragging = false
        aiCutoutEnabled = false
        aiCutoutFeather = 0f
        aiCutoutObjectAdjust = 50f
        aiCutoutTargetMode = "Object"
        aiCutoutActionMode = "KEEP_OBJECT"
        aiCutoutEngine = com.example.utils.MediaPipeCutoutEngine.ENGINE_SAM3_1
        aiCutoutAnchorX = 0.5f
        aiCutoutAnchorY = 0.5f
        aiCutoutCustomPoints = emptyList()
        sam2InstallStatusText = null
        isSam2ModelInstalling = false
        sam2InstallProgress = 0f
        cancelCutoutBake(deleteCachedFrames = false)
        completedCutoutSignatures = emptyMap()
        com.example.utils.CutoutFrameBaker.clearAllCache(context)
        cutoutPreviewMaskBitmap = null
        cutoutPreviewClipId = null
        isCutoutPreviewDetecting = false
        isCutoutAimDragging = false
        motionBlurEnabled = false
        isShakeEffectEnabled = false
        blurEffectAmount = 0f
        nullCameraPanX = 0f
        nullCameraPanY = 0f
        nullCameraZoom = 1f
        nullCameraRotation = 0f
        nullCamera3DTilt = 0f
        activeToolSetting = null
        showResetConfirmationDialog = false
        notify("Project edits completely reset!")
    }
}

@Composable
fun rememberVideoEditorState(
    initialRatio: String = "9:16",
    coroutineScope: CoroutineScope = rememberCoroutineScope()
): VideoEditorState {
    return remember {
        VideoEditorState(
            initialRatio = initialRatio,
            coroutineScope = coroutineScope
        )
    }
}
