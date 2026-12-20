package com.example.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Manages one-time installation, SHA-256 checksum verification, version management,
 * resumable download/retry, and cleanup for Glowmotion's offline SAM 3.1 (EfficientTAM-Ti 512)
 * ONNX models and on-device MediaPipe detectors in app-private storage: `<filesDir>/ai_models/`.
 *
 * Inference MUST NOT start until [areAllModelsVerified] or [areBodyModelsVerified] returns true.
 */
object Sam2ModelManager {

    private const val TAG = "Sam2ModelManager"
    const val MANIFEST_VERSION = "efficienttam_ti_512_fp32_v9"
    private const val BODY_MANIFEST_VERSION = "sam3_detectors_v2"
    private const val AI_MODELS_DIR = "ai_models"
    private const val ASSET_MODELS_DIR = "ai_models"
    private const val VERSION_FILE_NAME = ".manifest_version"
    private const val BODY_VERSION_FILE_NAME = ".body_manifest_version"

    data class ModelArtifactSpec(
        val id: String,
        val relativePath: String,
        val downloadUrl: String,
        val expectedBytes: Long,
        val expectedSha256: String,
        val requiredForVideoTracking: Boolean = true
    )

    sealed class InstallState {
        data object NotChecked : InstallState()
        data object Checking : InstallState()
        data class Extracting(
            val artifactId: String,
            val componentIndex: Int,
            val totalComponents: Int,
            val bytesExtracted: Long,
            val totalBytes: Long,
            val overallPercent: Float
        ) : InstallState()
        data class Downloading(
            val artifactId: String,
            val componentIndex: Int,
            val totalComponents: Int,
            val bytesDownloaded: Long,
            val totalBytes: Long,
            val overallPercent: Float
        ) : InstallState()
        data class Verifying(val artifactId: String) : InstallState()
        data class Ready(val totalBytesOnDisk: Long) : InstallState()
        data class Failed(val message: String, val recoverable: Boolean = true) : InstallState()
    }

    /**
     * Exact verified artifact manifest for Meta EfficientTAM-Ti 512 (5-graph 512x512 FP32 video ONNX,
     * 32x32=1024 tokens, dynamic memory attention, Apache-2.0) plus MediaPipe lightweight proposal detectors.
     */
    val REQUIRED_ARTIFACTS: List<ModelArtifactSpec> = listOf(
        ModelArtifactSpec(
            id = "vision_encoder",
            relativePath = "efficienttam/image_encoder.onnx",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/image_encoder.onnx",
            expectedBytes = 25_099_699L,
            expectedSha256 = "174545be260d1946e1a547216e6cd5174431ae8a6c34c33cb53f84e5902af1f7"
        ),
        ModelArtifactSpec(
            id = "prompt_encoder",
            relativePath = "efficienttam/prompt_encoder.onnx",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/prompt_encoder.onnx",
            expectedBytes = 57_375L,
            expectedSha256 = "6391ae753283ec36c73904dff41eea0c35d57f142dcb73e512a785b8994d6517"
        ),
        ModelArtifactSpec(
            id = "mask_decoder",
            relativePath = "efficienttam/mask_decoder.onnx",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/mask_decoder.onnx",
            expectedBytes = 18_692_770L,
            expectedSha256 = "70fb9990d612161efeacbc6bd834d5ec2cee7a98f4f000dc1a2d4620ac95c1a2"
        ),
        ModelArtifactSpec(
            id = "memory_encoder",
            relativePath = "efficienttam/memory_encoder.onnx",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/memory_encoder.onnx",
            expectedBytes = 5_582_372L,
            expectedSha256 = "7f635bbfffcffbc0862a2fb4ef30edcbd2d717ebf93362388211d6b18c9e8420"
        ),
        ModelArtifactSpec(
            id = "memory_attention",
            relativePath = "efficienttam/memory_attention.onnx",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/memory_attention.onnx",
            expectedBytes = 27_183_097L,
            expectedSha256 = "e94c24ee72ed05ec97bf6c26f250d91f5a56cc49ffd51e5fed5ee4119d242308"
        ),
        ModelArtifactSpec(
            id = "maskmem_tpos_enc",
            relativePath = "efficienttam/maskmem_tpos_enc.npy",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/maskmem_tpos_enc.npy",
            expectedBytes = 1_920L,
            expectedSha256 = "eb408427700661f19dca81119ad71b19d088dacdb27c824cf3a407365579be57"
        ),
        ModelArtifactSpec(
            id = "no_obj_ptr",
            relativePath = "efficienttam/no_obj_ptr.npy",
            downloadUrl = "https://huggingface.co/egordm/efficienttam-ti-512/resolve/main/fp32/no_obj_ptr.npy",
            expectedBytes = 1_152L,
            expectedSha256 = "189c46a46ecd991ab8ee797c05ef019555c23fab2cba40b658222e5ece0ed7b9"
        ),
        ModelArtifactSpec(
            id = "efficientdet_lite0",
            relativePath = "detectors/efficientdet_lite0.tflite",
            downloadUrl = "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/float16/1/efficientdet_lite0.tflite",
            expectedBytes = 7_254_339L,
            expectedSha256 = "4b59100025bea1235a84c1038879a6cccc9f6c49f5e41144e91e74d99e780993",
            requiredForVideoTracking = false
        )
    )

    private val installMutex = Mutex()
    private val _installState = MutableStateFlow<InstallState>(InstallState.NotChecked)
    val installState: StateFlow<InstallState> = _installState.asStateFlow()

    @Volatile
    private var verifiedCacheKey: String? = null

    /** Allows unit tests to supply custom artifact specs or local streams without network I/O. */
    @Volatile
    internal var testArtifactsOverride: List<ModelArtifactSpec>? = null

    interface HttpRangeTransport {
        data class StreamResponse(
            val responseCode: Int,
            val contentLength: Long,
            val inputStream: InputStream,
            val closeAction: () -> Unit
        )
        fun open(url: String, rangeStartBytes: Long): StreamResponse
    }

    @Volatile
    internal var customTransport: HttpRangeTransport? = null

    private val defaultTransport = object : HttpRangeTransport {
        override fun open(url: String, rangeStartBytes: Long): HttpRangeTransport.StreamResponse {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                if (rangeStartBytes > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStartBytes-")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: InputStream.nullInputStream())
            val len = conn.contentLengthLong
            return HttpRangeTransport.StreamResponse(
                responseCode = code,
                contentLength = len,
                inputStream = stream,
                closeAction = { try { conn.disconnect() } catch (_: Throwable) {} }
            )
        }
    }

    fun activeArtifacts(): List<ModelArtifactSpec> = testArtifactsOverride ?: REQUIRED_ARTIFACTS

    fun modelsRootDir(context: Context): File = File(context.filesDir, AI_MODELS_DIR)

    fun artifactFile(context: Context, artifactId: String): File {
        val spec = activeArtifacts().firstOrNull { it.id == artifactId }
            ?: throw IllegalArgumentException("Unknown model artifact id: $artifactId")
        return File(modelsRootDir(context), spec.relativePath)
    }

    private fun sha256MarkerFile(destFile: File): File = File(destFile.parentFile, "${destFile.name}.sha256")

    private fun partialFile(destFile: File): File = File(destFile.parentFile, "${destFile.name}.part")

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Checks whether an artifact already exists on disk with matching byte count and verified SHA-256.
     * Reuses a cached `.sha256` stamp after verifying size so subsequent launches are instant and offline.
     */
    fun isArtifactVerified(context: Context, spec: ModelArtifactSpec, forceRehash: Boolean = false): Boolean {
        val file = File(modelsRootDir(context), spec.relativePath)
        if (!file.exists() || !file.isFile) return false
        if (spec.expectedBytes > 0L && file.length() != spec.expectedBytes) return false
        val marker = sha256MarkerFile(file)
        if (!forceRehash && marker.exists()) {
            val stamped = runCatching { marker.readText().trim() }.getOrNull()
            if (stamped.equals(spec.expectedSha256, ignoreCase = true)) {
                return true
            }
        }
        val actual = runCatching { computeSha256(file) }.getOrNull() ?: return false
        val ok = actual.equals(spec.expectedSha256, ignoreCase = true)
        if (ok) {
            runCatching { marker.writeText(actual) }
        } else {
            runCatching { marker.delete() }
        }
        return ok
    }

    /**
     * Fast readiness gate checked before any SAM 3.1 inference or video tracking starts.
     */
    fun areAllModelsVerified(context: Context): Boolean {
        val root = modelsRootDir(context)
        val specs = activeArtifacts()
        val versionFile = File(root, VERSION_FILE_NAME)
        val cacheKey = "${root.absolutePath}|$MANIFEST_VERSION|${specs.joinToString(",") { "${it.id}:${it.expectedSha256}" }}"
        if (verifiedCacheKey == cacheKey && versionFile.exists()) {
            return true
        }
        if (!versionFile.exists()) {
            verifiedCacheKey = null
            return false
        }
        val installedVer = runCatching { versionFile.readText().trim() }.getOrNull()
        if (installedVer != MANIFEST_VERSION) {
            verifiedCacheKey = null
            return false
        }
        val allOk = specs.all { isArtifactVerified(context, it, forceRehash = false) }
        verifiedCacheKey = if (allOk) cacheKey else null
        return allOk
    }

    fun areBodyModelsVerified(context: Context): Boolean = areAllModelsVerified(context)

    fun invalidateVerifiedCache() {
        verifiedCacheKey = null
    }

    fun getInstalledStatusSummary(context: Context): String {
        val specs = activeArtifacts()
        val verifiedCount = specs.count { isArtifactVerified(context, it, forceRehash = false) }
        return if (verifiedCount == specs.size && areAllModelsVerified(context)) {
            val mb = specs.sumOf { File(modelsRootDir(context), it.relativePath).length() } / (1024f * 1024f)
            "EfficientTAM-Ti 512 ready (${"%.1f".format(mb)} MB offline)"
        } else {
            "EfficientTAM-Ti models installed: $verifiedCount/${specs.size}"
        }
    }

    /**
     * Cleans outdated model versions or stale temporary partial files in `filesDir/ai_models/`.
     */
    fun cleanupOutdatedOrCorruptFiles(context: Context) {
        verifiedCacheKey = null
        val root = modelsRootDir(context)
        if (!root.exists()) return
        val versionFile = File(root, VERSION_FILE_NAME)
        val currentVer = if (versionFile.exists()) runCatching { versionFile.readText().trim() }.getOrNull() else null
        if (currentVer != null && currentVer != MANIFEST_VERSION) {
            Log.i(TAG, "Removing outdated AI model manifest version $currentVer (expected $MANIFEST_VERSION)")
            root.deleteRecursively()
            return
        }
        val validRelPaths = activeArtifacts().flatMap { spec ->
            listOf(spec.relativePath, "${spec.relativePath}.sha256", "${spec.relativePath}.part")
        }.toSet()
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(root).path.replace(File.separatorChar, '/')
            if (rel != VERSION_FILE_NAME && rel != BODY_VERSION_FILE_NAME && rel !in validRelPaths) {
                runCatching { f.delete() }
            }
        }
        root.walkBottomUp().filter { it.isDirectory && it != root }.forEach { dir ->
            if (dir.listFiles()?.isEmpty() == true) {
                runCatching { dir.delete() }
            }
        }
    }

    private fun hasNetworkConnectivity(context: Context): Boolean {
        if (customTransport != null) return true
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return false
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
    }

    private fun openBundledAssetStream(context: Context, spec: ModelArtifactSpec): InputStream? {
        if (testArtifactsOverride != null || customTransport != null) return null
        val assets = context.assets ?: return null
        val gzPath = "$ASSET_MODELS_DIR/${spec.relativePath}.gz"
        val gzStream = runCatching {
            GZIPInputStream(BufferedInputStream(assets.open(gzPath), 256 * 1024), 256 * 1024)
        }.getOrNull()
        if (gzStream != null) return gzStream
        val rawPath = "$ASSET_MODELS_DIR/${spec.relativePath}"
        return runCatching {
            BufferedInputStream(assets.open(rawPath), 256 * 1024)
        }.getOrNull()
    }

    private suspend fun tryInstallFromBundledAsset(
        context: Context,
        root: File,
        spec: ModelArtifactSpec,
        componentIndex: Int,
        totalComponents: Int,
        completedBaselineBytes: Long,
        totalManifestBytes: Long,
        emit: (InstallState) -> Unit
    ): Boolean {
        val input = openBundledAssetStream(context, spec) ?: return false
        val dest = File(root, spec.relativePath)
        dest.parentFile?.mkdirs()
        val part = partialFile(dest)
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(256 * 1024)
            var bytesWritten = 0L
            val expectedTotal = spec.expectedBytes.coerceAtLeast(1L)
            var lastReportMs = 0L

            input.use { src ->
                FileOutputStream(part, false).use { fos ->
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val read = src.read(buf)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        bytesWritten += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 80L || bytesWritten >= expectedTotal) {
                            lastReportMs = now
                            val overall = (((completedBaselineBytes + bytesWritten).toFloat() / totalManifestBytes.toFloat()) * 100f)
                                .coerceIn(0f, 99.5f)
                            emit(
                                InstallState.Extracting(
                                    artifactId = spec.id,
                                    componentIndex = componentIndex,
                                    totalComponents = totalComponents,
                                    bytesExtracted = bytesWritten,
                                    totalBytes = expectedTotal,
                                    overallPercent = overall
                                )
                            )
                        }
                    }
                    fos.flush()
                }
            }

            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            val sizeOk = spec.expectedBytes <= 0L || part.length() == spec.expectedBytes
            val hashOk = actualHash.equals(spec.expectedSha256, ignoreCase = true)
            if (sizeOk && hashOk) {
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                sha256MarkerFile(dest).writeText(actualHash)
                true
            } else {
                Log.w(TAG, "Bundled asset checksum/size mismatch for ${spec.id}: size=${part.length()} sha=${actualHash.take(12)}")
                part.delete()
                false
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            runCatching { part.delete() }
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Bundled asset extraction failed for ${spec.id}: ${t.message}")
            runCatching { part.delete() }
            false
        }
    }

    /**
     * Silently extracts bundled offline AI models in background before the user taps Cutout,
     * so opening Cutout is instant on first launch. Safe no-op under Robolectric or if already verified.
     */
    suspend fun prewarmBundledModelsInBackground(context: Context) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        if (testArtifactsOverride != null || customTransport != null) return
        val appCtx = context.applicationContext ?: context
        if (areAllModelsVerified(appCtx)) return
        runCatching { ensureModelsInstalled(appCtx) }
    }

    /**
     * Installs all SAM 3.1 ONNX & object proposal models so every cutout mode runs on SAM 3.1.
     */
    suspend fun ensureBodyModelsInstalled(
        context: Context,
        onStatusUpdate: ((InstallState) -> Unit)? = null
    ): InstallState = ensureModelsInstalled(context, onStatusUpdate)

    suspend fun ensureModelsInstalledForEngine(
        context: Context,
        targetMode: String,
        engine: String? = null,
        onStatusUpdate: ((InstallState) -> Unit)? = null
    ): InstallState = ensureModelsInstalled(context, onStatusUpdate)

    /**
     * Ensures all SAM 3.1 ONNX & detector components exist in `filesDir/ai_models/`.
     * Prefers bundled offline APK assets (`assets/ai_models/`) with zero network access,
     * falling back to resumable HTTP Range download only when an asset is not bundled.
     */
    suspend fun ensureModelsInstalled(
        context: Context,
        onStatusUpdate: ((InstallState) -> Unit)? = null
    ): InstallState = installMutex.withLock {
        installSpecsLocked(
            context = context,
            specs = activeArtifacts(),
            alreadyVerifiedCheck = { areAllModelsVerified(context) },
            writeFullManifest = true,
            writeBodyManifest = true,
            onStatusUpdate = onStatusUpdate
        )
    }

    private suspend fun installSpecsLocked(
        context: Context,
        specs: List<ModelArtifactSpec>,
        alreadyVerifiedCheck: () -> Boolean,
        writeFullManifest: Boolean,
        writeBodyManifest: Boolean,
        onStatusUpdate: ((InstallState) -> Unit)? = null
    ): InstallState = withContext(Dispatchers.IO) {
            fun emit(s: InstallState) {
                _installState.value = s
                onStatusUpdate?.invoke(s)
            }

            emit(InstallState.Checking)
            cleanupOutdatedOrCorruptFiles(context)

            val root = modelsRootDir(context)
            if (!root.exists()) root.mkdirs()

            if (alreadyVerifiedCheck()) {
                val totalDisk = specs.sumOf { File(root, it.relativePath).length() }
                val ready = InstallState.Ready(totalDisk)
                emit(ready)
                return@withContext ready
            }

            val totalManifestBytes = specs.sumOf { it.expectedBytes.coerceAtLeast(1L) }.coerceAtLeast(1L)
            var completedBaselineBytes = 0L

            // Check existing verified files first so we never re-extract or re-download valid local artifacts
            val missing = mutableListOf<ModelArtifactSpec>()
            for (spec in specs) {
                if (isArtifactVerified(context, spec, forceRehash = true)) {
                    completedBaselineBytes += File(root, spec.relativePath).length()
                } else {
                    missing.add(spec)
                }
            }

            // 1) Install bundled offline assets first (no internet needed)
            val remainingAfterAssets = mutableListOf<ModelArtifactSpec>()
            for ((idx, spec) in missing.withIndex()) {
                val installedFromAsset = tryInstallFromBundledAsset(
                    context = context,
                    root = root,
                    spec = spec,
                    componentIndex = idx + 1,
                    totalComponents = missing.size,
                    completedBaselineBytes = completedBaselineBytes,
                    totalManifestBytes = totalManifestBytes,
                    emit = ::emit
                )
                if (installedFromAsset) {
                    completedBaselineBytes += File(root, spec.relativePath).length()
                } else {
                    remainingAfterAssets.add(spec)
                }
            }

            if (remainingAfterAssets.isNotEmpty() && !hasNetworkConnectivity(context)) {
                val fail = InstallState.Failed(
                    message = "Offline: ${remainingAfterAssets.size} EfficientTAM model file(s) missing (${remainingAfterAssets.first().id}).",
                    recoverable = true
                )
                emit(fail)
                return@withContext fail
            }

            val transport = customTransport ?: defaultTransport
            for ((idx, spec) in remainingAfterAssets.withIndex()) {
                val dest = File(root, spec.relativePath)
                dest.parentFile?.mkdirs()
                val part = partialFile(dest)

                var downloadedOk = false
                var lastErr: String? = null
                for (attempt in 1..3) {
                    var resp: HttpRangeTransport.StreamResponse? = null
                    try {
                        val existingPartBytes = if (part.exists()) part.length() else 0L
                        val resumeFrom = if (spec.expectedBytes in 1L..existingPartBytes) {
                            part.delete()
                            0L
                        } else {
                            existingPartBytes
                        }
                        resp = transport.open(spec.downloadUrl, resumeFrom)
                        val appendMode = resumeFrom > 0L && resp.responseCode == HttpURLConnection.HTTP_PARTIAL
                        if (resp.responseCode !in listOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                            lastErr = "HTTP ${resp.responseCode} downloading ${spec.id}"
                            resp.closeAction()
                            delay(350L * attempt)
                            continue
                        }
                        if (resumeFrom > 0L && !appendMode) {
                            // Server ignored Range header and returned 200 full body -> start fresh
                            part.delete()
                        }

                        var bytesOnPart = if (appendMode) resumeFrom else 0L
                        val expectedTotal = if (spec.expectedBytes > 0L) spec.expectedBytes else (resp.contentLength + bytesOnPart).coerceAtLeast(1L)
                        val buf = ByteArray(64 * 1024)
                        var lastReportMs = 0L

                        FileOutputStream(part, appendMode).use { fos ->
                            while (true) {
                                val read = resp.inputStream.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                                bytesOnPart += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 80L || bytesOnPart >= expectedTotal) {
                                    lastReportMs = now
                                    val overall = (((completedBaselineBytes + bytesOnPart).toFloat() / totalManifestBytes.toFloat()) * 100f)
                                        .coerceIn(0f, 99.5f)
                                    emit(
                                        InstallState.Downloading(
                                            artifactId = spec.id,
                                            componentIndex = idx + 1,
                                            totalComponents = remainingAfterAssets.size,
                                            bytesDownloaded = bytesOnPart,
                                            totalBytes = expectedTotal,
                                            overallPercent = overall
                                        )
                                    )
                                }
                            }
                            fos.flush()
                        }

                        emit(InstallState.Verifying(spec.id))
                        val sizeOk = spec.expectedBytes <= 0L || part.length() == spec.expectedBytes
                        val actualHash = computeSha256(part)
                        val hashOk = actualHash.equals(spec.expectedSha256, ignoreCase = true)
                        if (sizeOk && hashOk) {
                            if (dest.exists()) dest.delete()
                            if (!part.renameTo(dest)) {
                                part.copyTo(dest, overwrite = true)
                                part.delete()
                            }
                            sha256MarkerFile(dest).writeText(actualHash)
                            completedBaselineBytes += dest.length()
                            downloadedOk = true
                            break
                        } else {
                            lastErr = "Checksum/size mismatch for ${spec.id} (got ${part.length()} bytes, sha=${actualHash.take(12)})"
                            part.delete()
                        }
                    } catch (t: Throwable) {
                        lastErr = "${spec.id} download error: ${t.message}"
                    } finally {
                        resp?.closeAction?.invoke()
                    }
                    delay(400L * attempt)
                }

                if (!downloadedOk) {
                    val fail = InstallState.Failed(
                        message = lastErr ?: "Failed to install ${spec.id}",
                        recoverable = true
                    )
                    emit(fail)
                    return@withContext fail
                }
            }

            // Required components verified; write stamp(s)
            if (writeFullManifest) {
                File(root, VERSION_FILE_NAME).writeText(MANIFEST_VERSION)
            }
            if (writeBodyManifest) {
                File(root, BODY_VERSION_FILE_NAME).writeText(BODY_MANIFEST_VERSION)
            }
            val totalDisk = specs.sumOf { File(root, it.relativePath).length() }
            val ready = InstallState.Ready(totalDisk)
            emit(ready)
            return@withContext ready
        }
}
