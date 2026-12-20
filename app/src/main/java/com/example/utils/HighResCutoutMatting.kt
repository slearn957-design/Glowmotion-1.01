package com.example.utils

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 4K-precision pixel-sharp AI Cutout upscaling & edge/hair matte refinement engine.
 *
 * Ensures that even low-resolution input images (e.g. 480px) are selected and cut out on a
 * dense 4K target canvas (up to 3840px long edge) using memory-safe horizontal strip processing,
 * progressive detail-preserving upscaling, and Foreground/Background color-guided boundary &
 * hair-strand snapping without staircase blocks or thick blurry haloes.
 */
object HighResCutoutMatting {

    const val PHOTO_CUTOUT_4K_LONG_EDGE = 3840
    const val PHOTO_CUTOUT_4K_MAX_PIXELS = 3840 * 2880 // ~11.06 MP (supports 3840x2160 16:9, 3840x2880 4:3, 3324x3324)
    private const val STRIP_BAND_ROWS = 64
    private const val STRIP_PAD_ROWS = 14

    private val SIGMOID_LUT = FloatArray(4096) { i ->
        val x = -12f + (i / 4095f) * 24f
        1f / (1f + exp(-x))
    }

    private val LOGIT_LUT = FloatArray(4096) { i ->
        val p = (i / 4095f).coerceIn(0.0003f, 0.9997f)
        ln(p / (1f - p)).coerceIn(-8f, 8f)
    }

    data class SharpCutoutOutput(
        val bitmap: Bitmap,
        val transparentPixels: Int,
        val translucentPixels: Int,
        val opaquePixels: Int
    )

    /**
     * Computes exact aspect-preserving 4K target dimensions for cutout generation.
     * Inputs smaller than 4K (e.g. 480px) are promoted to 4K density so edges and fine hair
     * strands never suffer from coarse staircased pixels.
     */
    fun computeTarget4KDimensions(
        srcW: Int,
        srcH: Int,
        maxLongSide: Int = PHOTO_CUTOUT_4K_LONG_EDGE,
        maxTotalPixels: Int = PHOTO_CUTOUT_4K_MAX_PIXELS
    ): Pair<Int, Int> {
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        val longSide = max(safeW, safeH).toFloat()
        val scale = maxLongSide.toFloat() / longSide
        var dstW = (safeW * scale).roundToInt().coerceAtLeast(2)
        var dstH = (safeH * scale).roundToInt().coerceAtLeast(2)
        val totalPx = dstW.toLong() * dstH.toLong()
        if (totalPx > maxTotalPixels.toLong()) {
            val shrink = sqrt(maxTotalPixels.toDouble() / totalPx.toDouble())
            dstW = (dstW * shrink).roundToInt().coerceAtLeast(2)
            dstH = (dstH * shrink).roundToInt().coerceAtLeast(2)
        }
        if (dstW % 2 != 0 && dstW > 2) dstW--
        if (dstH % 2 != 0 && dstH > 2) dstH--
        return dstW to dstH
    }

    /**
     * Progressively upscales (in <=2x steps) or scales [source] to `(dstW, dstH)` in ARGB_8888
     * so small photos (e.g. 480px) expand smoothly without nearest-neighbor pixel blocks.
     */
    fun upscaleSourceBitmapProgressive(
        source: Bitmap,
        dstW: Int,
        dstH: Int
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            throw IllegalArgumentException("Source bitmap is invalid or recycled")
        }
        val safeDstW = dstW.coerceAtLeast(2)
        val safeDstH = dstH.coerceAtLeast(2)
        var current = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        }
        if (current.width == safeDstW && current.height == safeDstH) {
            return current
        }

        // Progressive <=2x pyramid steps produce cleaner gradients when upscaling 480px -> 3840px
        while (current.width * 2 < safeDstW && current.height * 2 < safeDstH) {
            val nextW = (current.width * 2).coerceAtMost(safeDstW)
            val nextH = (current.height * 2).coerceAtMost(safeDstH)
            val next = Bitmap.createScaledBitmap(current, nextW, nextH, true)
            if (current !== source && current !== next && !current.isRecycled) {
                current.recycle()
            }
            current = next
        }
        if (current.width != safeDstW || current.height != safeDstH) {
            val finalBmp = Bitmap.createScaledBitmap(current, safeDstW, safeDstH, true)
            if (current !== source && current !== finalBmp && !current.isRecycled) {
                current.recycle()
            }
            current = finalBmp
        }
        return if (current.config == Bitmap.Config.ARGB_8888) {
            current
        } else {
            val argb = current.copy(Bitmap.Config.ARGB_8888, false)
            if (current !== source && !current.isRecycled) current.recycle()
            argb
        }
    }

    fun buildSharp4KCutoutBitmap(
        sourceBitmap: Bitmap,
        rawProbs: FloatArray? = null,
        rawLogits: FloatArray? = null,
        maskW: Int,
        maskH: Int,
        actionMode: String,
        objectAdjust: Float = 50f,
        featherRadius: Float = 0f,
        hairProbs: FloatArray? = null,
        targetLongSide: Int = PHOTO_CUTOUT_4K_LONG_EDGE
    ): Bitmap = buildSharp4KCutoutWithStats(
        sourceBitmap = sourceBitmap,
        rawProbs = rawProbs,
        rawLogits = rawLogits,
        maskW = maskW,
        maskH = maskH,
        actionMode = actionMode,
        objectAdjust = objectAdjust,
        featherRadius = featherRadius,
        hairProbs = hairProbs,
        targetLongSide = targetLongSide
    ).bitmap

    /**
     * Generates a memory-safe 4K-pixel-grid sharp ARGB_8888 cutout bitmap + exact RGBA alpha
     * verification stats from a neural mask, using parallel multi-core strip execution.
     */
    fun buildSharp4KCutoutWithStats(
        sourceBitmap: Bitmap,
        rawProbs: FloatArray? = null,
        rawLogits: FloatArray? = null,
        maskW: Int,
        maskH: Int,
        actionMode: String,
        objectAdjust: Float = 50f,
        featherRadius: Float = 0f,
        hairProbs: FloatArray? = null,
        targetLongSide: Int = PHOTO_CUTOUT_4K_LONG_EDGE
    ): SharpCutoutOutput {
        val (targetW, targetH) = computeTarget4KDimensions(
            srcW = sourceBitmap.width,
            srcH = sourceBitmap.height,
            maxLongSide = targetLongSide
        )
        return try {
            buildSharpCutoutAtDimensions(
                sourceBitmap = sourceBitmap,
                dstW = targetW,
                dstH = targetH,
                rawProbs = rawProbs,
                rawLogits = rawLogits,
                maskW = maskW,
                maskH = maskH,
                actionMode = actionMode,
                objectAdjust = objectAdjust,
                featherRadius = featherRadius,
                hairProbs = hairProbs
            )
        } catch (_: OutOfMemoryError) {
            System.gc()
            val (fallbackW, fallbackH) = computeTarget4KDimensions(
                srcW = sourceBitmap.width,
                srcH = sourceBitmap.height,
                maxLongSide = 2160,
                maxTotalPixels = 2160 * 2160
            )
            buildSharpCutoutAtDimensions(
                sourceBitmap = sourceBitmap,
                dstW = fallbackW,
                dstH = fallbackH,
                rawProbs = rawProbs,
                rawLogits = rawLogits,
                maskW = maskW,
                maskH = maskH,
                actionMode = actionMode,
                objectAdjust = objectAdjust,
                featherRadius = featherRadius,
                hairProbs = hairProbs
            )
        }
    }

    private fun buildAdjustedProbGrid(
        rawProbs: FloatArray?,
        rawLogits: FloatArray?,
        mw: Int,
        mh: Int,
        objectAdjust: Float
    ): FloatArray {
        val total = mw * mh
        val adjBias = ((50f - objectAdjust.coerceIn(0f, 100f)) / 50f) * 2.3f
        val out = FloatArray(total)
        val sigMaxIdx = SIGMOID_LUT.size - 1
        val sigScale = sigMaxIdx / 24f

        if (rawLogits != null && rawLogits.isNotEmpty()) {
            val n = min(total, rawLogits.size)
            for (i in 0 until n) {
                val l = (rawLogits[i] - adjBias).coerceIn(-12f, 12f)
                val idx = ((l + 12f) * sigScale).toInt().coerceIn(0, sigMaxIdx)
                out[i] = SIGMOID_LUT[idx]
            }
            return out
        }

        if (rawProbs != null && rawProbs.isNotEmpty()) {
            val n = min(total, rawProbs.size)
            if (abs(adjBias) < 0.01f) {
                for (i in 0 until n) {
                    out[i] = rawProbs[i].coerceIn(0f, 1f)
                }
            } else {
                val logMaxIdx = LOGIT_LUT.size - 1
                for (i in 0 until n) {
                    val pIdx = (rawProbs[i].coerceIn(0f, 1f) * logMaxIdx).toInt().coerceIn(0, logMaxIdx)
                    val l = (LOGIT_LUT[pIdx] - adjBias).coerceIn(-12f, 12f)
                    val sIdx = ((l + 12f) * sigScale).toInt().coerceIn(0, sigMaxIdx)
                    out[i] = SIGMOID_LUT[sIdx]
                }
            }
        }
        return out
    }

    private fun buildSharpCutoutAtDimensions(
        sourceBitmap: Bitmap,
        dstW: Int,
        dstH: Int,
        rawProbs: FloatArray?,
        rawLogits: FloatArray?,
        maskW: Int,
        maskH: Int,
        actionMode: String,
        objectAdjust: Float,
        featherRadius: Float,
        hairProbs: FloatArray?
    ): SharpCutoutOutput {
        val mw = maskW.coerceAtLeast(1)
        val mh = maskH.coerceAtLeast(1)
        val probGrid = buildAdjustedProbGrid(rawProbs, rawLogits, mw, mh, objectAdjust)
        val hasHairGrid = hairProbs != null && hairProbs.size >= mw * mh
        val removeObject = MediaPipeCutoutEngine.normalizeActionMode(actionMode) == MediaPipeCutoutEngine.ACTION_REMOVE_OBJECT
        val feather = featherRadius.coerceIn(0f, 30f)

        // Try hardware OpenGL ES GLSL fragment shader fast path when supported (non-Robolectric)
        if (!hasHairGrid && GlCutoutMattingShader.isAvailable()) {
            val gpuErodePx = if (feather >= 4f) 1.5f else 1.0f
            val gpuFeatherPx = (1.5f + feather * 0.35f).coerceIn(1.2f, 12f)
            GlCutoutMattingShader.refineAndCompositeOnGpu(
                sourceBitmap = sourceBitmap,
                probGrid = probGrid,
                maskW = mw,
                maskH = mh,
                dstW = dstW,
                dstH = dstH,
                removeObject = removeObject,
                erodePx = gpuErodePx,
                featherPx = gpuFeatherPx
            )?.let { return it }
        }

        val srcWasSmaller = max(sourceBitmap.width, sourceBitmap.height) < max(dstW, dstH)
        val upscaledSrc = upscaleSourceBitmapProgressive(sourceBitmap, dstW, dstH)
        val ownedUpscaledSrc = upscaledSrc !== sourceBitmap

        val output = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        try {
            // Smooth soft edge ramp even at default feather=0 (1-2px anti-aliased edge/hair matte);
            // higher slider feather expands the soft transition cleanly.
            val featherBand = (0.16f + (feather / 30f) * 0.32f).coerceIn(0.14f, 0.46f)

            // Bilinear & nearest coordinate LUTs mapping dst (4K grid) -> mask grid
            val scaleX = if (dstW > 1) (mw - 1).toFloat() / (dstW - 1).toFloat() else 0f
            val scaleY = if (dstH > 1) (mh - 1).toFloat() / (dstH - 1).toFloat() else 0f
            val x0Lut = IntArray(dstW)
            val x1Lut = IntArray(dstW)
            val fxLut = FloatArray(dstW)
            val xNearLut = IntArray(dstW)
            for (x in 0 until dstW) {
                val sx = (x * scaleX).coerceIn(0f, (mw - 1).toFloat())
                val x0 = sx.toInt().coerceIn(0, mw - 1)
                x0Lut[x] = x0
                x1Lut[x] = min(mw - 1, x0 + 1)
                val fx = sx - x0
                fxLut[x] = fx
                xNearLut[x] = if (fx >= 0.5f) x1Lut[x] else x0
            }
            val y0Lut = IntArray(dstH)
            val y1Lut = IntArray(dstH)
            val fyLut = FloatArray(dstH)
            val yNearLut = IntArray(dstH)
            for (y in 0 until dstH) {
                val sy = (y * scaleY).coerceIn(0f, (mh - 1).toFloat())
                val y0 = sy.toInt().coerceIn(0, mh - 1)
                y0Lut[y] = y0
                y1Lut[y] = min(mh - 1, y0 + 1)
                val fy = sy - y0
                fyLut[y] = fy
                yNearLut[y] = if (fy >= 0.5f) y1Lut[y] else y0
            }

            // Adaptive sampling radius proportional to upscale ratio so edge lookahead spans real mask boundary
            val ratio = max(1, max(dstW, dstH) / max(1, max(mw, mh)))
            val radiusPx = max(8, min(20, ratio * 2 + 4))
            val stepPx = max(2, radiusPx / 4)
            val maxStripRows = STRIP_BAND_ROWS + STRIP_PAD_ROWS * 2
            val numBands = (dstH + STRIP_BAND_ROWS - 1) / STRIP_BAND_ROWS
            val isRobolectric = android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            val workerCount = if (!isRobolectric && dstW * dstH >= 256 * 256 && numBands >= 2) {
                Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
            } else {
                1
            }

            val nextBandIdx = java.util.concurrent.atomic.AtomicInteger(0)
            val totalTransparent = java.util.concurrent.atomic.AtomicInteger(0)
            val totalTranslucent = java.util.concurrent.atomic.AtomicInteger(0)
            val totalOpaque = java.util.concurrent.atomic.AtomicInteger(0)
            val bmpLock = Any()

            fun processBandsWorker() {
                val srcStrip = IntArray(dstW * maxStripRows)
                val dstBand = IntArray(dstW * STRIP_BAND_ROWS)
                var localTransparent = 0
                var localTranslucent = 0
                var localOpaque = 0

                while (true) {
                    val bIdx = nextBandIdx.getAndIncrement()
                    if (bIdx >= numBands) break
                    val bandTop = bIdx * STRIP_BAND_ROWS
                    val bandRows = min(STRIP_BAND_ROWS, dstH - bandTop)
                    val readTop = max(0, bandTop - STRIP_PAD_ROWS)
                    val readBot = min(dstH, bandTop + bandRows + STRIP_PAD_ROWS)
                    val readRows = readBot - readTop

                    synchronized(bmpLock) {
                        upscaledSrc.getPixels(srcStrip, 0, dstW, 0, readTop, dstW, readRows)
                    }

                    for (localY in 0 until bandRows) {
                        val y = bandTop + localY
                        val stripRowIdx = (y - readTop) * dstW
                        val outRowIdx = localY * dstW
                        val r0 = y0Lut[y] * mw
                        val r1 = y1Lut[y] * mw
                        val fy = fyLut[y]

                        for (x in 0 until dstW) {
                            val x0 = x0Lut[x]
                            val x1 = x1Lut[x]
                            val p00 = probGrid[r0 + x0]
                            val p10 = probGrid[r0 + x1]
                            val p01 = probGrid[r1 + x0]
                            val p11 = probGrid[r1 + x1]

                            val orig = srcStrip[stripRowIdx + x]
                            val srcA = orig ushr 24

                            // Fast path for solid exterior/interior pixels away from mask boundary (skips 90%+ of 12MP image)
                            if (p00 <= 0.02f && p10 <= 0.02f && p01 <= 0.02f && p11 <= 0.02f) {
                                if (!removeObject || srcA == 0) {
                                    dstBand[outRowIdx + x] = 0
                                    localTransparent++
                                } else {
                                    dstBand[outRowIdx + x] = orig
                                    when (srcA) {
                                        255 -> localOpaque++
                                        else -> localTranslucent++
                                    }
                                }
                                continue
                            }
                            if (p00 >= 0.96f && p10 >= 0.96f && p01 >= 0.96f && p11 >= 0.96f) {
                                if (removeObject || srcA == 0) {
                                    dstBand[outRowIdx + x] = 0
                                    localTransparent++
                                } else {
                                    if (srcWasSmaller && y > readTop && y + 1 < readBot && x in 1 until (dstW - 1)) {
                                        val origR = (orig shr 16) and 0xFF
                                        val origG = (orig shr 8) and 0xFF
                                        val origB = orig and 0xFF
                                        val cL = srcStrip[stripRowIdx + x - 1]
                                        val cR = srcStrip[stripRowIdx + x + 1]
                                        val cU = srcStrip[stripRowIdx - dstW + x]
                                        val cD = srcStrip[stripRowIdx + dstW + x]
                                        val avgR = (((cL shr 16) and 0xFF) + ((cR shr 16) and 0xFF) + ((cU shr 16) and 0xFF) + ((cD shr 16) and 0xFF)) shr 2
                                        val avgG = (((cL shr 8) and 0xFF) + ((cR shr 8) and 0xFF) + ((cU shr 8) and 0xFF) + ((cD shr 8) and 0xFF)) shr 2
                                        val avgB = ((cL and 0xFF) + (cR and 0xFF) + (cU and 0xFF) + (cD and 0xFF)) shr 2
                                        val outR = (origR + ((origR - avgR) * 0.18f)).roundToInt().coerceIn(0, 255)
                                        val outG = (origG + ((origG - avgG) * 0.18f)).roundToInt().coerceIn(0, 255)
                                        val outB = (origB + ((origB - avgB) * 0.18f)).roundToInt().coerceIn(0, 255)
                                        dstBand[outRowIdx + x] = (srcA shl 24) or (outR shl 16) or (outG shl 8) or outB
                                    } else {
                                        dstBand[outRowIdx + x] = orig
                                    }
                                    when (srcA) {
                                        255 -> localOpaque++
                                        else -> localTranslucent++
                                    }
                                }
                                continue
                            }

                            val fx = fxLut[x]
                            val p = ((p00 + (p10 - p00) * fx) * (1f - fy) + (p01 + (p11 - p01) * fx) * fy).coerceIn(0f, 1f)
                            val hairP = if (hasHairGrid) {
                                val hArr = hairProbs!!
                                val topH = hArr[r0 + x0] + (hArr[r0 + x1] - hArr[r0 + x0]) * fx
                                val botH = hArr[r1 + x0] + (hArr[r1 + x1] - hArr[r1 + x0]) * fx
                                (topH + (botH - topH) * fy).coerceIn(0f, 1f)
                            } else 0f

                            val inBoundaryBand = (p > 0.02f && p < 0.96f) || (hairP >= 0.14f && p in 0.01f..0.99f)
                            var finalProb = p
                            var isEdgePixel = false
                            var outBgR = 0f
                            var outBgG = 0f
                            var outBgB = 0f
                            var outFgR = 0f
                            var outFgG = 0f
                            var outFgB = 0f
                            var hasFgBgStats = false

                            if (inBoundaryBand && srcA > 0) {
                                isEdgePixel = true
                                val r = (orig shr 16) and 0xFF
                                val g = (orig shr 8) and 0xFF
                                val b = orig and 0xFF

                                var fgR = 0f
                                var fgG = 0f
                                var fgB = 0f
                                var wFg = 0f
                                var bgR = 0f
                                var bgG = 0f
                                var bgB = 0f
                                var wBg = 0f

                                val minNy = readTop
                                val maxNy = readBot - 1
                                val maxNx = dstW - 1
                                // Pass A: Outer coarse lookahead ring spanning low-res mask step
                                var dy = -radiusPx
                                while (dy <= radiusPx) {
                                    val ny = (y + dy).coerceIn(minNy, maxNy)
                                    val nStripRow = (ny - readTop) * dstW
                                    val nMaskRow = yNearLut[ny] * mw
                                    var dx = -radiusPx
                                    while (dx <= radiusPx) {
                                        if (dx != 0 || dy != 0) {
                                            val nx = (x + dx).coerceIn(0, maxNx)
                                            val np = probGrid[nMaskRow + xNearLut[nx]]
                                            if (np >= 0.78f || np <= 0.22f) {
                                                val nc = srcStrip[nStripRow + nx]
                                                val nr = ((nc shr 16) and 0xFF).toFloat()
                                                val ng = ((nc shr 8) and 0xFF).toFloat()
                                                val nb = (nc and 0xFF).toFloat()
                                                if (np >= 0.78f) {
                                                    fgR += nr * np
                                                    fgG += ng * np
                                                    fgB += nb * np
                                                    wFg += np
                                                } else {
                                                    val w = 1f - np
                                                    bgR += nr * w
                                                    bgG += ng * w
                                                    bgB += nb * w
                                                    wBg += w
                                                }
                                            }
                                        }
                                        dx += stepPx
                                    }
                                    dy += stepPx
                                }

                                // Pass B: Dense 1px-2px inner neighborhood so 1px hair filaments never get skipped
                                for (kdy in -2..2) {
                                    val ny = (y + kdy).coerceIn(minNy, maxNy)
                                    val nStripRow = (ny - readTop) * dstW
                                    val nMaskRow = yNearLut[ny] * mw
                                    for (kdx in -2..2) {
                                        if (kdx == 0 && kdy == 0) continue
                                        if (abs(kdx) == 2 && abs(kdy) == 2) continue
                                        val nx = (x + kdx).coerceIn(0, maxNx)
                                        val np = probGrid[nMaskRow + xNearLut[nx]]
                                        if (np >= 0.80f || np <= 0.20f) {
                                            val nc = srcStrip[nStripRow + nx]
                                            val nr = ((nc shr 16) and 0xFF).toFloat()
                                            val ng = ((nc shr 8) and 0xFF).toFloat()
                                            val nb = (nc and 0xFF).toFloat()
                                            if (np >= 0.80f) {
                                                fgR += nr * np
                                                fgG += ng * np
                                                fgB += nb * np
                                                wFg += np
                                            } else {
                                                val w = 1f - np
                                                bgR += nr * w
                                                bgG += ng * w
                                                bgB += nb * w
                                                wBg += w
                                            }
                                        }
                                    }
                                }

                                if (wFg > 0.5f && wBg > 0.5f) {
                                    val mfR = fgR / wFg
                                    val mfG = fgG / wFg
                                    val mfB = fgB / wFg
                                    val mbR = bgR / wBg
                                    val mbG = bgG / wBg
                                    val mbB = bgB / wBg
                                    outFgR = mfR; outFgG = mfG; outFgB = mfB
                                    outBgR = mbR; outBgG = mbG; outBgB = mbB
                                    hasFgBgStats = true

                                    val dR = mfR - mbR
                                    val dG = mfG - mbG
                                    val dB = mfB - mbB
                                    val sepSq = dR * dR + dG * dG + dB * dB
                                    if (sepSq > 450f) {
                                        val dot = (r - mbR) * dR + (g - mbG) * dG + (b - mbB) * dB
                                        val colorAlpha = (dot / sepSq).coerceIn(0f, 1f)
                                        val sepConf = ((sepSq - 450f) / 3600f).coerceIn(0f, 1f)
                                        val weight = if (hairP >= 0.14f) 0.82f * sepConf else 0.72f * sepConf
                                        val baseP = if (hairP >= 0.14f) max(p, hairP * colorAlpha) else p
                                        finalProb = (baseP * (1f - weight) + colorAlpha * weight).coerceIn(0f, 1f)

                                        // 1px hair-strand filament recovery: pixels matching FG color against local 1px neighbors stay sharp
                                        if (y > minNy && y < maxNy && x in 1 until maxNx) {
                                            val dfR = r - mfR; val dfG = g - mfG; val dfB = b - mfB
                                            val dbR = r - mbR; val dbG = g - mbG; val dbB = b - mbB
                                            val distFgSq = dfR * dfR + dfG * dfG + dfB * dfB
                                            val distBgSq = dbR * dbR + dbG * dbG + dbB * dbB
                                            if (distFgSq < distBgSq * 0.74f && p >= 0.04f) {
                                                val cL = srcStrip[stripRowIdx + x - 1]
                                                val cR = srcStrip[stripRowIdx + x + 1]
                                                val cU = srcStrip[stripRowIdx - dstW + x]
                                                val cD = srcStrip[stripRowIdx + dstW + x]
                                                val lum0 = 0.299f * r + 0.587f * g + 0.114f * b
                                                val lumN = 0.25f * (
                                                    (0.299f * ((cL shr 16) and 0xFF) + 0.587f * ((cL shr 8) and 0xFF) + 0.114f * (cL and 0xFF)) +
                                                        (0.299f * ((cR shr 16) and 0xFF) + 0.587f * ((cR shr 8) and 0xFF) + 0.114f * (cR and 0xFF)) +
                                                        (0.299f * ((cU shr 16) and 0xFF) + 0.587f * ((cU shr 8) and 0xFF) + 0.114f * (cU and 0xFF)) +
                                                        (0.299f * ((cD shr 16) and 0xFF) + 0.587f * ((cD shr 8) and 0xFF) + 0.114f * (cD and 0xFF))
                                                    )
                                                val localContrast = abs(lum0 - lumN)
                                                if (localContrast >= 10f || colorAlpha >= 0.70f) {
                                                    val strandBoost = (colorAlpha * 0.94f).coerceIn(0f, 0.96f)
                                                    finalProb = max(finalProb, strandBoost)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            val lo = (0.50f - featherBand).coerceIn(0.04f, 0.45f)
                            val hi = (0.50f + featherBand).coerceIn(0.55f, 0.96f)
                            val maskAlpha = when {
                                finalProb <= lo -> 0
                                finalProb >= hi -> 255
                                else -> {
                                    // Smoothstep Hermite curve gives crisp anti-aliased edge/hair falloff without blurry halo
                                    val t = ((finalProb - lo) / (hi - lo)).coerceIn(0f, 1f)
                                    val s = t * t * (3f - 2f * t)
                                    (s * 255f).roundToInt().coerceIn(0, 255)
                                }
                            }

                            val effAlpha = if (removeObject) 255 - maskAlpha else maskAlpha
                            if (effAlpha == 0 || srcA == 0) {
                                dstBand[outRowIdx + x] = 0
                                localTransparent++
                            } else {
                                val outA = ((effAlpha * srcA) / 255).coerceIn(0, 255)
                                if (outA == 0) {
                                    dstBand[outRowIdx + x] = 0
                                    localTransparent++
                                } else {
                                    if (outA == 255) localOpaque++ else localTranslucent++
                                    var outR = (orig shr 16) and 0xFF
                                    var outG = (orig shr 8) and 0xFF
                                    var outB = orig and 0xFF

                                    // Edge Color Decontamination: remove old background halo tint from semi-transparent rim pixels
                                    if (outA < 248 && hasFgBgStats) {
                                        val aNorm = (outA / 255f).coerceIn(0.18f, 1f)
                                        val refBgR = if (removeObject) outFgR else outBgR
                                        val refBgG = if (removeObject) outFgG else outBgG
                                        val refBgB = if (removeObject) outFgB else outBgB
                                        val refFgR = if (removeObject) outBgR else outFgR
                                        val refFgG = if (removeObject) outBgG else outFgG
                                        val refFgB = if (removeObject) outBgB else outFgB
                                        val unmixR = ((outR - (1f - aNorm) * refBgR) / aNorm).coerceIn(0f, 255f)
                                        val unmixG = ((outG - (1f - aNorm) * refBgG) / aNorm).coerceIn(0f, 255f)
                                        val unmixB = ((outB - (1f - aNorm) * refBgB) / aNorm).coerceIn(0f, 255f)
                                        val mixClean = ((aNorm - 0.15f) / 0.50f).coerceIn(0f, 1f)
                                        outR = (refFgR * (1f - mixClean) + unmixR * mixClean).roundToInt().coerceIn(0, 255)
                                        outG = (refFgG * (1f - mixClean) + unmixG * mixClean).roundToInt().coerceIn(0, 255)
                                        outB = (refFgB * (1f - mixClean) + unmixB * mixClean).roundToInt().coerceIn(0, 255)
                                    }

                                    if (srcWasSmaller && isEdgePixel && y > readTop && y + 1 < readBot && x in 1 until (dstW - 1)) {
                                        val cL = srcStrip[stripRowIdx + x - 1]
                                        val cR = srcStrip[stripRowIdx + x + 1]
                                        val cU = srcStrip[stripRowIdx - dstW + x]
                                        val cD = srcStrip[stripRowIdx + dstW + x]
                                        val avgR = (((cL shr 16) and 0xFF) + ((cR shr 16) and 0xFF) + ((cU shr 16) and 0xFF) + ((cD shr 16) and 0xFF)) shr 2
                                        val avgG = (((cL shr 8) and 0xFF) + ((cR shr 8) and 0xFF) + ((cU shr 8) and 0xFF) + ((cD shr 8) and 0xFF)) shr 2
                                        val avgB = ((cL and 0xFF) + (cR and 0xFF) + (cU and 0xFF) + (cD and 0xFF)) shr 2
                                        outR = (outR + ((outR - avgR) * 0.35f)).roundToInt().coerceIn(0, 255)
                                        outG = (outG + ((outG - avgG) * 0.35f)).roundToInt().coerceIn(0, 255)
                                        outB = (outB + ((outB - avgB) * 0.35f)).roundToInt().coerceIn(0, 255)
                                    }
                                    dstBand[outRowIdx + x] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                                }
                            }
                        }
                    }

                    synchronized(bmpLock) {
                        output.setPixels(dstBand, 0, dstW, 0, bandTop, dstW, bandRows)
                    }
                }

                totalTransparent.addAndGet(localTransparent)
                totalTranslucent.addAndGet(localTranslucent)
                totalOpaque.addAndGet(localOpaque)
            }

            if (workerCount <= 1) {
                processBandsWorker()
            } else {
                val workers = Array(workerCount - 1) {
                    Thread { processBandsWorker() }.apply { start() }
                }
                processBandsWorker()
                workers.forEach { it.join() }
            }

            return SharpCutoutOutput(
                bitmap = output,
                transparentPixels = totalTransparent.get(),
                translucentPixels = totalTranslucent.get(),
                opaquePixels = totalOpaque.get()
            )
        } finally {
            if (ownedUpscaledSrc && !upscaledSrc.isRecycled &&
                !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            ) {
                upscaledSrc.recycle()
            }
        }
    }

    /**
     * O(N) Separable sliding-window box filter on float buffer (`w x h`).
     */
    private fun boxFilterFloat(
        src: FloatArray,
        w: Int,
        h: Int,
        radius: Int,
        temp: FloatArray = FloatArray(w * h),
        dst: FloatArray = FloatArray(w * h)
    ): FloatArray {
        val r = radius.coerceIn(1, min(w, h) / 2).coerceAtLeast(1)
        val maxX = w - 1
        val maxY = h - 1

        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            var cnt = 0
            val initEnd = min(maxX, r)
            for (kx in 0..initEnd) {
                sum += src[row + kx]
                cnt++
            }
            temp[row] = sum / cnt.toFloat()
            for (x in 1 until w) {
                val addX = x + r
                if (addX <= maxX) {
                    sum += src[row + addX]
                    cnt++
                }
                val remX = x - r - 1
                if (remX >= 0) {
                    sum -= src[row + remX]
                    cnt--
                }
                temp[row + x] = sum / cnt.toFloat()
            }
        }

        val colSums = FloatArray(w)
        val initYEnd = min(maxY, r)
        var yCnt = 0
        for (ky in 0..initYEnd) {
            val kRow = ky * w
            for (x in 0 until w) {
                colSums[x] += temp[kRow + x]
            }
            yCnt++
        }
        val invInitY = 1f / yCnt.toFloat()
        for (x in 0 until w) dst[x] = colSums[x] * invInitY

        for (y in 1 until h) {
            val addY = y + r
            val remY = y - r - 1
            if (addY <= maxY) {
                val addRow = addY * w
                for (x in 0 until w) colSums[x] += temp[addRow + x]
                yCnt++
            }
            if (remY >= 0) {
                val remRow = remY * w
                for (x in 0 until w) colSums[x] -= temp[remRow + x]
                yCnt--
            }
            val invY = 1f / yCnt.coerceAtLeast(1).toFloat()
            val dstRow = y * w
            for (x in 0 until w) {
                dst[dstRow + x] = colSums[x] * invY
            }
        }
        return dst
    }

    /**
     * Port of glow-cutout-v5 cleanMask():
     *  - Removes small disconnected foreground noise specks (`size < keepRatio * maxFgComponent`)
     *  - Fills small enclosed interior holes (`!touchesBorder && size <= holeRatio * totalFg`)
     *    so logos, eyes, buttons, and thin costume details remain solid without swallowing outside BG.
     */
    fun cleanMaskProbabilities(
        prob: FloatArray,
        w: Int,
        h: Int,
        keepRatio: Float = 0.10f,
        holeRatio: Float = 0.03f
    ): FloatArray {
        val n = w * h
        if (w < 4 || h < 4 || prob.size < n) return prob.copyOf()
        val out = prob.copyOf(n)
        val fgLab = IntArray(n) { -1 }
        val stack = IntArray(n)
        val fgSizes = ArrayList<Int>(16)
        var maxFgSize = 0
        var totalFg = 0

        for (s in 0 until n) {
            if (fgLab[s] != -1 || out[s] < 0.50f) continue
            val cid = fgSizes.size
            var sp = 0
            var size = 0
            stack[sp++] = s
            fgLab[s] = cid
            while (sp > 0) {
                val p = stack[--sp]
                size++
                val x = p % w
                val y = p / w
                if (x > 0 && fgLab[p - 1] == -1 && out[p - 1] >= 0.50f) {
                    fgLab[p - 1] = cid; stack[sp++] = p - 1
                }
                if (x < w - 1 && fgLab[p + 1] == -1 && out[p + 1] >= 0.50f) {
                    fgLab[p + 1] = cid; stack[sp++] = p + 1
                }
                if (y > 0 && fgLab[p - w] == -1 && out[p - w] >= 0.50f) {
                    fgLab[p - w] = cid; stack[sp++] = p - w
                }
                if (y < h - 1 && fgLab[p + w] == -1 && out[p + w] >= 0.50f) {
                    fgLab[p + w] = cid; stack[sp++] = p + w
                }
            }
            fgSizes.add(size)
            if (size > maxFgSize) maxFgSize = size
            totalFg += size
        }

        if (totalFg == 0) return out
        val minKeepSize = maxFgSize * keepRatio
        for (i in 0 until n) {
            val cid = fgLab[i]
            if (cid >= 0 && fgSizes[cid] < minKeepSize) {
                out[i] = 0f
            }
        }

        val bgLab = IntArray(n) { -1 }
        val bgSizes = ArrayList<Int>(16)
        val bgTouchesBorder = ArrayList<Boolean>(16)
        for (s in 0 until n) {
            if (bgLab[s] != -1 || out[s] >= 0.50f) continue
            val cid = bgSizes.size
            var sp = 0
            var size = 0
            var border = false
            stack[sp++] = s
            bgLab[s] = cid
            while (sp > 0) {
                val p = stack[--sp]
                size++
                val x = p % w
                val y = p / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) border = true
                if (x > 0 && bgLab[p - 1] == -1 && out[p - 1] < 0.50f) {
                    bgLab[p - 1] = cid; stack[sp++] = p - 1
                }
                if (x < w - 1 && bgLab[p + 1] == -1 && out[p + 1] < 0.50f) {
                    bgLab[p + 1] = cid; stack[sp++] = p + 1
                }
                if (y > 0 && bgLab[p - w] == -1 && out[p - w] < 0.50f) {
                    bgLab[p - w] = cid; stack[sp++] = p - w
                }
                if (y < h - 1 && bgLab[p + w] == -1 && out[p + w] < 0.50f) {
                    bgLab[p + w] = cid; stack[sp++] = p + w
                }
            }
            bgSizes.add(size)
            bgTouchesBorder.add(border)
        }

        val maxHoleSize = holeRatio * totalFg
        for (i in 0 until n) {
            val cid = bgLab[i]
            if (cid >= 0 && !bgTouchesBorder[cid] && bgSizes[cid] <= maxHoleSize) {
                out[i] = 1f
            }
        }
        return out
    }

    private class RefineScratch(val len: Int) {
        val guideI = FloatArray(len)
        val guideII = FloatArray(len)
        val prodIp = FloatArray(len)
        val scratch = FloatArray(len)
        val meanI = FloatArray(len)
        val meanP = FloatArray(len)
        val corrI = FloatArray(len)
        val corrIp = FloatArray(len)
        val aArr = FloatArray(len)
        val bArr = FloatArray(len)
        val meanA = FloatArray(len)
        val meanB = FloatArray(len)
        val guidedBand = FloatArray(len)
        val eroded = FloatArray(len)
        val feathered = FloatArray(len)
    }

    private val refineScratchThreadLocal = ThreadLocal<RefineScratch?>()

    fun clearThreadLocalScratch() {
        refineScratchThreadLocal.remove()
    }

    private fun acquireRefineScratch(len: Int): RefineScratch {
        val existing = refineScratchThreadLocal.get()
        if (existing != null && existing.len >= len) {
            return existing
        }
        val created = RefineScratch(len)
        // Only retain ThreadLocal scratch up to ~640x640 so 4K photo runs don't pin ~250MB on shared worker threads
        if (len <= 640 * 640) {
            refineScratchThreadLocal.set(created)
        }
        return created
    }

    /**
     * Mobile-optimized Boundary Pipeline:
     *  1. Topology clean (`cleanMaskProbabilities`: prune small FG specks + fill small interior holes).
     *  2. Trimap-gated **Fast Guided Filter** (luminance covariance transfer for crisp hair/fabric edges).
     *  3. **1–2px Erode + 1–2px Feather** inside the boundary trimap band to strip exterior BG halo.
     */
    fun refineBoundaryProbabilities(
        prob: FloatArray,
        srcPixels: IntArray,
        outProb: FloatArray,
        w: Int,
        h: Int,
        hairProb: FloatArray? = null,
        featherRadius: Float = 0f,
        skipTopologyClean: Boolean = false
    ): FloatArray {
        val len = w * h
        if (w < 8 || h < 8 || prob.size < len || srcPixels.size < len || outProb.size < len) {
            if (prob.size >= len && outProb.size >= len) System.arraycopy(prob, 0, outProb, 0, len)
            return outProb
        }

        val cleanedProb = if (skipTopologyClean) prob else cleanMaskProbabilities(prob, w, h)
        val buf = acquireRefineScratch(len)

        // 1. Compute normalized source luminance guide I
        val guideI = buf.guideI
        val guideII = buf.guideII
        val prodIp = buf.prodIp
        val scratch = buf.scratch

        for (i in 0 until len) {
            val c = srcPixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            guideI[i] = lum
            guideII[i] = lum * lum
            prodIp[i] = lum * cleanedProb[i]
        }

        // 2. O(N) Fast Guided Image Filter (radius 3-8 proportional to size)
        val gfRadius = (max(w, h) / 160).coerceIn(3, 8)
        val meanI = boxFilterFloat(guideI, w, h, gfRadius, scratch, buf.meanI)
        val meanP = boxFilterFloat(cleanedProb, w, h, gfRadius, scratch, buf.meanP)
        val corrI = boxFilterFloat(guideII, w, h, gfRadius, scratch, buf.corrI)
        val corrIp = boxFilterFloat(prodIp, w, h, gfRadius, scratch, buf.corrIp)

        val aArr = buf.aArr
        val bArr = buf.bArr
        val eps = 0.008f
        for (i in 0 until len) {
            val mI = meanI[i]
            val mP = meanP[i]
            val varI = (corrI[i] - mI * mI).coerceAtLeast(0f)
            val covIp = corrIp[i] - mI * mP
            val a = covIp / (varI + eps)
            aArr[i] = a
            bArr[i] = mP - a * mI
        }
        val meanA = boxFilterFloat(aArr, w, h, gfRadius, scratch, buf.meanA)
        val meanB = boxFilterFloat(bArr, w, h, gfRadius, scratch, buf.meanB)

        // 3. Apply Guided Filter ONLY inside boundary trimap band; clean flat exterior/interior
        val guidedBand = buf.guidedBand
        for (y in 0 until h) {
            val row = y * w
            val yUp = max(0, y - 3) * w
            val yDn = min(h - 1, y + 3) * w
            val y1Up = max(0, y - 1) * w
            val y1Dn = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                val idx = row + x
                val pCenter = cleanedProb[idx]
                val xL = max(0, x - 3)
                val xR = min(w - 1, x + 3)
                val pMin = min(pCenter, min(min(cleanedProb[row + xL], cleanedProb[row + xR]), min(cleanedProb[yUp + x], cleanedProb[yDn + x])))
                val pMax = max(pCenter, max(max(cleanedProb[row + xL], cleanedProb[row + xR]), max(cleanedProb[yUp + x], cleanedProb[yDn + x])))
                val hp = if (hairProb != null && idx < hairProb.size) hairProb[idx] else 0f

                val lum0 = guideI[idx]
                val x1L = max(0, x - 1)
                val x1R = min(w - 1, x + 1)
                val lumDiff1px = max(
                    max(abs(lum0 - guideI[row + x1L]), abs(lum0 - guideI[row + x1R])),
                    max(abs(lum0 - guideI[y1Up + x]), abs(lum0 - guideI[y1Dn + x]))
                )
                val hasTransition = (pMax - pMin) > 0.12f
                val nearThreshold = pCenter in 0.44f..0.56f
                val hairFilamentHint = lumDiff1px >= 0.08f && pCenter in 0.04f..0.96f
                val inTrimap = hasTransition || nearThreshold || hairFilamentHint || (hp >= 0.18f && pCenter in 0.04f..0.96f)
                guidedBand[idx] = if (inTrimap) {
                    val gVal = (meanA[idx] * guideI[idx] + meanB[idx]).coerceIn(0f, 1f)
                    val blendW = if (hp >= 0.18f || lumDiff1px >= 0.08f) 0.80f else 0.70f
                    (pCenter * (1f - blendW) + gVal * blendW).coerceIn(0f, 1f)
                } else {
                    if (pCenter >= 0.50f) 1f else 0f
                }
            }
        }

        // 4. 1-2px Morphological Erode on boundary to strip old background halo (preserving 1px high-contrast hair filaments)
        val erodeR = if (featherRadius >= 6f) 2 else 1
        val eroded = buf.eroded
        for (y in 0 until h) {
            val row = y * w
            val y0 = max(0, y - erodeR) * w
            val y1 = min(h - 1, y + erodeR) * w
            val y1Up = max(0, y - 1) * w
            val y1Dn = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                val idx = row + x
                val p = guidedBand[idx]
                if (p <= 0.01f || p >= 0.99f) {
                    eroded[idx] = p
                    continue
                }
                val x0 = max(0, x - erodeR)
                val x1 = min(w - 1, x + erodeR)
                val min4 = min(p, min(min(guidedBand[row + x0], guidedBand[row + x1]), min(guidedBand[y0 + x], guidedBand[y1 + x])))
                val hp = if (hairProb != null && idx < hairProb.size) hairProb[idx] else 0f
                val x1L = max(0, x - 1)
                val x1R = min(w - 1, x + 1)
                val lum0 = guideI[idx]
                val lumAvg4 = 0.25f * (guideI[row + x1L] + guideI[row + x1R] + guideI[y1Up + x] + guideI[y1Dn + x])
                val is1PxFilament = abs(lum0 - lumAvg4) >= 0.08f && p >= 0.45f
                val erodeStrength = when {
                    hp >= 0.18f || is1PxFilament -> 0.22f
                    else -> 0.72f
                }
                eroded[idx] = (p * (1f - erodeStrength) + min4 * erodeStrength).coerceIn(0f, 1f)
            }
        }

        // 5. 1-2px Smooth Feather Pass inside trimap only (preserving crisp 1px contrast edges at low feather)
        val featherR = (1 + (featherRadius / 8f).roundToInt()).coerceIn(1, 4)
        val feathered = boxFilterFloat(eroded, w, h, featherR, scratch, buf.feathered)
        val keepSharpEdgeW = if (featherRadius < 1.5f) 0.55f else 0.15f
        for (i in 0 until len) {
            val e = eroded[i]
            outProb[i] = if (e <= 0.01f || e >= 0.99f) {
                e
            } else {
                (e * keepSharpEdgeW + feathered[i] * (1f - keepSharpEdgeW)).coerceIn(0f, 1f)
            }
        }
        return outProb
    }
}
