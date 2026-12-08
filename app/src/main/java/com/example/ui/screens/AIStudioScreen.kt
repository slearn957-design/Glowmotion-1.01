package com.example.ui.screens

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.*
import com.example.utils.ProjectPersistenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class AIToolData(val title: String, val desc: String, val icon: ImageVector, val color: Color, val isNew: Boolean)

data class GeneratedCaptionCue(
    val startSecs: Float,
    val endSecs: Float,
    val text: String
)

/**
 * Pure pixel-level unsharp mask + contrast enhancement with optional bounded upscale.
 */
fun enhanceBitmapPixels(source: Bitmap, targetScale: Float = 1.5f): Bitmap {
    val maxSide = 1920
    val scale = targetScale.coerceIn(1f, 2f)
    val dstW = (source.width * scale).toInt().coerceAtMost(maxSide).coerceAtLeast(source.width)
    val dstH = (source.height * scale).toInt().coerceAtMost(maxSide).coerceAtLeast(source.height)
    val scaled = if (dstW != source.width || dstH != source.height) {
        Bitmap.createScaledBitmap(source, dstW, dstH, true)
    } else {
        source.copy(Bitmap.Config.ARGB_8888, true)
    }

    val w = scaled.width
    val h = scaled.height
    val srcPixels = IntArray(w * h)
    val outPixels = IntArray(w * h)
    scaled.getPixels(srcPixels, 0, w, 0, 0, w, h)

    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            val c = srcPixels[row + x]
            val a = android.graphics.Color.alpha(c)
            val r = android.graphics.Color.red(c)
            val g = android.graphics.Color.green(c)
            val b = android.graphics.Color.blue(c)

            if (x == 0 || x == w - 1 || y == 0 || y == h - 1) {
                outPixels[row + x] = c
                continue
            }

            val up = srcPixels[(y - 1) * w + x]
            val dn = srcPixels[(y + 1) * w + x]
            val lf = srcPixels[row + (x - 1)]
            val rt = srcPixels[row + (x + 1)]

            val blurR = (android.graphics.Color.red(up) + android.graphics.Color.red(dn) + android.graphics.Color.red(lf) + android.graphics.Color.red(rt)) / 4f
            val blurG = (android.graphics.Color.green(up) + android.graphics.Color.green(dn) + android.graphics.Color.green(lf) + android.graphics.Color.green(rt)) / 4f
            val blurB = (android.graphics.Color.blue(up) + android.graphics.Color.blue(dn) + android.graphics.Color.blue(lf) + android.graphics.Color.blue(rt)) / 4f

            val sharpAmount = 0.7f
            val sr = (r + (r - blurR) * sharpAmount).toInt()
            val sg = (g + (g - blurG) * sharpAmount).toInt()
            val sb = (b + (b - blurB) * sharpAmount).toInt()

            val contrast = 1.08f
            val fr = ((sr - 128) * contrast + 128).toInt().coerceIn(0, 255)
            val fg = ((sg - 128) * contrast + 128).toInt().coerceIn(0, 255)
            val fb = ((sb - 128) * contrast + 128).toInt().coerceIn(0, 255)

            outPixels[row + x] = android.graphics.Color.argb(a, fr, fg, fb)
        }
    }

    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    result.setPixels(outPixels, 0, w, 0, 0, w, h)
    if (scaled !== source && !scaled.isRecycled) scaled.recycle()
    return result
}

/**
 * Pure PCM DSP voice cleaner: downward noise gate (-30dB), mild high-pass rumble removal, and peak leveling (-3dB).
 */
fun enhancePcmSamples(samples: ShortArray, noiseGate: Boolean, deReverb: Boolean): ShortArray {
    if (samples.isEmpty()) return samples
    val out = FloatArray(samples.size)
    var prevIn = 0f
    var prevOut = 0f
    var peak = 1f
    val gateThreshold = 1100f // approx -29.5 dBFS

    for (i in samples.indices) {
        val raw = samples[i].toFloat()
        val hp = if (deReverb) {
            val v = 0.94f * (prevOut + raw - prevIn)
            prevIn = raw
            prevOut = v
            v
        } else {
            raw
        }
        val gated = if (noiseGate && abs(hp) < gateThreshold) {
            hp * 0.2f
        } else {
            hp
        }
        out[i] = gated
        val a = abs(gated)
        if (a > peak) peak = a
    }

    val targetPeak = 24000f
    val gain = if (peak > 100f) (targetPeak / peak).coerceIn(0.4f, 4.0f) else 1f
    return ShortArray(samples.size) { i ->
        (out[i] * gain).toInt().coerceIn(-32767, 32767).toShort()
    }
}

/**
 * Splits user script into evenly spaced time-synced cues.
 */
fun buildTimeSyncedCaptions(script: String, totalDurationSecs: Float): List<GeneratedCaptionCue> {
    val lines = script.lines()
        .flatMap { it.split(Regex("(?<=[.!?])\\s+")) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (lines.isEmpty()) return emptyList()

    val dur = totalDurationSecs.coerceAtLeast(lines.size * 1.2f)
    val totalWords = lines.sumOf { it.split(Regex("\\s+")).size.coerceAtLeast(1) }.toFloat()
    var cursor = 0f
    return lines.map { text ->
        val words = text.split(Regex("\\s+")).size.coerceAtLeast(1)
        val segDur = ((words / totalWords) * dur).coerceAtLeast(0.8f)
        val start = cursor
        val end = (cursor + segDur)
        cursor = end
        GeneratedCaptionCue(startSecs = start, endSecs = end, text = text)
    }
}

private fun formatSrtTimestamp(secs: Float): String {
    val totalMs = (secs.coerceAtLeast(0f) * 1000f).toLong()
    val h = totalMs / 3_600_000
    val m = (totalMs % 3_600_000) / 60_000
    val s = (totalMs % 60_000) / 1000
    val ms = totalMs % 1000
    return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, ms)
}

fun formatCuesAsSrt(cues: List<GeneratedCaptionCue>): String {
    return cues.mapIndexed { idx, cue ->
        "${idx + 1}\n${formatSrtTimestamp(cue.startSecs)} --> ${formatSrtTimestamp(cue.endSecs)}\n${cue.text}\n"
    }.joinToString("\n")
}

private fun renderProceduralArtBitmap(prompt: String, style: String, sizePx: Int = 960): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val seed = prompt.hashCode().toLong() and 0x7FFFFFFFL

    val palette = when (style) {
        "Cyberpunk" -> intArrayOf(0xFF090D24.toInt(), 0xFF7C3AED.toInt(), 0xFF06B6D4.toInt(), 0xFFF43F5E.toInt())
        "Anime" -> intArrayOf(0xFF1E1B4B.toInt(), 0xFFEC4899.toInt(), 0xFF38BDF8.toInt(), 0xFFFDE047.toInt())
        "Surrealism" -> intArrayOf(0xFF1F122B.toInt(), 0xFFD97706.toInt(), 0xFF8B5CF6.toInt(), 0xFF10B981.toInt())
        else -> intArrayOf(0xFF0F172A.toInt(), 0xFF1E293B.toInt(), 0xFF60A5FA.toInt(), 0xFFF59E0B.toInt())
    }

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, sizePx.toFloat(), sizePx.toFloat(),
            palette[0], palette[1], Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bgPaint)

    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (i in 0 until 7) {
        val h = ((seed + i * 7919L) * 1103515245L) and 0x7FFFFFFFL
        val cx = ((h % 700) + 130) / 960f * sizePx
        val cy = (((h / 7) % 700) + 130) / 960f * sizePx
        val rad = (((h / 13) % 240) + 120) / 960f * sizePx
        val c = palette[(i % 3) + 1]
        val alphaCol = android.graphics.Color.argb(115, android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
        glowPaint.shader = RadialGradient(cx, cy, rad, alphaCol, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, rad, glowPaint)
    }

    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(90, 255, 255, 255)
        strokeWidth = 3f
        this.style = Paint.Style.STROKE
    }
    val center = sizePx / 2f
    for (r in 1..4) {
        val radius = sizePx * (0.12f * r)
        canvas.drawCircle(center, center, radius, linePaint)
    }

    val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
    }
    for (i in 0 until 45) {
        val h = ((seed + i * 48611L) * 6364136223846793005L) and 0x7FFFFFFFL
        val angle = (h % 360).toDouble() * Math.PI / 180.0
        val dist = ((h / 19) % 440) / 960f * sizePx
        val sx = center + (cos(angle) * dist).toFloat()
        val sy = center + (sin(angle) * dist).toFloat()
        starPaint.alpha = (110 + (h % 145)).toInt()
        canvas.drawCircle(sx, sy, (1.5f + (h % 4)), starPaint)
    }

    return bmp
}

private fun saveBitmapToGalleryPng(context: Context, bmp: Bitmap, baseName: String): Uri? {
    val fileName = "${baseName}_${System.currentTimeMillis()}.png"
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Glowmation")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            uri
        } else {
            val dir = File(context.filesDir, "ai_assets").apply { mkdirs() }
            val f = File(dir, fileName)
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
            Uri.fromFile(f)
        }
    } catch (_: Exception) {
        null
    }
}

private fun writeInternalAssetPng(context: Context, bmp: Bitmap, prefix: String): Uri? {
    return try {
        val dir = File(context.filesDir, "ai_assets").apply { mkdirs() }
        val f = File(dir, "${prefix}_${UUID.randomUUID().toString().take(8)}.png")
        FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        Uri.fromFile(f)
    } catch (_: Exception) {
        null
    }
}

private fun writeWav16MonoOrStereo(file: File, pcmShorts: ShortArray, sampleRate: Int, channels: Int) {
    val dataBytes = pcmShorts.size * 2
    val totalDataLen = dataBytes + 36
    val byteRate = sampleRate * channels * 2
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(totalDataLen)
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(16)
        putShort(1.toShort())
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(byteRate)
        putShort((channels * 2).toShort())
        putShort(16.toShort())
        put("data".toByteArray())
        putInt(dataBytes)
    }.array()

    FileOutputStream(file).use { out ->
        out.write(header)
        val buf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcmShorts) buf.putShort(s)
        out.write(buf.array())
    }
}

private fun decodeAudioToPcm(context: Context, uri: Uri): Triple<ShortArray, Int, Int>? {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    return try {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
            } ?: extractor.setDataSource(context, uri, null)
        } catch (_: Exception) {
            extractor.setDataSource(context, uri, null)
        }

        var audioIdx = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioIdx = i
                format = fmt
                break
            }
        }
        if (audioIdx == -1 || format == null) return null
        extractor.selectTrack(audioIdx)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val pcmOut = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val maxSamplesBytes = 44100 * 2 * 2 * 60 // cap safely at 60s PCM in memory

        while (!outputDone && pcmOut.size() < maxSamplesBytes) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                if (outBuf != null && info.size > 0) {
                    val chunk = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.get(chunk)
                    pcmOut.write(chunk)
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true
                }
            }
        }

        val bytes = pcmOut.toByteArray()
        val shorts = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        Triple(shorts, sampleRate, channels)
    } catch (_: Exception) {
        null
    } finally {
        try { codec?.stop(); codec?.release() } catch (_: Exception) {}
        try { extractor.release() } catch (_: Exception) {}
    }
}

private suspend fun openAssetInNewProject(
    context: Context,
    projectName: String,
    ratio: String = "9:16",
    mainUri: Uri? = null,
    mainType: String = "Photo",
    mainName: String? = null,
    audioUri: Uri? = null,
    audioName: String? = null,
    audioDurationSecs: Float = 5f,
    cues: List<GeneratedCaptionCue> = emptyList(),
    keyframes: List<CustomKeyframe> = emptyList()
): Pair<String, String> = withContext(Dispatchers.IO) {
    val newId = UUID.randomUUID().toString()
    val state = VideoEditorState().apply {
        this.projectId = newId
        this.projectName = projectName
        this.currentRatio = ratio
    }

    if (mainUri != null) {
        val storedUri = ProjectPersistenceManager.importMediaToProjectStorage(context, newId, mainUri, mainName)
        val clipId = UUID.randomUUID().toString()
        state.mainMediaUri = storedUri
        state.mainMediaType = mainType
        state.mainMediaName = mainName ?: "AI Asset"
        state.mainClips = listOf(
            TimelineClip(
                id = clipId,
                trackType = "main",
                name = mainName ?: "AI Asset",
                uri = storedUri,
                mediaType = mainType,
                startSecs = 0f,
                durationSecs = 5.0f,
                originalDurationSecs = 5.0f
            )
        )
        state.selectedTrackType = "main"
        state.selectedClipId = clipId
        if (keyframes.isNotEmpty()) {
            state.customKeyframesList = keyframes.map { it.copy(clipId = clipId) }
        }
    }

    if (audioUri != null) {
        val storedAudio = ProjectPersistenceManager.importMediaToProjectStorage(context, newId, audioUri, audioName)
        val clipId = UUID.randomUUID().toString()
        val dur = audioDurationSecs.coerceIn(0.5f, 180f)
        state.audioClips = listOf(
            TimelineClip(
                id = clipId,
                trackType = "audio",
                name = audioName ?: "AI Audio.wav",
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

    ProjectPersistenceManager.saveProject(context, state)
    Pair(newId, ratio)
}

@Composable
fun AIStudioScreen(
    onOpenProjectInEditor: (projectId: String, ratio: String, initialTool: String?) -> Unit = { _, _, _ -> }
) {
    val isDark = MaterialTheme.colorScheme.background == BgDark
    val aiTools = remember(isDark) {
        listOf(
            AIToolData("AI Photo Enhancer", "Sharpen & upscale photos on-device", Icons.Default.AutoFixHigh, if (isDark) PurpleLight else PurpleDark, false),
            AIToolData("Text to Speech", "Synthesize voice narration WAV via Android TTS", Icons.Default.Mic, if (isDark) Color.White else PurplePrimary, false),
            AIToolData("Text to Photo", "Render high-res procedural canvas artwork", Icons.Default.Image, if (isDark) PurpleGlow else PurpleDark, true),
            AIToolData("Photo to Video", "Animate photos into keyframed motion clips", Icons.Default.Movie, if (isDark) PurpleLight else PurplePrimary, true),
            AIToolData("Voice Enhancer", "Clean noisy audio & normalize vocals", Icons.Default.VolumeUp, if (isDark) Color.White else PurpleDark, false),
            AIToolData("Caption Generator", "Create timed subtitles & SRT timeline tracks", Icons.Default.ClosedCaption, if (isDark) PurpleGlow else PurplePrimary, false)
        )
    }

    var activeTool by remember { mutableStateOf<AIToolData?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("AI Studio ✨", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(modifier = Modifier.height(4.dp))
        Text("On-device creative processing — zero cloud lock-in", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Spacer(modifier = Modifier.height(20.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 80.dp)
        ) {
            items(aiTools, key = { it.title }) { tool ->
                AIToolCard(
                    tool = tool,
                    onClick = { activeTool = tool }
                )
            }
        }
    }

    if (activeTool != null) {
        AIStudioToolDialog(
            tool = activeTool!!,
            onDismiss = { activeTool = null },
            onOpenProjectInEditor = { id, ratio, initialTool ->
                activeTool = null
                onOpenProjectInEditor(id, ratio, initialTool)
            }
        )
    }
}

@Composable
fun AIToolCard(tool: AIToolData, onClick: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.background == BgDark
    val iconColor = when (tool.color) {
        AccentPrimary -> if (isDark) tool.color else MaterialTheme.colorScheme.primary
        AccentSecondary -> if (isDark) tool.color else MaterialTheme.colorScheme.secondary
        AccentTertiary -> if (isDark) tool.color else MaterialTheme.colorScheme.tertiary
        Gold -> if (isDark) tool.color else Color(0xFFD97706)
        else -> tool.color
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(iconColor.copy(alpha = 0.15f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(tool.icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(tool.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(modifier = Modifier.height(2.dp))
                Text(tool.desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (tool.isNew) {
                Surface(
                    color = iconColor,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = 8.dp)
                ) {
                    Text(
                        "NEW",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun AIStudioToolDialog(
    tool: AIToolData,
    onDismiss: () -> Unit,
    onOpenProjectInEditor: (String, String, String?) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .background(tool.color.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(tool.icon, contentDescription = null, tint = tool.color, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = tool.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }

                Divider(color = MaterialTheme.colorScheme.outlineVariant)

                when (tool.title) {
                    "AI Photo Enhancer" -> PhotoEnhancerLayout(onOpenProjectInEditor)
                    "Text to Speech" -> TextToSpeechLayout(onOpenProjectInEditor)
                    "Text to Photo" -> TextToPhotoLayout(onOpenProjectInEditor)
                    "Photo to Video" -> PhotoToVideoLayout(onOpenProjectInEditor)
                    "Voice Enhancer" -> VoiceEnhancerLayout(onOpenProjectInEditor)
                    "Caption Generator" -> CaptionGeneratorLayout(onOpenProjectInEditor)
                    else -> Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("Close", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun PhotoEnhancerLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var scaleChoice by remember { mutableStateOf("1.5x Sharp") }
    var isProcessing by remember { mutableStateOf(false) }
    var beforeBmp by remember { mutableStateOf<Bitmap?>(null) }
    var afterBmp by remember { mutableStateOf<Bitmap?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedUri = uri
            pickedName = "photo.png"
            afterBmp = null
            statusMsg = null
            scope.launch {
                val (resolvedName, previewBmp) = withContext(Dispatchers.IO) {
                    val name = ProjectPersistenceManager.getDisplayName(context, uri) ?: "photo.png"
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    name to bmp
                }
                if (pickedUri == uri) {
                    pickedName = resolvedName
                    beforeBmp = previewBmp
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(pickedName ?: "Select Photo from Device")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("1.5x Sharp", "2x HD").forEach { item ->
                val isSel = scaleChoice == item
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { if (!isProcessing) scaleChoice = item }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(item, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (afterBmp != null && beforeBmp != null) {
            Row(
                modifier = Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Image(bitmap = beforeBmp!!.asImageBitmap(), contentDescription = "Original", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Text("BEFORE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp))
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Image(bitmap = afterBmp!!.asImageBitmap(), contentDescription = "Enhanced", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Text("ENHANCED", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981), modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { saveBitmapToGalleryPng(context, afterBmp!!, "Glowmation_Enhanced") }
                            statusMsg = if (saved != null) "Saved PNG to Pictures/Glowmation!" else "Failed to save PNG."
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save PNG", fontSize = 11.sp)
                }
                Button(
                    onClick = {
                        scope.launch {
                            val internalUri = withContext(Dispatchers.IO) { writeInternalAssetPng(context, afterBmp!!, "enhanced") }
                            if (internalUri != null) {
                                val (pid, ratio) = openAssetInNewProject(
                                    context = context,
                                    projectName = "Enhanced ${pickedName ?: "Photo"}",
                                    mainUri = internalUri,
                                    mainType = "Photo",
                                    mainName = pickedName ?: "Enhanced Photo"
                                )
                                onOpenProjectInEditor(pid, ratio, null)
                            }
                        }
                    },
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Open in Editor", fontSize = 11.sp, color = Color.White)
                }
            }
        } else if (isProcessing) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 3.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Applying unsharp mask & upscale...", fontSize = 12.sp)
            }
        } else {
            Button(
                onClick = {
                    val uri = pickedUri ?: return@Button
                    isProcessing = true
                    scope.launch {
                        val enhanced = withContext(Dispatchers.Default) {
                            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
                            var sample = 1
                            val maxDim = 1920
                            while ((boundsOpts.outWidth / sample) > maxDim || (boundsOpts.outHeight / sample) > maxDim) {
                                sample *= 2
                            }
                            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                            val src = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                                ?: return@withContext null
                            val factor = if (scaleChoice.startsWith("2x")) 2.0f else 1.5f
                            val res = enhanceBitmapPixels(src, factor)
                            if (res !== src && !src.isRecycled) src.recycle()
                            res
                        }
                        isProcessing = false
                        afterBmp = enhanced
                        statusMsg = if (enhanced != null) "Upscaled to ${enhanced.width}×${enhanced.height}" else "Could not decode image."
                    }
                },
                enabled = pickedUri != null,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Enhance Photo Now", color = Color.White)
            }
        }

        if (statusMsg != null) {
            Text(statusMsg!!, fontSize = 11.sp, color = Color(0xFF10B981), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun TextToSpeechLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var textPrompt by remember { mutableStateOf("Welcome to Glowmation. Craft bold edits on your phone.") }
    var voiceStyle by remember { mutableStateOf("Nova") }
    var isGenerating by remember { mutableStateOf(false) }
    var wavFile by remember { mutableStateOf<File?>(null) }
    var wavDurationSecs by remember { mutableFloatStateOf(3f) }
    var isPlaying by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}
            try { ttsEngine?.stop(); ttsEngine?.shutdown() } catch (_: Exception) {}
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = textPrompt,
            onValueChange = { textPrompt = it; errorMsg = null },
            label = { Text("Script Text") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontSize = 12.sp),
            shape = RoundedCornerShape(12.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("Nova", "Marcus", "Serena").forEach { style ->
                val isSel = voiceStyle == style
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { voiceStyle = style }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(style, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (wavFile != null && wavFile!!.exists()) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("WAV Ready (${String.format(Locale.US, "%.1f", wavDurationSecs)}s)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                IconButton(
                    onClick = {
                        if (isPlaying) {
                            try { mediaPlayer?.pause() } catch (_: Exception) {}
                            isPlaying = false
                        } else {
                            try {
                                mediaPlayer?.release()
                                val mp = MediaPlayer().apply {
                                    setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                    setDataSource(wavFile!!.absolutePath)
                                    prepare()
                                    setOnCompletionListener { isPlaying = false }
                                    start()
                                }
                                mediaPlayer = mp
                                isPlaying = true
                            } catch (_: Exception) {
                                errorMsg = "Unable to play WAV on device."
                            }
                        }
                    }
                ) {
                    Icon(if (isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle, contentDescription = "Play/Pause TTS", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
                }
            }

            Button(
                onClick = {
                    val f = wavFile ?: return@Button
                    scope.launch {
                        val (pid, ratio) = openAssetInNewProject(
                            context = context,
                            projectName = "TTS $voiceStyle",
                            audioUri = Uri.fromFile(f),
                            audioName = f.name,
                            audioDurationSecs = wavDurationSecs
                        )
                        onOpenProjectInEditor(pid, ratio, "Sound")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Insert Speech into Timeline", color = Color.White)
            }
        } else if (isGenerating) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 3.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Synthesizing WAV via Android TTS...", fontSize = 12.sp)
            }
        } else {
            Button(
                onClick = {
                    val clean = textPrompt.trim()
                    if (clean.isEmpty()) {
                        errorMsg = "Enter script text first."
                        return@Button
                    }
                    isGenerating = true
                    errorMsg = null
                    scope.launch {
                        val outDir = File(context.filesDir, "ai_assets").apply { mkdirs() }
                        val targetFile = File(outDir, "tts_${voiceStyle.lowercase()}_${System.currentTimeMillis()}.wav")
                        val ok = suspendCancellableCoroutine<Boolean> { cont ->
                            var engine: TextToSpeech? = null
                            engine = TextToSpeech(context) { status ->
                                if (status != TextToSpeech.SUCCESS) {
                                    if (cont.isActive) cont.resume(false)
                                    return@TextToSpeech
                                }
                                ttsEngine = engine
                                engine?.language = Locale.US
                                when (voiceStyle) {
                                    "Nova" -> { engine?.setPitch(1.12f); engine?.setSpeechRate(1.06f) }
                                    "Marcus" -> { engine?.setPitch(0.84f); engine?.setSpeechRate(0.95f) }
                                    else -> { engine?.setPitch(1.0f); engine?.setSpeechRate(1.0f) }
                                }
                                val uttId = UUID.randomUUID().toString()
                                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                    override fun onStart(utteranceId: String?) {}
                                    override fun onDone(utteranceId: String?) {
                                        if (cont.isActive) cont.resume(targetFile.exists() && targetFile.length() > 44L)
                                    }
                                    @Deprecated("Deprecated in Java")
                                    override fun onError(utteranceId: String?) {
                                        if (cont.isActive) cont.resume(false)
                                    }
                                })
                                engine?.synthesizeToFile(clean, null, targetFile, uttId)
                            }
                        }
                        isGenerating = false
                        if (ok) {
                            wavFile = targetFile
                            wavDurationSecs = withContext(Dispatchers.IO) {
                                ProjectPersistenceManager.validateAudioUri(context, Uri.fromFile(targetFile), targetFile.name).durationSecs.coerceAtLeast(1f)
                            }
                        } else {
                            errorMsg = "On-device TTS voice data is unavailable on this device."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Synthesize Audio Speech", color = Color.White)
            }
        }

        if (errorMsg != null) {
            Text(errorMsg!!, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
fun TextToPhotoLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var prompt by remember { mutableStateOf("A cosmic glowing nebula above neon waves") }
    var currentStyle by remember { mutableStateOf("Cyberpunk") }
    var generatedBmp by remember { mutableStateOf<Bitmap?>(null) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Art Seed Prompt") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontSize = 12.sp),
            shape = RoundedCornerShape(12.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("Cyberpunk", "Anime", "Surrealism", "Realistic").forEach { preset ->
                val isSel = currentStyle == preset
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { currentStyle = preset }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(preset, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (generatedBmp != null) {
            Image(
                bitmap = generatedBmp!!.asImageBitmap(),
                contentDescription = "Generated Art",
                modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Crop
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { saveBitmapToGalleryPng(context, generatedBmp!!, "Glowmation_Art") }
                            savedMsg = if (saved != null) "Saved to Pictures/Glowmation!" else "Could not save PNG."
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save PNG", fontSize = 11.sp)
                }
                Button(
                    onClick = {
                        scope.launch {
                            val uri = withContext(Dispatchers.IO) { writeInternalAssetPng(context, generatedBmp!!, "art") }
                            if (uri != null) {
                                val (pid, ratio) = openAssetInNewProject(
                                    context = context,
                                    projectName = "Art: ${prompt.take(18)}",
                                    ratio = "1:1",
                                    mainUri = uri,
                                    mainType = "Photo",
                                    mainName = "Generated Art ($currentStyle)"
                                )
                                onOpenProjectInEditor(pid, ratio, null)
                            }
                        }
                    },
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Use in Timeline", fontSize = 11.sp, color = Color.White)
                }
            }
        }

        Button(
            onClick = {
                scope.launch {
                    val bmp = withContext(Dispatchers.Default) { renderProceduralArtBitmap(prompt.ifBlank { "Glow" }, currentStyle) }
                    generatedBmp = bmp
                    savedMsg = "Rendered 960×960 $currentStyle canvas artwork."
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(if (generatedBmp == null) "Render Procedural Artwork" else "Regenerate Artwork", color = Color.White)
        }

        if (savedMsg != null) {
            Text(savedMsg!!, fontSize = 11.sp, color = Color(0xFF10B981), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun PhotoToVideoLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var selectedMotion by remember { mutableStateOf("Cinematic") }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedUri = uri
            pickedName = "photo.jpg"
            scope.launch {
                val resolvedName = withContext(Dispatchers.IO) {
                    ProjectPersistenceManager.getDisplayName(context, uri) ?: "photo.jpg"
                }
                if (pickedUri == uri) {
                    pickedName = resolvedName
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Pick a photo to animate with multi-keyframe motion curves inside the Editor timeline.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        OutlinedButton(
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(pickedName ?: "Choose Photo from Gallery")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("Fast Ramp", "Cinematic", "3D Bounce").forEach { style ->
                val isSel = selectedMotion == style
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { selectedMotion = style }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(style, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Button(
            onClick = {
                val uri = pickedUri ?: return@Button
                scope.launch {
                    val kfs = when (selectedMotion) {
                        "Fast Ramp" -> listOf(
                            CustomKeyframe(0f, "main", 0f, 0f, 1.0f, 0f),
                            CustomKeyframe(1.5f, "main", 0f, -20f, 1.38f, 3f),
                            CustomKeyframe(5.0f, "main", 0f, 0f, 1.05f, 0f)
                        )
                        "3D Bounce" -> listOf(
                            CustomKeyframe(0f, "main", -25f, 0f, 1.05f, -4f),
                            CustomKeyframe(2.5f, "main", 25f, -15f, 1.25f, 4f),
                            CustomKeyframe(5.0f, "main", 0f, 0f, 1.10f, 0f)
                        )
                        else -> listOf(
                            CustomKeyframe(0f, "main", 0f, 0f, 1.0f, 0f),
                            CustomKeyframe(5.0f, "main", 0f, -12f, 1.22f, 0f)
                        )
                    }
                    val (pid, ratio) = openAssetInNewProject(
                        context = context,
                        projectName = "Motion: ${pickedName ?: "Photo"}",
                        mainUri = uri,
                        mainType = "Photo",
                        mainName = pickedName ?: "Photo",
                        keyframes = kfs
                    )
                    onOpenProjectInEditor(pid, ratio, null)
                }
            },
            enabled = pickedUri != null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Create Keyframed Video Clip", color = Color.White)
        }
    }
}

@Composable
fun VoiceEnhancerLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pickedAudioUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var noiseReduce by remember { mutableStateOf(true) }
    var deReverb by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var enhancedWav by remember { mutableStateOf<File?>(null) }
    var enhancedDur by remember { mutableFloatStateOf(3f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val (validation, resolvedName) = withContext(Dispatchers.IO) {
                    val valRes = ProjectPersistenceManager.validateAudioUri(context, uri)
                    val name = if (valRes.isValid) {
                        ProjectPersistenceManager.getDisplayName(context, uri) ?: "audio"
                    } else null
                    valRes to name
                }
                if (validation.isValid) {
                    pickedAudioUri = uri
                    pickedName = resolvedName ?: "audio"
                    enhancedWav = null
                    errorMsg = null
                } else {
                    errorMsg = validation.errorMessage ?: "Invalid audio file."
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { audioPicker.launch(arrayOf("audio/*")) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(pickedName ?: "Select Audio File (MP3/WAV/M4A)")
        }

        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Noise Gate (-30dB)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Suppresses background hum & hiss in quiet gaps", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = noiseReduce, onCheckedChange = { if (!isProcessing) noiseReduce = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Vocal Clarity Filter + Normalize", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("High-pass rumble cut & dynamic peak leveling", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = deReverb, onCheckedChange = { if (!isProcessing) deReverb = it })
        }

        if (enhancedWav != null) {
            Text("Cleaned WAV written (${String.format(Locale.US, "%.1f", enhancedDur)}s)!", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981))
            Button(
                onClick = {
                    val f = enhancedWav ?: return@Button
                    scope.launch {
                        val (pid, ratio) = openAssetInNewProject(
                            context = context,
                            projectName = "Clean: ${pickedName ?: "Voice"}",
                            audioUri = Uri.fromFile(f),
                            audioName = f.name,
                            audioDurationSecs = enhancedDur
                        )
                        onOpenProjectInEditor(pid, ratio, "Sound")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Use Cleaned Audio in Timeline", color = Color.White)
            }
        } else if (isProcessing) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 3.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Decoding & normalizing PCM samples...", fontSize = 12.sp)
            }
        } else {
            Button(
                onClick = {
                    val uri = pickedAudioUri ?: return@Button
                    isProcessing = true
                    errorMsg = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            val decoded = decodeAudioToPcm(context, uri) ?: return@withContext null
                            val (samples, sr, ch) = decoded
                            val processed = enhancePcmSamples(samples, noiseReduce, deReverb)
                            val dir = File(context.filesDir, "ai_assets").apply { mkdirs() }
                            val outFile = File(dir, "cleaned_${System.currentTimeMillis()}.wav")
                            writeWav16MonoOrStereo(outFile, processed, sr, ch)
                            val dur = samples.size.toFloat() / (sr * ch).coerceAtLeast(1)
                            Pair(outFile, dur)
                        }
                        isProcessing = false
                        if (result != null) {
                            enhancedWav = result.first
                            enhancedDur = result.second
                        } else {
                            errorMsg = "Could not decode audio stream from selected file."
                        }
                    }
                },
                enabled = pickedAudioUri != null,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Clean Audio Now", color = Color.White)
            }
        }

        if (errorMsg != null) {
            Text(errorMsg!!, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
fun CaptionGeneratorLayout(onOpenProjectInEditor: (String, String, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var scriptInput by remember { mutableStateOf("Welcome to Glowmation.\nBuild layered edits with precision.\nExport crisp 60fps stories right from Android.") }
    var durationInput by remember { mutableStateOf("9") }
    var subtitleStyle by remember { mutableStateOf("TikTok Pop Bold") }
    val cues = remember(scriptInput, durationInput) {
        buildTimeSyncedCaptions(scriptInput, durationInput.toFloatOrNull() ?: 9f)
    }
    var exportedMsg by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = scriptInput,
            onValueChange = { scriptInput = it },
            label = { Text("Spoken Script (1 cue per sentence/line)") },
            modifier = Modifier.fillMaxWidth().height(92.dp),
            textStyle = TextStyle(fontSize = 11.sp),
            shape = RoundedCornerShape(12.dp)
        )

        OutlinedTextField(
            value = durationInput,
            onValueChange = { if (it.all { ch -> ch.isDigit() || ch == '.' }) durationInput = it },
            label = { Text("Total Audio Duration (seconds)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontSize = 12.sp),
            shape = RoundedCornerShape(12.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("TikTok Pop Bold", "Netflix Minimal", "Karaoke Wave").forEach { style ->
                val isSel = subtitleStyle == style
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, if (isSel) MaterialTheme.colorScheme.secondary else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { subtitleStyle = style }
                        .padding(6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(style.substringBefore(" "), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (cues.isNotEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black).padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    cues.take(3).forEach { cue ->
                        Text(
                            text = "[${String.format(Locale.US, "%.1f", cue.startSecs)}s] ${cue.text}",
                            color = Color(0xFFFBBF24),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    if (cues.size > 3) {
                        Text("+ ${cues.size - 3} more timed cues", color = Color.LightGray, fontSize = 9.sp)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    val cuesSnapshot = cues.toList()
                    scope.launch {
                        val fileName = withContext(Dispatchers.IO) {
                            val srtText = formatCuesAsSrt(cuesSnapshot)
                            val dir = File(context.filesDir, "ai_assets").apply { mkdirs() }
                            val srtFile = File(dir, "captions_${System.currentTimeMillis()}.srt")
                            srtFile.writeText(srtText)
                            srtFile.name
                        }
                        exportedMsg = "Saved ${cuesSnapshot.size} cues to $fileName"
                    }
                },
                enabled = cues.isNotEmpty(),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Export .SRT", fontSize = 11.sp)
            }
            Button(
                onClick = {
                    scope.launch {
                        val (pid, ratio) = openAssetInNewProject(
                            context = context,
                            projectName = "Captions (${subtitleStyle.substringBefore(" ")})",
                            cues = cues
                        )
                        onOpenProjectInEditor(pid, ratio, "Text")
                    }
                },
                enabled = cues.isNotEmpty(),
                modifier = Modifier.weight(1.2f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Insert ${cues.size} Cues", fontSize = 11.sp, color = Color.White)
            }
        }

        if (exportedMsg != null) {
            Text(exportedMsg!!, fontSize = 10.sp, color = Color(0xFF10B981))
        }
    }
}
