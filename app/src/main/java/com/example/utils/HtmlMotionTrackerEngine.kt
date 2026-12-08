package com.example.utils

import android.graphics.Bitmap
import android.graphics.PointF
import java.util.Random
import kotlin.math.*

/**
 * High-precision, frame-by-frame Motion Tracker ported directly from
 * motion-tracker-ultra-live.html.
 *
 * Implements:
 * 1. Pyramidal Feature-Flow (Shi-Tomasi corners + forward-backward cycle consistency + RANSAC similarity)
 * 2. Multi-level Sub-pixel Lucas-Kanade (Inverse-compositional with brightness compensation & Hessian)
 * 3. 30x30 Color Guard verification & rescue search
 * 4. Dual adaptive template (runT) + pristine anchor template (ancTp) arbitration
 * 5. Adaptive 1€ (Euro) Filter with speed-scaled cutoff frequency
 */
object HtmlMotionTrackerEngine {

    class FloatImage(
        val g: FloatArray,
        val W: Int,
        val H: Int,
        val h1: FloatImage? = null,
        val d: ByteArray? = null
    ) {
        var pyr: List<PyramidLevel>? = null
    }

    class PyramidLevel(val g: FloatArray, val W: Int, val H: Int)

    class LKTemplate(
        val P: Int,
        val T: FloatArray,
        val Gx: FloatArray,
        val Gy: FloatArray,
        val Wt: FloatArray,
        val sw: Float,
        val tt: Float,
        val hi: FloatArray, // 3 floats: [c/det, -b/det, a/det]
        val I: FloatArray
    )

    class TemplateL0L1(val l0: LKTemplate, val l1: LKTemplate)

    class LKResult(val x: Float, val y: Float, val ncc: Float)

    class SimResult(
        val ar: Float,
        val ai: Float,
        val br: Float,
        val bi: Float,
        val inl: Int
    )

    class FFStepResult(
        val ok: Boolean,
        val x: Float = 0f,
        val y: Float = 0f,
        val ds: Float = 1f,
        val inl: Int = 0,
        val n: Int = 0
    )

    class ScaleState(var sc: Float = 1.0f)

    // Bilinear interpolation
    fun bil(g: FloatArray, W: Int, H: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        if (x0 < 0 || y0 < 0 || x0 + 1 >= W || y0 + 1 >= H) return -1f
        val fx = x - x0
        val fy = y - y0
        val i = y0 * W + x0
        val a = g[i]
        val b = g[i + 1]
        val c = g[i + W]
        val d = g[i + W + 1]
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy
    }

    // Downsample grayscale image by factor of 2
    fun half(g: FloatArray, W: Int, H: Int): FloatImage {
        val w = W shr 1
        val h = H shr 1
        val o = FloatArray(w * h)
        for (y in 0 until h) {
            val y2W = 2 * y * W
            val y2Plus1W = (2 * y + 1) * W
            val yw = y * w
            for (x in 0 until w) {
                val x2 = 2 * x
                o[yw + x] = (g[y2W + x2] + g[y2W + x2 + 1] + g[y2Plus1W + x2] + g[y2Plus1W + x2 + 1]) / 4f
            }
        }
        return FloatImage(o, w, h)
    }

    // Sub-pixel template builder: Gaussian-weighted, brightness-compensated inverse-compositional Hessian
    fun mkTpl(g: FloatArray, W: Int, H: Int, cx: Float, cy: Float, P: Int): LKTemplate? {
        val h = (P - 1) / 2
        val n = P * P
        val T = FloatArray(n)
        val Gx = FloatArray(n)
        val Gy = FloatArray(n)
        val Wt = FloatArray(n)
        val s2 = 2f * (P / 3f) * (P / 3f)
        var sw = 0f
        var mT = 0f

        var k = 0
        for (j in 0 until P) {
            val dy = (j - h).toFloat()
            for (i in 0 until P) {
                val dx = (i - h).toFloat()
                val t = bil(g, W, H, cx + i - h, cy + j - h)
                if (t < 0f) return null
                val w = exp(-(dx * dx + dy * dy) / s2)
                T[k] = t
                Wt[k] = w
                sw += w
                mT += w * t
                k++
            }
        }
        if (sw <= 1e-6f) return null
        mT /= sw

        var tt = 0f
        var gmx = 0f
        var gmy = 0f
        for (idx in 0 until n) {
            T[idx] -= mT
            tt += Wt[idx] * T[idx] * T[idx]
        }

        for (j in 1 until P - 1) {
            val jP = j * P
            for (i in 1 until P - 1) {
                val idx = jP + i
                val gx = (T[idx + 1] - T[idx - 1]) / 2f
                val gy = (T[idx + P] - T[idx - P]) / 2f
                Gx[idx] = gx
                Gy[idx] = gy
                gmx += Wt[idx] * gx
                gmy += Wt[idx] * gy
            }
        }
        gmx /= sw
        gmy /= sw

        var a = 0f
        var b = 0f
        var c = 0f
        for (j in 1 until P - 1) {
            val jP = j * P
            for (i in 1 until P - 1) {
                val idx = jP + i
                Gx[idx] -= gmx
                Gy[idx] -= gmy
                val w = Wt[idx]
                a += w * Gx[idx] * Gx[idx]
                b += w * Gx[idx] * Gy[idx]
                c += w * Gy[idx] * Gy[idx]
            }
        }

        val det = a * c - b * b
        val tr = (a + c) / 2f
        val lm = tr - sqrt(max(0f, ((a - c) / 2f) * ((a - c) / 2f) + b * b))
        if (det <= 1e-9f || lm / sw < 0.05f) return null

        val hi = floatArrayOf(c / det, -b / det, a / det)
        return LKTemplate(P, T, Gx, Gy, Wt, sw, tt, hi, FloatArray(n))
    }

    // Sub-pixel LK tracking with step-limiting
    fun lkTrack(g: FloatArray, W: Int, H: Int, tp: LKTemplate, x0: Float, y0: Float, iters: Int, eps: Float): LKResult? {
        val P = tp.P
        val h = (P - 1) / 2
        val n = P * P
        var x = x0
        var y = y0

        val samp = {
            var m = 0f
            var k = 0
            var valid = true
            for (j in 0 until P) {
                for (i in 0 until P) {
                    val t = bil(g, W, H, x + i - h, y + j - h)
                    if (t < 0f) {
                        valid = false
                        break
                    }
                    tp.I[k] = t
                    m += tp.Wt[k] * t
                    k++
                }
                if (!valid) break
            }
            if (!valid) false
            else {
                m /= tp.sw
                var q = 0f
                for (idx in 0 until n) {
                    tp.I[idx] -= m
                    q += tp.Wt[idx] * tp.I[idx] * tp.I[idx]
                }
                val sc = sqrt(tp.tt / (q + 1e-9f))
                for (idx in 0 until n) tp.I[idx] *= sc
                true
            }
        }

        for (it in 0 until iters) {
            if (!samp()) return null
            var bx = 0f
            var by = 0f
            for (k in 0 until n) {
                val e = tp.I[k] - tp.T[k]
                val w = tp.Wt[k]
                bx += w * tp.Gx[k] * e
                by += w * tp.Gy[k] * e
            }
            var dx = tp.hi[0] * bx + tp.hi[1] * by
            var dy = tp.hi[1] * bx + tp.hi[2] * by
            val m = max(abs(dx), abs(dy))
            val lim = h * 0.5f
            if (m > lim) {
                dx *= lim / m
                dy *= lim / m
            }
            x -= dx
            y -= dy
            if (abs(dx) < eps && abs(dy) < eps) break
        }

        if (!samp()) return null
        var ci = 0f
        for (k in 0 until n) ci += tp.Wt[k] * tp.I[k] * tp.T[k]
        val ncc = ci / (tp.tt + 1e-9f)
        return LKResult(x, y, ncc)
    }

    // Two-level (half-res then full-res) Lucas-Kanade
    fun lk2(img: FloatImage, tp: TemplateL0L1, x: Float, y: Float): LKResult? {
        val h1 = img.h1 ?: return null
        val a = lkTrack(h1.g, h1.W, h1.H, tp.l1, (x - 0.5f) / 2f, (y - 0.5f) / 2f, 15, 0.01f) ?: return null
        return lkTrack(img.g, img.W, img.H, tp.l0, a.x * 2f + 0.5f, a.y * 2f + 0.5f, 15, 0.004f)
    }

    fun mkTp2(img: FloatImage, x: Float, y: Float, P: Int): TemplateL0L1? {
        val h1 = img.h1 ?: return null
        val P1 = (P shr 1) or 1
        val l0 = mkTpl(img.g, img.W, img.H, x, y, P) ?: return null
        val l1 = mkTpl(h1.g, h1.W, h1.H, (x - 0.5f) / 2f, (y - 0.5f) / 2f, P1) ?: return null
        return TemplateL0L1(l0, l1)
    }

    // Builds Gaussian pyramid for feature flow
    fun ffPyr(g: FloatArray, W: Int, H: Int): List<PyramidLevel> {
        val L = mutableListOf(PyramidLevel(g, W, H))
        var cur = L[0]
        for (k in 1 until 6) {
            if (cur.W < 48 || cur.H < 48) break
            val h = half(cur.g, cur.W, cur.H)
            val nxt = PyramidLevel(h.g, h.W, h.H)
            L.add(nxt)
            cur = nxt
        }
        return L
    }

    fun ffBil(L: PyramidLevel, x: Float, y: Float): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        if (x0 < 0 || y0 < 0 || x0 + 1 >= L.W || y0 + 1 >= L.H) return Float.NaN
        val fx = x - x0
        val fy = y - y0
        val i = y0 * L.W + x0
        val g = L.g
        val a = g[i]
        val b = g[i + 1]
        val c = g[i + L.W]
        val d = g[i + L.W + 1]
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy
    }

    // Shi-Tomasi corners detection inside radius R
    fun ffCorners(L0: PyramidLevel, cx: Float, cy: Float, R: Float, maxN: Int): List<PointF> {
        val W = L0.W
        val H = L0.H
        val g = L0.g
        val x0 = max(4, floor(cx - R).toInt())
        val x1 = min(W - 5, ceil(cx + R).toInt())
        val y0 = max(4, floor(cy - R).toInt())
        val y1 = min(H - 5, ceil(cy + R).toInt())
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        if (w < 12 || h < 12) return emptyList()

        val n = w * h
        val Ixx = FloatArray(n)
        val Iyy = FloatArray(n)
        val Ixy = FloatArray(n)

        for (y in 0 until h) {
            val srcRow = (y0 + y) * W
            val dstRow = y * w
            for (x in 0 until w) {
                val i = srcRow + x0 + x
                val gx = (g[i + 1] - g[i - 1]) / 2f
                val gy = (g[i + W] - g[i - W]) / 2f
                val k = dstRow + x
                Ixx[k] = gx * gx
                Iyy[k] = gy * gy
                Ixy[k] = gx * gy
            }
        }

        val sc = FloatArray(n)
        var mx = 0f
        for (y in 3 until h - 3) {
            for (x in 3 until w - 3) {
                var a = 0f
                var b = 0f
                var c = 0f
                for (j in -3..3) {
                    val o = (y + j) * w + x
                    for (i in -3..3) {
                        val idx = o + i
                        a += Ixx[idx]
                        b += Ixy[idx]
                        c += Iyy[idx]
                    }
                }
                val tr = a + c
                val det = a * c - b * b
                val l = tr / 2f - sqrt(max(0f, tr * tr / 4f - det))
                sc[y * w + x] = l
                if (l > mx) mx = l
            }
        }
        if (mx <= 0f) return emptyList()

        val th = mx * 0.01f
        class Cand(val v: Float, val x: Float, val y: Float)
        val cand = mutableListOf<Cand>()
        val R2 = R * R

        for (y in 3 until h - 3) {
            for (x in 3 until w - 3) {
                val v = sc[y * w + x]
                if (v < th) continue
                val rx = x + x0 - cx
                val ry = y + y0 - cy
                if (rx * rx + ry * ry > R2) continue

                var isLocalMax = true
                for (j in -2..2) {
                    if (!isLocalMax) break
                    for (i in -2..2) {
                        if (j != 0 || i != 0) {
                            if (sc[(y + j) * w + x + i] > v) {
                                isLocalMax = false
                                break
                            }
                        }
                    }
                }
                if (isLocalMax) {
                    cand.add(Cand(v, (x + x0).toFloat(), (y + y0).toFloat()))
                }
            }
        }

        cand.sortByDescending { it.v }
        val out = mutableListOf<PointF>()
        for (c in cand) {
            var ok = true
            for (o in out) {
                val dx = o.x - c.x
                val dy = o.y - c.y
                if (dx * dx + dy * dy < 36f) {
                    ok = false
                    break
                }
            }
            if (ok) {
                out.add(PointF(c.x, c.y))
                if (out.size >= maxN) break
            }
        }
        return out
    }

    // Pyramidal Lucas-Kanade for individual feature point
    fun ffLK(A: List<PyramidLevel>, B: List<PyramidLevel>, x: Float, y: Float, r: Int = 9, iters: Int = 14): PointF? {
        val top = min(A.size, B.size) - 1
        var dx = 0f
        var dy = 0f
        val n = (2 * r + 1) * (2 * r + 1)
        val Ix = FloatArray(n)
        val Iy = FloatArray(n)
        val T = FloatArray(n)

        for (l in top downTo 0) {
            val a = A[l]
            val b = B[l]
            val s = (1 shl l).toFloat()
            val px = x / s
            val py = y / s
            var gxx = 0f
            var gxy = 0f
            var gyy = 0f
            var k = 0

            for (j in -r..r) {
                for (i in -r..r) {
                    val v = ffBil(a, px + i, py + j)
                    val vx1 = ffBil(a, px + i + 1, py + j)
                    val vx0 = ffBil(a, px + i - 1, py + j)
                    val vy1 = ffBil(a, px + i, py + j + 1)
                    val vy0 = ffBil(a, px + i, py + j - 1)
                    if (v.isNaN() || vx1.isNaN() || vx0.isNaN() || vy1.isNaN() || vy0.isNaN()) {
                        if (l == 0) return null
                        T[k] = Float.NaN
                        Ix[k] = 0f
                        Iy[k] = 0f
                        k++
                        continue
                    }
                    T[k] = v
                    val ix = (vx1 - vx0) / 2f
                    val iy = (vy1 - vy0) / 2f
                    Ix[k] = ix
                    Iy[k] = iy
                    gxx += ix * ix
                    gxy += ix * iy
                    gyy += iy * iy
                    k++
                }
            }

            val det = gxx * gyy - gxy * gxy
            if (det < 1e-3f * n) {
                if (l == 0) return null
                dx *= 2f
                dy *= 2f
                continue
            }

            for (it in 0 until iters) {
                var bx = 0f
                var by = 0f
                var pIdx = 0
                for (j in -r..r) {
                    for (i in -r..r) {
                        if (!T[pIdx].isNaN()) {
                            val v = ffBil(b, px + i + dx, py + j + dy)
                            if (!v.isNaN()) {
                                val e = T[pIdx] - v
                                bx += Ix[pIdx] * e
                                by += Iy[pIdx] * e
                            }
                        }
                        pIdx++
                    }
                }
                val ux = (gyy * bx - gxy * by) / det
                val uy = (gxx * by - gxy * bx) / det
                dx += ux
                dy += uy
                if (abs(ux) < 0.02f && abs(uy) < 0.02f) break
            }
            if (l > 0) {
                dx *= 2f
                dy *= 2f
            }
        }
        return PointF(dx, dy)
    }

    // RANSAC similarity transform (translation, rotation, scale)
    fun ffSim(src: List<PointF>, dst: List<PointF>, thr: Float): SimResult? {
        val n = src.size
        if (n < 6) return null
        var bestInliers: List<Int>? = null
        var bi = 0

        val mk = { i: Int, j: Int ->
            val zx = src[j].x - src[i].x
            val zy = src[j].y - src[i].y
            val d = zx * zx + zy * zy
            if (d < 64f) null
            else {
                val wx = dst[j].x - dst[i].x
                val wy = dst[j].y - dst[i].y
                val ar = (wx * zx + wy * zy) / d
                val ai = (wy * zx - wx * zy) / d
                val s = hypot(ar, ai)
                if (s < 0.6f || s > 1.7f) null
                else SimResult(ar, ai, dst[i].x - (ar * src[i].x - ai * src[i].y), dst[i].y - (ai * src[i].x + ar * src[i].y), 0)
            }
        }

        val inl = { m: SimResult ->
            val o = mutableListOf<Int>()
            for (k in 0 until n) {
                val px = m.ar * src[k].x - m.ai * src[k].y + m.br
                val py = m.ai * src[k].x + m.ar * src[k].y + m.bi
                if (hypot(px - dst[k].x, py - dst[k].y) < thr) {
                    o.add(k)
                }
            }
            o
        }

        val rnd = Random(12345L)
        for (t in 0 until 200) {
            val i = rnd.nextInt(n)
            val j = rnd.nextInt(n)
            if (i == j) continue
            val m = mk(i, j) ?: continue
            val o = inl(m)
            if (o.size > bi) {
                bi = o.size
                bestInliers = o
            }
        }

        val inliers = bestInliers ?: return null
        if (inliers.size < 6) return null

        // Least-squares refit on inliers
        var mxs = 0f
        var mys = 0f
        var mxd = 0f
        var myd = 0f
        for (k in inliers) {
            mxs += src[k].x
            mys += src[k].y
            mxd += dst[k].x
            myd += dst[k].y
        }
        val mCount = inliers.size.toFloat()
        mxs /= mCount
        mys /= mCount
        mxd /= mCount
        myd /= mCount

        var nr = 0f
        var ni = 0f
        var dn = 0f
        for (k in inliers) {
            val zx = src[k].x - mxs
            val zy = src[k].y - mys
            val wx = dst[k].x - mxd
            val wy = dst[k].y - myd
            nr += wx * zx + wy * zy
            ni += wy * zx - wx * zy
            dn += zx * zx + zy * zy
        }
        if (dn < 1e-6f) return null
        val ar = nr / dn
        val ai = ni / dn
        return SimResult(ar, ai, mxd - (ar * mxs - ai * mys), myd - (ai * mxs + ar * mys), inliers.size)
    }

    // One feature-flow tracking step with adaptive dual-radius search
    fun ffStep(A: List<PyramidLevel>, B: List<PyramidLevel>, x: Float, y: Float, st: ScaleState, R0: Float): FFStepResult {
        class Attempt(val m: Float, val r: Int)
        val attempts = arrayOf(Attempt(1f, 9), Attempt(1.8f, 13))

        for (at in attempts) {
            val R = max(40f, (R0 * st.sc * at.m).roundToInt().toFloat())
            val maxCorners = if (at.m > 1f) 120 else 90
            val pts = ffCorners(A[0], x, y, R, maxCorners)
            if (pts.size < 8) continue

            val src = mutableListOf<PointF>()
            val dst = mutableListOf<PointF>()
            val cycleThr = if (at.m > 1f) 2.5f else 1.5f

            for (p in pts) {
                val f = ffLK(A, B, p.x, p.y, at.r) ?: continue
                val bk = ffLK(B, A, p.x + f.x, p.y + f.y, at.r) ?: continue
                if (hypot(f.x + bk.x, f.y + bk.y) > cycleThr) continue
                src.add(p)
                dst.add(PointF(p.x + f.x, p.y + f.y))
            }
            if (src.size < 8) continue

            val M = ffSim(src, dst, if (at.m > 1f) 4f else 3f) ?: continue
            val resX = M.ar * x - M.ai * y + M.br
            val resY = M.ai * x + M.ar * y + M.bi
            val ds = hypot(M.ar, M.ai)
            return FFStepResult(ok = true, x = resX, y = resY, ds = ds, inl = M.inl, n = src.size)
        }
        return FFStepResult(ok = false)
    }

    // 30x30 Color Patch extractor
    fun colPatch(bitmap: Bitmap, x: Float, y: Float, PS: Int): ByteArray {
        val bw = bitmap.width
        val bh = bitmap.height
        val half = PS shr 1
        val x0 = (x.roundToInt() - half).coerceIn(0, max(0, bw - PS))
        val y0 = (y.roundToInt() - half).coerceIn(0, max(0, bh - PS))
        val out = ByteArray(PS * PS * 3)

        val pixels = IntArray(PS * PS)
        bitmap.getPixels(pixels, 0, PS, x0, y0, PS, PS)
        var k = 0
        for (i in 0 until (PS * PS)) {
            val p = pixels[i]
            out[k++] = ((p shr 16) and 0xFF).toByte()
            out[k++] = ((p shr 8) and 0xFF).toByte()
            out[k++] = (p and 0xFF).toByte()
        }
        return out
    }

    // Color match score: fraction of pixels matching within tolerance
    fun colScore(bitmap: Bitmap, x: Float, y: Float, ref: ByteArray, PS: Int, TOL: Int = 100): Float {
        val bw = bitmap.width
        val bh = bitmap.height
        val half = PS shr 1
        val x0 = x.roundToInt() - half
        val y0 = y.roundToInt() - half
        if (x0 < 0 || y0 < 0 || x0 + PS > bw || y0 + PS > bh) return 0f

        val pixels = IntArray(PS * PS)
        bitmap.getPixels(pixels, 0, PS, x0, y0, PS, PS)
        var m = 0
        var k = 0
        for (i in 0 until (PS * PS)) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF

            val refR = ref[k++].toInt() and 0xFF
            val refG = ref[k++].toInt() and 0xFF
            val refB = ref[k++].toInt() and 0xFF

            if (abs(r - refR) + abs(g - refG) + abs(b - refB) <= TOL) {
                m++
            }
        }
        return m.toFloat() / (PS * PS).toFloat()
    }

    // Texture contrast calculation
    fun contrast(patch: ByteArray, PS: Int): Float {
        val n = PS * PS
        val l = FloatArray(n)
        var m = 0f
        var k = 0
        for (i in 0 until n) {
            val r = patch[k++].toInt() and 0xFF
            val g = patch[k++].toInt() and 0xFF
            val b = patch[k++].toInt() and 0xFF
            val lum = r * 0.299f + g * 0.587f + b * 0.114f
            l[i] = lum
            m += lum
        }
        m /= n.toFloat()
        var q = 0f
        for (i in 0 until n) q += abs(l[i] - m)
        return q / n.toFloat()
    }

    /**
     * Real-time causal 1€ (Euro) filter with per-axis velocity noise floor and alternating
     * micro-reversal damping for smooth live preview without passing zig-zag jitter through.
     */
    class OnlineEuroFilter(smoothing: Float = 50f) {
        private val f = smoothing.coerceIn(0f, 100f)
        private val minC = 0.008f + 0.18f * (1f - f / 100f).pow(2)
        private val beta = 65f
        private val noiseFloor = 0.0024f
        private var initialized = false
        private var xh = 0f
        private var yh = 0f
        private var dx = 0f
        private var dy = 0f
        private var prevRawX = 0f
        private var prevRawY = 0f
        private var prevStepX = 0f
        private var prevStepY = 0f

        private fun al(c: Float): Float = 1f / (1f + 1f / (2f * Math.PI.toFloat() * c))
        private val ad = al(0.45f)

        fun reset(x: Float, y: Float) {
            initialized = true
            xh = x
            yh = y
            prevRawX = x
            prevRawY = y
            dx = 0f
            dy = 0f
            prevStepX = 0f
            prevStepY = 0f
        }

        fun filter(x: Float, y: Float): PointF {
            if (!initialized || f <= 0f) {
                reset(x, y)
                return PointF(x, y)
            }
            val rawStepX = x - prevRawX
            val rawStepY = y - prevRawY
            val isZigX = rawStepX * prevStepX < 0f && abs(rawStepX) <= 0.014f && abs(prevStepX) <= 0.014f
            val isZigY = rawStepY * prevStepY < 0f && abs(rawStepY) <= 0.014f && abs(prevStepY) <= 0.014f
            val targetX = if (isZigX) 0.35f * x + 0.65f * prevRawX else x
            val targetY = if (isZigY) 0.35f * y + 0.65f * prevRawY else y

            prevRawX = x
            prevRawY = y
            prevStepX = rawStepX
            prevStepY = rawStepY

            dx += ad * ((targetX - xh) - dx)
            dy += ad * ((targetY - yh) - dy)
            val effVx = max(0f, abs(dx) - noiseFloor)
            val effVy = max(0f, abs(dy) - noiseFloor)
            val ax = al(minC + beta * effVx)
            val ay = al(minC + beta * effVy)
            xh += ax * (targetX - xh)
            yh += ay * (targetY - yh)
            return PointF(xh, yh)
        }
    }

    /**
     * Suppresses alternating frame-to-frame zig-zag oscillation spikes while leaving manual keyframes,
     * steady motion, and true multi-frame direction reversals untouched.
     */
    fun despikeZigZag(
        points: List<PointF>,
        manualFlags: List<Boolean>,
        maxAmplitudeNorm: Float = 0.014f
    ): List<PointF> {
        if (points.size <= 3) return points.map { PointF(it.x, it.y) }
        var cur = points.map { PointF(it.x, it.y) }.toMutableList()
        val n = cur.size

        repeat(2) {
            val resX = FloatArray(n)
            val resY = FloatArray(n)
            val resMag = FloatArray(n)
            for (i in 1 until n - 1) {
                val mx = 0.5f * (cur[i - 1].x + cur[i + 1].x)
                val my = 0.5f * (cur[i - 1].y + cur[i + 1].y)
                resX[i] = cur[i].x - mx
                resY[i] = cur[i].y - my
                resMag[i] = hypot(resX[i], resY[i])
            }

            val next = cur.map { PointF(it.x, it.y) }.toMutableList()
            for (i in 1 until n - 1) {
                if (manualFlags.getOrElse(i) { false }) continue
                val rm = resMag[i]
                if (rm <= 1e-6f || rm > maxAmplitudeNorm) continue

                val dotPrev = resX[i] * resX[i - 1] + resY[i] * resY[i - 1]
                val dotNext = resX[i] * resX[i + 1] + resY[i] * resY[i + 1]
                val alternating = (dotPrev < 0f) || (dotNext < 0f)

                val d1x = cur[i].x - cur[i - 1].x
                val d1y = cur[i].y - cur[i - 1].y
                val d2x = cur[i + 1].x - cur[i].x
                val d2y = cur[i + 1].y - cur[i].y
                val bounce = (d1x * d2x + d1y * d2y) < 0f &&
                    i >= 2 && i + 2 < n &&
                    ((cur[i - 1].x - cur[i - 2].x) * (cur[i + 2].x - cur[i + 1].x) +
                        (cur[i - 1].y - cur[i - 2].y) * (cur[i + 2].y - cur[i + 1].y) > 0f) &&
                    hypot(cur[i + 1].x - cur[i - 1].x, cur[i + 1].y - cur[i - 1].y) <= maxAmplitudeNorm * 1.6f

                if (alternating || bounce) {
                    val mx = 0.5f * (cur[i - 1].x + cur[i + 1].x)
                    val my = 0.5f * (cur[i - 1].y + cur[i + 1].y)
                    val blend = if (dotPrev < 0f && dotNext < 0f) 0.78f else 0.65f
                    next[i] = PointF(
                        cur[i].x * (1f - blend) + mx * blend,
                        cur[i].y * (1f - blend) + my * blend
                    )
                }
            }
            cur = next
        }
        return cur
    }

    // 1€ (Euro) adaptive filter with pre-despike: strong zig-zag/jitter dampening when slow, zero lag when fast
    fun applyEuroFilter(
        points: List<PointF>,
        manualFlags: List<Boolean>,
        smoothing: Float = 35f
    ): List<PointF> {
        if (points.size <= 1 || smoothing <= 0f) return points
        val f = smoothing.coerceIn(0f, 100f)
        val minC = 0.008f + 0.18f * (1f - f / 100f).pow(2)
        // Velocity noise floor prevents sub-1.5px jitter from raising cutoff, while fast motion/reversals stay zero-lag
        val noiseFloor = 0.0018f
        val beta = 65f

        val despiked = despikeZigZag(points, manualFlags)
        val out = despiked.map { PointF(it.x, it.y) }.toMutableList()

        val al = { c: Float -> 1f / (1f + 1f / (2f * Math.PI.toFloat() * c)) }
        val ad = al(0.6f)

        val runEuro = { segment: List<PointF> ->
            val o = mutableListOf(PointF(segment[0].x, segment[0].y))
            var xh = segment[0].x
            var yh = segment[0].y
            var dx = 0f
            var dy = 0f
            for (i in 1 until segment.size) {
                dx += ad * ((segment[i].x - xh) - dx)
                dy += ad * ((segment[i].y - yh) - dy)
                val effSpeed = max(0f, hypot(dx, dy) - noiseFloor)
                val a = al(minC + beta * effSpeed)
                xh += a * (segment[i].x - xh)
                yh += a * (segment[i].y - yh)
                o.add(PointF(xh, yh))
            }
            o
        }

        var st = 0
        for (i in 1 until despiked.size) {
            if (manualFlags[i] || i == despiked.size - 1) {
                if (i - st >= 2) {
                    val seg = despiked.subList(st, i + 1)
                    val fw = runEuro(seg)
                    val bw = runEuro(seg.reversed()).reversed()
                    for (k in seg.indices) {
                        out[st + k] = PointF((fw[k].x + bw[k].x) / 2f, (fw[k].y + bw[k].y) / 2f)
                    }
                }
                st = i
            }
        }

        // Guarantee manual keyframes stay 100% exact
        for (i in points.indices) {
            if (manualFlags[i]) {
                out[i] = PointF(points[i].x, points[i].y)
            }
        }
        return out
    }
}

