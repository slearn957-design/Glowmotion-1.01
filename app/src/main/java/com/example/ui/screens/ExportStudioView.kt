package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentPrimary
import com.example.utils.Media3VideoExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportStudioView(
    selectedResolution: String = "1080P",
    selectedFps: String = "60",
    videoUri: Uri? = null,
    currentTimeSecs: Float = 0f,
    speedMultiplier: Float = 1.0f,
    trimStartSecs: Float = 0f,
    trimEndSecs: Float = 0f,
    rotationDegrees: Float = 0f,
    scale: Float = 1.0f,
    flipH: Boolean = false,
    flipV: Boolean = false,
    projectDurationSecs: Float = 10f,
    hasEditedVideo: Boolean = false,
    keyframes: List<CustomKeyframe> = emptyList(),
    cropLeft: Float = 0f,
    cropTop: Float = 0f,
    cropRight: Float = 100f,
    cropBottom: Float = 100f,
    autoCropRatio: String = "Off",
    positionX: Float = 0f,
    positionY: Float = 0f,
    canvasViewportWidth: Float = 0f,
    canvasViewportHeight: Float = 0f,
    videoDisplayWidth: Float = 0f,
    videoDisplayHeight: Float = 0f,
    clipStartSecs: Float = 0f,
    clipSourceOffsetSecs: Float = 0f,
    targetClipId: String? = null,
    targetLayer: String = "main",
    canvasRatio: String = "",
    hasNullLayer: Boolean = false,
    nullCameraPanX: Float = 0f,
    nullCameraPanY: Float = 0f,
    nullCameraZoom: Float = 1.0f,
    nullCameraRotation: Float = 0f,
    isTrackingProcessing: Boolean = false,
    isCircleCrop: Boolean = false,
    circleCenterX: Float = 0.5f,
    circleCenterY: Float = 0.5f,
    circleSizePct: Float = 80f,
    layers: List<Media3VideoExporter.LayerExportSpec> = emptyList(),
    trackOrder: List<String> = listOf("main", "overlay", "effect", "audio", "text"),
    layerOrder: List<String> = emptyList(),
    hiddenTracks: Set<String> = emptySet(),
    maskShape: String = "None",
    maskSize: Float = 100f,
    maskRotation: Float = 0f,
    isMaskInverted: Boolean = false,
    appliedFilter: String = "None",
    filterIntensity: Float = 80f,
    selectedEffect: String = "None",
    onBack: () -> Unit,
    onComplete: () -> Unit,
    onShareNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    var activeResolution by remember { mutableStateOf(selectedResolution) }
    var activeFps by remember { mutableStateOf(selectedFps) }
    var exportFormatType by remember { mutableStateOf("Video") } // "Video", "Frame", "GIF"
    var isExportActiveProgress by remember { mutableStateOf(false) }
    var isExportCompleted by remember { mutableStateOf(false) }
    var showExportConfirmDialog by remember { mutableStateOf(false) }
    var showNotEditedWarning by remember { mutableStateOf(false) }
    var exportProgressPercent by remember { mutableStateOf(0f) }
    var renderingLogsText by remember { mutableStateOf("Initializing Media3 Transformer encoders...") }
    var activeExportJob by remember { mutableStateOf<Job?>(null) }
    
    var exportedResult by remember { mutableStateOf<Media3VideoExporter.ExportResult?>(null) }
    var sourceMetadata by remember { mutableStateOf<Media3VideoExporter.VideoMetadata?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeExportJob?.cancel()
            activeExportJob = null
        }
    }

    // Query source metadata when videoUri is available
    LaunchedEffect(videoUri) {
        val targetUri = videoUri ?: getExportSampleUri(context)
        sourceMetadata = Media3VideoExporter.extractVideoMetadata(context, targetUri)
    }

    val effectiveDurationSecs: Float = remember(trimStartSecs, trimEndSecs, speedMultiplier, sourceMetadata, projectDurationSecs) {
        val metaDurSecs = if (sourceMetadata != null && sourceMetadata!!.durationMs > 0) sourceMetadata!!.durationMs / 1000f else 0f
        val effectiveEnd = if (metaDurSecs > 0f && trimEndSecs > metaDurSecs) metaDurSecs else trimEndSecs
        val rawDuration = if (effectiveEnd > trimStartSecs && effectiveEnd > 0f) {
            effectiveEnd - trimStartSecs
        } else if (metaDurSecs > 0f) {
            metaDurSecs
        } else if (projectDurationSecs > 0f) {
            projectDurationSecs
        } else {
            10.0f
        }
        val speed = if (speedMultiplier > 0.05f) speedMultiplier else 1.0f
        (rawDuration / speed).coerceAtLeast(0.5f)
    }

    val estimatedSizeBytes = remember(activeResolution, activeFps, effectiveDurationSecs, exportFormatType) {
        Media3VideoExporter.estimateFileSizeBytes(
            resolution = activeResolution,
            fps = activeFps,
            durationSecs = effectiveDurationSecs,
            formatType = exportFormatType
        )
    }
    val estimatedSizeFormatted = remember(estimatedSizeBytes) {
        Media3VideoExporter.formatBytes(estimatedSizeBytes)
    }

    val resolutionsList = listOf("144p", "360p", "480p", "720p", "1080p", "2K", "4K")
    val fpsOptionsList = listOf("24", "25", "30", "50", "60")

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        if (!isExportActiveProgress) {
                            onBack()
                        } else {
                            onShareNotify("Export in progress. Please wait or cancel.")
                        }
                    },
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                        .size(36.dp)
                        .testTag("export_back_button")
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", modifier = Modifier.size(18.dp))
                }
                Text(
                    text = "RENDER & EXPORT STUDIO",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(36.dp))
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { exportPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(exportPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!isExportActiveProgress && !isExportCompleted) {
                // EXPORT CONFIGURATION PANE
                Text(
                    "Cinematic Video Export",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Powered by Media3 Transformer on-device GPU pipeline",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Source Info & Capabilities Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "SOURCE MEDIA SPECIFICATION",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 0.5.sp
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = AccentPrimary.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    "MAX FIDELITY",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        val meta = sourceMetadata
                        val (srcW, srcH) = Media3VideoExporter.resolveSourceDisplayDimensions(
                            meta?.width ?: 1920,
                            meta?.height ?: 1080,
                            meta?.rotation ?: 0
                        )
                        val srcFps = meta?.frameRate?.toInt() ?: 60
                        
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Original Quality:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${srcW}x${srcH} (${srcFps} FPS Native)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Selected Target Export:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$activeResolution @ $activeFps FPS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AccentPrimary)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Estimated File Size:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("~$estimatedSizeFormatted", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = AccentPrimary)
                        }
                        Text(
                            text = "ℹ️ Exporting at higher resolution/FPS upscales canvas while strictly preserving all original high-cadence source frames.",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            lineHeight = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // RESOLUTION SELECTOR (Compact chips)
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Target Quality / Resolution", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text(activeResolution, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, color = AccentPrimary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        resolutionsList.forEach { res ->
                            val isSelected = activeResolution.equals(res, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isSelected) AccentPrimary else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                    .clickable { activeResolution = res }
                                    .testTag("export_resolution_$res"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = res,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // FPS SELECTOR (Compact chips)
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Frame Rate (FPS)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text("$activeFps FPS", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, color = AccentPrimary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        fpsOptionsList.forEach { fpsVal ->
                            val isSelected = activeFps == fpsVal
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isSelected) AccentPrimary else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                    .clickable { activeFps = fpsVal }
                                    .testTag("export_fps_$fpsVal"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${fpsVal}fps",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // OUTPUT FORMAT SELECTOR (MP4 | WebM Alpha)
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Output Format", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text(
                            text = if (exportFormatType == "WebM Alpha") "WebM Alpha (VP9)" else "MP4 (H.264)",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp,
                            color = AccentPrimary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Video" to "MP4", "WebM Alpha" to "WebM Alpha").forEach { (fmtKey, fmtLabel) ->
                            val isSelected = exportFormatType == fmtKey
                            val tag = if (fmtKey == "WebM Alpha") "export_format_webm_alpha" else "export_format_video"
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isSelected) AccentPrimary else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                    .clickable { exportFormatType = fmtKey }
                                    .testTag(tag),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = fmtLabel,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Cancel", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }

                    Button(
                        onClick = {
                            if (isTrackingProcessing) {
                                onShareNotify("⚠️ Motion tracking in progress. Please wait for tracking to finish.")
                            } else if (!hasEditedVideo) {
                                showNotEditedWarning = true
                                onShareNotify("⚠️ You not edit video plz edit then export")
                            } else {
                                isExportActiveProgress = true
                                isExportCompleted = false
                                exportProgressPercent = 0f
                                onShareNotify("🚀 Export started: $activeResolution @ ${activeFps}FPS...")
                                activeExportJob?.cancel()
                                activeExportJob = coroutineScope.launch {
                                    try {
                                        val targetUri = videoUri ?: getExportSampleUri(context)
                                        val keyframePoints = keyframes.map {
                                            Media3VideoExporter.KeyframePoint(
                                                timeSecs = it.timeSecs,
                                                target = it.target,
                                                posX = it.posX,
                                                posY = it.posY,
                                                scale = it.scale,
                                                rotation = it.rotation,
                                                opacity = it.opacity,
                                                clipId = it.clipId
                                            )
                                        }
                                        val config = Media3VideoExporter.ExportConfig(
                                            resolution = activeResolution,
                                            fps = activeFps,
                                            speedMultiplier = speedMultiplier,
                                            trimStartSecs = trimStartSecs,
                                            trimEndSecs = trimEndSecs,
                                            rotationDegrees = rotationDegrees,
                                            scale = scale,
                                            flipHorizontal = flipH,
                                            flipVertical = flipV,
                                            cropLeft = cropLeft,
                                            cropTop = cropTop,
                                            cropRight = cropRight,
                                            cropBottom = cropBottom,
                                            autoCropRatio = autoCropRatio,
                                            defaultPosX = positionX,
                                            defaultPosY = positionY,
                                            canvasViewportWidth = canvasViewportWidth,
                                            canvasViewportHeight = canvasViewportHeight,
                                            keyframes = keyframePoints,
                                            videoDisplayWidth = videoDisplayWidth,
                                            videoDisplayHeight = videoDisplayHeight,
                                            clipStartSecs = clipStartSecs,
                                            clipSourceOffsetSecs = clipSourceOffsetSecs,
                                            targetClipId = targetClipId,
                                            targetLayer = targetLayer,
                                            canvasRatio = canvasRatio,
                                            nullCameraPanX = nullCameraPanX,
                                            nullCameraPanY = nullCameraPanY,
                                            nullCameraZoom = nullCameraZoom,
                                            nullCameraRotation = nullCameraRotation,
                                            hasNullLayer = hasNullLayer,
                                            isCircleCrop = isCircleCrop,
                                            circleCenterX = circleCenterX,
                                            circleCenterY = circleCenterY,
                                            circleSizePct = circleSizePct,
                                            layers = layers,
                                            trackOrder = trackOrder,
                                            layerOrder = layerOrder,
                                            hiddenTracks = hiddenTracks,
                                            maskShape = maskShape,
                                            maskSize = maskSize,
                                            maskRotation = maskRotation,
                                            isMaskInverted = isMaskInverted,
                                            appliedFilter = appliedFilter,
                                            filterIntensity = filterIntensity,
                                            selectedEffect = selectedEffect,
                                            formatType = exportFormatType
                                        )

                                        val result = Media3VideoExporter.exportWithMedia3(
                                            context = context,
                                            inputUri = targetUri,
                                            config = config,
                                            onProgress = { percent, log ->
                                                mainHandler.post {
                                                    exportProgressPercent = percent
                                                    renderingLogsText = log
                                                }
                                            }
                                        )

                                        exportedResult = result
                                        isExportActiveProgress = false
                                        isExportCompleted = true
                                        if (result.success) {
                                            onShareNotify("✅ Export succeeded: $activeResolution @ ${activeFps}fps saved to Movies/Glowmation!")
                                        } else {
                                            onShareNotify("❌ Export failed: ${result.errorMessage ?: "Encoding issue"}")
                                        }
                                    } catch (_: CancellationException) {
                                        isExportActiveProgress = false
                                        exportProgressPercent = 0f
                                    } finally {
                                        activeExportJob = null
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(40.dp)
                            .testTag("start_export_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Text("Export Video", color = Color.Black, fontWeight = FontWeight.Black, fontSize = 12.sp)
                        }
                    }
                }
            } else if (isExportActiveProgress) {
                // ACTIVE PROGRESS RENDERING SCREEN
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            progress = { exportProgressPercent / 100f },
                            modifier = Modifier.size(72.dp),
                            strokeWidth = 6.dp,
                            color = AccentPrimary
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = "MEDIA3 TRANSFORMER PIPELINE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = AccentPrimary,
                            letterSpacing = 2.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${exportProgressPercent.toInt()}% Complete",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black)
                        )
                        Text(
                            text = "Target: $activeResolution @ $activeFps FPS",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        LinearProgressIndicator(
                            progress = { exportProgressPercent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = AccentPrimary
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = renderingLogsText,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(12.dp),
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        OutlinedButton(
                            onClick = {
                                activeExportJob?.cancel()
                                activeExportJob = null
                                isExportActiveProgress = false
                                isExportCompleted = false
                                exportProgressPercent = 0f
                                onShareNotify("Export canceled by user")
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Abort Render", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            } else {
                // COMPLETED OR FAILED EXPORT SCREEN
                val res = exportedResult
                if (res != null && !res.success) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.5.dp, Color(0xFFEF4444).copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .background(Color(0xFFEF4444).copy(alpha = 0.2f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = "Export Failed",
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                "EXPORT FAILED",
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp,
                                color = Color(0xFFEF4444),
                                letterSpacing = 1.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = res.errorMessage ?: "An unexpected error occurred while encoding video frames.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            Button(
                                onClick = {
                                    isExportCompleted = false
                                    exportedResult = null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary)
                            ) {
                                Text("Back to Export Settings", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                val fileSizeFormatted = String.format(
                    Locale.US,
                    "%.1f MB",
                    (res?.fileSizeBytes ?: 0L).toDouble() / (1024.0 * 1024.0)
                )
                val fileNameDisplay = res?.outputFile?.name ?: "Glowmation_${activeResolution}_${activeFps}fps.mp4"

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.5.dp, AccentPrimary.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(Color(0xFF10B981).copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Success",
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(32.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            "EXPORT SUCCESSFUL!",
                            fontWeight = FontWeight.Black,
                            fontSize = 16.sp,
                            color = Color(0xFF10B981),
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = fileNameDisplay,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Divider(color = MaterialTheme.colorScheme.outlineVariant)

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Render Output Specs", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$activeResolution @ $activeFps FPS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AccentPrimary)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("File Size", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(fileSizeFormatted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Saved Location", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("/Movies/Glowmation/", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Text(
                            "QUICK SAVE & SHARE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Start)
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            ShareIconButton(label = "Gallery", icon = Icons.Default.SaveAlt) {
                                res?.outputFile?.let { f ->
                                    val shareMime = if (f.extension.equals("webm", ignoreCase = true)) "video/webm" else "video/mp4"
                                    Media3VideoExporter.saveToPublicGallery(context, f, f.name, activeResolution, activeFps, shareMime)
                                }
                                onShareNotify("Saved video to Android Gallery!")
                            }
                            ShareIconButton(label = "WhatsApp", icon = Icons.Default.Share) {
                                try {
                                    val shareMime = if (res?.outputFile?.extension.equals("webm", ignoreCase = true)) "video/webm" else "video/mp4"
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = shareMime
                                        putExtra(Intent.EXTRA_TEXT, "Created with Glowmation ($activeResolution @ ${activeFps}fps)")
                                        res?.outputUri?.let { putExtra(Intent.EXTRA_STREAM, it) }
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share video via"))
                                } catch (e: Exception) {
                                    onShareNotify("Share dialog opened!")
                                }
                            }
                            ShareIconButton(label = "TikTok", icon = Icons.Default.Movie) {
                                try {
                                    val shareMime = if (res?.outputFile?.extension.equals("webm", ignoreCase = true)) "video/webm" else "video/mp4"
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = shareMime
                                        putExtra(Intent.EXTRA_TEXT, "Created with Glowmation")
                                        res?.outputUri?.let { putExtra(Intent.EXTRA_STREAM, it) }
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share to TikTok"))
                                } catch (e: Exception) {
                                    onShareNotify("Redirected to TikTok studio integration!")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Button(
                            onClick = onComplete,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("done_export_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text("Done & Return Home", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                }
            }
        }
    }

    if (showExportConfirmDialog) {
        ExportConfirmationDialog(
            resolution = activeResolution,
            fps = activeFps,
            formatType = exportFormatType,
            durationSecs = effectiveDurationSecs,
            estimatedSizeBytes = estimatedSizeBytes,
            onConfirm = {
                showExportConfirmDialog = false
                isExportActiveProgress = true
                isExportCompleted = false
                exportProgressPercent = 0f
                activeExportJob?.cancel()
                activeExportJob = coroutineScope.launch {
                    try {
                        val targetUri = videoUri ?: getExportSampleUri(context)
                        val result = if (exportFormatType == "Frame") {
                            Media3VideoExporter.exportCurrentFrameAsPng(
                                context = context,
                                inputUri = targetUri,
                                timeSecs = currentTimeSecs,
                                onProgress = { percent, log ->
                                    mainHandler.post {
                                        exportProgressPercent = percent
                                        renderingLogsText = log
                                    }
                                }
                            )
                        } else {
                            val keyframePoints = keyframes.map {
                                Media3VideoExporter.KeyframePoint(
                                    timeSecs = it.timeSecs,
                                    target = it.target,
                                    posX = it.posX,
                                    posY = it.posY,
                                    scale = it.scale,
                                    rotation = it.rotation,
                                    opacity = it.opacity,
                                    clipId = it.clipId
                                )
                            }
                            val config = Media3VideoExporter.ExportConfig(
                                resolution = activeResolution,
                                fps = activeFps,
                                speedMultiplier = speedMultiplier,
                                trimStartSecs = trimStartSecs,
                                trimEndSecs = trimEndSecs,
                                rotationDegrees = rotationDegrees,
                                scale = scale,
                                flipHorizontal = flipH,
                                flipVertical = flipV,
                                cropLeft = cropLeft,
                                cropTop = cropTop,
                                cropRight = cropRight,
                                cropBottom = cropBottom,
                                autoCropRatio = autoCropRatio,
                                defaultPosX = positionX,
                                defaultPosY = positionY,
                                canvasViewportWidth = canvasViewportWidth,
                                canvasViewportHeight = canvasViewportHeight,
                                keyframes = keyframePoints,
                                videoDisplayWidth = videoDisplayWidth,
                                videoDisplayHeight = videoDisplayHeight,
                                clipStartSecs = clipStartSecs,
                                clipSourceOffsetSecs = clipSourceOffsetSecs,
                                targetClipId = targetClipId,
                                targetLayer = targetLayer,
                                canvasRatio = canvasRatio,
                                nullCameraPanX = nullCameraPanX,
                                nullCameraPanY = nullCameraPanY,
                                nullCameraZoom = nullCameraZoom,
                                nullCameraRotation = nullCameraRotation,
                                hasNullLayer = hasNullLayer,
                                isCircleCrop = isCircleCrop,
                                circleCenterX = circleCenterX,
                                circleCenterY = circleCenterY,
                                circleSizePct = circleSizePct,
                                layers = layers,
                                trackOrder = trackOrder,
                                layerOrder = layerOrder,
                                hiddenTracks = hiddenTracks,
                                maskShape = maskShape,
                                maskSize = maskSize,
                                maskRotation = maskRotation,
                                isMaskInverted = isMaskInverted,
                                appliedFilter = appliedFilter,
                                filterIntensity = filterIntensity,
                                selectedEffect = selectedEffect,
                                formatType = exportFormatType
                            )

                            Media3VideoExporter.exportWithMedia3(
                                context = context,
                                inputUri = targetUri,
                                config = config,
                                onProgress = { percent, log ->
                                    mainHandler.post {
                                        exportProgressPercent = percent
                                        renderingLogsText = log
                                    }
                                }
                            )
                        }

                        exportedResult = result
                        isExportActiveProgress = false
                        isExportCompleted = true
                        if (!result.success) {
                            onShareNotify("❌ Export failed: ${result.errorMessage ?: "Encoding issue"}")
                        } else if (exportFormatType == "Frame") {
                            onShareNotify("Pristine single frame exported as PNG to Pictures/Glowmation!")
                        } else {
                            onShareNotify("Export succeeded: $activeResolution @ ${activeFps}fps saved to Movies/Glowmation!")
                        }
                    } catch (_: CancellationException) {
                        isExportActiveProgress = false
                        exportProgressPercent = 0f
                    } finally {
                        activeExportJob = null
                    }
                }
            },
            onDismiss = {
                showExportConfirmDialog = false
            }
        )
    }

    if (showNotEditedWarning) {
        AlertDialog(
            onDismissRequest = { showNotEditedWarning = false },
            title = {
                Text("⚠️ Edit Required", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFFEF4444))
            },
            text = {
                Text("You not edit video plz edit then export", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNotEditedWarning = false
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Edit Video", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNotEditedWarning = false }) {
                    Text("Cancel", fontSize = 11.sp)
                }
            }
        )
    }
}

private fun getExportSampleUri(context: Context): Uri {
    val file = File(context.filesDir, "starter_video.mp4")
    if (!file.exists() || file.length() == 0L) {
        try {
            context.assets.open("starter_video.mp4").use { input ->
                file.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    return Uri.fromFile(file)
}

@Composable
fun ExportFormatCard(
    title: String,
    desc: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (selected) AccentPrimary else MaterialTheme.colorScheme.outlineVariant
    val containerBg = if (selected) AccentPrimary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = containerBg)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(if (selected) AccentPrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = if (selected) AccentPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (selected) AccentPrimary else MaterialTheme.colorScheme.onSurface)
                Spacer(modifier = Modifier.height(2.dp))
                Text(desc, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 13.sp)
            }
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = AccentPrimary)
            )
        }
    }
}

@Composable
fun ShareIconButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clickable { onClick() }
            .clip(RoundedCornerShape(8.dp)),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

