package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.example.ui.screens.CutoutPromptPoint
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unified Offline SAM 3.1 Cutout Engine:
 *  - **SAM 3.1**: EfficientTAM-Ti 512 ONNX graphs + `efficientdet_lite0` proposals
 *    across Object, Body, and Custom modes (with temporal memory attention & Kalman tracking).
 */
object MediaPipeCutoutEngine {

    const val TARGET_OBJECT = "Object"
    const val TARGET_BODY = "Body"
    const val TARGET_CUSTOM = "Custom"

    const val ENGINE_SAM3_1 = "SAM_3_1"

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

    data class Photo4KCutoutResult(
        val bitmap: Bitmap?,
        val width: Int = bitmap?.width ?: 0,
        val height: Int = bitmap?.height ?: 0,
        val coverageFraction: Float = 0f,
        val usedMediaPipeModel: Boolean = false,
        val transparentPixels: Int = -1,
        val translucentPixels: Int = -1,
        val opaquePixels: Int = -1
    )

    class CutoutSession(
        val targetMode: String,
        private val appContext: Context,
        var sam2TrackerInitial: Sam2VideoTrackerSession? = null,
        proposalSessionInitial: OnDeviceObjectProposalHelper.ProposalSession? = null,
        var previousPersonCentroids: Map<Int, Pair<Float, Float>> = emptyMap(),
        var consecutiveOccludedFrames: Int = 0,
        val triggeredCustomPointKeys: MutableSet<String> = mutableSetOf()
    ) : AutoCloseable {
        @Volatile
        private var closedFlag = false

        private val componentLock = Any()

        @Volatile
        private var sam2TrackerBacking: Sam2VideoTrackerSession? = sam2TrackerInitial

        @Volatile
        private var proposalSessionBacking: OnDeviceObjectProposalHelper.ProposalSession? = proposalSessionInitial

        val sam2Tracker: Sam2VideoTrackerSession
            get() = getOrOpenSam2Tracker()

        val proposalSession: OnDeviceObjectProposalHelper.ProposalSession
            get() = getOrOpenProposalSession()

        fun getOrOpenSam2Tracker(): Sam2VideoTrackerSession {
            sam2TrackerBacking?.let { if (!it.isClosed()) return it }
            return synchronized(componentLock) {
                if (closedFlag) throw kotlinx.coroutines.CancellationException("CutoutSession closed")
                sam2TrackerBacking?.takeIf { !it.isClosed() }
                    ?: Sam2OnnxEngine.openVideoTrackingSession(appContext).also { sam2TrackerBacking = it }
            }
        }

        fun getOrOpenProposalSession(): OnDeviceObjectProposalHelper.ProposalSession {
            proposalSessionBacking?.let { return it }
            return synchronized(componentLock) {
                if (closedFlag) throw kotlinx.coroutines.CancellationException("CutoutSession closed")
                proposalSessionBacking
                    ?: OnDeviceObjectProposalHelper.openSession(appContext).also { proposalSessionBacking = it }
            }
        }

        fun resetSam2TrackingIfOpen() {
            sam2TrackerBacking?.resetTrackingState()
            triggeredCustomPointKeys.clear()
            previousPersonCentroids = emptyMap()
            consecutiveOccludedFrames = 0
        }

        fun releaseVideoTrackingSessionsIfOpen() {
            sam2TrackerBacking?.releaseVideoTrackingSessions()
        }

        fun releaseUnusedForMode(normTarget: String, engine: String? = null) {
            synchronized(componentLock) {
                if (closedFlag) return
                proposalSessionBacking?.releaseUnusedForMode(normTarget)
            }
        }

        fun isClosed(): Boolean = closedFlag || (sam2TrackerBacking?.isClosed() == true)

        override fun close() {
            if (closedFlag) return
            closedFlag = true
            synchronized(componentLock) {
                runCatching { proposalSessionBacking?.close() }
                proposalSessionBacking = null
                runCatching { sam2TrackerBacking?.close() }
                sam2TrackerBacking = null
            }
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

    // SAM 3.1 preview & max-RAM source-keyed caches (shared between preview & 4K cutout apply)
    private var cachedVisionKey: Long = 0L
    private var cachedVisionFeatures: Sam2VisionFeatures? = null
    private var cachedPromptKey: String? = null
    private var cachedDecodedMasks: List<Sam2DecodedMask>? = null
    private val stableVisionCache = android.util.LruCache<String, Sam2VisionFeatures>(8)
    private val stableDecodedCache = android.util.LruCache<String, List<Sam2DecodedMask>>(16)

    // Live video preview sequential tracking state (tracks moving objects during scrubbing/preview)
    private var previewVideoTrackKey: String? = null
    private var previewVideoLastTimeSecs: Float = -1f
    private var previewVideoLastFrameIdx: Int = 0
    private var previewVideoLastBmpKey: Long = 0L
    private var previewVideoLastDecoded: List<Sam2DecodedMask>? = null

    fun resetSessionCountersForTest() {
        totalOpenedCounter.set(0)
    }

    fun normalizeEngine(engine: String?): String = ENGINE_SAM3_1

    internal fun shouldUseMediaPipeEngine(targetMode: String, engine: String? = null): Boolean = false

    fun areModelsReadyForMode(
        context: Context,
        targetMode: String,
        engine: String? = null
    ): Boolean = Sam2OnnxEngine.testBackendFactory != null || Sam2ModelManager.areAllModelsVerified(context)

    private fun dropFeatureCachesLocked() {
        cachedVisionKey = 0L
        cachedVisionFeatures = null
        cachedPromptKey = null
        cachedDecodedMasks = null
        stableVisionCache.evictAll()
        stableDecodedCache.evictAll()
        previewVideoTrackKey = null
        previewVideoLastTimeSecs = -1f
        previewVideoLastFrameIdx = 0
        previewVideoLastBmpKey = 0L
        previewVideoLastDecoded = null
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

    fun openSession(context: Context?, targetMode: String, engine: String? = null): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for AI Cutout.")
        val appCtx = ctx.applicationContext ?: ctx
        val normTarget = normalizeTargetMode(targetMode)

        val hasTestHooks = Sam2OnnxEngine.testBackendFactory != null
        if (!hasTestHooks && !Sam2ModelManager.areAllModelsVerified(appCtx)) {
            throw Sam2ModelNotReadyException(
                "SAM 3.1 models are not downloaded/verified yet. Connect to download once."
            )
        }
        val tracker = Sam2OnnxEngine.openVideoTrackingSession(appCtx)
        val proposals = try {
            OnDeviceObjectProposalHelper.openSession(appCtx)
        } catch (t: Throwable) {
            runCatching { tracker.close() }
            throw t
        }

        val live = activeSessionCounter.incrementAndGet()
        val total = totalOpenedCounter.incrementAndGet()
        android.util.Log.d(
            LIFECYCLE_TAG,
            "openSession mode=$normTarget engine=SAM3_1 live=$live totalOpened=$total"
        )
        return CutoutSession(
            targetMode = normTarget,
            appContext = appCtx,
            sam2TrackerInitial = tracker,
            proposalSessionInitial = proposals
        )
    }

    /**
     * Transfers or replaces the single active session for video baking so preview and
     * baker NEVER hold duplicate 134MB+ vision_encoder or TFLite sessions simultaneously in RAM.
     */
    fun prepareSessionForVideoBake(
        context: Context?,
        targetMode: String,
        engine: String? = null
    ): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for AI Cutout.")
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
                existing.resetSam2TrackingIfOpen()
                existing.previousPersonCentroids = emptyMap()
                existing.consecutiveOccludedFrames = 0
                existing.releaseUnusedForMode(normTarget, engine)
                android.util.Log.d(
                    LIFECYCLE_TAG,
                    "reuseSessionForBake mode=$normTarget engine=SAM3_1 live=${activeSessionCounter.get()}"
                )
                return existing
            }
            if (existing != null) {
                runCatching { existing.close() }
            }
            synchronized(stateFlagLock) { sessionInvalidated = false }
            return openSession(appCtx, normTarget, engine)
        } finally {
            engineLock.unlock()
        }
    }

    /**
     * Parks a finished video-bake [CutoutSession] back into the single controlled warm slot
     * (with video-only graphs released) so reopening Cutout is instant with zero native thrash.
     */
    fun returnSessionAfterBake(
        context: Context?,
        session: CutoutSession?,
        targetMode: String,
        engine: String? = null
    ) {
        if (session == null) return
        val appCtx = context?.applicationContext ?: context
        val normTarget = normalizeTargetMode(targetMode)
        engineLock.lock()
        try {
            session.releaseVideoTrackingSessionsIfOpen()
            session.resetSam2TrackingIfOpen()
            session.previousPersonCentroids = emptyMap()
            session.consecutiveOccludedFrames = 0
            val shouldInvalidate = synchronized(stateFlagLock) { sessionInvalidated }
            if (appCtx != null &&
                !shouldInvalidate &&
                !session.isClosed() &&
                cachedPreviewSession == null
            ) {
                session.releaseUnusedForMode(normTarget, engine)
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
                        cachedPreviewSession?.releaseVideoTrackingSessionsIfOpen()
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
                cachedPreviewSession?.releaseVideoTrackingSessionsIfOpen()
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

    private fun getOrOpenCachedPreviewSessionLocked(
        context: Context?,
        normTarget: String,
        engine: String? = null
    ): CutoutSession {
        val ctx = context ?: throw Sam2ModelNotReadyException("Context is required for AI Cutout.")
        val appCtx = ctx.applicationContext ?: ctx
        val curSamFactory = Sam2OnnxEngine.testBackendFactory
        val curPropFactory = OnDeviceObjectProposalHelper.testSessionFactory
        val existing = cachedPreviewSession
        val shouldInvalidate = synchronized(stateFlagLock) { sessionInvalidated }
        val sameFactories = cachedSam2FactoryRef === curSamFactory &&
            cachedProposalFactoryRef === curPropFactory
        val sameCtx = cachedPreviewCtxRef?.get() === appCtx
        if (!shouldInvalidate && existing != null && !existing.isClosed() && sameFactories && sameCtx) {
            existing.releaseUnusedForMode(normTarget, engine)
            return existing
        }
        closeCachedPreviewSessionLocked(if (shouldInvalidate) "reopen_after_invalidate" else "reopen_factory_change")
        synchronized(stateFlagLock) { sessionInvalidated = false }

        val created = openSession(appCtx, normTarget, engine)
        cachedPreviewSession = created
        cachedPreviewCtxRef = java.lang.ref.WeakReference(appCtx)
        cachedSam2FactoryRef = curSamFactory
        cachedProposalFactoryRef = curPropFactory
        return created
    }

    private fun customPointKey(pt: CutoutPromptPoint): String =
        "${pt.id}|${pt.objectId}|${(pt.normX * 1000f).roundToInt()}|${(pt.normY * 1000f).roundToInt()}|${pt.isPositive}|${pt.frameTimeSecs?.let { (it * 1000f).roundToInt() } ?: -1}"

    fun resolveCustomAnchorTimeSecs(customPoints: List<CutoutPromptPoint>): Float? {
        val posTimes = customPoints.filter { it.isPositive }.mapNotNull { it.frameTimeSecs }
        if (posTimes.isNotEmpty()) return posTimes.minOrNull()
        return customPoints.mapNotNull { it.frameTimeSecs }.minOrNull()
    }

    fun filterCustomAnchorPoints(
        customPoints: List<CutoutPromptPoint>,
        anchorTimeSecs: Float? = resolveCustomAnchorTimeSecs(customPoints)
    ): List<CutoutPromptPoint> {
        if (anchorTimeSecs == null) return customPoints
        return customPoints.filter { pt ->
            pt.frameTimeSecs == null || kotlin.math.abs(pt.frameTimeSecs - anchorTimeSecs) <= 0.05f
        }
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
     * Segments a single image or one sequential video frame using SAM 3.1.
     * Entirely serialized under [engineLock] so session teardown can never race with live inference.
     */
    fun segmentFrameMask(
        context: Context?,
        sourceBitmap: Bitmap,
        targetMode: String,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        featherRadius: Float = 0f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        existingSession: CutoutSession? = null,
        frameIndex: Int = 0,
        frameTimeSecs: Float? = null,
        engine: String? = null,
        stableSourceKey: String? = null,
        anchorFrameIndex: Int = 0,
        frameStepSecs: Float = 0.033f,
        currLuma: CutoutOpticalFlowTracker.LumaFrame? = null
    ): SegmentationMaskResult {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return SegmentationMaskResult(
                width = 1,
                height = 1,
                alphaMask = ByteArray(1),
                centroidX = 0.5f,
                centroidY = 0.5f,
                coverageFraction = 0f,
                usedMediaPipeModel = false
            )
        }
        val normTarget = normalizeTargetMode(targetMode)
        val clampedAx = anchorX.coerceIn(0.01f, 0.99f)
        val clampedAy = anchorY.coerceIn(0.01f, 0.99f)
        val clampedAdjust = objectAdjust.coerceIn(0f, 100f)

        if (normTarget == TARGET_CUSTOM &&
            customPoints.none { it.isPositive } &&
            (existingSession == null || frameIndex == anchorFrameIndex)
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
                usedMediaPipeModel = false,
                averageIou = 0f,
                anyObjectLostOrOccluded = false,
                trackedObjectIds = emptySet()
            )
        }

        engineLock.lock()
        val trackingResult: Sam2FrameTrackingResult = try {
            if (existingSession == null) {
                val session = getOrOpenCachedPreviewSessionLocked(context, normTarget, engine)
                val tracker = session.getOrOpenSam2Tracker()
                val bmpKey = computeBitmapFingerprint(sourceBitmap)
                val isVideoPreview = frameTimeSecs != null &&
                    stableSourceKey != null &&
                    !stableSourceKey.endsWith("|-1")

                if (isVideoPreview) {
                    val curTime = frameTimeSecs!!
                    val customAnchorT = if (normTarget == TARGET_CUSTOM) resolveCustomAnchorTimeSecs(customPoints) ?: 0f else 0f
                    val trackSig = if (normTarget == TARGET_CUSTOM && customPoints.isNotEmpty()) {
                        customPoints.joinToString(";") {
                            "${it.objectId}:${(it.normX * 1000).toInt()}:${(it.normY * 1000).toInt()}:${it.isPositive}:${it.frameTimeSecs?.let { t -> (t * 100).toInt() } ?: -1}"
                        }
                    } else {
                        "a:${(clampedAx * 1000).toInt()},${(clampedAy * 1000).toInt()}"
                    }
                    val videoTrackKey = "$stableSourceKey|$normTarget|${normalizeEngine(engine)}|$trackSig"
                    val cachedSameFrame = previewVideoTrackKey == videoTrackKey &&
                        kotlin.math.abs(curTime - previewVideoLastTimeSecs) <= 0.02f &&
                        bmpKey == previewVideoLastBmpKey &&
                        previewVideoLastDecoded != null

                    if (cachedSameFrame) {
                        tracker.renderDecodedMasks(
                            decodedList = previewVideoLastDecoded!!,
                            srcW = sourceBitmap.width,
                            srcH = sourceBitmap.height,
                            objectAdjust = clampedAdjust,
                            featherRadius = featherRadius,
                            sourceBitmap = sourceBitmap,
                            includePerObjectMasks = false
                        )
                    } else {
                        val shouldReset = previewVideoTrackKey != videoTrackKey ||
                            curTime < previewVideoLastTimeSecs - 0.04f ||
                            (kotlin.math.abs(curTime - customAnchorT) <= 0.03f &&
                                kotlin.math.abs(previewVideoLastTimeSecs - customAnchorT) > 0.04f) ||
                            tracker.trackedObjectIds().isEmpty()

                        val nextIdx: Int
                        var propMs = 0f
                        val promptsForFrame: List<Sam2PromptGroup>
                        if (shouldReset) {
                            session.resetSam2TrackingIfOpen()
                            previewVideoTrackKey = videoTrackKey
                            previewVideoLastFrameIdx = 0
                            nextIdx = 0
                            val seedCustom = if (normTarget == TARGET_CUSTOM) {
                                filterCustomAnchorPoints(customPoints, customAnchorT)
                            } else customPoints
                            val tp0 = System.nanoTime()
                            promptsForFrame = buildInitialPromptGroups(
                                session = session,
                                bitmap = sourceBitmap,
                                targetMode = normTarget,
                                anchorX = clampedAx,
                                anchorY = clampedAy,
                                customPoints = seedCustom
                            )
                            propMs = (System.nanoTime() - tp0) / 1_000_000f
                            seedCustom.forEach { session.triggeredCustomPointKeys.add(customPointKey(it)) }
                        } else {
                            nextIdx = previewVideoLastFrameIdx + 1
                            previewVideoLastFrameIdx = nextIdx
                            val timedCustom = if (normTarget == TARGET_CUSTOM) {
                                customPoints.filter { pt ->
                                    val ptKey = customPointKey(pt)
                                    val ptT = pt.frameTimeSecs
                                    ptT != null &&
                                        ptKey !in session.triggeredCustomPointKeys &&
                                        ptT >= previewVideoLastTimeSecs - 0.02f &&
                                        ptT <= curTime + 0.04f
                                }
                            } else emptyList()
                            timedCustom.forEach { session.triggeredCustomPointKeys.add(customPointKey(it)) }
                            promptsForFrame = if (timedCustom.isNotEmpty()) {
                                buildCustomPromptGroups(timedCustom, clampedAx, clampedAy)
                            } else emptyList()
                        }

                        val res = tracker.processVideoFrame(
                            frameIndex = nextIdx,
                            bitmap = sourceBitmap,
                            promptGroupsForFrame = promptsForFrame,
                            objectAdjust = clampedAdjust,
                            featherRadius = featherRadius,
                            includePerObjectMasks = false,
                            promptProposalMs = propMs,
                            currLuma = currLuma
                        )
                        previewVideoLastTimeSecs = curTime
                        previewVideoLastBmpKey = bmpKey
                        previewVideoLastDecoded = tracker.lastDecodedMasksSnapshot()
                        res
                    }
                } else {
                    val customSig = if (normTarget == TARGET_CUSTOM && customPoints.isNotEmpty()) {
                        customPoints.joinToString(";") {
                            "${it.objectId}:${(it.normX * 1000).toInt()}:${(it.normY * 1000).toInt()}:${it.isPositive}"
                        }
                    } else {
                        "a:${(clampedAx * 1000).toInt()},${(clampedAy * 1000).toInt()}"
                    }
                    val sourceIdentity = stableSourceKey ?: bmpKey.toString()
                    val promptKey = "$sourceIdentity|$normTarget|${normalizeEngine(engine)}|$customSig"

                    var prepMs = 0f
                    var encMs = 0f
                    var propMs = 0f
                    var decMs = 0f

                    val stableVis = stableSourceKey?.let { stableVisionCache.get(it) }
                    val cachedVis = stableVis ?: cachedVisionFeatures?.takeIf {
                        cachedVisionKey == bmpKey && it.srcW == sourceBitmap.width && it.srcH == sourceBitmap.height
                    } ?: run {
                        val te0 = System.nanoTime()
                        val vis = tracker.encodeSingleImageFeatures(sourceBitmap, reuseBuffers = true)
                        val te1 = System.nanoTime()
                        prepMs = tracker.lastPreprocessMs()
                        encMs = (((te1 - te0) / 1_000_000f) - prepMs).coerceAtLeast(0f)
                        cachedVisionKey = bmpKey
                        cachedVisionFeatures = vis
                        cachedPromptKey = null
                        cachedDecodedMasks = null
                        if (stableSourceKey != null) {
                            stableVisionCache.put(stableSourceKey, vis)
                        }
                        vis
                    }

                    val stableDec = if (stableSourceKey != null) stableDecodedCache.get(promptKey) else null
                    val cachedDec = stableDec ?: cachedDecodedMasks?.takeIf { cachedPromptKey == promptKey }
                    val decRaw = if (cachedDec != null) {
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
                        val d = tracker.decodeSingleImageMasks(cachedVis, prompts)
                        decMs = (System.nanoTime() - td0) / 1_000_000f
                        cachedPromptKey = promptKey
                        cachedDecodedMasks = d
                        if (stableSourceKey != null) {
                            stableDecodedCache.put(promptKey, d)
                        }
                        d
                    }
                    val decoded = refineHighResPhotoDecodedMasksWithRoiLocked(
                        tracker = tracker,
                        sourceBitmap = sourceBitmap,
                        baseDecoded = decRaw,
                        normTarget = normTarget,
                        anchorX = clampedAx,
                        anchorY = clampedAy,
                        objectAdjust = clampedAdjust,
                        customPoints = customPoints,
                        promptKey = promptKey,
                        stableSourceKey = stableSourceKey
                    )

                    val res = tracker.renderDecodedMasks(
                        decodedList = decoded,
                        srcW = sourceBitmap.width,
                        srcH = sourceBitmap.height,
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
                            "brain=SAM3_1_EfficientTAM mode=$normTarget res=${res.width}x${res.height} prep=${"%.1f".format(t.imagePreprocessMs)}ms " +
                                "enc=${"%.1f".format(t.encoderMs)}ms prop=${"%.1f".format(t.promptProposalMs)}ms dec=${"%.1f".format(t.decoderMs)}ms " +
                                "ref=${"%.1f".format(t.refinementMs)}ms ramJava=${"%.1f".format(javaMb)}MB ramNative=${"%.1f".format(nativeMb)}MB " +
                                "accel=${t.acceleratorStatus}"
                        )
                    }
                    res
                }
            } else {
                if (existingSession.isClosed()) {
                    throw kotlinx.coroutines.CancellationException("Cutout session closed")
                }
                val session = existingSession
                val tracker = session.getOrOpenSam2Tracker()
                val customAnchorT = if (normTarget == TARGET_CUSTOM) resolveCustomAnchorTimeSecs(customPoints) else null
                val halfFrameTol = (frameStepSecs * 0.52f).coerceIn(0.005f, 0.04f)
                val timedCustom = if (normTarget == TARGET_CUSTOM && frameIndex != anchorFrameIndex && frameTimeSecs != null) {
                    customPoints.filter { pt ->
                        val ptT = pt.frameTimeSecs ?: return@filter false
                        val ptKey = customPointKey(pt)
                        val isAnchorPoint = customAnchorT != null && kotlin.math.abs(ptT - customAnchorT) <= 0.05f
                        !isAnchorPoint &&
                            ptKey !in session.triggeredCustomPointKeys &&
                            kotlin.math.abs(ptT - frameTimeSecs) <= halfFrameTol
                    }
                } else emptyList()

                var propMs = 0f
                val promptsForFrame = when {
                    frameIndex == anchorFrameIndex -> {
                        val seedCustom = if (normTarget == TARGET_CUSTOM) {
                            filterCustomAnchorPoints(customPoints, customAnchorT)
                        } else customPoints
                        val tp0 = System.nanoTime()
                        val groups = buildInitialPromptGroups(
                            session = session,
                            bitmap = sourceBitmap,
                            targetMode = normTarget,
                            anchorX = clampedAx,
                            anchorY = clampedAy,
                            customPoints = seedCustom
                        )
                        propMs = (System.nanoTime() - tp0) / 1_000_000f
                        seedCustom.forEach { session.triggeredCustomPointKeys.add(customPointKey(it)) }
                        groups
                    }
                    timedCustom.isNotEmpty() -> {
                        timedCustom.forEach { session.triggeredCustomPointKeys.add(customPointKey(it)) }
                        buildCustomPromptGroups(timedCustom, clampedAx, clampedAy)
                    }
                    session.consecutiveOccludedFrames >= 4 && normTarget != TARGET_CUSTOM -> {
                        val tp0 = System.nanoTime()
                        val kalmanPred = tracker.getPredictedPoint(
                            tracker.trackedObjectIds().firstOrNull() ?: 1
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
                        redetect.filter { g -> tracker.isObjectOccluded(g.objectId) || g.objectId !in tracker.trackedObjectIds() }
                    }
                    else -> emptyList()
                }

                val res = tracker.processVideoFrame(
                    frameIndex = frameIndex,
                    bitmap = sourceBitmap,
                    promptGroupsForFrame = promptsForFrame,
                    objectAdjust = clampedAdjust,
                    featherRadius = featherRadius,
                    includePerObjectMasks = false,
                    promptProposalMs = propMs,
                    currLuma = currLuma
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
            usedMediaPipeModel = false,
            averageIou = trackingResult.averageIou,
            anyObjectLostOrOccluded = trackingResult.anyObjectLostOrOccluded,
            trackedObjectIds = trackingResult.trackedObjectIds,
            timing = trackingResult.timing
        )
    }

    /**
     * Runs neural segmentation on [sourceBitmap] via SAM 3.1 and produces a 4K-pixel-precision
     * (`3840px` long side) sharp cutout bitmap directly via [HighResCutoutMatting].
     * Even small 480px photos are cut out at full 4K boundary & hair detail without blockiness.
     */
    fun segmentAndApply4KCutout(
        context: Context?,
        sourceBitmap: Bitmap,
        targetMode: String,
        actionMode: String,
        anchorX: Float = 0.5f,
        anchorY: Float = 0.5f,
        featherRadius: Float = 0f,
        objectAdjust: Float = 50f,
        customPoints: List<CutoutPromptPoint> = emptyList(),
        engine: String? = null,
        stableSourceKey: String? = null
    ): Photo4KCutoutResult {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return Photo4KCutoutResult(
                bitmap = null,
                width = 0,
                height = 0,
                coverageFraction = 0f,
                usedMediaPipeModel = false
            )
        }
        val normTarget = normalizeTargetMode(targetMode)
        val normAction = normalizeActionMode(actionMode)
        val clampedAx = anchorX.coerceIn(0.01f, 0.99f)
        val clampedAy = anchorY.coerceIn(0.01f, 0.99f)
        val clampedAdjust = objectAdjust.coerceIn(0f, 100f)

        if (normTarget == TARGET_CUSTOM && customPoints.none { it.isPositive }) {
            return Photo4KCutoutResult(
                bitmap = null,
                width = sourceBitmap.width.coerceAtLeast(1),
                height = sourceBitmap.height.coerceAtLeast(1),
                coverageFraction = 0f,
                usedMediaPipeModel = false
            )
        }

        val rawProbsCopy: FloatArray? = null
        val rawHairCopy: FloatArray? = null
        var rawLogitsCopy: FloatArray? = null
        var maskW = 1
        var maskH = 1

        engineLock.lock()
        try {
            val session = getOrOpenCachedPreviewSessionLocked(context, normTarget, engine)
            val tracker = session.getOrOpenSam2Tracker()
            val bmpKey = computeBitmapFingerprint(sourceBitmap)
            val customSig = if (normTarget == TARGET_CUSTOM && customPoints.isNotEmpty()) {
                customPoints.joinToString(";") {
                    "${it.objectId}:${(it.normX * 1000).toInt()}:${(it.normY * 1000).toInt()}:${it.isPositive}"
                }
            } else {
                "a:${(clampedAx * 1000).toInt()},${(clampedAy * 1000).toInt()}"
            }
            val sourceIdentity = stableSourceKey ?: bmpKey.toString()
            val promptKey = "$sourceIdentity|$normTarget|${normalizeEngine(engine)}|$customSig"
            val stableVis = stableSourceKey?.let { stableVisionCache.get(it) }
            val cachedVis = stableVis ?: cachedVisionFeatures?.takeIf {
                cachedVisionKey == bmpKey && it.srcW == sourceBitmap.width && it.srcH == sourceBitmap.height
            } ?: run {
                val vis = tracker.encodeSingleImageFeatures(sourceBitmap, reuseBuffers = true)
                cachedVisionKey = bmpKey
                cachedVisionFeatures = vis
                cachedPromptKey = null
                cachedDecodedMasks = null
                if (stableSourceKey != null) {
                    stableVisionCache.put(stableSourceKey, vis)
                }
                vis
            }
            val stableDec = if (stableSourceKey != null) stableDecodedCache.get(promptKey) else null
            val decRaw = stableDec ?: cachedDecodedMasks?.takeIf { cachedPromptKey == promptKey } ?: run {
                val prompts = buildInitialPromptGroups(
                    session = session,
                    bitmap = sourceBitmap,
                    targetMode = normTarget,
                    anchorX = clampedAx,
                    anchorY = clampedAy,
                    customPoints = customPoints
                )
                val d = tracker.decodeSingleImageMasks(cachedVis, prompts)
                cachedPromptKey = promptKey
                cachedDecodedMasks = d
                if (stableSourceKey != null) {
                    stableDecodedCache.put(promptKey, d)
                }
                d
            }
            val decoded = refineHighResPhotoDecodedMasksWithRoiLocked(
                tracker = tracker,
                sourceBitmap = sourceBitmap,
                baseDecoded = decRaw,
                normTarget = normTarget,
                anchorX = clampedAx,
                anchorY = clampedAy,
                objectAdjust = clampedAdjust,
                customPoints = customPoints,
                promptKey = promptKey,
                stableSourceKey = stableSourceKey
            )
            if (decoded.isNotEmpty()) {
                val side = (kotlin.math.sqrt(decoded[0].highResMask512.size.toDouble()).toInt()).coerceAtLeast(1)
                maskW = side
                maskH = side
                val totalGrid = side * side
                val combined = FloatArray(totalGrid) { Float.NEGATIVE_INFINITY }
                for (d in decoded) {
                    val m = d.highResMask512
                    val lim = min(totalGrid, m.size)
                    for (i in 0 until lim) {
                        if (m[i] > combined[i]) combined[i] = m[i]
                    }
                }
                rawLogitsCopy = combined
            }
        } finally {
            engineLock.unlock()
        }

        val gridTotal = (maskW * maskH).coerceAtLeast(1)
        val adjBias = ((50f - clampedAdjust) / 50f) * 2.3f
        var fgCells = 0
        val logits = rawLogitsCopy
        val probs = rawProbsCopy
        if (logits != null && logits.isNotEmpty()) {
            val n = min(gridTotal, logits.size)
            for (i in 0 until n) {
                if ((logits[i] - adjBias) >= 0f) fgCells++
            }
        } else if (probs != null && probs.isNotEmpty()) {
            val probThresh = 1f / (1f + kotlin.math.exp(-adjBias))
            val n = min(gridTotal, probs.size)
            for (i in 0 until n) {
                if (probs[i] >= probThresh) fgCells++
            }
        }
        val coverage = fgCells.toFloat() / gridTotal.toFloat()
        if (coverage <= 0.0001f) {
            return Photo4KCutoutResult(
                bitmap = null,
                width = sourceBitmap.width.coerceAtLeast(1),
                height = sourceBitmap.height.coerceAtLeast(1),
                coverageFraction = 0f,
                usedMediaPipeModel = false
            )
        }

        // Fast single-pass bilateral boundary polish at source scale (up to 1600px) before 4K matte generation
        var finalProbs = probs
        var finalLogits = logits
        var finalHair = rawHairCopy
        var finalMaskW = maskW
        var finalMaskH = maskH
        var finalObjectAdjust = clampedAdjust

        val srcLongSide = kotlin.math.max(sourceBitmap.width, sourceBitmap.height)
        val refineLongSide = srcLongSide.coerceIn(512, 1600)
        if (srcLongSide >= 64) {
            val (refW, refH) = HighResCutoutMatting.computeTarget4KDimensions(
                srcW = sourceBitmap.width,
                srcH = sourceBitmap.height,
                maxLongSide = refineLongSide
            )
            val adjBase = FloatArray(gridTotal)
            if (logits != null && logits.isNotEmpty()) {
                val n = min(gridTotal, logits.size)
                for (i in 0 until n) {
                    val x = (logits[i] - adjBias).coerceIn(-12f, 12f)
                    adjBase[i] = 1f / (1f + kotlin.math.exp(-x))
                }
            } else if (probs != null && probs.isNotEmpty()) {
                val n = min(gridTotal, probs.size)
                if (kotlin.math.abs(adjBias) < 0.01f) {
                    for (i in 0 until n) adjBase[i] = probs[i].coerceIn(0f, 1f)
                } else {
                    for (i in 0 until n) {
                        val p = probs[i].coerceIn(0.0003f, 0.9997f)
                        val l = (kotlin.math.ln(p / (1f - p)) - adjBias).coerceIn(-12f, 12f)
                        adjBase[i] = 1f / (1f + kotlin.math.exp(-l))
                    }
                }
            }

            val upProb = bilinearUpsampleFloatGrid(adjBase, maskW, maskH, refW, refH)
            val upHair = rawHairCopy?.takeIf { it.size >= gridTotal }?.let {
                bilinearUpsampleFloatGrid(it, maskW, maskH, refW, refH)
            }
            val refLen = refW * refH
            val refSrcBmp = if (sourceBitmap.width == refW && sourceBitmap.height == refH) {
                if (sourceBitmap.config == Bitmap.Config.ARGB_8888) sourceBitmap else sourceBitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                val scaled = Bitmap.createScaledBitmap(sourceBitmap, refW, refH, true)
                if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, false).also {
                    if (it !== scaled && scaled !== sourceBitmap && !scaled.isRecycled) scaled.recycle()
                }
            }
            if (refSrcBmp != null && !refSrcBmp.isRecycled) {
                try {
                    val refPx = IntArray(refLen)
                    refSrcBmp.getPixels(refPx, 0, refW, 0, 0, refW, refH)
                    val pass1 = FloatArray(refLen)
                    HighResCutoutMatting.refineBoundaryProbabilities(
                        prob = upProb,
                        srcPixels = refPx,
                        outProb = pass1,
                        w = refW,
                        h = refH,
                        hairProb = upHair,
                        featherRadius = featherRadius
                    )
                    finalProbs = pass1
                    finalLogits = null
                    finalHair = upHair
                    finalMaskW = refW
                    finalMaskH = refH
                    finalObjectAdjust = 50f
                } finally {
                    if (refSrcBmp !== sourceBitmap && !refSrcBmp.isRecycled &&
                        !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
                    ) {
                        refSrcBmp.recycle()
                    }
                }
            }
        }

        val cutOut = HighResCutoutMatting.buildSharp4KCutoutWithStats(
            sourceBitmap = sourceBitmap,
            rawProbs = finalProbs,
            rawLogits = finalLogits,
            maskW = finalMaskW,
            maskH = finalMaskH,
            actionMode = normAction,
            objectAdjust = finalObjectAdjust,
            featherRadius = featherRadius,
            hairProbs = finalHair
        )
        val cutBmp = cutOut.bitmap
        return Photo4KCutoutResult(
            bitmap = cutBmp,
            width = cutBmp.width,
            height = cutBmp.height,
            coverageFraction = coverage,
            usedMediaPipeModel = false,
            transparentPixels = cutOut.transparentPixels,
            translucentPixels = cutOut.translucentPixels,
            opaquePixels = cutOut.opaquePixels
        )
    }

    private fun bilinearUpsampleFloatGrid(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        val len = dstW * dstH
        if (srcW == dstW && srcH == dstH) return src.copyOf(len)
        val out = FloatArray(len)
        val scaleX = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val scaleY = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f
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
        for (y in 0 until dstH) {
            val sy = (y * scaleY).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = sy.toInt().coerceIn(0, srcH - 1)
            val y1 = min(srcH - 1, y0 + 1)
            val fy = sy - y0
            val r0 = y0 * srcW
            val r1 = y1 * srcW
            val dRow = y * dstW
            for (x in 0 until dstW) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val fx = fxArr[x]
                val top = src[r0 + x0] + (src[r0 + x1] - src[r0 + x0]) * fx
                val bot = src[r1 + x0] + (src[r1 + x1] - src[r1 + x0]) * fx
                out[dRow + x] = (top + (bot - top) * fy).coerceIn(0f, 1f)
            }
        }
        return out
    }

    /**
     * Multi-Scale ROI Zoom Refinement for High-Res (4K/8K) Photos:
     * When the subject occupies `< 72%` of the image, runs a second zoomed-in SAM 3.1 pass on the
     * padded subject crop so the 512x512 encoder allocates 2x-4x denser spatial tokens around fine
     * hair and tight edges, then seamlessly feathers the zoomed logits back into the global grid.
     */
    private fun refineHighResPhotoDecodedMasksWithRoiLocked(
        tracker: Sam2VideoTrackerSession,
        sourceBitmap: Bitmap,
        baseDecoded: List<Sam2DecodedMask>,
        normTarget: String,
        anchorX: Float,
        anchorY: Float,
        objectAdjust: Float,
        customPoints: List<CutoutPromptPoint>,
        promptKey: String,
        stableSourceKey: String?
    ): List<Sam2DecodedMask> {
        val sw = sourceBitmap.width
        val sh = sourceBitmap.height
        if (baseDecoded.isEmpty() || max(sw, sh) < 1024 || sw < 128 || sh < 128) {
            return baseDecoded
        }
        val side = kotlin.math.sqrt(baseDecoded[0].highResMask512.size.toDouble()).toInt()
        if (side < 16) return baseDecoded

        val roiCacheKey = "$promptKey|roiMerged"
        stableSourceKey?.let {
            stableDecodedCache.get(roiCacheKey)?.let { cachedMerged ->
                return cachedMerged
            }
        }

        val adjBias = ((50f - objectAdjust.coerceIn(0f, 100f)) / 50f) * 2.3f
        val total = side * side
        var minX = side
        var minY = side
        var maxX = -1
        var maxY = -1
        var fgCount = 0
        for (i in 0 until total) {
            var bestLogit = Float.NEGATIVE_INFINITY
            for (d in baseDecoded) {
                val v = d.highResMask512.getOrElse(i) { Float.NEGATIVE_INFINITY }
                if (v > bestLogit) bestLogit = v
            }
            if ((bestLogit - adjBias) >= -0.25f) {
                val x = i % side
                val y = i / side
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                fgCount++
            }
        }
        if (maxX <= minX || maxY <= minY || fgCount < 16) return baseDecoded

        val nMinX = minX.toFloat() / side.toFloat()
        val nMinY = minY.toFloat() / side.toFloat()
        val nMaxX = (maxX + 1).toFloat() / side.toFloat()
        val nMaxY = (maxY + 1).toFloat() / side.toFloat()
        val boxArea = (nMaxX - nMinX) * (nMaxY - nMinY)
        if (boxArea !in 0.004f..0.72f) return baseDecoded

        val padX = max(0.06f, (nMaxX - nMinX) * 0.18f)
        val padY = max(0.06f, (nMaxY - nMinY) * 0.18f)
        val rx0 = (nMinX - padX).coerceIn(0f, 0.88f)
        val ry0 = (nMinY - padY).coerceIn(0f, 0.88f)
        val rx1 = (nMaxX + padX).coerceIn((rx0 + 0.10f).coerceAtMost(0.99f), 1f)
        val ry1 = (nMaxY + padY).coerceIn((ry0 + 0.10f).coerceAtMost(0.99f), 1f)
        val cropArea = (rx1 - rx0) * (ry1 - ry0)
        if (cropArea >= 0.80f) return baseDecoded

        val maxCx = (sw - 64).coerceAtLeast(0)
        val maxCy = (sh - 64).coerceAtLeast(0)
        val cx = (rx0 * sw).toInt().coerceIn(0, maxCx)
        val cy = (ry0 * sh).toInt().coerceIn(0, maxCy)
        val availW = (sw - cx).coerceAtLeast(1)
        val availH = (sh - cy).coerceAtLeast(1)
        val cw = ((rx1 - rx0) * sw).roundToInt().coerceIn(min(64, availW), availW)
        val ch = ((ry1 - ry0) * sh).roundToInt().coerceIn(min(64, availH), availH)
        val rSpanX = cw.toFloat() / sw.toFloat()
        val rSpanY = ch.toFloat() / sh.toFloat()
        val rStartX = cx.toFloat() / sw.toFloat()
        val rStartY = cy.toFloat() / sh.toFloat()

        val roiPrompts: List<Sam2PromptGroup> = if (normTarget == TARGET_CUSTOM) {
            val mapped = customPoints.mapNotNull { pt ->
                val mx = (pt.normX - rStartX) / rSpanX
                val my = (pt.normY - rStartY) / rSpanY
                if (mx in 0.005f..0.995f && my in 0.005f..0.995f) {
                    pt.copy(normX = mx, normY = my)
                } else null
            }
            if (mapped.none { it.isPositive }) return baseDecoded
            buildCustomPromptGroups(mapped, 0.5f, 0.5f)
        } else {
            val subMinX = ((nMinX - rStartX) / rSpanX).coerceIn(0.01f, 0.94f)
            val subMinY = ((nMinY - rStartY) / rSpanY).coerceIn(0.01f, 0.94f)
            val subMaxX = ((nMaxX - rStartX) / rSpanX).coerceIn((subMinX + 0.02f).coerceAtMost(0.98f), 0.99f)
            val subMaxY = ((nMaxY - rStartY) / rSpanY).coerceIn((subMinY + 0.02f).coerceAtMost(0.98f), 0.99f)
            val centerX = if (anchorX in rStartX..(rStartX + rSpanX)) {
                ((anchorX - rStartX) / rSpanX).coerceIn(0.05f, 0.95f)
            } else {
                ((subMinX + subMaxX) * 0.5f).coerceIn(0.05f, 0.95f)
            }
            val centerY = if (anchorY in rStartY..(rStartY + rSpanY)) {
                ((anchorY - rStartY) / rSpanY).coerceIn(0.05f, 0.95f)
            } else {
                ((subMinY + subMaxY) * 0.5f).coerceIn(0.05f, 0.95f)
            }
            listOf(
                Sam2PromptGroup(
                    objectId = baseDecoded[0].objectId,
                    points = listOf(Sam2PromptPoint(baseDecoded[0].objectId, centerX, centerY, isPositive = true)),
                    box = Sam2BoxPrompt(baseDecoded[0].objectId, subMinX, subMinY, subMaxX, subMaxY)
                )
            )
        }

        val roiBmp = runCatching { Bitmap.createBitmap(sourceBitmap, cx, cy, cw, ch) }.getOrNull() ?: return baseDecoded
        val roiDecoded = try {
            val roiVis = tracker.encodeSingleImageFeatures(roiBmp, reuseBuffers = true)
            tracker.decodeSingleImageMasks(roiVis, roiPrompts)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            if (!roiBmp.isRecycled && !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                roiBmp.recycle()
            }
        }
        if (roiDecoded.isEmpty()) return baseDecoded

        val rSide = kotlin.math.sqrt(roiDecoded[0].highResMask512.size.toDouble()).toInt()
        if (rSide < 16) return baseDecoded
        val roiTotal = rSide * rSide
        val roiCombined = FloatArray(roiTotal) { Float.NEGATIVE_INFINITY }
        var roiFg = 0
        for (i in 0 until roiTotal) {
            var bestL = Float.NEGATIVE_INFINITY
            for (d in roiDecoded) {
                val v = d.highResMask512.getOrElse(i) { Float.NEGATIVE_INFINITY }
                if (v > bestL) bestL = v
            }
            roiCombined[i] = bestL
            if ((bestL - adjBias) >= 0f) roiFg++
        }
        val roiCov = roiFg.toFloat() / roiTotal.toFloat()
        if (roiCov !in 0.03f..0.97f) return baseDecoded

        // Merge global + zoomed ROI logits into a dense high-res square logit grid (up to 1024x1024)
        val mergedSide = min(1024, max(side * 2, 768))
        val mergedLogits = FloatArray(mergedSide * mergedSide)
        val featherMargin = 0.08f
        val rEndX = rStartX + rSpanX
        val rEndY = rStartY + rSpanY
        for (my in 0 until mergedSide) {
            val ny = (my + 0.5f) / mergedSide.toFloat()
            val dRow = my * mergedSide
            val wy = if (ny <= rStartY || ny >= rEndY) {
                0f
            } else {
                val dEdge = min(ny - rStartY, rEndY - ny) / rSpanY
                (dEdge / featherMargin).coerceIn(0f, 1f)
            }
            val ryF = if (wy > 0f) ((ny - rStartY) / rSpanY * (rSide - 1)).coerceIn(0f, (rSide - 1).toFloat()) else 0f
            val ry0 = ryF.toInt()
            val ry1 = min(rSide - 1, ry0 + 1)
            val rfy = ryF - ry0
            val gyF = (ny * (side - 1)).coerceIn(0f, (side - 1).toFloat())
            val gy0 = gyF.toInt()
            val gy1 = min(side - 1, gy0 + 1)
            val gfy = gyF - gy0

            for (mx in 0 until mergedSide) {
                val nx = (mx + 0.5f) / mergedSide.toFloat()
                val gxF = (nx * (side - 1)).coerceIn(0f, (side - 1).toFloat())
                val gx0 = gxF.toInt()
                val gx1 = min(side - 1, gx0 + 1)
                val gfx = gxF - gx0
                val gBase0 = baseDecoded[0].highResMask512
                val g00 = gBase0[gy0 * side + gx0]
                val g10 = gBase0[gy0 * side + gx1]
                val g01 = gBase0[gy1 * side + gx0]
                val g11 = gBase0[gy1 * side + gx1]
                var gVal = (g00 + (g10 - g00) * gfx) * (1f - gfy) + (g01 + (g11 - g01) * gfx) * gfy
                if (baseDecoded.size > 1) {
                    for (k in 1 until baseDecoded.size) {
                        val mk = baseDecoded[k].highResMask512
                        val kv = (mk[gy0 * side + gx0] + (mk[gy0 * side + gx1] - mk[gy0 * side + gx0]) * gfx) * (1f - gfy) +
                            (mk[gy1 * side + gx0] + (mk[gy1 * side + gx1] - mk[gy1 * side + gx0]) * gfx) * gfy
                        if (kv > gVal) gVal = kv
                    }
                }

                if (wy > 0f && nx > rStartX && nx < rEndX) {
                    val wx = (min(nx - rStartX, rEndX - nx) / rSpanX / featherMargin).coerceIn(0f, 1f)
                    val wBlend = min(wx, wy)
                    val rxF = ((nx - rStartX) / rSpanX * (rSide - 1)).coerceIn(0f, (rSide - 1).toFloat())
                    val rx0 = rxF.toInt()
                    val rx1 = min(rSide - 1, rx0 + 1)
                    val rfx = rxF - rx0
                    val r00 = roiCombined[ry0 * rSide + rx0]
                    val r10 = roiCombined[ry0 * rSide + rx1]
                    val r01 = roiCombined[ry1 * rSide + rx0]
                    val r11 = roiCombined[ry1 * rSide + rx1]
                    val rVal = (r00 + (r10 - r00) * rfx) * (1f - rfy) + (r01 + (r11 - r01) * rfx) * rfy
                    mergedLogits[dRow + mx] = gVal * (1f - wBlend) + rVal * wBlend
                } else {
                    mergedLogits[dRow + mx] = gVal
                }
            }
        }

        val mergedResult = listOf(
            baseDecoded[0].copy(
                highResMask512 = mergedLogits,
                iou = max(baseDecoded[0].iou, roiDecoded[0].iou)
            )
        )
        stableSourceKey?.let {
            stableDecodedCache.put(roiCacheKey, mergedResult)
        }
        return mergedResult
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
                val (groups, centroids) = session.getOrOpenProposalSession().proposeBodyMode(
                    bitmap = bitmap,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    previousPersonCentroids = session.previousPersonCentroids
                )
                session.previousPersonCentroids = centroids
                groups
            }
            else -> session.getOrOpenProposalSession().proposeObjectMode(
                bitmap = bitmap,
                anchorX = anchorX,
                anchorY = anchorY
            )
        }
    }

    private val reusableMaskPixelsThreadLocal = ThreadLocal<IntArray?>()
    private val reusableHighlightPixelsThreadLocal = ThreadLocal<IntArray?>()

    fun clearThreadLocalMaskBuffers() {
        reusableMaskPixelsThreadLocal.remove()
        reusableHighlightPixelsThreadLocal.remove()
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
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val w = sourceBitmap.width
        val h = sourceBitmap.height
        val total = w * h
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val srcPixels = reusableMaskPixelsThreadLocal.get()?.takeIf { it.size >= total }
            ?: IntArray(total).also { reusableMaskPixelsThreadLocal.set(it) }
        val outPixels = reusableHighlightPixelsThreadLocal.get()?.takeIf { it.size >= total }
            ?: IntArray(total).also { reusableHighlightPixelsThreadLocal.set(it) }
        sourceBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)

        val removeObject = normalizeActionMode(actionMode) == ACTION_REMOVE_OBJECT
        val mask = maskResult.alphaMask
        val count = min(total, mask.size)
        val maskW = maskResult.width.coerceAtLeast(1)
        val maskH = maskResult.height.coerceAtLeast(1)
        val sameDims = maskW == w && maskH == h && count >= total

        for (i in 0 until count) {
            val rawM = mask[i].toInt() and 0xFF
            val m = if (removeObject) 255 - rawM else rawM
            when (m) {
                0 -> outPixels[i] = 0
                255 -> outPixels[i] = srcPixels[i]
                else -> {
                    val orig = srcPixels[i]
                    val srcA = orig ushr 24
                    val outA = ((m * srcA) / 255).coerceIn(0, 255)
                    if (outA == 0) {
                        outPixels[i] = 0
                    } else if (!sameDims || w < 6 || h < 6 || outA >= 248) {
                        outPixels[i] = (orig and 0x00FFFFFF) or (outA shl 24)
                    } else {
                        // Fast sparse 5x5 local Edge Color Decontamination (±4px) to strip BG spill halo
                        val x = i % w
                        val y = i / w
                        var fgR = 0f; var fgG = 0f; var fgB = 0f; var wFg = 0f
                        var bgR = 0f; var bgG = 0f; var bgB = 0f; var wBg = 0f
                        for (dy in -4..4 step 2) {
                            val ny = (y + dy).coerceIn(0, h - 1)
                            val nRow = ny * w
                            for (dx in -4..4 step 2) {
                                if (dx == 0 && dy == 0) continue
                                val nx = (x + dx).coerceIn(0, w - 1)
                                val nIdx = nRow + nx
                                val nRawM = mask[nIdx].toInt() and 0xFF
                                val nEff = if (removeObject) 255 - nRawM else nRawM
                                if (nEff >= 205 || nEff <= 50) {
                                    val nc = srcPixels[nIdx]
                                    val nr = ((nc shr 16) and 0xFF).toFloat()
                                    val ng = ((nc shr 8) and 0xFF).toFloat()
                                    val nb = (nc and 0xFF).toFloat()
                                    if (nEff >= 205) {
                                        fgR += nr; fgG += ng; fgB += nb; wFg += 1f
                                    } else {
                                        bgR += nr; bgG += ng; bgB += nb; wBg += 1f
                                    }
                                }
                            }
                        }
                        var outR = (orig shr 16) and 0xFF
                        var outG = (orig shr 8) and 0xFF
                        var outB = orig and 0xFF
                        if (wFg >= 1f && wBg >= 1f) {
                            val mfR = fgR / wFg; val mfG = fgG / wFg; val mfB = fgB / wFg
                            val mbR = bgR / wBg; val mbG = bgG / wBg; val mbB = bgB / wBg
                            val aNorm = (outA / 255f).coerceIn(0.18f, 1f)
                            val unmixR = ((outR - (1f - aNorm) * mbR) / aNorm).coerceIn(0f, 255f)
                            val unmixG = ((outG - (1f - aNorm) * mbG) / aNorm).coerceIn(0f, 255f)
                            val unmixB = ((outB - (1f - aNorm) * mbB) / aNorm).coerceIn(0f, 255f)
                            val mixClean = ((aNorm - 0.15f) / 0.50f).coerceIn(0f, 1f)
                            outR = (mfR * (1f - mixClean) + unmixR * mixClean).roundToInt().coerceIn(0, 255)
                            outG = (mfG * (1f - mixClean) + unmixG * mixClean).roundToInt().coerceIn(0, 255)
                            outB = (mfB * (1f - mixClean) + unmixB * mixClean).roundToInt().coerceIn(0, 255)
                        }
                        outPixels[i] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                }
            }
        }
        output.setPixels(outPixels, 0, w, 0, 0, w, h)
        return output
    }

    /**
     * Builds the canvas yellow full-object highlight overlay bitmap before pressing Cutout.
     */
    fun buildYellowHighlightBitmap(maskResult: SegmentationMaskResult): Bitmap {
        val w = maskResult.width.coerceAtLeast(1)
        val h = maskResult.height.coerceAtLeast(1)
        val total = w * h
        val mask = maskResult.alphaMask
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPixels = reusableHighlightPixelsThreadLocal.get()?.takeIf { it.size >= total }
            ?: IntArray(total).also { reusableHighlightPixelsThreadLocal.set(it) }

        val fillColor = (150 shl 24) or (250 shl 16) or (204 shl 8) or 21     // #96FACC15 translucent golden yellow
        val outlineColor = (245 shl 24) or (254 shl 16) or (240 shl 8) or 138 // #F5FEF08A crisp bright yellow rim
        val rimDist = if (max(w, h) >= 960) 2 else 1

        for (y in 0 until h) {
            val row = y * w
            val yEdge = y < rimDist || y >= h - rimDist
            for (x in 0 until w) {
                val a = mask[row + x].toInt() and 0xFF
                if (a < 64) {
                    outPixels[row + x] = 0
                    continue
                }
                val isBorder = yEdge || x < rimDist || x >= w - rimDist ||
                    (mask[row + x - 1].toInt() and 0xFF) < 64 ||
                    (mask[row + x + 1].toInt() and 0xFF) < 64 ||
                    (mask[row - w + x].toInt() and 0xFF) < 64 ||
                    (mask[row + w + x].toInt() and 0xFF) < 64 ||
                    (rimDist == 2 && (
                        (mask[row + x - 2].toInt() and 0xFF) < 64 ||
                            (mask[row + x + 2].toInt() and 0xFF) < 64 ||
                            (mask[row - 2 * w + x].toInt() and 0xFF) < 64 ||
                            (mask[row + 2 * w + x].toInt() and 0xFF) < 64
                        ))
                outPixels[row + x] = when {
                    isBorder -> outlineColor
                    a >= 190 -> fillColor
                    else -> {
                        val softA = ((a * 150) / 255).coerceIn(48, 150)
                        (softA shl 24) or (250 shl 16) or (204 shl 8) or 21
                    }
                }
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
