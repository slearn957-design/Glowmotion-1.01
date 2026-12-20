package com.example.utils

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight 8-state constant-velocity Kalman filter for SAMURAI-style video object tracking.
 * State vector: [xc, yc, aspectRatio, height, vxc, vyc, va, vh] in normalized [0..1] image coords.
 *
 * Predicts smooth target trajectory across fast motion, scale changes, and temporary occlusions,
 * and gates candidate mask heads against distractor objects.
 */
class SamuraiKalmanFilter {

    private var mean: DoubleArray? = null
    private var cov: Array<DoubleArray>? = null
    private var stableMeasurements: Int = 0

    // Base noise scaling factors matching SORT / SAMURAI (normalized 0..1 space)
    private val stdWeightPosition = 1.0 / 20.0
    private val stdWeightVelocity = 1.0 / 160.0

    fun isInitialized(): Boolean = mean != null && cov != null

    fun measurementCount(): Int = stableMeasurements

    fun reset() {
        mean = null
        cov = null
        stableMeasurements = 0
    }

    fun init(xyxy: FloatArray) {
        val xyah = xyxyToXyah(xyxy)
        val m = DoubleArray(8)
        m[0] = xyah[0]
        m[1] = xyah[1]
        m[2] = xyah[2]
        m[3] = xyah[3]

        val h = max(0.02, xyah[3])
        val std = doubleArrayOf(
            2.0 * stdWeightPosition * h,
            2.0 * stdWeightPosition * h,
            1e-2,
            2.0 * stdWeightPosition * h,
            10.0 * stdWeightVelocity * h,
            10.0 * stdWeightVelocity * h,
            1e-5,
            10.0 * stdWeightVelocity * h
        )
        val p = Array(8) { r ->
            DoubleArray(8) { c -> if (r == c) std[r] * std[r] else 0.0 }
        }
        mean = m
        cov = p
        stableMeasurements = 1
    }

    fun predict(): FloatArray? {
        val m = mean ?: return null
        val p = cov ?: return null

        // Constant velocity state transition: x' = x + vx, y' = y + vy, a' = a + va, h' = h + vh
        val nextM = DoubleArray(8)
        for (i in 0 until 4) {
            nextM[i] = m[i] + m[i + 4]
            nextM[i + 4] = m[i + 4]
        }
        // Clamp position & size safely inside [0.005..0.995]
        nextM[0] = nextM[0].coerceIn(0.01, 0.99)
        nextM[1] = nextM[1].coerceIn(0.01, 0.99)
        nextM[2] = nextM[2].coerceIn(0.08, 12.0)
        nextM[3] = nextM[3].coerceIn(0.02, 1.0)

        val h = max(0.02, m[3])
        val qDiag = doubleArrayOf(
            (stdWeightPosition * h) * (stdWeightPosition * h),
            (stdWeightPosition * h) * (stdWeightPosition * h),
            1e-4,
            (stdWeightPosition * h) * (stdWeightPosition * h),
            (stdWeightVelocity * h) * (stdWeightVelocity * h),
            (stdWeightVelocity * h) * (stdWeightVelocity * h),
            1e-6,
            (stdWeightVelocity * h) * (stdWeightVelocity * h)
        )

        // P' = F P F^T + Q
        val fp = Array(8) { r ->
            DoubleArray(8) { c ->
                if (r < 4) p[r][c] + p[r + 4][c] else p[r][c]
            }
        }
        val nextP = Array(8) { r ->
            DoubleArray(8) { c ->
                val v = if (c < 4) fp[r][c] + fp[r][c + 4] else fp[r][c]
                if (r == c) v + qDiag[r] else v
            }
        }

        mean = nextM
        cov = nextP
        return xyahToXyxy(nextM)
    }

    fun update(xyxy: FloatArray): FloatArray {
        val m = mean
        val p = cov
        if (m == null || p == null) {
            init(xyxy)
            return xyxy.copyOf()
        }

        val z = xyxyToXyah(xyxy)
        val h = max(0.02, m[3])
        val rDiag = doubleArrayOf(
            (stdWeightPosition * h) * (stdWeightPosition * h),
            (stdWeightPosition * h) * (stdWeightPosition * h),
            1e-2,
            (stdWeightPosition * h) * (stdWeightPosition * h)
        )

        // S = H P H^T + R = top-left 4x4 of P + R
        val s = Array(4) { r ->
            DoubleArray(4) { c ->
                if (r == c) p[r][c] + rDiag[r] else p[r][c]
            }
        }
        val sInv = invert4x4(s) ?: return xyahToXyxy(m)

        // K = P H^T S^{-1} = P[0..7][0..3] * S^{-1}  (8 x 4)
        val k = Array(8) { r ->
            DoubleArray(4) { c ->
                p[r][0] * sInv[0][c] +
                    p[r][1] * sInv[1][c] +
                    p[r][2] * sInv[2][c] +
                    p[r][3] * sInv[3][c]
            }
        }

        // Innovation y = z - H m
        val y = DoubleArray(4) { i -> z[i] - m[i] }
        val updM = DoubleArray(8) { r ->
            m[r] + k[r][0] * y[0] + k[r][1] * y[1] + k[r][2] * y[2] + k[r][3] * y[3]
        }
        updM[0] = updM[0].coerceIn(0.01, 0.99)
        updM[1] = updM[1].coerceIn(0.01, 0.99)
        updM[2] = updM[2].coerceIn(0.08, 12.0)
        updM[3] = updM[3].coerceIn(0.02, 1.0)

        // P' = (I - K H) P  where H = [I_4 | 0]
        val updP = Array(8) { r ->
            DoubleArray(8) { c ->
                val khp = k[r][0] * p[0][c] +
                    k[r][1] * p[1][c] +
                    k[r][2] * p[2][c] +
                    k[r][3] * p[3][c]
                p[r][c] - khp
            }
        }

        mean = updM
        cov = updP
        stableMeasurements++
        return xyahToXyxy(updM)
    }

    fun predictedBox(): FloatArray? = mean?.let { xyahToXyxy(it) }

    fun predictedCenter(): Pair<Float, Float>? = mean?.let {
        it[0].toFloat().coerceIn(0.01f, 0.99f) to it[1].toFloat().coerceIn(0.01f, 0.99f)
    }

    companion object {
        fun xyxyToXyah(xyxy: FloatArray): DoubleArray {
            val x0 = xyxy[0].toDouble()
            val y0 = xyxy[1].toDouble()
            val x1 = max(x0 + 0.01, xyxy[2].toDouble())
            val y1 = max(y0 + 0.01, xyxy[3].toDouble())
            val w = (x1 - x0).coerceAtLeast(0.01)
            val h = (y1 - y0).coerceAtLeast(0.01)
            val xc = (x0 + x1) * 0.5
            val yc = (y0 + y1) * 0.5
            val a = (w / h).coerceIn(0.08, 12.0)
            return doubleArrayOf(xc, yc, a, h)
        }

        fun xyahToXyxy(xyah: DoubleArray): FloatArray {
            val xc = xyah[0]
            val yc = xyah[1]
            val h = max(0.01, xyah[3])
            val w = max(0.01, xyah[2] * h)
            return floatArrayOf(
                (xc - w * 0.5).toFloat().coerceIn(0f, 1f),
                (yc - h * 0.5).toFloat().coerceIn(0f, 1f),
                (xc + w * 0.5).toFloat().coerceIn(0f, 1f),
                (yc + h * 0.5).toFloat().coerceIn(0f, 1f)
            )
        }

        fun computeMaskBoundingBox(logits: FloatArray, side: Int, stride: Int = 1): FloatArray? {
            if (side <= 0 || logits.size < side * side) return null
            val step = stride.coerceAtLeast(1)
            var minX = side
            var minY = side
            var maxX = -1
            var maxY = -1
            var fgCount = 0
            var y = 0
            while (y < side) {
                val row = y * side
                var x = 0
                while (x < side) {
                    if (logits[row + x] > 0f) {
                        fgCount++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                    x += step
                }
                y += step
            }
            val minFgNeeded = if (step == 1) 6 else 1
            if (fgCount < minFgNeeded || maxX < minX || maxY < minY) return null
            val denom = (side - 1).coerceAtLeast(1).toFloat()
            return floatArrayOf(
                minX / denom,
                minY / denom,
                min(side - 1, maxX + step - 1) / denom,
                min(side - 1, maxY + step - 1) / denom
            )
        }

        fun computeBoxIoU(a: FloatArray, b: FloatArray): Float {
            val ix0 = max(a[0], b[0])
            val iy0 = max(a[1], b[1])
            val ix1 = min(a[2], b[2])
            val iy1 = min(a[3], b[3])
            val iw = (ix1 - ix0).coerceAtLeast(0f)
            val ih = (iy1 - iy0).coerceAtLeast(0f)
            val inter = iw * ih
            if (inter <= 0f) return 0f
            val areaA = (a[2] - a[0]).coerceAtLeast(0f) * (a[3] - a[1]).coerceAtLeast(0f)
            val areaB = (b[2] - b[0]).coerceAtLeast(0f) * (b[3] - b[1]).coerceAtLeast(0f)
            val union = (areaA + areaB - inter).coerceAtLeast(1e-6f)
            return (inter / union).coerceIn(0f, 1f)
        }

        private fun invert4x4(m: Array<DoubleArray>): Array<DoubleArray>? {
            val a = Array(4) { r -> DoubleArray(8) { c -> if (c < 4) m[r][c] else if (c - 4 == r) 1.0 else 0.0 } }
            for (col in 0 until 4) {
                var pivot = col
                var best = abs(a[col][col])
                for (row in col + 1 until 4) {
                    val v = abs(a[row][col])
                    if (v > best) {
                        best = v
                        pivot = row
                    }
                }
                if (best < 1e-12) return null
                if (pivot != col) {
                    val tmp = a[col]
                    a[col] = a[pivot]
                    a[pivot] = tmp
                }
                val div = a[col][col]
                for (c in 0 until 8) a[col][c] /= div
                for (row in 0 until 4) {
                    if (row == col) continue
                    val factor = a[row][col]
                    if (factor == 0.0) continue
                    for (c in 0 until 8) {
                        a[row][c] -= factor * a[col][c]
                    }
                }
            }
            return Array(4) { r -> DoubleArray(4) { c -> a[r][c + 4] } }
        }
    }
}
