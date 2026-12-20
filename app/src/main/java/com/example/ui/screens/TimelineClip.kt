package com.example.ui.screens

import android.net.Uri
import androidx.compose.ui.graphics.Color
import java.util.UUID

enum class ClipLockState {
    UNLOCKED,
    POSITION_LOCKED, // Click 1: cannot move/drag position
    CANVAS_LOCKED    // Click 2: cannot edit/drag in canvas or timeline
}

data class CutoutPromptPoint(
    val id: String = UUID.randomUUID().toString(),
    val objectId: Int = 1,
    val normX: Float,
    val normY: Float,
    val isPositive: Boolean = true,
    val frameTimeSecs: Float? = null
)

/**
 * Represents an independent clip slice on a timeline track.
 * Supports independent selection, moving (drag along timeline), trimming, deleting, and splitting.
 */
data class TimelineClip(
    val id: String = UUID.randomUUID().toString(),
    val mediaIdentity: String = UUID.randomUUID().toString(),
    var trackType: String, // "main", "audio", "overlay", "text", "null_layer", "effect"
    var name: String,
    var startSecs: Float = 0f,
    var durationSecs: Float = 5f,
    var sourceOffsetSecs: Float = 0f,
    var uri: Uri? = null,
    var mediaType: String = "Video", // "Video", "Photo", "Audio", "Text", "Effect"
    var textContent: String = "",
    var colorAccent: Color = Color(0xFF6366F1),
    var volume: Float = 1.0f,
    var speed: Float = 1.0f,
    var speedMultiplier: Float = 1.0f,
    var posX: Float = 0f,
    var posY: Float = 0f,
    var scale: Float = 1.0f,
    var rotation: Float = 0f,
    var opacity: Float = 1.0f,
    var originalDurationSecs: Float = 0f,
    var audioAmplitudes: FloatArray? = null,
    var lockState: ClipLockState = ClipLockState.UNLOCKED,
    var cropLeft: Float = 0f,
    var cropTop: Float = 0f,
    var cropRight: Float = 100f,
    var cropBottom: Float = 100f,
    var isCircleCrop: Boolean = false,
    var circleCenterX: Float = 0.5f,
    var circleCenterY: Float = 0.5f,
    var circleSizePct: Float = 80f,
    var isFlippedH: Boolean = false,
    var isFlippedV: Boolean = false,
    var pitch: Float = 1.0f,
    var voiceFilter: String = "None",
    var isMuted: Boolean = false,
    var fadeDurationSecs: Float = 0f,
    var laneIndex: Int = 0,
    var effectName: String = "None",
    var effectIntensity: Float = 70f,
    var targetLayerIds: List<String> = emptyList(), // List of layer types or clip IDs affected by this effect
    var appliedFilter: String = "None",
    var filterIntensity: Float = 80f,
    var colorBrightness: Float = 0f,
    var imageSharpness: Float = 0f,
    var maskShape: String = "None",
    var maskSize: Float = 100f,
    var maskRotation: Float = 0f,
    var maskFeather: Float = 0f,
    var isMaskInverted: Boolean = false,
    var isShakeEffectEnabled: Boolean = false,
    var shakeIntensity: Float = 50f,
    var shakeSpeed: Float = 30f,
    var blurEffectAmount: Float = 0f,
    var chromaKeyEnabled: Boolean = false,
    var chromaKeyColor: String = "Green",
    var chromaCustomColor: Color = Color(0xFF10B981),
    var chromaKeyThreshold: Float = 35f,
    var chromaKeyFeather: Float = 15f,
    var chromaKeySpill: Float = 20f,
    var aiCutoutEnabled: Boolean = false,
    var aiCutoutFeather: Float = 0f,
    var aiCutoutObjectAdjust: Float = 50f,
    var aiCutoutTargetMode: String = "Object", // "Object", "Body", "Custom"
    var aiCutoutActionMode: String = "KEEP_OBJECT", // "KEEP_OBJECT", "REMOVE_OBJECT"
    var aiCutoutEngine: String = "SAM_3_1", // "SAM_3_1", "MEDIAPIPE"
    var aiCutoutAnchorX: Float = 0.5f,
    var aiCutoutAnchorY: Float = 0.5f,
    var aiCutoutCustomPoints: List<CutoutPromptPoint> = emptyList(),
    var blendMode: String = "Normal",
    var textFontStyle: String = "SansSerif",
    var isHidden: Boolean = false,
    var colorAdjust: com.example.utils.ColorAdjustParams = com.example.utils.ColorAdjustParams()
)

/**
 * Generates natural, standard multi-part split naming:
 * Example:
 *  "VIDEO" -> ("VIDEO 1", "VIDEO 2")
 *  "VIDEO 2" -> ("VIDEO 2A", "VIDEO 2B")
 *  "VIDEO 2A" -> ("VIDEO 2A-1", "VIDEO 2A-2")
 *  "VIDEO 2A-1" -> ("VIDEO 2A-1A", "VIDEO 2A-1B")
 *  "AUDIO" -> ("AUDIO 1", "AUDIO 2")
 *  "OVERLAY" -> ("OVERLAY 1", "OVERLAY 2")
 */
fun generateSplitNames(name: String): Pair<String, String> {
    val cleanName = name
        .replace("🎬 ", "")
        .replace("🎵 ", "")
        .replace("🖼️ ", "")
        .replace("💬 ", "")
        .replace("✨ ", "")
        .trim()

    // Pattern 1: ends with letter e.g. "VIDEO 2A" -> ("VIDEO 2A-1", "VIDEO 2A-2")
    val letterEndMatch = Regex("""^(.*?\s+\d+)([A-Z])$""").find(cleanName)
    if (letterEndMatch != null) {
        val base = cleanName
        return Pair("$base-1", "$base-2")
    }

    // Pattern 2: ends with sub-dash e.g. "VIDEO 2A-1" -> ("VIDEO 2A-1A", "VIDEO 2A-1B")
    val subDashMatch = Regex("""^(.*?-\d+)$""").find(cleanName)
    if (subDashMatch != null) {
        val base = cleanName
        return Pair("${base}A", "${base}B")
    }

    // Pattern 3: ends with number e.g. "VIDEO 2" or "VIDEO 1" or "Clip 3"
    val numberEndMatch = Regex("""^(.*?)(\s+)(\d+)$""").find(cleanName)
    if (numberEndMatch != null) {
        val prefix = numberEndMatch.groupValues[1]
        val num = numberEndMatch.groupValues[3].toIntOrNull() ?: 1
        if (num == 1 && !cleanName.contains("A") && !cleanName.contains("-")) {
            return Pair("$prefix 1", "$prefix 2")
        } else {
            return Pair("${cleanName}A", "${cleanName}B")
        }
    }

    // Default: e.g. "VIDEO", "Sound", "my_video.mp4"
    val base = cleanName.substringBeforeLast(".")
    return Pair("$base 1", "$base 2")
}
