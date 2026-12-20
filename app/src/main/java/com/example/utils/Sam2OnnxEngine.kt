package com.example.utils

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtProvider
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.EnumSet
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Sam2ModelNotReadyException(message: String) : IllegalStateException(message)

class UnsupportedOnnxOperatorException(
    val graphName: String,
    message: String
) : IllegalStateException(message)

data class Sam2PromptPoint(
    val objectId: Int = 1,
    val normX: Float,
    val normY: Float,
    val isPositive: Boolean = true,
    val frameTimeSecs: Float? = null
)

data class Sam2BoxPrompt(
    val objectId: Int = 1,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
)

data class Sam2PromptGroup(
    val objectId: Int = 1,
    val points: List<Sam2PromptPoint> = emptyList(),
    val box: Sam2BoxPrompt? = null
)

data class Sam2VisionFeatures(
    val srcW: Int,
    val srcH: Int,
    val feats0: FloatArray,
    val feats1: FloatArray,
    val feats2: FloatArray,
    val feats2NoMem: FloatArray,
    val visionPosEmbed: FloatArray
)

data class Sam2DecodedMask(
    val objectId: Int,
    val lowResMask256: FloatArray,
    val highResMask512: FloatArray,
    val iou: Float,
    val objectScoreLogit: Float,
    val objectPointer256: FloatArray
)

data class Sam2DecodedCandidates(
    val objectId: Int,
    val candidateMasks512: Array<FloatArray>,
    val iouPreds: FloatArray,
    val objectScoreLogit: Float,
    val objectPointers256: Array<FloatArray>
)

data class Sam2FrameTiming(
    val encoderMs: Float,
    val decoderMs: Float,
    val memoryAttentionMs: Float,
    val memoryEncoderMs: Float,
    val refinementMs: Float,
    val acceleratorStatus: String,
    val imagePreprocessMs: Float = 0f,
    val promptProposalMs: Float = 0f,
    val previewRenderMs: Float = 0f
)

data class Sam2FrameTrackingResult(
    val width: Int,
    val height: Int,
    val combinedAlphaMask: ByteArray,
    val perObjectMasks: Map<Int, ByteArray>,
    val centroidX: Float,
    val centroidY: Float,
    val coverageFraction: Float,
    val averageIou: Float,
    val anyObjectLostOrOccluded: Boolean,
    val trackedObjectIds: Set<Int> = perObjectMasks.keys,
    val timing: Sam2FrameTiming? = null
)

/**
 * Backend abstraction for the 5-graph SAM 3.1 / EfficientTAM-Ti 512 video segmentation pipeline:
 * 1) image_encoder.onnx (`vision_encoder`)
 * 2) prompt_encoder.onnx
 * 3) mask_decoder.onnx
 * 4) memory_encoder.onnx
 * 5) memory_attention.onnx
 *
 * Production uses [AndroidOrtSam2Backend] backed by `onnxruntime-android:1.32.0`.
 */
interface Sam2Backend : AutoCloseable {
    val imageSize: Int
    val memoryFrames: Int
    val featSize: Int get() = (imageSize / 16).coerceAtLeast(1)
    val spatialTokens: Int get() = 1024
    val totalMemoryTokens: Int get() = memoryFrames * spatialTokens + AndroidOrtSam2Backend.MAX_POINTERS * 4
    val memoryTemporalPosEnc: Array<FloatArray>
    val acceleratorStatus: String get() = "CPU"
    val usesDynamicMemoryLayout: Boolean get() = false

    fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures
    fun encodeImageIntoReusable(bitmap: Bitmap): Sam2VisionFeatures = encodeImage(bitmap)
    fun lastPreprocessMs(): Float = 0f
    fun releaseVideoTrackingSessions() {}
    fun isClosed(): Boolean = false

    fun decodeMask(
        feats0: FloatArray,
        feats1: FloatArray,
        feats2Cond: FloatArray,
        points: FloatArray,
        labels: IntArray,
        numPoints: Int,
        objectId: Int
    ): Sam2DecodedMask

    fun decodeMaskCandidates(
        feats0: FloatArray,
        feats1: FloatArray,
        feats2Cond: FloatArray,
        points: FloatArray,
        labels: IntArray,
        numPoints: Int,
        objectId: Int
    ): Sam2DecodedCandidates {
        val single = decodeMask(feats0, feats1, feats2Cond, points, labels, numPoints, objectId)
        return Sam2DecodedCandidates(
            objectId = objectId,
            candidateMasks512 = arrayOf(single.highResMask512),
            iouPreds = floatArrayOf(single.iou),
            objectScoreLogit = single.objectScoreLogit,
            objectPointers256 = arrayOf(single.objectPointer256)
        )
    }

    fun encodeMemory(
        feats2: FloatArray,
        highResMask512: FloatArray,
        objectScoreLogit: Float,
        binarize: Float
    ): Pair<FloatArray, FloatArray>

    fun attendMemory(
        currentVisionFeatures: FloatArray,
        currentVisionPos: FloatArray,
        memory: FloatArray,
        memoryPos: FloatArray
    ): FloatArray

    fun attendMemoryDynamic(
        currFeatures: FloatArray,
        currPos: FloatArray,
        spatialMemory: FloatArray,
        spatialMemoryPos: FloatArray,
        numMemorySlots: Int,
        objPtrTokens: FloatArray,
        numObjPtrs: Int
    ): FloatArray = throw UnsupportedOperationException("Dynamic memory attention not supported by legacy backend")

    fun encodePointerTemporalPos(normalizedDiffs16: FloatArray): FloatArray
}

class AndroidOrtSam2Backend(
    context: Context,
    private val allowNnapiVision: Boolean = true
) : Sam2Backend {

    companion object {
        private const val TAG = "AndroidOrtSam2Backend"
        const val MEM_SLOTS = 7
        const val SPATIAL_TOKENS = 1024
        const val MEM_CHANNELS = 64
        const val VISION_CHANNELS = 256
        const val MAX_POINTERS = 16
        const val TOTAL_MEMORY_TOKENS = MEM_SLOTS * SPATIAL_TOKENS + MAX_POINTERS * 4
        private const val MASK_INPUT_SIZE = 128
        private const val PROMPT_POINTS_FIXED = 2
        private const val NUM_MASK_HEADS = 3

        @Volatile
        private var nativeLibsPreloaded = false

        private fun ensureNativeLibsPreloaded() {
            if (nativeLibsPreloaded) return
            synchronized(this) {
                if (nativeLibsPreloaded) return
                runCatching { System.loadLibrary("onnxruntime") }
                runCatching { System.loadLibrary("onnxruntime4j_jni") }
                nativeLibsPreloaded = true
            }
        }

        internal fun parseFloatNpy(file: File): FloatArray {
            val bytes = file.readBytes()
            if (bytes.size < 10 ||
                bytes[0] != 0x93.toByte() ||
                bytes[1] != 'N'.code.toByte() ||
                bytes[2] != 'U'.code.toByte() ||
                bytes[3] != 'M'.code.toByte() ||
                bytes[4] != 'P'.code.toByte() ||
                bytes[5] != 'Y'.code.toByte()
            ) {
                throw IllegalStateException("Invalid NPY header in ${file.name}")
            }
            val major = bytes[6].toInt() and 0xFF
            val headerLen: Int
            val dataStart: Int
            if (major <= 1) {
                headerLen = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
                dataStart = 10 + headerLen
            } else {
                headerLen = (bytes[8].toInt() and 0xFF) or
                    ((bytes[9].toInt() and 0xFF) shl 8) or
                    ((bytes[10].toInt() and 0xFF) shl 16) or
                    ((bytes[11].toInt() and 0xFF) shl 24)
                dataStart = 12 + headerLen
            }
            val payloadBytes = (bytes.size - dataStart).coerceAtLeast(0)
            val floatCount = payloadBytes / 4
            val fb = ByteBuffer.wrap(bytes, dataStart, floatCount * 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asFloatBuffer()
            return FloatArray(floatCount).also { fb.get(it) }
        }
    }

    private val appContext: Context = context.applicationContext ?: context
    private val env: OrtEnvironment
    private val cpuThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    private val availableProviders: EnumSet<OrtProvider>

    private val sessionLock = Any()
    @Volatile
    private var closedFlag: Boolean = false

    override fun isClosed(): Boolean = closedFlag

    @Volatile
    private var visionEncoder: OrtSession? = null
    @Volatile
    private var promptEncoder: OrtSession? = null
    @Volatile
    private var maskDecoder: OrtSession? = null
    @Volatile
    private var memoryEncoder: OrtSession? = null
    @Volatile
    private var memoryAttention: OrtSession? = null

    @Volatile
    private var visionUsesNnapi: Boolean = false

    @Volatile
    private var nnapiSanityChecked: Boolean = false

    @Volatile
    private var nnapiRunCount: Int = 0

    @Volatile
    private var nnapiSpeedChecked: Boolean = false

    @Volatile
    override var acceleratorStatus: String = "CPU"
        private set

    override val usesDynamicMemoryLayout: Boolean = true
    override val imageSize: Int = 512
    override val memoryFrames: Int = MEM_SLOTS
    override val featSize: Int = 32
    override val spatialTokens: Int = SPATIAL_TOKENS
    override val totalMemoryTokens: Int = TOTAL_MEMORY_TOKENS

    private val imageMean = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val imageStd = floatArrayOf(0.229f, 0.224f, 0.225f)
    private val normLutR = FloatArray(256) { i -> (i / 255f - imageMean[0]) / imageStd[0] }
    private val normLutG = FloatArray(256) { i -> (i / 255f - imageMean[1]) / imageStd[1] }
    private val normLutB = FloatArray(256) { i -> (i / 255f - imageMean[2]) / imageStd[2] }
    override val memoryTemporalPosEnc: Array<FloatArray>
    internal val noObjPtr256: FloatArray

    private val encodeLock = Any()
    private val reusablePixels = IntArray(imageSize * imageSize)
    private val reusableChw = FloatArray(3 * imageSize * imageSize)
    private var reusableEncoderBitmap: Bitmap? = null
    private var reusableEncoderCanvas: Canvas? = null
    private val reusableScalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val reusableSrcRect = Rect()
    private val reusableDstRect = Rect(0, 0, imageSize, imageSize)

    // Single reusable feature buffers (~2.1 MB total at 512x512 -> 32x32x256)
    private var reusableVisionFeatures: FloatArray? = null
    private var reusableVisionPos: FloatArray? = null

    // Pooled decoder/memory scratch arrays to avoid multi-MB GC churn per frame
    private var reusableCandidateMasks512: Array<FloatArray>? = null
    private var reusableHeadPtrs256: Array<FloatArray>? = null
    private var reusableMemFeatChw: FloatArray? = null
    private var reusableMemPosChw: FloatArray? = null
    private var reusableAttendOut: FloatArray? = null

    // Cached learned zero-prompt embeddings from prompt_encoder for mask tracking without click prompts
    private var cachedZeroSparseEmbed: FloatArray? = null
    private var cachedZeroDenseEmbed: FloatArray? = null
    private val zeroMaskInput128 = FloatArray(MASK_INPUT_SIZE * MASK_INPUT_SIZE)
    private val reusableMaskInput128 = FloatArray(MASK_INPUT_SIZE * MASK_INPUT_SIZE)

    @Volatile
    private var lastMeasuredPreprocessMs: Float = 0f

    init {
        if (!Sam2ModelManager.areAllModelsVerified(appContext)) {
            throw Sam2ModelNotReadyException(
                "EfficientTAM-Ti 512 ONNX models are not installed/verified in filesDir/ai_models/."
            )
        }

        val tposFlat = parseFloatNpy(Sam2ModelManager.artifactFile(appContext, "maskmem_tpos_enc"))
        memoryTemporalPosEnc = Array(MEM_SLOTS) { r ->
            val off = r * MEM_CHANNELS
            if (off + MEM_CHANNELS <= tposFlat.size) {
                tposFlat.copyOfRange(off, off + MEM_CHANNELS)
            } else {
                FloatArray(MEM_CHANNELS)
            }
        }
        noObjPtr256 = parseFloatNpy(Sam2ModelManager.artifactFile(appContext, "no_obj_ptr")).let { arr ->
            if (arr.size >= 256) arr.copyOf(256) else FloatArray(256)
        }

        // Remove any legacy `.ort` disk cache from earlier builds to reclaim ~80 MB storage
        runCatching {
            val staleOrtDir = File(Sam2ModelManager.modelsRootDir(appContext), "ort_cache")
            if (staleOrtDir.exists()) staleOrtDir.deleteRecursively()
        }

        ensureNativeLibsPreloaded()
        env = OrtEnvironment.getEnvironment()
        availableProviders = runCatching { OrtEnvironment.getAvailableProviders() }
            .getOrElse { EnumSet.of(OrtProvider.CPU) }

        acceleratorStatus = buildString {
            append(if (OrtProvider.XNNPACK in availableProviders) "XNNPACK+CPU_FP32_LAZY" else "CPU_FP32_LAZY")
            append(" (threads=$cpuThreads, providers=${availableProviders.joinToString(",") { it.name }})")
        }
        Log.i(TAG, "Initialized lazy EfficientTAM-Ti 512 ORT backend: $acceleratorStatus")
    }

    override fun lastPreprocessMs(): Float = lastMeasuredPreprocessMs

    private fun ensureOpenLocked() {
        if (closedFlag) throw kotlinx.coroutines.CancellationException("EfficientTAM backend closed")
    }

    private fun getOrOpenVisionEncoderLocked(): OrtSession {
        ensureOpenLocked()
        visionEncoder?.let { return it }
        // NNAPI is deprecated on Android 15 (API 35+) and often falls back to slow subgraph partitioning
        val canTryNnapi = allowNnapiVision &&
            OrtProvider.NNAPI in availableProviders &&
            Build.VERSION.SDK_INT in Build.VERSION_CODES.P..Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        val (vSession, vNnapi) = createVisionEncoderSession(useNnapiFp16 = canTryNnapi)
        visionEncoder = vSession
        visionUsesNnapi = vNnapi
        acceleratorStatus = buildString {
            append(if (vNnapi) "NNAPI_FP16+XNNPACK" else if (OrtProvider.XNNPACK in availableProviders) "XNNPACK+CPU_FP32" else "CPU_FP32")
            append(" (threads=$cpuThreads, providers=${availableProviders.joinToString(",") { it.name }})")
        }
        return vSession
    }

    private fun getOrOpenPromptEncoderLocked(): OrtSession {
        ensureOpenLocked()
        return promptEncoder ?: openOptimizedCpuGraph(
            artifactId = "prompt_encoder",
            optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
            shrinkArenaAfterRun = false
        ).also { promptEncoder = it }
    }

    private fun getOrOpenMaskDecoderLocked(): OrtSession {
        ensureOpenLocked()
        return maskDecoder ?: openOptimizedCpuGraph(
            artifactId = "mask_decoder",
            optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
            shrinkArenaAfterRun = false
        ).also { maskDecoder = it }
    }

    private fun getOrOpenMemoryEncoderLocked(): OrtSession {
        ensureOpenLocked()
        return memoryEncoder ?: openOptimizedCpuGraph(
            artifactId = "memory_encoder",
            optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
            shrinkArenaAfterRun = true
        ).also { memoryEncoder = it }
    }

    private fun getOrOpenMemoryAttentionLocked(): OrtSession {
        ensureOpenLocked()
        return memoryAttention ?: openOptimizedCpuGraph(
            artifactId = "memory_attention",
            optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
            shrinkArenaAfterRun = true,
            dynamicShapes = true
        ).also { memoryAttention = it }
    }

    override fun releaseVideoTrackingSessions() {
        synchronized(sessionLock) {
            runCatching { memoryEncoder?.close() }
            memoryEncoder = null
            runCatching { memoryAttention?.close() }
            memoryAttention = null
            reusableMemFeatChw = null
            reusableMemPosChw = null
            reusableAttendOut = null
        }
    }

    private fun createCpuXnnpackOptions(
        optLevel: OrtSession.SessionOptions.OptLevel,
        shrinkArenaAfterRun: Boolean = true,
        dynamicShapes: Boolean = false
    ): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setOptimizationLevel(optLevel)
            setIntraOpNumThreads(cpuThreads)
            setInterOpNumThreads(1)
            setMemoryPatternOptimization(!dynamicShapes)
            setCPUArenaAllocator(!dynamicShapes)
            runCatching { addConfigEntry("session.inter_op.allow_spinning", "0") }
            if (shrinkArenaAfterRun && !dynamicShapes) {
                runCatching { addConfigEntry("session.memory.enable_memory_arena_shrinkage", "cpu:0") }
            }
            if (OrtProvider.XNNPACK in availableProviders) {
                try {
                    addXnnpack(mapOf("intra_op_num_threads" to cpuThreads.toString()))
                } catch (t: Throwable) {
                    Log.d(TAG, "XNNPACK provider skipped: ${t.message}")
                }
            }
        }
    }

    private fun createVisionEncoderSession(useNnapiFp16: Boolean): Pair<OrtSession, Boolean> {
        val modelFile = Sam2ModelManager.artifactFile(appContext, "vision_encoder")
        if (useNnapiFp16) {
            val nnapiOpts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setIntraOpNumThreads(cpuThreads)
                setInterOpNumThreads(1)
                runCatching { addConfigEntry("session.inter_op.allow_spinning", "0") }
                runCatching { addConfigEntry("session.memory.enable_memory_arena_shrinkage", "cpu:0") }
                try {
                    addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                } catch (t: Throwable) {
                    Log.w(TAG, "NNAPI FP16 unavailable, will use XNNPACK+CPU: ${t.message}")
                }
                if (OrtProvider.XNNPACK in availableProviders) {
                    runCatching { addXnnpack(mapOf("intra_op_num_threads" to cpuThreads.toString())) }
                }
            }
            try {
                val sess = env.createSession(modelFile.absolutePath, nnapiOpts)
                nnapiOpts.close()
                return sess to true
            } catch (t: Throwable) {
                nnapiOpts.close()
                Log.w(TAG, "NNAPI FP16 session creation failed for vision_encoder; falling back to XNNPACK+CPU: ${t.message}")
            }
        }
        return openOptimizedCpuGraph(
            artifactId = "vision_encoder",
            optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
            shrinkArenaAfterRun = true
        ) to false
    }

    private fun openOptimizedCpuGraph(
        artifactId: String,
        optLevel: OrtSession.SessionOptions.OptLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
        shrinkArenaAfterRun: Boolean = true,
        dynamicShapes: Boolean = false
    ): OrtSession {
        val file: File = Sam2ModelManager.artifactFile(appContext, artifactId)
        val opts = createCpuXnnpackOptions(
            optLevel = optLevel,
            shrinkArenaAfterRun = shrinkArenaAfterRun,
            dynamicShapes = dynamicShapes
        )
        return try {
            env.createSession(file.absolutePath, opts)
        } catch (t: Throwable) {
            if (optLevel != OrtSession.SessionOptions.OptLevel.BASIC_OPT) {
                Log.w(TAG, "$optLevel failed for $artifactId (${t.message}); retrying BASIC_OPT")
                return openOptimizedCpuGraph(
                    artifactId = artifactId,
                    optLevel = OrtSession.SessionOptions.OptLevel.BASIC_OPT,
                    shrinkArenaAfterRun = shrinkArenaAfterRun,
                    dynamicShapes = dynamicShapes
                )
            }
            val msg = t.message ?: t.toString()
            if (msg.contains("op", ignoreCase = true) ||
                msg.contains("kernel", ignoreCase = true) ||
                msg.contains("schema", ignoreCase = true) ||
                msg.contains("NotImplemented", ignoreCase = true)
            ) {
                throw UnsupportedOnnxOperatorException(artifactId, "Unsupported ONNX op in $artifactId: $msg")
            }
            throw t
        } finally {
            runCatching { opts.close() }
        }
    }

    private fun isFeatureTensorSane(feats: FloatArray): Boolean {
        if (feats.isEmpty()) return false
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        val step = max(1, feats.size / 256)
        var i = 0
        while (i < feats.size) {
            val v = feats[i]
            if (!v.isFinite()) return false
            if (v < minV) minV = v
            if (v > maxV) maxV = v
            i += step
        }
        return (maxV - minV) > 1e-4f
    }

    override fun encodeImage(bitmap: Bitmap): Sam2VisionFeatures = encodeImageInternal(bitmap, reuseBuffers = false)

    override fun encodeImageIntoReusable(bitmap: Bitmap): Sam2VisionFeatures = encodeImageInternal(bitmap, reuseBuffers = true)

    private fun copyFloatBufferInto(src: FloatBuffer, reusable: FloatArray?, onAlloc: (FloatArray) -> Unit): FloatArray {
        val count = src.remaining()
        val dst = reusable?.takeIf { it.size == count } ?: FloatArray(count).also(onAlloc)
        src.get(dst, 0, count)
        return dst
    }

    private fun encodeImageInternal(bitmap: Bitmap, reuseBuffers: Boolean): Sam2VisionFeatures = synchronized(encodeLock) {
        if (closedFlag) throw kotlinx.coroutines.CancellationException("EfficientTAM backend closed")
        val prepT0 = System.nanoTime()
        val sz = imageSize
        val pixels = reusablePixels
        if (bitmap.width == sz && bitmap.height == sz) {
            bitmap.getPixels(pixels, 0, sz, 0, 0, sz, sz)
        } else {
            val scratchBmp = reusableEncoderBitmap?.takeIf { !it.isRecycled && it.width == sz && it.height == sz }
                ?: Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888).also {
                    reusableEncoderBitmap = it
                    reusableEncoderCanvas = Canvas(it)
                }
            val canvas = reusableEncoderCanvas ?: Canvas(scratchBmp).also { reusableEncoderCanvas = it }
            reusableSrcRect.set(0, 0, bitmap.width, bitmap.height)
            canvas.drawBitmap(bitmap, reusableSrcRect, reusableDstRect, reusableScalePaint)
            scratchBmp.getPixels(pixels, 0, sz, 0, 0, sz, sz)
        }

        val planeSize = sz * sz
        val plane2 = planeSize * 2
        val chw = reusableChw
        val lutR = normLutR
        val lutG = normLutG
        val lutB = normLutB
        for (i in 0 until planeSize) {
            val c = pixels[i]
            chw[i] = lutR[(c ushr 16) and 0xFF]
            chw[planeSize + i] = lutG[(c ushr 8) and 0xFF]
            chw[plane2 + i] = lutB[c and 0xFF]
        }
        lastMeasuredPreprocessMs = (System.nanoTime() - prepT0) / 1_000_000f

        synchronized(sessionLock) {
            var session = getOrOpenVisionEncoderLocked()

            fun runVisionLocked(): Sam2VisionFeatures {
                ensureOpenLocked()
                OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), longArrayOf(1, 3, sz.toLong(), sz.toLong())).use { pxTensor ->
                    session.run(mapOf("image" to pxTensor)).use { res ->
                        val visBuf = ((res.get("vision_features").orElse(null) ?: res[0]) as OnnxTensor).floatBuffer
                        val posBuf = ((res.get("vision_pos_enc").orElse(null) ?: res[1]) as OnnxTensor).floatBuffer
                        val vf: FloatArray
                        val vpe: FloatArray
                        if (reuseBuffers) {
                            vf = copyFloatBufferInto(visBuf, reusableVisionFeatures) { reusableVisionFeatures = it }
                            vpe = copyFloatBufferInto(posBuf, reusableVisionPos) { reusableVisionPos = it }
                        } else {
                            vf = FloatArray(visBuf.remaining()).also { visBuf.get(it) }
                            vpe = FloatArray(posBuf.remaining()).also { posBuf.get(it) }
                        }
                        return Sam2VisionFeatures(
                            srcW = bitmap.width.coerceAtLeast(1),
                            srcH = bitmap.height.coerceAtLeast(1),
                            feats0 = FloatArray(0),
                            feats1 = FloatArray(0),
                            feats2 = vf,
                            feats2NoMem = vf,
                            visionPosEmbed = vpe
                        )
                    }
                }
            }

            fun fallbackToCpuVisionLocked(reason: String): Sam2VisionFeatures {
                Log.w(TAG, "$reason; reverting cleanly to XNNPACK+CPU_FP32")
                runCatching { visionEncoder?.close() }
                val fallback = openOptimizedCpuGraph(
                    artifactId = "vision_encoder",
                    optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
                    shrinkArenaAfterRun = true
                )
                visionEncoder = fallback
                session = fallback
                visionUsesNnapi = false
                acceleratorStatus = "XNNPACK+CPU_FP32 (NNAPI_FP16_FALLBACK, threads=$cpuThreads)"
                return runVisionLocked()
            }

            val tRun0 = System.nanoTime()
            val firstOut = try {
                runVisionLocked()
            } catch (t: Throwable) {
                if (visionUsesNnapi && !nnapiSanityChecked) {
                    nnapiSanityChecked = true
                    nnapiSpeedChecked = true
                    return fallbackToCpuVisionLocked("NNAPI FP16 execution threw ${t.message}")
                }
                throw t
            }
            val runMs = (System.nanoTime() - tRun0) / 1_000_000f
            if (visionUsesNnapi && !nnapiSanityChecked) {
                nnapiSanityChecked = true
                if (!isFeatureTensorSane(firstOut.feats2)) {
                    nnapiSpeedChecked = true
                    return fallbackToCpuVisionLocked("NNAPI FP16 output collapsed/NaN on vision_encoder")
                }
            }
            if (visionUsesNnapi && !nnapiSpeedChecked) {
                nnapiRunCount++
                val isSlowOnWarm = nnapiRunCount >= 2 && runMs > 160f
                val isSeverelySlowCold = nnapiRunCount == 1 && runMs > 420f
                if (isSlowOnWarm || isSeverelySlowCold) {
                    nnapiSpeedChecked = true
                    Log.i(TAG, "NNAPI vision_encoder slow (${"%.1f".format(runMs)}ms on run #$nnapiRunCount); benchmarking XNNPACK+CPU")
                    val xnnSess = openOptimizedCpuGraph(
                        artifactId = "vision_encoder",
                        optLevel = OrtSession.SessionOptions.OptLevel.ALL_OPT,
                        shrinkArenaAfterRun = true
                    )
                    val savedNnapiSess = session
                    session = xnnSess
                    val tx0 = System.nanoTime()
                    val xnnOut = runCatching { runVisionLocked() }.getOrNull()
                    val xnnMs = (System.nanoTime() - tx0) / 1_000_000f
                    if (xnnOut != null && xnnMs < runMs * 0.90f) {
                        runCatching { savedNnapiSess.close() }
                        visionEncoder = xnnSess
                        visionUsesNnapi = false
                        acceleratorStatus = "XNNPACK+CPU_FP32 (faster=${xnnMs.toInt()}ms vs nnapi=${runMs.toInt()}ms, threads=$cpuThreads)"
                        Log.i(TAG, "Switched vision_encoder to XNNPACK+CPU_FP32 (${"%.1f".format(xnnMs)}ms vs NNAPI ${"%.1f".format(runMs)}ms)")
                        return xnnOut
                    } else {
                        runCatching { xnnSess.close() }
                        session = savedNnapiSess
                        Log.i(TAG, "Keeping NNAPI_FP16 vision_encoder (${"%.1f".format(runMs)}ms vs XNNPACK ${"%.1f".format(xnnMs)}ms)")
                    }
                } else if (nnapiRunCount >= 2) {
                    nnapiSpeedChecked = true
                }
            }
            return firstOut
        }
    }

    private fun runPromptEncoderPairLocked(
        coords4: FloatArray,
        labels2: IntArray,
        maskInput128: FloatArray,
        hasMask: Float
    ): Pair<FloatArray, FloatArray> {
        ensureOpenLocked()
        if (hasMask == 0f && labels2[0] == -1 && labels2[1] == -1) {
            val zS = cachedZeroSparseEmbed
            val zD = cachedZeroDenseEmbed
            if (zS != null && zD != null) {
                return zS to zD
            }
        }
        val pe = getOrOpenPromptEncoderLocked()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(coords4), longArrayOf(1, PROMPT_POINTS_FIXED.toLong(), 2)).use { tc ->
            OnnxTensor.createTensor(env, IntBuffer.wrap(labels2), longArrayOf(1, PROMPT_POINTS_FIXED.toLong())).use { tl ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(maskInput128), longArrayOf(1, 1, MASK_INPUT_SIZE.toLong(), MASK_INPUT_SIZE.toLong())).use { tm ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(hasMask)), longArrayOf(1)).use { th ->
                        val inputs = mapOf(
                            "point_coords" to tc,
                            "point_labels" to tl,
                            "mask_input" to tm,
                            "has_mask" to th
                        )
                        pe.run(inputs).use { res ->
                            val sparse = ((res.get("sparse_prompt_embeddings").orElse(null) ?: res[0]) as OnnxTensor)
                                .floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                            val dense = ((res.get("dense_prompt_embeddings").orElse(null) ?: res[1]) as OnnxTensor)
                                .floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                            if (hasMask == 0f && labels2[0] == -1 && labels2[1] == -1) {
                                cachedZeroSparseEmbed = sparse
                                cachedZeroDenseEmbed = dense
                            }
                            return sparse to dense
                        }
                    }
                }
            }
        }
    }

    private fun runMaskDecoderLocked(
        feats2Cond: FloatArray,
        sparseEmbed: FloatArray,
        denseEmbed: FloatArray,
        objectId: Int
    ): Sam2DecodedCandidates {
        ensureOpenLocked()
        val f2Sz = featSize.toLong()
        val sz = imageSize
        val maskPixels = sz * sz
        val dec = getOrOpenMaskDecoderLocked()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(feats2Cond), longArrayOf(1, VISION_CHANNELS.toLong(), f2Sz, f2Sz)).use { tImg ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(sparseEmbed), longArrayOf(1, 3, VISION_CHANNELS.toLong())).use { tSp ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(denseEmbed), longArrayOf(1, VISION_CHANNELS.toLong(), f2Sz, f2Sz)).use { tDn ->
                    val inputs = mapOf(
                        "image_embeddings" to tImg,
                        "sparse_prompt_embeddings" to tSp,
                        "dense_prompt_embeddings" to tDn
                    )
                    dec.run(inputs).use { res ->
                        val masksBuf = ((res.get("masks").orElse(null) ?: res[0]) as OnnxTensor).floatBuffer
                        val iouBuf = ((res.get("iou_pred").orElse(null) ?: res[1]) as OnnxTensor).floatBuffer
                        val objBuf = ((res.get("object_score_logits").orElse(null) ?: res[3]) as OnnxTensor).floatBuffer
                        val ptrBuf = ((res.get("obj_ptrs").orElse(null) ?: res[4]) as OnnxTensor).floatBuffer

                        val iouArr = FloatArray(NUM_MASK_HEADS) {
                            if (iouBuf.hasRemaining()) iouBuf.get() else 0f
                        }
                        val objScore = if (objBuf.hasRemaining()) objBuf.get() else 0f

                        val poolMasks = reusableCandidateMasks512?.takeIf {
                            it.size == NUM_MASK_HEADS && it[0].size == maskPixels
                        } ?: Array(NUM_MASK_HEADS) { FloatArray(maskPixels) }.also {
                            reusableCandidateMasks512 = it
                        }
                        for (h in 0 until NUM_MASK_HEADS) {
                            val dst = poolMasks[h]
                            if (masksBuf.remaining() >= maskPixels) {
                                masksBuf.get(dst, 0, maskPixels)
                            } else {
                                dst.fill(-8f)
                            }
                        }
                        val poolPtrs = reusableHeadPtrs256 ?: Array(NUM_MASK_HEADS) { FloatArray(256) }.also {
                            reusableHeadPtrs256 = it
                        }
                        for (h in 0 until NUM_MASK_HEADS) {
                            val dst = poolPtrs[h]
                            if (ptrBuf.remaining() >= 256) {
                                ptrBuf.get(dst, 0, 256)
                            } else {
                                System.arraycopy(noObjPtr256, 0, dst, 0, 256)
                            }
                        }
                        return Sam2DecodedCandidates(
                            objectId = objectId,
                            candidateMasks512 = poolMasks,
                            iouPreds = iouArr,
                            objectScoreLogit = objScore,
                            objectPointers256 = poolPtrs
                        )
                    }
                }
            }
        }
    }

    private fun downsample512To128Into(mask512: FloatArray, dst128: FloatArray) {
        val srcSide = imageSize
        val dstSide = MASK_INPUT_SIZE
        val block = (srcSide / dstSide).coerceAtLeast(1) // 4 at 512->128
        val invArea = 1f / (block * block).toFloat()
        for (dy in 0 until dstSide) {
            val sy0 = dy * block
            val dstRow = dy * dstSide
            for (dx in 0 until dstSide) {
                val sx0 = dx * block
                var sum = 0f
                for (oy in 0 until block) {
                    val srcRow = (sy0 + oy) * srcSide + sx0
                    for (ox in 0 until block) {
                        sum += mask512[srcRow + ox]
                    }
                }
                dst128[dstRow + dx] = sum * invArea
            }
        }
    }

    override fun decodeMaskCandidates(
        feats0: FloatArray,
        feats1: FloatArray,
        feats2Cond: FloatArray,
        points: FloatArray,
        labels: IntArray,
        numPoints: Int,
        objectId: Int
    ): Sam2DecodedCandidates {
        if (closedFlag) throw kotlinx.coroutines.CancellationException("EfficientTAM backend closed")
        val actualCount = numPoints.coerceAtLeast(0).coerceAtMost(min(labels.size, points.size / 2))
        val isNoPrompt = actualCount == 0 || (actualCount == 1 && labels[0] == -1)

        return synchronized(sessionLock) {
            ensureOpenLocked()
            if (isNoPrompt) {
                val (sp, dn) = runPromptEncoderPairLocked(
                    coords4 = floatArrayOf(0f, 0f, 0f, 0f),
                    labels2 = intArrayOf(-1, -1),
                    maskInput128 = zeroMaskInput128,
                    hasMask = 0f
                )
                return@synchronized runMaskDecoderLocked(feats2Cond, sp, dn, objectId)
            }

            // Encode prompts in pairs of 2 (since mask_decoder.onnx fixes sparse_prompt_embeddings to [1, 3, 256]).
            // When > 2 points exist, pass 1 initializes mask logits and subsequent pairs refine using mask_input [1, 1, 128, 128].
            var prevBestMask: FloatArray? = null
            var lastCandidates: Sam2DecodedCandidates? = null
            var offset = 0
            while (offset < actualCount) {
                val c0x = points[offset * 2]
                val c0y = points[offset * 2 + 1]
                val l0 = labels[offset]
                val hasSecond = offset + 1 < actualCount
                val c1x = if (hasSecond) points[(offset + 1) * 2] else 0f
                val c1y = if (hasSecond) points[(offset + 1) * 2 + 1] else 0f
                val l1 = if (hasSecond) labels[offset + 1] else -1

                val hasMask = if (prevBestMask != null) {
                    downsample512To128Into(prevBestMask, reusableMaskInput128)
                    1.0f
                } else {
                    0.0f
                }
                val maskBuf = if (hasMask > 0f) reusableMaskInput128 else zeroMaskInput128
                val (sp, dn) = runPromptEncoderPairLocked(
                    coords4 = floatArrayOf(c0x, c0y, c1x, c1y),
                    labels2 = intArrayOf(l0, l1),
                    maskInput128 = maskBuf,
                    hasMask = hasMask
                )
                val candidates = runMaskDecoderLocked(feats2Cond, sp, dn, objectId)
                lastCandidates = candidates
                offset += 2
                if (offset < actualCount) {
                    val passPts = points.copyOf(offset * 2)
                    val passLbls = labels.copyOf(offset)
                    val bestIdx = Sam2VideoTrackerSession.selectWholeObjectCandidateIndex(
                        candidates = candidates,
                        imageSize = imageSize,
                        points = passPts,
                        labels = passLbls,
                        numPoints = offset,
                        predictedBox = null
                    )
                    prevBestMask = candidates.candidateMasks512[bestIdx]
                }
            }
            lastCandidates!!
        }
    }

    override fun decodeMask(
        feats0: FloatArray,
        feats1: FloatArray,
        feats2Cond: FloatArray,
        points: FloatArray,
        labels: IntArray,
        numPoints: Int,
        objectId: Int
    ): Sam2DecodedMask {
        val cands = decodeMaskCandidates(feats0, feats1, feats2Cond, points, labels, numPoints, objectId)
        val bestIdx = Sam2VideoTrackerSession.selectWholeObjectCandidateIndex(
            candidates = cands,
            imageSize = imageSize,
            points = points,
            labels = labels,
            numPoints = numPoints,
            predictedBox = null
        )
        return Sam2DecodedMask(
            objectId = objectId,
            lowResMask256 = FloatArray(0),
            highResMask512 = cands.candidateMasks512[bestIdx],
            iou = cands.iouPreds[bestIdx],
            objectScoreLogit = cands.objectScoreLogit,
            objectPointer256 = cands.objectPointers256[bestIdx]
        )
    }

    private fun transposeMemChannelsToSeqFirst(src64xHw: FloatArray): FloatArray {
        val hw = spatialTokens
        val ch = MEM_CHANNELS
        val len = hw * ch
        val dst = FloatArray(len)
        for (c in 0 until ch) {
            val cOff = c * hw
            for (pos in 0 until hw) {
                dst[pos * ch + c] = src64xHw[cOff + pos]
            }
        }
        return dst
    }

    override fun encodeMemory(
        feats2: FloatArray,
        highResMask512: FloatArray,
        objectScoreLogit: Float,
        binarize: Float
    ): Pair<FloatArray, FloatArray> {
        if (closedFlag) throw kotlinx.coroutines.CancellationException("EfficientTAM backend closed")
        val sz = imageSize.toLong()
        val f2Sz = featSize.toLong()
        return synchronized(sessionLock) {
            ensureOpenLocked()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(feats2), longArrayOf(1, VISION_CHANNELS.toLong(), f2Sz, f2Sz)).use { tPix ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(highResMask512), longArrayOf(1, 1, sz, sz)).use { tMask ->
                    val memEnc = getOrOpenMemoryEncoderLocked()
                    memEnc.run(mapOf("pix_feat" to tPix, "masks" to tMask)).use { res ->
                        val visBuf = ((res.get("vision_features").orElse(null) ?: res[0]) as OnnxTensor).floatBuffer
                        val posBuf = ((res.get("vision_pos_enc").orElse(null) ?: res[1]) as OnnxTensor).floatBuffer
                        val memFeatChw = copyFloatBufferInto(visBuf, reusableMemFeatChw) { reusableMemFeatChw = it }
                        val memPosChw = copyFloatBufferInto(posBuf, reusableMemPosChw) { reusableMemPosChw = it }
                        val tokensSeq = transposeMemChannelsToSeqFirst(memFeatChw)
                        val posSeq = transposeMemChannelsToSeqFirst(memPosChw)
                        tokensSeq to posSeq
                    }
                }
            }
        }
    }

    override fun attendMemoryDynamic(
        currFeatures: FloatArray,
        currPos: FloatArray,
        spatialMemory: FloatArray,
        spatialMemoryPos: FloatArray,
        numMemorySlots: Int,
        objPtrTokens: FloatArray,
        numObjPtrs: Int
    ): FloatArray {
        if (closedFlag) throw kotlinx.coroutines.CancellationException("EfficientTAM backend closed")
        val f2Sz = featSize.toLong()
        val memSeqLen = (numMemorySlots * spatialTokens).toLong()
        val ptrSeqLen = (numObjPtrs * 4).toLong()
        val memCh = MEM_CHANNELS.toLong()
        return synchronized(sessionLock) {
            ensureOpenLocked()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(currFeatures), longArrayOf(1, VISION_CHANNELS.toLong(), f2Sz, f2Sz)).use { tCurr ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(currPos), longArrayOf(1, VISION_CHANNELS.toLong(), f2Sz, f2Sz)).use { tCurrPos ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(spatialMemory), longArrayOf(memSeqLen, 1, memCh)).use { tMem ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(spatialMemoryPos), longArrayOf(memSeqLen, 1, memCh)).use { tMemPos ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(objPtrTokens), longArrayOf(ptrSeqLen, 1, memCh)).use { tPtr ->
                                val inputs = mapOf(
                                    "curr" to tCurr,
                                    "curr_pos" to tCurrPos,
                                    "spatial_memory" to tMem,
                                    "spatial_memory_pos" to tMemPos,
                                    "obj_ptr" to tPtr
                                )
                                val memAttn = getOrOpenMemoryAttentionLocked()
                                memAttn.run(inputs).use { res ->
                                    val outBuf = ((res.get("output").orElse(null) ?: res[0]) as OnnxTensor).floatBuffer
                                    copyFloatBufferInto(outBuf, reusableAttendOut) { reusableAttendOut = it }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun attendMemory(
        currentVisionFeatures: FloatArray,
        currentVisionPos: FloatArray,
        memory: FloatArray,
        memoryPos: FloatArray
    ): FloatArray {
        val hw = spatialTokens
        val slotFloats = hw * MEM_CHANNELS
        val spatialSlots = (memory.size / slotFloats).coerceIn(1, MEM_SLOTS)
        val dummyPtrs = noObjPtr256.copyOf()
        return attendMemoryDynamic(
            currFeatures = currentVisionFeatures,
            currPos = currentVisionPos,
            spatialMemory = memory.copyOf(spatialSlots * slotFloats),
            spatialMemoryPos = memoryPos.copyOf(spatialSlots * slotFloats),
            numMemorySlots = spatialSlots,
            objPtrTokens = dummyPtrs,
            numObjPtrs = 1
        )
    }

    override fun encodePointerTemporalPos(normalizedDiffs16: FloatArray): FloatArray = FloatArray(MAX_POINTERS * MEM_CHANNELS)

    override fun close() {
        if (closedFlag) return
        closedFlag = true
        synchronized(sessionLock) {
            runCatching { visionEncoder?.close() }
            visionEncoder = null
            runCatching { promptEncoder?.close() }
            promptEncoder = null
            runCatching { maskDecoder?.close() }
            maskDecoder = null
            runCatching { memoryEncoder?.close() }
            memoryEncoder = null
            runCatching { memoryAttention?.close() }
            memoryAttention = null
        }
        synchronized(encodeLock) {
            runCatching { reusableEncoderBitmap?.takeIf { !it.isRecycled }?.recycle() }
            reusableEncoderBitmap = null
            reusableEncoderCanvas = null
            reusableVisionFeatures = null
            reusableVisionPos = null
            reusableCandidateMasks512 = null
            reusableHeadPtrs256 = null
            reusableMemFeatChw = null
            reusableMemPosChw = null
            reusableAttendOut = null
            cachedZeroSparseEmbed = null
            cachedZeroDenseEmbed = null
        }
    }
}

/**
 * Stateful sequential EfficientTAM-Ti 512 + SAMURAI video tracker maintaining:
 * - Up to 7 spatial memory slots (1 conditioning + 6 most recent high-confidence non-occluded frames)
 * - Up to 16 object pointer embeddings per tracked object ID
 * - Per-object 8-state [SamuraiKalmanFilter] for motion prediction, distractor rejection, and occlusion coasting.
 */
class Sam2VideoTrackerSession(
    private val backend: Sam2Backend
) : AutoCloseable {

    private data class MemoryEntry(
        val frameIndex: Int,
        val memTokens: FloatArray,
        val memPos: FloatArray
    )

    private data class PointerEntry(
        val frameIndex: Int,
        val pointer256: FloatArray
    )

    private class TrackedObjectState(val objectId: Int) {
        var conditioningMem: MemoryEntry? = null
        var conditioningTemporalPos: FloatArray? = null
        val recentMems = ArrayDeque<MemoryEntry>(6)
        val pointers = ArrayDeque<PointerEntry>(16)
        val kalman = SamuraiKalmanFilter()
        var isOccluded: Boolean = false
        var consecutiveOccluded: Int = 0
        var lastPromptGroup: Sam2PromptGroup? = null
        var lastMaskBox: FloatArray? = null
        var lastCentroidX: Float = 0.5f
        var lastCentroidY: Float = 0.5f
        var lastLumaAtConfirmed: CutoutOpticalFlowTracker.LumaFrame? = null
    }

    private val objects = linkedMapOf<Int, TrackedObjectState>()
    private val renderLock = Any()

    // Reusable per-session scratch arrays to avoid multi-megabyte GC churn per frame
    private var reusableCvf: FloatArray? = null
    private var reusableCvp: FloatArray? = null
    private var reusableMem: FloatArray? = null
    private var reusableMemPos: FloatArray? = null
    private var reusablePtrBuf: FloatArray? = null
    private val reusablePtrDiffs = FloatArray(AndroidOrtSam2Backend.MAX_POINTERS)
    private var reusableCombinedLogits: FloatArray? = null
    private var reusableProbFull: FloatArray? = null
    private var reusableRefinedProb: FloatArray? = null
    private var reusableSrcPixels: IntArray? = null
    private var reusableBlurTemp: ByteArray? = null

    // Cached bilinear coordinate lookup tables keyed by (srcW, srcH, dstW, dstH)
    private var lutKey: Long = 0L
    private var lutY0: IntArray = IntArray(0)
    private var lutY1: IntArray = IntArray(0)
    private var lutFy: FloatArray = FloatArray(0)
    private var lutX0: IntArray = IntArray(0)
    private var lutX1: IntArray = IntArray(0)
    private var lutFx: FloatArray = FloatArray(0)

    @Volatile
    private var closedFlag: Boolean = false
    private var lastDecodedMasksForPreview: List<Sam2DecodedMask>? = null

    fun isClosed(): Boolean = closedFlag || backend.isClosed()

    fun resetTrackingState() {
        objects.clear()
        lastDecodedMasksForPreview = null
    }

    fun lastDecodedMasksSnapshot(): List<Sam2DecodedMask>? = lastDecodedMasksForPreview

    fun releaseVideoTrackingSessions() {
        if (closedFlag) return
        backend.releaseVideoTrackingSessions()
        reusableCvf = null
        reusableCvp = null
        reusableMem = null
        reusableMemPos = null
        reusablePtrBuf = null
    }

    fun trackedObjectIds(): Set<Int> = objects.keys.toSet()

    fun isObjectOccluded(objectId: Int): Boolean = objects[objectId]?.isOccluded == true

    fun getPredictedPoint(objectId: Int): Pair<Float, Float>? = objects[objectId]?.kalman?.predictedCenter()

    fun getPredictedBoundingBox(objectId: Int): FloatArray? = objects[objectId]?.kalman?.predictedBox()

    fun lastPreprocessMs(): Float = backend.lastPreprocessMs()

    fun encodeSingleImageFeatures(bitmap: Bitmap, reuseBuffers: Boolean = false): Sam2VisionFeatures =
        if (reuseBuffers) backend.encodeImageIntoReusable(bitmap) else backend.encodeImage(bitmap)

    fun decodeSingleImageMasks(
        vision: Sam2VisionFeatures,
        promptGroups: List<Sam2PromptGroup>
    ): List<Sam2DecodedMask> {
        if (promptGroups.isEmpty()) return emptyList()
        val copyMask = promptGroups.size > 1
        return promptGroups.map { group ->
            val (pts, lbls, n) = encodePromptArrays(group, backend.imageSize.toFloat())
            val res = backend.decodeMask(
                feats0 = vision.feats0,
                feats1 = vision.feats1,
                feats2Cond = vision.feats2NoMem,
                points = pts,
                labels = lbls,
                numPoints = n,
                objectId = group.objectId
            )
            if (copyMask) res.copy(highResMask512 = res.highResMask512.copyOf()) else res
        }
    }

    fun renderDecodedMasks(
        decodedList: List<Sam2DecodedMask>,
        srcW: Int,
        srcH: Int,
        objectAdjust: Float = 50f,
        featherRadius: Float = 8f,
        sourceBitmap: Bitmap? = null,
        includePerObjectMasks: Boolean = false,
        imagePreprocessMs: Float = 0f,
        encoderMs: Float = 0f,
        promptProposalMs: Float = 0f,
        decoderMs: Float = 0f
    ): Sam2FrameTrackingResult = buildTrackingResult(
        decodedList = decodedList,
        srcW = srcW,
        srcH = srcH,
        objectAdjust = objectAdjust,
        featherRadius = featherRadius,
        sourceBitmap = sourceBitmap,
        includePerObjectMasks = includePerObjectMasks,
        imagePreprocessMs = imagePreprocessMs,
        encoderMs = encoderMs,
        promptProposalMs = promptProposalMs,
        decoderMs = decoderMs,
        memoryAttentionMs = 0f,
        memoryEncoderMs = 0f
    )

    fun segmentSingleImage(
        bitmap: Bitmap,
        promptGroups: List<Sam2PromptGroup>,
        objectAdjust: Float = 50f,
        featherRadius: Float = 8f,
        includePerObjectMasks: Boolean = false
    ): Sam2FrameTrackingResult {
        val t0 = System.nanoTime()
        val vision = encodeSingleImageFeatures(bitmap, reuseBuffers = true)
        val t1 = System.nanoTime()
        val prepMs = backend.lastPreprocessMs()
        val totalEncMs = (t1 - t0) / 1_000_000f
        val pureEncMs = (totalEncMs - prepMs).coerceAtLeast(0f)
        val perObjDecoded = decodeSingleImageMasks(vision, promptGroups)
        val t2 = System.nanoTime()
        return buildTrackingResult(
            decodedList = perObjDecoded,
            srcW = vision.srcW,
            srcH = vision.srcH,
            objectAdjust = objectAdjust,
            featherRadius = featherRadius,
            sourceBitmap = bitmap,
            includePerObjectMasks = includePerObjectMasks,
            imagePreprocessMs = prepMs,
            encoderMs = pureEncMs,
            promptProposalMs = 0f,
            decoderMs = (t2 - t1) / 1_000_000f,
            memoryAttentionMs = 0f,
            memoryEncoderMs = 0f
        )
    }

    /**
     * Selects the best candidate mask among multi-head decoder outputs using SAM 3.1's whole-object
     * prompt consistency + SAMURAI's hybrid IoU / Kalman motion prediction so neither sub-parts nor
     * background distractors are selected.
     */
    private fun selectCandidateWithSamurai(
        candidates: Sam2DecodedCandidates,
        state: TrackedObjectState,
        predictedBox: FloatArray?,
        promptPoints: FloatArray? = null,
        promptLabels: IntArray? = null,
        promptCount: Int = 0,
        hasExplicitPrompt: Boolean
    ): Sam2DecodedMask {
        val nHeads = candidates.candidateMasks512.size
        val side = backend.imageSize
        val bestIdx = if (nHeads <= 1) {
            0
        } else if (hasExplicitPrompt && promptPoints != null && promptLabels != null && promptCount > 0) {
            selectWholeObjectCandidateIndex(
                candidates = candidates,
                imageSize = side,
                points = promptPoints,
                labels = promptLabels,
                numPoints = promptCount,
                predictedBox = predictedBox
            )
        } else {
            selectWholeObjectCandidateIndex(
                candidates = candidates,
                imageSize = side,
                points = FloatArray(0),
                labels = IntArray(0),
                numPoints = 0,
                predictedBox = if (state.kalman.isInitialized()) predictedBox else null
            )
        }
        val selectedMask = candidates.candidateMasks512[bestIdx]
        val selectedIou = candidates.iouPreds.getOrElse(bestIdx) { 0f }
        val selectedPtr = candidates.objectPointers256.getOrElse(bestIdx) { FloatArray(256) }.copyOf()
        return Sam2DecodedMask(
            objectId = candidates.objectId,
            lowResMask256 = FloatArray(0),
            highResMask512 = selectedMask,
            iou = selectedIou,
            objectScoreLogit = candidates.objectScoreLogit,
            objectPointer256 = selectedPtr
        )
    }

    fun processVideoFrame(
        frameIndex: Int,
        bitmap: Bitmap,
        promptGroupsForFrame: List<Sam2PromptGroup> = emptyList(),
        objectAdjust: Float = 50f,
        featherRadius: Float = 8f,
        includePerObjectMasks: Boolean = false,
        promptProposalMs: Float = 0f,
        currLuma: CutoutOpticalFlowTracker.LumaFrame? = null
    ): Sam2FrameTrackingResult {
        val tEnc0 = System.nanoTime()
        val vision = backend.encodeImageIntoReusable(bitmap)
        val tEnc1 = System.nanoTime()
        val prepMs = backend.lastPreprocessMs()
        val totalEncMs = (tEnc1 - tEnc0) / 1_000_000f
        val encoderMs = (totalEncMs - prepMs).coerceAtLeast(0f)

        val lazyLuma by lazy(LazyThreadSafetyMode.NONE) {
            currLuma ?: if (!bitmap.isRecycled && bitmap.width >= 8 && bitmap.height >= 8) {
                CutoutOpticalFlowTracker.extractCompactLuma(bitmap)
            } else null
        }

        val promptById = promptGroupsForFrame.associateBy { it.objectId }
        val allIds = (objects.keys + promptById.keys).distinct().sorted()
        val decodedResults = ArrayList<Sam2DecodedMask>(allIds.size)

        var decoderNs = 0L
        var memAttnNs = 0L
        var memEncNs = 0L

        val dynamicMem = backend.usesDynamicMemoryLayout
        val needsMemAttn = allIds.any { objId -> objects[objId]?.conditioningMem != null }
        val cvf = if (needsMemAttn && !dynamicMem) {
            transposeVisionFeaturesToSeqFirst(vision.feats2, backend.spatialTokens, intoBuffer = 0)
        } else FloatArray(0)
        val cvp = if (needsMemAttn && !dynamicMem) {
            transposeVisionFeaturesToSeqFirst(vision.visionPosEmbed, backend.spatialTokens, intoBuffer = 1)
        } else FloatArray(0)

        for (objId in allIds) {
            val state = objects.getOrPut(objId) { TrackedObjectState(objId) }
            val explicitPrompt = promptById[objId]
            if (explicitPrompt != null) {
                state.lastPromptGroup = explicitPrompt
            }

            // Predict target bbox smoothly before decoding this frame
            val predictedBox = if (state.kalman.isInitialized() && explicitPrompt == null) {
                state.kalman.predict()
            } else {
                null
            }

            val feats2Cond = if (state.conditioningMem == null) {
                vision.feats2NoMem
            } else {
                val ta0 = System.nanoTime()
                val res = if (dynamicMem) {
                    runDynamicMemoryAttentionForObject(state, vision.feats2, vision.visionPosEmbed)
                } else {
                    runLegacyMemoryAttentionForObject(state, frameIndex, cvf, cvp)
                }
                memAttnNs += (System.nanoTime() - ta0)
                res
            }

            val td0 = System.nanoTime()
            var expPts = FloatArray(0)
            var expLbls = IntArray(0)
            var expCount = 0
            val candidates = if (explicitPrompt != null) {
                val (pts, lbls, n) = encodePromptArrays(explicitPrompt, backend.imageSize.toFloat())
                expPts = pts
                expLbls = lbls
                expCount = n
                backend.decodeMaskCandidates(
                    feats0 = vision.feats0,
                    feats1 = vision.feats1,
                    feats2Cond = feats2Cond,
                    points = pts,
                    labels = lbls,
                    numPoints = n,
                    objectId = objId
                )
            } else {
                backend.decodeMaskCandidates(
                    feats0 = vision.feats0,
                    feats1 = vision.feats1,
                    feats2Cond = feats2Cond,
                    points = floatArrayOf(0f, 0f),
                    labels = intArrayOf(-1),
                    numPoints = 1,
                    objectId = objId
                )
            }
            var decoded = selectCandidateWithSamurai(
                candidates = candidates,
                state = state,
                predictedBox = predictedBox,
                promptPoints = expPts,
                promptLabels = expLbls,
                promptCount = expCount,
                hasExplicitPrompt = explicitPrompt != null
            )
            decoderNs += (System.nanoTime() - td0)

            val minIouThreshold = if (dynamicMem) 0.35f else 0.20f
            var candBbox = SamuraiKalmanFilter.computeMaskBoundingBox(decoded.highResMask512, backend.imageSize, stride = 2)
            val stableTrackExists = state.kalman.measurementCount() >= 3 && predictedBox != null && explicitPrompt == null
            var kfIoU = if (stableTrackExists && candBbox != null && predictedBox != null) {
                SamuraiKalmanFilter.computeBoxIoU(predictedBox, candBbox)
            } else {
                1f
            }
            // Reject severe spatial teleports to far-away distractors during non-occluded continuous motion
            var isDistractorJump = stableTrackExists && candBbox != null && kfIoU == 0f &&
                decoded.iou < 0.55f && state.consecutiveOccluded == 0
            var hasMaskPresence = decoded.objectScoreLogit > 0f &&
                decoded.iou >= minIouThreshold &&
                !isDistractorJump

            // Flow-assisted per-object recovery when a tracked moving object loses memory lock or drifts back to Frame-0 spot
            if (explicitPrompt == null && state.conditioningMem != null && state.lastMaskBox != null) {
                val prevBox = state.lastMaskBox!!
                val prevLuma = state.lastLumaAtConfirmed
                val frameLuma = lazyLuma
                val (flowDx, flowDy) = if (prevLuma != null && frameLuma != null) {
                    CutoutOpticalFlowTracker.estimateObjectBoxFlow(
                        prevLuma = prevLuma,
                        currLuma = frameLuma,
                        minX = prevBox[0],
                        minY = prevBox[1],
                        maxX = prevBox[2],
                        maxY = prevBox[3]
                    )
                } else {
                    0f to 0f
                }
                val flowMovedDist = kotlin.math.hypot(flowDx, flowDy)
                val flowBox = floatArrayOf(
                    (prevBox[0] + flowDx).coerceIn(0f, 0.96f),
                    (prevBox[1] + flowDy).coerceIn(0f, 0.96f),
                    (prevBox[2] + flowDx).coerceIn(0.04f, 1f),
                    (prevBox[3] + flowDy).coerceIn(0.04f, 1f)
                )
                val flowMatchIou = if (candBbox != null) {
                    SamuraiKalmanFilter.computeBoxIoU(flowBox, candBbox)
                } else 0f
                val candCx = candBbox?.let { (it[0] + it[2]) * 0.5f } ?: state.lastCentroidX
                val candCy = candBbox?.let { (it[1] + it[3]) * 0.5f } ?: state.lastCentroidY
                val candMoveDist = kotlin.math.hypot(candCx - state.lastCentroidX, candCy - state.lastCentroidY)
                val prevMatchIou = if (candBbox != null) {
                    SamuraiKalmanFilter.computeBoxIoU(prevBox, candBbox)
                } else 0f
                val stuckNearPrev = prevMatchIou > flowMatchIou + 0.04f &&
                    candMoveDist < flowMovedDist * 0.65f
                val laggedBehindFlow = flowMovedDist >= 0.025f && stuckNearPrev

                val shouldRecoverWithFlow = !hasMaskPresence || laggedBehindFlow

                if (shouldRecoverWithFlow) {
                    val recX = (state.lastCentroidX + flowDx).coerceIn(0.02f, 0.98f)
                    val recY = (state.lastCentroidY + flowDy).coerceIn(0.02f, 0.98f)
                    val recPoints = ArrayList<Sam2PromptPoint>(allIds.size)
                    recPoints.add(Sam2PromptPoint(objectId = objId, normX = recX, normY = recY, isPositive = true))
                    for (otherId in allIds) {
                        if (otherId == objId) continue
                        val other = objects[otherId] ?: continue
                        if (!other.isOccluded && other.lastMaskBox != null) {
                            recPoints.add(
                                Sam2PromptPoint(
                                    objectId = objId,
                                    normX = other.lastCentroidX.coerceIn(0.02f, 0.98f),
                                    normY = other.lastCentroidY.coerceIn(0.02f, 0.98f),
                                    isPositive = false
                                )
                            )
                        }
                    }
                    val recGroup = Sam2PromptGroup(objectId = objId, points = recPoints)
                    val (rPts, rLbls, rCount) = encodePromptArrays(recGroup, backend.imageSize.toFloat())
                    val recFeats = if (!hasMaskPresence) vision.feats2NoMem else feats2Cond
                    val recCands = backend.decodeMaskCandidates(
                        feats0 = vision.feats0,
                        feats1 = vision.feats1,
                        feats2Cond = recFeats,
                        points = rPts,
                        labels = rLbls,
                        numPoints = rCount,
                        objectId = objId
                    )
                    val recDecoded = selectCandidateWithSamurai(
                        candidates = recCands,
                        state = state,
                        predictedBox = flowBox,
                        promptPoints = rPts,
                        promptLabels = rLbls,
                        promptCount = rCount,
                        hasExplicitPrompt = true
                    )
                    val recBox = SamuraiKalmanFilter.computeMaskBoundingBox(recDecoded.highResMask512, backend.imageSize, stride = 2)
                    val recValid = recDecoded.objectScoreLogit > 0f && recDecoded.iou >= minIouThreshold && recBox != null
                    if (recValid && (!hasMaskPresence || SamuraiKalmanFilter.computeBoxIoU(flowBox, recBox!!) > flowMatchIou + 0.05f)) {
                        decoded = recDecoded
                        candBbox = recBox
                        isDistractorJump = false
                        hasMaskPresence = true
                    }
                }
            }

            state.isOccluded = !hasMaskPresence
            if (hasMaskPresence) {
                state.consecutiveOccluded = 0
                if (candBbox != null) {
                    state.lastMaskBox = candBbox
                    state.lastCentroidX = ((candBbox!![0] + candBbox!![2]) * 0.5f).coerceIn(0.01f, 0.99f)
                    state.lastCentroidY = ((candBbox!![1] + candBbox!![3]) * 0.5f).coerceIn(0.01f, 0.99f)
                    state.lastLumaAtConfirmed = lazyLuma
                    if (state.kalman.isInitialized()) {
                        state.kalman.update(candBbox!!)
                    } else {
                        state.kalman.init(candBbox!!)
                    }
                }
            } else {
                state.consecutiveOccluded++
                if (explicitPrompt == null && isDistractorJump) {
                    decoded = decoded.copy(
                        highResMask512 = FloatArray(decoded.highResMask512.size) { -8f },
                        iou = 0f,
                        objectScoreLogit = -4f
                    )
                }
            }
            val resultDecoded = if (allIds.size > 1) {
                decoded.copy(highResMask512 = decoded.highResMask512.copyOf())
            } else {
                decoded
            }
            decodedResults.add(resultDecoded)

            // Quality-gated memory update: occluded or distractor frames never overwrite spatial memory slots
            if (explicitPrompt != null || hasMaskPresence) {
                val binarize = if (explicitPrompt != null) 1.0f else 0.0f
                val tme0 = System.nanoTime()
                val (memTokens, memPos) = backend.encodeMemory(
                    feats2 = vision.feats2,
                    highResMask512 = decoded.highResMask512,
                    objectScoreLogit = decoded.objectScoreLogit,
                    binarize = binarize
                )
                memEncNs += (System.nanoTime() - tme0)
                val entry = MemoryEntry(frameIndex, memTokens, memPos)
                if (state.conditioningMem == null || (explicitPrompt != null && state.recentMems.isEmpty())) {
                    state.conditioningMem = entry
                    state.conditioningTemporalPos = null
                } else {
                    if (state.recentMems.size >= 6) {
                        state.recentMems.removeFirst()
                    }
                    state.recentMems.addLast(entry)
                }
                if (state.pointers.size >= 16) {
                    state.pointers.removeFirst()
                }
                state.pointers.addLast(PointerEntry(frameIndex, decoded.objectPointer256))
            }
        }

        lastDecodedMasksForPreview = decodedResults.map { it.copy(highResMask512 = it.highResMask512.copyOf()) }

        return buildTrackingResult(
            decodedList = decodedResults,
            srcW = vision.srcW,
            srcH = vision.srcH,
            objectAdjust = objectAdjust,
            featherRadius = featherRadius,
            sourceBitmap = bitmap,
            includePerObjectMasks = includePerObjectMasks,
            imagePreprocessMs = prepMs,
            encoderMs = encoderMs,
            promptProposalMs = promptProposalMs,
            decoderMs = decoderNs / 1_000_000f,
            memoryAttentionMs = memAttnNs / 1_000_000f,
            memoryEncoderMs = memEncNs / 1_000_000f
        )
    }

    private fun runDynamicMemoryAttentionForObject(
        state: TrackedObjectState,
        currFeatures: FloatArray,
        currPos: FloatArray
    ): FloatArray {
        val hw = backend.spatialTokens
        val slotFloats = hw * AndroidOrtSam2Backend.MEM_CHANNELS
        val tpos = backend.memoryTemporalPosEnc

        val condEntry = state.conditioningMem
        val recentDesc = state.recentMems.toList().asReversed()
        val maxRecentCap = min((backend.memoryFrames - 1).coerceAtLeast(0), 3)
        val selectedRecent: List<MemoryEntry> = when {
            maxRecentCap <= 0 || recentDesc.isEmpty() -> emptyList()
            recentDesc.size <= maxRecentCap -> recentDesc
            else -> {
                // Strided temporal sampling from recent history (t-1 + oldest/mid) preserves
                // short + medium motion memory while cutting memory_attention tokens by ~25%.
                val picked = ArrayList<MemoryEntry>(maxRecentCap)
                val lastIdx = recentDesc.lastIndex
                val midIdx = min(2, lastIdx)
                picked.add(recentDesc[0])
                if (midIdx != 0 && picked.size < maxRecentCap) picked.add(recentDesc[midIdx])
                if (lastIdx != 0 && lastIdx != midIdx && picked.size < maxRecentCap) picked.add(recentDesc[lastIdx])
                picked
            }
        }
        val activeRecentCount = selectedRecent.size
        val numSlots = (if (condEntry != null) 1 else 0) + activeRecentCount
        if (numSlots <= 0) return currFeatures

        val memFloats = numSlots * slotFloats
        val mem = reusableMem?.takeIf { it.size >= memFloats } ?: FloatArray(memFloats).also { reusableMem = it }
        val memPos = reusableMemPos?.takeIf { it.size >= memFloats } ?: FloatArray(memFloats).also { reusableMemPos = it }

        var writeSlot = 0
        if (condEntry != null) {
            val offset = writeSlot * slotFloats
            System.arraycopy(condEntry.memTokens, 0, mem, offset, min(slotFloats, condEntry.memTokens.size))
            val preCondPos = state.conditioningTemporalPos ?: run {
                val encRow = tpos.lastOrNull() ?: FloatArray(AndroidOrtSam2Backend.MEM_CHANNELS)
                FloatArray(slotFloats).also { out ->
                    addTemporalEncInto(condEntry.memPos, encRow, out, 0, slotFloats)
                    state.conditioningTemporalPos = out
                }
            }
            System.arraycopy(preCondPos, 0, memPos, offset, min(slotFloats, preCondPos.size))
            writeSlot++
        }
        for (k in 0 until activeRecentCount) {
            val entry = selectedRecent[k]
            val offset = writeSlot * slotFloats
            System.arraycopy(entry.memTokens, 0, mem, offset, min(slotFloats, entry.memTokens.size))
            val encRow = tpos.getOrElse(k) { tpos.lastOrNull() ?: FloatArray(AndroidOrtSam2Backend.MEM_CHANNELS) }
            addTemporalEncInto(entry.memPos, encRow, memPos, offset, slotFloats)
            writeSlot++
        }

        val ptrList = state.pointers.toList().asReversed()
        val activePtrCount = min(min(AndroidOrtSam2Backend.MAX_POINTERS, 6), ptrList.size).coerceAtLeast(1)
        val ptrFloats = activePtrCount * 256
        val ptrBuf = reusablePtrBuf?.takeIf { it.size >= ptrFloats } ?: FloatArray(ptrFloats).also { reusablePtrBuf = it }
        if (ptrList.isEmpty()) {
            ptrBuf.fill(0f, 0, 256)
        } else {
            for (j in 0 until activePtrCount) {
                val p = ptrList[j].pointer256
                System.arraycopy(p, 0, ptrBuf, j * 256, min(256, p.size))
            }
        }

        val exactMem = if (mem.size == memFloats) mem else mem.copyOf(memFloats)
        val exactMemPos = if (memPos.size == memFloats) memPos else memPos.copyOf(memFloats)
        val exactPtrs = if (ptrBuf.size == ptrFloats) ptrBuf else ptrBuf.copyOf(ptrFloats)

        return backend.attendMemoryDynamic(
            currFeatures = currFeatures,
            currPos = currPos,
            spatialMemory = exactMem,
            spatialMemoryPos = exactMemPos,
            numMemorySlots = numSlots,
            objPtrTokens = exactPtrs,
            numObjPtrs = activePtrCount
        )
    }

    private fun runLegacyMemoryAttentionForObject(
        state: TrackedObjectState,
        frameIndex: Int,
        cvf: FloatArray,
        cvp: FloatArray
    ): FloatArray {
        val hw = backend.spatialTokens
        val memSlots = backend.memoryFrames
        val totalMemTokens = backend.totalMemoryTokens
        val totalMemFloats = totalMemTokens * AndroidOrtSam2Backend.MEM_CHANNELS
        val mem = reusableMem?.takeIf { it.size == totalMemFloats }?.also { it.fill(0f) }
            ?: FloatArray(totalMemFloats).also { reusableMem = it }
        val memPos = reusableMemPos?.takeIf { it.size == totalMemFloats }?.also { it.fill(0f) }
            ?: FloatArray(totalMemFloats).also { reusableMemPos = it }
        val slotFloats = hw * AndroidOrtSam2Backend.MEM_CHANNELS
        val tpos = backend.memoryTemporalPosEnc

        // Slot 0: Conditioning frame uses last temporal row (index 6)
        state.conditioningMem?.let { cond ->
            System.arraycopy(cond.memTokens, 0, mem, 0, min(slotFloats, cond.memTokens.size))
            val encRow = tpos.lastOrNull() ?: FloatArray(64)
            addTemporalEncInto(cond.memPos, encRow, memPos, 0, slotFloats)
        }

        // Slots 1..6: Up to (memSlots - 1) recent tracked frames (most recent gets tpos[0], older get tpos[1..5])
        val recentSlots = (memSlots - 1).coerceAtLeast(1)
        val recentDesc = state.recentMems.toList().asReversed()
        for (k in recentDesc.indices.take(recentSlots)) {
            val slotOffset = (k + 1) * slotFloats
            val entry = recentDesc[k]
            System.arraycopy(entry.memTokens, 0, mem, slotOffset, min(slotFloats, entry.memTokens.size))
            val encRow = tpos.getOrElse(k) { tpos.lastOrNull() ?: FloatArray(64) }
            addTemporalEncInto(entry.memPos, encRow, memPos, slotOffset, slotFloats)
        }

        // Pointers: 16 pointer slots x 4 chunks of 64 = 64 tokens starting at memSlots * slotFloats
        val ptrBaseOffset = memSlots * slotFloats
        val ptrDiffs = reusablePtrDiffs
        ptrDiffs.fill(0f)
        val ptrList = state.pointers.toList().asReversed()
        for (j in 0 until min(AndroidOrtSam2Backend.MAX_POINTERS, ptrList.size)) {
            val p = ptrList[j]
            ptrDiffs[j] = ((frameIndex - p.frameIndex).toFloat() / 15f)
            val dstOff = ptrBaseOffset + j * 256
            if (dstOff + min(256, p.pointer256.size) <= mem.size) {
                System.arraycopy(p.pointer256, 0, mem, dstOff, min(256, p.pointer256.size))
            }
        }
        val ptrPosFlat = backend.encodePointerTemporalPos(ptrDiffs)
        for (j in 0 until min(AndroidOrtSam2Backend.MAX_POINTERS, ptrList.size)) {
            val srcPosOff = j * 64
            val dstBase = ptrBaseOffset + j * 256
            for (rep in 0 until 4) {
                if (dstBase + rep * 64 + 64 <= memPos.size && srcPosOff + 64 <= ptrPosFlat.size) {
                    System.arraycopy(ptrPosFlat, srcPosOff, memPos, dstBase + rep * 64, 64)
                }
            }
        }

        return backend.attendMemory(cvf, cvp, mem, memPos)
    }

    private fun addTemporalEncInto(
        srcPos: FloatArray,
        enc64: FloatArray,
        dst: FloatArray,
        dstOffset: Int,
        count: Int
    ) {
        val lim = min(count, srcPos.size)
        for (i in 0 until lim) {
            dst[dstOffset + i] = srcPos[i] + enc64[i and 63]
        }
    }

    private fun transposeVisionFeaturesToSeqFirst(src: FloatArray, spatialTokens: Int, intoBuffer: Int): FloatArray {
        val ch = AndroidOrtSam2Backend.VISION_CHANNELS
        val hw = spatialTokens.coerceAtMost(src.size / ch).coerceAtLeast(1)
        val len = hw * ch
        val out = if (intoBuffer == 0) {
            reusableCvf?.takeIf { it.size == len } ?: FloatArray(len).also { reusableCvf = it }
        } else {
            reusableCvp?.takeIf { it.size == len } ?: FloatArray(len).also { reusableCvp = it }
        }
        for (c in 0 until ch) {
            val cOff = c * hw
            for (pos in 0 until hw) {
                out[pos * ch + c] = src[cOff + pos]
            }
        }
        return out
    }

    private fun encodePromptArrays(group: Sam2PromptGroup, imgSz: Float): Triple<FloatArray, IntArray, Int> {
        val pts = mutableListOf<Pair<Float, Float>>()
        val lbls = mutableListOf<Int>()
        group.box?.let { b ->
            pts.add((b.minX.coerceIn(0f, 1f) * imgSz) to (b.minY.coerceIn(0f, 1f) * imgSz))
            lbls.add(2)
            pts.add((b.maxX.coerceIn(0f, 1f) * imgSz) to (b.maxY.coerceIn(0f, 1f) * imgSz))
            lbls.add(3)
        }
        group.points.forEach { p ->
            pts.add((p.normX.coerceIn(0.001f, 0.999f) * imgSz) to (p.normY.coerceIn(0.001f, 0.999f) * imgSz))
            lbls.add(if (p.isPositive) 1 else 0)
        }
        if (pts.isEmpty()) {
            pts.add(0f to 0f)
            lbls.add(-1)
        }
        val flatPts = FloatArray(pts.size * 2)
        for (i in pts.indices) {
            flatPts[i * 2] = pts[i].first
            flatPts[i * 2 + 1] = pts[i].second
        }
        return Triple(flatPts, lbls.toIntArray(), pts.size)
    }

    private fun buildTrackingResult(
        decodedList: List<Sam2DecodedMask>,
        srcW: Int,
        srcH: Int,
        objectAdjust: Float,
        featherRadius: Float,
        sourceBitmap: Bitmap?,
        includePerObjectMasks: Boolean,
        imagePreprocessMs: Float = 0f,
        encoderMs: Float,
        promptProposalMs: Float = 0f,
        decoderMs: Float,
        memoryAttentionMs: Float,
        memoryEncoderMs: Float
    ): Sam2FrameTrackingResult = synchronized(renderLock) {
        val tRef0 = System.nanoTime()
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        if (decodedList.isEmpty()) {
            return Sam2FrameTrackingResult(
                width = safeW,
                height = safeH,
                combinedAlphaMask = ByteArray(safeW * safeH),
                perObjectMasks = emptyMap(),
                centroidX = 0.5f,
                centroidY = 0.5f,
                coverageFraction = 0f,
                averageIou = 0f,
                anyObjectLostOrOccluded = false,
                trackedObjectIds = emptySet(),
                timing = Sam2FrameTiming(
                    encoderMs = encoderMs,
                    decoderMs = decoderMs,
                    memoryAttentionMs = memoryAttentionMs,
                    memoryEncoderMs = memoryEncoderMs,
                    refinementMs = (System.nanoTime() - tRef0) / 1_000_000f,
                    acceleratorStatus = backend.acceleratorStatus,
                    imagePreprocessMs = imagePreprocessMs,
                    promptProposalMs = promptProposalMs
                )
            )
        }

        val sz = backend.imageSize
        val adjBias = ((50f - objectAdjust.coerceIn(0f, 100f)) / 50f) * 2.3f

        val perObjMasks = if (includePerObjectMasks) LinkedHashMap<Int, ByteArray>(decodedList.size) else emptyMap()
        val trackedIds = LinkedHashSet<Int>(decodedList.size)
        var iouSum = 0f
        var anyLost = false

        val fullResProb: FloatArray = if (decodedList.size == 1 && !includePerObjectMasks) {
            val single = decodedList[0]
            trackedIds.add(single.objectId)
            iouSum = single.iou
            if (single.objectScoreLogit <= 0f) anyLost = true
            val singleLen = single.highResMask512.size
            val singleSide = kotlin.math.sqrt(singleLen.toDouble()).roundToInt()
                .takeIf { it > 0 && it * it == singleLen } ?: sz
            upsampleLogitsToProb(
                logits = single.highResMask512,
                adjBias = adjBias,
                srcW = singleSide,
                srcH = singleSide,
                dstW = safeW,
                dstH = safeH,
                allocNew = false
            )
        } else {
            val dstLen = safeW * safeH
            val dstLogits = reusableCombinedLogits?.takeIf { it.size == dstLen }
                ?: FloatArray(dstLen).also { reusableCombinedLogits = it }
            dstLogits.fill(Float.NEGATIVE_INFINITY)

            for (d in decodedList) {
                trackedIds.add(d.objectId)
                iouSum += d.iou
                if (d.objectScoreLogit <= 0f) anyLost = true
                val m = d.highResMask512
                val dSide = kotlin.math.sqrt(m.size.toDouble()).roundToInt()
                    .takeIf { it > 0 && it * it == m.size } ?: sz
                maxResampleLogitsInto(m, adjBias, dSide, dSide, safeW, safeH, dstLogits)
                if (includePerObjectMasks && perObjMasks is MutableMap<Int, ByteArray>) {
                    val objProb = upsampleLogitsToProb(m, adjBias, dSide, dSide, safeW, safeH, allocNew = true)
                    perObjMasks[d.objectId] = quantizeProbToAlpha(objProb)
                }
            }

            val outProb = reusableProbFull?.takeIf { it.size == dstLen }
                ?: FloatArray(dstLen).also { reusableProbFull = it }
            for (i in 0 until dstLen) {
                val l = dstLogits[i].coerceIn(-12f, 12f)
                outProb[i] = 1f / (1f + exp(-l))
            }
            outProb
        }

        val refinedProb = if (sourceBitmap != null &&
            !sourceBitmap.isRecycled &&
            sourceBitmap.width == safeW &&
            sourceBitmap.height == safeH
        ) {
            refineMaskBoundaryWithSourceImage(fullResProb, sourceBitmap, safeW, safeH, featherRadius)
        } else {
            fullResProb
        }

        val combinedAlphaRaw = quantizeProbToAlpha(refinedProb)

        val smoothR = if (featherRadius >= 5f) ((featherRadius - 2f) / 6f).roundToInt().coerceIn(1, 4) else 0
        val combinedAlpha = if (smoothR >= 1) fastBoxBlur(combinedAlphaRaw, safeW, safeH, smoothR) else combinedAlphaRaw

        var sumX = 0.0
        var sumY = 0.0
        var fgW = 0.0
        var fgCnt = 0
        for (y in 0 until safeH) {
            val row = y * safeW
            for (x in 0 until safeW) {
                val a = combinedAlpha[row + x].toInt() and 0xFF
                if (a >= 96) {
                    val wt = a / 255.0
                    sumX += x * wt
                    sumY += y * wt
                    fgW += wt
                    fgCnt++
                }
            }
        }
        val cx = if (fgW > 1.0) ((sumX / fgW) / safeW).toFloat().coerceIn(0.02f, 0.98f) else 0.5f
        val cy = if (fgW > 1.0) ((sumY / fgW) / safeH).toFloat().coerceIn(0.02f, 0.98f) else 0.5f
        val cov = fgCnt.toFloat() / max(1, safeW * safeH).toFloat()
        val avgIou = iouSum / decodedList.size.coerceAtLeast(1)
        val refinementMs = (System.nanoTime() - tRef0) / 1_000_000f

        return Sam2FrameTrackingResult(
            width = safeW,
            height = safeH,
            combinedAlphaMask = combinedAlpha,
            perObjectMasks = perObjMasks,
            centroidX = cx,
            centroidY = cy,
            coverageFraction = cov,
            averageIou = avgIou,
            anyObjectLostOrOccluded = anyLost,
            trackedObjectIds = trackedIds,
            timing = Sam2FrameTiming(
                encoderMs = encoderMs,
                decoderMs = decoderMs,
                memoryAttentionMs = memoryAttentionMs,
                memoryEncoderMs = memoryEncoderMs,
                refinementMs = refinementMs,
                acceleratorStatus = backend.acceleratorStatus,
                imagePreprocessMs = imagePreprocessMs,
                promptProposalMs = promptProposalMs
            )
        )
    }

    private fun ensureBilinearLut(srcW: Int, srcH: Int, dstW: Int, dstH: Int) {
        val key = (srcW.toLong() shl 45) xor (srcH.toLong() shl 30) xor (dstW.toLong() shl 15) xor dstH.toLong()
        if (lutKey == key && lutY0.size == dstH && lutX0.size == dstW) return
        val scaleX = (srcW - 1).toFloat() / max(1, dstW - 1).toFloat()
        val scaleY = (srcH - 1).toFloat() / max(1, dstH - 1).toFloat()
        val y0Arr = IntArray(dstH)
        val y1Arr = IntArray(dstH)
        val fyArr = FloatArray(dstH)
        for (y in 0 until dstH) {
            val sy = (y * scaleY).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = sy.toInt().coerceIn(0, srcH - 1)
            y0Arr[y] = y0
            y1Arr[y] = min(srcH - 1, y0 + 1)
            fyArr[y] = sy - y0
        }
        val x0Arr = IntArray(dstW)
        val x1Arr = IntArray(dstW)
        val fxArr = FloatArray(dstW)
        for (x in 0 until dstW) {
            val sx = (x * scaleX).coerceIn(0f, (srcW - 1).toFloat())
            val x0 = sx.toInt().coerceIn(0, srcW - 1)
            x0Arr[x] = x0
            x1Arr[x] = min(srcW - 1, x0 + 1)
            fxArr[x] = sx - x0
        }
        lutY0 = y0Arr
        lutY1 = y1Arr
        lutFy = fyArr
        lutX0 = x0Arr
        lutX1 = x1Arr
        lutFx = fxArr
        lutKey = key
    }

    private fun maxResampleLogitsInto(
        logits: FloatArray,
        adjBias: Float,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        dstMaxLogits: FloatArray
    ) {
        val len = dstW * dstH
        if (srcW == dstW && srcH == dstH) {
            val n = min(len, logits.size)
            for (i in 0 until n) {
                val v = logits[i] - adjBias
                if (v > dstMaxLogits[i]) dstMaxLogits[i] = v
            }
            return
        }
        ensureBilinearLut(srcW, srcH, dstW, dstH)
        val y0Arr = lutY0
        val y1Arr = lutY1
        val fyArr = lutFy
        val x0Arr = lutX0
        val x1Arr = lutX1
        val fxArr = lutFx
        for (y in 0 until dstH) {
            val row0 = y0Arr[y] * srcW
            val row1 = y1Arr[y] * srcW
            val fy = fyArr[y]
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val fx = fxArr[x]
                val c00 = logits[row0 + x0]
                val c10 = logits[row0 + x1]
                val c01 = logits[row1 + x0]
                val c11 = logits[row1 + x1]
                val top = c00 + (c10 - c00) * fx
                val bot = c01 + (c11 - c01) * fx
                val v = (top + (bot - top) * fy) - adjBias
                val dstIdx = dstRow + x
                if (v > dstMaxLogits[dstIdx]) dstMaxLogits[dstIdx] = v
            }
        }
    }

    companion object {
        private const val SIGMOID_LUT_MIN = -12f
        private const val SIGMOID_LUT_MAX = 12f
        private const val SIGMOID_LUT_SIZE = 4096
        private const val SIGMOID_LUT_SCALE = (SIGMOID_LUT_SIZE - 1) / (SIGMOID_LUT_MAX - SIGMOID_LUT_MIN)
        private val SIGMOID_LUT = FloatArray(SIGMOID_LUT_SIZE) { i ->
            val x = SIGMOID_LUT_MIN + i.toFloat() / SIGMOID_LUT_SCALE
            1f / (1f + exp(-x))
        }

        /**
         * Scores multi-head SAM candidates so whole objects (matching prompt box & positive points)
         * win over partial sub-part heads even when sub-part IoU scores slightly higher.
         */
        internal fun selectWholeObjectCandidateIndex(
            candidates: Sam2DecodedCandidates,
            imageSize: Int,
            points: FloatArray,
            labels: IntArray,
            numPoints: Int,
            predictedBox: FloatArray? = null
        ): Int {
            val nHeads = candidates.candidateMasks512.size
            if (nHeads <= 1) return 0
            val side = imageSize.coerceAtLeast(1)
            val fSide = side.toFloat()

            var promptBox: FloatArray? = null
            val posPts = ArrayList<Pair<Int, Int>>(4)
            val negPts = ArrayList<Pair<Int, Int>>(4)
            val lim = min(numPoints, min(labels.size, points.size / 2))
            var idx = 0
            while (idx < lim) {
                val lbl = labels[idx]
                if (lbl == 2 && idx + 1 < lim && labels[idx + 1] == 3) {
                    val x0 = (points[idx * 2] / fSide).coerceIn(0f, 1f)
                    val y0 = (points[idx * 2 + 1] / fSide).coerceIn(0f, 1f)
                    val x1 = (points[(idx + 1) * 2] / fSide).coerceIn(0f, 1f)
                    val y1 = (points[(idx + 1) * 2 + 1] / fSide).coerceIn(0f, 1f)
                    promptBox = floatArrayOf(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))
                    idx += 2
                    continue
                }
                val px = points[idx * 2].roundToInt().coerceIn(0, side - 1)
                val py = points[idx * 2 + 1].roundToInt().coerceIn(0, side - 1)
                if (lbl == 1) posPts.add(px to py)
                else if (lbl == 0) negPts.add(px to py)
                idx++
            }

            val refBox = promptBox ?: predictedBox
            var bestIdx = 0
            var bestScore = Float.NEGATIVE_INFINITY
            val stride = if (side >= 128) 4 else 2

            for (k in 0 until nHeads) {
                val maskK = candidates.candidateMasks512[k]
                val iouPred = candidates.iouPreds.getOrElse(k) { 0f }
                if (maskK.size < side * side) {
                    if (iouPred > bestScore) {
                        bestScore = iouPred
                        bestIdx = k
                    }
                    continue
                }

                // Sample mask bounding box & foreground fraction cleanly
                var fgSamples = 0
                var totalSamples = 0
                var minPx = side
                var minPy = side
                var maxPx = -1
                var maxPy = -1
                var y = 0
                while (y < side) {
                    val row = y * side
                    var x = 0
                    while (x < side) {
                        totalSamples++
                        if (maskK[row + x] > 0f) {
                            fgSamples++
                            if (x < minPx) minPx = x
                            if (x > maxPx) maxPx = x
                            if (y < minPy) minPy = y
                            if (y > maxPy) maxPy = y
                        }
                        x += stride
                    }
                    y += stride
                }
                val fgFrac = fgSamples.toFloat() / totalSamples.coerceAtLeast(1).toFloat()
                val maskBox = if (maxPx >= minPx && maxPy >= minPy) {
                    floatArrayOf(
                        minPx.toFloat() / fSide,
                        minPy.toFloat() / fSide,
                        (maxPx + 1).toFloat() / fSide,
                        (maxPy + 1).toFloat() / fSide
                    )
                } else null

                var promptAlign = 0f
                if (posPts.isNotEmpty() || negPts.isNotEmpty()) {
                    var posHits = 0
                    for ((px, py) in posPts) {
                        if (maskK[py * side + px] > 0f) posHits++
                    }
                    var negHits = 0
                    for ((nx, ny) in negPts) {
                        if (maskK[ny * side + nx] > 0f) negHits++
                    }
                    val posRate = if (posPts.isEmpty()) 1f else posHits.toFloat() / posPts.size.toFloat()
                    val negClean = if (negPts.isEmpty()) 1f else 1f - (negHits.toFloat() / negPts.size.toFloat())
                    promptAlign += posRate * 0.22f + negClean * 0.14f - (1f - posRate) * 0.25f - (1f - negClean) * 0.20f
                }

                val boxScore = if (refBox != null && maskBox != null) {
                    val bIoU = SamuraiKalmanFilter.computeBoxIoU(refBox, maskBox)
                    if (promptBox != null) {
                        // Strongly penalize half-object candidates that only cover part of the prompt box
                        bIoU * 0.32f
                    } else {
                        // Tracking mode: blend IoU with Kalman predicted box
                        bIoU * 0.35f
                    }
                } else 0f

                // Prefer whole object masks (within 0.90 canvas coverage) over fragmented micro-parts when IoUs are close
                val wholeAreaBonus = when {
                    fgFrac <= 0.002f -> -0.35f
                    promptBox == null && negPts.isEmpty() && fgFrac in 0.03f..0.75f ->
                        min(fgFrac, 0.45f) * 0.22f
                    fgFrac > 0.92f -> -0.25f
                    else -> 0f
                }

                val totalScore = (if (promptBox == null && predictedBox != null) 0.65f * iouPred else iouPred) +
                    boxScore + promptAlign + wholeAreaBonus
                if (totalScore > bestScore) {
                    bestScore = totalScore
                    bestIdx = k
                }
            }
            return bestIdx
        }
    }

    private fun upsampleLogitsToProb(
        logits: FloatArray,
        adjBias: Float,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        allocNew: Boolean
    ): FloatArray {
        val len = dstW * dstH
        val out = if (allocNew) {
            FloatArray(len)
        } else {
            reusableProbFull?.takeIf { it.size == len } ?: FloatArray(len).also { reusableProbFull = it }
        }
        val sigLut = SIGMOID_LUT
        val sigScale = SIGMOID_LUT_SCALE
        val sigMaxIdx = SIGMOID_LUT_SIZE - 1
        if (srcW == dstW && srcH == dstH) {
            val n = min(len, logits.size)
            for (i in 0 until n) {
                val l = (logits[i] - adjBias).coerceIn(SIGMOID_LUT_MIN, SIGMOID_LUT_MAX)
                val lutIdx = ((l - SIGMOID_LUT_MIN) * sigScale).toInt().coerceIn(0, sigMaxIdx)
                out[i] = sigLut[lutIdx]
            }
            if (n < len) out.fill(0f, n, len)
            return out
        }
        ensureBilinearLut(srcW, srcH, dstW, dstH)
        val y0Arr = lutY0
        val y1Arr = lutY1
        val fyArr = lutFy
        val x0Arr = lutX0
        val x1Arr = lutX1
        val fxArr = lutFx
        for (y in 0 until dstH) {
            val row0 = y0Arr[y] * srcW
            val row1 = y1Arr[y] * srcW
            val fy = fyArr[y]
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val fx = fxArr[x]
                val c00 = logits[row0 + x0]
                val c10 = logits[row0 + x1]
                val c01 = logits[row1 + x0]
                val c11 = logits[row1 + x1]
                val top = c00 + (c10 - c00) * fx
                val bot = c01 + (c11 - c01) * fx
                val logit = ((top + (bot - top) * fy) - adjBias).coerceIn(SIGMOID_LUT_MIN, SIGMOID_LUT_MAX)
                val lutIdx = ((logit - SIGMOID_LUT_MIN) * sigScale).toInt().coerceIn(0, sigMaxIdx)
                out[dstRow + x] = sigLut[lutIdx]
            }
        }
        return out
    }

    private fun refineMaskBoundaryWithSourceImage(
        prob: FloatArray,
        sourceBitmap: Bitmap,
        w: Int,
        h: Int,
        featherRadius: Float = 0f
    ): FloatArray {
        val len = w * h
        if (w < 6 || h < 6 || prob.size < len) return prob
        val srcPx = reusableSrcPixels?.takeIf { it.size == len }
            ?: IntArray(len).also { reusableSrcPixels = it }
        sourceBitmap.getPixels(srcPx, 0, w, 0, 0, w, h)

        val out = reusableRefinedProb?.takeIf { it.size == len }
            ?: FloatArray(len).also { reusableRefinedProb = it }
        return HighResCutoutMatting.refineBoundaryProbabilities(
            prob = prob,
            srcPixels = srcPx,
            outProb = out,
            w = w,
            h = h,
            featherRadius = featherRadius
        )
    }

    private fun quantizeProbToAlpha(prob: FloatArray): ByteArray {
        val out = ByteArray(prob.size)
        for (i in out.indices) {
            val p = prob[i]
            out[i] = when {
                p <= 0.34f -> 0
                p >= 0.66f -> 255.toByte()
                else -> {
                    val t = ((p - 0.34f) / 0.32f).coerceIn(0f, 1f)
                    val s = t * t * (3f - 2f * t)
                    (s * 255f).roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }
        return out
    }

    private fun fastBoxBlur(mask: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
        val len = w * h
        if (w <= 0 || h <= 0 || radius <= 0) return mask
        val temp = reusableBlurTemp?.takeIf { it.size == len } ?: ByteArray(len).also { reusableBlurTemp = it }
        val out = ByteArray(len)
        val maxX = w - 1
        val maxY = h - 1

        // Horizontal sliding-window O(w * h)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            var cnt = 0
            val initEnd = min(maxX, radius)
            for (kx in 0..initEnd) {
                sum += mask[row + kx].toInt() and 0xFF
                cnt++
            }
            temp[row] = (sum / cnt).toByte()
            for (x in 1 until w) {
                val addX = x + radius
                if (addX <= maxX) {
                    sum += mask[row + addX].toInt() and 0xFF
                    cnt++
                }
                val remX = x - radius - 1
                if (remX >= 0) {
                    sum -= mask[row + remX].toInt() and 0xFF
                    cnt--
                }
                temp[row + x] = (sum / cnt).toByte()
            }
        }

        // Vertical sliding-window O(w * h)
        val colSums = IntArray(w)
        val initYEnd = min(maxY, radius)
        var yCnt = 0
        for (ky in 0..initYEnd) {
            val kRow = ky * w
            for (x in 0 until w) {
                colSums[x] += temp[kRow + x].toInt() and 0xFF
            }
            yCnt++
        }
        for (x in 0 until w) {
            out[x] = (colSums[x] / yCnt).toByte()
        }
        for (y in 1 until h) {
            val addY = y + radius
            val remY = y - radius - 1
            if (addY <= maxY) {
                val addRow = addY * w
                for (x in 0 until w) {
                    colSums[x] += temp[addRow + x].toInt() and 0xFF
                }
                yCnt++
            }
            if (remY >= 0) {
                val remRow = remY * w
                for (x in 0 until w) {
                    colSums[x] -= temp[remRow + x].toInt() and 0xFF
                }
                yCnt--
            }
            val dstRow = y * w
            for (x in 0 until w) {
                out[dstRow + x] = (colSums[x] / yCnt).toByte()
            }
        }
        return out
    }

    override fun close() {
        if (closedFlag) return
        closedFlag = true
        synchronized(renderLock) {
            objects.clear()
            lastDecodedMasksForPreview = null
            reusableCvf = null
            reusableCvp = null
            reusableMem = null
            reusableMemPos = null
            reusablePtrBuf = null
            reusableCombinedLogits = null
            reusableProbFull = null
            reusableRefinedProb = null
            reusableSrcPixels = null
            reusableBlurTemp = null
        }
        runCatching { backend.close() }
    }
}

object Sam2OnnxEngine {
    /** Allows JVM tests to supply a custom [Sam2Backend] factory without Android JNI `.so` files. */
    @Volatile
    internal var testBackendFactory: ((Context) -> Sam2Backend)? = null

    fun openVideoTrackingSession(context: Context): Sam2VideoTrackerSession {
        val factory = testBackendFactory
        val backend = factory?.invoke(context) ?: AndroidOrtSam2Backend(context)
        return Sam2VideoTrackerSession(backend)
    }
}
