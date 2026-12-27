package com.example.ui.screens

import android.net.Uri
import android.os.Build
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ui.theme.AccentPrimary
import com.example.util.VideoThumbnailHelper
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.CutoutSegmentationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun FullscreenPreviewOverlay(
    currentRatio: String,
    customRatioValue: Float,
    mainMediaName: String?,
    mainMediaUri: Uri?,
    mainMediaType: String,
    isPlaying: Boolean,
    currentTimeSecs: Float,
    maxProjectDurationSecs: Float,
    speedMultiplier: Float,
    positionX: Float,
    positionY: Float,
    hasTextLayer: Boolean,
    textLayerContent: String,
    overlayMediaName: String?,
    overlayMediaUri: Uri?,
    overlayMediaType: String,
    overlayPositionX: Float,
    overlayPositionY: Float,
    selectedTrackType: String?,
    onPlayPauseToggle: () -> Unit,
    onSeek: (Float) -> Unit,
    onRewind: () -> Unit,
    onClose: () -> Unit,
    onAddMediaClick: () -> Unit,
    editorState: VideoEditorState? = null,
    mainExoPlayer: ExoPlayer? = null,
    overlayExoPlayer: ExoPlayer? = null
) {
    val context = LocalContext.current
    val ratioFloat = when (currentRatio) {
        "9:16" -> 9f / 16f
        "16:9" -> 16f / 9f
        "1:1" -> 1f
        "4:3" -> 4f / 3f
        else -> customRatioValue.coerceIn(0.25f, 3.0f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) { /* intercept click-throughs */ },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header Info
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FULLSCREEN CINEMATIC PREVIEW",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.15f), CircleShape)
                        .size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Fullscreen",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Core Unified Compositor Frame Area (identical Z-order, transforms, crops, circles & coordinates as EditorCanvasView)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .aspectRatio(ratioFloat, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(16.dp))
                        .border(2.dp, Color(0xFF222222), RoundedCornerShape(16.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val hasAnyVisual = mainMediaName != null ||
                        overlayMediaName != null ||
                        hasTextLayer ||
                        (editorState?.mainClips?.isNotEmpty() == true) ||
                        (editorState?.overlayClips?.isNotEmpty() == true) ||
                        (editorState?.textClips?.isNotEmpty() == true)

                    if (!hasAnyVisual) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { onAddMediaClick() },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, tint = Color(0xFFA78BFA), modifier = Modifier.size(36.dp))
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("No Video Loaded", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Tap here to upload a video or photo from gallery", color = Color.Gray, fontSize = 10.sp)
                        }
                    } else {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val canvasW = maxWidth
                            val canvasH = maxHeight
                            val fsWpx = constraints.maxWidth.toFloat().coerceAtLeast(10f)
                            val fsHpx = constraints.maxHeight.toFloat().coerceAtLeast(10f)
                            val vpW = (editorState?.canvasViewportWidth ?: fsWpx).coerceAtLeast(10f)
                            val vpH = (editorState?.canvasViewportHeight ?: fsHpx).coerceAtLeast(10f)
                            val fsScaleX = fsWpx / vpW
                            val fsScaleY = fsHpx / vpH

                            val renderTokens = (editorState?.getOrderedLayerTokens() ?: listOf("main", "overlay", "effect", "audio", "text")).reversed()
                            val fsMainClip = editorState?.getActiveMainClip()?.takeIf { it.mediaIdentity !in editorState.deletedMediaIdentities }
                            val fsOverlays: List<TimelineClip> = if (editorState != null) {
                                (editorState.getAllActiveOverlayClips() + listOfNotNull(editorState.getSelectedClip()?.takeIf { it.trackType == "overlay" }))
                                    .distinctBy { it.id }
                                    .ifEmpty { listOfNotNull(editorState.getActiveOverlayClip()) }
                                    .filter { !it.isHidden && it.mediaIdentity !in editorState.deletedMediaIdentities }
                            } else if (overlayMediaName != null || overlayMediaUri != null) {
                                listOf(
                                    TimelineClip(
                                        trackType = "overlay",
                                        name = overlayMediaName ?: "Overlay",
                                        uri = overlayMediaUri,
                                        mediaType = overlayMediaType,
                                        posX = overlayPositionX,
                                        posY = overlayPositionY
                                    )
                                )
                            } else emptyList()
                            val fsOverlayById = fsOverlays.associateBy { it.id }
                            val primaryFullscreenOverlayVideoId = fsOverlays
                                .filter { it.mediaType == "Video" && (it.uri ?: overlayMediaUri) != null }
                                .let { list ->
                                    list.find { it.id == editorState?.selectedClipId }?.id ?: list.firstOrNull()?.id
                                }
                            val fsTextClips = if (editorState != null && editorState.textClips.isNotEmpty()) {
                                val matching = editorState.textClips.filter {
                                    !it.isHidden &&
                                        currentTimeSecs >= it.startSecs - 0.02f &&
                                        currentTimeSecs <= it.startSecs + it.durationSecs + 0.02f
                                }
                                val selectedText = editorState.getSelectedClip()?.takeIf { it.trackType == "text" && !it.isHidden }
                                (matching + listOfNotNull(selectedText)).distinctBy { it.id }
                            } else if (hasTextLayer) {
                                listOf(TimelineClip(id = "legacy_text_layer", trackType = "text", name = "Text", textContent = textLayerContent, textFontStyle = editorState?.textFontStyle ?: "SansSerif"))
                            } else emptyList()
                            val fsTextById = fsTextClips.associateBy { it.id }
                            val activeVisualFs = editorState?.getActiveVisualClipForCutoutChroma()
                            val showTransparencyGrid = fsMainClip != null && (
                                fsMainClip.aiCutoutEnabled ||
                                    fsMainClip.chromaKeyEnabled ||
                                    (activeVisualFs?.id == fsMainClip.id && editorState != null && (editorState.aiCutoutEnabled || editorState.chromaKeyEnabled))
                                )
                            if (showTransparencyGrid) {
                                CutoutTransparencyCheckerboard(modifier = Modifier.fillMaxSize())
                            }
                            var fsMainRendered = false

                            renderTokens.forEach { layerToken ->
                                val resolvedClip = if (layerToken.startsWith("clip:")) editorState?.resolveClipByLayerToken(layerToken) else null
                                val trackKind = when {
                                    layerToken == "legacy:main" || layerToken == "main" -> "main"
                                    layerToken == "legacy:overlay" || layerToken == "overlay" -> "overlay"
                                    layerToken == "legacy:text" || layerToken == "text" -> "text"
                                    resolvedClip != null -> resolvedClip.trackType.lowercase()
                                    else -> ""
                                }
                                when (trackKind) {
                                    "main" -> {
                                        val isHidden = editorState?.hiddenTracks?.contains("main") == true
                                        val activeMainClip = if (resolvedClip != null) {
                                            resolvedClip.takeIf { it.id == fsMainClip?.id }
                                        } else if (!fsMainRendered) {
                                            fsMainClip
                                        } else {
                                            null
                                        }
                                        val activeUri = if (editorState != null) activeMainClip?.uri else mainMediaUri
                                        val activeType = if (editorState != null) (activeMainClip?.mediaType ?: "Video") else mainMediaType
                                        val activeName = if (editorState != null) activeMainClip?.name else mainMediaName

                                        if (!isHidden && (editorState == null || activeMainClip != null) && (activeName != null || activeUri != null)) {
                                            fsMainRendered = true
                                            val mainTransforms = editorState?.computeMainTransforms(activeMainClip?.id)
                                                ?: TransformValues(positionX, positionY, 1f, 0f, 1f)

                                            var mainAspectState by remember(activeUri, activeType) {
                                                mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(activeUri, activeType))
                                            }
                                            LaunchedEffect(activeUri, activeType) {
                                                if (activeUri != null && mainAspectState == null) {
                                                    mainAspectState = CutoutSegmentationHelper.resolveMediaAspectRatio(context, activeUri, activeType)
                                                }
                                            }
                                            val mainAspect = mainAspectState ?: ratioFloat

                                            val canvasAspect = canvasW.value / canvasH.value.coerceAtLeast(0.01f)
                                            val (mainBoxW, mainBoxH) = if (mainAspect > canvasAspect) {
                                                Pair(canvasW, (canvasW.value / mainAspect).dp)
                                            } else {
                                                Pair((canvasH.value * mainAspect).dp, canvasH)
                                            }

                                            val isSelectedMain = activeMainClip == null ||
                                                (editorState != null && editorState.selectedTrackType == "main" &&
                                                    (editorState.selectedClipId == activeMainClip.id || (editorState.selectedClipId == null && editorState.resolveActiveCropMainClip()?.id == activeMainClip.id)))
                                            val isMainChromaTarget = editorState != null && isSelectedMain
                                            val useLiveMainCrop = editorState == null || isSelectedMain
                                            val mCL = if (useLiveMainCrop) (editorState?.cropLeft ?: 0f) else (activeMainClip?.cropLeft ?: 0f)
                                            val mCT = if (useLiveMainCrop) (editorState?.cropTop ?: 0f) else (activeMainClip?.cropTop ?: 0f)
                                            val mCR = if (useLiveMainCrop) (editorState?.cropRight ?: 100f) else (activeMainClip?.cropRight ?: 100f)
                                            val mCB = if (useLiveMainCrop) (editorState?.cropBottom ?: 100f) else (activeMainClip?.cropBottom ?: 100f)
                                            val mCircle = if (useLiveMainCrop) (editorState?.isCircleCrop ?: false) else (activeMainClip?.isCircleCrop ?: false)
                                            val mCcX = if (useLiveMainCrop) (editorState?.circleCenterX ?: 0.5f) else (activeMainClip?.circleCenterX ?: 0.5f)
                                            val mCcY = if (useLiveMainCrop) (editorState?.circleCenterY ?: 0.5f) else (activeMainClip?.circleCenterY ?: 0.5f)
                                            val mCSize = if (useLiveMainCrop) (editorState?.circleSizePct ?: 80f) else (activeMainClip?.circleSizePct ?: 80f)
                                            val hasMainCrop = mCL > 0.05f || mCT > 0.05f || mCR < 99.95f || mCB < 99.95f || mCircle
                                            val mMaskShape = if (isSelectedMain && editorState != null) editorState.maskShape else (activeMainClip?.maskShape ?: "None")
                                            val mMaskSize = if (isSelectedMain && editorState != null) editorState.maskSize else (activeMainClip?.maskSize ?: 100f)
                                            val mMaskRotation = if (isSelectedMain && editorState != null) editorState.maskRotation else (activeMainClip?.maskRotation ?: 0f)
                                            val mMaskInverted = if (isSelectedMain && editorState != null) editorState.isMaskInverted else (activeMainClip?.isMaskInverted ?: false)
                                            val hasMainMask = mMaskShape != "None"

                                            val mainAiCutout = if (isMainChromaTarget) (editorState?.aiCutoutEnabled ?: false) else (activeMainClip?.aiCutoutEnabled ?: false)
                                            val mainAiFeather = if (isMainChromaTarget) (editorState?.aiCutoutFeather ?: 0f) else (activeMainClip?.aiCutoutFeather ?: 0f)
                                            val mainAiObjectAdjust = if (isMainChromaTarget) (editorState?.aiCutoutObjectAdjust ?: 50f) else (activeMainClip?.aiCutoutObjectAdjust ?: 50f)
                                            val mainAiTargetMode = if (isMainChromaTarget) (editorState?.aiCutoutTargetMode ?: "Object") else (activeMainClip?.aiCutoutTargetMode ?: "Object")
                                            val mainAiActionMode = if (isMainChromaTarget) (editorState?.aiCutoutActionMode ?: "KEEP_OBJECT") else (activeMainClip?.aiCutoutActionMode ?: "KEEP_OBJECT")
                                            val mainAiEngine = if (isMainChromaTarget) (editorState?.aiCutoutEngine ?: "SAM_3_1") else (activeMainClip?.aiCutoutEngine ?: "SAM_3_1")
                                            val mainAiAnchorX = if (isMainChromaTarget) (editorState?.aiCutoutAnchorX ?: 0.5f) else (activeMainClip?.aiCutoutAnchorX ?: 0.5f)
                                            val mainAiAnchorY = if (isMainChromaTarget) (editorState?.aiCutoutAnchorY ?: 0.5f) else (activeMainClip?.aiCutoutAnchorY ?: 0.5f)
                                            val mainAiCustomPoints = if (isMainChromaTarget) (editorState?.aiCutoutCustomPoints ?: emptyList()) else (activeMainClip?.aiCutoutCustomPoints ?: emptyList())
                                            val mainChromaEnabled = if (isMainChromaTarget) (editorState?.chromaKeyEnabled ?: false) else (activeMainClip?.chromaKeyEnabled ?: false)
                                            val mainChromaColorArgb = if (isMainChromaTarget) (editorState?.chromaCustomColor?.toArgb() ?: 0xFF10B981.toInt()) else (activeMainClip?.chromaCustomColor?.toArgb() ?: 0xFF10B981.toInt())
                                            val mainChromaThreshold = if (isMainChromaTarget) (editorState?.chromaKeyThreshold ?: 50f) else (activeMainClip?.chromaKeyThreshold ?: 50f)
                                            val mainChromaFeather = if (isMainChromaTarget) (editorState?.chromaKeyFeather ?: 15f) else (activeMainClip?.chromaKeyFeather ?: 15f)
                                            val mainChromaSpill = if (isMainChromaTarget) (editorState?.chromaKeySpill ?: 20f) else (activeMainClip?.chromaKeySpill ?: 20f)
                                            val mainNeedsCpuEffect = mainAiCutout || mainChromaEnabled
                                            val effectiveMainAdjust = editorState?.resolveEffectiveAdjustmentsForClip(activeMainClip)
                                                ?: com.example.utils.ColorAdjustParams()
                                            val mainAdjustSig = effectiveMainAdjust.signatureKey()
                                            val mainNeedsAdvancedAdjust = !effectiveMainAdjust.isNeutral() && effectiveMainAdjust.needsAdvancedPixelPass()
                                            val mainFastColorFilter = if (!mainNeedsAdvancedAdjust) effectiveMainAdjust.toComposeColorFilterOrNull() else null

                                            val mainCutoutSig = if (mainAiCutout && activeMainClip != null && editorState != null) {
                                                editorState.getCutoutSignatureForClip(activeMainClip, isMainChromaTarget)
                                            } else ""
                                            val mainHasCutoutBaked = mainAiCutout && activeUri != null && activeMainClip != null && editorState != null && (
                                                editorState.completedCutoutSignatures[activeMainClip.id] == mainCutoutSig ||
                                                    com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeMainClip.id, mainCutoutSig)
                                                )

                                            var mainProcessedBitmap by remember(activeMainClip?.mediaIdentity, activeUri) {
                                                mutableStateOf<android.graphics.Bitmap?>(null)
                                            }
                                            val latestFsTimeSecs by rememberUpdatedState(currentTimeSecs)
                                            LaunchedEffect(
                                                activeMainClip?.id,
                                                activeUri,
                                                activeType,
                                                mainAiCutout,
                                                mainAiFeather,
                                                mainAiObjectAdjust,
                                                mainAiTargetMode,
                                                mainAiActionMode,
                                                mainAiEngine,
                                                mainAiAnchorX,
                                                mainAiAnchorY,
                                                mainAiCustomPoints,
                                                mainChromaEnabled,
                                                mainChromaColorArgb,
                                                mainChromaThreshold,
                                                mainChromaFeather,
                                                mainChromaSpill,
                                                editorState?.chromaBakeVersion,
                                                activeMainClip?.id?.let { editorState?.completedChromaSignatures?.get(it) },
                                                editorState?.cutoutBakeVersion,
                                                activeMainClip?.id?.let { editorState?.completedCutoutSignatures?.get(it) },
                                                editorState?.isCutoutBaking,
                                                editorState?.activeCutoutBakeClipId
                                            ) {
                                                if (mainNeedsCpuEffect && activeUri != null) {
                                                    snapshotFlow { latestFsTimeSecs }
                                                        .distinctUntilChanged()
                                                        .conflate()
                                                        .collect { curSecs ->
                                                            val localTime = if (activeMainClip != null) {
                                                                (activeMainClip.sourceOffsetSecs +
                                                                    (curSecs - activeMainClip.startSecs).coerceAtLeast(0f) *
                                                                    activeMainClip.speedMultiplier).coerceAtLeast(0f)
                                                            } else curSecs.coerceAtLeast(0f)

                                                            val isBakingThisFs = editorState?.isCutoutBaking == true && editorState.activeCutoutBakeClipId == activeMainClip?.id
                                                            val bakedCutout = if (mainAiCutout && activeMainClip != null && editorState != null) {
                                                                val cutoutSig = if (isBakingThisFs && !editorState.activeCutoutBakeSignature.isNullOrEmpty()) {
                                                                    editorState.activeCutoutBakeSignature!!
                                                                } else {
                                                                    editorState.getCutoutSignatureForClip(activeMainClip, isMainChromaTarget)
                                                                }
                                                                val hasCutoutBaked = editorState.completedCutoutSignatures[activeMainClip.id] == cutoutSig ||
                                                                    com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeMainClip.id, cutoutSig)
                                                                if (activeType.equals("Video", ignoreCase = true)) {
                                                                    val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(activeUri)
                                                                    val memFrame = com.example.utils.CutoutFrameBaker.getBakedFrameFromMemory(
                                                                        context = context,
                                                                        clipId = activeMainClip.id,
                                                                        signature = cutoutSig,
                                                                        localSourceTimeSecs = localTime,
                                                                        sourceOffsetSecs = activeMainClip.sourceOffsetSecs,
                                                                        fps = cachedFps
                                                                    )
                                                                    memFrame ?: if (hasCutoutBaked) {
                                                                        com.example.utils.CutoutFrameBaker.loadBakedFrame(
                                                                            context = context,
                                                                            clipId = activeMainClip.id,
                                                                            signature = cutoutSig,
                                                                            localSourceTimeSecs = localTime,
                                                                            sourceOffsetSecs = activeMainClip.sourceOffsetSecs,
                                                                            fps = cachedFps
                                                                        )
                                                                    } else null
                                                                } else if (hasCutoutBaked) {
                                                                    com.example.utils.CutoutFrameBaker.loadBakedPhotoCutout(
                                                                        context = context,
                                                                        clipId = activeMainClip.id,
                                                                        signature = cutoutSig
                                                                    )
                                                                } else null
                                                            } else null

                                                            val baked = if (bakedCutout != null) {
                                                                if (mainChromaEnabled) {
                                                                    CutoutSegmentationHelper.applyChromaKeyToBitmap(
                                                                        sourceBitmap = bakedCutout,
                                                                        keyColorInt = mainChromaColorArgb,
                                                                        thresholdPercent = mainChromaThreshold,
                                                                        featherPercent = mainChromaFeather,
                                                                        spillSuppressionPercent = mainChromaSpill
                                                                    )
                                                                } else bakedCutout
                                                            } else if (mainChromaEnabled && !mainAiCutout && activeType.equals("Video", ignoreCase = true) && activeMainClip != null && editorState != null) {
                                                                val sig = editorState.getChromaSignatureForClip(activeMainClip, isMainChromaTarget)
                                                                if (editorState.completedChromaSignatures[activeMainClip.id] == sig || ChromaKeyFrameBaker.hasBakedManifest(context, activeMainClip.id, sig)) {
                                                                    ChromaKeyFrameBaker.loadBakedFrame(
                                                                        context = context,
                                                                        clipId = activeMainClip.id,
                                                                        signature = sig,
                                                                        localSourceTimeSecs = localTime,
                                                                        sourceOffsetSecs = activeMainClip.sourceOffsetSecs,
                                                                        fps = ChromaKeyFrameBaker.getCachedNativeFps(activeUri)
                                                                    )
                                                                } else null
                                                            } else null

                                                            if (baked != null) {
                                                                mainProcessedBitmap = baked
                                                            } else if (activeType.equals("Video", ignoreCase = true) && (editorState?.isChromaBaking == true || editorState?.isCutoutBaking == true)) {
                                                                mainProcessedBitmap = null
                                                            } else {
                                                                mainProcessedBitmap = try {
                                                                    CutoutSegmentationHelper.getProcessedBitmapCached(
                                                                        context = context,
                                                                        uri = activeUri,
                                                                        mediaType = activeType,
                                                                        timestampSecs = localTime,
                                                                        enableCutout = mainAiCutout,
                                                                        cutoutFeather = mainAiFeather,
                                                                        maxPreviewDim = if (activeType.equals("Video", ignoreCase = true)) {
                                                                            CutoutSegmentationHelper.MAX_CUTOUT_PREVIEW_DIM
                                                                        } else {
                                                                            CutoutSegmentationHelper.MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM
                                                                        },
                                                                        cutoutTargetMode = mainAiTargetMode,
                                                                        cutoutActionMode = mainAiActionMode,
                                                                        cutoutAnchorX = mainAiAnchorX,
                                                                        cutoutAnchorY = mainAiAnchorY,
                                                                        cutoutObjectAdjust = mainAiObjectAdjust,
                                                                        cutoutCustomPoints = mainAiCustomPoints,
                                                                        cutoutEngine = mainAiEngine,
                                                                        enableChroma = mainChromaEnabled,
                                                                        chromaKeyColorInt = mainChromaColorArgb,
                                                                        chromaThreshold = mainChromaThreshold,
                                                                        chromaFeather = mainChromaFeather,
                                                                        chromaSpill = mainChromaSpill
                                                                    )
                                                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                                                    throw ce
                                                                } catch (_: Throwable) {
                                                                    null
                                                                }
                                                            }
                                                        }
                                                } else {
                                                    mainProcessedBitmap = null
                                                }
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .size(mainBoxW, mainBoxH)
                                                    .align(Alignment.Center)
                                                    .offset {
                                                        IntOffset(
                                                            (mainTransforms.x * fsScaleX).roundToInt(),
                                                            (mainTransforms.y * fsScaleY).roundToInt()
                                                        )
                                                    }
                                                    .graphicsLayer {
                                                        scaleX = mainTransforms.scale
                                                        scaleY = mainTransforms.scale
                                                        rotationZ = mainTransforms.rotation
                                                        alpha = mainTransforms.opacity
                                                        transformOrigin = TransformOrigin.Center
                                                        if (hasMainCrop || hasMainMask) {
                                                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                                        }
                                                        if (editorState != null && editorState.blurEffectAmount > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                                            val bRad = (editorState.blurEffectAmount / 100f) * 35f
                                                            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                                                bRad.coerceAtLeast(1f), bRad.coerceAtLeast(1f), android.graphics.Shader.TileMode.CLAMP
                                                            ).asComposeRenderEffect()
                                                        }
                                                    }
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .then(
                                                            if (hasMainCrop) {
                                                                Modifier.clip(CropPercentageShape(mCL, mCT, mCR, mCB, mCircle, mCcX, mCcY, mCSize))
                                                            } else {
                                                                Modifier
                                                            }
                                                        )
                                                        .then(
                                                            if (hasMainMask) {
                                                                Modifier.clip(VideoMaskShape(mMaskShape, mMaskSize, mMaskRotation, mMaskInverted))
                                                            } else {
                                                                Modifier
                                                            }
                                                        )
                                                        .background(if (mainNeedsCpuEffect || hasMainCrop || activeType == "Photo") Color.Transparent else Color.Black)
                                                        .drawWithContent {
                                                            drawContent()
                                                            if (editorState != null) {
                                                                val effFilter = if (isSelectedMain) editorState.selectedFilterName else (activeMainClip?.appliedFilter ?: "None")
                                                                val effFilterInt = if (isSelectedMain) editorState.filterIntensity else (activeMainClip?.filterIntensity ?: 0f)
                                                                val fInt = (effFilterInt / 100f).coerceIn(0f, 1f)
                                                                if (!effFilter.equals("None", ignoreCase = true) && fInt > 0f) {
                                                                    val fn = effFilter.lowercase()
                                                                    when {
                                                                        fn.contains("vapor") -> {
                                                                            drawRect(Color(0xFFE024F4).copy(alpha = 0.20f * fInt), blendMode = BlendMode.Overlay)
                                                                            drawRect(Color(0xFF00FFFF).copy(alpha = 0.15f * fInt), blendMode = BlendMode.Color)
                                                                        }
                                                                        fn.contains("tokyo") -> {
                                                                            drawRect(Color(0xFF1E0041).copy(alpha = 0.22f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFF0D68F3).copy(alpha = 0.18f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("vintage") -> {
                                                                            drawRect(Color(0xFF78350F).copy(alpha = 0.25f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFFFDE68A).copy(alpha = 0.16f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("blue") || fn.contains("ice") -> {
                                                                            drawRect(Color(0xFF0284C7).copy(alpha = 0.25f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFF38BDF8).copy(alpha = 0.18f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("emerald") || fn.contains("teal") -> {
                                                                            drawRect(Color(0xFF0D9488).copy(alpha = 0.25f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFFF97316).copy(alpha = 0.12f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("sunset") -> {
                                                                            drawRect(Color(0xFFEA580C).copy(alpha = 0.25f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFFFBBF24).copy(alpha = 0.20f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("mono") || fn.contains("b&w") -> {
                                                                            drawRect(Color.Black.copy(alpha = 0.85f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color.White.copy(alpha = 0.10f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                        fn.contains("noir") -> {
                                                                            drawRect(Color.Black.copy(alpha = 0.90f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color.Black.copy(alpha = 0.35f * fInt), blendMode = BlendMode.Multiply)
                                                                        }
                                                                        fn.contains("gold") -> {
                                                                            drawRect(Color(0xFFD97706).copy(alpha = 0.22f * fInt), blendMode = BlendMode.Color)
                                                                            drawRect(Color(0xFFFEF3C7).copy(alpha = 0.15f * fInt), blendMode = BlendMode.Overlay)
                                                                        }
                                                                    }
                                                                }
                                                                val effName = if (isSelectedMain) editorState.selectedEffectName else (activeMainClip?.effectName ?: "None")
                                                                if (effName.equals("Cold Blue", ignoreCase = true)) {
                                                                    drawRect(Color(0xFF06B6D4).copy(alpha = 0.20f), blendMode = BlendMode.Screen)
                                                                } else if (effName.equals("RGB Glitch", ignoreCase = true)) {
                                                                    drawRect(Color.Red.copy(alpha = 0.12f), blendMode = BlendMode.Screen)
                                                                    drawRect(Color.Cyan.copy(alpha = 0.12f), blendMode = BlendMode.Screen)
                                                                }
                                                            }
                                                        }
                                                ) {
                                                    val mainFlipH = if (isSelectedMain && editorState != null) {
                                                        editorState.isMainFlippedH
                                                    } else {
                                                        activeMainClip?.isFlippedH ?: (editorState?.isMainFlippedH == true)
                                                    }
                                                    val mainFlipV = if (isSelectedMain && editorState != null) {
                                                        editorState.isMainFlippedV
                                                    } else {
                                                        activeMainClip?.isFlippedV ?: (editorState?.isMainFlippedV == true)
                                                    }
                                                    // Innermost Flip H/V applied inside layer crop
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .graphicsLayer {
                                                                scaleX = if (mainFlipH) -1f else 1f
                                                                scaleY = if (mainFlipV) -1f else 1f
                                                            }
                                                    ) {
                                                        val activeMainFsCpuBmp = mainProcessedBitmap?.takeIf { !it.isRecycled }
                                                        var fsMainGradedCpuBmp by remember(activeMainClip?.id, activeUri) {
                                                            mutableStateOf<android.graphics.Bitmap?>(null)
                                                        }
                                                        if (mainNeedsCpuEffect && activeMainFsCpuBmp != null) {
                                                            LaunchedEffect(activeMainFsCpuBmp, mainAdjustSig, mainNeedsAdvancedAdjust) {
                                                                fsMainGradedCpuBmp = if (mainNeedsAdvancedAdjust) {
                                                                    withContext(Dispatchers.Default) {
                                                                        com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                            source = activeMainFsCpuBmp,
                                                                            params = effectiveMainAdjust,
                                                                            frameSeed = (currentTimeSecs * 30f).toInt()
                                                                        )
                                                                    }
                                                                } else null
                                                            }
                                                            val displayFsMainBmp = (if (mainNeedsAdvancedAdjust) fsMainGradedCpuBmp else null) ?: activeMainFsCpuBmp
                                                            Image(
                                                                bitmap = displayFsMainBmp.asImageBitmap(),
                                                                contentDescription = "Fullscreen Main Cutout / Chroma",
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentScale = ContentScale.Fit,
                                                                colorFilter = if (fsMainGradedCpuBmp == null) effectiveMainAdjust.toComposeColorFilterOrNull() else null
                                                            )
                                                        } else if (activeUri != null && activeType == "Video") {
                                                            if (mainExoPlayer != null) {
                                                                key(activeMainClip?.id, activeMainClip?.mediaIdentity, activeUri) {
                                                                    Box(modifier = Modifier.fillMaxSize()) {
                                                                        var fsMainFallbackBmp by remember(activeMainClip?.id, activeUri) {
                                                                            mutableStateOf<android.graphics.Bitmap?>(null)
                                                                        }
                                                                        var fsMainAdvVideoBmp by remember(activeMainClip?.id, activeUri) {
                                                                            mutableStateOf<android.graphics.Bitmap?>(null)
                                                                        }
                                                                        val mainLocalUs = ((((currentTimeSecs - (activeMainClip?.startSecs ?: 0f)).coerceAtLeast(0f) * (activeMainClip?.speedMultiplier ?: 1f).coerceIn(0.1f, 8f) + (activeMainClip?.sourceOffsetSecs ?: 0f))) * 1_000_000L).toLong()
                                                                        val stepUs = com.example.astra.PreviewRuntime.stepUs(isPlaying)
                                                                        val mainQuantUs = (mainLocalUs / stepUs) * stepUs
                                                                        LaunchedEffect(activeUri, mainQuantUs, isPlaying, mainNeedsAdvancedAdjust, mainAdjustSig) {
                                                                            if (!mainNeedsAdvancedAdjust) {
                                                                                fsMainAdvVideoBmp = null
                                                                            }
                                                                            if (!isPlaying || (!mainNeedsAdvancedAdjust && fsMainFallbackBmp == null)) {
                                                                                val decoded = VideoThumbnailHelper.getFrameThumbnail(context, activeUri, mainQuantUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                                if (decoded != null) {
                                                                                    fsMainFallbackBmp = decoded
                                                                                    if (mainNeedsAdvancedAdjust) {
                                                                                        fsMainAdvVideoBmp = withContext(Dispatchers.Default) {
                                                                                            com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                                source = decoded,
                                                                                                params = effectiveMainAdjust,
                                                                                                frameSeed = (mainQuantUs / 1000L + 1L).toInt()
                                                                                            )
                                                                                        }
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                        fsMainFallbackBmp?.let { bmp ->
                                                                            Image(
                                                                                bitmap = bmp.asImageBitmap(),
                                                                                contentDescription = "Fullscreen Main Preview Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit,
                                                                                colorFilter = mainFastColorFilter
                                                                            )
                                                                        }
                                                                        val textureViewRef = remember(mainExoPlayer, activeMainClip?.mediaIdentity) {
                                                                            arrayOfNulls<TextureView>(1)
                                                                        }
                                                                        DisposableEffect(mainExoPlayer, activeMainClip?.mediaIdentity) {
                                                                            onDispose {
                                                                                textureViewRef[0]?.let { tv ->
                                                                                    try { mainExoPlayer.clearVideoTextureView(tv) } catch (_: Exception) {}
                                                                                }
                                                                                textureViewRef[0] = null
                                                                            }
                                                                        }
                                                                        AndroidView(
                                                                            factory = { ctx ->
                                                                                TextureView(ctx).apply {
                                                                                    layoutParams = ViewGroup.LayoutParams(
                                                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                                                    )
                                                                                    isOpaque = false
                                                                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                                                                        override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                                                                            textureViewRef[0] = this@apply
                                                                                            try {
                                                                                                mainExoPlayer.setVideoTextureView(this@apply)
                                                                                                if (!mainExoPlayer.playWhenReady) {
                                                                                                    mainExoPlayer.seekTo(mainExoPlayer.currentPosition)
                                                                                                }
                                                                                            } catch (_: Throwable) {}
                                                                                        }
                                                                                        override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                                                                                        override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                                                                                            if (textureViewRef[0] === this@apply) {
                                                                                                textureViewRef[0] = null
                                                                                            }
                                                                                            return true
                                                                                        }
                                                                                        override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
                                                                                    }
                                                                                    applyTextureViewCropOutline(
                                                                                        textureView = this,
                                                                                        hasCrop = hasMainCrop,
                                                                                        isCropToolActive = false,
                                                                                        cropLeft = mCL,
                                                                                        cropTop = mCT,
                                                                                        cropRight = mCR,
                                                                                        cropBottom = mCB,
                                                                                        isCircle = mCircle,
                                                                                        circleCenterX = mCcX,
                                                                                        circleCenterY = mCcY,
                                                                                        circleSizePct = mCSize,
                                                                                        flipH = mainFlipH,
                                                                                        flipV = mainFlipV
                                                                                    )
                                                                                    applyTextureViewColorAdjust(this, effectiveMainAdjust)
                                                                                }
                                                                            },
                                                                            update = { tv ->
                                                                                if (tv.isAvailable && textureViewRef[0] !== tv) {
                                                                                    textureViewRef[0] = tv
                                                                                    try { mainExoPlayer.setVideoTextureView(tv) } catch (_: Throwable) {}
                                                                                }
                                                                                applyTextureViewCropOutline(
                                                                                    textureView = tv,
                                                                                    hasCrop = hasMainCrop,
                                                                                    isCropToolActive = false,
                                                                                    cropLeft = mCL,
                                                                                    cropTop = mCT,
                                                                                    cropRight = mCR,
                                                                                    cropBottom = mCB,
                                                                                    isCircle = mCircle,
                                                                                    circleCenterX = mCcX,
                                                                                    circleCenterY = mCcY,
                                                                                    circleSizePct = mCSize,
                                                                                    flipH = mainFlipH,
                                                                                    flipV = mainFlipV
                                                                                )
                                                                                applyTextureViewColorAdjust(tv, effectiveMainAdjust)
                                                                            },
                                                                            modifier = Modifier.fillMaxSize()
                                                                        )
                                                                        val advFsMainBmp = fsMainAdvVideoBmp?.takeIf { !it.isRecycled }
                                                                        if (mainNeedsAdvancedAdjust && !isPlaying && advFsMainBmp != null) {
                                                                            Image(
                                                                                bitmap = advFsMainBmp.asImageBitmap(),
                                                                                contentDescription = "Graded Fullscreen Main Video Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            } else {
                                                                key(activeUri) {
                                                                    var fallbackMainBmp by remember(activeUri) {
                                                                        mutableStateOf<android.graphics.Bitmap?>(null)
                                                                    }
                                                                    var fallbackGradedMainBmp by remember(activeUri) {
                                                                        mutableStateOf<android.graphics.Bitmap?>(null)
                                                                    }
                                                                    val localUs = ((((currentTimeSecs - (activeMainClip?.startSecs ?: 0f)).coerceAtLeast(0f) * (activeMainClip?.speedMultiplier ?: 1f).coerceIn(0.1f, 8f) + (activeMainClip?.sourceOffsetSecs ?: 0f))) * 1_000_000L).toLong()
                                                                    val quantUs = com.example.astra.PreviewPolicy.sampleTime(localUs, com.example.astra.PreviewRuntime.stepUs(isPlaying))
                                                                    LaunchedEffect(activeUri, quantUs, mainNeedsAdvancedAdjust, mainAdjustSig) {
                                                                        if (!mainNeedsAdvancedAdjust) {
                                                                            fallbackGradedMainBmp = null
                                                                        }
                                                                        val decoded = VideoThumbnailHelper.getFrameThumbnail(context, activeUri, quantUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                        if (decoded != null) {
                                                                            fallbackMainBmp = decoded
                                                                            if (mainNeedsAdvancedAdjust) {
                                                                                fallbackGradedMainBmp = withContext(Dispatchers.Default) {
                                                                                    com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                        source = decoded,
                                                                                        params = effectiveMainAdjust,
                                                                                        frameSeed = (quantUs / 1000L + 1L).toInt()
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                    val dispFallback = (if (mainNeedsAdvancedAdjust) fallbackGradedMainBmp else null)?.takeIf { !it.isRecycled }
                                                                        ?: fallbackMainBmp?.takeIf { !it.isRecycled }
                                                                    dispFallback?.let { bmp ->
                                                                        Image(
                                                                            bitmap = bmp.asImageBitmap(),
                                                                            contentDescription = "Fullscreen Main Video Frame",
                                                                            modifier = Modifier.fillMaxSize(),
                                                                            contentScale = ContentScale.Fit,
                                                                            colorFilter = if (mainNeedsAdvancedAdjust && fallbackGradedMainBmp != null) null else mainFastColorFilter
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        } else if (activeUri != null && activeType == "Photo") {
                                                            var fsMainGradedPhoto by remember(activeUri) {
                                                                mutableStateOf<android.graphics.Bitmap?>(null)
                                                            }
                                                            LaunchedEffect(activeUri, mainNeedsAdvancedAdjust, mainAdjustSig) {
                                                                if (!mainNeedsAdvancedAdjust) {
                                                                    fsMainGradedPhoto = null
                                                                    return@LaunchedEffect
                                                                }
                                                                val rawPhoto = withContext(Dispatchers.IO) {
                                                                    CutoutSegmentationHelper.getRawPreviewBitmapCached(
                                                                        context = context,
                                                                        uri = activeUri,
                                                                        mediaType = "Photo",
                                                                        timestampSecs = 0f,
                                                                        maxPreviewDim = com.example.astra.PreviewRuntime.photoSide(false)
                                                                    )
                                                                }
                                                                if (rawPhoto != null) {
                                                                    fsMainGradedPhoto = withContext(Dispatchers.Default) {
                                                                        com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                            source = rawPhoto,
                                                                            params = effectiveMainAdjust,
                                                                            frameSeed = 1
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                            val advFsPhoto = fsMainGradedPhoto?.takeIf { !it.isRecycled }
                                                            if (mainNeedsAdvancedAdjust && advFsPhoto != null) {
                                                                Image(
                                                                    bitmap = advFsPhoto.asImageBitmap(),
                                                                    contentDescription = "Graded Fullscreen Photo Layer",
                                                                    modifier = Modifier.fillMaxSize(),
                                                                    contentScale = ContentScale.Fit
                                                                )
                                                            } else {
                                                                AsyncImage(
                                                                    model = ImageRequest.Builder(context)
                                                                        .data(activeUri)
                                                                        .size(coil.size.Size.ORIGINAL)
                                                                        .crossfade(false)
                                                                        .allowHardware(false)
                                                                        .build(),
                                                                    contentDescription = "Fullscreen Photo Layer",
                                                                    modifier = Modifier.fillMaxSize(),
                                                                    contentScale = ContentScale.Fit,
                                                                    colorFilter = effectiveMainAdjust.toComposeColorFilterOrNull()
                                                                )
                                                            }
                                                        } else {
                                                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                Text(
                                                                    text = activeName ?: "ACTIVE MEDIA",
                                                                    color = Color.White,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    textAlign = TextAlign.Center,
                                                                    modifier = Modifier.padding(16.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    "overlay" -> {
                                        val isHidden = editorState?.hiddenTracks?.contains("overlay") == true
                                        val activeOverlays: List<TimelineClip> = if (resolvedClip != null) {
                                            listOfNotNull(fsOverlayById[resolvedClip.id])
                                        } else {
                                            fsOverlays
                                        }

                                        if (!isHidden && activeOverlays.isNotEmpty()) {
                                            activeOverlays.forEach { ovClip ->
                                                key(ovClip.id) {
                                                    val ovUri = if (editorState != null) ovClip.uri else (ovClip.uri ?: overlayMediaUri)
                                                    val ovType = ovClip.mediaType
                                                    val isSelOv = editorState != null && editorState.selectedTrackType == "overlay" &&
                                                        (editorState.selectedClipId == ovClip.id || (editorState.selectedClipId == null && editorState.resolveActiveCropOverlayClip()?.id == ovClip.id))
                                                    val ovTransforms = editorState?.computeOverlayTransforms(ovClip.id)
                                                        ?: TransformValues(overlayPositionX, overlayPositionY, 1.2f, 0f, 1f)

                                                    var ovAspectState by remember(ovUri, ovType) {
                                                        mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(ovUri, ovType))
                                                    }
                                                    LaunchedEffect(ovUri, ovType) {
                                                        if (ovUri != null && ovAspectState == null) {
                                                            ovAspectState = CutoutSegmentationHelper.resolveMediaAspectRatio(context, ovUri, ovType)
                                                        }
                                                    }
                                                    val ovAspect = ovAspectState ?: (9f / 16f)

                                                    val (ovWVal, ovHVal) = editorState?.computeOverlayDisplayBounds(canvasW.value, canvasH.value, ovAspect)
                                                        ?: Pair(canvasW.value * 0.45f, (canvasW.value * 0.45f) / ovAspect)

                                                    val oCL = if (isSelOv) (editorState?.overlayCropLeft ?: ovClip.cropLeft) else ovClip.cropLeft
                                                    val oCT = if (isSelOv) (editorState?.overlayCropTop ?: ovClip.cropTop) else ovClip.cropTop
                                                    val oCR = if (isSelOv) (editorState?.overlayCropRight ?: ovClip.cropRight) else ovClip.cropRight
                                                    val oCB = if (isSelOv) (editorState?.overlayCropBottom ?: ovClip.cropBottom) else ovClip.cropBottom
                                                    val oCircle = if (isSelOv) (editorState?.isOverlayCircleCrop ?: ovClip.isCircleCrop) else ovClip.isCircleCrop
                                                    val oCcX = if (isSelOv) (editorState?.overlayCircleCenterX ?: ovClip.circleCenterX) else ovClip.circleCenterX
                                                    val oCcY = if (isSelOv) (editorState?.overlayCircleCenterY ?: ovClip.circleCenterY) else ovClip.circleCenterY
                                                    val oCSize = if (isSelOv) (editorState?.overlayCircleSizePct ?: ovClip.circleSizePct) else ovClip.circleSizePct
                                                    val hasOvCrop = oCL > 0.05f || oCT > 0.05f || oCR < 99.95f || oCB < 99.95f || oCircle
                                                    val oMaskShape = if (isSelOv && editorState != null) editorState.maskShape else ovClip.maskShape
                                                    val oMaskSize = if (isSelOv && editorState != null) editorState.maskSize else ovClip.maskSize
                                                    val oMaskRotation = if (isSelOv && editorState != null) editorState.maskRotation else ovClip.maskRotation
                                                    val oMaskInverted = if (isSelOv && editorState != null) editorState.isMaskInverted else ovClip.isMaskInverted
                                                    val hasOvMask = oMaskShape != "None"
                                                    val oBlend = if (isSelOv && editorState != null) editorState.overlayBlendMode else ovClip.blendMode
                                                    val oFlipH = if (isSelOv && editorState != null) editorState.isOverlayFlippedH else ovClip.isFlippedH
                                                    val oFlipV = if (isSelOv && editorState != null) editorState.isOverlayFlippedV else ovClip.isFlippedV

                                                    val ovAiCutout = if (isSelOv) (editorState?.aiCutoutEnabled ?: false) else ovClip.aiCutoutEnabled
                                                    val ovAiFeather = if (isSelOv) (editorState?.aiCutoutFeather ?: 0f) else ovClip.aiCutoutFeather
                                                    val ovAiObjectAdjust = if (isSelOv) (editorState?.aiCutoutObjectAdjust ?: 50f) else ovClip.aiCutoutObjectAdjust
                                                    val ovAiTargetMode = if (isSelOv) (editorState?.aiCutoutTargetMode ?: "Object") else ovClip.aiCutoutTargetMode
                                                    val ovAiActionMode = if (isSelOv) (editorState?.aiCutoutActionMode ?: "KEEP_OBJECT") else ovClip.aiCutoutActionMode
                                                    val ovAiEngine = if (isSelOv) (editorState?.aiCutoutEngine ?: "SAM_3_1") else ovClip.aiCutoutEngine
                                                    val ovAiAnchorX = if (isSelOv) (editorState?.aiCutoutAnchorX ?: 0.5f) else ovClip.aiCutoutAnchorX
                                                    val ovAiAnchorY = if (isSelOv) (editorState?.aiCutoutAnchorY ?: 0.5f) else ovClip.aiCutoutAnchorY
                                                    val ovAiCustomPoints = if (isSelOv) (editorState?.aiCutoutCustomPoints ?: emptyList()) else ovClip.aiCutoutCustomPoints
                                                    val ovChromaEnabled = if (isSelOv) (editorState?.chromaKeyEnabled ?: false) else ovClip.chromaKeyEnabled
                                                    val ovChromaColorArgb = if (isSelOv) (editorState?.chromaCustomColor?.toArgb() ?: 0xFF10B981.toInt()) else ovClip.chromaCustomColor.toArgb()
                                                    val ovChromaThreshold = if (isSelOv) (editorState?.chromaKeyThreshold ?: 50f) else ovClip.chromaKeyThreshold
                                                    val ovChromaFeather = if (isSelOv) (editorState?.chromaKeyFeather ?: 15f) else ovClip.chromaKeyFeather
                                                    val ovChromaSpill = if (isSelOv) (editorState?.chromaKeySpill ?: 20f) else ovClip.chromaKeySpill
                                                    val ovNeedsCpuEffect = ovAiCutout || ovChromaEnabled
                                                    val effectiveOvAdjust = editorState?.resolveEffectiveAdjustmentsForClip(ovClip)
                                                        ?: com.example.utils.ColorAdjustParams()
                                                    val ovAdjustSig = effectiveOvAdjust.signatureKey()
                                                    val ovNeedsAdvancedAdjust = !effectiveOvAdjust.isNeutral() && effectiveOvAdjust.needsAdvancedPixelPass()
                                                    val ovFastColorFilter = if (!ovNeedsAdvancedAdjust) effectiveOvAdjust.toComposeColorFilterOrNull() else null

                                                    val ovCutoutSig = if (ovAiCutout && editorState != null) {
                                                        editorState.getCutoutSignatureForClip(ovClip, isSelOv)
                                                    } else ""
                                                    val ovHasCutoutBaked = ovAiCutout && ovUri != null && editorState != null && (
                                                        editorState.completedCutoutSignatures[ovClip.id] == ovCutoutSig ||
                                                            com.example.utils.CutoutFrameBaker.hasBakedManifest(context, ovClip.id, ovCutoutSig)
                                                        )

                                                    var ovProcessedBitmap by remember(ovClip.mediaIdentity, ovUri) {
                                                        mutableStateOf<android.graphics.Bitmap?>(null)
                                                    }
                                                    val latestOvTimeSecs by rememberUpdatedState(currentTimeSecs)
                                                    LaunchedEffect(
                                                        ovClip.id,
                                                        ovUri,
                                                        ovType,
                                                        ovAiCutout,
                                                        ovAiFeather,
                                                        ovAiObjectAdjust,
                                                        ovAiTargetMode,
                                                        ovAiActionMode,
                                                        ovAiEngine,
                                                        ovAiAnchorX,
                                                        ovAiAnchorY,
                                                        ovAiCustomPoints,
                                                        ovChromaEnabled,
                                                        ovChromaColorArgb,
                                                        ovChromaThreshold,
                                                        ovChromaFeather,
                                                        ovChromaSpill,
                                                        editorState?.chromaBakeVersion,
                                                        editorState?.completedChromaSignatures?.get(ovClip.id),
                                                        editorState?.cutoutBakeVersion,
                                                        editorState?.completedCutoutSignatures?.get(ovClip.id),
                                                        editorState?.isCutoutBaking,
                                                        editorState?.activeCutoutBakeClipId
                                                    ) {
                                                        if (ovNeedsCpuEffect && ovUri != null) {
                                                            snapshotFlow { latestOvTimeSecs }
                                                                .distinctUntilChanged()
                                                                .conflate()
                                                                .collect { curSecs ->
                                                                    val localTime = (ovClip.sourceOffsetSecs +
                                                                        (curSecs - ovClip.startSecs).coerceAtLeast(0f) *
                                                                        ovClip.speedMultiplier).coerceAtLeast(0f)

                                                                    val isBakingThisFsOv = editorState?.isCutoutBaking == true && editorState.activeCutoutBakeClipId == ovClip.id
                                                                    val bakedCutout = if (ovAiCutout && editorState != null) {
                                                                        val cutoutSig = if (isBakingThisFsOv && !editorState.activeCutoutBakeSignature.isNullOrEmpty()) {
                                                                            editorState.activeCutoutBakeSignature!!
                                                                        } else {
                                                                            editorState.getCutoutSignatureForClip(ovClip, isSelOv)
                                                                        }
                                                                        val hasCutoutBaked = editorState.completedCutoutSignatures[ovClip.id] == cutoutSig ||
                                                                            com.example.utils.CutoutFrameBaker.hasBakedManifest(context, ovClip.id, cutoutSig)
                                                                        if (ovType.equals("Video", ignoreCase = true)) {
                                                                            val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(ovUri)
                                                                            val memFrame = com.example.utils.CutoutFrameBaker.getBakedFrameFromMemory(
                                                                                context = context,
                                                                                clipId = ovClip.id,
                                                                                signature = cutoutSig,
                                                                                localSourceTimeSecs = localTime,
                                                                                sourceOffsetSecs = ovClip.sourceOffsetSecs,
                                                                                fps = cachedFps
                                                                            )
                                                                            memFrame ?: if (hasCutoutBaked) {
                                                                                com.example.utils.CutoutFrameBaker.loadBakedFrame(
                                                                                    context = context,
                                                                                    clipId = ovClip.id,
                                                                                    signature = cutoutSig,
                                                                                    localSourceTimeSecs = localTime,
                                                                                    sourceOffsetSecs = ovClip.sourceOffsetSecs,
                                                                                    fps = cachedFps
                                                                                )
                                                                            } else null
                                                                        } else if (hasCutoutBaked) {
                                                                            com.example.utils.CutoutFrameBaker.loadBakedPhotoCutout(
                                                                                context = context,
                                                                                clipId = ovClip.id,
                                                                                signature = cutoutSig
                                                                            )
                                                                        } else null
                                                                    } else null

                                                                    val baked = if (bakedCutout != null) {
                                                                        if (ovChromaEnabled) {
                                                                            CutoutSegmentationHelper.applyChromaKeyToBitmap(
                                                                                sourceBitmap = bakedCutout,
                                                                                keyColorInt = ovChromaColorArgb,
                                                                                thresholdPercent = ovChromaThreshold,
                                                                                featherPercent = ovChromaFeather,
                                                                                spillSuppressionPercent = ovChromaSpill
                                                                            )
                                                                        } else bakedCutout
                                                                    } else if (ovChromaEnabled && !ovAiCutout && ovType.equals("Video", ignoreCase = true) && editorState != null) {
                                                                        val sig = editorState.getChromaSignatureForClip(ovClip, isSelOv)
                                                                        if (editorState.completedChromaSignatures[ovClip.id] == sig || ChromaKeyFrameBaker.hasBakedManifest(context, ovClip.id, sig)) {
                                                                            ChromaKeyFrameBaker.loadBakedFrame(
                                                                                context = context,
                                                                                clipId = ovClip.id,
                                                                                signature = sig,
                                                                                localSourceTimeSecs = localTime,
                                                                                sourceOffsetSecs = ovClip.sourceOffsetSecs,
                                                                                fps = ChromaKeyFrameBaker.getCachedNativeFps(ovUri)
                                                                            )
                                                                        } else null
                                                                    } else null

                                                                    if (baked != null) {
                                                                        ovProcessedBitmap = baked
                                                                    } else if (ovType.equals("Video", ignoreCase = true) && (editorState?.isChromaBaking == true || editorState?.isCutoutBaking == true)) {
                                                                        ovProcessedBitmap = null
                                                                    } else {
                                                                        ovProcessedBitmap = try {
                                                                            CutoutSegmentationHelper.getProcessedBitmapCached(
                                                                                context = context,
                                                                                uri = ovUri,
                                                                                mediaType = ovType,
                                                                                timestampSecs = localTime,
                                                                                enableCutout = ovAiCutout,
                                                                                cutoutFeather = ovAiFeather,
                                                                                maxPreviewDim = if (ovType.equals("Video", ignoreCase = true)) {
                                                                                    CutoutSegmentationHelper.MAX_CUTOUT_PREVIEW_DIM
                                                                                } else {
                                                                                    CutoutSegmentationHelper.MAX_PHOTO_HIGHLIGHT_PREVIEW_DIM
                                                                                },
                                                                                cutoutTargetMode = ovAiTargetMode,
                                                                                cutoutActionMode = ovAiActionMode,
                                                                                cutoutAnchorX = ovAiAnchorX,
                                                                                cutoutAnchorY = ovAiAnchorY,
                                                                                cutoutObjectAdjust = ovAiObjectAdjust,
                                                                                cutoutCustomPoints = ovAiCustomPoints,
                                                                                cutoutEngine = ovAiEngine,
                                                                                enableChroma = ovChromaEnabled,
                                                                                chromaKeyColorInt = ovChromaColorArgb,
                                                                                chromaThreshold = ovChromaThreshold,
                                                                                chromaFeather = ovChromaFeather,
                                                                                chromaSpill = ovChromaSpill
                                                                            )
                                                                        } catch (ce: kotlinx.coroutines.CancellationException) {
                                                                            throw ce
                                                                        } catch (_: Throwable) {
                                                                            null
                                                                        }
                                                                    }
                                                                }
                                                        } else {
                                                            ovProcessedBitmap = null
                                                        }
                                                    }

                                                    Box(
                                                        modifier = Modifier
                                                            .size(ovWVal.dp, ovHVal.dp)
                                                            .align(Alignment.Center)
                                                            .offset {
                                                                IntOffset(
                                                                    (ovTransforms.x * fsScaleX).roundToInt(),
                                                                    (ovTransforms.y * fsScaleY).roundToInt()
                                                                )
                                                            }
                                                            .graphicsLayer {
                                                                scaleX = ovTransforms.scale
                                                                scaleY = ovTransforms.scale
                                                                rotationZ = ovTransforms.rotation
                                                                alpha = ovTransforms.opacity
                                                                transformOrigin = TransformOrigin.Center
                                                                if (hasOvCrop || hasOvMask || !oBlend.equals("Normal", ignoreCase = true)) {
                                                                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                                                }
                                                            },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .then(
                                                                    if (hasOvCrop) {
                                                                        Modifier.clip(CropPercentageShape(oCL, oCT, oCR, oCB, oCircle, oCcX, oCcY, oCSize))
                                                                    } else {
                                                                        Modifier
                                                                    }
                                                                )
                                                                .then(
                                                                    if (hasOvMask) {
                                                                        Modifier.clip(VideoMaskShape(oMaskShape, oMaskSize, oMaskRotation, oMaskInverted))
                                                                    } else {
                                                                        Modifier
                                                                    }
                                                                )
                                                                .background(Color.Transparent)
                                                                .drawWithContent {
                                                                    val composeBlendMode = when (oBlend.lowercase()) {
                                                                        "screen" -> BlendMode.Screen
                                                                        "multiply" -> BlendMode.Multiply
                                                                        "overlay" -> BlendMode.Overlay
                                                                        "darken" -> BlendMode.Darken
                                                                        "lighten" -> BlendMode.Lighten
                                                                        "color dodge" -> BlendMode.ColorDodge
                                                                        "soft light" -> BlendMode.Softlight
                                                                        "difference" -> BlendMode.Difference
                                                                        else -> BlendMode.SrcOver
                                                                    }
                                                                    if (composeBlendMode != BlendMode.SrcOver) {
                                                                        val bounds = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)
                                                                        drawContext.canvas.saveLayer(
                                                                            bounds,
                                                                            androidx.compose.ui.graphics.Paint().apply { blendMode = composeBlendMode }
                                                                        )
                                                                        drawContent()
                                                                        drawContext.canvas.restore()
                                                                    } else {
                                                                        drawContent()
                                                                    }
                                                                },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .fillMaxSize()
                                                                    .graphicsLayer {
                                                                        scaleX = if (oFlipH) -1f else 1f
                                                                        scaleY = if (oFlipV) -1f else 1f
                                                                    },
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                val activeOvFsCpuBmp = ovProcessedBitmap?.takeIf { !it.isRecycled }
                                                                var fsOvGradedCpuBmp by remember(ovClip.id, ovUri) {
                                                                    mutableStateOf<android.graphics.Bitmap?>(null)
                                                                }
                                                                if (ovNeedsCpuEffect && activeOvFsCpuBmp != null) {
                                                                    LaunchedEffect(activeOvFsCpuBmp, ovAdjustSig, ovNeedsAdvancedAdjust) {
                                                                        fsOvGradedCpuBmp = if (ovNeedsAdvancedAdjust) {
                                                                            withContext(Dispatchers.Default) {
                                                                                com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                    source = activeOvFsCpuBmp,
                                                                                    params = effectiveOvAdjust,
                                                                                    frameSeed = (currentTimeSecs * 30f).toInt()
                                                                                )
                                                                            }
                                                                        } else null
                                                                    }
                                                                    val dispOvFsBmp = (if (ovNeedsAdvancedAdjust) fsOvGradedCpuBmp else null) ?: activeOvFsCpuBmp
                                                                    Image(
                                                                        bitmap = dispOvFsBmp.asImageBitmap(),
                                                                        contentDescription = "Fullscreen Overlay Cutout / Chroma",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit,
                                                                        colorFilter = if (fsOvGradedCpuBmp == null) effectiveOvAdjust.toComposeColorFilterOrNull() else null
                                                                    )
                                                                } else if (ovUri != null && ovType == "Video") {
                                                                    if (ovClip.id == primaryFullscreenOverlayVideoId && overlayExoPlayer != null) {
                                                                        key(ovClip.id, ovClip.mediaIdentity, ovUri) {
                                                                            Box(modifier = Modifier.fillMaxSize()) {
                                                                                var fsOvFallbackBmp by remember(ovClip.id, ovUri) {
                                                                                    mutableStateOf<android.graphics.Bitmap?>(null)
                                                                                }
                                                                                var fsOvAdvVideoBmp by remember(ovClip.id, ovUri) {
                                                                                    mutableStateOf<android.graphics.Bitmap?>(null)
                                                                                }
                                                                                val ovLocalUs = (((currentTimeSecs - ovClip.startSecs).coerceAtLeast(0f) * ovClip.speedMultiplier.coerceIn(0.1f, 8f) + ovClip.sourceOffsetSecs) * 1_000_000L).toLong()
                                                                                val ovStepUs = com.example.astra.PreviewRuntime.stepUs(isPlaying)
                                                                                val ovQuantUs = (ovLocalUs / ovStepUs) * ovStepUs
                                                                                LaunchedEffect(ovUri, ovQuantUs, isPlaying, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                                    if (!ovNeedsAdvancedAdjust) {
                                                                                        fsOvAdvVideoBmp = null
                                                                                    }
                                                                                    if (!isPlaying || (!ovNeedsAdvancedAdjust && fsOvFallbackBmp == null)) {
                                                                                        val decoded = VideoThumbnailHelper.getFrameThumbnail(context, ovUri, ovQuantUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                                        if (decoded != null) {
                                                                                            fsOvFallbackBmp = decoded
                                                                                            if (ovNeedsAdvancedAdjust) {
                                                                                                fsOvAdvVideoBmp = withContext(Dispatchers.Default) {
                                                                                                    com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                                        source = decoded,
                                                                                                        params = effectiveOvAdjust,
                                                                                                        frameSeed = (ovQuantUs / 1000L + 1L).toInt()
                                                                                                    )
                                                                                                }
                                                                                            }
                                                                                        }
                                                                                    }
                                                                                }
                                                                                fsOvFallbackBmp?.let { bmp ->
                                                                                    Image(
                                                                                        bitmap = bmp.asImageBitmap(),
                                                                                        contentDescription = "Fullscreen Overlay Preview Frame",
                                                                                        modifier = Modifier.fillMaxSize(),
                                                                                        contentScale = ContentScale.Fit,
                                                                                        colorFilter = ovFastColorFilter
                                                                                    )
                                                                                }
                                                                                val ovTextureViewRef = remember(overlayExoPlayer, ovClip.mediaIdentity) {
                                                                                    arrayOfNulls<TextureView>(1)
                                                                                }
                                                                                DisposableEffect(overlayExoPlayer, ovClip.mediaIdentity) {
                                                                                    onDispose {
                                                                                        ovTextureViewRef[0]?.let { tv ->
                                                                                            try { overlayExoPlayer.clearVideoTextureView(tv) } catch (_: Exception) {}
                                                                                        }
                                                                                        ovTextureViewRef[0] = null
                                                                                    }
                                                                                }
                                                                                AndroidView(
                                                                                    factory = { ctx ->
                                                                                        TextureView(ctx).apply {
                                                                                            layoutParams = ViewGroup.LayoutParams(
                                                                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                                ViewGroup.LayoutParams.MATCH_PARENT
                                                                                            )
                                                                                            isOpaque = false
                                                                                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                                                                                override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                                                                                    ovTextureViewRef[0] = this@apply
                                                                                                    try {
                                                                                                        overlayExoPlayer.setVideoTextureView(this@apply)
                                                                                                        if (!overlayExoPlayer.playWhenReady) {
                                                                                                            overlayExoPlayer.seekTo(overlayExoPlayer.currentPosition)
                                                                                                        }
                                                                                                    } catch (_: Throwable) {}
                                                                                                }
                                                                                                override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                                                                                                override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                                                                                                    if (ovTextureViewRef[0] === this@apply) {
                                                                                                        ovTextureViewRef[0] = null
                                                                                                    }
                                                                                                    return true
                                                                                                }
                                                                                                override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
                                                                                            }
                                                                                            applyTextureViewCropOutline(
                                                                                                textureView = this,
                                                                                                hasCrop = hasOvCrop,
                                                                                                isCropToolActive = false,
                                                                                                cropLeft = oCL,
                                                                                                cropTop = oCT,
                                                                                                cropRight = oCR,
                                                                                                cropBottom = oCB,
                                                                                                isCircle = oCircle,
                                                                                                circleCenterX = oCcX,
                                                                                                circleCenterY = oCcY,
                                                                                                circleSizePct = oCSize,
                                                                                                flipH = oFlipH,
                                                                                                flipV = oFlipV
                                                                                            )
                                                                                            applyTextureViewColorAdjust(this, effectiveOvAdjust)
                                                                                        }
                                                                                    },
                                                                                    update = { tv ->
                                                                                        if (tv.isAvailable && ovTextureViewRef[0] !== tv) {
                                                                                            ovTextureViewRef[0] = tv
                                                                                            try { overlayExoPlayer.setVideoTextureView(tv) } catch (_: Throwable) {}
                                                                                        }
                                                                                        applyTextureViewCropOutline(
                                                                                            textureView = tv,
                                                                                            hasCrop = hasOvCrop,
                                                                                            isCropToolActive = false,
                                                                                            cropLeft = oCL,
                                                                                            cropTop = oCT,
                                                                                            cropRight = oCR,
                                                                                            cropBottom = oCB,
                                                                                            isCircle = oCircle,
                                                                                            circleCenterX = oCcX,
                                                                                            circleCenterY = oCcY,
                                                                                            circleSizePct = oCSize,
                                                                                            flipH = oFlipH,
                                                                                            flipV = oFlipV
                                                                                        )
                                                                                        applyTextureViewColorAdjust(tv, effectiveOvAdjust)
                                                                                    },
                                                                                    modifier = Modifier.fillMaxSize()
                                                                                )
                                                                                val advFsOvVidBmp = fsOvAdvVideoBmp?.takeIf { !it.isRecycled }
                                                                                if (ovNeedsAdvancedAdjust && !isPlaying && advFsOvVidBmp != null) {
                                                                                    Image(
                                                                                        bitmap = advFsOvVidBmp.asImageBitmap(),
                                                                                        contentDescription = "Graded Fullscreen Overlay Video Frame",
                                                                                        modifier = Modifier.fillMaxSize(),
                                                                                        contentScale = ContentScale.Fit
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    } else {
                                                                        var secondaryFsOvBmp by remember(ovClip.id, ovUri) {
                                                                            mutableStateOf<android.graphics.Bitmap?>(null)
                                                                        }
                                                                        var secondaryFsOvGradedBmp by remember(ovClip.id, ovUri) {
                                                                            mutableStateOf<android.graphics.Bitmap?>(null)
                                                                        }
                                                                        val localVideoTimeUs = (((currentTimeSecs - ovClip.startSecs).coerceAtLeast(0f) * ovClip.speedMultiplier.coerceIn(0.1f, 8f) + ovClip.sourceOffsetSecs) * 1_000_000L).toLong()
                                                                        val quantizedTimeUs = com.example.astra.PreviewPolicy.sampleTime(localVideoTimeUs, com.example.astra.PreviewRuntime.stepUs(isPlaying))
                                                                        LaunchedEffect(ovUri, quantizedTimeUs, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                            if (!ovNeedsAdvancedAdjust) {
                                                                                secondaryFsOvGradedBmp = null
                                                                            }
                                                                            val decoded = VideoThumbnailHelper.getFrameThumbnail(context, ovUri, quantizedTimeUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                            if (decoded != null) {
                                                                                secondaryFsOvBmp = decoded
                                                                                if (ovNeedsAdvancedAdjust) {
                                                                                    secondaryFsOvGradedBmp = withContext(Dispatchers.Default) {
                                                                                        com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                            source = decoded,
                                                                                            params = effectiveOvAdjust,
                                                                                            frameSeed = (quantizedTimeUs / 1000L + 1L).toInt()
                                                                                        )
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                        val dispSecOvBmp = (if (ovNeedsAdvancedAdjust) secondaryFsOvGradedBmp else null)?.takeIf { !it.isRecycled }
                                                                            ?: secondaryFsOvBmp?.takeIf { !it.isRecycled }
                                                                        if (dispSecOvBmp != null) {
                                                                            Image(
                                                                                bitmap = dispSecOvBmp.asImageBitmap(),
                                                                                contentDescription = "Fullscreen Overlay Video Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit,
                                                                                colorFilter = if (ovNeedsAdvancedAdjust && secondaryFsOvGradedBmp != null) null else ovFastColorFilter
                                                                            )
                                                                        }
                                                                    }
                                                                } else if (ovUri != null && ovType == "Photo") {
                                                                    var fsOvGradedPhoto by remember(ovUri, ovClip.id) {
                                                                        mutableStateOf<android.graphics.Bitmap?>(null)
                                                                    }
                                                                    LaunchedEffect(ovUri, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                        if (!ovNeedsAdvancedAdjust) {
                                                                            fsOvGradedPhoto = null
                                                                            return@LaunchedEffect
                                                                        }
                                                                        val rawPhoto = withContext(Dispatchers.IO) {
                                                                            CutoutSegmentationHelper.getRawPreviewBitmapCached(
                                                                                context = context,
                                                                                uri = ovUri,
                                                                                mediaType = "Photo",
                                                                                timestampSecs = 0f,
                                                                                maxPreviewDim = com.example.astra.PreviewRuntime.photoSide(false)
                                                                            )
                                                                        }
                                                                        if (rawPhoto != null) {
                                                                            fsOvGradedPhoto = withContext(Dispatchers.Default) {
                                                                                com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                    source = rawPhoto,
                                                                                    params = effectiveOvAdjust,
                                                                                    frameSeed = 1
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                    val advFsOvPhoto = fsOvGradedPhoto?.takeIf { !it.isRecycled }
                                                                    if (ovNeedsAdvancedAdjust && advFsOvPhoto != null) {
                                                                        Image(
                                                                            bitmap = advFsOvPhoto.asImageBitmap(),
                                                                            contentDescription = "Graded Fullscreen Overlay Photo",
                                                                            modifier = Modifier.fillMaxSize(),
                                                                            contentScale = ContentScale.Fit
                                                                        )
                                                                    } else {
                                                                        AsyncImage(
                                                                            model = ImageRequest.Builder(context)
                                                                                .data(ovUri)
                                                                                .size(coil.size.Size.ORIGINAL)
                                                                                .crossfade(false)
                                                                                .allowHardware(false)
                                                                                .build(),
                                                                            contentDescription = "Fullscreen Overlay Photo",
                                                                            modifier = Modifier.fillMaxSize(),
                                                                            contentScale = ContentScale.Fit,
                                                                            colorFilter = effectiveOvAdjust.toComposeColorFilterOrNull()
                                                                        )
                                                                    }
                                                                } else {
                                                                    Text(ovClip.name, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    "text" -> {
                                        val isHidden = editorState?.hiddenTracks?.contains("text") == true
                                        if (!isHidden) {
                                            val activeTextClips = if (resolvedClip != null) {
                                                listOfNotNull(fsTextById[resolvedClip.id])
                                            } else {
                                                fsTextClips
                                            }

                                            activeTextClips.forEach { tClip ->
                                                key(tClip.id) {
                                                    val tt = editorState?.computeTextTransforms(tClip)
                                                        ?: TransformValues(0f, 0f, 1f, 0f, 1f)
                                                    val content = if (editorState?.textClips?.isNotEmpty() == true) tClip.textContent else textLayerContent
                                                    val isSelText = editorState != null && editorState.selectedTrackType == "text" && editorState.selectedClipId == tClip.id
                                                    val fontName = if (isSelText) editorState?.textFontStyle else tClip.textFontStyle
                                                    val scaledFontSp = (10f * fsScaleX).coerceIn(10f, 26f).sp
                                                    val padBottomDp = (24f * fsScaleY).coerceIn(16f, 64f).dp
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.BottomCenter)
                                                            .padding(bottom = padBottomDp)
                                                            .offset {
                                                                IntOffset(
                                                                    (tt.x * fsScaleX).roundToInt(),
                                                                    (tt.y * fsScaleY).roundToInt()
                                                                )
                                                            }
                                                            .graphicsLayer {
                                                                scaleX = tt.scale
                                                                scaleY = tt.scale
                                                                rotationZ = tt.rotation
                                                                alpha = tt.opacity
                                                            }
                                                            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = content.ifBlank { tClip.name },
                                                            fontSize = scaledFontSp,
                                                            fontWeight = FontWeight.Bold,
                                                            style = androidx.compose.ui.text.TextStyle(
                                                                brush = Brush.linearGradient(
                                                                    listOf(Color(0xFFF472B6), Color(0xFF60A5FA))
                                                                ),
                                                                fontFamily = when (fontName) {
                                                                    "Monospace" -> FontFamily.Monospace
                                                                    "Serif" -> FontFamily.Serif
                                                                    else -> FontFamily.SansSerif
                                                                },
                                                                shadow = androidx.compose.ui.graphics.Shadow(
                                                                    color = Color(0xFFFF007F),
                                                                    offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                                                                    blurRadius = 6.0f
                                                                )
                                                            )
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
                }
            }

            // Bottom Timeline + Play Controllers
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F0F0F), RoundedCornerShape(20.dp))
                    .border(1.dp, Color(0xFF1E1E1E), RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TIMELINES INDEX & CLIPS PROGRESSION",
                        color = Color.Gray,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = String.format("00:%04.1f s / 00:%02.0f s", currentTimeSecs, maxProjectDurationSecs),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Interactive Slider
                Slider(
                    value = currentTimeSecs.coerceIn(0f, maxProjectDurationSecs.coerceAtLeast(0.1f)),
                    onValueChange = onSeek,
                    valueRange = 0f..maxProjectDurationSecs.coerceAtLeast(0.1f),
                    colors = SliderDefaults.colors(
                        activeTrackColor = AccentPrimary,
                        inactiveTrackColor = Color(0xFF262626),
                        thumbColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Control Actions row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Restart / Rewind to 0s
                    IconButton(
                        onClick = onRewind,
                        modifier = Modifier
                            .background(Color(0xFF1A1A1A), CircleShape)
                            .size(38.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rewind Fullscreen", tint = Color.White, modifier = Modifier.size(16.dp))
                    }

                    // Play / Pause central button
                    IconButton(
                        onClick = onPlayPauseToggle,
                        modifier = Modifier
                            .background(Color.White, CircleShape)
                            .size(52.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play Control Fullscreen",
                            tint = Color.Black,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // Close Fullscreen to original standard mode
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .background(Color(0xFF1A1A1A), CircleShape)
                            .size(38.dp)
                            .testTag("fullscreen_exit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Exit Fullscreen Reset",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
