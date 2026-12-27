package com.example.ui.screens

import android.os.Build
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.media.MediaMetadataRetriever
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.util.VideoThumbnailHelper
import com.example.utils.ChromaKeyFrameBaker
import com.example.utils.CutoutSegmentationHelper
import com.example.ui.theme.*
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex

enum class RectCropHandle {
    TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT,
    TOP_EDGE, BOTTOM_EDGE, LEFT_EDGE, RIGHT_EDGE,
    MOVE_BOX
}

data class RectCropBoundsPct(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

private data class TextureViewCropOutlineSpec(
    val hasCrop: Boolean,
    val isCropToolActive: Boolean,
    val cropLeft: Float,
    val cropTop: Float,
    val cropRight: Float,
    val cropBottom: Float,
    val isCircle: Boolean,
    val circleCenterX: Float,
    val circleCenterY: Float,
    val circleSizePct: Float,
    val flipH: Boolean,
    val flipV: Boolean
)

private val appliedTextureViewOutlineSpecs =
    java.util.Collections.synchronizedMap(java.util.WeakHashMap<android.view.TextureView, TextureViewCropOutlineSpec>())

fun applyTextureViewCropOutline(
    textureView: android.view.TextureView,
    hasCrop: Boolean,
    isCropToolActive: Boolean,
    cropLeft: Float,
    cropTop: Float,
    cropRight: Float,
    cropBottom: Float,
    isCircle: Boolean,
    circleCenterX: Float,
    circleCenterY: Float,
    circleSizePct: Float,
    flipH: Boolean,
    flipV: Boolean
) {
    val activeCrop = hasCrop && !isCropToolActive
    val spec = if (!activeCrop) {
        TextureViewCropOutlineSpec(
            hasCrop = false,
            isCropToolActive = false,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 100f,
            cropBottom = 100f,
            isCircle = false,
            circleCenterX = 0.5f,
            circleCenterY = 0.5f,
            circleSizePct = 80f,
            flipH = false,
            flipV = false
        )
    } else {
        TextureViewCropOutlineSpec(
            hasCrop = true,
            isCropToolActive = false,
            cropLeft = cropLeft,
            cropTop = cropTop,
            cropRight = cropRight,
            cropBottom = cropBottom,
            isCircle = isCircle,
            circleCenterX = circleCenterX,
            circleCenterY = circleCenterY,
            circleSizePct = circleSizePct,
            flipH = flipH,
            flipV = flipV
        )
    }

    val prev = appliedTextureViewOutlineSpecs[textureView]
    if (prev == spec) return

    if (!activeCrop) {
        appliedTextureViewOutlineSpecs[textureView] = spec
        if (textureView.clipToOutline) {
            textureView.clipToOutline = false
            textureView.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            textureView.invalidateOutline()
        }
        return
    }

    val effL = if (flipH) 100f - cropRight else cropLeft
    val effR = if (flipH) 100f - cropLeft else cropRight
    val effT = if (flipV) 100f - cropBottom else cropTop
    val effB = if (flipV) 100f - cropTop else cropBottom
    val effCx = if (flipH) 1f - circleCenterX else circleCenterX
    val effCy = if (flipV) 1f - circleCenterY else circleCenterY

    textureView.outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
            val w = view.width.coerceAtLeast(2)
            val h = view.height.coerceAtLeast(2)
            if (isCircle) {
                val c = computeTrueCircleCropRect(
                    layerWidthPx = w.toFloat(),
                    layerHeightPx = h.toFloat(),
                    circleCenterX = effCx,
                    circleCenterY = effCy,
                    circleSizePct = circleSizePct
                )
                outline.setOval(
                    c.left.roundToInt().coerceIn(0, w - 1),
                    c.top.roundToInt().coerceIn(0, h - 1),
                    c.right.roundToInt().coerceIn(1, w),
                    c.bottom.roundToInt().coerceIn(1, h)
                )
            } else {
                val l = ((effL.coerceIn(0f, 95f) / 100f) * w).roundToInt().coerceIn(0, w - 1)
                val t = ((effT.coerceIn(0f, 95f) / 100f) * h).roundToInt().coerceIn(0, h - 1)
                val r = ((effR.coerceIn(effL + 1f, 100f) / 100f) * w).roundToInt().coerceIn(l + 1, w)
                val b = ((effB.coerceIn(effT + 1f, 100f) / 100f) * h).roundToInt().coerceIn(t + 1, h)
                outline.setRect(l, t, r, b)
            }
        }
    }
    textureView.clipToOutline = true
    appliedTextureViewOutlineSpecs[textureView] = spec
    textureView.invalidateOutline()
}

internal fun applyTextureViewColorAdjust(
    textureView: android.view.TextureView,
    params: com.example.utils.ColorAdjustParams
) {
    if (params.isNeutral()) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { textureView.setRenderEffect(null) } catch (_: Throwable) {}
        }
        if (textureView.layerType != android.view.View.LAYER_TYPE_NONE) {
            textureView.setLayerType(android.view.View.LAYER_TYPE_NONE, null)
        }
        return
    }
    val cm = com.example.utils.ColorAdjustmentEngine.buildFastColorMatrix(params)
    val cmFilter = android.graphics.ColorMatrixColorFilter(cm)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        try {
            textureView.setRenderEffect(android.graphics.RenderEffect.createColorFilterEffect(cmFilter))
            if (textureView.layerType != android.view.View.LAYER_TYPE_NONE) {
                textureView.setLayerType(android.view.View.LAYER_TYPE_NONE, null)
            }
            return
        } catch (_: Throwable) {}
    }
    val paint = android.graphics.Paint().apply { colorFilter = cmFilter }
    textureView.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, paint)
}

internal fun com.example.utils.ColorAdjustParams.toComposeColorFilterOrNull(): androidx.compose.ui.graphics.ColorFilter? {
    if (isNeutral()) return null
    val cm = com.example.utils.ColorAdjustmentEngine.buildFastColorMatrix(this)
    return androidx.compose.ui.graphics.ColorFilter.colorMatrix(
        androidx.compose.ui.graphics.ColorMatrix(cm.array)
    )
}

fun classifyRectCropHitTarget(
    xPx: Float,
    yPx: Float,
    leftPx: Float,
    topPx: Float,
    rightPx: Float,
    bottomPx: Float,
    cornerSlopPx: Float,
    edgeSlopPx: Float
): RectCropHandle? {
    val boxW = (rightPx - leftPx).coerceAtLeast(1f)
    val boxH = (bottomPx - topPx).coerceAtLeast(1f)
    val minBoxDim = minOf(boxW, boxH)
    val effCornerSlop = minOf(cornerSlopPx, (minBoxDim * 0.28f).coerceAtLeast(8f))
    val effEdgeSlop = minOf(edgeSlopPx, (minBoxDim * 0.22f).coerceAtLeast(6f))

    val corners = listOf(
        RectCropHandle.TOP_LEFT to kotlin.math.hypot(xPx - leftPx, yPx - topPx),
        RectCropHandle.TOP_RIGHT to kotlin.math.hypot(xPx - rightPx, yPx - topPx),
        RectCropHandle.BOTTOM_LEFT to kotlin.math.hypot(xPx - leftPx, yPx - bottomPx),
        RectCropHandle.BOTTOM_RIGHT to kotlin.math.hypot(xPx - rightPx, yPx - bottomPx)
    )
    val bestCorner = corners.minByOrNull { it.second }
    if (bestCorner != null && bestCorner.second <= effCornerSlop) {
        return bestCorner.first
    }

    val edgeCandidates = mutableListOf<Pair<RectCropHandle, Float>>()
    if (xPx in (leftPx - effEdgeSlop)..(rightPx + effEdgeSlop)) {
        val dTop = kotlin.math.abs(yPx - topPx)
        val dBottom = kotlin.math.abs(yPx - bottomPx)
        if (dTop <= effEdgeSlop) edgeCandidates.add(RectCropHandle.TOP_EDGE to dTop)
        if (dBottom <= effEdgeSlop) edgeCandidates.add(RectCropHandle.BOTTOM_EDGE to dBottom)
    }
    if (yPx in (topPx - effEdgeSlop)..(bottomPx + effEdgeSlop)) {
        val dLeft = kotlin.math.abs(xPx - leftPx)
        val dRight = kotlin.math.abs(xPx - rightPx)
        if (dLeft <= effEdgeSlop) edgeCandidates.add(RectCropHandle.LEFT_EDGE to dLeft)
        if (dRight <= effEdgeSlop) edgeCandidates.add(RectCropHandle.RIGHT_EDGE to dRight)
    }
    val bestEdge = edgeCandidates.minByOrNull { it.second }
    if (bestEdge != null) {
        return bestEdge.first
    }

    if (xPx in leftPx..rightPx && yPx in topPx..bottomPx) {
        return RectCropHandle.MOVE_BOX
    }
    return null
}

fun applyRectCropDragDelta(
    bounds: RectCropBoundsPct,
    handle: RectCropHandle,
    dxPct: Float,
    dyPct: Float,
    totalW: Float,
    totalH: Float,
    aspectLock: Float?,
    minEdgePct: Float = 5f
): RectCropBoundsPct {
    val safeW = totalW.coerceAtLeast(10f)
    val safeH = totalH.coerceAtLeast(10f)
    var curL = bounds.left.coerceIn(0f, 100f - minEdgePct)
    var curT = bounds.top.coerceIn(0f, 100f - minEdgePct)
    var curR = bounds.right.coerceIn(curL + minEdgePct, 100f)
    var curB = bounds.bottom.coerceIn(curT + minEdgePct, 100f)

    if (handle == RectCropHandle.MOVE_BOX) {
        val spanW = curR - curL
        val spanH = curB - curT
        val newL = (curL + dxPct).coerceIn(0f, (100f - spanW).coerceAtLeast(0f))
        val newT = (curT + dyPct).coerceIn(0f, (100f - spanH).coerceAtLeast(0f))
        return RectCropBoundsPct(newL, newT, newL + spanW, newT + spanH)
    }

    if (aspectLock == null) {
        when (handle) {
            RectCropHandle.LEFT_EDGE -> curL = (curL + dxPct).coerceIn(0f, (curR - minEdgePct).coerceAtLeast(0f))
            RectCropHandle.RIGHT_EDGE -> curR = (curR + dxPct).coerceIn((curL + minEdgePct).coerceAtMost(100f), 100f)
            RectCropHandle.TOP_EDGE -> curT = (curT + dyPct).coerceIn(0f, (curB - minEdgePct).coerceAtLeast(0f))
            RectCropHandle.BOTTOM_EDGE -> curB = (curB + dyPct).coerceIn((curT + minEdgePct).coerceAtMost(100f), 100f)
            RectCropHandle.TOP_LEFT -> {
                curL = (curL + dxPct).coerceIn(0f, (curR - minEdgePct).coerceAtLeast(0f))
                curT = (curT + dyPct).coerceIn(0f, (curB - minEdgePct).coerceAtLeast(0f))
            }
            RectCropHandle.TOP_RIGHT -> {
                curR = (curR + dxPct).coerceIn((curL + minEdgePct).coerceAtMost(100f), 100f)
                curT = (curT + dyPct).coerceIn(0f, (curB - minEdgePct).coerceAtLeast(0f))
            }
            RectCropHandle.BOTTOM_LEFT -> {
                curL = (curL + dxPct).coerceIn(0f, (curR - minEdgePct).coerceAtLeast(0f))
                curB = (curB + dyPct).coerceIn((curT + minEdgePct).coerceAtMost(100f), 100f)
            }
            RectCropHandle.BOTTOM_RIGHT -> {
                curR = (curR + dxPct).coerceIn((curL + minEdgePct).coerceAtMost(100f), 100f)
                curB = (curB + dyPct).coerceIn((curT + minEdgePct).coerceAtMost(100f), 100f)
            }
            RectCropHandle.MOVE_BOX -> {}
        }
        return RectCropBoundsPct(curL, curT, curR, curB)
    }

    val minWByH = ((minEdgePct / 100f) * safeH * aspectLock / safeW) * 100f
    val minLockedWPct = maxOf(minEdgePct, minWByH)
    when (handle) {
        RectCropHandle.TOP_EDGE, RectCropHandle.BOTTOM_EDGE -> {
            val candT = if (handle == RectCropHandle.TOP_EDGE) (curT + dyPct).coerceIn(0f, (curB - minEdgePct).coerceAtLeast(0f)) else curT
            val candB = if (handle == RectCropHandle.BOTTOM_EDGE) (curB + dyPct).coerceIn((curT + minEdgePct).coerceAtMost(100f), 100f) else curB
            val midX = (curL + curR) * 0.5f
            val desiredW = ((((candB - candT) / 100f) * safeH * aspectLock) / safeW) * 100f
            val maxW = minOf(midX * 2f, (100f - midX) * 2f).coerceAtLeast(minEdgePct)
            val clampedW = desiredW.coerceIn(minLockedWPct.coerceAtMost(maxW), maxW)
            val clampedH = ((((clampedW / 100f) * safeW) / aspectLock) / safeH) * 100f
            curL = midX - clampedW * 0.5f
            curR = midX + clampedW * 0.5f
            if (handle == RectCropHandle.TOP_EDGE) curT = (curB - clampedH).coerceIn(0f, curB - minEdgePct)
            else curB = (curT + clampedH).coerceIn(curT + minEdgePct, 100f)
        }
        RectCropHandle.LEFT_EDGE, RectCropHandle.RIGHT_EDGE -> {
            val candL = if (handle == RectCropHandle.LEFT_EDGE) (curL + dxPct).coerceIn(0f, (curR - minEdgePct).coerceAtLeast(0f)) else curL
            val candR = if (handle == RectCropHandle.RIGHT_EDGE) (curR + dxPct).coerceIn((curL + minEdgePct).coerceAtMost(100f), 100f) else curR
            val midY = (curT + curB) * 0.5f
            val desiredH = ((((candR - candL) / 100f) * safeW / aspectLock) / safeH) * 100f
            val maxH = minOf(midY * 2f, (100f - midY) * 2f).coerceAtLeast(minEdgePct)
            val minLockedHPct = maxOf(minEdgePct, (((minEdgePct / 100f) * safeW / aspectLock) / safeH) * 100f)
            val clampedH = desiredH.coerceIn(minLockedHPct.coerceAtMost(maxH), maxH)
            val clampedW = ((((clampedH / 100f) * safeH) * aspectLock) / safeW) * 100f
            curT = midY - clampedH * 0.5f
            curB = midY + clampedH * 0.5f
            if (handle == RectCropHandle.LEFT_EDGE) curL = (curR - clampedW).coerceIn(0f, curR - minEdgePct)
            else curR = (curL + clampedW).coerceIn(curL + minEdgePct, 100f)
        }
        RectCropHandle.TOP_LEFT, RectCropHandle.TOP_RIGHT, RectCropHandle.BOTTOM_LEFT, RectCropHandle.BOTTOM_RIGHT -> {
            val moveLeft = handle == RectCropHandle.TOP_LEFT || handle == RectCropHandle.BOTTOM_LEFT
            val moveTop = handle == RectCropHandle.TOP_LEFT || handle == RectCropHandle.TOP_RIGHT
            val anchorX = if (moveLeft) curR else curL
            val anchorY = if (moveTop) curB else curT
            val wFromDx = if (moveLeft) (anchorX - (curL + dxPct)) else ((curR + dxPct) - anchorX)
            val hFromDy = if (moveTop) (anchorY - (curT + dyPct)) else ((curB + dyPct) - anchorY)
            val wFromDy = (((hFromDy / 100f) * safeH) * aspectLock / safeW) * 100f
            val candW = if (kotlin.math.abs(dxPct) * safeW >= kotlin.math.abs(dyPct) * safeH) wFromDx else wFromDy
            val maxWPct = if (moveLeft) anchorX else (100f - anchorX)
            val maxHPct = if (moveTop) anchorY else (100f - anchorY)
            val maxWByH = ((maxHPct / 100f) * safeH * aspectLock / safeW) * 100f
            val maxBoundW = minOf(maxWPct, maxWByH).coerceAtLeast(minEdgePct)
            val clampedW = candW.coerceIn(minLockedWPct.coerceAtMost(maxBoundW), maxBoundW)
            val clampedH = (((clampedW / 100f) * safeW / aspectLock) / safeH) * 100f
            if (moveLeft) curL = anchorX - clampedW else curR = anchorX + clampedW
            if (moveTop) curT = anchorY - clampedH else curB = anchorY + clampedH
        }
        RectCropHandle.MOVE_BOX -> {}
    }
    return RectCropBoundsPct(
        left = curL.coerceIn(0f, 100f - minEdgePct),
        top = curT.coerceIn(0f, 100f - minEdgePct),
        right = curR.coerceIn(curL + minEdgePct, 100f),
        bottom = curB.coerceIn(curT + minEdgePct, 100f)
    )
}

fun layerLocalToCanvasPoint(
    layerX: Float,
    layerY: Float,
    layerCenterCanvasX: Float,
    layerCenterCanvasY: Float,
    layerWidthPx: Float,
    layerHeightPx: Float,
    drawScale: Float,
    drawRotationDeg: Float
): Offset {
    val safeScale = drawScale.coerceAtLeast(0.05f)
    val dxLocal = (layerX - layerWidthPx * 0.5f) * safeScale
    val dyLocal = (layerY - layerHeightPx * 0.5f) * safeScale
    val rad = Math.toRadians(drawRotationDeg.toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val rotX = dxLocal * cosR - dyLocal * sinR
    val rotY = dxLocal * sinR + dyLocal * cosR
    return Offset(layerCenterCanvasX + rotX, layerCenterCanvasY + rotY)
}

fun canvasPointToLayerLocal(
    canvasX: Float,
    canvasY: Float,
    layerCenterCanvasX: Float,
    layerCenterCanvasY: Float,
    layerWidthPx: Float,
    layerHeightPx: Float,
    drawScale: Float,
    drawRotationDeg: Float
): Offset {
    val safeScale = drawScale.coerceAtLeast(0.05f)
    val dx = canvasX - layerCenterCanvasX
    val dy = canvasY - layerCenterCanvasY
    val rad = Math.toRadians(drawRotationDeg.toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val unrotX = dx * cosR + dy * sinR
    val unrotY = -dx * sinR + dy * cosR
    return Offset(
        x = unrotX / safeScale + layerWidthPx * 0.5f,
        y = unrotY / safeScale + layerHeightPx * 0.5f
    )
}

enum class CircleCropHandle {
    MOVE_CIRCLE,
    RESIZE_RING
}

fun classifyCircleCropHitTarget(
    xPx: Float,
    yPx: Float,
    circleCenterXPx: Float,
    circleCenterYPx: Float,
    radiusPx: Float,
    ringHitBandPx: Float
): CircleCropHandle? {
    val dist = kotlin.math.hypot(xPx - circleCenterXPx, yPx - circleCenterYPx)
    val outerMax = radiusPx + ringHitBandPx
    if (dist > outerMax) return null
    val innerBand = minOf(ringHitBandPx, (radiusPx * 0.45f).coerceAtLeast(4f))
    return if (dist >= (radiusPx - innerBand)) {
        CircleCropHandle.RESIZE_RING
    } else {
        CircleCropHandle.MOVE_CIRCLE
    }
}

@Composable
fun LayerCropInteractiveOverlay(
    state: VideoEditorState,
    isTargetOverlay: Boolean,
    clipId: String?,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    layerWidthPx: Float,
    layerHeightPx: Float,
    drawOffsetX: Float,
    drawOffsetY: Float,
    drawScale: Float,
    drawRotationDeg: Float,
    accentColor: Color,
    onSaveHistory: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeScale = drawScale.coerceIn(0.1f, 10f)
    val invScale = (1f / safeScale).coerceIn(0.25f, 4.0f)
    val isCircle = state.activeLayerIsCircleCrop()
    val cL = state.activeLayerCropLeft()
    val cT = state.activeLayerCropTop()
    val cR = state.activeLayerCropRight()
    val cB = state.activeLayerCropBottom()
    val ccX = state.activeLayerCircleCenterX()
    val ccY = state.activeLayerCircleCenterY()
    val cSizePct = state.activeLayerCircleSizePct()
    val preset = if (isTargetOverlay) state.overlayCropPreset else state.activeCropPreset

    val totalW = layerWidthPx.coerceAtLeast(10f)
    val totalH = layerHeightPx.coerceAtLeast(10f)
    val layerCenterX = canvasWidthPx * 0.5f + drawOffsetX.roundToInt().toFloat()
    val layerCenterY = canvasHeightPx * 0.5f + drawOffsetY.roundToInt().toFloat()
    val density = LocalDensity.current

    val currentLayerW by rememberUpdatedState(totalW)
    val currentLayerH by rememberUpdatedState(totalH)
    val currentLayerCenterX by rememberUpdatedState(layerCenterX)
    val currentLayerCenterY by rememberUpdatedState(layerCenterY)
    val currentScale by rememberUpdatedState(safeScale)
    val currentRotation by rememberUpdatedState(drawRotationDeg)

    if (isCircle) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(isTargetOverlay, clipId) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = currentLayerW
                        val h = currentLayerH
                        val cx = currentLayerCenterX
                        val cy = currentLayerCenterY
                        val s = currentScale
                        val rot = currentRotation
                        val curInvScale = (1f / s).coerceIn(0.25f, 4.0f)
                        val ringHitBand = with(density) { (26.dp.toPx() * curInvScale).coerceIn(14f, 90f) }

                        val downLocal = canvasPointToLayerLocal(
                            canvasX = down.position.x,
                            canvasY = down.position.y,
                            layerCenterCanvasX = cx,
                            layerCenterCanvasY = cy,
                            layerWidthPx = w,
                            layerHeightPx = h,
                            drawScale = s,
                            drawRotationDeg = rot
                        )
                        val curCircle = computeTrueCircleCropRect(
                            layerWidthPx = w,
                            layerHeightPx = h,
                            circleCenterX = state.activeLayerCircleCenterX(),
                            circleCenterY = state.activeLayerCircleCenterY(),
                            circleSizePct = state.activeLayerCircleSizePct()
                        )
                        val circleHandle = classifyCircleCropHitTarget(
                            xPx = downLocal.x,
                            yPx = downLocal.y,
                            circleCenterXPx = curCircle.centerX,
                            circleCenterYPx = curCircle.centerY,
                            radiusPx = curCircle.radius,
                            ringHitBandPx = ringHitBand
                        )
                        down.consume()
                        if (circleHandle == null) {
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                            return@awaitEachGesture
                        }

                        val isResizingRing = circleHandle == CircleCropHandle.RESIZE_RING
                        var historySaved = false
                        var prevPos = down.position
                        do {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.pressed }
                            if (ch == null) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            event.changes.forEach { it.consume() }
                            val prevLocal = canvasPointToLayerLocal(
                                canvasX = prevPos.x,
                                canvasY = prevPos.y,
                                layerCenterCanvasX = cx,
                                layerCenterCanvasY = cy,
                                layerWidthPx = w,
                                layerHeightPx = h,
                                drawScale = s,
                                drawRotationDeg = rot
                            )
                            val curLocal = canvasPointToLayerLocal(
                                canvasX = ch.position.x,
                                canvasY = ch.position.y,
                                layerCenterCanvasX = cx,
                                layerCenterCanvasY = cy,
                                layerWidthPx = w,
                                layerHeightPx = h,
                                drawScale = s,
                                drawRotationDeg = rot
                            )
                            val deltaLocal = curLocal - prevLocal
                            if (deltaLocal.getDistance() > 0.25f) {
                                if (!historySaved) {
                                    historySaved = true
                                    onSaveHistory(if (isResizingRing) "Resize Circle Crop" else "Move Circle Crop")
                                }
                                if (isResizingRing) {
                                    val cNow = computeTrueCircleCropRect(
                                        layerWidthPx = w,
                                        layerHeightPx = h,
                                        circleCenterX = state.activeLayerCircleCenterX(),
                                        circleCenterY = state.activeLayerCircleCenterY(),
                                        circleSizePct = state.activeLayerCircleSizePct()
                                    )
                                    val newRadius = kotlin.math.hypot(
                                        curLocal.x - cNow.centerX,
                                        curLocal.y - cNow.centerY
                                    )
                                    val minDim = minOf(w, h)
                                    val nextPct = ((newRadius * 2f / minDim) * 100f).coerceIn(10f, 100f)
                                    state.setActiveLayerCircleSizePct(nextPct)
                                } else {
                                    val cNow = computeTrueCircleCropRect(
                                        layerWidthPx = w,
                                        layerHeightPx = h,
                                        circleCenterX = state.activeLayerCircleCenterX(),
                                        circleCenterY = state.activeLayerCircleCenterY(),
                                        circleSizePct = state.activeLayerCircleSizePct()
                                    )
                                    val nextCircle = computeTrueCircleCropRect(
                                        layerWidthPx = w,
                                        layerHeightPx = h,
                                        circleCenterX = (cNow.centerX + deltaLocal.x) / w,
                                        circleCenterY = (cNow.centerY + deltaLocal.y) / h,
                                        circleSizePct = state.activeLayerCircleSizePct()
                                    )
                                    state.setActiveLayerCircleCenter(
                                        nextCircle.centerX / w,
                                        nextCircle.centerY / h
                                    )
                                }
                                prevPos = ch.position
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = totalW
                val h = totalH
                withTransform({
                    translate(
                        left = layerCenterX - w * 0.5f,
                        top = layerCenterY - h * 0.5f
                    )
                    rotate(
                        degrees = drawRotationDeg,
                        pivot = Offset(w * 0.5f, h * 0.5f)
                    )
                    scale(
                        scaleX = safeScale,
                        scaleY = safeScale,
                        pivot = Offset(w * 0.5f, h * 0.5f)
                    )
                }) {
                    val c = computeTrueCircleCropRect(w, h, ccX, ccY, cSizePct)
                    val fullPath = androidx.compose.ui.graphics.Path().apply {
                        addRect(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
                    }
                    val holePath = androidx.compose.ui.graphics.Path().apply {
                        addOval(androidx.compose.ui.geometry.Rect(c.left, c.top, c.right, c.bottom))
                    }
                    val dimmedPath = androidx.compose.ui.graphics.Path.combine(
                        androidx.compose.ui.graphics.PathOperation.Difference,
                        fullPath,
                        holePath
                    )
                    drawPath(dimmedPath, color = Color.Black.copy(alpha = 0.62f))
                    drawCircle(
                        color = accentColor,
                        radius = c.radius,
                        center = Offset(c.centerX, c.centerY),
                        style = Stroke(width = (2.2.dp.toPx() * invScale).coerceIn(1.5f, 6f))
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.85f),
                        radius = (c.radius - 1.dp.toPx() * invScale).coerceAtLeast(1f),
                        center = Offset(c.centerX, c.centerY),
                        style = Stroke(width = (1.dp.toPx() * invScale).coerceIn(1f, 3f))
                    )
                    val crossR = (6.dp.toPx() * invScale).coerceIn(4f, 14f)
                    drawLine(Color.White.copy(alpha = 0.85f), Offset(c.centerX - crossR, c.centerY), Offset(c.centerX + crossR, c.centerY), strokeWidth = 1.5.dp.toPx() * invScale)
                    drawLine(Color.White.copy(alpha = 0.85f), Offset(c.centerX, c.centerY - crossR), Offset(c.centerX, c.centerY + crossR), strokeWidth = 1.5.dp.toPx() * invScale)
                    val knobR = (5.dp.toPx() * invScale).coerceIn(4f, 14f)
                    val cardinalPts = listOf(
                        Offset(c.centerX, c.top),
                        Offset(c.right, c.centerY),
                        Offset(c.centerX, c.bottom),
                        Offset(c.left, c.centerY)
                    )
                    cardinalPts.forEach { pt ->
                        drawCircle(Color.White, radius = knobR, center = pt)
                        drawCircle(accentColor, radius = knobR, center = pt, style = Stroke(width = 1.5.dp.toPx() * invScale))
                    }
                }
            }
        }
    } else {
        val aspectLock = when (preset) {
            "1:1" -> 1f
            "9:16" -> 9f / 16f
            "16:9" -> 16f / 9f
            "4:3" -> 4f / 3f
            "3:4" -> 3f / 4f
            "2:3" -> 2f / 3f
            else -> null
        }
        val currentAspectLock by rememberUpdatedState(aspectLock)

        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(isTargetOverlay, clipId) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = currentLayerW
                        val h = currentLayerH
                        val cx = currentLayerCenterX
                        val cy = currentLayerCenterY
                        val s = currentScale
                        val rot = currentRotation
                        val lock = currentAspectLock
                        val curInvScale = (1f / s).coerceIn(0.25f, 4.0f)
                        val cornerSlopPx = with(density) { (30.dp.toPx() * curInvScale).coerceIn(16f, 90f) }
                        val edgeSlopPx = with(density) { (22.dp.toPx() * curInvScale).coerceIn(12f, 70f) }

                        val downLocal = canvasPointToLayerLocal(
                            canvasX = down.position.x,
                            canvasY = down.position.y,
                            layerCenterCanvasX = cx,
                            layerCenterCanvasY = cy,
                            layerWidthPx = w,
                            layerHeightPx = h,
                            drawScale = s,
                            drawRotationDeg = rot
                        )
                        val startL = state.activeLayerCropLeft()
                        val startT = state.activeLayerCropTop()
                        val startR = state.activeLayerCropRight()
                        val startB = state.activeLayerCropBottom()
                        val activeHandle = classifyRectCropHitTarget(
                            xPx = downLocal.x,
                            yPx = downLocal.y,
                            leftPx = w * (startL / 100f),
                            topPx = h * (startT / 100f),
                            rightPx = w * (startR / 100f),
                            bottomPx = h * (startB / 100f),
                            cornerSlopPx = cornerSlopPx,
                            edgeSlopPx = edgeSlopPx
                        )
                        down.consume()
                        if (activeHandle == null) {
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                            return@awaitEachGesture
                        }

                        var prevPos = down.position
                        do {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.pressed }
                            if (ch == null) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            event.changes.forEach { it.consume() }
                            val prevLocal = canvasPointToLayerLocal(
                                canvasX = prevPos.x,
                                canvasY = prevPos.y,
                                layerCenterCanvasX = cx,
                                layerCenterCanvasY = cy,
                                layerWidthPx = w,
                                layerHeightPx = h,
                                drawScale = s,
                                drawRotationDeg = rot
                            )
                            val curLocal = canvasPointToLayerLocal(
                                canvasX = ch.position.x,
                                canvasY = ch.position.y,
                                layerCenterCanvasX = cx,
                                layerCenterCanvasY = cy,
                                layerWidthPx = w,
                                layerHeightPx = h,
                                drawScale = s,
                                drawRotationDeg = rot
                            )
                            val deltaLocal = curLocal - prevLocal
                            if (deltaLocal.getDistance() > 0.25f) {
                                val currentBounds = RectCropBoundsPct(
                                    left = state.activeLayerCropLeft(),
                                    top = state.activeLayerCropTop(),
                                    right = state.activeLayerCropRight(),
                                    bottom = state.activeLayerCropBottom()
                                )
                                val nextBounds = applyRectCropDragDelta(
                                    bounds = currentBounds,
                                    handle = activeHandle,
                                    dxPct = (deltaLocal.x / w) * 100f,
                                    dyPct = (deltaLocal.y / h) * 100f,
                                    totalW = w,
                                    totalH = h,
                                    aspectLock = lock
                                )
                                state.setActiveLayerCropBounds(
                                    nextBounds.left,
                                    nextBounds.top,
                                    nextBounds.right,
                                    nextBounds.bottom
                                )
                                prevPos = ch.position
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = totalW
                val h = totalH
                withTransform({
                    translate(
                        left = layerCenterX - w * 0.5f,
                        top = layerCenterY - h * 0.5f
                    )
                    rotate(
                        degrees = drawRotationDeg,
                        pivot = Offset(w * 0.5f, h * 0.5f)
                    )
                    scale(
                        scaleX = safeScale,
                        scaleY = safeScale,
                        pivot = Offset(w * 0.5f, h * 0.5f)
                    )
                }) {
                    val lPx = w * (cL / 100f)
                    val tPx = h * (cT / 100f)
                    val rPx = w * (cR / 100f)
                    val bPx = h * (cB / 100f)
                    val boxW = (rPx - lPx).coerceAtLeast(12f)
                    val boxH = (bPx - tPx).coerceAtLeast(12f)

                    val fullRect = androidx.compose.ui.graphics.Path().apply {
                        addRect(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
                    }
                    val cropRectPath = androidx.compose.ui.graphics.Path().apply {
                        addRect(androidx.compose.ui.geometry.Rect(lPx, tPx, rPx, bPx))
                    }
                    val dimmedPath = androidx.compose.ui.graphics.Path.combine(
                        androidx.compose.ui.graphics.PathOperation.Difference,
                        fullRect,
                        cropRectPath
                    )
                    drawPath(dimmedPath, color = Color.Black.copy(alpha = 0.62f))

                    // Accent border
                    val borderW = (2.dp.toPx() * invScale).coerceIn(1.5f, 6f)
                    drawRect(
                        color = accentColor,
                        topLeft = Offset(lPx, tPx),
                        size = androidx.compose.ui.geometry.Size(boxW, boxH),
                        style = Stroke(width = borderW)
                    )

                    // Rule of thirds grid
                    val thirdW = boxW / 3f
                    val thirdH = boxH / 3f
                    val gridColor = Color.White.copy(alpha = 0.4f)
                    val gridW = (1.dp.toPx() * invScale).coerceIn(1f, 3f)
                    drawLine(gridColor, Offset(lPx + thirdW, tPx), Offset(lPx + thirdW, bPx), strokeWidth = gridW)
                    drawLine(gridColor, Offset(lPx + thirdW * 2f, tPx), Offset(lPx + thirdW * 2f, bPx), strokeWidth = gridW)
                    drawLine(gridColor, Offset(lPx, tPx + thirdH), Offset(rPx, tPx + thirdH), strokeWidth = gridW)
                    drawLine(gridColor, Offset(lPx, tPx + thirdH * 2f), Offset(rPx, tPx + thirdH * 2f), strokeWidth = gridW)

                    // White L-shaped corner brackets
                    val bracketLen = minOf(boxW, boxH, (18.dp.toPx() * invScale).coerceIn(10f, 36f)) * 0.45f +
                        (8.dp.toPx() * invScale).coerceAtMost(minOf(boxW, boxH) * 0.35f)
                    val bracketW = (3.dp.toPx() * invScale).coerceIn(2f, 8f)
                    val bc = Color.White
                    drawLine(bc, Offset(lPx, tPx), Offset(lPx + bracketLen, tPx), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(lPx, tPx), Offset(lPx, tPx + bracketLen), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(rPx, tPx), Offset(rPx - bracketLen, tPx), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(rPx, tPx), Offset(rPx, tPx + bracketLen), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(lPx, bPx), Offset(lPx + bracketLen, bPx), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(lPx, bPx), Offset(lPx, bPx - bracketLen), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(rPx, bPx), Offset(rPx - bracketLen, bPx), strokeWidth = bracketW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(rPx, bPx), Offset(rPx, bPx - bracketLen), strokeWidth = bracketW, cap = StrokeCap.Round)

                    // Visual edge grip pills (full edge hit target handled in pointerInput above)
                    val pillHalfLen = minOf(boxW, boxH) * 0.16f.coerceAtLeast(0.08f)
                    val pillLenPx = pillHalfLen.coerceIn((8.dp.toPx() * invScale).coerceIn(6f, 20f), (20.dp.toPx() * invScale).coerceIn(10f, 32f))
                    val pillW = (4.dp.toPx() * invScale).coerceIn(3f, 8f)
                    val midX = (lPx + rPx) * 0.5f
                    val midY = (tPx + bPx) * 0.5f
                    drawLine(bc, Offset(midX - pillLenPx, tPx), Offset(midX + pillLenPx, tPx), strokeWidth = pillW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(midX - pillLenPx, bPx), Offset(midX + pillLenPx, bPx), strokeWidth = pillW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(lPx, midY - pillLenPx), Offset(lPx, midY + pillLenPx), strokeWidth = pillW, cap = StrokeCap.Round)
                    drawLine(bc, Offset(rPx, midY - pillLenPx), Offset(rPx, midY + pillLenPx), strokeWidth = pillW, cap = StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
fun SelectionCornerHandles(
    modifier: Modifier = Modifier,
    handleColor: Color = LocalAppThemeState.current.activeGlowColor
) {
    Box(modifier = modifier) {
        // Top-Left handle
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset((-3).dp, (-3).dp)
                .size(8.dp)
                .background(Color.White, RoundedCornerShape(2.dp))
                .border(1.5.dp, handleColor, RoundedCornerShape(2.dp))
        )
        // Top-Right handle
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(3.dp, (-3).dp)
                .size(8.dp)
                .background(Color.White, RoundedCornerShape(2.dp))
                .border(1.5.dp, handleColor, RoundedCornerShape(2.dp))
        )
        // Bottom-Left handle
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset((-3).dp, 3.dp)
                .size(8.dp)
                .background(Color.White, RoundedCornerShape(2.dp))
                .border(1.5.dp, handleColor, RoundedCornerShape(2.dp))
        )
        // Bottom-Right handle
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(3.dp, 3.dp)
                .size(8.dp)
                .background(Color.White, RoundedCornerShape(2.dp))
                .border(1.5.dp, handleColor, RoundedCornerShape(2.dp))
        )
    }
}

enum class LayerZoomHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    TOP_EDGE,
    BOTTOM_EDGE,
    LEFT_EDGE,
    RIGHT_EDGE
}

fun classifyLayerZoomHitTarget(
    xPx: Float,
    yPx: Float,
    leftPx: Float,
    topPx: Float,
    rightPx: Float,
    bottomPx: Float,
    cornerSlopPx: Float,
    edgeSlopPx: Float
): LayerZoomHandle? {
    val corners = listOf(
        LayerZoomHandle.TOP_LEFT to Offset(leftPx, topPx),
        LayerZoomHandle.TOP_RIGHT to Offset(rightPx, topPx),
        LayerZoomHandle.BOTTOM_LEFT to Offset(leftPx, bottomPx),
        LayerZoomHandle.BOTTOM_RIGHT to Offset(rightPx, bottomPx)
    )
    var bestCorner: LayerZoomHandle? = null
    var bestCornerDist = Float.MAX_VALUE
    for ((handle, pt) in corners) {
        val d = kotlin.math.hypot(xPx - pt.x, yPx - pt.y)
        if (d <= cornerSlopPx && d < bestCornerDist) {
            bestCorner = handle
            bestCornerDist = d
        }
    }
    if (bestCorner != null) return bestCorner

    val minX = leftPx - edgeSlopPx
    val maxX = rightPx + edgeSlopPx
    val minY = topPx - edgeSlopPx
    val maxY = bottomPx + edgeSlopPx
    var bestEdge: LayerZoomHandle? = null
    var bestEdgeDist = Float.MAX_VALUE
    if (xPx in minX..maxX) {
        val dTop = kotlin.math.abs(yPx - topPx)
        if (dTop <= edgeSlopPx && dTop < bestEdgeDist) {
            bestEdge = LayerZoomHandle.TOP_EDGE
            bestEdgeDist = dTop
        }
        val dBottom = kotlin.math.abs(yPx - bottomPx)
        if (dBottom <= edgeSlopPx && dBottom < bestEdgeDist) {
            bestEdge = LayerZoomHandle.BOTTOM_EDGE
            bestEdgeDist = dBottom
        }
    }
    if (yPx in minY..maxY) {
        val dLeft = kotlin.math.abs(xPx - leftPx)
        if (dLeft <= edgeSlopPx && dLeft < bestEdgeDist) {
            bestEdge = LayerZoomHandle.LEFT_EDGE
            bestEdgeDist = dLeft
        }
        val dRight = kotlin.math.abs(xPx - rightPx)
        if (dRight <= edgeSlopPx && dRight < bestEdgeDist) {
            bestEdge = LayerZoomHandle.RIGHT_EDGE
            bestEdgeDist = dRight
        }
    }
    return bestEdge
}

fun computeLayerZoomScale(
    handle: LayerZoomHandle,
    startScale: Float,
    layerCenterCanvasX: Float,
    layerCenterCanvasY: Float,
    drawRotationDeg: Float,
    startCanvasPos: Offset,
    curCanvasPos: Offset
): Float {
    val rad = Math.toRadians(drawRotationDeg.toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val sDx = startCanvasPos.x - layerCenterCanvasX
    val sDy = startCanvasPos.y - layerCenterCanvasY
    val cDx = curCanvasPos.x - layerCenterCanvasX
    val cDy = curCanvasPos.y - layerCenterCanvasY

    val ratio = when (handle) {
        LayerZoomHandle.TOP_LEFT,
        LayerZoomHandle.TOP_RIGHT,
        LayerZoomHandle.BOTTOM_LEFT,
        LayerZoomHandle.BOTTOM_RIGHT -> {
            val startDist = kotlin.math.hypot(sDx, sDy).coerceAtLeast(16f)
            val dot = (cDx * sDx + cDy * sDy) / startDist
            if (dot <= 2f) {
                (2f / startDist)
            } else {
                kotlin.math.hypot(cDx, cDy) / startDist
            }
        }
        LayerZoomHandle.LEFT_EDGE,
        LayerZoomHandle.RIGHT_EDGE -> {
            val sign = if (handle == LayerZoomHandle.RIGHT_EDGE) 1f else -1f
            val startProj = kotlin.math.abs(sDx * cosR + sDy * sinR).coerceAtLeast(16f)
            val curProj = ((cDx * cosR + cDy * sinR) * sign).coerceAtLeast(2f)
            curProj / startProj
        }
        LayerZoomHandle.TOP_EDGE,
        LayerZoomHandle.BOTTOM_EDGE -> {
            val sign = if (handle == LayerZoomHandle.BOTTOM_EDGE) 1f else -1f
            val startProj = kotlin.math.abs(-sDx * sinR + sDy * cosR).coerceAtLeast(16f)
            val curProj = ((-cDx * sinR + cDy * cosR) * sign).coerceAtLeast(2f)
            curProj / startProj
        }
    }
    return (startScale.coerceIn(0.25f, 4.0f) * ratio).coerceIn(0.25f, 4.0f)
}

@Composable
fun LayerCornerZoomOverlay(
    isLocked: Boolean,
    isTargetOverlay: Boolean,
    clipId: String?,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    layerWidthPx: Float,
    layerHeightPx: Float,
    drawOffsetX: Float,
    drawOffsetY: Float,
    drawScale: Float,
    drawRotationDeg: Float,
    cropLeftPct: Float,
    cropTopPct: Float,
    cropRightPct: Float,
    cropBottomPct: Float,
    hasCrop: Boolean,
    accentColor: Color,
    onScaleStart: () -> Unit,
    onScaleChange: (Float) -> Unit,
    onScaleEnd: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeScale = drawScale.coerceIn(0.25f, 4.0f)
    val invScale = (1f / safeScale).coerceIn(0.25f, 4.0f)
    val totalW = layerWidthPx.coerceAtLeast(10f)
    val totalH = layerHeightPx.coerceAtLeast(10f)
    val layerCenterX = canvasWidthPx * 0.5f + drawOffsetX.roundToInt().toFloat()
    val layerCenterY = canvasHeightPx * 0.5f + drawOffsetY.roundToInt().toFloat()
    val density = LocalDensity.current

    val boxL = if (hasCrop) totalW * (cropLeftPct.coerceIn(0f, 99f) / 100f) else 0f
    val boxT = if (hasCrop) totalH * (cropTopPct.coerceIn(0f, 99f) / 100f) else 0f
    val boxR = if (hasCrop) totalW * (cropRightPct.coerceIn(1f, 100f) / 100f) else totalW
    val boxB = if (hasCrop) totalH * (cropBottomPct.coerceIn(1f, 100f) / 100f) else totalH

    val curW by rememberUpdatedState(totalW)
    val curH by rememberUpdatedState(totalH)
    val curCenterX by rememberUpdatedState(layerCenterX)
    val curCenterY by rememberUpdatedState(layerCenterY)
    val curScale by rememberUpdatedState(safeScale)
    val curRot by rememberUpdatedState(drawRotationDeg)
    val curBoxL by rememberUpdatedState(boxL)
    val curBoxT by rememberUpdatedState(boxT)
    val curBoxR by rememberUpdatedState(boxR)
    val curBoxB by rememberUpdatedState(boxB)
    val curLocked by rememberUpdatedState(isLocked)
    val curOnScaleStart by rememberUpdatedState(onScaleStart)
    val curOnScaleChange by rememberUpdatedState(onScaleChange)
    val curOnScaleEnd by rememberUpdatedState(onScaleEnd)

    var activeZoomHandle by remember { mutableStateOf<LayerZoomHandle?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(isTargetOverlay, clipId) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val s = curScale
                    val cx = curCenterX
                    val cy = curCenterY
                    val rot = curRot
                    val handleInvScale = (1f / s).coerceIn(0.25f, 4.0f)
                    val cornerSlopPx = with(density) { (28.dp.toPx() * handleInvScale).coerceIn(18f, 90f) }
                    val edgeSlopPx = with(density) { (18.dp.toPx() * handleInvScale).coerceIn(12f, 65f) }

                    val downLocal = canvasPointToLayerLocal(
                        canvasX = down.position.x,
                        canvasY = down.position.y,
                        layerCenterCanvasX = cx,
                        layerCenterCanvasY = cy,
                        layerWidthPx = curW,
                        layerHeightPx = curH,
                        drawScale = s,
                        drawRotationDeg = rot
                    )
                    val hitHandle = classifyLayerZoomHitTarget(
                        xPx = downLocal.x,
                        yPx = downLocal.y,
                        leftPx = curBoxL,
                        topPx = curBoxT,
                        rightPx = curBoxR,
                        bottomPx = curBoxB,
                        cornerSlopPx = cornerSlopPx,
                        edgeSlopPx = edgeSlopPx
                    )
                    // Only intercept touches on corners or edge handles; leave interior touches unconsumed for 1-finger move / 2-finger pinch.
                    if (hitHandle == null || curLocked) {
                        return@awaitEachGesture
                    }

                    down.consume()
                    activeZoomHandle = hitHandle
                    val startCanvasPos = down.position
                    val startScale = s
                    var latestScale = s
                    var historySaved = false

                    try {
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            val ch = pressed.firstOrNull()
                            if (ch == null) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            event.changes.forEach { it.consume() }
                            if ((ch.position - startCanvasPos).getDistance() > 2f) {
                                if (!historySaved) {
                                    historySaved = true
                                    curOnScaleStart()
                                }
                                latestScale = computeLayerZoomScale(
                                    handle = hitHandle,
                                    startScale = startScale,
                                    layerCenterCanvasX = cx,
                                    layerCenterCanvasY = cy,
                                    drawRotationDeg = rot,
                                    startCanvasPos = startCanvasPos,
                                    curCanvasPos = ch.position
                                )
                                curOnScaleChange(latestScale)
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        if (historySaved) {
                            curOnScaleEnd(latestScale)
                        }
                        activeZoomHandle = null
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            withTransform({
                translate(
                    left = layerCenterX - totalW * 0.5f,
                    top = layerCenterY - totalH * 0.5f
                )
                rotate(
                    degrees = drawRotationDeg,
                    pivot = Offset(totalW * 0.5f, totalH * 0.5f)
                )
                scale(
                    scaleX = safeScale,
                    scaleY = safeScale,
                    pivot = Offset(totalW * 0.5f, totalH * 0.5f)
                )
            }) {
                val lPx = boxL
                val tPx = boxT
                val rPx = boxR.coerceAtLeast(lPx + 8f)
                val bPx = boxB.coerceAtLeast(tPx + 8f)
                val boxW = rPx - lPx
                val boxH = bPx - tPx

                if (hasCrop || activeZoomHandle != null) {
                    val borderW = (1.6.dp.toPx() * invScale).coerceIn(1.2f, 5f)
                    drawRect(
                        color = accentColor.copy(alpha = if (activeZoomHandle != null) 0.9f else 0.7f),
                        topLeft = Offset(lPx, tPx),
                        size = androidx.compose.ui.geometry.Size(boxW, boxH),
                        style = Stroke(width = borderW)
                    )
                }

                // 4 Corner Handles ([ ])
                val sqSize = (8.dp.toPx() * invScale).coerceIn(5.5f, 22f)
                val sqHalf = sqSize * 0.5f
                val strokeW = (1.6.dp.toPx() * invScale).coerceIn(1.2f, 4.5f)
                val cornerList = listOf(
                    LayerZoomHandle.TOP_LEFT to Offset(lPx, tPx),
                    LayerZoomHandle.TOP_RIGHT to Offset(rPx, tPx),
                    LayerZoomHandle.BOTTOM_LEFT to Offset(lPx, bPx),
                    LayerZoomHandle.BOTTOM_RIGHT to Offset(rPx, bPx)
                )
                for ((h, pt) in cornerList) {
                    val isDraggingThis = activeZoomHandle == h
                    val fillCol = if (isDraggingThis) accentColor else Color.White
                    val rimCol = if (isDraggingThis) Color.White else accentColor
                    drawRoundRect(
                        color = fillCol,
                        topLeft = Offset(pt.x - sqHalf, pt.y - sqHalf),
                        size = androidx.compose.ui.geometry.Size(sqSize, sqSize),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx() * invScale)
                    )
                    drawRoundRect(
                        color = rimCol,
                        topLeft = Offset(pt.x - sqHalf, pt.y - sqHalf),
                        size = androidx.compose.ui.geometry.Size(sqSize, sqSize),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx() * invScale),
                        style = Stroke(width = strokeW)
                    )
                }

                // 4 Edge Stretch Pills (< >)
                val pillLen = minOf(boxW, boxH) * 0.14f
                val pillHalf = pillLen.coerceIn((6.dp.toPx() * invScale).coerceIn(4f, 16f), (14.dp.toPx() * invScale).coerceIn(8f, 26f))
                val pillStroke = (3.2.dp.toPx() * invScale).coerceIn(2.2f, 7f)
                val midX = (lPx + rPx) * 0.5f
                val midY = (tPx + bPx) * 0.5f
                drawLine(
                    color = if (activeZoomHandle == LayerZoomHandle.TOP_EDGE) accentColor else Color.White.copy(alpha = 0.92f),
                    start = Offset(midX - pillHalf, tPx),
                    end = Offset(midX + pillHalf, tPx),
                    strokeWidth = pillStroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = if (activeZoomHandle == LayerZoomHandle.BOTTOM_EDGE) accentColor else Color.White.copy(alpha = 0.92f),
                    start = Offset(midX - pillHalf, bPx),
                    end = Offset(midX + pillHalf, bPx),
                    strokeWidth = pillStroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = if (activeZoomHandle == LayerZoomHandle.LEFT_EDGE) accentColor else Color.White.copy(alpha = 0.92f),
                    start = Offset(lPx, midY - pillHalf),
                    end = Offset(lPx, midY + pillHalf),
                    strokeWidth = pillStroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = if (activeZoomHandle == LayerZoomHandle.RIGHT_EDGE) accentColor else Color.White.copy(alpha = 0.92f),
                    start = Offset(rPx, midY - pillHalf),
                    end = Offset(rPx, midY + pillHalf),
                    strokeWidth = pillStroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

// Snaps angles close to 0, 90, 180, 270, 360 degrees for crisp, clean two-finger video rotation without jumping
fun snapToStandardAngle(angle: Float): Float {
    val norm = (angle % 360f + 360f) % 360f
    val targets = listOf(0f, 90f, 180f, 270f, 360f)
    for (t in targets) {
        val diff = norm - t
        if (kotlin.math.abs(diff) < 3.5f) {
            return angle - diff
        }
    }
    return angle
}

// Custom Interactive Stencil Mask Shape supporting Linear, Mirror, Circle, Box, Star, and Heart
class VideoMaskShape(
    val shapeType: String,
    val sizePct: Float = 100f,
    val rotationDeg: Float = 0f,
    val isInverted: Boolean = false
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        if (shapeType.equals("None", ignoreCase = true)) {
            return androidx.compose.ui.graphics.Outline.Rectangle(
                androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)
            )
        }

        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val scale = (sizePct / 100f).coerceIn(0.1f, 3.5f)
        val matrix = android.graphics.Matrix().apply {
            postRotate(rotationDeg, cx, cy)
        }

        val baseAndroidPath = android.graphics.Path()

        when (shapeType.lowercase()) {
            "linear" -> {
                val halfH = (h * 0.5f * scale).coerceAtLeast(10f)
                baseAndroidPath.addRect(0f, cy - halfH, w, cy + halfH, android.graphics.Path.Direction.CW)
            }
            "mirror" -> {
                val band = (h * 0.25f * scale).coerceAtLeast(10f)
                baseAndroidPath.addRect(0f, cy - band, w, cy + band, android.graphics.Path.Direction.CW)
            }
            "circle" -> {
                val rx = (w / 2f) * scale
                val ry = (h / 2f) * scale
                baseAndroidPath.addOval(
                    android.graphics.RectF(cx - rx, cy - ry, cx + rx, cy + ry),
                    android.graphics.Path.Direction.CW
                )
            }
            "rectangle" -> {
                val rw = (w * 0.8f * scale).coerceAtLeast(20f)
                val rh = (h * 0.8f * scale).coerceAtLeast(20f)
                val cr = 14f * density.density
                baseAndroidPath.addRoundRect(
                    android.graphics.RectF(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f),
                    cr, cr,
                    android.graphics.Path.Direction.CW
                )
            }
            "star" -> {
                val rOuter = (minOf(w, h) * 0.45f * scale).coerceAtLeast(10f)
                val rInner = rOuter * 0.45f
                val points = 5
                for (i in 0 until points * 2) {
                    val angle = (i * Math.PI / points) - (Math.PI / 2.0)
                    val r = if (i % 2 == 0) rOuter else rInner
                    val x = (cx + r * Math.cos(angle)).toFloat()
                    val y = (cy + r * Math.sin(angle)).toFloat()
                    if (i == 0) baseAndroidPath.moveTo(x, y) else baseAndroidPath.lineTo(x, y)
                }
                baseAndroidPath.close()
            }
            "heart" -> {
                val rw = (w * 0.7f * scale).coerceAtLeast(20f)
                val rh = (h * 0.7f * scale).coerceAtLeast(20f)
                val topY = cy - rh * 0.4f
                baseAndroidPath.moveTo(cx, topY + rh * 0.3f)
                baseAndroidPath.cubicTo(
                    cx - rw * 0.5f, topY - rh * 0.2f,
                    cx - rw * 0.5f, topY + rh * 0.45f,
                    cx, topY + rh * 0.85f
                )
                baseAndroidPath.cubicTo(
                    cx + rw * 0.5f, topY + rh * 0.45f,
                    cx + rw * 0.5f, topY - rh * 0.2f,
                    cx, topY + rh * 0.3f
                )
                baseAndroidPath.close()
            }
            else -> {
                baseAndroidPath.addRect(0f, 0f, w, h, android.graphics.Path.Direction.CW)
            }
        }

        baseAndroidPath.transform(matrix)

        val composePath = baseAndroidPath.asComposePath()

        if (isInverted) {
            val fullPath = androidx.compose.ui.graphics.Path().apply {
                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
            }
            val diffPath = androidx.compose.ui.graphics.Path.combine(
                androidx.compose.ui.graphics.PathOperation.Difference,
                fullPath,
                composePath
            )
            return androidx.compose.ui.graphics.Outline.Generic(diffPath)
        }

        return androidx.compose.ui.graphics.Outline.Generic(composePath)
    }
}

@Composable
internal fun CutoutTransparencyCheckerboard(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val tile = 12.dp.toPx().coerceAtLeast(8f)
        val cDark = Color(0xFF171920)
        val cLight = Color(0xFF232734)
        drawRect(cDark)
        val cols = kotlin.math.ceil(size.width / tile).toInt()
        val rows = kotlin.math.ceil(size.height / tile).toInt()
        for (r in 0 until rows) {
            val top = r * tile
            val h = kotlin.math.min(tile, size.height - top)
            for (c in 0 until cols) {
                if (((r + c) and 1) == 0) {
                    val left = c * tile
                    val w = kotlin.math.min(tile, size.width - left)
                    drawRect(
                        color = cLight,
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(w, h)
                    )
                }
            }
        }
    }
}

@Composable
fun EditorCanvasView(
    state: VideoEditorState,
    mainExoPlayer: ExoPlayer?,
    overlayExoPlayer: ExoPlayer?,
    onSaveHistory: (String) -> Unit,
    onShowAddSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val themeState = LocalAppThemeState.current
    val isDark = state.isDarkTheme
    val trackBorderColor = if (isDark) Color(0xFF222222) else Color(0xFFCBD5E1)
    val trackBorderSelectedColor = themeState.activeGlowColor

    val ratioFloat = when (state.currentRatio) {
        "9:16" -> 9f / 16f
        "16:9" -> 16f / 9f
        "1:1" -> 1f
        "4:3" -> 4f / 3f
        "Custom" -> state.customRatioValue
        else -> 16f / 9f
    }

    val isMainSelected = state.selectedTrackType == "main"
    val isOverlaySelected = state.selectedTrackType == "overlay"

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(state.activeToolSetting) {
                detectTapGestures(onTap = {
                    if (state.activeToolSetting !in listOf("Crop", "Position", "Motion Tracker", "Motion Track", "Chroma", "Chroma Key", "Green Screen", "Cutout")) {
                        state.selectedTrackType = null
                        state.selectedClipId = null
                    }
                })
            }
            .padding(
                horizontal = if (state.currentRatio == "9:16") 32.dp else 16.dp,
                vertical = 8.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(ratioFloat, matchHeightConstraintsFirst = true)
                .clip(RoundedCornerShape(12.dp))
                .border(
                    width = 1.dp,
                    color = trackBorderColor,
                    shape = RoundedCornerShape(12.dp)
                )
                .background(Color.Black)
                .testTag("video_preview_frame")
                .onSizeChanged { intSize ->
                    if (intSize.width > 0 && intSize.height > 0) {
                        state.onCanvasViewportSizeChanged(
                            intSize.width.toFloat(),
                            intSize.height.toFloat()
                        )
                    }
                }
                .pointerInput(state.activeToolSetting) {
                    detectTapGestures(
                        onTap = {
                            if (state.activeToolSetting !in listOf("Motion Tracker", "Motion Track", "Crop", "Chroma", "Chroma Key", "Green Screen", "Cutout")) {
                                state.selectedTrackType = null
                                state.selectedClipId = null
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val canvasRenderTokens = state.getOrderedLayerTokens().reversed()

            if (state.mainClips.isEmpty() && state.overlayClips.isEmpty() && state.textClips.isEmpty() && state.mainMediaName == null && state.overlayMediaName == null && !state.hasTextLayer) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(if (isDark) Color(0xFF0D0D0D) else Color(0xFFE2E8F0))
                        .clickable { onShowAddSheet() },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(themeState.activeGlowColor.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = "Add Video",
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text(
                            "Add a video to start editing",
                            color = if (isDark) Color.White.copy(alpha = 0.85f) else Color(0xFF1E293B),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE
                        val addBtnTextColor = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White
                        Button(
                            onClick = onShowAddSheet,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(34.dp)
                                .enchantedGlow(
                                    glowColor = themeState.activeGlowColor,
                                    cornerRadius = 20.dp,
                                    enabled = themeState.isGlowEnabled
                                )
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = addBtnTextColor, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Media", color = addBtnTextColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val canvasW = maxWidth
                    val canvasH = maxHeight

                    val activeMainClipForRender = if (state.activeToolSetting == "Crop" && state.selectedTrackType != "overlay") {
                        state.resolveActiveCropMainClip() ?: state.getActiveMainClip()
                    } else {
                        state.getActiveMainClip()
                    }
                    val activeOverlaysForRender = (state.getAllActiveOverlayClips() + listOfNotNull(state.getSelectedClip()?.takeIf { it.trackType == "overlay" }))
                        .distinctBy { it.id }
                        .ifEmpty { listOfNotNull(state.getActiveOverlayClip()) }
                        .filter { !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities }
                    val activeOverlayById = activeOverlaysForRender.associateBy { it.id }
                    val primaryOverlayVideoId = activeOverlaysForRender
                        .filter { it.mediaType == "Video" && it.uri != null }
                        .let { list -> list.find { it.id == state.selectedClipId }?.id ?: list.firstOrNull()?.id }
                    val activeTextClipsForRender = if (state.textClips.isNotEmpty()) {
                        val matching = state.textClips.filter {
                            !it.isHidden &&
                                state.currentTimeSecs >= it.startSecs - 0.02f &&
                                state.currentTimeSecs <= it.startSecs + it.durationSecs + 0.02f
                        }
                        val selectedText = state.getSelectedClip()?.takeIf { it.trackType == "text" && !it.isHidden }
                        (matching + listOfNotNull(selectedText)).distinctBy { it.id }
                    } else if (state.hasTextLayer) {
                        listOf(TimelineClip(id = "legacy_text_layer", trackType = "text", name = "Text", textContent = state.textLayerContent, textFontStyle = state.textFontStyle))
                    } else {
                        emptyList()
                    }
                    val activeTextById = activeTextClipsForRender.associateBy { it.id }
                    val activeVisualForGrid = state.getActiveVisualClipForCutoutChroma()
                    val showTransparencyGrid = activeMainClipForRender != null && (
                        activeMainClipForRender.aiCutoutEnabled ||
                            activeMainClipForRender.chromaKeyEnabled ||
                            (activeVisualForGrid?.id == activeMainClipForRender.id && (state.aiCutoutEnabled || state.chromaKeyEnabled))
                        )
                    if (showTransparencyGrid) {
                        CutoutTransparencyCheckerboard(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("cutout_transparency_checkerboard")
                        )
                    }
                    var mainRendered = false

                    canvasRenderTokens.forEach { layerToken ->
                        val resolvedClip = if (layerToken.startsWith("clip:")) state.resolveClipByLayerToken(layerToken) else null
                        val renderTrackKind = when {
                            layerToken == "legacy:main" -> "main"
                            layerToken == "legacy:overlay" -> "overlay"
                            layerToken == "legacy:text" -> "text"
                            resolvedClip != null -> resolvedClip.trackType.lowercase()
                            else -> ""
                        }
                        when (renderTrackKind) {
                            "main" -> {
                                val activeMainClip = if (resolvedClip != null) {
                                    resolvedClip.takeIf { it.id == activeMainClipForRender?.id }
                                } else if (!mainRendered) {
                                    activeMainClipForRender
                                } else {
                                    null
                                }
                                val activeMediaUri = activeMainClip?.uri
                                val activeMediaType = activeMainClip?.mediaType ?: "Video"

                                if (activeMainClip != null && !activeMainClip.isHidden && activeMainClip.mediaIdentity !in state.deletedMediaIdentities) {
                                    mainRendered = true
                                    val isHidden = state.hiddenTracks.contains("main") || activeMainClip.isHidden
                                    if (!isHidden) {
                                        val (drawMainX, drawMainY, drawMainScale, drawMainRotation, drawMainOpacity) = state.computeMainTransforms(activeMainClip.id)

                                        var mainAspectState by remember(activeMediaUri, activeMediaType) {
                                            mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(activeMediaUri, activeMediaType))
                                        }
                                        LaunchedEffect(activeMediaUri, activeMediaType) {
                                            if (activeMediaUri != null && mainAspectState == null) {
                                                mainAspectState = CutoutSegmentationHelper.resolveMediaAspectRatio(context, activeMediaUri, activeMediaType)
                                            }
                                        }
                                        val mainAspect = mainAspectState ?: ratioFloat

                                        val canvasAspect = canvasW.value / canvasH.value.coerceAtLeast(0.01f)
                                        val (mainBoxW, mainBoxH) = if (mainAspect > canvasAspect) {
                                            Pair(canvasW, (canvasW.value / mainAspect).dp)
                                        } else {
                                            Pair((canvasH.value * mainAspect).dp, canvasH)
                                        }

                                        val isSelectedMain = state.selectedTrackType == "main" &&
                                            (state.selectedClipId == activeMainClip.id || (state.selectedClipId == null && state.resolveActiveCropMainClip()?.id == activeMainClip.id))
                                        val useLiveMainCrop = isSelectedMain
                                        val isMainChromaTarget = isSelectedMain ||
                                            (state.selectedTrackType == null && state.getActiveVisualClipForCutoutChroma()?.id == activeMainClip.id)
                                        val mainAiCutout = if (isMainChromaTarget) state.aiCutoutEnabled else activeMainClip.aiCutoutEnabled
                                        val mainAiFeather = if (isMainChromaTarget) state.aiCutoutFeather else activeMainClip.aiCutoutFeather
                                        val mainAiObjectAdjust = if (isMainChromaTarget) state.aiCutoutObjectAdjust else activeMainClip.aiCutoutObjectAdjust
                                        val mainAiTargetMode = if (isMainChromaTarget) state.aiCutoutTargetMode else activeMainClip.aiCutoutTargetMode
                                        val mainAiActionMode = if (isMainChromaTarget) state.aiCutoutActionMode else activeMainClip.aiCutoutActionMode
                                        val mainAiEngine = if (isMainChromaTarget) state.aiCutoutEngine else activeMainClip.aiCutoutEngine
                                        val mainAiAnchorX = if (isMainChromaTarget) state.aiCutoutAnchorX else activeMainClip.aiCutoutAnchorX
                                        val mainAiAnchorY = if (isMainChromaTarget) state.aiCutoutAnchorY else activeMainClip.aiCutoutAnchorY
                                        val mainAiCustomPoints = if (isMainChromaTarget) state.aiCutoutCustomPoints else activeMainClip.aiCutoutCustomPoints
                                        val mainChromaEnabled = if (isMainChromaTarget) state.chromaKeyEnabled else activeMainClip.chromaKeyEnabled
                                        val mainChromaColorArgb = if (isMainChromaTarget) state.chromaCustomColor.toArgb() else activeMainClip.chromaCustomColor.toArgb()
                                        val mainChromaThreshold = if (isMainChromaTarget) state.chromaKeyThreshold else activeMainClip.chromaKeyThreshold
                                        val mainChromaFeather = if (isMainChromaTarget) state.chromaKeyFeather else activeMainClip.chromaKeyFeather
                                        val mainChromaSpill = if (isMainChromaTarget) state.chromaKeySpill else activeMainClip.chromaKeySpill
                                        val mainNeedsCpuEffect = mainAiCutout || mainChromaEnabled
                                        val effectiveMainAdjust = state.resolveEffectiveAdjustmentsForClip(activeMainClip)
                                        val mainAdjustSig = effectiveMainAdjust.signatureKey()
                                        val mainNeedsAdvancedAdjust = !effectiveMainAdjust.isNeutral() && effectiveMainAdjust.needsAdvancedPixelPass()
                                        val mainFastColorFilter = if (!mainNeedsAdvancedAdjust) effectiveMainAdjust.toComposeColorFilterOrNull() else null

                                        val mainCutoutSig = if (mainAiCutout) {
                                            state.getCutoutSignatureForClip(activeMainClip, isMainChromaTarget)
                                        } else ""
                                        val mainHasCutoutBaked = mainAiCutout && activeMediaUri != null && (
                                            state.completedCutoutSignatures[activeMainClip.id] == mainCutoutSig ||
                                                com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeMainClip.id, mainCutoutSig)
                                            )

                                        var mainProcessedBitmap by remember(activeMainClip.mediaIdentity, activeMediaUri) {
                                            mutableStateOf<Bitmap?>(null)
                                        }
                                        LaunchedEffect(
                                            activeMainClip.id,
                                            activeMediaUri,
                                            activeMediaType,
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
                                            state.isChromaAimDragging,
                                            state.isCutoutAimDragging,
                                            state.chromaBakeVersion,
                                            state.completedChromaSignatures[activeMainClip.id],
                                            state.cutoutBakeVersion,
                                            state.completedCutoutSignatures[activeMainClip.id],
                                            state.isCutoutBaking,
                                            state.activeCutoutBakeClipId
                                        ) {
                                            if ((state.isChromaAimDragging && isSelectedMain && !mainAiCutout) ||
                                                (state.isCutoutAimDragging && isSelectedMain)
                                            ) {
                                                return@LaunchedEffect
                                            }
                                            if (mainNeedsCpuEffect && activeMediaUri != null) {
                                                snapshotFlow { state.currentTimeSecs }
                                                    .distinctUntilChanged()
                                                    .conflate()
                                                    .collect { curSecs ->
                                                        val localTime = (activeMainClip.sourceOffsetSecs +
                                                            (curSecs - activeMainClip.startSecs).coerceAtLeast(0f) *
                                                            activeMainClip.speedMultiplier).coerceAtLeast(0f)

                                                        val isBakingThisClip = state.isCutoutBaking && state.activeCutoutBakeClipId == activeMainClip.id
                                                        val bakedCutout = if (mainAiCutout) {
                                                            val cutoutSig = if (isBakingThisClip && !state.activeCutoutBakeSignature.isNullOrEmpty()) {
                                                                state.activeCutoutBakeSignature!!
                                                            } else {
                                                                state.getCutoutSignatureForClip(activeMainClip, isMainChromaTarget)
                                                            }
                                                            val hasCutoutBaked = state.completedCutoutSignatures[activeMainClip.id] == cutoutSig ||
                                                                com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeMainClip.id, cutoutSig)
                                                            if (activeMediaType.equals("Video", ignoreCase = true)) {
                                                                val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(activeMediaUri)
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
                                                        } else if (mainChromaEnabled && !mainAiCutout && activeMediaType.equals("Video", ignoreCase = true)) {
                                                            val sig = state.getChromaSignatureForClip(activeMainClip, isMainChromaTarget)
                                                            val hasBaked = state.completedChromaSignatures[activeMainClip.id] == sig ||
                                                                ChromaKeyFrameBaker.hasBakedManifest(context, activeMainClip.id, sig)
                                                            if (hasBaked) {
                                                                val fps = ChromaKeyFrameBaker.getCachedNativeFps(activeMediaUri)
                                                                ChromaKeyFrameBaker.loadBakedFrame(
                                                                    context = context,
                                                                    clipId = activeMainClip.id,
                                                                    signature = sig,
                                                                    localSourceTimeSecs = localTime,
                                                                    sourceOffsetSecs = activeMainClip.sourceOffsetSecs,
                                                                    fps = fps
                                                                )
                                                            } else null
                                                        } else null

                                                        if (baked != null) {
                                                            mainProcessedBitmap = baked
                                                        } else if (activeMediaType.equals("Video", ignoreCase = true) && (state.isChromaBaking || state.isCutoutBaking)) {
                                                            // Keep live Video/TextureView visible while baking instead of showing a blank canvas
                                                            mainProcessedBitmap = null
                                                        } else {
                                                            mainProcessedBitmap = try {
                                                                CutoutSegmentationHelper.getProcessedBitmapCached(
                                                                    context = context,
                                                                    uri = activeMediaUri,
                                                                    mediaType = activeMediaType,
                                                                    timestampSecs = localTime,
                                                                    enableCutout = mainAiCutout,
                                                                    cutoutFeather = mainAiFeather,
                                                                    maxPreviewDim = if (activeMediaType.equals("Video", ignoreCase = true)) {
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
                                                            } catch (t: Throwable) {
                                                                android.util.Log.w("CutoutExecution", "Main preview bitmap failed: ${t.message}")
                                                                null
                                                            }
                                                        }
                                                    }
                                            } else {
                                                mainProcessedBitmap = null
                                            }
                                        }

                                        val isMainCropToolActive = state.activeToolSetting == "Crop" && state.selectedTrackType != "overlay"
                                        val mCL = if (useLiveMainCrop) state.cropLeft else activeMainClip.cropLeft
                                        val mCT = if (useLiveMainCrop) state.cropTop else activeMainClip.cropTop
                                        val mCR = if (useLiveMainCrop) state.cropRight else activeMainClip.cropRight
                                        val mCB = if (useLiveMainCrop) state.cropBottom else activeMainClip.cropBottom
                                        val mCircle = if (useLiveMainCrop) state.isCircleCrop else activeMainClip.isCircleCrop
                                        val mCcX = if (useLiveMainCrop) state.circleCenterX else activeMainClip.circleCenterX
                                        val mCcY = if (useLiveMainCrop) state.circleCenterY else activeMainClip.circleCenterY
                                        val mCSize = if (useLiveMainCrop) state.circleSizePct else activeMainClip.circleSizePct
                                        val hasMainCrop = mCL > 0.05f || mCT > 0.05f || mCR < 99.95f || mCB < 99.95f || mCircle
                                        val mMaskShape = if (isSelectedMain) state.maskShape else activeMainClip.maskShape
                                        val mMaskSize = if (isSelectedMain) state.maskSize else activeMainClip.maskSize
                                        val mMaskRotation = if (isSelectedMain) state.maskRotation else activeMainClip.maskRotation
                                        val mMaskInverted = if (isSelectedMain) state.isMaskInverted else activeMainClip.isMaskInverted
                                        val hasMainMask = mMaskShape != "None"
                                        val mFlipH = if (isSelectedMain) state.isMainFlippedH else activeMainClip.isFlippedH
                                        val mFlipV = if (isSelectedMain) state.isMainFlippedV else activeMainClip.isFlippedV
                                        val mBlurAmount = if (isSelectedMain) state.blurEffectAmount else activeMainClip.blurEffectAmount
                                        val boxWpx = with(LocalDensity.current) { mainBoxW.toPx() }
                                        val boxHpx = with(LocalDensity.current) { mainBoxH.toPx() }

                                        Box(
                                            modifier = Modifier
                                                .size(mainBoxW, mainBoxH)
                                                .align(Alignment.Center)
                                                .offset {
                                                    IntOffset(drawMainX.roundToInt(), drawMainY.roundToInt())
                                                }
                                                .graphicsLayer {
                                                    scaleX = drawMainScale
                                                    scaleY = drawMainScale
                                                    rotationZ = drawMainRotation
                                                    alpha = drawMainOpacity
                                                    transformOrigin = TransformOrigin.Center
                                                    if (hasMainCrop || hasMainMask) {
                                                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                                    }
                                                    if (state.motionBlurEnabled && state.motionBlurAmount > 0f && (state.isPlaying || state.speedMultiplier != 1f) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                                        val rad = Math.toRadians(state.motionBlurAngle.toDouble())
                                                        val blurDist = (state.motionBlurAmount / 100f) * 30f
                                                        val rx = (Math.abs(Math.cos(rad)) * blurDist).toFloat().coerceAtLeast(1f)
                                                        val ry = (Math.abs(Math.sin(rad)) * blurDist).toFloat().coerceAtLeast(1f)
                                                        renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                                            rx, ry, android.graphics.Shader.TileMode.CLAMP
                                                        ).asComposeRenderEffect()
                                                    } else if (mBlurAmount > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                                        val bRad = (mBlurAmount / 100f) * 35f
                                                        renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                                            bRad.coerceAtLeast(1f), bRad.coerceAtLeast(1f), android.graphics.Shader.TileMode.CLAMP
                                                        ).asComposeRenderEffect()
                                                    }
                                                }
                                                .pointerInput(activeMainClip.id, state.activeToolSetting) {
                                                    detectTapGestures(onTap = {
                                                        if (state.activeToolSetting !in listOf("Crop", "Cutout")) {
                                                            state.selectClip("main", activeMainClip.id)
                                                        }
                                                    })
                                                }
                                                .pointerInput(activeMainClip.id, activeMainClip.lockState, state.lockedTracks, state.activeToolSetting) {
                                                    detectTransformGesturesWithHistory(
                                                        onGestureStart = {
                                                            if (state.activeToolSetting in listOf("Motion Tracker", "Motion Track", "Crop", "Cutout")) {
                                                                return@detectTransformGesturesWithHistory
                                                            }
                                                            state.selectedTrackType = "main"
                                                            state.selectedClipId = activeMainClip.id
                                                            val t = state.computeMainTransforms(activeMainClip.id)
                                                            state.positionX = t.x
                                                            state.positionY = t.y
                                                            state.mainMediaScale = t.scale
                                                            state.positionZRotation = t.rotation
                                                            state.mainMediaOpacity = t.opacity
                                                            onSaveHistory("Transform Main Video / Photo")
                                                        },
                                                        onGesture = { _, pan, zoom, rotation ->
                                                            if (state.activeToolSetting in listOf("Motion Tracker", "Motion Track", "Crop", "Cutout")) {
                                                                return@detectTransformGesturesWithHistory
                                                            }
                                                            if (activeMainClip.lockState != ClipLockState.CANVAS_LOCKED && !state.lockedTracks.contains("main")) {
                                                                state.selectedTrackType = "main"
                                                                state.selectedClipId = activeMainClip.id
                                                                val curScale = state.mainMediaScale.coerceIn(0.25f, 4.0f)
                                                                val rad = Math.toRadians(state.positionZRotation.toDouble())
                                                                val cosR = kotlin.math.cos(rad).toFloat()
                                                                val sinR = kotlin.math.sin(rad).toFloat()
                                                                val canvasDx = (pan.x * cosR - pan.y * sinR) * curScale
                                                                val canvasDy = (pan.x * sinR + pan.y * cosR) * curScale
                                                                val maxPanX = (state.canvasViewportWidth * 1.5f).coerceAtLeast(300f)
                                                                val maxPanY = (state.canvasViewportHeight * 1.5f).coerceAtLeast(300f)
                                                                state.positionX = (state.positionX + canvasDx).coerceIn(-maxPanX, maxPanX)
                                                                state.positionY = (state.positionY + canvasDy).coerceIn(-maxPanY, maxPanY)
                                                                state.mainMediaScale = (curScale * zoom).coerceIn(0.25f, 4.0f)
                                                                val rawRot = snapToStandardAngle(state.positionZRotation + rotation)
                                                                state.positionZRotation = rawRot
                                                                activeMainClip.posX = state.positionX
                                                                activeMainClip.posY = state.positionY
                                                                activeMainClip.scale = state.mainMediaScale
                                                                activeMainClip.rotation = rawRot
                                                                val changedProp = if (zoom != 1f || rotation != 0f) "transform" else "position"
                                                                state.syncKeyframeIfPresent("main", activeMainClip.id, changedProp)
                                                            }
                                                        }
                                                    )
                                                }
                                        ) {
                                            // Media Layer Content: Crop applied in layer-local unflipped space; Flip applied inner
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .then(
                                                        if (!isMainCropToolActive && hasMainCrop) {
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
                                                    .border(
                                                        width = if (isMainSelected && !isMainCropToolActive && !hasMainCrop) with(LocalDensity.current) { 2.5f.toDp() } else 0.dp,
                                                        color = if (isMainSelected && !isMainCropToolActive && !hasMainCrop) trackBorderSelectedColor else Color.Transparent,
                                                        shape = RoundedCornerShape(4.dp)
                                                    )
                                                    .background(if (mainNeedsCpuEffect || hasMainCrop || activeMediaType == "Photo") Color.Transparent else Color.Black)
                                                    .drawWithContent {
                                                        drawContent()

                                                        if (state.motionBlurEnabled && state.motionBlurAmount > 0f && (state.isPlaying || state.speedMultiplier != 1f)) {
                                                            val rad = Math.toRadians(state.motionBlurAngle.toDouble())
                                                            val maxDist = (state.motionBlurAmount / 100f) * 24.dp.toPx()
                                                            val dx = (Math.cos(rad) * maxDist).toFloat()
                                                            val dy = (Math.sin(rad) * maxDist).toFloat()

                                                            val streakColor = Color.White.copy(alpha = (0.15f * (state.motionBlurAmount / 100f)).coerceIn(0.04f, 0.20f))
                                                            val numStreaks = (state.motionBlurAmount / 12f).toInt().coerceIn(4, 12)
                                                            for (s in 0 until numStreaks) {
                                                                val startRatioX = ((s * 37) % 100) / 100f
                                                                val startRatioY = ((s * 53) % 100) / 100f
                                                                val startX = startRatioX * size.width
                                                                val startY = startRatioY * size.height
                                                                val endX = startX + dx * 1.4f
                                                                val endY = startY + dy * 1.4f
                                                                drawLine(
                                                                    color = streakColor,
                                                                    start = Offset(startX, startY),
                                                                    end = Offset(endX, endY),
                                                                    strokeWidth = 2.dp.toPx(),
                                                                    cap = StrokeCap.Round
                                                                )
                                                            }
                                                        }

                                                        // Live Filters Color Grading (Scoped to selected layer or project filter)
                                                        val activeClip = activeMainClip
                                                        val effectiveFilterName = if (isSelectedMain) state.selectedFilterName else activeClip.appliedFilter
                                                        val effectiveFilterIntensity = if (isSelectedMain) state.filterIntensity else activeClip.filterIntensity
                                                        val fIntensity = (effectiveFilterIntensity / 100f).coerceIn(0f, 1f)
                                                        if (!effectiveFilterName.equals("None", ignoreCase = true) && fIntensity > 0f) {
                                                            val fName = effectiveFilterName.lowercase()
                                                            if (fName.contains("vapor")) {
                                                                drawRect(Color(0xFFE024F4).copy(alpha = 0.20f * fIntensity), blendMode = BlendMode.Overlay)
                                                                drawRect(Color(0xFF00FFFF).copy(alpha = 0.15f * fIntensity), blendMode = BlendMode.Color)
                                                            } else if (fName.contains("tokyo")) {
                                                                drawRect(Color(0xFF1E0041).copy(alpha = 0.22f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFF0D68F3).copy(alpha = 0.18f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("vintage")) {
                                                                drawRect(Color(0xFF78350F).copy(alpha = 0.25f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFFFDE68A).copy(alpha = 0.16f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("blue") || fName.contains("ice")) {
                                                                drawRect(Color(0xFF0284C7).copy(alpha = 0.25f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFF38BDF8).copy(alpha = 0.18f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("emerald") || fName.contains("teal")) {
                                                                drawRect(Color(0xFF0D9488).copy(alpha = 0.25f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFFF97316).copy(alpha = 0.12f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("sunset")) {
                                                                drawRect(Color(0xFFEA580C).copy(alpha = 0.25f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFFFBBF24).copy(alpha = 0.20f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("mono") || fName.contains("b&w")) {
                                                                drawRect(Color.Black.copy(alpha = 0.85f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color.White.copy(alpha = 0.10f * fIntensity), blendMode = BlendMode.Overlay)
                                                            } else if (fName.contains("noir")) {
                                                                drawRect(Color.Black.copy(alpha = 0.90f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color.Black.copy(alpha = 0.35f * fIntensity), blendMode = BlendMode.Multiply)
                                                            } else if (fName.contains("gold")) {
                                                                drawRect(Color(0xFFD97706).copy(alpha = 0.22f * fIntensity), blendMode = BlendMode.Color)
                                                                drawRect(Color(0xFFFEF3C7).copy(alpha = 0.15f * fIntensity), blendMode = BlendMode.Overlay)
                                                            }
                                                        }

                                                        // Atmospheric Effects: Cold Blue Glow & RGB Aberration
                                                        val effectiveEffectName = if (isSelectedMain) state.selectedEffectName else activeClip.effectName
                                                        if (effectiveEffectName.equals("Cold Blue", ignoreCase = true)) {
                                                            drawRect(Color(0xFF06B6D4).copy(alpha = 0.20f), blendMode = BlendMode.Screen)
                                                        } else if (effectiveEffectName.equals("RGB Glitch", ignoreCase = true)) {
                                                            drawRect(Color.Red.copy(alpha = 0.12f), blendMode = BlendMode.Screen)
                                                            drawRect(Color.Cyan.copy(alpha = 0.12f), blendMode = BlendMode.Screen)
                                                        } else if (effectiveEffectName.equals("Edge Flash", ignoreCase = true)) {
                                                            drawRect(
                                                                Brush.horizontalGradient(
                                                                    listOf(Color.White.copy(alpha = 0.3f), Color.Transparent, Color.White.copy(alpha = 0.3f))
                                                                ),
                                                                blendMode = BlendMode.Screen
                                                            )
                                                        }
                                                    }
                                            ) {
                                                // Flip H/V applied to innermost media content inside clip
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .graphicsLayer {
                                                            scaleX = if (mFlipH) -1f else 1f
                                                            scaleY = if (mFlipV) -1f else 1f
                                                        }
                                                ) {
                                                    val activeName = activeMainClip.name

                                                    val activeMainCpuBmp = mainProcessedBitmap?.takeIf { !it.isRecycled }
                                                    var mainGradedCpuBmp by remember(activeMainClip.id, activeMediaUri) {
                                                        mutableStateOf<Bitmap?>(null)
                                                    }
                                                    if (mainNeedsCpuEffect && activeMainCpuBmp != null) {
                                                        LaunchedEffect(activeMainCpuBmp, mainAdjustSig, mainNeedsAdvancedAdjust) {
                                                            mainGradedCpuBmp = if (mainNeedsAdvancedAdjust) {
                                                                withContext(Dispatchers.Default) {
                                                                    com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                        source = activeMainCpuBmp,
                                                                        params = effectiveMainAdjust,
                                                                        frameSeed = (state.currentTimeSecs * 30f).toInt()
                                                                    )
                                                                }
                                                            } else null
                                                        }
                                                        val displayBmp = (if (mainNeedsAdvancedAdjust) mainGradedCpuBmp else null) ?: activeMainCpuBmp
                                                        Image(
                                                            bitmap = displayBmp.asImageBitmap(),
                                                            contentDescription = "Main Cutout / Chroma",
                                                            modifier = Modifier.fillMaxSize(),
                                                            contentScale = ContentScale.Fit,
                                                            colorFilter = if (mainGradedCpuBmp == null) effectiveMainAdjust.toComposeColorFilterOrNull() else null
                                                        )
                                                    } else if (activeMediaUri != null && activeMediaType == "Video" && mainExoPlayer != null) {
                                                        key(activeMainClip.mediaIdentity, activeMediaUri) {
                                                            Box(modifier = Modifier.fillMaxSize()) {
                                                                var mainFallbackBmp by remember(activeMediaUri) {
                                                                    mutableStateOf<Bitmap?>(null)
                                                                }
                                                                var mainAdvancedVideoBmp by remember(activeMediaUri, activeMainClip.id) {
                                                                    mutableStateOf<Bitmap?>(null)
                                                                }
                                                                LaunchedEffect(activeMediaUri, activeMainClip.id, mainNeedsAdvancedAdjust, mainAdjustSig) {
                                                                    if (!mainNeedsAdvancedAdjust) {
                                                                        mainAdvancedVideoBmp = null
                                                                    }
                                                                    snapshotFlow {
                                                                        if (state.isPlaying && (mainNeedsAdvancedAdjust || mainFallbackBmp != null)) {
                                                                            null
                                                                        } else {
                                                                            val stepUs = com.example.astra.PreviewRuntime.stepUs(state.isPlaying)
                                                                            val localUs = (((state.currentTimeSecs - activeMainClip.startSecs).coerceAtLeast(0f) * activeMainClip.speedMultiplier.coerceIn(0.1f, 8f) + activeMainClip.sourceOffsetSecs) * 1_000_000L).toLong()
                                                                            (localUs / stepUs) * stepUs
                                                                        }
                                                                    }.distinctUntilChanged().conflate().collect { qUs ->
                                                                        if (qUs != null) {
                                                                            val decoded = VideoThumbnailHelper.getFrameThumbnail(context, activeMediaUri, qUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                            if (decoded != null) {
                                                                                mainFallbackBmp = decoded
                                                                                if (mainNeedsAdvancedAdjust) {
                                                                                    mainAdvancedVideoBmp = withContext(Dispatchers.Default) {
                                                                                        com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                            source = decoded,
                                                                                            params = effectiveMainAdjust,
                                                                                            frameSeed = (qUs / 1000L + 1L).toInt()
                                                                                        )
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                mainFallbackBmp?.let { bmp ->
                                                                    Image(
                                                                        bitmap = bmp.asImageBitmap(),
                                                                        contentDescription = "Main Video Preview Frame",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit,
                                                                        colorFilter = mainFastColorFilter
                                                                    )
                                                                }
                                                                val attachedMainTvRef = remember(mainExoPlayer, activeMainClip.mediaIdentity) {
                                                                    arrayOfNulls<android.view.TextureView>(1)
                                                                }
                                                                DisposableEffect(mainExoPlayer, activeMainClip.mediaIdentity) {
                                                                    onDispose {
                                                                        attachedMainTvRef[0]?.let { tv ->
                                                                            try { mainExoPlayer.clearVideoTextureView(tv) } catch (_: Throwable) {}
                                                                        }
                                                                        attachedMainTvRef[0] = null
                                                                    }
                                                                }
                                                                LaunchedEffect(state.isFullScreenPreviewActive) {
                                                                    if (state.isFullScreenPreviewActive) {
                                                                        attachedMainTvRef[0] = null
                                                                    }
                                                                }
                                                                AndroidView(
                                                                    factory = { ctx ->
                                                                        android.view.TextureView(ctx).apply {
                                                                            layoutParams = ViewGroup.LayoutParams(
                                                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                ViewGroup.LayoutParams.MATCH_PARENT
                                                                            )
                                                                            isOpaque = false
                                                                            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                                                                                override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                                                                    if (state.isFullScreenPreviewActive) return
                                                                                    attachedMainTvRef[0] = this@apply
                                                                                    try {
                                                                                        mainExoPlayer.setVideoTextureView(this@apply)
                                                                                        if (!mainExoPlayer.isPlaying) {
                                                                                            mainExoPlayer.seekTo(mainExoPlayer.currentPosition)
                                                                                        }
                                                                                    } catch (_: Throwable) {}
                                                                                }
                                                                                override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                                                                                override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                                                                                    if (attachedMainTvRef[0] === this@apply) {
                                                                                        attachedMainTvRef[0] = null
                                                                                    }
                                                                                    return true
                                                                                }
                                                                                override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
                                                                            }
                                                                            applyTextureViewCropOutline(
                                                                                textureView = this,
                                                                                hasCrop = hasMainCrop,
                                                                                isCropToolActive = isMainCropToolActive,
                                                                                cropLeft = mCL,
                                                                                cropTop = mCT,
                                                                                cropRight = mCR,
                                                                                cropBottom = mCB,
                                                                                isCircle = mCircle,
                                                                                circleCenterX = mCcX,
                                                                                circleCenterY = mCcY,
                                                                                circleSizePct = mCSize,
                                                                                flipH = mFlipH,
                                                                                flipV = mFlipV
                                                                            )
                                                                            applyTextureViewColorAdjust(this, effectiveMainAdjust)
                                                                        }
                                                                    },
                                                                    update = { tv ->
                                                                        if (!state.isFullScreenPreviewActive && tv.isAvailable && attachedMainTvRef[0] !== tv) {
                                                                            attachedMainTvRef[0] = tv
                                                                            try {
                                                                                mainExoPlayer.setVideoTextureView(tv)
                                                                            } catch (_: Throwable) {}
                                                                        }
                                                                        applyTextureViewCropOutline(
                                                                            textureView = tv,
                                                                            hasCrop = hasMainCrop,
                                                                            isCropToolActive = isMainCropToolActive,
                                                                            cropLeft = mCL,
                                                                            cropTop = mCT,
                                                                            cropRight = mCR,
                                                                            cropBottom = mCB,
                                                                            isCircle = mCircle,
                                                                            circleCenterX = mCcX,
                                                                            circleCenterY = mCcY,
                                                                            circleSizePct = mCSize,
                                                                            flipH = mFlipH,
                                                                            flipV = mFlipV
                                                                        )
                                                                        applyTextureViewColorAdjust(tv, effectiveMainAdjust)
                                                                    },
                                                                    modifier = Modifier.fillMaxSize()
                                                                )
                                                                val advVidBmp = mainAdvancedVideoBmp?.takeIf { !it.isRecycled }
                                                                if (mainNeedsAdvancedAdjust && !state.isPlaying && advVidBmp != null) {
                                                                    Image(
                                                                        bitmap = advVidBmp.asImageBitmap(),
                                                                        contentDescription = "Graded Main Video Frame",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit
                                                                    )
                                                                }
                                                                val liveTrackBmp = state.liveTrackingPreviewBitmap
                                                                if (state.isTrackingProcessing &&
                                                                    liveTrackBmp != null &&
                                                                    state.resolveEffectiveTrackTarget() == "main" &&
                                                                    state.activeDecoderMediaIdentity == activeMainClip.mediaIdentity
                                                                ) {
                                                                    Image(
                                                                        bitmap = liveTrackBmp,
                                                                        contentDescription = "Live Motion Track Frame",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    } else if (activeMediaUri != null && activeMediaType == "Photo") {
                                                        var mainGradedPhotoBmp by remember(activeMediaUri) {
                                                            mutableStateOf<Bitmap?>(null)
                                                        }
                                                        LaunchedEffect(activeMediaUri, mainNeedsAdvancedAdjust, mainAdjustSig) {
                                                            if (!mainNeedsAdvancedAdjust) {
                                                                mainGradedPhotoBmp = null
                                                                return@LaunchedEffect
                                                            }
                                                            val rawPhoto = withContext(Dispatchers.IO) {
                                                                CutoutSegmentationHelper.getRawPreviewBitmapCached(
                                                                    context = context,
                                                                    uri = activeMediaUri,
                                                                    mediaType = "Photo",
                                                                    timestampSecs = 0f,
                                                                    maxPreviewDim = com.example.astra.PreviewRuntime.photoSide(false)
                                                                )
                                                            }
                                                            if (rawPhoto != null) {
                                                                mainGradedPhotoBmp = withContext(Dispatchers.Default) {
                                                                    com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                        source = rawPhoto,
                                                                        params = effectiveMainAdjust,
                                                                        frameSeed = 1
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        val advPhoto = mainGradedPhotoBmp?.takeIf { !it.isRecycled }
                                                        if (mainNeedsAdvancedAdjust && advPhoto != null) {
                                                            Image(
                                                                bitmap = advPhoto.asImageBitmap(),
                                                                contentDescription = "Graded Main Photo Track",
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentScale = ContentScale.Fit
                                                            )
                                                        } else {
                                                            AsyncImage(
                                                                model = ImageRequest.Builder(LocalContext.current)
                                                                    .data(activeMediaUri)
                                                                    .size(coil.size.Size.ORIGINAL)
                                                                    .crossfade(false)
                                                                    .allowHardware(false)
                                                                    .build(),
                                                                contentDescription = "Main Photo Track",
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentScale = ContentScale.Fit,
                                                                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                                                                colorFilter = effectiveMainAdjust.toComposeColorFilterOrNull()
                                                            )
                                                        }
                                                    } else {
                                                        Column(
                                                            modifier = Modifier
                                                                .align(Alignment.Center)
                                                                .padding(12.dp),
                                                            horizontalAlignment = Alignment.CenterHorizontally
                                                        ) {
                                                            Text(
                                                                text = if (activeMediaType == "Video") "VIDEO LAYER" else "PHOTO LAYER",
                                                                color = Color.White.copy(alpha = 0.8f),
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.ExtraBold
                                                            )
                                                            Text(
                                                                text = activeName,
                                                                color = Color.White,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                textAlign = TextAlign.Center
                                                            )
                                                            if (state.isPlaying) {
                                                                Text(
                                                                    text = "PLAYING ${state.speedMultiplier}x",
                                                                    color = Color.White,
                                                                    fontSize = 8.sp,
                                                                    fontWeight = FontWeight.ExtraBold
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                if (isMainSelected && state.activeToolSetting == "Cutout" && !hasMainCrop) {
                                                    SelectionCornerHandles(modifier = Modifier.fillMaxSize())
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            "overlay" -> {
                                val targetOverlays = if (resolvedClip != null) {
                                    listOfNotNull(activeOverlayById[resolvedClip.id])
                                } else {
                                    activeOverlaysForRender
                                }

                                if ((state.overlayMediaName != null || state.overlayClips.isNotEmpty()) && targetOverlays.isNotEmpty()) {
                                    val isOverlayHidden = state.hiddenTracks.contains("overlay")
                                    if (!isOverlayHidden) {
                                        targetOverlays.forEach { activeOverlayClip ->
                                            key(activeOverlayClip.id) {
                                                val activeOverlayUri = activeOverlayClip.uri
                                                val activeOverlayMediaType = activeOverlayClip.mediaType
                                                val isThisOverlaySelected = state.selectedTrackType == "overlay" &&
                                                    (state.selectedClipId == activeOverlayClip.id || (state.selectedClipId == null && state.resolveActiveCropOverlayClip()?.id == activeOverlayClip.id))
                                                val (drawOverlayX, drawOverlayY, drawOverlayScale, drawOverlayRotation, drawOverlayOpacity) = state.computeOverlayTransforms(activeOverlayClip.id)

                                                var ovAspectState by remember(activeOverlayUri, activeOverlayMediaType) {
                                                    mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(activeOverlayUri, activeOverlayMediaType))
                                                }
                                                LaunchedEffect(activeOverlayUri, activeOverlayMediaType) {
                                                    if (activeOverlayUri != null && ovAspectState == null) {
                                                        ovAspectState = CutoutSegmentationHelper.resolveMediaAspectRatio(context, activeOverlayUri, activeOverlayMediaType)
                                                    }
                                                }
                                                val overlayAspect = ovAspectState ?: (9f / 16f)

                                                val (ovWVal, ovHVal) = state.computeOverlayDisplayBounds(canvasW.value, canvasH.value, overlayAspect)
                                                val baseOverlayW = ovWVal.dp
                                                val baseOverlayH = ovHVal.dp
                                                val ovBoxWpx = with(LocalDensity.current) { baseOverlayW.toPx() }
                                                val ovBoxHpx = with(LocalDensity.current) { baseOverlayH.toPx() }
                                                val isOverlayCropToolActive = state.activeToolSetting == "Crop" && isThisOverlaySelected
                                                val oCL = if (isThisOverlaySelected) state.overlayCropLeft else activeOverlayClip.cropLeft
                                                val oCT = if (isThisOverlaySelected) state.overlayCropTop else activeOverlayClip.cropTop
                                                val oCR = if (isThisOverlaySelected) state.overlayCropRight else activeOverlayClip.cropRight
                                                val oCB = if (isThisOverlaySelected) state.overlayCropBottom else activeOverlayClip.cropBottom
                                                val oCircle = if (isThisOverlaySelected) state.isOverlayCircleCrop else activeOverlayClip.isCircleCrop
                                                val oCcX = if (isThisOverlaySelected) state.overlayCircleCenterX else activeOverlayClip.circleCenterX
                                                val oCcY = if (isThisOverlaySelected) state.overlayCircleCenterY else activeOverlayClip.circleCenterY
                                                val oCSize = if (isThisOverlaySelected) state.overlayCircleSizePct else activeOverlayClip.circleSizePct
                                                val hasOverlayCrop = oCL > 0.05f || oCT > 0.05f || oCR < 99.95f || oCB < 99.95f || oCircle
                                                val oMaskShape = if (isThisOverlaySelected) state.maskShape else activeOverlayClip.maskShape
                                                val oMaskSize = if (isThisOverlaySelected) state.maskSize else activeOverlayClip.maskSize
                                                val oMaskRotation = if (isThisOverlaySelected) state.maskRotation else activeOverlayClip.maskRotation
                                                val oMaskInverted = if (isThisOverlaySelected) state.isMaskInverted else activeOverlayClip.isMaskInverted
                                                val hasOverlayMask = oMaskShape != "None"
                                                val oBlendMode = if (isThisOverlaySelected) state.overlayBlendMode else activeOverlayClip.blendMode
                                                val oFlipH = if (isThisOverlaySelected) state.isOverlayFlippedH else activeOverlayClip.isFlippedH
                                                val oFlipV = if (isThisOverlaySelected) state.isOverlayFlippedV else activeOverlayClip.isFlippedV

                                                val ovAiCutout = if (isThisOverlaySelected) state.aiCutoutEnabled else activeOverlayClip.aiCutoutEnabled
                                                val ovAiFeather = if (isThisOverlaySelected) state.aiCutoutFeather else activeOverlayClip.aiCutoutFeather
                                                val ovAiObjectAdjust = if (isThisOverlaySelected) state.aiCutoutObjectAdjust else activeOverlayClip.aiCutoutObjectAdjust
                                                val ovAiTargetMode = if (isThisOverlaySelected) state.aiCutoutTargetMode else activeOverlayClip.aiCutoutTargetMode
                                                val ovAiActionMode = if (isThisOverlaySelected) state.aiCutoutActionMode else activeOverlayClip.aiCutoutActionMode
                                                val ovAiEngine = if (isThisOverlaySelected) state.aiCutoutEngine else activeOverlayClip.aiCutoutEngine
                                                val ovAiAnchorX = if (isThisOverlaySelected) state.aiCutoutAnchorX else activeOverlayClip.aiCutoutAnchorX
                                                val ovAiAnchorY = if (isThisOverlaySelected) state.aiCutoutAnchorY else activeOverlayClip.aiCutoutAnchorY
                                                val ovAiCustomPoints = if (isThisOverlaySelected) state.aiCutoutCustomPoints else activeOverlayClip.aiCutoutCustomPoints
                                                val ovChromaEnabled = if (isThisOverlaySelected) state.chromaKeyEnabled else activeOverlayClip.chromaKeyEnabled
                                                val ovChromaColorArgb = if (isThisOverlaySelected) state.chromaCustomColor.toArgb() else activeOverlayClip.chromaCustomColor.toArgb()
                                                val ovChromaThreshold = if (isThisOverlaySelected) state.chromaKeyThreshold else activeOverlayClip.chromaKeyThreshold
                                                val ovChromaFeather = if (isThisOverlaySelected) state.chromaKeyFeather else activeOverlayClip.chromaKeyFeather
                                                val ovChromaSpill = if (isThisOverlaySelected) state.chromaKeySpill else activeOverlayClip.chromaKeySpill
                                                val ovNeedsCpuEffect = ovAiCutout || ovChromaEnabled
                                                val effectiveOvAdjust = state.resolveEffectiveAdjustmentsForClip(activeOverlayClip)
                                                val ovAdjustSig = effectiveOvAdjust.signatureKey()
                                                val ovNeedsAdvancedAdjust = !effectiveOvAdjust.isNeutral() && effectiveOvAdjust.needsAdvancedPixelPass()
                                                val ovFastColorFilter = if (!ovNeedsAdvancedAdjust) effectiveOvAdjust.toComposeColorFilterOrNull() else null

                                                val ovCutoutSig = if (ovAiCutout) {
                                                    state.getCutoutSignatureForClip(activeOverlayClip, isThisOverlaySelected)
                                                } else ""
                                                val ovHasCutoutBaked = ovAiCutout && activeOverlayUri != null && (
                                                    state.completedCutoutSignatures[activeOverlayClip.id] == ovCutoutSig ||
                                                        com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeOverlayClip.id, ovCutoutSig)
                                                    )

                                                var overlayProcessedBitmap by remember(activeOverlayClip.mediaIdentity, activeOverlayUri) {
                                                    mutableStateOf<Bitmap?>(null)
                                                }
                                                LaunchedEffect(
                                                    activeOverlayClip.id,
                                                    activeOverlayUri,
                                                    activeOverlayMediaType,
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
                                                    state.isChromaAimDragging,
                                                    state.isCutoutAimDragging,
                                                    state.chromaBakeVersion,
                                                    state.completedChromaSignatures[activeOverlayClip.id],
                                                    state.cutoutBakeVersion,
                                                    state.completedCutoutSignatures[activeOverlayClip.id],
                                                    state.isCutoutBaking,
                                                    state.activeCutoutBakeClipId
                                                ) {
                                                    if ((state.isChromaAimDragging && isThisOverlaySelected && !ovAiCutout) ||
                                                        (state.isCutoutAimDragging && isThisOverlaySelected)
                                                    ) {
                                                        return@LaunchedEffect
                                                    }
                                                    if (ovNeedsCpuEffect && activeOverlayUri != null) {
                                                        snapshotFlow { state.currentTimeSecs }
                                                            .distinctUntilChanged()
                                                            .conflate()
                                                            .collect { curSecs ->
                                                                val localTime = (activeOverlayClip.sourceOffsetSecs +
                                                                    (curSecs - activeOverlayClip.startSecs).coerceAtLeast(0f) *
                                                                    activeOverlayClip.speedMultiplier).coerceAtLeast(0f)

                                                                val isBakingThisOv = state.isCutoutBaking && state.activeCutoutBakeClipId == activeOverlayClip.id
                                                                val bakedCutout = if (ovAiCutout) {
                                                                    val cutoutSig = if (isBakingThisOv && !state.activeCutoutBakeSignature.isNullOrEmpty()) {
                                                                        state.activeCutoutBakeSignature!!
                                                                    } else {
                                                                        state.getCutoutSignatureForClip(activeOverlayClip, isThisOverlaySelected)
                                                                    }
                                                                    val hasCutoutBaked = state.completedCutoutSignatures[activeOverlayClip.id] == cutoutSig ||
                                                                        com.example.utils.CutoutFrameBaker.hasBakedManifest(context, activeOverlayClip.id, cutoutSig)
                                                                    if (activeOverlayMediaType.equals("Video", ignoreCase = true)) {
                                                                        val cachedFps = ChromaKeyFrameBaker.getCachedNativeFps(activeOverlayUri)
                                                                        val memFrame = com.example.utils.CutoutFrameBaker.getBakedFrameFromMemory(
                                                                            context = context,
                                                                            clipId = activeOverlayClip.id,
                                                                            signature = cutoutSig,
                                                                            localSourceTimeSecs = localTime,
                                                                            sourceOffsetSecs = activeOverlayClip.sourceOffsetSecs,
                                                                            fps = cachedFps
                                                                        )
                                                                        memFrame ?: if (hasCutoutBaked) {
                                                                            com.example.utils.CutoutFrameBaker.loadBakedFrame(
                                                                                context = context,
                                                                                clipId = activeOverlayClip.id,
                                                                                signature = cutoutSig,
                                                                                localSourceTimeSecs = localTime,
                                                                                sourceOffsetSecs = activeOverlayClip.sourceOffsetSecs,
                                                                                fps = cachedFps
                                                                            )
                                                                        } else null
                                                                    } else if (hasCutoutBaked) {
                                                                        com.example.utils.CutoutFrameBaker.loadBakedPhotoCutout(
                                                                            context = context,
                                                                            clipId = activeOverlayClip.id,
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
                                                                } else if (ovChromaEnabled && !ovAiCutout && activeOverlayMediaType.equals("Video", ignoreCase = true)) {
                                                                    val sig = state.getChromaSignatureForClip(activeOverlayClip, isThisOverlaySelected)
                                                                    val hasBaked = state.completedChromaSignatures[activeOverlayClip.id] == sig ||
                                                                        ChromaKeyFrameBaker.hasBakedManifest(context, activeOverlayClip.id, sig)
                                                                    if (hasBaked) {
                                                                        val fps = ChromaKeyFrameBaker.getCachedNativeFps(activeOverlayUri)
                                                                        ChromaKeyFrameBaker.loadBakedFrame(
                                                                            context = context,
                                                                            clipId = activeOverlayClip.id,
                                                                            signature = sig,
                                                                            localSourceTimeSecs = localTime,
                                                                            sourceOffsetSecs = activeOverlayClip.sourceOffsetSecs,
                                                                            fps = fps
                                                                        )
                                                                    } else null
                                                                } else null

                                                                if (baked != null) {
                                                                    overlayProcessedBitmap = baked
                                                                } else if (activeOverlayMediaType.equals("Video", ignoreCase = true) && (state.isChromaBaking || state.isCutoutBaking)) {
                                                                    overlayProcessedBitmap = null
                                                                } else {
                                                                    overlayProcessedBitmap = try {
                                                                        CutoutSegmentationHelper.getProcessedBitmapCached(
                                                                            context = context,
                                                                            uri = activeOverlayUri,
                                                                            mediaType = activeOverlayMediaType,
                                                                            timestampSecs = localTime,
                                                                            enableCutout = ovAiCutout,
                                                                            cutoutFeather = ovAiFeather,
                                                                            maxPreviewDim = if (activeOverlayMediaType.equals("Video", ignoreCase = true)) {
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
                                                                    } catch (t: Throwable) {
                                                                        android.util.Log.w("CutoutExecution", "Overlay preview bitmap failed: ${t.message}")
                                                                        null
                                                                    }
                                                                }
                                                            }
                                                    } else {
                                                        overlayProcessedBitmap = null
                                                    }
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .size(baseOverlayW, baseOverlayH)
                                                        .align(Alignment.Center)
                                                        .offset {
                                                            IntOffset(drawOverlayX.roundToInt(), drawOverlayY.roundToInt())
                                                        }
                                                        .graphicsLayer {
                                                            scaleX = drawOverlayScale
                                                            scaleY = drawOverlayScale
                                                            rotationZ = drawOverlayRotation
                                                            alpha = drawOverlayOpacity
                                                            transformOrigin = TransformOrigin.Center
                                                            if (hasOverlayCrop || hasOverlayMask || !oBlendMode.equals("Normal", ignoreCase = true)) {
                                                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                                            }
                                                        }
                                                        .pointerInput(activeOverlayClip.id, state.activeToolSetting) {
                                                            detectTapGestures(onTap = {
                                                                if (state.activeToolSetting !in listOf("Crop", "Cutout")) {
                                                                    state.selectClip("overlay", activeOverlayClip.id)
                                                                }
                                                            })
                                                        }
                                                        .pointerInput(activeOverlayClip.id, activeOverlayClip.lockState, state.lockedTracks, state.activeToolSetting) {
                                                            detectTransformGesturesWithHistory(
                                                                onGestureStart = {
                                                                    if (state.activeToolSetting in listOf("Motion Tracker", "Motion Track", "Crop", "Cutout")) {
                                                                        return@detectTransformGesturesWithHistory
                                                                    }
                                                                    state.selectClip("overlay", activeOverlayClip.id)
                                                                    val t = state.computeOverlayTransforms(activeOverlayClip.id)
                                                                    state.overlayPositionX = t.x
                                                                    state.overlayPositionY = t.y
                                                                    state.overlayScale = t.scale
                                                                    state.overlayRotation = t.rotation
                                                                    state.overlayOpacity = t.opacity
                                                                    onSaveHistory("Transform Overlay Media")
                                                                },
                                                                onGesture = { _, pan, zoom, rotation ->
                                                                    if (state.activeToolSetting in listOf("Motion Tracker", "Motion Track", "Crop", "Cutout")) {
                                                                        return@detectTransformGesturesWithHistory
                                                                    }
                                                                    if (activeOverlayClip.lockState != ClipLockState.CANVAS_LOCKED && !state.lockedTracks.contains("overlay")) {
                                                                        state.selectedTrackType = "overlay"
                                                                        state.selectedClipId = activeOverlayClip.id
                                                                        val curScale = state.overlayScale.coerceIn(0.25f, 4.0f)
                                                                        val rad = Math.toRadians(state.overlayRotation.toDouble())
                                                                        val cosR = kotlin.math.cos(rad).toFloat()
                                                                        val sinR = kotlin.math.sin(rad).toFloat()
                                                                        val canvasDx = (pan.x * cosR - pan.y * sinR) * curScale
                                                                        val canvasDy = (pan.x * sinR + pan.y * cosR) * curScale
                                                                        val maxPanX = (state.canvasViewportWidth * 1.5f).coerceAtLeast(300f)
                                                                        val maxPanY = (state.canvasViewportHeight * 1.5f).coerceAtLeast(300f)
                                                                        state.overlayPositionX = (state.overlayPositionX + canvasDx).coerceIn(-maxPanX, maxPanX)
                                                                        state.overlayPositionY = (state.overlayPositionY + canvasDy).coerceIn(-maxPanY, maxPanY)
                                                                        state.overlayScale = (curScale * zoom).coerceIn(0.25f, 4.0f)
                                                                        val rawRot = snapToStandardAngle(state.overlayRotation + rotation)
                                                                        state.overlayRotation = rawRot
                                                                        activeOverlayClip.posX = state.overlayPositionX
                                                                        activeOverlayClip.posY = state.overlayPositionY
                                                                        activeOverlayClip.scale = state.overlayScale
                                                                        activeOverlayClip.rotation = rawRot
                                                                        val changedProp = if (zoom != 1f || rotation != 0f) "transform" else "position"
                                                                        state.syncKeyframeIfPresent("overlay", activeOverlayClip.id, changedProp)
                                                                    }
                                                                }
                                                            )
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    // Overlay Media Content Box (Clipped in layer space BEFORE inner flip)
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .then(
                                                                if (!isOverlayCropToolActive && hasOverlayCrop) {
                                                                    Modifier.clip(CropPercentageShape(oCL, oCT, oCR, oCB, oCircle, oCcX, oCcY, oCSize))
                                                                } else {
                                                                    Modifier
                                                                }
                                                            )
                                                            .then(
                                                                if (hasOverlayMask) {
                                                                    Modifier.clip(VideoMaskShape(oMaskShape, oMaskSize, oMaskRotation, oMaskInverted))
                                                                } else {
                                                                    Modifier
                                                                }
                                                            )
                                                            .border(
                                                                width = if (isThisOverlaySelected && !isOverlayCropToolActive && !hasOverlayCrop) with(LocalDensity.current) { 2.5f.toDp() } else 0.dp,
                                                                color = if (isThisOverlaySelected && !isOverlayCropToolActive && !hasOverlayCrop) trackBorderSelectedColor else Color.Transparent,
                                                                shape = RoundedCornerShape(4.dp)
                                                            )
                                                            .background(Color.Transparent)
                                                            .drawWithContent {
                                                                val composeBlendMode = when (oBlendMode.lowercase()) {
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
                                                                        androidx.compose.ui.graphics.Paint().apply {
                                                                            blendMode = composeBlendMode
                                                                        }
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
                                                            val activeOvCpuBmp = overlayProcessedBitmap?.takeIf { !it.isRecycled }
                                                            var ovGradedCpuBmp by remember(activeOverlayClip.id, activeOverlayUri) {
                                                                mutableStateOf<Bitmap?>(null)
                                                            }
                                                            if (ovNeedsCpuEffect && activeOvCpuBmp != null) {
                                                                LaunchedEffect(activeOvCpuBmp, ovAdjustSig, ovNeedsAdvancedAdjust) {
                                                                    ovGradedCpuBmp = if (ovNeedsAdvancedAdjust) {
                                                                        withContext(Dispatchers.Default) {
                                                                            com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                source = activeOvCpuBmp,
                                                                                params = effectiveOvAdjust,
                                                                                frameSeed = (state.currentTimeSecs * 30f).toInt()
                                                                            )
                                                                        }
                                                                    } else null
                                                                }
                                                                val displayOvBmp = (if (ovNeedsAdvancedAdjust) ovGradedCpuBmp else null) ?: activeOvCpuBmp
                                                                Image(
                                                                    bitmap = displayOvBmp.asImageBitmap(),
                                                                    contentDescription = "Overlay Cutout / Chroma",
                                                                    modifier = Modifier.fillMaxSize(),
                                                                    contentScale = ContentScale.Fit,
                                                                    colorFilter = if (ovGradedCpuBmp == null) effectiveOvAdjust.toComposeColorFilterOrNull() else null
                                                                )
                                                            } else if (activeOverlayUri != null && activeOverlayMediaType == "Video" && activeOverlayClip.id == primaryOverlayVideoId && overlayExoPlayer != null) {
                                                                key(activeOverlayClip.mediaIdentity, activeOverlayUri) {
                                                                    Box(modifier = Modifier.fillMaxSize()) {
                                                                        var ovFallbackBmp by remember(activeOverlayUri) {
                                                                            mutableStateOf<Bitmap?>(null)
                                                                        }
                                                                        var ovAdvancedVideoBmp by remember(activeOverlayUri, activeOverlayClip.id) {
                                                                            mutableStateOf<Bitmap?>(null)
                                                                        }
                                                                        LaunchedEffect(activeOverlayUri, activeOverlayClip.id, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                            if (!ovNeedsAdvancedAdjust) {
                                                                                ovAdvancedVideoBmp = null
                                                                            }
                                                                            snapshotFlow {
                                                                                if (state.isPlaying && (ovNeedsAdvancedAdjust || ovFallbackBmp != null)) {
                                                                                    null
                                                                                } else {
                                                                                    val stepUs = com.example.astra.PreviewRuntime.stepUs(state.isPlaying)
                                                                                    val localUs = (((state.currentTimeSecs - activeOverlayClip.startSecs).coerceAtLeast(0f) * activeOverlayClip.speedMultiplier.coerceIn(0.1f, 8f) + activeOverlayClip.sourceOffsetSecs) * 1_000_000L).toLong()
                                                                                    (localUs / stepUs) * stepUs
                                                                                }
                                                                            }.distinctUntilChanged().conflate().collect { qUs ->
                                                                                if (qUs != null) {
                                                                                    val decoded = VideoThumbnailHelper.getFrameThumbnail(context, activeOverlayUri, qUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                                    if (decoded != null) {
                                                                                        ovFallbackBmp = decoded
                                                                                        if (ovNeedsAdvancedAdjust) {
                                                                                            ovAdvancedVideoBmp = withContext(Dispatchers.Default) {
                                                                                                com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                                    source = decoded,
                                                                                                    params = effectiveOvAdjust,
                                                                                                    frameSeed = (qUs / 1000L + 1L).toInt()
                                                                                                )
                                                                                            }
                                                                                        }
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                        ovFallbackBmp?.let { bmp ->
                                                                            Image(
                                                                                bitmap = bmp.asImageBitmap(),
                                                                                contentDescription = "Overlay Video Preview Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit,
                                                                                colorFilter = ovFastColorFilter
                                                                            )
                                                                        }
                                                                        val attachedOvTvRef = remember(overlayExoPlayer, activeOverlayClip.mediaIdentity) {
                                                                            arrayOfNulls<android.view.TextureView>(1)
                                                                        }
                                                                        DisposableEffect(overlayExoPlayer, activeOverlayClip.mediaIdentity) {
                                                                            onDispose {
                                                                                attachedOvTvRef[0]?.let { tv ->
                                                                                    try { overlayExoPlayer.clearVideoTextureView(tv) } catch (_: Throwable) {}
                                                                                }
                                                                                attachedOvTvRef[0] = null
                                                                            }
                                                                        }
                                                                        LaunchedEffect(state.isFullScreenPreviewActive) {
                                                                            if (state.isFullScreenPreviewActive) {
                                                                                attachedOvTvRef[0] = null
                                                                            }
                                                                        }
                                                                        AndroidView(
                                                                            factory = { ctx ->
                                                                                android.view.TextureView(ctx).apply {
                                                                                    layoutParams = ViewGroup.LayoutParams(
                                                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                                                    )
                                                                                    isOpaque = false
                                                                                    surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                                                                                        override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                                                                            if (state.isFullScreenPreviewActive) return
                                                                                            attachedOvTvRef[0] = this@apply
                                                                                            try {
                                                                                                overlayExoPlayer.setVideoTextureView(this@apply)
                                                                                                if (!overlayExoPlayer.isPlaying) {
                                                                                                    overlayExoPlayer.seekTo(overlayExoPlayer.currentPosition)
                                                                                                }
                                                                                            } catch (_: Throwable) {}
                                                                                        }
                                                                                        override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                                                                                        override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                                                                                            if (attachedOvTvRef[0] === this@apply) {
                                                                                                attachedOvTvRef[0] = null
                                                                                            }
                                                                                            return true
                                                                                        }
                                                                                        override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
                                                                                    }
                                                                                    applyTextureViewCropOutline(
                                                                                        textureView = this,
                                                                                        hasCrop = hasOverlayCrop,
                                                                                        isCropToolActive = isOverlayCropToolActive,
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
                                                                                if (!state.isFullScreenPreviewActive && tv.isAvailable && attachedOvTvRef[0] !== tv) {
                                                                                    attachedOvTvRef[0] = tv
                                                                                    try {
                                                                                        overlayExoPlayer.setVideoTextureView(tv)
                                                                                    } catch (_: Throwable) {}
                                                                                }
                                                                                applyTextureViewCropOutline(
                                                                                    textureView = tv,
                                                                                    hasCrop = hasOverlayCrop,
                                                                                    isCropToolActive = isOverlayCropToolActive,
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
                                                                        val advOvVidBmp = ovAdvancedVideoBmp?.takeIf { !it.isRecycled }
                                                                        if (ovNeedsAdvancedAdjust && !state.isPlaying && advOvVidBmp != null) {
                                                                            Image(
                                                                                bitmap = advOvVidBmp.asImageBitmap(),
                                                                                contentDescription = "Graded Overlay Video Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit
                                                                            )
                                                                        }
                                                                        val liveTrackBmp = state.liveTrackingPreviewBitmap
                                                                        if (state.isTrackingProcessing &&
                                                                            liveTrackBmp != null &&
                                                                            state.resolveEffectiveTrackTarget() == "overlay" &&
                                                                            state.activeDecoderMediaIdentity == activeOverlayClip.mediaIdentity
                                                                        ) {
                                                                            Image(
                                                                                bitmap = liveTrackBmp,
                                                                                contentDescription = "Live Overlay Track Frame",
                                                                                modifier = Modifier.fillMaxSize(),
                                                                                contentScale = ContentScale.Fit
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            } else if (activeOverlayUri != null && activeOverlayMediaType == "Video") {
                                                                var secondaryOvBmp by remember(activeOverlayClip.id, activeOverlayUri) {
                                                                    mutableStateOf<Bitmap?>(null)
                                                                }
                                                                var secondaryOvGradedBmp by remember(activeOverlayClip.id, activeOverlayUri) {
                                                                    mutableStateOf<Bitmap?>(null)
                                                                }
                                                                LaunchedEffect(activeOverlayUri, activeOverlayClip.id, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                    if (!ovNeedsAdvancedAdjust) {
                                                                        secondaryOvGradedBmp = null
                                                                    }
                                                                    snapshotFlow {
                                                                        val localUs = (((state.currentTimeSecs - activeOverlayClip.startSecs).coerceAtLeast(0f) * activeOverlayClip.speedMultiplier.coerceIn(0.1f, 8f) + activeOverlayClip.sourceOffsetSecs) * 1_000_000L).toLong()
                                                                        com.example.astra.PreviewPolicy.sampleTime(localUs, com.example.astra.PreviewRuntime.stepUs(state.isPlaying))
                                                                    }.distinctUntilChanged().conflate().collect { qUs ->
                                                                        val decoded = VideoThumbnailHelper.getFrameThumbnail(context, activeOverlayUri, qUs, targetHeight = com.example.astra.PreviewRuntime.frameHeight())
                                                                        if (decoded != null) {
                                                                            secondaryOvBmp = decoded
                                                                            if (ovNeedsAdvancedAdjust) {
                                                                                secondaryOvGradedBmp = withContext(Dispatchers.Default) {
                                                                                    com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                        source = decoded,
                                                                                        params = effectiveOvAdjust,
                                                                                        frameSeed = (qUs / 1000L + 1L).toInt()
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                val secDispBmp = (if (ovNeedsAdvancedAdjust) secondaryOvGradedBmp else null)?.takeIf { !it.isRecycled }
                                                                    ?: secondaryOvBmp?.takeIf { !it.isRecycled }
                                                                if (secDispBmp != null) {
                                                                    Image(
                                                                        bitmap = secDispBmp.asImageBitmap(),
                                                                        contentDescription = "Overlay Video Frame",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit,
                                                                        colorFilter = if (ovNeedsAdvancedAdjust && secondaryOvGradedBmp != null) null else ovFastColorFilter
                                                                    )
                                                                } else {
                                                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(2.dp)) {
                                                                        Text("Video Layer", color = Color.Gray, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                                                                        Text(activeOverlayClip.name, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                                                    }
                                                                }
                                                            } else if (activeOverlayUri != null && activeOverlayMediaType == "Photo") {
                                                                var ovGradedPhotoBmp by remember(activeOverlayUri, activeOverlayClip.id) {
                                                                    mutableStateOf<Bitmap?>(null)
                                                                }
                                                                LaunchedEffect(activeOverlayUri, ovNeedsAdvancedAdjust, ovAdjustSig) {
                                                                    if (!ovNeedsAdvancedAdjust) {
                                                                        ovGradedPhotoBmp = null
                                                                        return@LaunchedEffect
                                                                    }
                                                                    val rawPhoto = withContext(Dispatchers.IO) {
                                                                        CutoutSegmentationHelper.getRawPreviewBitmapCached(
                                                                            context = context,
                                                                            uri = activeOverlayUri,
                                                                            mediaType = "Photo",
                                                                            timestampSecs = 0f,
                                                                            maxPreviewDim = com.example.astra.PreviewRuntime.photoSide(false)
                                                                        )
                                                                    }
                                                                    if (rawPhoto != null) {
                                                                        ovGradedPhotoBmp = withContext(Dispatchers.Default) {
                                                                            com.example.utils.ColorAdjustmentEngine.applyAdjustmentsToBitmap(
                                                                                source = rawPhoto,
                                                                                params = effectiveOvAdjust,
                                                                                frameSeed = 1
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                                val advOvPhoto = ovGradedPhotoBmp?.takeIf { !it.isRecycled }
                                                                if (ovNeedsAdvancedAdjust && advOvPhoto != null) {
                                                                    Image(
                                                                        bitmap = advOvPhoto.asImageBitmap(),
                                                                        contentDescription = "Graded Overlay Photo Track",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit
                                                                    )
                                                                } else {
                                                                    AsyncImage(
                                                                        model = ImageRequest.Builder(LocalContext.current)
                                                                            .data(activeOverlayUri)
                                                                            .size(coil.size.Size.ORIGINAL)
                                                                            .crossfade(false)
                                                                            .allowHardware(false)
                                                                            .build(),
                                                                        contentDescription = "Overlay Photo Track",
                                                                        modifier = Modifier.fillMaxSize(),
                                                                        contentScale = ContentScale.Fit,
                                                                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                                                                        colorFilter = effectiveOvAdjust.toComposeColorFilterOrNull()
                                                                    )
                                                                }
                                                            } else {
                                                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(2.dp)) {
                                                                    Text("PIP Overlay", color = Color.Gray, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                                                                    Text(activeOverlayClip.name, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                                                }
                                                            }
                                                        }

                                                        if (isThisOverlaySelected && state.activeToolSetting == "Cutout" && !hasOverlayCrop) {
                                                            SelectionCornerHandles(modifier = Modifier.fillMaxSize())
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            "text" -> {
                                if (!state.hiddenTracks.contains("text")) {
                                    val activeTextClips = if (resolvedClip != null) {
                                        listOfNotNull(activeTextById[resolvedClip.id])
                                    } else {
                                        activeTextClipsForRender
                                    }

                                    activeTextClips.forEach { effectiveTextClip ->
                                        key(effectiveTextClip.id) {
                                            val textTransform = state.computeTextTransforms(effectiveTextClip)
                                            val content = if (state.textClips.isNotEmpty()) effectiveTextClip.textContent else state.textLayerContent
                                            val isSelectedText = state.selectedTrackType == "text" && state.selectedClipId == effectiveTextClip.id
                                            val fontStyleName = if (isSelectedText) state.textFontStyle else effectiveTextClip.textFontStyle
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .padding(bottom = 24.dp)
                                                    .offset {
                                                        IntOffset((textTransform.x + state.motionTrackBiasX).roundToInt(), (textTransform.y + state.motionTrackBiasY).roundToInt())
                                                    }
                                                    .graphicsLayer {
                                                        scaleX = textTransform.scale
                                                        scaleY = textTransform.scale
                                                        rotationZ = textTransform.rotation
                                                        alpha = textTransform.opacity
                                                    }
                                                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                                                    .border(
                                                        width = if (isSelectedText) 1.5.dp else 0.dp,
                                                        color = if (isSelectedText) trackBorderSelectedColor else Color.Transparent,
                                                        shape = RoundedCornerShape(4.dp)
                                                    )
                                                    .clickable(enabled = state.activeToolSetting != "Crop") {
                                                        state.selectClip("text", effectiveTextClip.id)
                                                    }
                                                    .pointerInput(effectiveTextClip.id, effectiveTextClip.lockState, state.lockedTracks, state.activeToolSetting) {
                                                        if (state.activeToolSetting in listOf("Crop", "Motion Tracker", "Motion Track")) {
                                                            return@pointerInput
                                                        }
                                                        detectDragGestures(
                                                            onDragStart = {
                                                                state.selectClip("text", effectiveTextClip.id)
                                                                onSaveHistory("Move Text Layer")
                                                            },
                                                            onDrag = { change, dragAmount ->
                                                                if (effectiveTextClip.lockState != ClipLockState.CANVAS_LOCKED && !state.lockedTracks.contains("text")) {
                                                                    change.consume()
                                                                    val maxPanX = (state.canvasViewportWidth * 1.5f).coerceAtLeast(300f)
                                                                    val maxPanY = (state.canvasViewportHeight * 1.5f).coerceAtLeast(300f)
                                                                    val newX = (effectiveTextClip.posX + dragAmount.x).coerceIn(-maxPanX, maxPanX)
                                                                    val newY = (effectiveTextClip.posY + dragAmount.y).coerceIn(-maxPanY, maxPanY)
                                                                    effectiveTextClip.posX = newX
                                                                    effectiveTextClip.posY = newY
                                                                    state.textClips = state.textClips.map {
                                                                        if (it.id == effectiveTextClip.id) it.copy(posX = newX, posY = newY) else it
                                                                    }
                                                                    state.syncKeyframeIfPresent("text", effectiveTextClip.id, "position")
                                                                }
                                                            }
                                                        )
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = content.ifBlank { effectiveTextClip.name },
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    style = androidx.compose.ui.text.TextStyle(
                                                        brush = Brush.linearGradient(
                                                            listOf(Color(0xFFF472B6), Color(0xFF60A5FA))
                                                        ),
                                                        fontFamily = when (fontStyleName) {
                                                            "Monospace" -> androidx.compose.ui.text.font.FontFamily.Monospace
                                                            "Serif" -> androidx.compose.ui.text.font.FontFamily.Serif
                                                            else -> androidx.compose.ui.text.font.FontFamily.SansSerif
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

                    // Interactive Corner & Edge Stretch-to-Zoom Overlay for selected Main / Overlay layers
                    if (state.activeToolSetting !in listOf("Crop", "Motion Tracker", "Motion Track", "Cutout")) {
                        val densityLocal = LocalDensity.current
                        val cwPx = with(densityLocal) { canvasW.toPx() }.coerceAtLeast(10f)
                        val chPx = with(densityLocal) { canvasH.toPx() }.coerceAtLeast(10f)
                        val canvasAspect = canvasW.value / canvasH.value.coerceAtLeast(0.01f)
                        val selectedOverlayClip = if (state.selectedTrackType == "overlay") {
                            activeOverlaysForRender.find { it.id == state.selectedClipId }
                                ?: if (state.selectedClipId == null) activeOverlaysForRender.firstOrNull() else null
                        } else null
                        val selectedMainClip = if (state.selectedTrackType == "main") {
                            state.getActiveMainClip()?.takeIf {
                                !it.isHidden && it.mediaIdentity !in state.deletedMediaIdentities &&
                                    (state.selectedClipId == null || state.selectedClipId == it.id)
                            }
                        } else null

                        if (selectedOverlayClip != null && !state.hiddenTracks.contains("overlay")) {
                            val ovUri = selectedOverlayClip.uri ?: state.overlayMediaUri
                            val ovType = selectedOverlayClip.mediaType
                            val (ovX, ovY, ovScale, ovRot, _) = state.computeOverlayTransforms(selectedOverlayClip.id)
                            val ovAspect = CutoutSegmentationHelper.getCachedMediaAspectRatio(ovUri, ovType) ?: (9f / 16f)
                            val (ovWVal, ovHVal) = state.computeOverlayDisplayBounds(canvasW.value, canvasH.value, ovAspect)
                            val ovWpx = with(densityLocal) { ovWVal.dp.toPx() }
                            val ovHpx = with(densityLocal) { ovHVal.dp.toPx() }
                            val hasOvCrop = state.overlayCropLeft > 0.05f || state.overlayCropTop > 0.05f ||
                                state.overlayCropRight < 99.95f || state.overlayCropBottom < 99.95f || state.isOverlayCircleCrop
                            val isOvLocked = selectedOverlayClip.lockState == ClipLockState.CANVAS_LOCKED ||
                                state.lockedTracks.contains("overlay")
                            LayerCornerZoomOverlay(
                                isLocked = isOvLocked,
                                isTargetOverlay = true,
                                clipId = selectedOverlayClip.id,
                                canvasWidthPx = cwPx,
                                canvasHeightPx = chPx,
                                layerWidthPx = ovWpx,
                                layerHeightPx = ovHpx,
                                drawOffsetX = ovX,
                                drawOffsetY = ovY,
                                drawScale = ovScale,
                                drawRotationDeg = ovRot,
                                cropLeftPct = state.overlayCropLeft,
                                cropTopPct = state.overlayCropTop,
                                cropRightPct = state.overlayCropRight,
                                cropBottomPct = state.overlayCropBottom,
                                hasCrop = hasOvCrop,
                                accentColor = trackBorderSelectedColor,
                                onScaleStart = {
                                    state.selectedTrackType = "overlay"
                                    state.selectedClipId = selectedOverlayClip.id
                                    val t = state.computeOverlayTransforms(selectedOverlayClip.id)
                                    state.overlayScale = t.scale
                                    onSaveHistory("Zoom Overlay Media")
                                },
                                onScaleChange = { nextScale ->
                                    state.selectedTrackType = "overlay"
                                    state.selectedClipId = selectedOverlayClip.id
                                    state.overlayScale = nextScale
                                    selectedOverlayClip.scale = nextScale
                                    state.clearPreTrackingIfNoKeyframes("overlay")
                                    state.syncKeyframeIfPresent("overlay", selectedOverlayClip.id, "scale")
                                },
                                onScaleEnd = { finalScale ->
                                    state.overlayScale = finalScale
                                    selectedOverlayClip.scale = finalScale
                                    state.overlayClips = state.overlayClips.map {
                                        if (it.id == selectedOverlayClip.id) it.copy(scale = finalScale) else it
                                    }
                                    state.syncKeyframeIfPresent("overlay", selectedOverlayClip.id, "scale")
                                },
                                modifier = Modifier.fillMaxSize().zIndex(55f)
                            )
                        } else if (selectedMainClip != null && !state.hiddenTracks.contains("main")) {
                            val mainUri = selectedMainClip.uri ?: state.mainMediaUri
                            val mainType = selectedMainClip.mediaType
                            val (mX, mY, mScale, mRot, _) = state.computeMainTransforms(selectedMainClip.id)
                            val mainAspect = CutoutSegmentationHelper.getCachedMediaAspectRatio(mainUri, mainType) ?: ratioFloat
                            val (mainBoxW, mainBoxH) = if (mainAspect > canvasAspect) {
                                Pair(canvasW, (canvasW.value / mainAspect).dp)
                            } else {
                                Pair((canvasH.value * mainAspect).dp, canvasH)
                            }
                            val mWpx = with(densityLocal) { mainBoxW.toPx() }
                            val mHpx = with(densityLocal) { mainBoxH.toPx() }
                            val hasMainCrop = state.cropLeft > 0.05f || state.cropTop > 0.05f ||
                                state.cropRight < 99.95f || state.cropBottom < 99.95f || state.isCircleCrop
                            val isMainLocked = selectedMainClip.lockState == ClipLockState.CANVAS_LOCKED ||
                                state.lockedTracks.contains("main")
                            LayerCornerZoomOverlay(
                                isLocked = isMainLocked,
                                isTargetOverlay = false,
                                clipId = selectedMainClip.id,
                                canvasWidthPx = cwPx,
                                canvasHeightPx = chPx,
                                layerWidthPx = mWpx,
                                layerHeightPx = mHpx,
                                drawOffsetX = mX,
                                drawOffsetY = mY,
                                drawScale = mScale,
                                drawRotationDeg = mRot,
                                cropLeftPct = state.cropLeft,
                                cropTopPct = state.cropTop,
                                cropRightPct = state.cropRight,
                                cropBottomPct = state.cropBottom,
                                hasCrop = hasMainCrop,
                                accentColor = trackBorderSelectedColor,
                                onScaleStart = {
                                    state.selectedTrackType = "main"
                                    state.selectedClipId = selectedMainClip.id
                                    val t = state.computeMainTransforms(selectedMainClip.id)
                                    state.mainMediaScale = t.scale
                                    onSaveHistory("Zoom Main Video / Photo")
                                },
                                onScaleChange = { nextScale ->
                                    state.selectedTrackType = "main"
                                    state.selectedClipId = selectedMainClip.id
                                    state.mainMediaScale = nextScale
                                    selectedMainClip.scale = nextScale
                                    state.clearPreTrackingIfNoKeyframes("main")
                                    state.syncKeyframeIfPresent("main", selectedMainClip.id, "scale")
                                },
                                onScaleEnd = { finalScale ->
                                    state.mainMediaScale = finalScale
                                    selectedMainClip.scale = finalScale
                                    state.mainClips = state.mainClips.map {
                                        if (it.id == selectedMainClip.id) it.copy(scale = finalScale) else it
                                    }
                                    state.syncKeyframeIfPresent("main", selectedMainClip.id, "scale")
                                },
                                modifier = Modifier.fillMaxSize().zIndex(55f)
                            )
                        }
                    }

                    // Elevated Crop Interactive Overlay: draws and captures touches above ALL layers (so lower layers stay directly croppable)
                    if (state.activeToolSetting == "Crop") {
                        val densityLocal = LocalDensity.current
                        val cwPx = with(densityLocal) { canvasW.toPx() }.coerceAtLeast(10f)
                        val chPx = with(densityLocal) { canvasH.toPx() }.coerceAtLeast(10f)
                        val canvasAspect = canvasW.value / canvasH.value.coerceAtLeast(0.01f)
                        val isOvTarget = state.isOverlayCropTarget()
                        if (isOvTarget) {
                            val targetOvClip = state.resolveActiveCropOverlayClip()
                            if (targetOvClip != null && !state.hiddenTracks.contains("overlay")) {
                                val targetOvUri = targetOvClip.uri ?: state.overlayMediaUri
                                val targetOvType = targetOvClip.mediaType
                                val (ovX, ovY, ovScale, ovRot, _) = state.computeOverlayTransforms(targetOvClip.id)
                                val ovAspect = CutoutSegmentationHelper.getCachedMediaAspectRatio(targetOvUri, targetOvType)
                                    ?: (9f / 16f)
                                val (ovWVal, ovHVal) = state.computeOverlayDisplayBounds(canvasW.value, canvasH.value, ovAspect)
                                val ovWpx = with(densityLocal) { ovWVal.dp.toPx() }
                                val ovHpx = with(densityLocal) { ovHVal.dp.toPx() }
                                LayerCropInteractiveOverlay(
                                    state = state,
                                    isTargetOverlay = true,
                                    clipId = targetOvClip.id,
                                    canvasWidthPx = cwPx,
                                    canvasHeightPx = chPx,
                                    layerWidthPx = ovWpx,
                                    layerHeightPx = ovHpx,
                                    drawOffsetX = ovX,
                                    drawOffsetY = ovY,
                                    drawScale = ovScale,
                                    drawRotationDeg = ovRot,
                                    accentColor = trackBorderSelectedColor,
                                    onSaveHistory = onSaveHistory,
                                    modifier = Modifier.fillMaxSize().zIndex(60f)
                                )
                            }
                        } else {
                            val targetMainClip = state.resolveActiveCropMainClip() ?: state.getActiveMainClip()
                            if (targetMainClip != null && !state.hiddenTracks.contains("main")) {
                                val targetMainUri = targetMainClip.uri ?: state.mainMediaUri
                                val targetMainType = targetMainClip.mediaType
                                val (mX, mY, mScale, mRot, _) = state.computeMainTransforms(targetMainClip.id)
                                val mainAspect = CutoutSegmentationHelper.getCachedMediaAspectRatio(targetMainUri, targetMainType)
                                    ?: ratioFloat
                                val (mainBoxW, mainBoxH) = if (mainAspect > canvasAspect) {
                                    Pair(canvasW, (canvasW.value / mainAspect).dp)
                                } else {
                                    Pair((canvasH.value * mainAspect).dp, canvasH)
                                }
                                val mWpx = with(densityLocal) { mainBoxW.toPx() }
                                val mHpx = with(densityLocal) { mainBoxH.toPx() }
                                LayerCropInteractiveOverlay(
                                    state = state,
                                    isTargetOverlay = false,
                                    clipId = targetMainClip.id,
                                    canvasWidthPx = cwPx,
                                    canvasHeightPx = chPx,
                                    layerWidthPx = mWpx,
                                    layerHeightPx = mHpx,
                                    drawOffsetX = mX,
                                    drawOffsetY = mY,
                                    drawScale = mScale,
                                    drawRotationDeg = mRot,
                                    accentColor = trackBorderSelectedColor,
                                    onSaveHistory = onSaveHistory,
                                    modifier = Modifier.fillMaxSize().zIndex(60f)
                                )
                            }
                        }
                    }
                }
            }

            // Canvas Aim Overlay for Motion Tracking (Face, Body, and Custom)
            val isMotionToolActive = state.activeToolSetting == "Motion Tracker" || state.activeToolSetting == "Motion Track"
            if (isMotionToolActive || state.isTrackingProcessing) {
                val currentT = state.currentTimeSecs
                val currentKf = state.customKeyframesList.minByOrNull { kotlin.math.abs(it.timeSecs - currentT) }
                val hasCloseKf = currentKf != null && kotlin.math.abs(currentKf.timeSecs - currentT) < 0.05f
                val isManualKf = hasCloseKf && currentKf?.isManual == true
                val isLostKf = (hasCloseKf && currentKf?.isLost == true) || state.trackingLossDetected

                val aimColor = when {
                    isManualKf -> Color(0xFFFFD400) // Manual keyframe override: Yellow (#FFD400)
                    isLostKf -> Color(0xFFFE2C55)   // Lost target: Red (#FE2C55)
                    else -> Color(0xFF25F4EE)       // Magnetic lock / active tracked: Cyan (#25F4EE)
                }

                // Auto-Crop Preview Frame Overlay
                if (state.motionAutoCropRatio != "Off") {
                    val isTargetOverlay = state.selectedTrackType == "overlay"
                    val cL = if (isTargetOverlay) state.overlayCropLeft else state.cropLeft
                    val cT = if (isTargetOverlay) state.overlayCropTop else state.cropTop
                    val cR = if (isTargetOverlay) state.overlayCropRight else state.cropRight
                    val cB = if (isTargetOverlay) state.overlayCropBottom else state.cropBottom

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val leftPx = (cL / 100f) * w
                        val topPx = (cT / 100f) * h
                        val rightPx = (cR / 100f) * w
                        val bottomPx = (cB / 100f) * h
                        val cropW = rightPx - leftPx
                        val cropH = bottomPx - topPx

                        if (cropW > 0f && cropH > 0f) {
                            drawRect(
                                color = aimColor.copy(alpha = 0.85f),
                                topLeft = Offset(leftPx, topPx),
                                size = androidx.compose.ui.geometry.Size(cropW, cropH),
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                                )
                            )
                        }
                    }
                }

                val (videoDisplayW, videoDisplayH) = state.computeVideoDisplayBounds()
                val density = LocalDensity.current
                val aimSizeFraction = state.motionTrackObjectSize.coerceIn(0.03f, 0.25f)
                val aimBoxPx = (videoDisplayW * aimSizeFraction).coerceIn(24f, 150f)
                val aimBoxDp = with(density) { aimBoxPx.toDp() }
                var pendingDragCursorOffset by remember { mutableStateOf<Offset?>(null) }

                // 2A. Full-Canvas Touch, Drag & Full-Screen 2-Finger Whole-Video Gesture Interceptor
                if (!state.isTrackingProcessing) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(
                                state.motionTrackMode,
                                state.candidateTargets,
                                state.isFullScreenTrackingActive,
                                videoDisplayW,
                                videoDisplayH,
                                aimBoxPx
                            ) {
                                val touchSlop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                                    var prevPos = firstDown.position
                                    var totalDragDist = 0f
                                    var hadMultiTouch = false
                                    var multiTouchStarted = false
                                    var isDraggingAimOrObject = false

                                    do {
                                        val event = awaitPointerEvent()
                                        val pressedChanges = event.changes.filter { it.pressed }

                                        if (pressedChanges.size >= 2) {
                                            hadMultiTouch = true
                                            pendingDragCursorOffset = null
                                            if (state.isFullScreenTrackingActive) {
                                                val zoom = event.calculateZoom()
                                                val pan = event.calculatePan()
                                                if (!multiTouchStarted) {
                                                    multiTouchStarted = true
                                                    state.adjustTrackedVideoUniformly(pan.x, pan.y, zoom, isGestureStart = true)
                                                } else if (zoom != 1f || pan != Offset.Zero) {
                                                    state.adjustTrackedVideoUniformly(pan.x, pan.y, zoom, isGestureStart = false)
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                        } else if (pressedChanges.size == 1 && !hadMultiTouch) {
                                            val ch = pressedChanges.first()
                                            val delta = ch.position - prevPos
                                            prevPos = ch.position
                                            totalDragDist += delta.getDistance()

                                            if (totalDragDist > touchSlop) {
                                                if (!isDraggingAimOrObject) {
                                                    isDraggingAimOrObject = true
                                                    state.motionTrackErrorMessage = null
                                                    if (state.motionTrackMode == "Custom" && state.lastTrackingResults.isEmpty()) {
                                                        state.candidateTargets = emptyList()
                                                        state.selectedCandidateIndex = 0
                                                    }
                                                }
                                                ch.consume()
                                                val halfW = size.width / 2f
                                                val halfH = size.height / 2f
                                                val relX = ch.position.x - halfW
                                                val relY = ch.position.y - halfH

                                                if (state.lastTrackingResults.isEmpty()) {
                                                    val (layerT, fH, fV) = state.getCurrentTargetLayerRenderTransform()
                                                    val maxW = (videoDisplayW / 2f - aimBoxPx / 2f).coerceAtLeast(0f)
                                                    val maxH = (videoDisplayH / 2f - aimBoxPx / 2f).coerceAtLeast(0f)
                                                    state.trackTargetX = (state.trackTargetX + delta.x).coerceIn(-maxW, maxW)
                                                    state.trackTargetY = (state.trackTargetY + delta.y).coerceIn(-maxH, maxH)
                                                    val (normX, normY) = state.screenOffsetToVideoNorm(
                                                        relX = state.trackTargetX + state.motionTrackBiasX,
                                                        relY = state.trackTargetY + state.motionTrackBiasY,
                                                        videoDisplayW = videoDisplayW,
                                                        videoDisplayH = videoDisplayH,
                                                        transform = layerT,
                                                        flipH = fH,
                                                        flipV = fV
                                                    )
                                                    state.motionTrackAnchorX = normX
                                                    state.motionTrackAnchorY = normY
                                                } else {
                                                    // Tracked video: preview target crosshair over the dislocated object under finger
                                                    pendingDragCursorOffset = Offset(relX, relY)
                                                }
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })

                                    if (!hadMultiTouch) {
                                        val halfW = size.width / 2f
                                        val halfH = size.height / 2f
                                        val finalRelX = prevPos.x - halfW
                                        val finalRelY = prevPos.y - halfH

                                        if (state.lastTrackingResults.isNotEmpty() || totalDragDist <= touchSlop) {
                                            // Prioritize candidate pins in Face / Body mode before tracking
                                            if (state.lastTrackingResults.isEmpty() &&
                                                state.candidateTargets.size > 1 &&
                                                (state.motionTrackMode == "Face" || state.motionTrackMode == "Body")
                                            ) {
                                                val tappedCandIdx = state.candidateTargets.indexOfFirst { cand ->
                                                    val cPx = (cand.point.x - 0.5f) * videoDisplayW
                                                    val cPy = (cand.point.y - 0.5f) * videoDisplayH
                                                    kotlin.math.hypot(finalRelX - cPx, finalRelY - cPy) < 45f
                                                }
                                                if (tappedCandIdx >= 0) {
                                                    pendingDragCursorOffset = null
                                                    state.selectCandidateTarget(tappedCandIdx)
                                                    return@awaitEachGesture
                                                }
                                            }

                                            val (layerT, fH, fV) = state.getCurrentTargetLayerRenderTransform()
                                            val (normX, normY) = state.screenOffsetToVideoNorm(
                                                relX = finalRelX,
                                                relY = finalRelY,
                                                videoDisplayW = videoDisplayW,
                                                videoDisplayH = videoDisplayH,
                                                transform = layerT,
                                                flipH = fH,
                                                flipV = fV
                                            )
                                            pendingDragCursorOffset = null
                                            state.updateManualTrackingKeyframeAtCurrentTime(normX, normY)
                                        } else {
                                            // End of initial pre-track aim drag
                                            val (layerT, fH, fV) = state.getCurrentTargetLayerRenderTransform()
                                            val (normX, normY) = state.screenOffsetToVideoNorm(
                                                relX = state.trackTargetX + state.motionTrackBiasX,
                                                relY = state.trackTargetY + state.motionTrackBiasY,
                                                videoDisplayW = videoDisplayW,
                                                videoDisplayH = videoDisplayH,
                                                transform = layerT,
                                                flipH = fH,
                                                flipV = fV
                                            )
                                            pendingDragCursorOffset = null
                                            state.updateManualTrackingKeyframeAtCurrentTime(normX, normY)
                                        }
                                    } else {
                                        pendingDragCursorOffset = null
                                    }
                                }
                            }
                    )
                }

                // Candidate Target Pins when multiple people/faces detected (Checkpoint 2.B & 2.C)
                if (state.candidateTargets.size > 1 && (state.motionTrackMode == "Face" || state.motionTrackMode == "Body") && !state.isTrackingProcessing) {
                    state.candidateTargets.forEachIndexed { idx, cand ->
                        if (idx != state.selectedCandidateIndex) {
                            val candPxX = (cand.point.x - 0.5f) * videoDisplayW
                            val candPxY = (cand.point.y - 0.5f) * videoDisplayH
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .offset { IntOffset(candPxX.roundToInt(), candPxY.roundToInt()) }
                                    .size(32.dp)
                                    .clickable { state.selectCandidateTarget(idx) },
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.8f),
                                    border = BorderStroke(1.5.dp, Color(0xFF25F4EE).copy(alpha = 0.85f)),
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "#${idx + 1}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF25F4EE)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Live yellow dislocated re-target cursor while user drags onto shifted object
                pendingDragCursorOffset?.let { cursorPt ->
                    Canvas(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset { IntOffset(cursorPt.x.roundToInt(), cursorPt.y.roundToInt()) }
                            .size(aimBoxDp)
                    ) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        drawCircle(Color(0xFFFFD400), radius = 10.dp.toPx(), center = Offset(cx, cy), style = Stroke(width = 2.dp.toPx()))
                        drawCircle(Color(0xFFFFD400), radius = 2.5.dp.toPx(), center = Offset(cx, cy))
                    }
                }

                val isResultLocked = (state.isTrackingLocked || state.isTrackingProcessing) && !state.trackingLossDetected
                val firstValid = state.lastTrackingResults.firstOrNull { it.isValid }
                val anchorNormX = if (isResultLocked && firstValid != null) firstValid.targetX else state.motionTrackAnchorX
                val anchorNormY = if (isResultLocked && firstValid != null) firstValid.targetY else state.motionTrackAnchorY

                val isCenterLock = state.motionVideoBehavior == "Lock object at center (stabilize)"
                val aimOffsetX = if (isResultLocked && isCenterLock) {
                    0f
                } else if (anchorNormX in 0.01f..0.99f) {
                    (anchorNormX - 0.5f) * videoDisplayW
                } else {
                    state.trackTargetX
                }
                val aimOffsetY = if (isResultLocked && isCenterLock) {
                    0f
                } else if (anchorNormY in 0.01f..0.99f) {
                    (anchorNormY - 0.5f) * videoDisplayH
                } else {
                    state.trackTargetY
                }

                // Precision Corner Brackets with Center Crosshair
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset {
                            IntOffset(
                                (aimOffsetX + state.motionTrackBiasX).roundToInt(),
                                (aimOffsetY + state.motionTrackBiasY).roundToInt()
                            )
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier.size(aimBoxDp + 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(aimBoxDp)) {
                            val w = size.width
                            val h = size.height
                            val cx = w / 2f
                            val cy = h / 2f
                            val bracketLen = (w * 0.22f).coerceIn(6.dp.toPx(), 18.dp.toPx())
                            val strokeW = 2.dp.toPx()

                            // Corner Brackets: ┌ ┐ └ ┘
                            // Top-Left ┌
                            drawLine(color = aimColor, start = Offset(0f, 0f), end = Offset(bracketLen, 0f), strokeWidth = strokeW, cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(0f, 0f), end = Offset(0f, bracketLen), strokeWidth = strokeW, cap = StrokeCap.Round)

                            // Top-Right ┐
                            drawLine(color = aimColor, start = Offset(w, 0f), end = Offset(w - bracketLen, 0f), strokeWidth = strokeW, cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(w, 0f), end = Offset(w, bracketLen), strokeWidth = strokeW, cap = StrokeCap.Round)

                            // Bottom-Left └
                            drawLine(color = aimColor, start = Offset(0f, h), end = Offset(bracketLen, h), strokeWidth = strokeW, cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(0f, h), end = Offset(0f, h - bracketLen), strokeWidth = strokeW, cap = StrokeCap.Round)

                            // Bottom-Right ┘
                            drawLine(color = aimColor, start = Offset(w, h), end = Offset(w - bracketLen, h), strokeWidth = strokeW, cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(w, h), end = Offset(w, h - bracketLen), strokeWidth = strokeW, cap = StrokeCap.Round)

                            // Template search kernel boundary
                            drawRect(
                                color = aimColor.copy(alpha = 0.25f),
                                topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
                                size = androidx.compose.ui.geometry.Size(w - 4.dp.toPx(), h - 4.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f))
                            )

                            // Center crosshair lines with center gap
                            val tickGap = 3.dp.toPx()
                            val tickLen = (w * 0.16f).coerceIn(6.dp.toPx(), 14.dp.toPx())
                            drawLine(color = aimColor, start = Offset(cx, cy - tickGap - tickLen), end = Offset(cx, cy - tickGap), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(cx, cy + tickGap), end = Offset(cx, cy + tickGap + tickLen), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(cx - tickGap - tickLen, cy), end = Offset(cx - tickGap, cy), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
                            drawLine(color = aimColor, start = Offset(cx + tickGap, cy), end = Offset(cx + tickGap + tickLen, cy), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)

                            // Center pinpoint dot
                            drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(cx, cy))
                            drawCircle(color = aimColor, radius = 1.2.dp.toPx(), center = Offset(cx, cy))
                        }
                    }

                    // Status and coordinate badge
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.8f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, aimColor.copy(alpha = 0.6f)),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        val badgeLabel = when {
                            isLostKf -> "⚠ OBJECT LOST — SELECT OBJECT AGAIN"
                            isManualKf -> "MANUAL [${state.trackTargetX.roundToInt()}, ${state.trackTargetY.roundToInt()}]"
                            else -> "${state.motionTrackMode.uppercase()} LOCKED [${state.trackTargetX.roundToInt()}, ${state.trackTargetY.roundToInt()}]"
                        }
                        Text(
                            text = badgeLabel,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isLostKf) Color(0xFFFE2C55) else aimColor,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            // 3D Camera / Null Layer Interactive Viewfinder HUD
            if (state.hasNullLayer && (state.activeToolSetting == "Camera" || state.activeToolSetting == "Null Layer" || state.selectedTrackType == "null_layer")) {
                val hudColor = Color(0xFF06B6D4)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                state.editCamera {
                                    state.nullCameraPanX = (state.nullCameraPanX + dragAmount.x).coerceIn(-400f, 400f)
                                    state.nullCameraPanY = (state.nullCameraPanY + dragAmount.y).coerceIn(-400f, 400f)
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val cx = w / 2f
                        val cy = h / 2f

                        // 3D Center Target Reticle
                        drawCircle(hudColor.copy(alpha = 0.5f), radius = 22.dp.toPx(), center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
                        drawCircle(Color.White, radius = 2.dp.toPx(), center = Offset(cx, cy))
                        drawLine(hudColor.copy(alpha = 0.7f), Offset(cx - 28.dp.toPx(), cy), Offset(cx - 10.dp.toPx(), cy), strokeWidth = 1.2.dp.toPx())
                        drawLine(hudColor.copy(alpha = 0.7f), Offset(cx + 10.dp.toPx(), cy), Offset(cx + 28.dp.toPx(), cy), strokeWidth = 1.2.dp.toPx())
                        drawLine(hudColor.copy(alpha = 0.7f), Offset(cx, cy - 28.dp.toPx()), Offset(cx, cy - 10.dp.toPx()), strokeWidth = 1.2.dp.toPx())
                        drawLine(hudColor.copy(alpha = 0.7f), Offset(cx, cy + 10.dp.toPx()), Offset(cx, cy + 28.dp.toPx()), strokeWidth = 1.2.dp.toPx())

                        // 4 Corner 3D Frame Brackets
                        val cornerLen = 18.dp.toPx()
                        val pad = 10.dp.toPx()
                        val stroke = 1.8.dp.toPx()
                        drawLine(hudColor, Offset(pad, pad), Offset(pad + cornerLen, pad), strokeWidth = stroke)
                        drawLine(hudColor, Offset(pad, pad), Offset(pad, pad + cornerLen), strokeWidth = stroke)
                        drawLine(hudColor, Offset(w - pad, pad), Offset(w - pad - cornerLen, pad), strokeWidth = stroke)
                        drawLine(hudColor, Offset(w - pad, pad), Offset(w - pad, pad + cornerLen), strokeWidth = stroke)
                        drawLine(hudColor, Offset(pad, h - pad), Offset(pad + cornerLen, h - pad), strokeWidth = stroke)
                        drawLine(hudColor, Offset(pad, h - pad), Offset(pad, h - pad - cornerLen), strokeWidth = stroke)
                        drawLine(hudColor, Offset(w - pad, h - pad), Offset(w - pad - cornerLen, h - pad), strokeWidth = stroke)
                        drawLine(hudColor, Offset(w - pad, h - pad), Offset(w - pad, h - pad - cornerLen), strokeWidth = stroke)
                    }

                    // Camera HUD Status Pill
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 10.dp, end = 10.dp)
                            .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                            .border(1.dp, hudColor.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "🎥 CAM 3D: ${String.format("%.1f", state.nullCameraZoom)}x | R: ${state.nullCameraRotation.toInt()}° | T: ${state.nullCamera3DTilt.toInt()}°",
                            color = hudColor,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // CapCut-style Compare / Before & After button at Top-Right of the video preview window
            val showCompareButton = state.activeToolSetting == "Adjustment" ||
                !state.resolveEffectiveAdjustmentsForClip(state.getActiveMainClip() ?: state.mainClips.firstOrNull(), ignoreWhenComparing = false).isNeutral() ||
                !state.getActiveAdjustmentParams().isNeutral() ||
                state.adjustmentClips.isNotEmpty()
            val isCameraHudTopRight = state.hasNullLayer && state.activeToolSetting in listOf("Camera", "Null Layer", "Null Camera", "3D Camera")
            if (showCompareButton && !isCameraHudTopRight && state.activeToolSetting !in listOf("Crop", "Motion Track", "Motion Tracker", "Cutout")) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (state.isComparingAdjustmentOriginal) Color(0xFFA855F7).copy(alpha = 0.92f) else Color.Black.copy(alpha = 0.6f),
                    border = BorderStroke(
                        1.dp,
                        if (state.isComparingAdjustmentOriginal) Color.White else Color.White.copy(alpha = 0.28f)
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .zIndex(90f)
                        .minimumInteractiveComponentSize()
                        .semantics {
                            onClick(label = "Compare Before and After") {
                                state.isComparingAdjustmentOriginal = !state.isComparingAdjustmentOriginal
                                true
                            }
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val wasLatched = state.isComparingAdjustmentOriginal
                                val downTimeMs = System.currentTimeMillis()
                                state.isComparingAdjustmentOriginal = true
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val allUp = event.changes.none { it.pressed }
                                    event.changes.forEach { it.consume() }
                                    if (allUp) break
                                }
                                val heldMs = System.currentTimeMillis() - downTimeMs
                                state.isComparingAdjustmentOriginal = if (wasLatched) {
                                    false
                                } else {
                                    heldMs < 240L
                                }
                            }
                        }
                        .testTag("adjust_compare_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Compare,
                            contentDescription = "Compare Before and After",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        if (state.isComparingAdjustmentOriginal) {
                            Text(
                                text = "ORIGINAL",
                                color = Color.White,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            // Small floating button at the bottom-right corner of the video preview for fullscreen
            // Hidden during Crop / Motion Track so bottom-right corner crop handles receive 100% unobstructed touches
            if (state.activeToolSetting !in listOf("Crop", "Motion Track", "Motion Tracker", "Cutout")) {
                IconButton(
                    onClick = { state.isFullScreenPreviewActive = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .size(28.dp)
                        .testTag("fullscreen_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = "Fullscreen Toggle Button",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Dynamic top status badge: Motion Blur or background Motion Track indicator (0dp layout impact)
            if (state.isMotionBlurProcessing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(trackBorderSelectedColor.copy(alpha = 0.95f), RoundedCornerShape(8.dp))
                        .border(1.dp, trackBorderSelectedColor.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            color = Color.White,
                            strokeWidth = 1.5.dp
                        )
                        Text(
                            text = "⚡ AI Motion Blur Pass... ${state.motionBlurProgress.toInt()}%",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (state.isCutoutBaking &&
                (state.isCutoutMinimizedInBackground || state.activeToolSetting != "Cutout") &&
                state.activeToolSetting != "Crop"
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color(0xFFFACC15).copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                        .clickable {
                            state.isCutoutMinimizedInBackground = false
                            state.activeToolSetting = "Cutout"
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("canvas_bg_cutout_badge"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            color = Color(0xFFFACC15),
                            strokeWidth = 1.5.dp
                        )
                        Text(
                            text = "Cutout ${state.cutoutProcessedFrames}/${state.cutoutTotalFrames.coerceAtLeast(1)}",
                            color = Color(0xFFFACC15),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (state.isChromaBaking &&
                (state.isChromaMinimizedInBackground || state.activeToolSetting !in listOf("Chroma", "Chroma Key", "Green Screen")) &&
                state.activeToolSetting != "Crop"
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color(0xFFA78BFA).copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                        .clickable {
                            state.isChromaMinimizedInBackground = false
                            state.activeToolSetting = "Chroma Key"
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("canvas_bg_chroma_badge"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            color = Color(0xFFA78BFA),
                            strokeWidth = 1.5.dp
                        )
                        Text(
                            text = "Chroma ${state.chromaProcessedFrames}/${state.chromaTotalFrames.coerceAtLeast(1)}",
                            color = Color(0xFFA78BFA),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (state.isTrackingProcessing && state.activeToolSetting != null && state.activeToolSetting !in listOf("Crop", "Motion Track", "Motion Tracker")) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color(0xFF25F4EE).copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .clickable {
                            state.isMotionTrackMinimizedInBackground = false
                            state.activeToolSetting = "Motion Track"
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("canvas_bg_tracking_badge"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            color = Color(0xFF25F4EE),
                            strokeWidth = 1.5.dp
                        )
                        Text(
                            text = "Tracking ${state.motionTrackProgress.toInt()}%",
                            color = Color(0xFF25F4EE),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (state.showMotionBlurSuccessBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color.White, RoundedCornerShape(20.dp))
                        .border(1.5.dp, Color(0xFF10B981), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .background(Color(0xFF10B981), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                        Text(
                            text = "Motion Blur Rendered! ✅",
                            color = Color(0xFF111827),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            // (Crop interactive overlay is rendered inside BoxWithConstraints at zIndex 60 above all layers)

            // Interactive Chroma Key Aim (•) Reticle on Canvas (strictly active only while inside Chroma Key tool)
            val isChromaToolActive = state.activeToolSetting in listOf("Chroma", "Chroma Key", "Green Screen")
            LaunchedEffect(isChromaToolActive) {
                if (!isChromaToolActive && state.isChromaAimActive) {
                    state.isChromaAimActive = false
                }
            }
            if (state.isChromaAimActive && isChromaToolActive) {
                val aimTargetClip = state.getActiveVisualClipForCutoutChroma()
                val targetIsOverlay = aimTargetClip?.trackType == "overlay" ||
                    (aimTargetClip == null && state.selectedTrackType == "overlay")
                val aimTargetUri = aimTargetClip?.uri ?: if (targetIsOverlay) state.overlayMediaUri else state.mainMediaUri
                val aimTargetType = aimTargetClip?.mediaType ?: if (targetIsOverlay) state.overlayMediaType else state.mainMediaType
                val aimTargetTransforms = if (targetIsOverlay) state.computeOverlayTransforms(aimTargetClip?.id) else state.computeMainTransforms(aimTargetClip?.id)
                val aimTargetFlipH = if (targetIsOverlay) state.isOverlayFlippedH else state.isMainFlippedH
                val aimTargetFlipV = if (targetIsOverlay) state.isOverlayFlippedV else state.isMainFlippedV

                var preloadedAimAspect by remember(aimTargetClip?.id, aimTargetUri, aimTargetType) {
                    mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(aimTargetUri, aimTargetType))
                }
                var preloadedAimBitmap by remember(aimTargetClip?.id, aimTargetUri, aimTargetType) {
                    mutableStateOf<Bitmap?>(null)
                }
                LaunchedEffect(aimTargetClip?.id, aimTargetUri, aimTargetType, state.currentTimeSecs) {
                    if (aimTargetUri != null) {
                        if (preloadedAimAspect == null) {
                            preloadedAimAspect = CutoutSegmentationHelper.resolveMediaAspectRatio(context, aimTargetUri, aimTargetType)
                        }
                        preloadedAimBitmap = CutoutSegmentationHelper.getRawPreviewBitmapCached(
                            context = context,
                            uri = aimTargetUri,
                            mediaType = aimTargetType,
                            timestampSecs = state.currentTimeSecs,
                            maxPreviewDim = 540
                        )
                    } else {
                        preloadedAimBitmap = null
                    }
                }

                val latestAimBitmap by rememberUpdatedState(preloadedAimBitmap)
                val latestAimAspect by rememberUpdatedState(preloadedAimAspect)
                val latestIsOverlay by rememberUpdatedState(targetIsOverlay)
                val latestTransforms by rememberUpdatedState(aimTargetTransforms)
                val latestFlipH by rememberUpdatedState(aimTargetFlipH)
                val latestFlipV by rememberUpdatedState(aimTargetFlipV)
                val latestAimClipId by rememberUpdatedState(aimTargetClip?.id)

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val cw = constraints.maxWidth.toFloat().coerceAtLeast(10f)
                    val ch = constraints.maxHeight.toFloat().coerceAtLeast(10f)
                    val dpW = maxWidth.value
                    val dpH = maxHeight.value

                    fun sampleAndBakeAtAimRelease(dropX: Float, dropY: Float) {
                        val isOv = latestIsOverlay
                        val targetTransforms = latestTransforms
                        val targetAspect = latestAimAspect ?: (if (isOv) (9f / 16f) else ratioFloat)
                        val (layerDpW, layerDpH) = if (isOv) {
                            state.computeOverlayDisplayBounds(dpW, dpH, targetAspect)
                        } else {
                            val canvasAspect = cw / ch.coerceAtLeast(1f)
                            if (targetAspect > canvasAspect) {
                                Pair(dpW, dpW / targetAspect)
                            } else {
                                Pair(dpH * targetAspect, dpH)
                            }
                        }
                        val layerPxW = (layerDpW * (cw / dpW.coerceAtLeast(1f))).coerceAtLeast(1f)
                        val layerPxH = (layerDpH * (ch / dpH.coerceAtLeast(1f))).coerceAtLeast(1f)

                        val dx = (dropX - cw / 2f) - targetTransforms.x
                        val dy = (dropY - ch / 2f) - targetTransforms.y
                        val rad = Math.toRadians((-targetTransforms.rotation).toDouble())
                        val cosR = kotlin.math.cos(rad).toFloat()
                        val sinR = kotlin.math.sin(rad).toFloat()
                        val invScale = 1f / targetTransforms.scale.coerceAtLeast(0.05f)
                        val localX = (dx * cosR - dy * sinR) * invScale
                        val localY = (dx * sinR + dy * cosR) * invScale

                        var normX = ((localX + layerPxW / 2f) / layerPxW).coerceIn(0.01f, 0.99f)
                        var normY = ((localY + layerPxH / 2f) / layerPxH).coerceIn(0.01f, 0.99f)
                        if (latestFlipH) normX = 1f - normX
                        if (latestFlipV) normY = 1f - normY

                        val srcBitmap = latestAimBitmap
                        if (srcBitmap != null && !srcBitmap.isRecycled && srcBitmap.width > 0 && srcBitmap.height > 0) {
                            val px = (normX * srcBitmap.width).toInt().coerceIn(0, srcBitmap.width - 1)
                            val py = (normY * srcBitmap.height).toInt().coerceIn(0, srcBitmap.height - 1)
                            val pixel = srcBitmap.getPixel(px, py)
                            state.setActiveLayerChromaCustomColor(Color(pixel))
                        } else {
                            state.setActiveLayerChromaCustomColor(Color(0xFF10B981))
                        }
                        state.setActiveLayerChromaEnabled(true)
                        state.setActiveLayerChromaColor("Custom")
                        state.alertToastMessage = "Color sampled at Aim (•): #${Integer.toHexString(state.chromaCustomColor.toArgb()).uppercase()}"
                        state.showToastNotification = true
                        state.triggerChromaKeyVideoBake(targetClipId = latestAimClipId)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(cw, ch) {
                                val hitRadiusPx = 48.dp.toPx()
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val curAimX = if (state.chromaAimX != 0f) state.chromaAimX else (cw / 2f)
                                    val curAimY = if (state.chromaAimY != 0f) state.chromaAimY else (ch / 2f)
                                    val dxHit = down.position.x - curAimX
                                    val dyHit = down.position.y - curAimY
                                    if (dxHit * dxHit + dyHit * dyHit <= hitRadiusPx * hitRadiusPx) {
                                        down.consume()
                                        var lastX = curAimX.coerceIn(10f, cw - 10f)
                                        var lastY = curAimY.coerceIn(10f, ch - 10f)
                                        var movedEnough = false
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val chg = event.changes.firstOrNull { it.id == down.id }
                                                    ?: event.changes.firstOrNull()
                                                if (chg == null || !chg.pressed) {
                                                    event.changes.forEach { it.consume() }
                                                    break
                                                }
                                                event.changes.forEach { it.consume() }
                                                val nx = chg.position.x.coerceIn(10f, cw - 10f)
                                                val ny = chg.position.y.coerceIn(10f, ch - 10f)
                                                if (!movedEnough) {
                                                    val distFromDown = kotlin.math.hypot(
                                                        chg.position.x - down.position.x,
                                                        chg.position.y - down.position.y
                                                    )
                                                    if (distFromDown >= 4f) {
                                                        movedEnough = true
                                                        state.isChromaAimDragging = true
                                                    }
                                                }
                                                if (movedEnough) {
                                                    lastX = nx
                                                    lastY = ny
                                                    state.chromaAimX = lastX
                                                    state.chromaAimY = lastY
                                                }
                                            }
                                            state.isChromaAimDragging = false
                                            sampleAndBakeAtAimRelease(lastX, lastY)
                                        } finally {
                                            if (state.isChromaAimDragging) {
                                                state.isChromaAimDragging = false
                                            }
                                        }
                                    }
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .offset {
                                    val pxX = if (state.chromaAimX != 0f) state.chromaAimX else (cw / 2f)
                                    val pxY = if (state.chromaAimY != 0f) state.chromaAimY else (ch / 2f)
                                    IntOffset((pxX - 24.dp.toPx()).roundToInt(), (pxY - 24.dp.toPx()).roundToInt())
                                }
                                .size(48.dp)
                                .testTag("chroma_aim_reticle")
                        ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val radius = size.minDimension / 2f - 4.dp.toPx()
                            drawCircle(color = Color.White, radius = radius, style = Stroke(width = 2.dp.toPx()))
                            drawCircle(color = state.chromaCustomColor, radius = radius - 3.dp.toPx(), style = Stroke(width = 2.dp.toPx()))
                            drawCircle(color = Color.White, radius = 5.dp.toPx())
                            drawCircle(color = state.chromaCustomColor, radius = 3.dp.toPx())
                            val crossLen = 6.dp.toPx()
                            drawLine(Color.White, Offset(center.x - radius - crossLen, center.y), Offset(center.x - radius + crossLen, center.y), strokeWidth = 2.dp.toPx())
                            drawLine(Color.White, Offset(center.x + radius - crossLen, center.y), Offset(center.x + radius + crossLen, center.y), strokeWidth = 2.dp.toPx())
                            drawLine(Color.White, Offset(center.x, center.y - radius - crossLen), Offset(center.x, center.y - radius + crossLen), strokeWidth = 2.dp.toPx())
                        }
                        }
                    }
                }
            }

            // Interactive AI Cutout Full-Object Yellow Highlight + Aim Reticle (strictly active only inside Cutout tool)
            val isCutoutToolActive = state.activeToolSetting == "Cutout"
            if (isCutoutToolActive) {
                val cutoutTargetClip = state.getActiveVisualClipForCutoutChroma()
                val cutoutIsOverlay = cutoutTargetClip?.trackType == "overlay" ||
                    (cutoutTargetClip == null && state.selectedTrackType == "overlay")
                val cutoutTargetUri = cutoutTargetClip?.uri ?: if (cutoutIsOverlay) state.overlayMediaUri else state.mainMediaUri
                val cutoutTargetType = cutoutTargetClip?.mediaType ?: if (cutoutIsOverlay) state.overlayMediaType else state.mainMediaType
                val cutoutTransforms = if (cutoutIsOverlay) state.computeOverlayTransforms(cutoutTargetClip?.id) else state.computeMainTransforms(cutoutTargetClip?.id)
                val cutoutFlipH = if (cutoutIsOverlay) state.isOverlayFlippedH else state.isMainFlippedH
                val cutoutFlipV = if (cutoutIsOverlay) state.isOverlayFlippedV else state.isMainFlippedV

                var cutoutAspect by remember(cutoutTargetClip?.id, cutoutTargetUri, cutoutTargetType) {
                    mutableStateOf(CutoutSegmentationHelper.getCachedMediaAspectRatio(cutoutTargetUri, cutoutTargetType))
                }
                LaunchedEffect(cutoutTargetClip?.id, cutoutTargetUri, cutoutTargetType) {
                    if (cutoutTargetUri != null && cutoutAspect == null) {
                        cutoutAspect = CutoutSegmentationHelper.resolveMediaAspectRatio(context, cutoutTargetUri, cutoutTargetType)
                    }
                }

                // Refresh live yellow preview highlight on scrub/clip/mode switch when not actively dragging (debounced on scrub)
                var lastImmediatePreviewKey by remember { mutableStateOf("") }
                LaunchedEffect(
                    cutoutTargetClip?.id,
                    cutoutTargetUri,
                    state.currentTimeSecs,
                    state.aiCutoutTargetMode,
                    state.aiCutoutEngine,
                    state.isCutoutAimDragging,
                    state.isCutoutBaking
                ) {
                    if (!state.isCutoutAimDragging && !state.isCutoutBaking && cutoutTargetClip != null) {
                        val modeKey = "${cutoutTargetClip.id}|$cutoutTargetUri|${state.aiCutoutTargetMode}|${state.aiCutoutEngine}"
                        if (modeKey != lastImmediatePreviewKey) {
                            lastImmediatePreviewKey = modeKey
                        } else {
                            kotlinx.coroutines.delay(90L)
                        }
                        state.detectCutoutPreviewMask()
                    }
                }

                val cutoutCropL = if (cutoutIsOverlay) state.overlayCropLeft else state.cropLeft
                val cutoutCropT = if (cutoutIsOverlay) state.overlayCropTop else state.cropTop
                val cutoutCropR = if (cutoutIsOverlay) state.overlayCropRight else state.cropRight
                val cutoutCropB = if (cutoutIsOverlay) state.overlayCropBottom else state.cropBottom
                val cutoutIsCircle = if (cutoutIsOverlay) state.isOverlayCircleCrop else state.isCircleCrop

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val cw = constraints.maxWidth.toFloat().coerceAtLeast(10f)
                    val ch = constraints.maxHeight.toFloat().coerceAtLeast(10f)
                    val dpW = maxWidth.value
                    val dpH = maxHeight.value
                    val highlightAspect = state.cutoutPreviewMaskBitmap?.takeIf { !it.isRecycled && it.height > 0 }?.let {
                        it.width.toFloat() / it.height.toFloat()
                    }
                    val resolvedAspect = cutoutAspect ?: highlightAspect ?: (if (cutoutIsOverlay) (9f / 16f) else ratioFloat)
                    val (layerDpW, layerDpH) = if (cutoutIsOverlay) {
                        state.computeOverlayDisplayBounds(dpW, dpH, resolvedAspect)
                    } else {
                        val canvasAspect = cw / ch.coerceAtLeast(1f)
                        if (resolvedAspect > canvasAspect) {
                            Pair(dpW, dpW / resolvedAspect)
                        } else {
                            Pair(dpH * resolvedAspect, dpH)
                        }
                    }
                    val layerPxW = (layerDpW * (cw / dpW.coerceAtLeast(1f))).coerceAtLeast(1f)
                    val layerPxH = (layerDpH * (ch / dpH.coerceAtLeast(1f))).coerceAtLeast(1f)

                    // Render Full Yellow Object Highlight Bitmap aligned with target layer
                    val highlightBmp = state.cutoutPreviewMaskBitmap
                    if (highlightBmp != null && !highlightBmp.isRecycled &&
                        (cutoutTargetClip == null || state.cutoutPreviewClipId == cutoutTargetClip.id) &&
                        !state.isCutoutBaking
                    ) {
                        Box(
                            modifier = Modifier
                                .size(layerDpW.dp, layerDpH.dp)
                                .align(Alignment.Center)
                                .offset {
                                    IntOffset(cutoutTransforms.x.roundToInt(), cutoutTransforms.y.roundToInt())
                                }
                                .graphicsLayer {
                                    scaleX = cutoutTransforms.scale * (if (cutoutFlipH) -1f else 1f)
                                    scaleY = cutoutTransforms.scale * (if (cutoutFlipV) -1f else 1f)
                                    rotationZ = cutoutTransforms.rotation
                                    transformOrigin = TransformOrigin.Center
                                }
                        ) {
                            Image(
                                bitmap = highlightBmp.asImageBitmap(),
                                contentDescription = "Highlighted Cutout Object",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("cutout_yellow_highlight_overlay"),
                                contentScale = ContentScale.Fit
                            )
                        }
                    }

                    // Interactive Object Tap (Object mode), Aim Reticle (Body mode) & Custom Pins (Custom mode)
                    val isCustomCutout = state.aiCutoutTargetMode == "Custom"
                    val isBodyCutout = state.aiCutoutTargetMode == "Body"
                    val isObjectCutout = state.aiCutoutTargetMode == "Object"
                    val showCutoutInteractionOverlay = (isCustomCutout || isBodyCutout || isObjectCutout) && !state.isCutoutBaking
                    if (showCutoutInteractionOverlay) {
                        val haptic = LocalHapticFeedback.current
                        val latestTransforms by rememberUpdatedState(cutoutTransforms)
                        val latestFlipH by rememberUpdatedState(cutoutFlipH)
                        val latestFlipV by rememberUpdatedState(cutoutFlipV)
                        val latestLayerPxW by rememberUpdatedState(layerPxW)
                        val latestLayerPxH by rememberUpdatedState(layerPxH)
                        val latestCustomPoints by rememberUpdatedState(state.aiCutoutCustomPoints)
                        val latestCropL by rememberUpdatedState(cutoutCropL)
                        val latestCropT by rememberUpdatedState(cutoutCropT)
                        val latestCropR by rememberUpdatedState(cutoutCropR)
                        val latestCropB by rememberUpdatedState(cutoutCropB)
                        val latestIsCircle by rememberUpdatedState(cutoutIsCircle)

                        fun anchorToCanvas(normX: Float, normY: Float): Offset {
                            return mapCutoutNormalizedToCanvas(
                                normX = normX,
                                normY = normY,
                                canvasW = cw,
                                canvasH = ch,
                                layerPxW = latestLayerPxW,
                                layerPxH = latestLayerPxH,
                                tx = latestTransforms.x,
                                ty = latestTransforms.y,
                                scale = latestTransforms.scale,
                                rotationDeg = latestTransforms.rotation,
                                flipH = latestFlipH,
                                flipV = latestFlipV
                            )
                        }

                        fun canvasToAnchor(dropX: Float, dropY: Float): Pair<Float, Float> {
                            return mapCutoutCanvasPointToNormalized(
                                dropX = dropX,
                                dropY = dropY,
                                canvasW = cw,
                                canvasH = ch,
                                layerPxW = latestLayerPxW,
                                layerPxH = latestLayerPxH,
                                tx = latestTransforms.x,
                                ty = latestTransforms.y,
                                scale = latestTransforms.scale,
                                rotationDeg = latestTransforms.rotation,
                                flipH = latestFlipH,
                                flipV = latestFlipV,
                                cropLeftPct = latestCropL,
                                cropTopPct = latestCropT,
                                cropRightPct = latestCropR,
                                cropBottomPct = latestCropB,
                                isCircleCrop = latestIsCircle
                            )
                        }

                        var dragCanvasPos by remember { mutableStateOf<Offset?>(null) }
                        val reticleCanvasPos = dragCanvasPos ?: anchorToCanvas(state.aiCutoutAnchorX, state.aiCutoutAnchorY)
                        val customPins = if (isCustomCutout) state.aiCutoutCustomPoints else emptyList()

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(cw, ch, cutoutTargetClip?.id, state.aiCutoutTargetMode) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        val startTimeMs = System.currentTimeMillis()
                                        var lastPos = Offset(
                                            down.position.x.coerceIn(12f, cw - 12f),
                                            down.position.y.coerceIn(12f, ch - 12f)
                                        )
                                        val pinTapHitPx = with(density) { 24.dp.toPx() }
                                        val draggedPinId = if (isCustomCutout) {
                                            latestCustomPoints.firstOrNull { pin ->
                                                val pinOffset = anchorToCanvas(pin.normX, pin.normY)
                                                kotlin.math.hypot(
                                                    lastPos.x - pinOffset.x,
                                                    lastPos.y - pinOffset.y
                                                ) <= pinTapHitPx
                                            }?.id
                                        } else null
                                        var moved = false
                                        var longPressTriggered = false
                                        var lastLiveUpdateMs = 0L
                                        val dragSlopPx = 10f
                                        val longPressTimeoutMs = 380L
                                        try {
                                            while (true) {
                                                val elapsed = System.currentTimeMillis() - startTimeMs
                                                val waitMs = if (!moved && !longPressTriggered && isCustomCutout) {
                                                    (longPressTimeoutMs - elapsed).coerceAtLeast(1L)
                                                } else {
                                                    Long.MAX_VALUE
                                                }
                                                val event = if (waitMs < Long.MAX_VALUE) {
                                                    withTimeoutOrNull(waitMs) { awaitPointerEvent() }
                                                } else {
                                                    awaitPointerEvent()
                                                }
                                                if (event == null) {
                                                    if (!moved && !longPressTriggered && isCustomCutout) {
                                                        longPressTriggered = true
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        val (negX, negY) = canvasToAnchor(lastPos.x, lastPos.y)
                                                        state.addCustomCutoutPoint(negX, negY, isPositive = false)
                                                    }
                                                    continue
                                                }
                                                val chg = event.changes.firstOrNull { it.id == down.id }
                                                    ?: event.changes.firstOrNull()
                                                if (chg == null || !chg.pressed) {
                                                    event.changes.forEach { it.consume() }
                                                    break
                                                }
                                                event.changes.forEach { it.consume() }
                                                val nx = chg.position.x.coerceIn(12f, cw - 12f)
                                                val ny = chg.position.y.coerceIn(12f, ch - 12f)
                                                if (!moved && !longPressTriggered) {
                                                    val dist = kotlin.math.hypot(
                                                        chg.position.x - down.position.x,
                                                        chg.position.y - down.position.y
                                                    )
                                                    if (dist >= dragSlopPx) {
                                                        moved = true
                                                        if (!isCustomCutout || draggedPinId != null) {
                                                            state.isCutoutAimDragging = true
                                                        }
                                                    }
                                                }
                                                lastPos = Offset(nx, ny)
                                                if (moved && !longPressTriggered && (!isCustomCutout || draggedPinId != null)) {
                                                    dragCanvasPos = lastPos
                                                }
                                                val nowMs = System.currentTimeMillis()
                                                if (moved && !longPressTriggered && nowMs - lastLiveUpdateMs >= 160L) {
                                                    lastLiveUpdateMs = nowMs
                                                    val (liveX, liveY) = canvasToAnchor(nx, ny)
                                                    if (isCustomCutout) {
                                                        if (draggedPinId != null) {
                                                            state.moveCustomCutoutPoint(draggedPinId, liveX, liveY)
                                                        }
                                                    } else {
                                                        state.updateCutoutAnchorAndDetect(liveX, liveY)
                                                    }
                                                }
                                            }
                                            state.isCutoutAimDragging = false
                                            dragCanvasPos = null
                                            if (!longPressTriggered) {
                                                if (isCustomCutout) {
                                                    if (!moved) {
                                                        val hitPin = latestCustomPoints.firstOrNull { pin ->
                                                            val pinOffset = anchorToCanvas(pin.normX, pin.normY)
                                                            kotlin.math.hypot(
                                                                lastPos.x - pinOffset.x,
                                                                lastPos.y - pinOffset.y
                                                            ) <= pinTapHitPx
                                                        }
                                                        if (hitPin != null) {
                                                            state.removeCustomCutoutPoint(hitPin.id)
                                                        } else {
                                                            val (posX, posY) = canvasToAnchor(lastPos.x, lastPos.y)
                                                            state.addCustomCutoutPoint(posX, posY, isPositive = true)
                                                        }
                                                    } else if (draggedPinId != null) {
                                                        val (normX, normY) = canvasToAnchor(lastPos.x, lastPos.y)
                                                        state.moveCustomCutoutPoint(draggedPinId, normX, normY)
                                                    }
                                                } else {
                                                    val (normX, normY) = canvasToAnchor(lastPos.x, lastPos.y)
                                                    state.updateCutoutAnchorAndDetect(normX, normY)
                                                }
                                            }
                                        } finally {
                                            if (state.isCutoutAimDragging) {
                                                state.isCutoutAimDragging = false
                                            }
                                            dragCanvasPos = null
                                        }
                                    }
                                }
                        ) {
                            // Selection Pins (+ positive green / - negative red) inside preview (Custom mode only)
                            customPins.forEach { pt ->
                                val pinPos = anchorToCanvas(pt.normX, pt.normY)
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (pinPos.x - 11.dp.toPx()).roundToInt(),
                                                (pinPos.y - 11.dp.toPx()).roundToInt()
                                            )
                                        }
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(if (pt.isPositive) Color(0xFF10B981) else Color(0xFFEF4444))
                                        .border(1.5.dp, Color.White, CircleShape)
                                        .testTag("cutout_pin_${pt.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (pt.isPositive) "+${pt.objectId}" else "-",
                                        color = Color.White,
                                        fontSize = if (pt.isPositive && pt.objectId >= 10) 8.sp else 9.5.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }

                            // Crisp tap indicator dot in Object mode (never renders crosshair reticle)
                            if (isObjectCutout) {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (reticleCanvasPos.x - 8.dp.toPx()).roundToInt(),
                                                (reticleCanvasPos.y - 8.dp.toPx()).roundToInt()
                                            )
                                        }
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFFACC15).copy(alpha = 0.85f))
                                        .border(1.5.dp, Color.White, CircleShape)
                                        .testTag("cutout_object_tap_dot")
                                )
                            }

                            // Aiming crosshair reticle is strictly shown in Body mode only (never in Object or Custom mode)
                            if (isBodyCutout) {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (reticleCanvasPos.x - 24.dp.toPx()).roundToInt(),
                                                (reticleCanvasPos.y - 24.dp.toPx()).roundToInt()
                                            )
                                        }
                                        .size(48.dp)
                                        .testTag("cutout_aim_reticle")
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val c = Offset(size.width / 2f, size.height / 2f)
                                        val r = size.minDimension / 2f - 4.dp.toPx()
                                        val gold = Color(0xFFFACC15)
                                        drawCircle(color = Color.Black.copy(alpha = 0.6f), radius = r + 1.5.dp.toPx(), style = Stroke(width = 3.dp.toPx()))
                                        drawCircle(color = gold, radius = r, style = Stroke(width = 2.dp.toPx()))
                                        drawCircle(color = Color.White, radius = 5.dp.toPx())
                                        drawCircle(color = gold, radius = 3.dp.toPx())
                                        val crossLen = 6.dp.toPx()
                                        drawLine(gold, Offset(c.x - r - crossLen, c.y), Offset(c.x - r + crossLen, c.y), strokeWidth = 2.dp.toPx())
                                        drawLine(gold, Offset(c.x + r - crossLen, c.y), Offset(c.x + r + crossLen, c.y), strokeWidth = 2.dp.toPx())
                                        drawLine(gold, Offset(c.x, c.y - r - crossLen), Offset(c.x, c.y - r + crossLen), strokeWidth = 2.dp.toPx())
                                        drawLine(gold, Offset(c.x, c.y + r - crossLen), Offset(c.x, c.y + r + crossLen), strokeWidth = 2.dp.toPx())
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

internal fun mapCutoutNormalizedToCanvas(
    normX: Float,
    normY: Float,
    canvasW: Float,
    canvasH: Float,
    layerPxW: Float,
    layerPxH: Float,
    tx: Float,
    ty: Float,
    scale: Float,
    rotationDeg: Float,
    flipH: Boolean,
    flipV: Boolean
): Offset {
    val ux = if (flipH) 1f - normX else normX
    val uy = if (flipV) 1f - normY else normY
    val lx = (ux - 0.5f) * layerPxW * scale
    val ly = (uy - 0.5f) * layerPxH * scale
    val rad = Math.toRadians(rotationDeg.toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val rx = lx * cosR - ly * sinR
    val ry = lx * sinR + ly * cosR
    return Offset(
        x = (canvasW / 2f + tx + rx).coerceIn(12f, canvasW - 12f),
        y = (canvasH / 2f + ty + ry).coerceIn(12f, canvasH - 12f)
    )
}

internal fun mapCutoutCanvasPointToNormalized(
    dropX: Float,
    dropY: Float,
    canvasW: Float,
    canvasH: Float,
    layerPxW: Float,
    layerPxH: Float,
    tx: Float,
    ty: Float,
    scale: Float,
    rotationDeg: Float,
    flipH: Boolean,
    flipV: Boolean,
    cropLeftPct: Float = 0f,
    cropTopPct: Float = 0f,
    cropRightPct: Float = 100f,
    cropBottomPct: Float = 100f,
    isCircleCrop: Boolean = false
): Pair<Float, Float> {
    val dx = (dropX - canvasW / 2f) - tx
    val dy = (dropY - canvasH / 2f) - ty
    val rad = Math.toRadians((-rotationDeg).toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val invScale = 1f / scale.coerceAtLeast(0.05f)
    val localX = (dx * cosR - dy * sinR) * invScale
    val localY = (dx * sinR + dy * cosR) * invScale
    var normX = ((localX + layerPxW / 2f) / layerPxW).coerceIn(0.01f, 0.99f)
    var normY = ((localY + layerPxH / 2f) / layerPxH).coerceIn(0.01f, 0.99f)
    if (flipH) normX = 1f - normX
    if (flipV) normY = 1f - normY
    if (!isCircleCrop) {
        val cL = (cropLeftPct / 100f).coerceIn(0.01f, 0.98f)
        val cR = (cropRightPct / 100f).coerceIn(cL + 0.01f, 0.99f)
        val cT = (cropTopPct / 100f).coerceIn(0.01f, 0.98f)
        val cB = (cropBottomPct / 100f).coerceIn(cT + 0.01f, 0.99f)
        normX = normX.coerceIn(cL, cR)
        normY = normY.coerceIn(cT, cB)
    }
    return normX to normY
}
