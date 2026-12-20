package com.example.utils

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-accelerated OpenGL ES 2.0 fragment shader pipeline for fast mobile AI Cutout edge refinement.
 *
 * Replaces CPU per-pixel loops on supported devices with parallel GPU shaders performing:
 *  1. Pass 1 (`ERODE_FEATHER`): Trimap boundary detection, 1–2px morphological erosion (halo kill),
 *     luminance-guided edge alignment, and smooth 1–2px feathering.
 *  2. Pass 2 (`DECONTAMINATE`): Edge Color Decontamination removing old background color bleed
 *     on semi-transparent boundary/hair pixels before straight RGBA compositing.
 *
 * Gracefully returns null under headless Robolectric or unsupported GPUs so CPU [HighResCutoutMatting]
 * runs seamlessly without interrupting cutout execution.
 */
object GlCutoutMattingShader {

    private const val TAG = "GlCutoutMattingShader"

    private const val VERTEX_SHADER = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        void main() {
            vTexCoord = aTexCoord;
            gl_Position = vec4(aPosition, 0.0, 1.0);
        }
    """

    /**
     * Pass 1: Upsamples neural prob texture linearly, detects trimap transition band, applies
     * luminance/color-guided 1px-2px erosion + smooth soft feathering, storing refined alpha in RGBA.a
     * while preserving source RGB in RGBA.rgb.
     */
    private const val FRAGMENT_ERODE_FEATHER = """
        precision highp float;
        uniform sampler2D uSrcTex;
        uniform sampler2D uMaskTex;
        uniform vec2 uTexelSize;
        uniform float uErodePx;
        uniform float uFeatherPx;
        uniform float uMaskScale;
        uniform float uAdjustBias;
        uniform float uRemoveObject;
        varying vec2 vTexCoord;

        float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

        float adjustProb(float rawP) {
            float p = clamp(rawP, 0.0005, 0.9995);
            if (abs(uAdjustBias) < 0.01) return p;
            float logit = clamp(log(p / (1.0 - p)) - uAdjustBias, -10.0, 10.0);
            return 1.0 / (1.0 + exp(-logit));
        }

        void main() {
            vec4 src = texture2D(uSrcTex, vTexCoord);
            vec3 c0 = src.rgb;
            float l0 = luma(c0);
            float centerP = adjustProb(texture2D(uMaskTex, vTexCoord).r);

            // Fast deep interior/exterior check with 1-2px erosion lookahead
            vec2 eStep = uTexelSize * max(1.0, uErodePx);
            float pL = adjustProb(texture2D(uMaskTex, vTexCoord + vec2(-eStep.x, 0.0)).r);
            float pR = adjustProb(texture2D(uMaskTex, vTexCoord + vec2(eStep.x, 0.0)).r);
            float pU = adjustProb(texture2D(uMaskTex, vTexCoord + vec2(0.0, -eStep.y)).r);
            float pD = adjustProb(texture2D(uMaskTex, vTexCoord + vec2(0.0, eStep.y)).r);
            float minCross = min(centerP, min(min(pL, pR), min(pU, pD)));
            float maxCross = max(centerP, max(max(pL, pR), max(pU, pD)));

            float a = centerP;
            if (maxCross <= 0.05) {
                a = 0.0;
            } else if (minCross >= 0.94) {
                a = 1.0;
            } else {
                // Scale joint-bilateral window proportionally for 4K/8K photos so coarse mask texels snap to 1px image edges
                float range = clamp(max(6.5, uMaskScale * 1.15) * 0.5 + uFeatherPx * 0.5, 4.5, 18.0);
                float inv2RangeSq = 1.0 / (2.0 * range * range);
                float inv2SigmaSq = 1.0 / (2.0 * 0.12 * 0.12);
                float sum = 0.0;
                float wsum = 0.0;
                for (int iy = -2; iy <= 2; iy++) {
                    for (int ix = -2; ix <= 2; ix++) {
                        vec2 o = vec2(float(ix), float(iy)) * (range / 2.0);
                        vec2 q = vTexCoord + o * uTexelSize;
                        vec3 c = texture2D(uSrcTex, q).rgb;
                        float d = dot(c - c0, c - c0);
                        float dl = abs(luma(c) - l0);
                        float w = exp(-dot(o, o) * inv2RangeSq) * exp(-(d + 0.5 * dl * dl) * inv2SigmaSq);
                        float m = adjustProb(texture2D(uMaskTex, q).r);
                        sum += w * m;
                        wsum += w;
                    }
                }
                float guided = sum / max(wsum, 0.0001);
                float bandHalf = clamp(0.15 + 0.015 * uFeatherPx, 0.14, 0.44);
                float edgeLo = 0.53 - bandHalf;
                float edgeHi = 0.53 + bandHalf;
                a = smoothstep(edgeLo, edgeHi, mix(guided, minCross, clamp(0.45 * uErodePx, 0.0, 0.65)));
                a = max(a, smoothstep(0.94, 1.0, centerP));

                // 16-angle x 2-ring local FG/BG covariance matting + v5 hairBoost (0.75)
                vec3 Fs = vec3(0.0), F2 = vec3(0.0), Bs = vec3(0.0);
                float Fw = 0.0, Bw = 0.0;
                float matteR = max(6.0, range * 1.4);
                for (int rIdx = 0; rIdx < 2; rIdx++) {
                    float rad = matteR * (rIdx == 0 ? 0.5 : 1.0);
                    for (int k = 0; k < 16; k++) {
                        float ang = 6.2831853 * float(k) / 16.0;
                        vec2 q = vTexCoord + vec2(cos(ang), sin(ang)) * rad * uTexelSize;
                        float mq = adjustProb(texture2D(uMaskTex, q).r);
                        vec3 cq = texture2D(uSrcTex, q).rgb;
                        float wf = smoothstep(0.68, 0.94, mq);
                        float wb = 1.0 - smoothstep(0.06, 0.32, mq);
                        Fs += wf * cq;
                        F2 += wf * cq * cq;
                        Fw += wf;
                        Bs += wb * cq;
                        Bw += wb;
                    }
                }
                vec3 F = Fs / max(Fw, 0.0001);
                vec3 B = Bs / max(Bw, 0.0001);
                vec3 dCol = F - B;
                float dd = dot(dCol, dCol);
                vec3 vF = max(F2 / max(Fw, 0.0001) - F * F, vec3(0.0));
                float ratio = sqrt(vF.r + vF.g + vF.b) / sqrt(max(dd, 0.0001));
                float am = clamp(dot(c0 - B, dCol) / max(dd, 0.0001), 0.0, 1.0);
                float resid = length(c0 - (B + am * dCol));
                float rt = centerP < 0.10 ? 0.09 : 0.16;
                float conf = step(1.5, Fw) * step(1.5, Bw) * smoothstep(0.08, 0.20, sqrt(dd))
                    * (1.0 - smoothstep(rt * 0.4, rt, resid))
                    * (1.0 - smoothstep(0.86, 0.98, centerP))
                    * (1.0 - smoothstep(0.50, 0.95, ratio));
                a = mix(a, am, conf * 0.92);

                if (centerP > 0.05 && centerP < 0.90) {
                    float distToFg = length(c0 - F);
                    float distToBg = length(c0 - B);
                    if (distToFg < distToBg * 0.74 && sqrt(dd) > 0.10) {
                        float strandAlpha = clamp(1.0 - (distToFg / max(distToBg, 0.0001)), 0.0, 1.0);
                        a = max(a, strandAlpha * 0.84 * smoothstep(0.05, 0.35, centerP));
                    }
                }
            }

            if (uRemoveObject > 0.5) {
                a = 1.0 - a;
            }
            gl_FragColor = vec4(c0, clamp(a * src.a, 0.0, 1.0));
        }
    """

    /**
     * Pass 2 (v5 FS_COMPOSITE): 12-tap ring pure-foreground edge-halo color decontamination (decon=0.90).
     */
    private const val FRAGMENT_DECONTAM = """
        precision highp float;
        uniform sampler2D uPassTex;
        uniform vec2 uTexelSize;
        varying vec2 vTexCoord;

        void main() {
            vec4 c = texture2D(uPassTex, vTexCoord);
            float a = c.a;
            if (a <= 0.004) {
                gl_FragColor = vec4(0.0, 0.0, 0.0, 0.0);
                return;
            }
            if (a >= 0.985) {
                gl_FragColor = vec4(c.rgb, 1.0);
                return;
            }

            vec3 acc = vec3(0.0);
            float n = 0.0;
            for (int i = 0; i < 12; i++) {
                float t = 6.2831853 * float(i) / 12.0;
                vec2 d = vec2(cos(t), sin(t)) * uTexelSize * 5.5;
                vec4 nc = texture2D(uPassTex, vTexCoord + d);
                if (nc.a >= 0.97) {
                    acc += nc.rgb;
                    n += 1.0;
                }
            }
            vec3 outRgb = c.rgb;
            if (n > 0.0) {
                outRgb = mix(outRgb, acc / n, (1.0 - a) * 0.90);
            }
            gl_FragColor = vec4(clamp(outRgb, 0.0, 1.0), a);
        }
    """

    private val glExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "Glowmotion-GLMatting").apply { isDaemon = true }
        }
    }

    private var eglDisplay: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var eglSurface: EGLSurface? = null
    private var eglConfig: EGLConfig? = null
    private var maxTextureSize: Int = 4096
    private var glDisabledPermanently: Boolean = false

    private var erodeProgram: Int = 0
    private var decontamProgram: Int = 0
    private var quadBuffer: FloatBuffer? = null

    fun isAvailable(): Boolean {
        if (glDisabledPermanently) return false
        return !Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    }

    /**
     * Runs GPU-accelerated Erode + Soft Feather + Color Decontamination + RGBA composite
     * for [sourceBitmap] paired with low-res neural [probGrid] (`maskW x maskH`).
     * Returns null if GPU context or texture size isn't supported so caller falls back to CPU.
     */
    fun refineAndCompositeOnGpu(
        sourceBitmap: Bitmap,
        probGrid: FloatArray,
        maskW: Int,
        maskH: Int,
        dstW: Int,
        dstH: Int,
        removeObject: Boolean,
        erodePx: Float,
        featherPx: Float
    ): HighResCutoutMatting.SharpCutoutOutput? {
        if (!isAvailable() || sourceBitmap.isRecycled) return null
        if (dstW <= 0 || dstH <= 0 || maskW <= 0 || maskH <= 0 || probGrid.size < maskW * maskH) return null

        val future = glExecutor.submit(Callable<HighResCutoutMatting.SharpCutoutOutput?> {
            runCatching {
                if (!ensureGlContext()) return@runCatching null
                if (max(dstW, dstH) > min(maxTextureSize, 4096)) {
                    return@runCatching null
                }

                // Prepare upscaled source ARGB bitmap at target dims if needed
                val srcForTex = if (sourceBitmap.width == dstW && sourceBitmap.height == dstH &&
                    sourceBitmap.config == Bitmap.Config.ARGB_8888
                ) {
                    sourceBitmap
                } else {
                    HighResCutoutMatting.upscaleSourceBitmapProgressive(sourceBitmap, dstW, dstH)
                }
                val ownsSrcTex = srcForTex !== sourceBitmap

                // Pack probGrid into R-channel ARGB bitmap for GL_LINEAR hardware texture filtering
                val maskPixels = IntArray(maskW * maskH)
                for (i in maskPixels.indices) {
                    val v = (probGrid[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                    maskPixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                val maskBmp = Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888).apply {
                    setPixels(maskPixels, 0, maskW, 0, 0, maskW, maskH)
                }

                val texIds = IntArray(4) // 0=src, 1=mask, 2=fbo1Tex, 3=fbo2Tex
                val fboIds = IntArray(2)
                try {
                    GLES20.glGenTextures(4, texIds, 0)
                    GLES20.glGenFramebuffers(2, fboIds, 0)

                    // Upload Source
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
                    configureClampLinearTexture()
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, srcForTex, 0)

                    // Upload Mask
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[1])
                    configureClampLinearTexture()
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, maskBmp, 0)

                    // Allocate FBO1 + FBO2 color attachments
                    setupColorFbo(fboIds[0], texIds[2], dstW, dstH)
                    setupColorFbo(fboIds[1], texIds[3], dstW, dstH)

                    val qb = quadBuffer ?: createFullQuadBuffer().also { quadBuffer = it }

                    // PASS 1: Erode + Soft Feather -> FBO1
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
                    GLES20.glViewport(0, 0, dstW, dstH)
                    GLES20.glUseProgram(erodeProgram)

                    bindQuadAttributes(erodeProgram, qb)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(erodeProgram, "uSrcTex"), 0)

                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[1])
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(erodeProgram, "uMaskTex"), 1)

                    GLES20.glUniform2f(
                        GLES20.glGetUniformLocation(erodeProgram, "uTexelSize"),
                        1f / dstW.toFloat(),
                        1f / dstH.toFloat()
                    )
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(erodeProgram, "uErodePx"), erodePx.coerceIn(0f, 3f))
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(erodeProgram, "uFeatherPx"), featherPx.coerceIn(0.5f, 12f))
                    val maskScale = max(dstW.toFloat() / maskW.toFloat(), dstH.toFloat() / maskH.toFloat()).coerceIn(1f, 16f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(erodeProgram, "uMaskScale"), maskScale)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(erodeProgram, "uAdjustBias"), 0f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(erodeProgram, "uRemoveObject"), if (removeObject) 1f else 0f)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                    // PASS 2: Edge Color Decontamination -> FBO2
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[1])
                    GLES20.glViewport(0, 0, dstW, dstH)
                    GLES20.glUseProgram(decontamProgram)

                    bindQuadAttributes(decontamProgram, qb)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[2])
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(decontamProgram, "uPassTex"), 0)
                    GLES20.glUniform2f(
                        GLES20.glGetUniformLocation(decontamProgram, "uTexelSize"),
                        1f / dstW.toFloat(),
                        1f / dstH.toFloat()
                    )
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                    // Read back straight RGBA pixels & assemble ARGB_8888 Bitmap
                    val totalPx = dstW * dstH
                    val readBuf = ByteBuffer.allocateDirect(totalPx * 4).order(ByteOrder.nativeOrder())
                    GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
                    GLES20.glReadPixels(0, 0, dstW, dstH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readBuf)
                    readBuf.rewind()

                    val rgbaBytes = ByteArray(totalPx * 4)
                    readBuf.get(rgbaBytes)

                    val argbPixels = IntArray(totalPx)
                    var transparent = 0
                    var translucent = 0
                    var opaque = 0
                    var bi = 0
                    for (i in 0 until totalPx) {
                        val r = rgbaBytes[bi].toInt() and 0xFF
                        val g = rgbaBytes[bi + 1].toInt() and 0xFF
                        val b = rgbaBytes[bi + 2].toInt() and 0xFF
                        val a = rgbaBytes[bi + 3].toInt() and 0xFF
                        bi += 4
                        if (a == 0) {
                            argbPixels[i] = 0
                            transparent++
                        } else {
                            if (a == 255) opaque++ else translucent++
                            argbPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }

                    val outBmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
                    outBmp.setPixels(argbPixels, 0, dstW, 0, 0, dstW, dstH)
                    HighResCutoutMatting.SharpCutoutOutput(
                        bitmap = outBmp,
                        transparentPixels = transparent,
                        translucentPixels = translucent,
                        opaquePixels = opaque
                    )
                } finally {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    GLES20.glDeleteFramebuffers(2, fboIds, 0)
                    GLES20.glDeleteTextures(4, texIds, 0)
                    if (!maskBmp.isRecycled) maskBmp.recycle()
                    if (ownsSrcTex && !srcForTex.isRecycled) srcForTex.recycle()
                }
            }.onFailure { err ->
                Log.w(TAG, "GL matting fallback to CPU: ${err.message}")
            }.getOrNull()
        })

        return runCatching { future.get(3500L, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private fun ensureGlContext(): Boolean {
        val curCtx = eglContext
        val curDisp = eglDisplay
        val curSurf = eglSurface
        if (curCtx != null && curCtx != EGL14.EGL_NO_CONTEXT &&
            curDisp != null && curDisp != EGL14.EGL_NO_DISPLAY &&
            curSurf != null && curSurf != EGL14.EGL_NO_SURFACE &&
            erodeProgram != 0 && decontamProgram != 0
        ) {
            if (EGL14.eglMakeCurrent(curDisp, curSurf, curSurf, curCtx)) {
                return true
            }
        }
        val disp = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        eglDisplay = disp
        if (disp == null || disp == EGL14.EGL_NO_DISPLAY) {
            glDisabledPermanently = true
            return false
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(disp, version, 0, version, 1)) {
            glDisabledPermanently = true
            return false
        }
        val cfgAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numCfg = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, configs, 0, 1, numCfg, 0) || numCfg[0] == 0) {
            glDisabledPermanently = true
            return false
        }
        eglConfig = configs[0]
        val ctxAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            glDisabledPermanently = true
            return false
        }
        val pbufAttrs = intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufAttrs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE ||
            !EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        ) {
            glDisabledPermanently = true
            return false
        }
        val maxTex = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        if (maxTex[0] > 0) maxTextureSize = maxTex[0]

        erodeProgram = compileProgram(VERTEX_SHADER, FRAGMENT_ERODE_FEATHER)
        decontamProgram = compileProgram(VERTEX_SHADER, FRAGMENT_DECONTAM)
        if (erodeProgram == 0 || decontamProgram == 0) {
            glDisabledPermanently = true
            return false
        }
        return true
    }

    private fun configureClampLinearTexture() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun setupColorFbo(fboId: Int, texId: Int, width: Int, height: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        configureClampLinearTexture()
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texId, 0
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            throw IllegalStateException("GL FBO incomplete status=$status")
        }
    }

    private fun createFullQuadBuffer(): FloatBuffer {
        // x, y, u, v (non-flipped so Bitmap top row v=0 maps to GL bottom y=-1 -> glReadPixels reads top-down!)
        val coords = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f
        )
        return ByteBuffer.allocateDirect(coords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(coords)
                position(0)
            }
    }

    private fun bindQuadAttributes(program: Int, qb: FloatBuffer) {
        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        qb.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, qb)
        qb.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, qb)
    }

    private fun compileProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            Log.w(TAG, "GL program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.w(TAG, "GL shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
