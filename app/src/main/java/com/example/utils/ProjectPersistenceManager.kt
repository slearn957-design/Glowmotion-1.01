package com.example.utils

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.example.ui.screens.CustomKeyframe
import com.example.ui.screens.CutoutPromptPoint
import com.example.ui.screens.TimelineClip
import com.example.ui.screens.VideoEditorState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

data class SavedProjectSummary(
    val id: String,
    val name: String,
    val ratio: String,
    val updatedAtMs: Long,
    val durationSecs: Float,
    val layerCount: Int,
    val mainMediaType: String,
    val mainMediaUriString: String?
)

data class SavedEffectPreset(
    val id: String,
    val name: String,
    val source: String,
    val params: Map<String, String>,
    val createdAtMs: Long
)

data class AudioValidationResult(
    val isValid: Boolean,
    val durationSecs: Float = 0f,
    val errorMessage: String? = null
)

data class VisualMediaValidationResult(
    val isValid: Boolean,
    val mediaType: String = "Video",
    val durationSecs: Float = 10f,
    val errorMessage: String? = null
)

data class SrtCueEntry(
    val startSecs: Float,
    val endSecs: Float,
    val text: String
)

data class LoadProjectResult(
    val loaded: Boolean,
    val missingMediaNames: List<String> = emptyList()
)

object ProjectPersistenceManager {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    private val videoExtensions = setOf("mp4", "mov", "mkv", "webm", "m4v", "3gp", "avi")
    private val audioExtensions = setOf("mp3", "wav", "aac", "m4a", "ogg", "flac", "opus", "amr")
    private val nonVisualDocExtensions = setOf("pdf", "txt", "srt", "xml", "json", "zip", "apk", "doc", "docx", "csv")

    private fun projectsRootDir(context: Context): File =
        File(context.filesDir, "glowmation_projects").apply { mkdirs() }

    private fun projectDir(context: Context, projectId: String): File =
        File(projectsRootDir(context), projectId).apply { mkdirs() }

    private fun projectJsonFile(context: Context, projectId: String): File =
        File(projectDir(context, projectId), "project.json")

    private fun presetsFile(context: Context): File =
        File(context.filesDir, "glowmation_presets.json")

    fun getDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx != -1) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            } catch (_: Exception) { }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun resolveVisualMediaType(context: Context, uri: Uri, displayName: String? = null): String {
        val mime = try {
            context.contentResolver.getType(uri)?.lowercase()
        } catch (_: Exception) {
            null
        }
        if (mime != null) {
            if (mime.startsWith("image/")) return "Photo"
            if (mime.startsWith("video/")) return "Video"
        }
        val nameLower = (displayName ?: uri.lastPathSegment ?: uri.toString()).lowercase()
        val ext = nameLower.substringAfterLast('.', "")
        if (ext in imageExtensions) return "Photo"
        if (ext in videoExtensions) return "Video"

        val retriever = MediaMetadataRetriever()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                retriever.setDataSource(pfd.fileDescriptor)
            } ?: retriever.setDataSource(context, uri)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            if (hasVideo == "yes") return "Video"
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, opts)
            }
            if (opts.outWidth > 0 && opts.outHeight > 0) return "Photo"
        } catch (_: Exception) {}

        return "Video"
    }

    fun validateVisualMediaUri(
        context: Context,
        uri: Uri,
        displayName: String? = null
    ): VisualMediaValidationResult {
        val mime = try {
            context.contentResolver.getType(uri)?.lowercase()
        } catch (_: Exception) {
            null
        }
        val nameLower = (displayName ?: getDisplayName(context, uri) ?: uri.lastPathSegment ?: uri.toString()).lowercase()
        val ext = nameLower.substringAfterLast('.', "")

        if (mime != null && mime.startsWith("audio/")) {
            return VisualMediaValidationResult(false, errorMessage = "Audio files cannot be added as video or photo layers")
        }
        if (ext in audioExtensions) {
            return VisualMediaValidationResult(false, errorMessage = "Audio files belong on the Audio track")
        }
        if (ext in nonVisualDocExtensions && mime?.startsWith("image/") != true && mime?.startsWith("video/") != true) {
            return VisualMediaValidationResult(false, errorMessage = "Unsupported file type (.$ext). Select a video or image.")
        }

        // Probe video stream via MediaMetadataRetriever
        val retriever = MediaMetadataRetriever()
        var videoProbable = false
        var probedDuration = 10.0f
        try {
            var opened = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                if (!f.exists() || f.length() == 0L) {
                    return VisualMediaValidationResult(false, errorMessage = "Selected file is missing or empty")
                }
                retriever.setDataSource(f.absolutePath)
                opened = true
            }
            if (!opened) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        retriever.setDataSource(pfd.fileDescriptor)
                        opened = true
                    }
                } catch (_: Exception) { }
            }
            if (!opened) {
                retriever.setDataSource(context, uri)
            }
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (hasVideo == "yes" || width > 0) {
                videoProbable = true
                if (durMs > 100L) {
                    probedDuration = (durMs / 1000f).coerceAtLeast(0.5f)
                }
            }
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        if (videoProbable) {
            return VisualMediaValidationResult(isValid = true, mediaType = "Video", durationSecs = probedDuration)
        }

        // Probe image bounds via BitmapFactory
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                BitmapFactory.decodeFile(uri.path!!, opts)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (opts.outWidth <= 0) {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream()?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
            }
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                return VisualMediaValidationResult(isValid = true, mediaType = "Photo", durationSecs = 10.0f)
            }
        } catch (_: Exception) {}

        if (mime?.startsWith("image/") == true || ext in imageExtensions) {
            return VisualMediaValidationResult(isValid = true, mediaType = "Photo", durationSecs = 10.0f)
        }
        if (mime?.startsWith("video/") == true || ext in videoExtensions) {
            return VisualMediaValidationResult(isValid = true, mediaType = "Video", durationSecs = 10.0f)
        }
        return VisualMediaValidationResult(false, errorMessage = "Selected file is not a readable video or image")
    }

    fun validateAudioUri(context: Context, uri: Uri, displayName: String? = null): AudioValidationResult {
        val mime = try {
            context.contentResolver.getType(uri)?.lowercase()
        } catch (_: Exception) {
            null
        }
        val nameLower = (displayName ?: getDisplayName(context, uri) ?: uri.toString()).lowercase()
        val ext = nameLower.substringAfterLast('.', "")

        if (mime != null && mime.startsWith("image/")) {
            return AudioValidationResult(false, errorMessage = "Images cannot be added as audio layers")
        }
        if (ext in imageExtensions) {
            return AudioValidationResult(false, errorMessage = "Images cannot be added as audio layers")
        }
        if (mime != null && mime.startsWith("video/") && ext !in audioExtensions) {
            return AudioValidationResult(false, errorMessage = "Select an audio file (MP3, WAV, AAC, M4A) for audio track")
        }

        // Verify file actually contains a decodable audio stream (ignoring embedded cover-art tracks like video/mjpeg)
        val extractor = MediaExtractor()
        try {
            var setOk = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                if (!f.exists() || f.length() == 0L) {
                    return AudioValidationResult(false, errorMessage = "Audio file is missing or empty")
                }
                extractor.setDataSource(f.absolutePath)
                setOk = true
            }
            if (!setOk) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        extractor.setDataSource(pfd.fileDescriptor)
                        setOk = true
                    }
                } catch (_: Exception) { }
            }
            if (!setOk) {
                try {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.declaredLength > 0) {
                            extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.declaredLength)
                        } else {
                            extractor.setDataSource(afd.fileDescriptor)
                        }
                        setOk = true
                    }
                } catch (_: Exception) { }
            }
            if (!setOk) {
                extractor.setDataSource(context, uri, null)
            }

            var hasAudio = false
            var hasMotionVideo = false
            var audioDurationUs = 0L
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val trackMime = (fmt.getString(MediaFormat.KEY_MIME) ?: "").lowercase()
                if (trackMime.startsWith("audio/")) {
                    hasAudio = true
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        audioDurationUs = maxOf(audioDurationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                    }
                } else if (trackMime.startsWith("video/") && trackMime != "video/mjpeg") {
                    hasMotionVideo = true
                }
            }

            if (hasMotionVideo && mime?.startsWith("audio/") != true && ext !in audioExtensions) {
                return AudioValidationResult(false, errorMessage = "Only audio files are allowed on the audio track")
            }
            if (!hasAudio) {
                return AudioValidationResult(false, errorMessage = "No valid audio stream found in selected file")
            }

            var durationSecs = if (audioDurationUs > 0L) audioDurationUs / 1_000_000f else 0f
            if (durationSecs <= 0.05f) {
                val retriever = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        retriever.setDataSource(uri.path!!)
                    } else {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            retriever.setDataSource(pfd.fileDescriptor)
                        } ?: retriever.setDataSource(context, uri)
                    }
                    val metaDur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    if (metaDur != null && metaDur > 50L) {
                        durationSecs = metaDur / 1000f
                    }
                } catch (_: Exception) {
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            }

            if (durationSecs <= 0.05f) {
                return AudioValidationResult(false, errorMessage = "Audio file duration could not be read or file is empty")
            }

            return AudioValidationResult(true, durationSecs = durationSecs.coerceAtLeast(0.5f))
        } catch (_: Exception) {
            return AudioValidationResult(false, errorMessage = "Unsupported or corrupted audio file")
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    suspend fun importMediaToProjectStorage(
        context: Context,
        projectId: String,
        sourceUri: Uri,
        displayName: String? = null
    ): Uri = withContext(Dispatchers.IO) {
        try {
            if (sourceUri.scheme == "content") {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        sourceUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) { }
            }
            if (sourceUri.scheme == "file") {
                val existingPath = sourceUri.path
                if (existingPath != null && existingPath.startsWith(projectsRootDir(context).absolutePath)) {
                    val f = File(existingPath)
                    if (f.exists() && f.length() > 0L) return@withContext sourceUri
                }
            }

            val mediaDir = File(projectDir(context, projectId), "media").apply { mkdirs() }
            var rawName = (displayName ?: getDisplayName(context, sourceUri) ?: "media_${System.currentTimeMillis()}")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            if (!rawName.contains('.')) {
                val mime = try { context.contentResolver.getType(sourceUri)?.lowercase() } catch (_: Exception) { null }
                val inferredExt = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                    ?.takeIf { it.isNotBlank() }
                if (inferredExt != null) {
                    rawName = "$rawName.$inferredExt"
                }
            }
            val destFile = File(mediaDir, "${UUID.randomUUID().toString().take(8)}_$rawName")

            var copied = false
            if (sourceUri.scheme == "file" && !sourceUri.path.isNullOrBlank()) {
                val srcFile = File(sourceUri.path!!)
                if (srcFile.exists() && srcFile.length() > 0L) {
                    FileInputStream(srcFile).use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                            output.flush()
                        }
                    }
                    copied = destFile.exists() && destFile.length() > 0L
                }
            }
            if (!copied) {
                val inputStream = try {
                    context.contentResolver.openInputStream(sourceUri)
                } catch (_: Exception) {
                    null
                } ?: try {
                    context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.createInputStream()
                } catch (_: Exception) {
                    null
                } ?: try {
                    context.contentResolver.openFileDescriptor(sourceUri, "r")?.let { pfd ->
                        FileInputStream(pfd.fileDescriptor)
                    }
                } catch (_: Exception) {
                    null
                }
                inputStream?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                        }
                        output.flush()
                    }
                } ?: return@withContext sourceUri
            }

            if (destFile.exists() && destFile.length() > 0L) {
                Uri.fromFile(destFile)
            } else {
                sourceUri
            }
        } catch (_: Exception) {
            sourceUri
        }
    }

    fun isUriAccessible(context: Context, uri: Uri?): Boolean {
        if (uri == null) return false
        return try {
            if (uri.scheme == "file") {
                val path = uri.path ?: return false
                val f = File(path)
                f.exists() && f.length() > 0L
            } else {
                val afdOk = try {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                } catch (_: Exception) {
                    false
                }
                if (afdOk) true else {
                    context.contentResolver.openInputStream(uri)?.use { true } ?: false
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun parseSrtTextToCues(rawText: String): List<SrtCueEntry> {
        val cleaned = rawText.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return emptyList()
        val blocks = cleaned.split(Regex("""\r?\n\r?\n+"""))
        val cues = mutableListOf<SrtCueEntry>()
        val timeRegex = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""")

        fun toSecs(h: String, m: String, s: String, ms: String): Float {
            val msVal = ms.padEnd(3, '0').take(3).toFloatOrNull() ?: 0f
            return (h.toFloatOrNull() ?: 0f) * 3600f +
                (m.toFloatOrNull() ?: 0f) * 60f +
                (s.toFloatOrNull() ?: 0f) +
                (msVal / 1000f)
        }

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIdx >= 0) {
                val match = timeRegex.find(lines[timeIdx]) ?: continue
                val start = toSecs(match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4])
                val end = toSecs(match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8])
                val textLines = lines.drop(timeIdx + 1).joinToString("\n").trim()
                if (textLines.isNotEmpty()) {
                    cues.add(SrtCueEntry(startSecs = start.coerceAtLeast(0f), endSecs = end.coerceAtLeast(start + 0.6f), text = textLines))
                }
            }
        }
        if (cues.isEmpty()) {
            var cursor = 0f
            cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                cues.add(SrtCueEntry(cursor, cursor + 2.5f, line))
                cursor += 2.5f
            }
        }
        return cues
    }

    suspend fun createProjectFromAsset(
        context: Context,
        projectName: String,
        ratio: String = "9:16",
        mainUri: Uri? = null,
        mainType: String = "Photo",
        mainName: String? = null,
        mainDurationSecs: Float = 5.0f,
        audioUri: Uri? = null,
        audioName: String? = null,
        audioDurationSecs: Float = 5.0f,
        cues: List<SrtCueEntry> = emptyList(),
        keyframes: List<CustomKeyframe> = emptyList()
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val newId = UUID.randomUUID().toString()
        val state = VideoEditorState().apply {
            this.projectId = newId
            this.projectName = projectName
            this.currentRatio = ratio
        }

        if (mainUri != null) {
            val storedUri = importMediaToProjectStorage(context, newId, mainUri, mainName)
            val clipId = UUID.randomUUID().toString()
            val resolvedType = if (mainType.equals("Photo", true) || mainType.equals("Video", true)) {
                mainType
            } else {
                resolveVisualMediaType(context, storedUri, mainName)
            }
            val safeDur = mainDurationSecs.coerceAtLeast(1.0f)
            state.mainMediaUri = storedUri
            state.mainMediaType = resolvedType
            state.mainMediaName = mainName ?: "Studio Asset"
            state.mainClips = listOf(
                TimelineClip(
                    id = clipId,
                    trackType = "main",
                    name = mainName ?: "Studio Asset",
                    uri = storedUri,
                    mediaType = resolvedType,
                    startSecs = 0f,
                    durationSecs = safeDur,
                    originalDurationSecs = if (resolvedType == "Photo") 0f else safeDur
                )
            )
            state.selectedTrackType = "main"
            state.selectedClipId = clipId
            if (keyframes.isNotEmpty()) {
                state.customKeyframesList = keyframes.map { it.copy(clipId = clipId) }
            }
        }

        if (audioUri != null) {
            val storedAudio = importMediaToProjectStorage(context, newId, audioUri, audioName)
            val clipId = UUID.randomUUID().toString()
            val dur = audioDurationSecs.coerceIn(0.5f, 3600f)
            state.audioClips = listOf(
                TimelineClip(
                    id = clipId,
                    trackType = "audio",
                    name = audioName ?: "Audio.wav",
                    uri = storedAudio,
                    mediaType = "Audio",
                    startSecs = 0f,
                    durationSecs = dur,
                    originalDurationSecs = dur
                )
            )
            if (state.mainClips.isEmpty()) {
                state.selectedTrackType = "audio"
                state.selectedClipId = clipId
            }
        }

        if (cues.isNotEmpty()) {
            val textClips = cues.mapIndexed { idx, cue ->
                TimelineClip(
                    id = UUID.randomUUID().toString(),
                    trackType = "text",
                    laneIndex = 0,
                    name = "Caption ${idx + 1}",
                    startSecs = cue.startSecs,
                    durationSecs = (cue.endSecs - cue.startSecs).coerceAtLeast(0.6f),
                    textContent = cue.text
                )
            }
            state.textClips = textClips
            state.hasTextLayer = true
            state.textLayerContent = cues.first().text
            if (state.mainClips.isEmpty() && state.audioClips.isEmpty()) {
                state.selectedTrackType = "text"
                state.selectedClipId = textClips.first().id
            }
        }

        saveProject(context, state)
        Pair(newId, ratio)
    }

    private val projectSaveLock = Any()

    fun buildProjectJsonString(state: VideoEditorState): String? {
        return try {
            val trackOrderSnapshot = state.trackOrder.toList()
            val layerOrderSnapshot = state.layerOrder.toList()
            val hasCustomPerLayerOrderSnapshot = state.hasCustomPerLayerOrder
            val lockedTracksSnapshot = state.lockedTracks.toList()
            val hiddenTracksSnapshot = state.hiddenTracks.toList()
            val checkpointsSnapshot = state.checkpoints.toList()
            val mainClipsSnapshot = state.mainClips.toList()
            val overlayClipsSnapshot = state.overlayClips.toList()
            val audioClipsSnapshot = state.audioClips.toList()
            val textClipsSnapshot = state.textClips.toList()
            val effectClipsSnapshot = state.effectClips.toList()
            val adjustmentClipsSnapshot = state.adjustmentClips.toList()
            val globalColorAdjustSnapshot = state.globalColorAdjust
            val keyframesSnapshot = state.customKeyframesList.toList()

            val root = JSONObject().apply {
                put("id", state.projectId)
                put("name", state.projectName)
                put("ratio", state.currentRatio)
                put("updatedAtMs", System.currentTimeMillis())
                put("totalDuration", state.totalProjectDuration)
                put("selectedFps", state.selectedFps)
                put("selectedResolution", state.selectedResolution)
                put("mainMediaName", state.mainMediaName ?: JSONObject.NULL)
                put("mainMediaUri", state.mainMediaUri?.toString() ?: JSONObject.NULL)
                put("mainMediaType", state.mainMediaType)
                put("overlayMediaName", state.overlayMediaName ?: JSONObject.NULL)
                put("overlayMediaUri", state.overlayMediaUri?.toString() ?: JSONObject.NULL)
                put("overlayMediaType", state.overlayMediaType)
                put("hasTextLayer", state.hasTextLayer)
                put("textLayerContent", state.textLayerContent)
                put("hasNullLayer", state.hasNullLayer)
                put("trackOrder", JSONArray(trackOrderSnapshot))
                put("layerOrder", JSONArray(layerOrderSnapshot))
                put("hasCustomPerLayerOrder", hasCustomPerLayerOrderSnapshot)
                put("lockedTracks", JSONArray(lockedTracksSnapshot))
                put("hiddenTracks", JSONArray(hiddenTracksSnapshot))
                put("checkpoints", JSONArray(checkpointsSnapshot))
                put("masterVolume", state.masterVolume.toDouble())
                put("isMasterMuted", state.isMasterMuted)
                put("mainTrackVolume", state.mainTrackVolume.toDouble())
                put("audioTrackVolume", state.audioTrackVolume.toDouble())
                put("overlayTrackVolume", state.overlayTrackVolume.toDouble())
                put("audioDuckingEnabled", state.audioDuckingEnabled)
                put("noiseReductionEnabled", state.noiseReductionEnabled)
                put("selectedFilterName", state.selectedFilterName)
                put("filterIntensity", state.filterIntensity.toDouble())
                put("selectedEffectName", state.selectedEffectName)
                put("effectIntensity", state.effectIntensity.toDouble())
                put("colorBrightnessValue", state.colorBrightnessValue.toDouble())
                put("colorContrastValue", state.colorContrastValue.toDouble())
                put("colorSaturationValue", state.colorSaturationValue.toDouble())
                put("imageSharpnessValue", state.imageSharpnessValue.toDouble())
                put("speedMultiplier", state.speedMultiplier.toDouble())
                put("isShakeEffectEnabled", state.isShakeEffectEnabled)
                put("shakeIntensity", state.shakeIntensity.toDouble())
                put("shakeSpeed", state.shakeSpeed.toDouble())
                put("shakeType", state.shakeType)
                put("blurEffectAmount", state.blurEffectAmount.toDouble())
                put("motionBlurEnabled", state.motionBlurEnabled)
                put("motionBlurAmount", state.motionBlurAmount.toDouble())
                put("motionBlurAngle", state.motionBlurAngle.toDouble())
                put("motionBlurMultiplier", state.motionBlurMultiplier.toDouble())
                put("motionBlurSamples", state.motionBlurSamples)
                put("positionX", state.positionX.toDouble())
                put("positionY", state.positionY.toDouble())
                put("mainMediaScale", state.mainMediaScale.toDouble())
                put("positionZRotation", state.positionZRotation.toDouble())
                put("mainMediaOpacity", state.mainMediaOpacity.toDouble())
                put("isMainFlippedH", state.isMainFlippedH)
                put("isMainFlippedV", state.isMainFlippedV)
                put("overlayPositionX", state.overlayPositionX.toDouble())
                put("overlayPositionY", state.overlayPositionY.toDouble())
                put("overlayScale", state.overlayScale.toDouble())
                put("overlayRotation", state.overlayRotation.toDouble())
                put("overlayOpacity", state.overlayOpacity.toDouble())
                put("isOverlayFlippedH", state.isOverlayFlippedH)
                put("isOverlayFlippedV", state.isOverlayFlippedV)
                put("overlayBlendMode", state.overlayBlendMode)
                put("cropLeft", state.cropLeft.toDouble())
                put("cropTop", state.cropTop.toDouble())
                put("cropRight", state.cropRight.toDouble())
                put("cropBottom", state.cropBottom.toDouble())
                put("isCircleCrop", state.isCircleCrop)
                put("circleCenterX", state.circleCenterX.toDouble())
                put("circleCenterY", state.circleCenterY.toDouble())
                put("circleSizePct", state.circleSizePct.toDouble())
                put("overlayCropLeft", state.overlayCropLeft.toDouble())
                put("overlayCropTop", state.overlayCropTop.toDouble())
                put("overlayCropRight", state.overlayCropRight.toDouble())
                put("overlayCropBottom", state.overlayCropBottom.toDouble())
                put("isOverlayCircleCrop", state.isOverlayCircleCrop)
                put("overlayCircleCenterX", state.overlayCircleCenterX.toDouble())
                put("overlayCircleCenterY", state.overlayCircleCenterY.toDouble())
                put("overlayCircleSizePct", state.overlayCircleSizePct.toDouble())
                put("maskShape", state.maskShape)
                put("maskSize", state.maskSize.toDouble())
                put("maskFeather", state.maskFeather.toDouble())
                put("maskRotation", state.maskRotation.toDouble())
                put("isMaskInverted", state.isMaskInverted)
                put("nullCameraPanX", state.nullCameraPanX.toDouble())
                put("nullCameraPanY", state.nullCameraPanY.toDouble())
                put("nullCameraZoom", state.nullCameraZoom.toDouble())
                put("nullCameraRotation", state.nullCameraRotation.toDouble())
                put("nullCamera3DTilt", state.nullCamera3DTilt.toDouble())
                put("textFontStyle", state.textFontStyle)
                put("mainClips", serializeClips(mainClipsSnapshot))
                put("overlayClips", serializeClips(overlayClipsSnapshot))
                put("audioClips", serializeClips(audioClipsSnapshot))
                put("textClips", serializeClips(textClipsSnapshot))
                put("effectClips", serializeClips(effectClipsSnapshot))
                put("adjustmentClips", serializeClips(adjustmentClipsSnapshot))
                put("globalColorAdjust", ColorAdjustmentEngine.toJson(globalColorAdjustSnapshot))
                put("keyframes", serializeKeyframes(keyframesSnapshot))
            }
            root.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun writeProjectJsonString(context: Context, projectId: String, json: String): Boolean {
        return try {
            synchronized(projectSaveLock) {
                val file = projectJsonFile(context, projectId)
                val tempFile = File(file.parentFile, "${file.name}.tmp")
                tempFile.writeText(json)
                if (!tempFile.renameTo(file)) {
                    file.writeText(json)
                    tempFile.delete()
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun saveProject(context: Context, state: VideoEditorState): Boolean {
        val json = buildProjectJsonString(state) ?: return false
        return writeProjectJsonString(context, state.projectId, json)
    }

    fun loadProject(context: Context, projectId: String, state: VideoEditorState): LoadProjectResult {
        val file = projectJsonFile(context, projectId)
        if (!file.exists()) return LoadProjectResult(false)
        return try {
            val root = JSONObject(file.readText())
            val missingMedia = mutableListOf<String>()

            state.projectId = root.optString("id", projectId)
            state.projectName = root.optString("name", "Untitled Project")
            state.currentRatio = root.optString("ratio", state.currentRatio)
            state.selectedFps = root.optString("selectedFps", "60")
            state.selectedResolution = root.optString("selectedResolution", "1080P")

            state.mainMediaName = root.optString("mainMediaName").takeIf { it.isNotBlank() && it != "null" }
            val mUriStr = root.optString("mainMediaUri").takeIf { it.isNotBlank() && it != "null" }
            state.mainMediaUri = mUriStr?.let { Uri.parse(it) }?.takeIf {
                val ok = isUriAccessible(context, it)
                if (!ok) missingMedia.add(state.mainMediaName ?: "Main media")
                ok
            }
            state.mainMediaType = root.optString("mainMediaType", "Video")

            state.overlayMediaName = root.optString("overlayMediaName").takeIf { it.isNotBlank() && it != "null" }
            val oUriStr = root.optString("overlayMediaUri").takeIf { it.isNotBlank() && it != "null" }
            state.overlayMediaUri = oUriStr?.let { Uri.parse(it) }?.takeIf {
                val ok = isUriAccessible(context, it)
                if (!ok) missingMedia.add(state.overlayMediaName ?: "Overlay media")
                ok
            }
            state.overlayMediaType = root.optString("overlayMediaType", "Video")

            state.hasTextLayer = root.optBoolean("hasTextLayer", false)
            state.textLayerContent = root.optString("textLayerContent", state.textLayerContent)
            state.hasNullLayer = root.optBoolean("hasNullLayer", false)

            root.optJSONArray("trackOrder")?.let { arr ->
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) list.add(arr.getString(i))
                if (list.isNotEmpty()) state.trackOrder = list
            }
            root.optJSONArray("lockedTracks")?.let { arr ->
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) set.add(arr.getString(i))
                state.lockedTracks = set
            }
            root.optJSONArray("hiddenTracks")?.let { arr ->
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) set.add(arr.getString(i))
                state.hiddenTracks = set
            }
            root.optJSONArray("checkpoints")?.let { arr ->
                val cps = mutableListOf<Float>()
                for (i in 0 until arr.length()) cps.add(arr.optDouble(i, 0.0).toFloat())
                state.checkpoints = cps
            }

            state.masterVolume = root.optDouble("masterVolume", 1.0).toFloat()
            state.isMasterMuted = root.optBoolean("isMasterMuted", false)
            state.mainTrackVolume = root.optDouble("mainTrackVolume", 1.0).toFloat()
            state.audioTrackVolume = root.optDouble("audioTrackVolume", 1.0).toFloat()
            state.overlayTrackVolume = root.optDouble("overlayTrackVolume", 1.0).toFloat()
            state.audioDuckingEnabled = root.optBoolean("audioDuckingEnabled", false)
            state.noiseReductionEnabled = root.optBoolean("noiseReductionEnabled", false)
            state.selectedFilterName = root.optString("selectedFilterName", "None")
            state.filterIntensity = root.optDouble("filterIntensity", 0.0).toFloat()
            state.selectedEffectName = root.optString("selectedEffectName", "None")
            state.effectIntensity = root.optDouble("effectIntensity", 0.0).toFloat()
            state.colorBrightnessValue = root.optDouble("colorBrightnessValue", 50.0).toFloat()
            state.colorContrastValue = root.optDouble("colorContrastValue", 50.0).toFloat()
            state.colorSaturationValue = root.optDouble("colorSaturationValue", 60.0).toFloat()
            state.imageSharpnessValue = root.optDouble("imageSharpnessValue", 0.0).toFloat()
            state.speedMultiplier = root.optDouble("speedMultiplier", 1.0).toFloat()
            state.isShakeEffectEnabled = root.optBoolean("isShakeEffectEnabled", false)
            state.shakeIntensity = root.optDouble("shakeIntensity", 50.0).toFloat()
            state.shakeSpeed = root.optDouble("shakeSpeed", 50.0).toFloat()
            state.shakeType = root.optString("shakeType", "Handheld Cam")
            state.blurEffectAmount = root.optDouble("blurEffectAmount", 0.0).toFloat()
            state.motionBlurEnabled = root.optBoolean("motionBlurEnabled", false)
            state.motionBlurAmount = root.optDouble("motionBlurAmount", 50.0).toFloat()
            state.motionBlurAngle = root.optDouble("motionBlurAngle", 0.0).toFloat()
            state.motionBlurMultiplier = root.optDouble("motionBlurMultiplier", 40.0).toFloat()
            state.motionBlurSamples = root.optString("motionBlurSamples", "16 Samples")
            state.positionX = root.optDouble("positionX", 0.0).toFloat()
            state.positionY = root.optDouble("positionY", 0.0).toFloat()
            state.mainMediaScale = root.optDouble("mainMediaScale", 1.0).toFloat()
            state.positionZRotation = root.optDouble("positionZRotation", 0.0).toFloat()
            state.mainMediaOpacity = root.optDouble("mainMediaOpacity", 1.0).toFloat()
            state.isMainFlippedH = root.optBoolean("isMainFlippedH", false)
            state.isMainFlippedV = root.optBoolean("isMainFlippedV", false)
            state.overlayPositionX = root.optDouble("overlayPositionX", 0.0).toFloat()
            state.overlayPositionY = root.optDouble("overlayPositionY", 0.0).toFloat()
            state.overlayScale = root.optDouble("overlayScale", 1.2).toFloat()
            state.overlayRotation = root.optDouble("overlayRotation", 0.0).toFloat()
            state.overlayOpacity = root.optDouble("overlayOpacity", 1.0).toFloat()
            state.isOverlayFlippedH = root.optBoolean("isOverlayFlippedH", false)
            state.isOverlayFlippedV = root.optBoolean("isOverlayFlippedV", false)
            state.overlayBlendMode = root.optString("overlayBlendMode", "Normal")
            state.cropLeft = root.optDouble("cropLeft", 0.0).toFloat()
            state.cropTop = root.optDouble("cropTop", 0.0).toFloat()
            state.cropRight = root.optDouble("cropRight", 100.0).toFloat()
            state.cropBottom = root.optDouble("cropBottom", 100.0).toFloat()
            state.isCircleCrop = root.optBoolean("isCircleCrop", false)
            state.circleCenterX = root.optDouble("circleCenterX", 0.5).toFloat()
            state.circleCenterY = root.optDouble("circleCenterY", 0.5).toFloat()
            state.circleSizePct = root.optDouble("circleSizePct", 80.0).toFloat()
            state.overlayCropLeft = root.optDouble("overlayCropLeft", 0.0).toFloat()
            state.overlayCropTop = root.optDouble("overlayCropTop", 0.0).toFloat()
            state.overlayCropRight = root.optDouble("overlayCropRight", 100.0).toFloat()
            state.overlayCropBottom = root.optDouble("overlayCropBottom", 100.0).toFloat()
            state.isOverlayCircleCrop = root.optBoolean("isOverlayCircleCrop", false)
            state.overlayCircleCenterX = root.optDouble("overlayCircleCenterX", 0.5).toFloat()
            state.overlayCircleCenterY = root.optDouble("overlayCircleCenterY", 0.5).toFloat()
            state.overlayCircleSizePct = root.optDouble("overlayCircleSizePct", 80.0).toFloat()
            state.maskShape = root.optString("maskShape", "None")
            state.maskSize = root.optDouble("maskSize", 100.0).toFloat()
            state.maskFeather = root.optDouble("maskFeather", 0.0).toFloat()
            state.maskRotation = root.optDouble("maskRotation", 0.0).toFloat()
            state.isMaskInverted = root.optBoolean("isMaskInverted", false)
            state.nullCameraPanX = root.optDouble("nullCameraPanX", 0.0).toFloat()
            state.nullCameraPanY = root.optDouble("nullCameraPanY", 0.0).toFloat()
            state.nullCameraZoom = root.optDouble("nullCameraZoom", 1.0).toFloat()
            state.nullCameraRotation = root.optDouble("nullCameraRotation", 0.0).toFloat()
            state.nullCamera3DTilt = root.optDouble("nullCamera3DTilt", 0.0).toFloat()
            state.textFontStyle = root.optString("textFontStyle", "SansSerif")

            state.mainClips = deserializeClips(context, root.optJSONArray("mainClips"), missingMedia)
            state.overlayClips = deserializeClips(context, root.optJSONArray("overlayClips"), missingMedia)
            state.audioClips = deserializeClips(context, root.optJSONArray("audioClips"), missingMedia)
            state.textClips = deserializeClips(context, root.optJSONArray("textClips"), missingMedia)
            state.effectClips = deserializeClips(context, root.optJSONArray("effectClips"), missingMedia)
            state.adjustmentClips = deserializeClips(context, root.optJSONArray("adjustmentClips"), missingMedia)
            state.globalColorAdjust = ColorAdjustmentEngine.fromJson(root.optString("globalColorAdjust", ""))

            val validClipIds = (state.mainClips + state.overlayClips + state.audioClips + state.textClips + state.effectClips + state.adjustmentClips)
                .map { it.id }
                .toSet()
            state.customKeyframesList = deserializeKeyframes(root.optJSONArray("keyframes")).filter { kf ->
                when {
                    kf.clipId != null -> kf.clipId in validClipIds
                    kf.target.equals("main", true) -> state.mainClips.isNotEmpty()
                    kf.target.equals("overlay", true) -> state.overlayClips.isNotEmpty()
                    kf.target.equals("text", true) -> state.textClips.isNotEmpty() || state.hasTextLayer
                    kf.target.equals("audio", true) -> state.audioClips.isNotEmpty()
                    else -> true
                }
            }

            if (state.mainClips.isEmpty()) {
                state.mainMediaUri = null
                state.mainMediaName = null
                state.mainMediaType = "Video"
            } else {
                val primaryMain = state.mainClips.first()
                state.mainMediaUri = primaryMain.uri
                state.mainMediaName = primaryMain.name
                state.mainMediaType = primaryMain.mediaType
                if (!root.has("positionX")) state.positionX = primaryMain.posX
                if (!root.has("positionY")) state.positionY = primaryMain.posY
                if (!root.has("mainMediaScale")) state.mainMediaScale = primaryMain.scale
                if (!root.has("positionZRotation")) state.positionZRotation = primaryMain.rotation
                if (!root.has("mainMediaOpacity")) state.mainMediaOpacity = primaryMain.opacity
                if (!root.has("isMainFlippedH")) state.isMainFlippedH = primaryMain.isFlippedH
                if (!root.has("isMainFlippedV")) state.isMainFlippedV = primaryMain.isFlippedV
                if (!root.has("cropLeft")) state.cropLeft = primaryMain.cropLeft
                if (!root.has("cropTop")) state.cropTop = primaryMain.cropTop
                if (!root.has("cropRight")) state.cropRight = primaryMain.cropRight
                if (!root.has("cropBottom")) state.cropBottom = primaryMain.cropBottom
                if (!root.has("isCircleCrop")) state.isCircleCrop = primaryMain.isCircleCrop
                if (!root.has("circleCenterX")) state.circleCenterX = primaryMain.circleCenterX
                if (!root.has("circleCenterY")) state.circleCenterY = primaryMain.circleCenterY
                if (!root.has("circleSizePct")) state.circleSizePct = primaryMain.circleSizePct
                state.aiCutoutEnabled = primaryMain.aiCutoutEnabled
                state.aiCutoutFeather = primaryMain.aiCutoutFeather
                state.aiCutoutObjectAdjust = primaryMain.aiCutoutObjectAdjust
                state.aiCutoutTargetMode = primaryMain.aiCutoutTargetMode
                state.aiCutoutActionMode = primaryMain.aiCutoutActionMode
                state.aiCutoutEngine = primaryMain.aiCutoutEngine
                state.aiCutoutAnchorX = primaryMain.aiCutoutAnchorX
                state.aiCutoutAnchorY = primaryMain.aiCutoutAnchorY
                state.aiCutoutCustomPoints = primaryMain.aiCutoutCustomPoints
                state.chromaKeyEnabled = primaryMain.chromaKeyEnabled
                state.chromaKeyColor = primaryMain.chromaKeyColor
                state.chromaCustomColor = primaryMain.chromaCustomColor
                state.chromaKeyThreshold = primaryMain.chromaKeyThreshold
                state.chromaKeyFeather = primaryMain.chromaKeyFeather
                state.chromaKeySpill = primaryMain.chromaKeySpill
            }
            if (state.overlayClips.isEmpty()) {
                state.overlayMediaUri = null
                state.overlayMediaName = null
                state.overlayMediaType = "Video"
            } else {
                val primaryOverlay = state.overlayClips.first()
                state.overlayMediaUri = primaryOverlay.uri
                state.overlayMediaName = primaryOverlay.name
                state.overlayMediaType = primaryOverlay.mediaType
                if (!root.has("overlayBlendMode")) state.overlayBlendMode = primaryOverlay.blendMode
                if (!root.has("overlayPositionX")) state.overlayPositionX = primaryOverlay.posX
                if (!root.has("overlayPositionY")) state.overlayPositionY = primaryOverlay.posY
                if (!root.has("overlayScale")) state.overlayScale = primaryOverlay.scale
                if (!root.has("overlayRotation")) state.overlayRotation = primaryOverlay.rotation
                if (!root.has("overlayOpacity")) state.overlayOpacity = primaryOverlay.opacity
                if (!root.has("isOverlayFlippedH")) state.isOverlayFlippedH = primaryOverlay.isFlippedH
                if (!root.has("isOverlayFlippedV")) state.isOverlayFlippedV = primaryOverlay.isFlippedV
                if (!root.has("overlayCropLeft")) state.overlayCropLeft = primaryOverlay.cropLeft
                if (!root.has("overlayCropTop")) state.overlayCropTop = primaryOverlay.cropTop
                if (!root.has("overlayCropRight")) state.overlayCropRight = primaryOverlay.cropRight
                if (!root.has("overlayCropBottom")) state.overlayCropBottom = primaryOverlay.cropBottom
                if (!root.has("isOverlayCircleCrop")) state.isOverlayCircleCrop = primaryOverlay.isCircleCrop
                if (!root.has("overlayCircleCenterX")) state.overlayCircleCenterX = primaryOverlay.circleCenterX
                if (!root.has("overlayCircleCenterY")) state.overlayCircleCenterY = primaryOverlay.circleCenterY
                if (!root.has("overlayCircleSizePct")) state.overlayCircleSizePct = primaryOverlay.circleSizePct
            }
            if (state.textClips.isEmpty()) {
                state.hasTextLayer = false
            } else {
                state.hasTextLayer = true
                val primaryText = state.textClips.first()
                state.textLayerContent = primaryText.textContent.ifBlank { state.textLayerContent }
                state.textFontStyle = primaryText.textFontStyle
            }

            root.optJSONArray("layerOrder")?.let { arr ->
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) list.add(arr.getString(i))
                state.layerOrder = list
            }
            state.hasCustomPerLayerOrder = root.optBoolean("hasCustomPerLayerOrder", state.layerOrder.isNotEmpty())
            state.invalidateTrackingSession(clearAllTrackingResults = true)
            state.cancelChromaKeyBake(deleteCachedFrames = false)
            state.selectedClipId = null
            state.selectedTrackType = null
            state.undoStack = emptyList()
            state.redoStack = emptyList()
            state.currentTimeSecs = 0f
            LoadProjectResult(true, missingMedia.distinct())
        } catch (_: Exception) {
            LoadProjectResult(false)
        }
    }

    fun listProjects(context: Context): List<SavedProjectSummary> {
        val dirs = projectsRootDir(context).listFiles() ?: return emptyList()
        val list = mutableListOf<SavedProjectSummary>()
        for (dir in dirs) {
            val file = File(dir, "project.json")
            if (!file.exists()) continue
            try {
                val root = JSONObject(file.readText())
                val mainCount = root.optJSONArray("mainClips")?.length() ?: 0
                val ovCount = root.optJSONArray("overlayClips")?.length() ?: 0
                val audCount = root.optJSONArray("audioClips")?.length() ?: 0
                val txtCount = root.optJSONArray("textClips")?.length() ?: 0
                val effCount = root.optJSONArray("effectClips")?.length() ?: 0
                val layerCount = mainCount + ovCount + audCount + txtCount + effCount
                if (layerCount == 0 && !root.optBoolean("hasNullLayer", false)) {
                    continue
                }
                val mainUriStr = root.optString("mainMediaUri").takeIf { it.isNotBlank() && it != "null" }
                list.add(
                    SavedProjectSummary(
                        id = root.optString("id", dir.name),
                        name = root.optString("name", "Untitled Project"),
                        ratio = root.optString("ratio", "9:16"),
                        updatedAtMs = root.optLong("updatedAtMs", file.lastModified()),
                        durationSecs = root.optDouble("totalDuration", 0.0).toFloat(),
                        layerCount = layerCount,
                        mainMediaType = root.optString("mainMediaType", "Video"),
                        mainMediaUriString = mainUriStr
                    )
                )
            } catch (_: Exception) { }
        }
        return list.sortedByDescending { it.updatedAtMs }
    }

    fun deleteProject(context: Context, projectId: String) {
        try {
            File(projectsRootDir(context), projectId).deleteRecursively()
        } catch (_: Exception) { }
    }

    fun renameProject(context: Context, projectId: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val file = projectJsonFile(context, projectId)
        if (!file.exists()) return false
        return try {
            val root = JSONObject(file.readText())
            root.put("name", trimmed)
            root.put("updatedAtMs", System.currentTimeMillis())
            file.writeText(root.toString())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun savePreset(context: Context, preset: SavedEffectPreset): Boolean {
        return try {
            val current = listPresets(context).filter { it.id != preset.id && it.name != preset.name }
            val all = listOf(preset) + current
            val arr = JSONArray()
            all.forEach { p ->
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("source", p.source)
                    put("createdAtMs", p.createdAtMs)
                    val paramsObj = JSONObject()
                    p.params.forEach { (k, v) -> paramsObj.put(k, v) }
                    put("params", paramsObj)
                }
                arr.put(obj)
            }
            presetsFile(context).writeText(arr.toString())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun listPresets(context: Context): List<SavedEffectPreset> {
        val file = presetsFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = mutableListOf<SavedEffectPreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val paramsMap = mutableMapOf<String, String>()
                val paramsObj = obj.optJSONObject("params")
                paramsObj?.keys()?.forEach { key ->
                    paramsMap[key] = paramsObj.optString(key, "")
                }
                out.add(
                    SavedEffectPreset(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", "Preset"),
                        source = obj.optString("source", "User"),
                        params = paramsMap,
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                    )
                )
            }
            out.sortedByDescending { it.createdAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun deletePreset(context: Context, presetId: String) {
        try {
            val remaining = listPresets(context).filter { it.id != presetId }
            val arr = JSONArray()
            remaining.forEach { p ->
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("source", p.source)
                    put("createdAtMs", p.createdAtMs)
                    val paramsObj = JSONObject()
                    p.params.forEach { (k, v) -> paramsObj.put(k, v) }
                    put("params", paramsObj)
                }
                arr.put(obj)
            }
            presetsFile(context).writeText(arr.toString())
        } catch (_: Exception) { }
    }

    private fun serializeClips(clips: List<TimelineClip>): JSONArray {
        val arr = JSONArray()
        clips.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("mediaIdentity", c.mediaIdentity)
                put("trackType", c.trackType)
                put("name", c.name)
                put("startSecs", c.startSecs.toDouble())
                put("durationSecs", c.durationSecs.toDouble())
                put("sourceOffsetSecs", c.sourceOffsetSecs.toDouble())
                put("uri", c.uri?.toString() ?: JSONObject.NULL)
                put("mediaType", c.mediaType)
                put("textContent", c.textContent)
                put("volume", c.volume.toDouble())
                put("speedMultiplier", c.speedMultiplier.toDouble())
                put("posX", c.posX.toDouble())
                put("posY", c.posY.toDouble())
                put("scale", c.scale.toDouble())
                put("rotation", c.rotation.toDouble())
                put("opacity", c.opacity.toDouble())
                put("originalDurationSecs", c.originalDurationSecs.toDouble())
                put("cropLeft", c.cropLeft.toDouble())
                put("cropTop", c.cropTop.toDouble())
                put("cropRight", c.cropRight.toDouble())
                put("cropBottom", c.cropBottom.toDouble())
                put("isCircleCrop", c.isCircleCrop)
                put("circleCenterX", c.circleCenterX.toDouble())
                put("circleCenterY", c.circleCenterY.toDouble())
                put("circleSizePct", c.circleSizePct.toDouble())
                put("isFlippedH", c.isFlippedH)
                put("isFlippedV", c.isFlippedV)
                put("pitch", c.pitch.toDouble())
                put("voiceFilter", c.voiceFilter)
                put("isMuted", c.isMuted)
                put("fadeDurationSecs", c.fadeDurationSecs.toDouble())
                put("laneIndex", c.laneIndex)
                put("effectName", c.effectName)
                put("effectIntensity", c.effectIntensity.toDouble())
                put("appliedFilter", c.appliedFilter)
                put("filterIntensity", c.filterIntensity.toDouble())
                put("colorBrightness", c.colorBrightness.toDouble())
                put("imageSharpness", c.imageSharpness.toDouble())
                put("maskShape", c.maskShape)
                put("maskSize", c.maskSize.toDouble())
                put("maskRotation", c.maskRotation.toDouble())
                put("maskFeather", c.maskFeather.toDouble())
                put("isMaskInverted", c.isMaskInverted)
                put("chromaKeyEnabled", c.chromaKeyEnabled)
                put("chromaKeyColor", c.chromaKeyColor)
                put("chromaCustomColorArgb", c.chromaCustomColor.toArgb())
                put("chromaKeyThreshold", c.chromaKeyThreshold.toDouble())
                put("chromaKeyFeather", c.chromaKeyFeather.toDouble())
                put("chromaKeySpill", c.chromaKeySpill.toDouble())
                put("aiCutoutEnabled", c.aiCutoutEnabled)
                put("aiCutoutFeather", c.aiCutoutFeather.toDouble())
                put("aiCutoutObjectAdjust", c.aiCutoutObjectAdjust.toDouble())
                put("aiCutoutTargetMode", c.aiCutoutTargetMode)
                put("aiCutoutActionMode", c.aiCutoutActionMode)
                put("aiCutoutEngine", c.aiCutoutEngine)
                put("aiCutoutAnchorX", c.aiCutoutAnchorX.toDouble())
                put("aiCutoutAnchorY", c.aiCutoutAnchorY.toDouble())
                val ptsArr = JSONArray()
                c.aiCutoutCustomPoints.forEach { pt ->
                    ptsArr.put(JSONObject().apply {
                        put("id", pt.id)
                        put("objectId", pt.objectId)
                        put("normX", pt.normX.toDouble())
                        put("normY", pt.normY.toDouble())
                        put("isPositive", pt.isPositive)
                        if (pt.frameTimeSecs != null) put("frameTimeSecs", pt.frameTimeSecs.toDouble())
                    })
                }
                put("aiCutoutCustomPoints", ptsArr)
                put("blendMode", c.blendMode)
                put("textFontStyle", c.textFontStyle)
                put("isHidden", c.isHidden)
                put("targetLayerIds", JSONArray(c.targetLayerIds))
                if (!c.colorAdjust.isNeutral()) {
                    put("colorAdjustJson", ColorAdjustmentEngine.toJson(c.colorAdjust))
                }
            })
        }
        return arr
    }

    private fun deserializeClips(
        context: Context,
        arr: JSONArray?,
        missingMedia: MutableList<String>
    ): List<TimelineClip> {
        if (arr == null) return emptyList()
        val list = mutableListOf<TimelineClip>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val uriStr = obj.optString("uri").takeIf { it.isNotBlank() && it != "null" }
            val parsedUri = uriStr?.let { Uri.parse(it) }
            val clipName = obj.optString("name", "Clip")
            if (parsedUri != null && !isUriAccessible(context, parsedUri)) {
                missingMedia.add(clipName)
                continue
            }
            list.add(
                TimelineClip(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    mediaIdentity = obj.optString("mediaIdentity").takeIf { it.isNotBlank() && it != "null" } ?: UUID.randomUUID().toString(),
                    trackType = obj.optString("trackType", "main"),
                    name = clipName,
                    startSecs = obj.optDouble("startSecs", 0.0).toFloat(),
                    durationSecs = obj.optDouble("durationSecs", 5.0).toFloat().coerceAtLeast(0.3f),
                    sourceOffsetSecs = obj.optDouble("sourceOffsetSecs", 0.0).toFloat().coerceAtLeast(0f),
                    uri = parsedUri,
                    mediaType = obj.optString("mediaType", "Video"),
                    textContent = obj.optString("textContent", ""),
                    volume = obj.optDouble("volume", 1.0).toFloat(),
                    speedMultiplier = obj.optDouble("speedMultiplier", 1.0).toFloat(),
                    posX = obj.optDouble("posX", 0.0).toFloat(),
                    posY = obj.optDouble("posY", 0.0).toFloat(),
                    scale = obj.optDouble("scale", 1.0).toFloat(),
                    rotation = obj.optDouble("rotation", 0.0).toFloat(),
                    opacity = obj.optDouble("opacity", 1.0).toFloat(),
                    originalDurationSecs = obj.optDouble("originalDurationSecs", 0.0).toFloat(),
                    cropLeft = obj.optDouble("cropLeft", 0.0).toFloat(),
                    cropTop = obj.optDouble("cropTop", 0.0).toFloat(),
                    cropRight = obj.optDouble("cropRight", 100.0).toFloat(),
                    cropBottom = obj.optDouble("cropBottom", 100.0).toFloat(),
                    isCircleCrop = obj.optBoolean("isCircleCrop", false),
                    circleCenterX = obj.optDouble("circleCenterX", 0.5).toFloat(),
                    circleCenterY = obj.optDouble("circleCenterY", 0.5).toFloat(),
                    circleSizePct = obj.optDouble("circleSizePct", 80.0).toFloat(),
                    isFlippedH = obj.optBoolean("isFlippedH", false),
                    isFlippedV = obj.optBoolean("isFlippedV", false),
                    pitch = obj.optDouble("pitch", 1.0).toFloat(),
                    voiceFilter = obj.optString("voiceFilter", "None"),
                    isMuted = obj.optBoolean("isMuted", false),
                    fadeDurationSecs = obj.optDouble("fadeDurationSecs", 0.0).toFloat(),
                    laneIndex = obj.optInt("laneIndex", 0),
                    effectName = obj.optString("effectName", "None"),
                    effectIntensity = obj.optDouble("effectIntensity", 70.0).toFloat(),
                    appliedFilter = obj.optString("appliedFilter", "None"),
                    filterIntensity = obj.optDouble("filterIntensity", 80.0).toFloat(),
                    colorBrightness = obj.optDouble("colorBrightness", 0.0).toFloat(),
                    imageSharpness = obj.optDouble("imageSharpness", 0.0).toFloat(),
                    maskShape = obj.optString("maskShape", "None"),
                    maskSize = obj.optDouble("maskSize", 100.0).toFloat(),
                    maskRotation = obj.optDouble("maskRotation", 0.0).toFloat(),
                    maskFeather = obj.optDouble("maskFeather", 0.0).toFloat(),
                    isMaskInverted = obj.optBoolean("isMaskInverted", false),
                    chromaKeyEnabled = obj.optBoolean("chromaKeyEnabled", false),
                    chromaKeyColor = obj.optString("chromaKeyColor", "Green"),
                    chromaCustomColor = Color(obj.optInt("chromaCustomColorArgb", 0xFF10B981.toInt())),
                    chromaKeyThreshold = obj.optDouble("chromaKeyThreshold", 50.0).toFloat(),
                    chromaKeyFeather = obj.optDouble("chromaKeyFeather", 15.0).toFloat(),
                    chromaKeySpill = obj.optDouble("chromaKeySpill", 20.0).toFloat(),
                    aiCutoutEnabled = obj.optBoolean("aiCutoutEnabled", false),
                    aiCutoutFeather = obj.optDouble("aiCutoutFeather", 0.0).toFloat(),
                    aiCutoutObjectAdjust = obj.optDouble("aiCutoutObjectAdjust", 50.0).toFloat(),
                    aiCutoutTargetMode = obj.optString("aiCutoutTargetMode", "Object"),
                    aiCutoutActionMode = obj.optString("aiCutoutActionMode", "KEEP_OBJECT"),
                    aiCutoutEngine = MediaPipeCutoutEngine.normalizeEngine(obj.optString("aiCutoutEngine", MediaPipeCutoutEngine.ENGINE_SAM3_1)),
                    aiCutoutAnchorX = obj.optDouble("aiCutoutAnchorX", 0.5).toFloat(),
                    aiCutoutAnchorY = obj.optDouble("aiCutoutAnchorY", 0.5).toFloat(),
                    aiCutoutCustomPoints = buildList {
                        val pArr = obj.optJSONArray("aiCutoutCustomPoints")
                        if (pArr != null) {
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.optJSONObject(j) ?: continue
                                val ft = if (pObj.has("frameTimeSecs") && !pObj.isNull("frameTimeSecs")) {
                                    pObj.optDouble("frameTimeSecs", 0.0).toFloat()
                                } else null
                                add(
                                    CutoutPromptPoint(
                                        id = pObj.optString("id", UUID.randomUUID().toString()),
                                        objectId = pObj.optInt("objectId", 1).coerceAtLeast(1),
                                        normX = pObj.optDouble("normX", 0.5).toFloat().coerceIn(0.001f, 0.999f),
                                        normY = pObj.optDouble("normY", 0.5).toFloat().coerceIn(0.001f, 0.999f),
                                        isPositive = pObj.optBoolean("isPositive", true),
                                        frameTimeSecs = ft
                                    )
                                )
                            }
                        }
                    },
                    blendMode = obj.optString("blendMode", "Normal"),
                    textFontStyle = obj.optString("textFontStyle", "SansSerif"),
                    isHidden = obj.optBoolean("isHidden", false),
                    targetLayerIds = buildList {
                        val tArr = obj.optJSONArray("targetLayerIds")
                        if (tArr != null) {
                            for (j in 0 until tArr.length()) {
                                val item = tArr.optString(j)
                                if (item.isNotBlank()) add(item)
                            }
                        }
                    },
                    colorAdjust = ColorAdjustmentEngine.fromJson(obj.optString("colorAdjustJson", ""))
                )
            )
        }
        return list
    }

    private fun serializeKeyframes(kfs: List<CustomKeyframe>): JSONArray {
        val arr = JSONArray()
        kfs.forEach { k ->
            arr.put(JSONObject().apply {
                put("timeSecs", k.timeSecs.toDouble())
                put("target", k.target)
                put("posX", k.posX.toDouble())
                put("posY", k.posY.toDouble())
                put("scale", k.scale.toDouble())
                put("rotation", k.rotation.toDouble())
                put("opacity", k.opacity.toDouble())
                put("volume", k.volume.toDouble())
                put("clipId", k.clipId ?: JSONObject.NULL)
                put("isManual", k.isManual)
                put("isLost", k.isLost)
                put("isScaleAnchor", k.isScaleAnchor)
                put("isRotationAnchor", k.isRotationAnchor)
                put("isOpacityAnchor", k.isOpacityAnchor)
            })
        }
        return arr
    }

    private fun deserializeKeyframes(arr: JSONArray?): List<CustomKeyframe> {
        if (arr == null) return emptyList()
        val list = mutableListOf<CustomKeyframe>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val cid = obj.optString("clipId").takeIf { it.isNotBlank() && it != "null" }
            list.add(
                CustomKeyframe(
                    timeSecs = obj.optDouble("timeSecs", 0.0).toFloat(),
                    target = obj.optString("target", "main"),
                    posX = obj.optDouble("posX", 0.0).toFloat(),
                    posY = obj.optDouble("posY", 0.0).toFloat(),
                    scale = obj.optDouble("scale", 1.0).toFloat(),
                    rotation = obj.optDouble("rotation", 0.0).toFloat(),
                    opacity = obj.optDouble("opacity", 1.0).toFloat(),
                    volume = obj.optDouble("volume", 1.0).toFloat(),
                    clipId = cid,
                    isManual = obj.optBoolean("isManual", false),
                    isLost = obj.optBoolean("isLost", false),
                    isScaleAnchor = obj.optBoolean("isScaleAnchor", false),
                    isRotationAnchor = obj.optBoolean("isRotationAnchor", false),
                    isOpacityAnchor = obj.optBoolean("isOpacityAnchor", false)
                )
            )
        }
        return list
    }
}
