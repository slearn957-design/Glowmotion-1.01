package com.example.utils

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight optical-flow keyframe propagation + temporal EMA smoothing helper for fast mobile video cutout.
 *
 * Instead of running heavy SAM 3.1 vision encoding + decoding on every frame:
 *  - Computes compact 96px grayscale luma descriptors (< 0.2ms/frame).
 *  - Estimates per-block local motion vectors `(dx, dy)` between consecutive frames (`±6` grid search).
 *  - Warps the previous probability mask forward cleanly and runs fast edge-guided matting refinement
 *    so hair/clothing boundaries stay locked without re-running SAM on inter-frames.
 *  - Applies Temporal EMA smoothing (`mask = 0.6 * prevWarped + 0.4 * curr`) to eliminate mask flicker.
 */
object CutoutOpticalFlowTracker {

    const val KEYFRAME_INTERVAL = 12
    const val SUDDEN_MOTION_THRESHOLD = 0.28f // minMotion(0.08) * 3.5 from v5 KeyframeScheduler

    data class LumaFrame(
        val width: Int,
        val height: Int,
        val luma: FloatArray // normalized 0..1
    )

    data class FlowField(
        val blocksX: Int,
        val blocksY: Int,
        val dxPerBlock: FloatArray, // normalized to prob grid coordinates later via block fraction
        val dyPerBlock: FloatArray,
        val meanSad: Float
    )

    data class ForegroundMotionStats(
        val fgLumaDiff: Float,
        val fgMaxShiftNorm: Float,
        val fgMeanShiftNorm: Float,
        val fgBlockCount: Int
    )

    private val compactLumaPixelsThreadLocal = ThreadLocal<IntArray?>()

    /**
     * Downsamples [bitmap] into a fast compact grayscale luma frame (max long edge 128px).
     */
    fun extractCompactLuma(bitmap: Bitmap, maxLongSide: Int = 128): LumaFrame {
        val sw = bitmap.width.coerceAtLeast(1)
        val sh = bitmap.height.coerceAtLeast(1)
        val longSide = max(sw, sh)
        val scale = if (longSide > maxLongSide) maxLongSide.toFloat() / longSide.toFloat() else 1f
        val dw = (sw * scale).roundToInt().coerceIn(8, sw)
        val dh = (sh * scale).roundToInt().coerceIn(8, sh)
        val out = FloatArray(dw * dh)
        val srcTotal = sw * sh
        if (srcTotal <= 640 * 640) {
            // Single bulk JNI pixel copy (~40x faster than dw * dh individual getPixel calls)
            val fullPx = compactLumaPixelsThreadLocal.get()?.takeIf { it.size >= srcTotal }
                ?: IntArray(srcTotal).also { compactLumaPixelsThreadLocal.set(it) }
            bitmap.getPixels(fullPx, 0, sw, 0, 0, sw, sh)
            val stepX = sw.toFloat() / dw.toFloat()
            val stepY = sh.toFloat() / dh.toFloat()
            val sxLut = IntArray(dw) { x -> min(sw - 1, ((x + 0.5f) * stepX).toInt()) }
            for (y in 0 until dh) {
                val sy = min(sh - 1, ((y + 0.5f) * stepY).toInt())
                val sRow = sy * sw
                val rowOff = y * dw
                for (x in 0 until dw) {
                    val c = fullPx[sRow + sxLut[x]]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    out[rowOff + x] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                }
            }
        } else {
            val rowPx = compactLumaPixelsThreadLocal.get()?.takeIf { it.size >= sw }
                ?: IntArray(sw).also { compactLumaPixelsThreadLocal.set(it) }
            val stepX = sw.toFloat() / dw.toFloat()
            val stepY = sh.toFloat() / dh.toFloat()
            val sxLut = IntArray(dw) { x -> min(sw - 1, ((x + 0.5f) * stepX).toInt()) }
            for (y in 0 until dh) {
                val sy = min(sh - 1, ((y + 0.5f) * stepY).toInt())
                bitmap.getPixels(rowPx, 0, sw, 0, sy, sw, 1)
                val rowOff = y * dw
                for (x in 0 until dw) {
                    val c = rowPx[sxLut[x]]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    out[rowOff + x] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                }
            }
        }
        return LumaFrame(dw, dh, out)
    }

    /**
     * Computes coarse block-matching optical flow (`dx, dy` in normalized `[0..1]` image coordinates)
     * mapping pixels in [curr] back to [prev] so previous masks warp forward cleanly.
     */
    fun estimateBlockFlow(
        prev: LumaFrame,
        curr: LumaFrame,
        blockSize: Int = 8,
        searchRadius: Int = 8
    ): FlowField {
        val w = curr.width
        val h = curr.height
        if (prev.width != w || prev.height != h || w < blockSize || h < blockSize) {
            return FlowField(1, 1, FloatArray(1), FloatArray(1), 1f)
        }
        val bxCount = max(1, w / blockSize)
        val byCount = max(1, h / blockSize)
        val dxArr = FloatArray(bxCount * byCount)
        val dyArr = FloatArray(bxCount * byCount)
        val contrastArr = FloatArray(bxCount * byCount)
        val bestSadArr = FloatArray(bxCount * byCount)
        var sadSum = 0f

        for (by in 0 until byCount) {
            val yStart = by * blockSize
            val yEnd = min(h, yStart + blockSize)
            for (bx in 0 until bxCount) {
                val xStart = bx * blockSize
                val xEnd = min(w, xStart + blockSize)

                var minLum = 1f
                var maxLum = 0f
                var cy = yStart
                while (cy < yEnd) {
                    val cRow = cy * w
                    var cx = xStart
                    while (cx < xEnd) {
                        val v = curr.luma[cRow + cx]
                        if (v < minLum) minLum = v
                        if (v > maxLum) maxLum = v
                        cx += 2
                    }
                    cy += 2
                }

                var bestDx = 0
                var bestDy = 0
                var bestSad = Float.MAX_VALUE

                for (dy in -searchRadius..searchRadius) {
                    for (dx in -searchRadius..searchRadius) {
                        var sad = 0f
                        var cnt = 0
                        var y = yStart
                        while (y < yEnd) {
                            val py = (y - dy).coerceIn(0, h - 1)
                            val cRow = y * w
                            val pRow = py * w
                            var x = xStart
                            while (x < xEnd) {
                                val px = (x - dx).coerceIn(0, w - 1)
                                sad += abs(curr.luma[cRow + x] - prev.luma[pRow + px])
                                cnt++
                                x += 2
                            }
                            y += 2
                        }
                        val normSad = if (cnt > 0) sad / cnt else 1f
                        // Slight zero-motion tie-breaker prevents jitter on static textures
                        val regSad = normSad + (abs(dx) + abs(dy)) * 0.0012f
                        if (regSad < bestSad) {
                            bestSad = regSad
                            bestDx = dx
                            bestDy = dy
                        }
                    }
                }
                val idx = by * bxCount + bx
                dxArr[idx] = bestDx.toFloat() / w.toFloat()
                dyArr[idx] = bestDy.toFloat() / h.toFloat()
                contrastArr[idx] = maxLum - minLum
                bestSadArr[idx] = bestSad
                sadSum += bestSad
            }
        }

        // Propagate confident edge motion into flat interior blocks (prevents splitting uniform moving objects)
        val outDx = dxArr.copyOf()
        val outDy = dyArr.copyOf()
        for (pass in 0 until 2) {
            for (by in 0 until byCount) {
                val yStart = by * blockSize
                val yEnd = min(h, yStart + blockSize)
                for (bx in 0 until bxCount) {
                    val idx = by * bxCount + bx
                    if (contrastArr[idx] >= 0.05f || outDx[idx] != 0f || outDy[idx] != 0f || bestSadArr[idx] > 0.025f) continue
                    val xStart = bx * blockSize
                    val xEnd = min(w, xStart + blockSize)
                    var sumNdx = 0f
                    var sumNdy = 0f
                    var nCnt = 0
                    val neighbors = intArrayOf(
                        if (bx > 0) idx - 1 else -1,
                        if (bx + 1 < bxCount) idx + 1 else -1,
                        if (by > 0) idx - bxCount else -1,
                        if (by + 1 < byCount) idx + bxCount else -1
                    )
                    for (nIdx in neighbors) {
                        if (nIdx >= 0 && (outDx[nIdx] != 0f || outDy[nIdx] != 0f) && contrastArr[nIdx] >= 0.03f) {
                            sumNdx += outDx[nIdx]
                            sumNdy += outDy[nIdx]
                            nCnt++
                        }
                    }
                    if (nCnt > 0) {
                        val candDx = (sumNdx / nCnt.toFloat())
                        val candDy = (sumNdy / nCnt.toFloat())
                        val pdx = (candDx * w).roundToInt()
                        val pdy = (candDy * h).roundToInt()
                        if (pdx != 0 || pdy != 0) {
                            var sad = 0f
                            var cnt = 0
                            var y = yStart
                            while (y < yEnd) {
                                val py = (y - pdy).coerceIn(0, h - 1)
                                val cRow = y * w
                                val pRow = py * w
                                var x = xStart
                                while (x < xEnd) {
                                    val px = (x - pdx).coerceIn(0, w - 1)
                                    sad += abs(curr.luma[cRow + x] - prev.luma[pRow + px])
                                    cnt++
                                    x += 2
                                }
                                y += 2
                            }
                            if (cnt > 0 && (sad / cnt) <= 0.03f) {
                                outDx[idx] = candDx
                                outDy[idx] = candDy
                                contrastArr[idx] = 0.035f
                            }
                        }
                    }
                }
            }
        }
        return FlowField(
            blocksX = bxCount,
            blocksY = byCount,
            dxPerBlock = outDx,
            dyPerBlock = outDy,
            meanSad = sadSum / max(1, bxCount * byCount).toFloat()
        )
    }

    /**
     * Warps [prevMask] (`w x h`, values `0..1`) forward into the current frame using [flow].
     */
    fun warpFloatMask(
        prevMask: FloatArray,
        w: Int,
        h: Int,
        flow: FlowField
    ): FloatArray {
        val len = w * h
        if (prevMask.size < len || w <= 1 || h <= 1) return prevMask.copyOf()
        val out = FloatArray(len)
        val bxMax = flow.blocksX - 1
        val byMax = flow.blocksY - 1

        for (y in 0 until h) {
            val ny = y.toFloat() / h.toFloat()
            val by = (ny * flow.blocksY).toInt().coerceIn(0, byMax)
            val bRow = by * flow.blocksX
            val outRow = y * w
            for (x in 0 until w) {
                val nx = x.toFloat() / w.toFloat()
                val bx = (nx * flow.blocksX).toInt().coerceIn(0, bxMax)
                val bIdx = bRow + bx
                val srcX = ((nx - flow.dxPerBlock[bIdx]) * (w - 1)).coerceIn(0f, (w - 1).toFloat())
                val srcY = ((ny - flow.dyPerBlock[bIdx]) * (h - 1)).coerceIn(0f, (h - 1).toFloat())

                val x0 = srcX.toInt()
                val y0 = srcY.toInt()
                val x1 = min(w - 1, x0 + 1)
                val y1 = min(h - 1, y0 + 1)
                val fx = srcX - x0
                val fy = srcY - y0

                val p00 = prevMask[y0 * w + x0]
                val p10 = prevMask[y0 * w + x1]
                val p01 = prevMask[y1 * w + x0]
                val p11 = prevMask[y1 * w + x1]
                val top = p00 + (p10 - p00) * fx
                val bot = p01 + (p11 - p01) * fx
                out[outRow + x] = (top + (bot - top) * fy).coerceIn(0f, 1f)
            }
        }
        return out
    }

    /**
     * Warps an 8-bit alpha mask (`0..255` ByteArray) forward using [flow].
     */
    fun warpByteAlphaMask(
        prevAlpha: ByteArray,
        w: Int,
        h: Int,
        flow: FlowField
    ): ByteArray {
        val len = w * h
        if (prevAlpha.size < len || w <= 1 || h <= 1) return prevAlpha.copyOf()
        val out = ByteArray(len)
        val bxMax = flow.blocksX - 1
        val byMax = flow.blocksY - 1

        for (y in 0 until h) {
            val ny = y.toFloat() / h.toFloat()
            val by = (ny * flow.blocksY).toInt().coerceIn(0, byMax)
            val bRow = by * flow.blocksX
            val outRow = y * w
            for (x in 0 until w) {
                val nx = x.toFloat() / w.toFloat()
                val bx = (nx * flow.blocksX).toInt().coerceIn(0, bxMax)
                val bIdx = bRow + bx
                val srcX = ((nx - flow.dxPerBlock[bIdx]) * (w - 1)).coerceIn(0f, (w - 1).toFloat())
                val srcY = ((ny - flow.dyPerBlock[bIdx]) * (h - 1)).coerceIn(0f, (h - 1).toFloat())

                val x0 = srcX.toInt()
                val y0 = srcY.toInt()
                val x1 = min(w - 1, x0 + 1)
                val y1 = min(h - 1, y0 + 1)
                val fx = srcX - x0
                val fy = srcY - y0

                val p00 = prevAlpha[y0 * w + x0].toInt() and 0xFF
                val p10 = prevAlpha[y0 * w + x1].toInt() and 0xFF
                val p01 = prevAlpha[y1 * w + x0].toInt() and 0xFF
                val p11 = prevAlpha[y1 * w + x1].toInt() and 0xFF
                val top = p00 + (p10 - p00) * fx
                val bot = p01 + (p11 - p01) * fx
                out[outRow + x] = (top + (bot - top) * fy).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    /**
     * Temporal EMA smoothing (`mask = 0.6 * prevWarped + 0.4 * curr`) to eliminate frame-to-frame
     * edge flicker in video sequences while guarding against sudden scene cuts.
     */
    fun applyTemporalEmaFloat(
        prevWarped: FloatArray?,
        curr: FloatArray,
        prevWeight: Float = 0.6f,
        sceneCutThreshold: Float = 0.45f
    ): FloatArray {
        if (prevWarped == null || prevWarped.size != curr.size || curr.isEmpty()) return curr
        val pw = prevWeight.coerceIn(0f, 0.85f)
        val cw = 1f - pw
        // Detect extreme jump/scene-cut where prev & curr disagree across > 45% of pixels
        var diffPixels = 0
        val step = max(1, curr.size / 1024)
        var samples = 0
        var i = 0
        while (i < curr.size) {
            if (abs(prevWarped[i] - curr[i]) > 0.55f) diffPixels++
            samples++
            i += step
        }
        if (samples > 0 && diffPixels.toFloat() / samples.toFloat() > sceneCutThreshold) {
            return curr
        }
        val out = FloatArray(curr.size)
        for (idx in curr.indices) {
            val blended = prevWarped[idx] * pw + curr[idx] * cw
            out[idx] = when {
                blended <= 0.02f -> 0f
                blended >= 0.98f -> 1f
                else -> blended
            }
        }
        return out
    }

    /**
     * Temporal EMA smoothing for 8-bit `ByteArray` alpha masks (`0.6 * prev + 0.4 * curr`).
     */
    fun applyTemporalEmaBytes(
        prevWarped: ByteArray?,
        curr: ByteArray,
        prevWeight: Float = 0.6f,
        sceneCutThreshold: Float = 0.45f
    ): ByteArray {
        if (prevWarped == null || prevWarped.size != curr.size || curr.isEmpty()) return curr
        val pw = prevWeight.coerceIn(0f, 0.85f)
        val cw = 1f - pw
        var diffPixels = 0
        val step = max(1, curr.size / 1024)
        var samples = 0
        var i = 0
        while (i < curr.size) {
            val a0 = prevWarped[i].toInt() and 0xFF
            val a1 = curr[i].toInt() and 0xFF
            if (abs(a0 - a1) > 140) diffPixels++
            samples++
            i += step
        }
        if (samples > 0 && diffPixels.toFloat() / samples.toFloat() > sceneCutThreshold) {
            return curr
        }
        val out = ByteArray(curr.size)
        for (idx in curr.indices) {
            val a0 = prevWarped[idx].toInt() and 0xFF
            val a1 = curr[idx].toInt() and 0xFF
            if (a0 == a1) {
                out[idx] = curr[idx]
            } else {
                val b = (a0 * pw + a1 * cw).roundToInt().coerceIn(0, 255)
                out[idx] = when {
                    b <= 4 -> 0
                    b >= 251 -> 255.toByte()
                    else -> b.toByte()
                }
            }
        }
        return out
    }

    /**
     * Port of glow-cutout-v5 KeyframeScheduler.estimateMotion():
     * Computes mean normalized per-pixel luminance change between [prev] and [curr] in [0..1].
     */
    fun estimateNormalizedMotion(prev: LumaFrame, curr: LumaFrame): Float {
        if (prev.width != curr.width || prev.height != curr.height || curr.luma.isEmpty()) return 1f
        var diff = 0f
        val n = curr.luma.size
        for (i in 0 until n) {
            diff += abs(curr.luma[i] - prev.luma[i])
        }
        return diff / n.toFloat()
    }

    /**
     * Computes `0.6 * prev + 0.4 * curr` centroid-smooth probability mask for inter-frame keyframe skipping:
     * warps [prevProb] via optical flow and runs cleanMask + Fast Guided Filter + Erode + Feather against [currBitmap].
     */
    fun propagateAndRefineFrameMask(
        prevLuma: LumaFrame,
        prevProb: FloatArray,
        currBitmap: Bitmap,
        featherRadius: Float = 0f,
        hairProbs: FloatArray? = null
    ): Pair<FloatArray, Boolean> {
        val currLuma = extractCompactLuma(currBitmap, maxLongSide = max(prevLuma.width, prevLuma.height))
        val motion = estimateNormalizedMotion(prevLuma, currLuma)
        if (motion > SUDDEN_MOTION_THRESHOLD) {
            return prevProb.copyOf() to false
        }
        val flow = estimateBlockFlow(prevLuma, currLuma)
        // High SAD indicates scene cut, occlusion, or rapid unmodelled motion -> trigger SAM keyframe!
        val highConfidence = flow.meanSad <= 0.14f
        val w = currBitmap.width.coerceAtLeast(1)
        val h = currBitmap.height.coerceAtLeast(1)
        val warped = warpFloatMask(prevProb, w, h, flow)
        if (!highConfidence) {
            return warped to false
        }
        val len = w * h
        val srcPx = IntArray(len)
        currBitmap.getPixels(srcPx, 0, w, 0, 0, w, h)
        val refined = FloatArray(len)
        HighResCutoutMatting.refineBoundaryProbabilities(
            prob = warped,
            srcPixels = srcPx,
            outProb = refined,
            w = w,
            h = h,
            hairProb = hairProbs,
            featherRadius = featherRadius
        )
        return refined to true
    }

    private fun sampleFlowAt(flow: FlowField, nx: Float, ny: Float): Pair<Float, Float> {
        val bxF = (nx.coerceIn(0f, 0.9999f) * flow.blocksX - 0.5f).coerceIn(0f, (flow.blocksX - 1).toFloat())
        val byF = (ny.coerceIn(0f, 0.9999f) * flow.blocksY - 0.5f).coerceIn(0f, (flow.blocksY - 1).toFloat())
        val bx0 = bxF.toInt()
        val by0 = byF.toInt()
        val bx1 = min(flow.blocksX - 1, bx0 + 1)
        val by1 = min(flow.blocksY - 1, by0 + 1)
        val fx = bxF - bx0
        val fy = byF - by0
        val i00 = by0 * flow.blocksX + bx0
        val i10 = by0 * flow.blocksX + bx1
        val i01 = by1 * flow.blocksX + bx0
        val i11 = by1 * flow.blocksX + bx1
        val dxTop = flow.dxPerBlock[i00] + (flow.dxPerBlock[i10] - flow.dxPerBlock[i00]) * fx
        val dxBot = flow.dxPerBlock[i01] + (flow.dxPerBlock[i11] - flow.dxPerBlock[i01]) * fx
        val dyTop = flow.dyPerBlock[i00] + (flow.dyPerBlock[i10] - flow.dyPerBlock[i00]) * fx
        val dyBot = flow.dyPerBlock[i01] + (flow.dyPerBlock[i11] - flow.dyPerBlock[i01]) * fx
        return (dxTop + (dxBot - dxTop) * fy) to (dyTop + (dyBot - dyTop) * fy)
    }

    /**
     * Composes sequential block-flow steps using backward-coordinate advection (`p_mid = p_t - step(p_t)`,
     * `total = step(p_t) + accum(p_mid)`) so masks smoothly track objects moving across grid blocks.
     */
    fun composeBlockFlows(accumulated: FlowField?, step: FlowField): FlowField {
        if (accumulated == null ||
            accumulated.blocksX != step.blocksX ||
            accumulated.blocksY != step.blocksY ||
            accumulated.dxPerBlock.size != step.dxPerBlock.size
        ) {
            return step
        }
        val bxCount = step.blocksX
        val byCount = step.blocksY
        val n = step.dxPerBlock.size
        val dx = FloatArray(n)
        val dy = FloatArray(n)
        for (by in 0 until byCount) {
            val ny = (by + 0.5f) / byCount.toFloat()
            val row = by * bxCount
            for (bx in 0 until bxCount) {
                val nx = (bx + 0.5f) / bxCount.toFloat()
                val idx = row + bx
                val sdx = step.dxPerBlock[idx]
                val sdy = step.dyPerBlock[idx]
                val midX = (nx - sdx).coerceIn(0f, 1f)
                val midY = (ny - sdy).coerceIn(0f, 1f)
                val (adx, ady) = sampleFlowAt(accumulated, midX, midY)
                dx[idx] = (sdx + adx).coerceIn(-0.45f, 0.45f)
                dy[idx] = (sdy + ady).coerceIn(-0.45f, 0.45f)
            }
        }
        return FlowField(
            blocksX = bxCount,
            blocksY = byCount,
            dxPerBlock = dx,
            dyPerBlock = dy,
            meanSad = max(accumulated.meanSad, step.meanSad)
        )
    }

    /**
     * Measures luma change & optical-flow displacement specifically inside tracked foreground blocks
     * so small moving objects against static backgrounds never look "static".
     */
    fun estimateForegroundMotion(
        prevAlpha: ByteArray,
        alphaW: Int,
        alphaH: Int,
        prevLuma: LumaFrame,
        currLuma: LumaFrame,
        stepFlow: FlowField
    ): ForegroundMotionStats {
        if (prevAlpha.size < alphaW * alphaH ||
            prevLuma.width != currLuma.width ||
            prevLuma.height != currLuma.height ||
            stepFlow.blocksX <= 0 ||
            stepFlow.blocksY <= 0
        ) {
            return ForegroundMotionStats(1f, 1f, 1f, 0)
        }
        val bxCount = stepFlow.blocksX
        val byCount = stepFlow.blocksY
        val lw = currLuma.width
        val lh = currLuma.height
        val hasFgBlock = BooleanArray(bxCount * byCount)

        val stepX = max(1, alphaW / (bxCount * 3))
        val stepY = max(1, alphaH / (byCount * 3))
        var y = 0
        while (y < alphaH) {
            val by = ((y.toFloat() / alphaH.toFloat()) * byCount).toInt().coerceIn(0, byCount - 1)
            val aRow = y * alphaW
            var x = 0
            while (x < alphaW) {
                if ((prevAlpha[aRow + x].toInt() and 0xFF) >= 96) {
                    val bx = ((x.toFloat() / alphaW.toFloat()) * bxCount).toInt().coerceIn(0, bxCount - 1)
                    hasFgBlock[by * bxCount + bx] = true
                }
                x += stepX
            }
            y += stepY
        }

        // 1-block halo dilation so an object entering an adjacent block is also monitored
        val activeBlocks = BooleanArray(bxCount * byCount)
        for (by in 0 until byCount) {
            for (bx in 0 until bxCount) {
                if (!hasFgBlock[by * bxCount + bx]) continue
                for (oy in -1..1) {
                    val ny = (by + oy).coerceIn(0, byCount - 1)
                    for (ox in -1..1) {
                        val nx = (bx + ox).coerceIn(0, bxCount - 1)
                        activeBlocks[ny * bxCount + nx] = true
                    }
                }
            }
        }

        var diffSum = 0f
        var diffCnt = 0
        var shiftSum = 0f
        var maxShift = 0f
        var fgBlocks = 0

        for (by in 0 until byCount) {
            val ly0 = (by * lh) / byCount
            val ly1 = ((by + 1) * lh) / byCount
            for (bx in 0 until bxCount) {
                val bIdx = by * bxCount + bx
                if (!activeBlocks[bIdx]) continue
                fgBlocks++
                val s = kotlin.math.hypot(stepFlow.dxPerBlock[bIdx], stepFlow.dyPerBlock[bIdx])
                shiftSum += s
                if (s > maxShift) maxShift = s

                val lx0 = (bx * lw) / bxCount
                val lx1 = ((bx + 1) * lw) / bxCount
                var ly = ly0
                while (ly < ly1) {
                    val lRow = ly * lw
                    var lx = lx0
                    while (lx < lx1) {
                        diffSum += abs(currLuma.luma[lRow + lx] - prevLuma.luma[lRow + lx])
                        diffCnt++
                        lx += 2
                    }
                    ly += 2
                }
            }
        }

        if (fgBlocks == 0) {
            return ForegroundMotionStats(
                fgLumaDiff = estimateNormalizedMotion(prevLuma, currLuma),
                fgMaxShiftNorm = stepFlow.dxPerBlock.indices.maxOfOrNull { idx ->
                    kotlin.math.hypot(stepFlow.dxPerBlock[idx], stepFlow.dyPerBlock[idx])
                } ?: 0f,
                fgMeanShiftNorm = 0f,
                fgBlockCount = 0
            )
        }
        return ForegroundMotionStats(
            fgLumaDiff = if (diffCnt > 0) diffSum / diffCnt.toFloat() else 0f,
            fgMaxShiftNorm = maxShift,
            fgMeanShiftNorm = shiftSum / fgBlocks.toFloat(),
            fgBlockCount = fgBlocks
        )
    }

    /**
     * Tracks a specific object's normalized bounding box (`minX, minY, maxX, maxY`) from [prevLuma]
     * into [currLuma], returning its normalized displacement `(dx, dy)` in `[0..1]` coordinates.
     */
    fun estimateObjectBoxFlow(
        prevLuma: LumaFrame,
        currLuma: LumaFrame,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        searchRadius: Int = 18
    ): Pair<Float, Float> {
        val w = currLuma.width
        val h = currLuma.height
        if (prevLuma.width != w || prevLuma.height != h || w < 8 || h < 8) return 0f to 0f
        val x0 = (minX.coerceIn(0f, 0.98f) * w).toInt().coerceIn(0, w - 2)
        val y0 = (minY.coerceIn(0f, 0.98f) * h).toInt().coerceIn(0, h - 2)
        val x1 = (maxX.coerceIn(0.02f, 1f) * w).roundToInt().coerceIn(x0 + 2, w)
        val y1 = (maxY.coerceIn(0.02f, 1f) * h).roundToInt().coerceIn(y0 + 2, h)

        val stepX = max(1, (x1 - x0) / 16)
        val stepY = max(1, (y1 - y0) / 16)
        var bestDx = 0
        var bestDy = 0
        var bestCost = Float.MAX_VALUE

        for (dy in -searchRadius..searchRadius step 2) {
            for (dx in -searchRadius..searchRadius step 2) {
                var sad = 0f
                var cnt = 0
                var py = y0
                while (py < y1) {
                    val cy = py + dy
                    if (cy in 0 until h) {
                        val pRow = py * w
                        val cRow = cy * w
                        var px = x0
                        while (px < x1) {
                            val cx = px + dx
                            if (cx in 0 until w) {
                                sad += abs(currLuma.luma[cRow + cx] - prevLuma.luma[pRow + px])
                                cnt++
                            }
                            px += stepX
                        }
                    }
                    py += stepY
                }
                if (cnt >= 4) {
                    val cost = (sad / cnt.toFloat()) + (abs(dx) + abs(dy)) * 0.0005f
                    if (cost < bestCost) {
                        bestCost = cost
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
        }

        // ±1px refinement around coarse best
        val fineCx = bestDx
        val fineCy = bestDy
        for (dy in (fineCy - 1)..(fineCy + 1)) {
            for (dx in (fineCx - 1)..(fineCx + 1)) {
                var sad = 0f
                var cnt = 0
                var py = y0
                while (py < y1) {
                    val cy = py + dy
                    if (cy in 0 until h) {
                        val pRow = py * w
                        val cRow = cy * w
                        var px = x0
                        while (px < x1) {
                            val cx = px + dx
                            if (cx in 0 until w) {
                                sad += abs(currLuma.luma[cRow + cx] - prevLuma.luma[pRow + px])
                                cnt++
                            }
                            px += stepX
                        }
                    }
                    py += stepY
                }
                if (cnt >= 4) {
                    val cost = (sad / cnt.toFloat()) + (abs(dx) + abs(dy)) * 0.0005f
                    if (cost < bestCost) {
                        bestCost = cost
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
        }

        return (bestDx.toFloat() / w.toFloat()) to (bestDy.toFloat() / h.toFloat())
    }

    private val warpSrcPixelsThreadLocal = ThreadLocal<IntArray?>()

    fun clearThreadLocalScratch() {
        warpSrcPixelsThreadLocal.remove()
        compactLumaPixelsThreadLocal.remove()
    }

    /**
     * Thread-safe parallel worker for batch inter-frames: warps [baseProb] forward using [flowFromBase]
     * and runs Guided Filter + Erode/Feather boundary refinement against [currBitmap].
     */
    fun warpAndRefineProbabilityMask(
        baseProb: FloatArray,
        flowFromBase: FlowField,
        currBitmap: Bitmap,
        featherRadius: Float = 0f,
        hairProbs: FloatArray? = null
    ): FloatArray {
        val w = currBitmap.width.coerceAtLeast(1)
        val h = currBitmap.height.coerceAtLeast(1)
        val warped = warpFloatMask(baseProb, w, h, flowFromBase)
        val len = w * h
        val srcPx = warpSrcPixelsThreadLocal.get()?.takeIf { it.size >= len }
            ?: IntArray(len).also { warpSrcPixelsThreadLocal.set(it) }
        currBitmap.getPixels(srcPx, 0, w, 0, 0, w, h)
        val refined = FloatArray(len)
        HighResCutoutMatting.refineBoundaryProbabilities(
            prob = warped,
            srcPixels = srcPx,
            outProb = refined,
            w = w,
            h = h,
            hairProb = hairProbs,
            featherRadius = featherRadius,
            skipTopologyClean = true
        )
        return refined
    }
}
