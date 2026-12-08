package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.example.ui.screens.CutoutPromptPoint
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min

/**
 * Offline SAM 2.1 Hiera Tiny + MediaPipe Proposal Cutout Engine.
 *
 * Strictly requires verified SAM 2.1 ONNX graphs & MediaPipe TFLite proposal models
 * in `filesDir/ai_models/` (via [Sam2ModelManager]) unless a unit-test factory is injected.
 * Never falls back to heuristic, bounding-box, or optical-flow approximations.
 */
object MediaPipeCutoutEngine {

    const val TARGET_OBJECT = "Object"
    const val TARGET_BODY = "Body"
    const val TARGET_CUSTOM = "Custom"

    const val ACTION_KEEP_OBJECT = "KEEP_OBJECT"
    const val ACTION_REMOVE_OBJECT = "REMOVE_OBJECT"

    data class SegmentationMaskResult(
        val width: Int,
        val height: Int,
        val alphaMask: ByteArray,
        val centroidX: Float,
        val centroidY: Float,
        val coverageFraction: Float,
        val usedMediaPipeModel: Boolean,
        val averageIou: Float = 0f,
        val anyObjectLostOrOccluded: Boolean = false,
        val trackedObjectIds: Set<Int> = emptySet(),
        val timing: Sam2FrameTiming? = null
    )

    class CutoutSession(
        val targetMode: String,
        val sam2Tracker: Sam2VideoTrackerSession,
        val proposalSession: OnDeviceObjectProposalHelper.ProposalSession,
        var previousPersonCentroids: Map<Int, Pair<Float, Float>> = emptyMap(),
        var consecutiveOccludedFrames: Int = 0
    ) : AutoCloseable {
        @Volatile
        private var closedFlag = false

        fun isClosed(): Boolean = closedFlag || sam2Tracker.isClosed()

        override fun close() {
            if (closedFlag) return
            closedFlag = true
            runCatching { proposalSession.close() }
            runCatching { sam2Tracker.close() }
            activeSessionCounter.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
        }
    }

    private const val BENCHMARK_TAG = "CutoutPreviewBenchmark"
    private const val LIFECYCLE_TAG = "CutoutLifecycle"

    private val engineLock = java.util.concurrent.locks.ReentrantLock(true)
    private val stateFlagLock = Any()
    private val activeSessionCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val totalOpenedCounter = java.util.concurrent.atomic.AtomicInteger(0)

    val liveSessionCount: Int get() = activeSessionCounter.get()
    val totalOpenedSessionCount: Int get() = totalOpenedCounter.get()

    @Volatile
    private var sessionInvalidated: Boolean = false
    @Volatile
    private var sessionEpoch: Long = 0L

    private var cachedPreviewCtxRef: java.lang.ref.WeakReference<Context>? = null
    private var cachedPreviewSession: CutoutSession? = null
    private var cachedSam2FactoryRef: Any? = null
    private var cachedProposalFactoryRef: Any? = null
    private var cachedVisionKey: Long = 0L
    private var cachedVisionFeatures: Sam2VisionFeatures? = null
    private var cachedPromptKey: String? = null
    private var cachedDecodedMasks: List<Sam2DecodedMask>? = null

    fun resetSessionCountersForTest() {
        totalOpenedCounter.set(0)
    }

    private fun dropFeatureCachesLocked() {
        cachedVisionKey = 0L
        cachedVisionFeatures = null
        cachedPromptKey = null
        cachedDecodedMasks = null
    }

    private fun closeCachedPreviewSessionLocked(reason: String) {
        dropFeatureCachesLocked()
        val existing = cachedPreviewSession
        cachedPreviewSession = null
        cachedPreviewCtxRef = null
        cachedSam2FactoryRef = null
        cachedProposalFactoryRef = null
        if (existing != null) {
            runCatching { existing.close() }
            android.util.Log.d(
                LIFECYCLE_TAG,
                "closeCachedSession reason=$reason live=${activeSessionCounter.get()} totalOpened=${totalOpenedCounter.get()}"
            )
        }
    }

    fun openSession(context: Context?, targetMode: String): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for SAM 2.1 AI Cutout.")
        val hasTestHooks = Sam2OnnxEngine.testBackendFactory != null
        if (!hasTestHooks && !Sam2ModelManager.areAllModelsVerified(ctx)) {
            throw Sam2ModelNotReadyException(
                "SAM 2.1 Hiera Tiny models are not downloaded/verified yet. Connect to download once."
            )
        }
        val tracker = Sam2OnnxEngine.openVideoTrackingSession(ctx)
        val proposals = try {
            OnDeviceObjectProposalHelper.openSession(ctx)
        } catch (t: Throwable) {
            runCatching { tracker.close() }
            throw t
        }
        val live = activeSessionCounter.incrementAndGet()
        val total = totalOpenedCounter.incrementAndGet()
        android.util.Log.d(LIFECYCLE_TAG, "openSession mode=${normalizeTargetMode(targetMode)} live=$live totalOpened=$total")
        return CutoutSession(
            targetMode = normalizeTargetMode(targetMode),
            sam2Tracker = tracker,
            proposalSession = proposals
        )
    }

    /**
     * Transfers or replaces the single active session for sequential video baking so preview and
     * baker NEVER hold duplicate 134MB+ vision_encoder or TFLite sessions simultaneously in RAM.
     */
    fun prepareSessionForVideoBake(context: Context?, targetMode: String): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for SAM 2.1 AI Cutout.")
        val appCtx = ctx.applicationContext ?: ctx
        val normTarget = normalizeTargetMode(targetMode)
        val curSamFactory = Sam2OnnxEngine.testBackendFactory
        val curPropFactory = OnDeviceObjectProposalHelper.testSessionFactory
        engineLock.lock()
        try {
            dropFeatureCachesLocked()
            val existing = cachedPreviewSession
            val shouldInvalidate = synchronized(stateFlagLock) { sessionInvalidated }
            val canReuse = !shouldInvalidate &&
                existing != null &&
                !existing.isClosed() &&
                cachedSam2FactoryRef === curSamFactory &&
                cachedProposalFactoryRef === curPropFactory &&
                cachedPreviewCtxRef?.get() === appCtx
            cachedPreviewSession = null
            cachedPreviewCtxRef = null
            cachedSam2FactoryRef = null
            cachedProposalFactoryRef = null
            if (existing != null && canReuse) {
                existing.sam2Tracker.resetTrackingState()
                existing.previousPersonCentroids = emptyMap()
                existing.consecutiveOccludedFrames = 0
                runCatching { existing.proposalSession.releaseUnusedForMode(normTarget) }
                android.util.Log.d(
                    LIFECYCLE_TAG,
                    "reuseSessionForBake mode=$normTarget live=${activeSessionCounter.get()}"
                )
                return existing
            }
            if (existing != null) {
                runCatching { existing.close() }
            }
            synchronized(stateFlagLock) { sessionInvalidated = false }
            return openSession(appCtx, normTarget)
        } finally {
            engineLock.unlock()
        }
    }

    /**
     * Parks a finished video-bake [CutoutSession] back into the single controlled warm slot
     * (with video-only graphs released) so reopening Cutout is instant with zero native thrash.
     */
    fun returnSessionAfterBake(context: Context?, session: CutoutSession?, targetMode: String) {
        if (session == null) return
        val appCtx = context?.applicationContext ?: context
        val normTarget = normalizeTargetMode(targetMode)
        engineLock.lock()
        try {
            runCatching { session.sam2Tracker.releaseVideoTrackingSessions() }
            runCatching { session.sam2Tracker.resetTrackingState() }
            session.previousPersonCentroids = emptyMap()
            session.consecutiveOccludedFrames = 0
            val shouldInvalidate = synchronized(stateFlagLock) { sessionInvalidated }
            if (appCtx != null &&
                !shouldInvalidate &&
                !session.isClosed() &&
                cachedPreviewSession == null
            ) {
                runCatching { session.proposalSession.releaseUnusedForMode(normTarget) }
                cachedPreviewSession = session
                cachedPreviewCtxRef = java.lang.ref.WeakReference(appCtx)
                cachedSam2FactoryRef = Sam2OnnxEngine.testBackendFactory
                cachedProposalFactoryRef = OnDeviceObjectProposalHelper.testSessionFactory
                android.util.Log.d(
                    LIFECYCLE_TAG,
                    "returnSessionAfterBake parked warm session live=${activeSessionCounter.get()}"
                )
            } else {
                runCatching { session.close() }
                android.util.Log.d(
                    LIFECYCLE_TAG,
                    "returnSessionAfterBake closed session invalidated=$shouldInvalidate live=${activeSessionCounter.get()}"
                )
            }
        } finally {
            engineLock.unlock()
        }
    }

    fun normalizeTargetMode(mode: String?): String = when (mode?.trim()?.lowercase()) {
        "body" -> TARGET_BODY
        "custom", "custom object" -> TARGET_CUSTOM
        else -> TARGET_OBJECT
    }

    fun normalizeActionMode(action: String?): String = when (action?.trim()?.uppercase()) {
        "REMOVE_OBJECT", "REMOVE" -> ACTION_REMOVE_OBJECT
        else -> ACTION_KEEP_OBJECT
    }

    fun releaseFeatureCachesKeepSession() {
        val onAndroidMain = runCatching {
            android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
                !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        }.getOrDefault(false)
        if (onAndroidMain) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                if (engineLock.tryLock()) {
                    try {
                        dropFeatureCachesLocked()
                        cachedPreviewSession?.sam2Tracker?.releaseVideoTrackingSessions()
                    } finally {
                        engineLock.unlock()
                    }
                }
            }
            return
        }
        if (engineLock.tryLock()) {
            try {
                dropFeatureCachesLocked()
                cachedPreviewSession?.sam2Tracker?.releaseVideoTrackingSessions()
            } finally {
                engineLock.unlock()
            }
        }
    }

    /**
     * Marks the active cached session for release WITHOUT blocking the caller/UI thread.
     * Any in-flight worker holding [engineLock] finishes safely first, and the next Cutout open
     * closes the invalidated session before opening a fresh one so live sessions never exceed 1.
     */
    fun invalidatePreviewSession(cleanupScope: kotlinx.coroutines.CoroutineScope? = null) {
        val myEpoch = synchronized(stateFlagLock) {
            sessionInvalidated = true
            ++sessionEpoch
        }
        android.util.Log.d(LIFECYCLE_TAG, "invalidatePreviewSession epoch=$myEpoch")
        val targetScope = cleanupScope ?: kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        targetScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            engineLock.lock()
            try {
                val stillValid = synchronized(stateFlagLock) {
                    sessionInvalidated && sessionEpoch == myEpoch
                }
                if (stillValid && cachedPreviewSession != null) {
                    closeCachedPreviewSessionLocked("async_invalidate")
                }
            } finally {
                engineLock.unlock()
            }
        }
    }

    fun clearPreviewCaches() {
        val myEpoch = synchronized(stateFlagLock) {
            sessionInvalidated = true
            ++sessionEpoch
        }
        val onAndroidMain = runCatching {
            android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
                !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        }.getOrDefault(false)

        if (onAndroidMain) {
            invalidatePreviewSession()
            return
        }

        engineLock.lock()
        try {
            if (sessionEpoch == myEpoch) {
                closeCachedPreviewSessionLocked("sync_clear")
            }
        } finally {
            engineLock.unlock()
        }
    }

    private fun computeBitmapFingerprint(bmp: Bitmap): Long {
        val w = bmp.width
        val h = bmp.height
        var hash = (w.toLong() shl 32) xor h.toLong()
        if (w <= 0 || h <= 0 || bmp.isRecycled) return hash
        for (sy in 0 until 8) {
            val y = ((sy * 2 + 1) * h) / 16
            for (sx in 0 until 8) {
                val x = ((sx * 2 + 1) * w) / 16
                val px = bmp.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
                hash = hash * 31L + px.toLong()
            }
        }
        return hash
    }

    private fun getOrOpenCachedPreviewSessionLocked(context: Context?, normTarget: String): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for SAM 2.1 AI Cutout.")
        val appCtx = ctx.applicationContext ?: ctx
        val curSamFactory = Sam2OnnxEngine.testBackendFactory
        val curPropFactory = OnDeviceObjectProposalHelper.testSessionFactory
        val existing = cachedPreviewSession
        val shouldInvalidate = synchronized(stateFlagLock) { sessionInvalidated }
        val sameFactories = cachedSam2FactoryRef === curSamFactory &&
            cachedProposalFactoryRef === curPropFactory
        val sameCtx = cachedPreviewCtxRef?.get() === appCtx
        if (!shouldInvalidate && existing != null && !existing.isClosed() && sameFactories && sameCtx) {
            runCatching { existing.proposalSession.releaseUnusedForMode(normTarget) }
            return existing
        }
        closeCachedPreviewSessionLocked(if (shouldInvalidate) "reopen_after_invalidate" else "reopen_factory_change")
        synchronized(stateFlagLock) { sessionInvalidated = false }

        val created = openSession(appCtx, normTarget)
        cachedPreviewSession = created
        cachedPreviewCtxRef = java.lang.ref.WeakReference(appCtx)
        cachedSam2FactoryRef = curSamFactory
        cachedProposalFactoryRef = curPropFactory
        return created
    }

    fun buildCustomPromptGroups(
        customPoints: List<CutoutPromptPoint>,
        fallbackAnchorX: Float,
        fallbackAnchorY: Float
    ): List<Sam2PromptGroup> {
        if (customPoints.none { it.isPositive }) {
            return emptyList()
        }
        val grouped = customPoints.groupBy { it.objectId.coerceAtLeast(1) }
        val sortedIds = grouped.keys.sorted()
        val negGlobal = customPoints.filter { !it.isPositive }
        val groups = mutableListOf<Sam2PromptGroup>()
        for (objId in sortedIds) {
            val ownPos = grouped[objId].orEmpty().filter { it.isPositive }
            if (ownPos.isEmpty()) continue
            val merged = (ownPos + negGlobal)
                .distinctBy { "${it.normX}_${it.normY}_${it.isPositive}" }
                .map { pt ->
                    Sam2PromptPoint(
                        objectId = objId,
                        normX = pt.normX.coerceIn(0.001f, 0.999f),
                        normY = pt.normY.coerceIn(0.001f, 0.999f),
                        isPositive = pt.isPositive,
                        frameTimeSecs = pt.frameTimeSecs
                    )
                }
            groups.add(Sam2PromptGroup(objectId = objId, points = merged))
        }
        return groups
    }

    /**
     * Segments a single image or one sequential video frame using genuine SAM 2.1 Hiera Tiny.
     * Entirely serialized under [engineLock] (including mask rendering) so session teardown can never
     * race with live tensor decoding or refinement.
     */
    fun segmentFrameMask(
        context: Context?,
        sourceBitmap: Bitmap,
        targetMode: String,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        featherRadius: Float = 8f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        existingSession: CutoutSession? = null,
        frameIndex: Int = 0,
        frameTimeSecs: Float? = null
    ): SegmentationMaskResult {
        val normTarget = normalizeTargetMode(targetMode)
        val clampedAx = anchorX.coerceIn(0.01f, 0.99f)
        val clampedAy = anchorY.coerceIn(0.01f, 0.99f)
        val clampedAdjust = objectAdjust.coerceIn(0f, 100f)

        if (normTarget == TARGET_CUSTOM &&
            customPoints.none { it.isPositive } &&
            (existingSession == null || frameIndex == 0)
        ) {
            val w = sourceBitmap.width.coerceAtLeast(1)
            val h = sourceBitmap.height.coerceAtLeast(1)
            return SegmentationMaskResult(
                width = w,
                height = h,
                alphaMask = ByteArray(w * h),
                centroidX = 0.5f,
                centroidY = 0.5f,
                coverageFraction = 0f,
                usedMediaPipeModel = true,
                averageIou = 0f,
                anyObjectLostOrOccluded = false,
                trackedObjectIds = emptySet()
            )
        }

        engineLock.lock()
        val trackingResult: Sam2FrameTrackingResult = try {
            if (existingSession == null) {
                val session = getOrOpenCachedPreviewSessionLocked(context, normTarget)
                val bmpKey = computeBitmapFingerprint(sourceBitmap)
                val customSig = if (normTarget == TARGET_CUSTOM && customPoints.isNotEmpty()) {
                    customPoints.joinToString(";") {
                        "${it.objectId}:${(it.normX * 1000).toInt()}:${(it.normY * 1000).toInt()}:${it.isPositive}"
                    }
                } else {
                    "a:${(clampedAx * 1000).toInt()},${(clampedAy * 1000).toInt()}"
                }
                val promptKey = "$bmpKey|$normTarget|$customSig"

                var prepMs = 0f
                var encMs = 0f
                var propMs = 0f
                var decMs = 0f

                val cachedVis = cachedVisionFeatures?.takeIf {
                    cachedVisionKey == bmpKey && it.srcW == sourceBitmap.width && it.srcH == sourceBitmap.height
                } ?: run {
                    val te0 = System.nanoTime()
                    val vis = session.sam2Tracker.encodeSingleImageFeatures(sourceBitmap, reuseBuffers = true)
                    val te1 = System.nanoTime()
                    prepMs = session.sam2Tracker.lastPreprocessMs()
                    encMs = (((te1 - te0) / 1_000_000f) - prepMs).coerceAtLeast(0f)
                    cachedVisionKey = bmpKey
                    cachedVisionFeatures = vis
                    cachedPromptKey = null
                    cachedDecodedMasks = null
                    vis
                }

                val cachedDec = cachedDecodedMasks?.takeIf { cachedPromptKey == promptKey }
                val decoded = if (cachedDec != null) {
                    cachedDec
                } else {
                    val tp0 = System.nanoTime()
                    val prompts = buildInitialPromptGroups(
                        session = session,
                        bitmap = sourceBitmap,
                        targetMode = normTarget,
                        anchorX = clampedAx,
                        anchorY = clampedAy,
                        customPoints = customPoints
                    )
                    val td0 = System.nanoTime()
                    propMs = (td0 - tp0) / 1_000_000f
                    val d = session.sam2Tracker.decodeSingleImageMasks(cachedVis, prompts)
                    decMs = (System.nanoTime() - td0) / 1_000_000f
                    cachedPromptKey = promptKey
                    cachedDecodedMasks = d
                    d
                }

                val res = session.sam2Tracker.renderDecodedMasks(
                    decodedList = decoded,
                    srcW = cachedVis.srcW,
                    srcH = cachedVis.srcH,
                    objectAdjust = clampedAdjust,
                    featherRadius = featherRadius,
                    sourceBitmap = sourceBitmap,
                    includePerObjectMasks = false,
                    imagePreprocessMs = prepMs,
                    encoderMs = encMs,
                    promptProposalMs = propMs,
                    decoderMs = decMs
                )
                res.timing?.let { t ->
                    val rt = Runtime.getRuntime()
                    val javaMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
                    val nativeMb = runCatching { android.os.Debug.getNativeHeapAllocatedSize() / (1024f * 1024f) }.getOrElse { 0f }
                    android.util.Log.d(
                        BENCHMARK_TAG,
                        "mode=$normTarget res=${res.width}x${res.height} prep=${"%.1f".format(t.imagePreprocessMs)}ms " +
                            "enc=${"%.1f".format(t.encoderMs)}ms prop=${"%.1f".format(t.promptProposalMs)}ms dec=${"%.1f".format(t.decoderMs)}ms " +
                            "ref=${"%.1f".format(t.refinementMs)}ms ramJava=${"%.1f".format(javaMb)}MB ramNative=${"%.1f".format(nativeMb)}MB " +
                            "accel=${t.acceleratorStatus}"
                    )
                }
                res
            } else {
                if (existingSession.isClosed()) {
                    throw kotlinx.coroutines.CancellationException("Cutout session closed")
                }
                val session = existingSession
                val timedCustom = if (normTarget == TARGET_CUSTOM && frameTimeSecs != null) {
                    customPoints.filter { pt ->
                        pt.frameTimeSecs != null && kotlin.math.abs(pt.frameTimeSecs - frameTimeSecs) <= 0.04f
                    }
                } else emptyList()

                var propMs = 0f
                val promptsForFrame = when {
                    frameIndex == 0 -> {
                        val tp0 = System.nanoTime()
                        val groups = buildInitialPromptGroups(
                            session = session,
                            bitmap = sourceBitmap,
                            targetMode = normTarget,
                            anchorX = clampedAx,
                            anchorY = clampedAy,
                            customPoints = customPoints
                        )
                        propMs = (System.nanoTime() - tp0) / 1_000_000f
                        groups
                    }
                    timedCustom.isNotEmpty() -> buildCustomPromptGroups(timedCustom, clampedAx, clampedAy)
                    session.consecutiveOccludedFrames >= 4 && normTarget != TARGET_CUSTOM -> {
                        val tp0 = System.nanoTime()
                        val kalmanPred = session.sam2Tracker.getPredictedPoint(
                            session.sam2Tracker.trackedObjectIds().firstOrNull() ?: 1
                        )
                        val recAx = (kalmanPred?.first ?: clampedAx).coerceIn(0.01f, 0.99f)
                        val recAy = (kalmanPred?.second ?: clampedAy).coerceIn(0.01f, 0.99f)
                        val redetect = buildInitialPromptGroups(
                            session = session,
                            bitmap = sourceBitmap,
                            targetMode = normTarget,
                            anchorX = recAx,
                            anchorY = recAy,
                            customPoints = customPoints
                        )
                        propMs = (System.nanoTime() - tp0) / 1_000_000f
                        redetect.filter { g -> session.sam2Tracker.isObjectOccluded(g.objectId) || g.objectId !in session.sam2Tracker.trackedObjectIds() }
                    }
                    else -> emptyList()
                }

                val res = session.sam2Tracker.processVideoFrame(
                    frameIndex = frameIndex,
                    bitmap = sourceBitmap,
                    promptGroupsForFrame = promptsForFrame,
                    objectAdjust = clampedAdjust,
                    featherRadius = featherRadius,
                    includePerObjectMasks = false,
                    promptProposalMs = propMs
                )
                if (res.anyObjectLostOrOccluded) {
                    session.consecutiveOccludedFrames++
                } else {
                    session.consecutiveOccludedFrames = 0
                }
                res
            }
        } finally {
            engineLock.unlock()
        }

        return SegmentationMaskResult(
            width = trackingResult.width,
            height = trackingResult.height,
            alphaMask = trackingResult.combinedAlphaMask,
            centroidX = trackingResult.centroidX,
            centroidY = trackingResult.centroidY,
            coverageFraction = trackingResult.coverageFraction,
            usedMediaPipeModel = true,
            averageIou = trackingResult.averageIou,
            anyObjectLostOrOccluded = trackingResult.anyObjectLostOrOccluded,
            trackedObjectIds = trackingResult.trackedObjectIds,
            timing = trackingResult.timing
        )
    }

    private fun buildInitialPromptGroups(
        session: CutoutSession,
        bitmap: Bitmap,
        targetMode: String,
        anchorX: Float,
        anchorY: Float,
        customPoints: List<CutoutPromptPoint>
    ): List<Sam2PromptGroup> {
        return when (targetMode) {
            TARGET_CUSTOM -> buildCustomPromptGroups(customPoints, anchorX, anchorY)
            TARGET_BODY -> {
                val (groups, centroids) = session.proposalSession.proposeBodyMode(
                    bitmap = bitmap,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    previousPersonCentroids = session.previousPersonCentroids
                )
                session.previousPersonCentroids = centroids
                groups
            }
            else -> session.proposalSession.proposeObjectMode(
                bitmap = bitmap,
                anchorX = anchorX,
                anchorY = anchorY
            )
        }
    }

    /**
     * Applies [maskResult] to [sourceBitmap] respecting [actionMode]:
     *  - ACTION_KEEP_OBJECT: keeps object pixels, background becomes 100% transparent.
     *  - ACTION_REMOVE_OBJECT: cuts out object pixels into a 100% transparent alpha hole so layers below show through.
     */
    fun applyMaskToBitmap(
        sourceBitmap: Bitmap,
        maskResult: SegmentationMaskResult,
        actionMode: String
    ): Bitmap {
        val w = sourceBitmap.width
        val h = sourceBitmap.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        sourceBitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val removeObject = normalizeActionMode(actionMode) == ACTION_REMOVE_OBJECT
        val mask = maskResult.alphaMask
        val count = min(pixels.size, mask.size)
        if (removeObject) {
            for (i in 0 until count) {
                val m = 255 - (mask[i].toInt() and 0xFF)
                when (m) {
                    0 -> pixels[i] = 0
                    255 -> Unit
                    else -> {
                        val orig = pixels[i]
                        val srcA = orig ushr 24
                        val outA = ((m * srcA) / 255).coerceIn(0, 255)
                        pixels[i] = if (outA == 0) 0 else (orig and 0x00FFFFFF) or (outA shl 24)
                    }
                }
            }
        } else {
            for (i in 0 until count) {
                val m = mask[i].toInt() and 0xFF
                when (m) {
                    0 -> pixels[i] = 0
                    255 -> Unit
                    else -> {
                        val orig = pixels[i]
                        val srcA = orig ushr 24
                        val outA = ((m * srcA) / 255).coerceIn(0, 255)
                        pixels[i] = if (outA == 0) 0 else (orig and 0x00FFFFFF) or (outA shl 24)
                    }
                }
            }
        }
        output.setPixels(pixels, 0, w, 0, 0, w, h)
        return output
    }

    /**
     * Builds the canvas yellow full-object highlight overlay bitmap before pressing Cutout.
     */
    fun buildYellowHighlightBitmap(maskResult: SegmentationMaskResult): Bitmap {
        val w = maskResult.width.coerceAtLeast(1)
        val h = maskResult.height.coerceAtLeast(1)
        val mask = maskResult.alphaMask
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(w * h)

        val fillColor = (150 shl 24) or (250 shl 16) or (204 shl 8) or 21     // #96FACC15 translucent golden yellow
        val outlineColor = (245 shl 24) or (254 shl 16) or (240 shl 8) or 138 // #F5FEF08A crisp bright yellow rim

        for (y in 0 until h) {
            val row = y * w
            val yEdge = y <= 1 || y >= h - 2
            for (x in 0 until w) {
                val a = mask[row + x].toInt() and 0xFF
                if (a < 80) {
                    outPixels[row + x] = 0
                    continue
                }
                val isBorder = yEdge || x <= 1 || x >= w - 2 ||
                    (mask[row + x - 1].toInt() and 0xFF) < 80 ||
                    (mask[row + x + 1].toInt() and 0xFF) < 80 ||
                    (mask[row - w + x].toInt() and 0xFF) < 80 ||
                    (mask[row + w + x].toInt() and 0xFF) < 80
                outPixels[row + x] = if (isBorder) outlineColor else fillColor
            }
        }
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    fun propagateNextFrameAnchor(
        prevAnchorX: Float,
        prevAnchorY: Float,
        frameMask: SegmentationMaskResult,
        targetMode: String
    ): Pair<Float, Float> {
        if (frameMask.anyObjectLostOrOccluded ||
            frameMask.coverageFraction < 0.002f ||
            frameMask.coverageFraction > 0.90f
        ) {
            return prevAnchorX to prevAnchorY
        }
        val dx = frameMask.centroidX - prevAnchorX
        val dy = frameMask.centroidY - prevAnchorY
        val maxStep = if (normalizeTargetMode(targetMode) == TARGET_OBJECT) 0.14f else 0.08f
        val dist = hypot(dx, dy)
        val scale = if (dist > maxStep && dist > 1e-4f) (maxStep / dist) else 1f
        val nextX = (prevAnchorX + dx * scale).coerceIn(0.02f, 0.98f)
        val nextY = (prevAnchorY + dy * scale).coerceIn(0.02f, 0.98f)
        return nextX to nextY
    }
}
