package com.example.utils

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class HslColorBand(
    val label: String,
    val centerHueDeg: Float,
    val halfWidthDeg: Float,
    val swatchArgb: Long
) {
    RED("Red", 0f, 26f, 0xFFEF4444L),
    ORANGE("Orange", 30f, 24f, 0xFFF97316L),
    YELLOW("Yellow", 60f, 24f, 0xFFEAB308L),
    GREEN("Green", 120f, 45f, 0xFF22C55EL),
    CYAN("Cyan", 180f, 32f, 0xFF06B6D4L),
    BLUE("Blue", 235f, 38f, 0xFF3B82F6L),
    PURPLE("Purple", 292f, 40f, 0xFFA855F7L)
}

data class HslBandAdjustment(
    val hue: Float = 0f,        // -50f..+50f
    val saturation: Float = 0f, // -50f..+50f
    val luminance: Float = 0f   // -50f..+50f
) {
    fun isNeutral(): Boolean = abs(hue) < 0.1f && abs(saturation) < 0.1f && abs(luminance) < 0.1f
}

data class CurvePoint(
    val x: Float,
    val y: Float
)

data class CurveChannelData(
    val rgb: List<CurvePoint> = defaultCurvePoints(),
    val red: List<CurvePoint> = defaultCurvePoints(),
    val green: List<CurvePoint> = defaultCurvePoints(),
    val blue: List<CurvePoint> = defaultCurvePoints()
) {
    fun isNeutral(): Boolean =
        isChannelNeutral(rgb) && isChannelNeutral(red) && isChannelNeutral(green) && isChannelNeutral(blue)

    fun pointsFor(channel: String): List<CurvePoint> = when (channel.uppercase()) {
        "RED", "R" -> red
        "GREEN", "G" -> green
        "BLUE", "B" -> blue
        else -> rgb
    }

    fun withChannel(channel: String, points: List<CurvePoint>): CurveChannelData = when (channel.uppercase()) {
        "RED", "R" -> copy(red = points)
        "GREEN", "G" -> copy(green = points)
        "BLUE", "B" -> copy(blue = points)
        else -> copy(rgb = points)
    }

    companion object {
        fun defaultCurvePoints(): List<CurvePoint> = listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.5f, 0.5f),
            CurvePoint(1f, 1f)
        )

        fun isChannelNeutral(points: List<CurvePoint>): Boolean {
            if (points.isEmpty()) return true
            return points.all { abs(it.x - it.y) < 0.008f }
        }
    }
}

data class ColorWheelZone(
    val tintX: Float = 0f,     // -1f..1f (cos of hue * radius)
    val tintY: Float = 0f,     // -1f..1f (sin of hue * radius)
    val luminance: Float = 0f  // -50f..+50f
) {
    fun isNeutral(): Boolean = abs(tintX) < 0.01f && abs(tintY) < 0.01f && abs(luminance) < 0.1f
}

data class ColorWheelsData(
    val shadows: ColorWheelZone = ColorWheelZone(),
    val midtones: ColorWheelZone = ColorWheelZone(),
    val highlights: ColorWheelZone = ColorWheelZone()
) {
    fun isNeutral(): Boolean = shadows.isNeutral() && midtones.isNeutral() && highlights.isNeutral()
}

data class ColorAdjustParams(
    val brightness: Float = 0f,   // -50..+50 (uniform pixel lift/darken)
    val contrast: Float = 0f,     // -50..+50
    val saturation: Float = 0f,   // -50..+50
    val exposure: Float = 0f,     // -50..+50 (EV-style gain)
    val temperature: Float = 0f,  // -50..+50 (cool..warm)
    val highlights: Float = 0f,   // -50..+50
    val shadows: Float = 0f,      // -50..+50
    val sharpen: Float = 0f,      // 0..100
    val clarity: Float = 0f,      // -50..+50
    val fade: Float = 0f,         // 0..100
    val grain: Float = 0f,        // 0..100 (Particles / Grain)
    val hdr: Float = 0f,          // 0..100 (Dual-scale HDR local micro-contrast / 4K detail)
    val bloom: Float = 0f,        // 0..100 (Highlight Bloom / Soft White Glow)
    val blur: Float = 0f,         // 0..100 (Soft Blur / Dreamy softness)
    val rgbShift: Float = 0f,     // 0..100 (Blue -> Emerald/Teal RGB channel shift)
    val rgbCyan: Float = 0f,      // 0..100 (0 = emerald-teal CC2, 45+ = dark cyan-teal CC3)
    val bloomWarmth: Float = 0f,  // 0..100 (0 = crisp white glow, 75+ = warm cream glow)
    val hsl: Map<HslColorBand, HslBandAdjustment> = emptyMap(),
    val curves: CurveChannelData = CurveChannelData(),
    val colorWheels: ColorWheelsData = ColorWheelsData()
) {
    fun isNeutral(): Boolean {
        return abs(brightness) < 0.1f &&
            abs(contrast) < 0.1f &&
            abs(saturation) < 0.1f &&
            abs(exposure) < 0.1f &&
            abs(temperature) < 0.1f &&
            abs(highlights) < 0.1f &&
            abs(shadows) < 0.1f &&
            abs(sharpen) < 0.1f &&
            abs(clarity) < 0.1f &&
            abs(fade) < 0.1f &&
            abs(grain) < 0.1f &&
            hdr < 0.1f &&
            bloom < 0.1f &&
            blur < 0.1f &&
            rgbShift < 0.1f &&
            hsl.values.all { it.isNeutral() } &&
            curves.isNeutral() &&
            colorWheels.isNeutral()
    }

    fun needsAdvancedPixelPass(): Boolean {
        return abs(highlights) >= 0.2f ||
            abs(shadows) >= 0.2f ||
            sharpen >= 0.2f ||
            abs(clarity) >= 0.2f ||
            grain >= 0.2f ||
            hdr >= 0.2f ||
            bloom >= 0.2f ||
            blur >= 0.2f ||
            rgbShift >= 0.2f ||
            hsl.values.any { !it.isNeutral() } ||
            !curves.isNeutral() ||
            !colorWheels.isNeutral()
    }

    fun signatureKey(): String {
        val sb = StringBuilder(112)
        sb.append(brightness.roundToInt()).append('_')
            .append(contrast.roundToInt()).append('_')
            .append(saturation.roundToInt()).append('_')
            .append(exposure.roundToInt()).append('_')
            .append(temperature.roundToInt()).append('_')
            .append(highlights.roundToInt()).append('_')
            .append(shadows.roundToInt()).append('_')
            .append(sharpen.roundToInt()).append('_')
            .append(clarity.roundToInt()).append('_')
            .append(fade.roundToInt()).append('_')
            .append(grain.roundToInt()).append('_')
            .append(hdr.roundToInt()).append('_')
            .append(bloom.roundToInt()).append('_')
            .append(blur.roundToInt()).append('_')
            .append(rgbShift.roundToInt()).append('_')
            .append(rgbCyan.roundToInt()).append('_')
            .append(bloomWarmth.roundToInt())
        if (hsl.values.any { !it.isNeutral() }) {
            sb.append("|hsl:")
            HslColorBand.entries.forEach { b ->
                val v = hsl[b]
                if (v != null && !v.isNeutral()) {
                    sb.append(b.ordinal).append(':').append(v.hue.roundToInt())
                        .append(',').append(v.saturation.roundToInt())
                        .append(',').append(v.luminance.roundToInt()).append(';')
                }
            }
        }
        if (!curves.isNeutral()) {
            sb.append("|crv:").append(curves.hashCode())
        }
        if (!colorWheels.isNeutral()) {
            sb.append("|whl:").append(colorWheels.hashCode())
        }
        return sb.toString()
    }
}

/**
 * Calibrated one-tap Adjustment looks matched directly against the user's reference frames:
 * - CC 1 ("ONLY HDR"): bright HDR micro-contrast + crisp hair/fabric detail + white highlight bloom + vivid blue preserved
 * - CC 2 ("HDR + RGB"): CC 1 HDR & white bloom + RGB channel shift turning blue background into emerald-teal
 * - CC 3 ("HDR + RGB + COLOR"): crisp HDR + softer warm cream bloom + dark cyan-teal shadows + warm peachy skin grade
 * - HDR ("4K Detail"): clean dual-scale HDR local contrast + strong edge sharpen + balanced tonal lift with zero haze
 */
enum class AdjustmentLookPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val baseParams: ColorAdjustParams
) {
    CC1(
        id = "CC 1",
        label = "CC 1",
        subtitle = "ONLY HDR",
        baseParams = ColorAdjustParams(
            exposure = 7f,
            contrast = 3f,
            saturation = 6f,
            highlights = 10f,
            shadows = 3f,
            sharpen = 32f,
            hdr = 34f,
            bloom = 56f,
            bloomWarmth = 0f
        )
    ),
    CC2(
        id = "CC 2",
        label = "CC 2",
        subtitle = "HDR + RGB",
        baseParams = ColorAdjustParams(
            exposure = 7f,
            contrast = 4f,
            saturation = -10f,
            highlights = 10f,
            shadows = 3f,
            sharpen = 30f,
            hdr = 32f,
            bloom = 56f,
            bloomWarmth = 0f,
            rgbShift = 100f,
            rgbCyan = 0f,
            colorWheels = ColorWheelsData(
                shadows = ColorWheelZone(tintX = -0.09f, tintY = 0.08f, luminance = 0f)
            )
        )
    ),
    CC3(
        id = "CC 3",
        label = "CC 3",
        subtitle = "HDR + RGB + COLOR",
        baseParams = ColorAdjustParams(
            exposure = 4f,
            contrast = 2f,
            saturation = 4f,
            temperature = 8f,
            highlights = 4f,
            shadows = 1f,
            sharpen = 28f,
            hdr = 30f,
            bloom = 28f,
            bloomWarmth = 75f,
            rgbShift = 100f,
            rgbCyan = 45f,
            hsl = mapOf(
                HslColorBand.ORANGE to HslBandAdjustment(hue = -4f, saturation = 20f, luminance = 5f),
                HslColorBand.RED to HslBandAdjustment(hue = 2f, saturation = 10f, luminance = 2f)
            ),
            colorWheels = ColorWheelsData(
                shadows = ColorWheelZone(tintX = -0.14f, tintY = 0.12f, luminance = 0f),
                highlights = ColorWheelZone(tintX = 0.16f, tintY = -0.06f, luminance = 0f)
            )
        )
    ),
    HDR(
        id = "HDR",
        label = "HDR",
        subtitle = "4K DETAIL",
        baseParams = ColorAdjustParams(
            exposure = 10f,
            contrast = 2f,
            saturation = 7f,
            highlights = 6f,
            shadows = 6f,
            sharpen = 54f,
            hdr = 52f,
            bloom = 0f,
            clarity = 10f
        )
    );

    companion object {
        fun fromId(id: String?): AdjustmentLookPreset? =
            entries.find { it.id.equals(id, ignoreCase = true) }
    }
}

object ColorAdjustmentEngine {

    /**
     * Combines a clip's local adjustments with one or more active stacked Adjustment Layers.
     */
    fun combineAdjustments(
        base: ColorAdjustParams,
        stackedLayers: List<ColorAdjustParams>
    ): ColorAdjustParams {
        if (stackedLayers.isEmpty()) return base
        var acc = base
        for (layer in stackedLayers) {
            if (layer.isNeutral()) continue
            val mergedHsl = mutableMapOf<HslColorBand, HslBandAdjustment>()
            for (band in HslColorBand.entries) {
                val a = acc.hsl[band] ?: HslBandAdjustment()
                val b = layer.hsl[band] ?: HslBandAdjustment()
                val combined = HslBandAdjustment(
                    hue = (a.hue + b.hue).coerceIn(-50f, 50f),
                    saturation = (a.saturation + b.saturation).coerceIn(-50f, 50f),
                    luminance = (a.luminance + b.luminance).coerceIn(-50f, 50f)
                )
                if (!combined.isNeutral()) mergedHsl[band] = combined
            }
            acc = ColorAdjustParams(
                brightness = (acc.brightness + layer.brightness).coerceIn(-50f, 50f),
                contrast = (acc.contrast + layer.contrast).coerceIn(-50f, 50f),
                saturation = (acc.saturation + layer.saturation).coerceIn(-50f, 50f),
                exposure = (acc.exposure + layer.exposure).coerceIn(-50f, 50f),
                temperature = (acc.temperature + layer.temperature).coerceIn(-50f, 50f),
                highlights = (acc.highlights + layer.highlights).coerceIn(-50f, 50f),
                shadows = (acc.shadows + layer.shadows).coerceIn(-50f, 50f),
                sharpen = (acc.sharpen + layer.sharpen).coerceIn(0f, 100f),
                clarity = (acc.clarity + layer.clarity).coerceIn(-50f, 50f),
                fade = (acc.fade + layer.fade).coerceIn(0f, 100f),
                grain = (acc.grain + layer.grain).coerceIn(0f, 100f),
                hdr = (acc.hdr + layer.hdr).coerceIn(0f, 100f),
                bloom = (acc.bloom + layer.bloom).coerceIn(0f, 100f),
                blur = (acc.blur + layer.blur).coerceIn(0f, 100f),
                rgbShift = (acc.rgbShift + layer.rgbShift).coerceIn(0f, 100f),
                rgbCyan = if (layer.rgbShift > 0.1f) layer.rgbCyan.coerceIn(0f, 100f) else acc.rgbCyan,
                bloomWarmth = if (layer.bloom > 0.1f) layer.bloomWarmth.coerceIn(0f, 100f) else acc.bloomWarmth,
                hsl = mergedHsl,
                curves = when {
                    layer.curves.isNeutral() -> acc.curves
                    acc.curves.isNeutral() -> layer.curves
                    else -> mergeCurves(acc.curves, layer.curves)
                },
                colorWheels = ColorWheelsData(
                    shadows = mergeWheelZone(acc.colorWheels.shadows, layer.colorWheels.shadows),
                    midtones = mergeWheelZone(acc.colorWheels.midtones, layer.colorWheels.midtones),
                    highlights = mergeWheelZone(acc.colorWheels.highlights, layer.colorWheels.highlights)
                )
            )
        }
        return acc
    }

    private fun mergeWheelZone(a: ColorWheelZone, b: ColorWheelZone): ColorWheelZone {
        val tx = a.tintX + b.tintX
        val ty = a.tintY + b.tintY
        val mag = hypot(tx, ty)
        val scale = if (mag > 1f) 1f / mag else 1f
        return ColorWheelZone(
            tintX = tx * scale,
            tintY = ty * scale,
            luminance = (a.luminance + b.luminance).coerceIn(-50f, 50f)
        )
    }

    private fun mergeCurves(a: CurveChannelData, b: CurveChannelData): CurveChannelData {
        return CurveChannelData(
            rgb = composeCurvePoints(a.rgb, b.rgb),
            red = composeCurvePoints(a.red, b.red),
            green = composeCurvePoints(a.green, b.green),
            blue = composeCurvePoints(a.blue, b.blue)
        )
    }

    private fun composeCurvePoints(first: List<CurvePoint>, second: List<CurvePoint>): List<CurvePoint> {
        val lutA = buildCurveLut(first)
        val lutB = buildCurveLut(second)
        return listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { x ->
            val idxA = (x * 255f).roundToInt().coerceIn(0, 255)
            val yA = lutA[idxA]
            val idxB = (yA * 255f).roundToInt().coerceIn(0, 255)
            CurvePoint(x, lutB[idxB].coerceIn(0f, 1f))
        }
    }

    /**
     * Builds a 4x5 hardware ColorMatrix for fast basic grading on TextureView / Compose Image:
     * - Brightness (-50..+50): uniform offset added to R, G, B equally
     * - Exposure (-50..+50): EV gain multiplier (preserves black 0 while lifting mids/highs)
     * - Contrast (-50..+50): centered around 127.5
     * - Saturation (-50..+50): Rec.709 luma preserving
     * - Temperature (-50..+50): warm/cool white balance scaling R vs B
     * - Fade (0..100): lifts black floor + compresses top slightly
     */
    fun buildFastColorMatrix(params: ColorAdjustParams): ColorMatrix {
        val result = ColorMatrix()

        // 1. Exposure EV gain (multiplicative, preserves blacks)
        if (abs(params.exposure) >= 0.1f) {
            val evGain = 2f.pow((params.exposure / 50f) * 1.45f)
            result.postConcat(ColorMatrix(floatArrayOf(
                evGain, 0f, 0f, 0f, 0f,
                0f, evGain, 0f, 0f, 0f,
                0f, 0f, evGain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        // 2. Uniform Brightness offset (-50..+50 lifts/darkens blacks, midtones & highlights equally)
        if (abs(params.brightness) >= 0.1f) {
            val lift = (params.brightness / 50f) * 72f
            result.postConcat(ColorMatrix(floatArrayOf(
                1f, 0f, 0f, 0f, lift,
                0f, 1f, 0f, 0f, lift,
                0f, 0f, 1f, 0f, lift,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        // 3. Contrast (-50..+50)
        if (abs(params.contrast) >= 0.1f) {
            val normC = (params.contrast / 50f).coerceIn(-1f, 1f)
            val cScale = if (normC >= 0f) 1f + normC * 1.15f else 1f + normC * 0.65f
            val cShift = 127.5f * (1f - cScale)
            result.postConcat(ColorMatrix(floatArrayOf(
                cScale, 0f, 0f, 0f, cShift,
                0f, cScale, 0f, 0f, cShift,
                0f, 0f, cScale, 0f, cShift,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        // 4. Temperature (-50..+50)
        if (abs(params.temperature) >= 0.1f) {
            val t = (params.temperature / 50f).coerceIn(-1f, 1f)
            val rGain = (1f + t * 0.24f).coerceIn(0.65f, 1.35f)
            val gGain = (1f + t * 0.03f).coerceIn(0.92f, 1.08f)
            val bGain = (1f - t * 0.24f).coerceIn(0.65f, 1.35f)
            result.postConcat(ColorMatrix(floatArrayOf(
                rGain, 0f, 0f, 0f, 0f,
                0f, gGain, 0f, 0f, 0f,
                0f, 0f, bGain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        // 5. Saturation (-50..+50)
        if (abs(params.saturation) >= 0.1f) {
            val normS = (params.saturation / 50f).coerceIn(-1f, 1f)
            val satVal = if (normS >= 0f) 1f + normS * 1.15f else (1f + normS).coerceAtLeast(0f)
            val satMatrix = ColorMatrix().apply { setSaturation(satVal) }
            result.postConcat(satMatrix)
        }

        // 6. Fade (0..100)
        if (params.fade >= 0.1f) {
            val f = (params.fade / 100f).coerceIn(0f, 1f)
            val lift = f * 48f
            val compress = 1f - f * 0.18f
            result.postConcat(ColorMatrix(floatArrayOf(
                compress, 0f, 0f, 0f, lift,
                0f, compress, 0f, 0f, lift,
                0f, 0f, compress, 0f, lift,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        return result
    }

    /**
     * Applies full CapCut-grade pixel adjustments (basic + highlights/shadows + wheels + HSL +
     * curves + clarity + sharpen + particles/grain) onto a Bitmap, returning a new ARGB_8888 Bitmap.
     */
    fun applyAdjustmentsToBitmap(
        source: Bitmap,
        params: ColorAdjustParams,
        frameSeed: Int = 0
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0 || params.isNeutral()) {
            return source
        }
        val w = source.width
        val h = source.height
        val total = w * h
        val pixels = IntArray(total)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val evGain = if (abs(params.exposure) >= 0.1f) 2f.pow((params.exposure / 50f) * 1.45f) else 1f
        val brightnessLift = (params.brightness / 50f) * 72f / 255f
        val normC = (params.contrast / 50f).coerceIn(-1f, 1f)
        val cScale = if (normC >= 0f) 1f + normC * 1.15f else 1f + normC * 0.65f
        val tNorm = (params.temperature / 50f).coerceIn(-1f, 1f)
        val tempR = 1f + tNorm * 0.24f
        val tempG = 1f + tNorm * 0.03f
        val tempB = 1f - tNorm * 0.24f
        val normS = (params.saturation / 50f).coerceIn(-1f, 1f)
        val satFactor = if (normS >= 0f) 1f + normS * 1.15f else (1f + normS).coerceAtLeast(0f)
        val fadeNorm = (params.fade / 100f).coerceIn(0f, 1f)
        val fadeLift = fadeNorm * (48f / 255f)
        val fadeScale = 1f - fadeNorm * 0.18f
        val highlightsAmt = (params.highlights / 50f).coerceIn(-1f, 1f) * 0.36f
        val shadowsAmt = (params.shadows / 50f).coerceIn(-1f, 1f) * 0.38f
        val rgbShiftAmt = (params.rgbShift / 100f).coerceIn(0f, 1f)
        val rgbCyanNorm = (params.rgbCyan / 100f).coerceIn(0f, 1f)

        val hasHsl = params.hsl.values.any { !it.isNeutral() }
        val hasCurves = !params.curves.isNeutral()
        val hasWheels = !params.colorWheels.isNeutral()

        val rgbLut = if (hasCurves) buildCurveLut(params.curves.rgb) else null
        val rLut = if (hasCurves) buildCurveLut(params.curves.red) else null
        val gLut = if (hasCurves) buildCurveLut(params.curves.green) else null
        val bLut = if (hasCurves) buildCurveLut(params.curves.blue) else null

        val shTint = wheelTintRgb(params.colorWheels.shadows)
        val midTint = wheelTintRgb(params.colorWheels.midtones)
        val hiTint = wheelTintRgb(params.colorWheels.highlights)
        val shLum = params.colorWheels.shadows.luminance / 50f * 0.20f
        val midLum = params.colorWheels.midtones.luminance / 50f * 0.20f
        val hiLum = params.colorWheels.highlights.luminance / 50f * 0.20f

        val hslArray = if (hasHsl) {
            Array(HslColorBand.entries.size) { idx ->
                params.hsl[HslColorBand.entries[idx]] ?: HslBandAdjustment()
            }
        } else null

        // Pass 1: Per-pixel tone, color, wheels, HSL & curves
        for (i in 0 until total) {
            val px = pixels[i]
            val a = (px ushr 24) and 0xFF
            if (a == 0) continue

            var r = ((px ushr 16) and 0xFF) / 255f
            var g = ((px ushr 8) and 0xFF) / 255f
            var b = (px and 0xFF) / 255f

            // Exposure (highlight rolloff)
            if (evGain != 1f) {
                r = (r * evGain).coerceIn(0f, 1.35f)
                g = (g * evGain).coerceIn(0f, 1.35f)
                b = (b * evGain).coerceIn(0f, 1.35f)
                if (r > 1f) r = 1f - 0.12f * (1.35f - r) / 0.35f + 0.12f * (r - 1f)
                r = r.coerceIn(0f, 1f)
                g = g.coerceIn(0f, 1f)
                b = b.coerceIn(0f, 1f)
            }

            // Brightness (uniform offset)
            if (brightnessLift != 0f) {
                r = (r + brightnessLift).coerceIn(0f, 1f)
                g = (g + brightnessLift).coerceIn(0f, 1f)
                b = (b + brightnessLift).coerceIn(0f, 1f)
            }

            // Contrast
            if (cScale != 1f) {
                r = ((r - 0.5f) * cScale + 0.5f).coerceIn(0f, 1f)
                g = ((g - 0.5f) * cScale + 0.5f).coerceIn(0f, 1f)
                b = ((b - 0.5f) * cScale + 0.5f).coerceIn(0f, 1f)
            }

            // Shadows & Highlights recovery
            if (shadowsAmt != 0f || highlightsAmt != 0f) {
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shW = (1f - luma) * (1f - luma)
                val hiW = luma * luma
                val delta = shadowsAmt * shW + highlightsAmt * hiW
                r = (r + delta).coerceIn(0f, 1f)
                g = (g + delta).coerceIn(0f, 1f)
                b = (b + delta).coerceIn(0f, 1f)
            }

            // Temperature
            if (tNorm != 0f) {
                r = (r * tempR).coerceIn(0f, 1f)
                g = (g * tempG).coerceIn(0f, 1f)
                b = (b * tempB).coerceIn(0f, 1f)
            }

            // Color Wheels (Shadows / Midtones / Highlights)
            if (hasWheels) {
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val wSh = (1f - luma) * (1f - luma)
                val wMid = 4f * luma * (1f - luma)
                val wHi = luma * luma
                val dr = shTint[0] * wSh + midTint[0] * wMid + hiTint[0] * wHi + shLum * wSh + midLum * wMid + hiLum * wHi
                val dg = shTint[1] * wSh + midTint[1] * wMid + hiTint[1] * wHi + shLum * wSh + midLum * wMid + hiLum * wHi
                val db = shTint[2] * wSh + midTint[2] * wMid + hiTint[2] * wHi + shLum * wSh + midLum * wMid + hiLum * wHi
                r = (r + dr).coerceIn(0f, 1f)
                g = (g + dg).coerceIn(0f, 1f)
                b = (b + db).coerceIn(0f, 1f)
            }

            // RGB Blue -> Emerald / Teal Channel Shift (used by CC 2 & CC 3)
            if (rgbShiftAmt > 0.004f) {
                val blueExcess = ((b - max(r, g * 0.85f)) * 1.45f).coerceIn(0f, 1f)
                if (blueExcess > 0.01f) {
                    val amt = blueExcess * rgbShiftAmt
                    val gAdd = 0.045f - 0.025f * rgbCyanNorm
                    val bKeep = 0.145f + 0.035f * rgbCyanNorm
                    val newR = r * (1f - 0.35f * amt)
                    val newG = g * (1f - 0.12f * amt) + b * (gAdd * amt)
                    val newB = b * (1f - (1f - bKeep) * amt)
                    r = newR.coerceIn(0f, 1f)
                    g = newG.coerceIn(0f, 1f)
                    b = newB.coerceIn(0f, 1f)
                }
            }

            // Saturation
            if (satFactor != 1f) {
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                r = (luma + (r - luma) * satFactor).coerceIn(0f, 1f)
                g = (luma + (g - luma) * satFactor).coerceIn(0f, 1f)
                b = (luma + (b - luma) * satFactor).coerceIn(0f, 1f)
            }

            // HSL Selective Color
            if (hslArray != null) {
                val applied = applyHslToPixel(r, g, b, hslArray)
                r = applied[0]
                g = applied[1]
                b = applied[2]
            }

            // Curves (RGB then R/G/B)
            if (rgbLut != null && rLut != null && gLut != null && bLut != null) {
                val r1 = rgbLut[(r * 255f).roundToInt().coerceIn(0, 255)]
                val g1 = rgbLut[(g * 255f).roundToInt().coerceIn(0, 255)]
                val b1 = rgbLut[(b * 255f).roundToInt().coerceIn(0, 255)]
                r = rLut[(r1 * 255f).roundToInt().coerceIn(0, 255)]
                g = gLut[(g1 * 255f).roundToInt().coerceIn(0, 255)]
                b = bLut[(b1 * 255f).roundToInt().coerceIn(0, 255)]
            }

            // Fade
            if (fadeNorm > 0f) {
                r = (r * fadeScale + fadeLift).coerceIn(0f, 1f)
                g = (g * fadeScale + fadeLift).coerceIn(0f, 1f)
                b = (b * fadeScale + fadeLift).coerceIn(0f, 1f)
            }

            val rInt = (r * 255f).roundToInt().coerceIn(0, 255)
            val gInt = (g * 255f).roundToInt().coerceIn(0, 255)
            val bInt = (b * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }

        // Pass 2: Dual-scale HDR local micro-contrast + Clarity + Fine Edge Sharpen
        val hdrAmt = (params.hdr / 100f).coerceIn(0f, 1f) * 1.35f
        val sharpenAmt = (params.sharpen / 100f).coerceIn(0f, 1f) * 1.4f
        val clarityAmt = (params.clarity / 50f).coerceIn(-1f, 1f) * 0.85f
        if ((hdrAmt >= 0.01f || sharpenAmt >= 0.01f || abs(clarityAmt) >= 0.01f) && w >= 3 && h >= 3) {
            val copy = pixels.copyOf()
            val hdrBlur = if (hdrAmt >= 0.01f) {
                val hdrRadius = max(2, (min(w, h) * 0.008f).roundToInt()).coerceAtMost(8)
                separableBoxBlurArgb(copy, w, h, hdrRadius)
            } else null

            for (y in 0 until h) {
                val rowOff = y * w
                val isBorderY = y == 0 || y == h - 1
                for (x in 0 until w) {
                    val idx = rowOff + x
                    val cPx = copy[idx]
                    val a = (cPx ushr 24) and 0xFF
                    if (a == 0) continue

                    val cr = (cPx ushr 16) and 0xFF
                    val cg = (cPx ushr 8) and 0xFF
                    val cb = cPx and 0xFF
                    val lumaNorm = (0.2126f * cr + 0.7152f * cg + 0.0722f * cb) / 255f

                    var dr = 0f
                    var dg = 0f
                    var db = 0f

                    if (hdrBlur != null) {
                        val bPx = hdrBlur[idx]
                        val br = (bPx ushr 16) and 0xFF
                        val bg = (bPx ushr 8) and 0xFF
                        val bb = bPx and 0xFF
                        val hdrWeight = hdrAmt * (0.45f + 0.55f * (4f * lumaNorm * (1f - lumaNorm)))
                        dr += (cr - br) * hdrWeight
                        dg += (cg - bg) * hdrWeight
                        db += (cb - bb) * hdrWeight
                    }

                    if (!isBorderY && x > 0 && x < w - 1 && (sharpenAmt >= 0.01f || abs(clarityAmt) >= 0.01f)) {
                        val top = copy[idx - w]
                        val bot = copy[idx + w]
                        val lft = copy[idx - 1]
                        val rgt = copy[idx + 1]
                        val avgR = (((top ushr 16) and 0xFF) + ((bot ushr 16) and 0xFF) + ((lft ushr 16) and 0xFF) + ((rgt ushr 16) and 0xFF)) * 0.25f
                        val avgG = (((top ushr 8) and 0xFF) + ((bot ushr 8) and 0xFF) + ((lft ushr 8) and 0xFF) + ((rgt ushr 8) and 0xFF)) * 0.25f
                        val avgB = ((top and 0xFF) + (bot and 0xFF) + (lft and 0xFF) + (rgt and 0xFF)) * 0.25f
                        val midWeight = 4f * lumaNorm * (1f - lumaNorm)
                        val boost = sharpenAmt + clarityAmt * midWeight
                        dr += (cr - avgR) * boost
                        dg += (cg - avgG) * boost
                        db += (cb - avgB) * boost
                    }

                    val nr = (cr + dr).roundToInt().coerceIn(0, 255)
                    val ng = (cg + dg).roundToInt().coerceIn(0, 255)
                    val nb = (cb + db).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }

        // Pass 3: Highlight Bloom / Soft White or Warm Glow (downsampled 2-pass separable box blur)
        val bloomAmt = (params.bloom / 100f).coerceIn(0f, 1f) * 0.88f
        if (bloomAmt >= 0.01f && w >= 4 && h >= 4) {
            val bwNorm = (params.bloomWarmth / 100f).coerceIn(0f, 1f)
            val ds = max(1, (min(w, h) / 140f).roundToInt()).coerceAtMost(4)
            val sw = max(2, w / ds)
            val sh = max(2, h / ds)
            val brightSmall = IntArray(sw * sh)
            for (sy in 0 until sh) {
                val srcY = ((sy * h) / sh).coerceIn(0, h - 1)
                val srcRow = srcY * w
                val dstRow = sy * sw
                for (sx in 0 until sw) {
                    val srcX = ((sx * w) / sw).coerceIn(0, w - 1)
                    val px = pixels[srcRow + srcX]
                    val r = ((px ushr 16) and 0xFF) / 255f
                    val g = ((px ushr 8) and 0xFF) / 255f
                    val b = (px and 0xFF) / 255f
                    val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                    val t = ((luma - 0.46f) / 0.54f).coerceIn(0f, 1f)
                    val wt = t * t * (3f - 2f * t)
                    if (wt > 0.002f) {
                        val gr = ((r * (1f - 0.25f * bwNorm) + 0.14f * bwNorm) * wt + luma * wt * 0.55f * (1f + 0.12f * bwNorm)).coerceIn(0f, 1f)
                        val gg = (g * wt + luma * wt * 0.55f * (1f + 0.02f * bwNorm)).coerceIn(0f, 1f)
                        val gb = (b * (1f - 0.25f * bwNorm) * wt + luma * wt * 0.55f * (1f - 0.18f * bwNorm)).coerceIn(0f, 1f)
                        brightSmall[dstRow + sx] =
                            (0xFF shl 24) or
                                ((gr * 255f).roundToInt() shl 16) or
                                ((gg * 255f).roundToInt() shl 8) or
                                (gb * 255f).roundToInt()
                    }
                }
            }
            val rad = max(3, (min(sw, sh) * 0.055f).roundToInt()).coerceAtMost(14)
            val pass1 = separableBoxBlurArgb(brightSmall, sw, sh, rad)
            val glowSmall = separableBoxBlurArgb(pass1, sw, sh, rad)
            // Screen-blend upsampled glow onto full-res pixels
            for (y in 0 until h) {
                val fy = (y * (sh - 1)).toFloat() / max(1, h - 1)
                val y0 = fy.toInt().coerceIn(0, sh - 1)
                val y1 = (y0 + 1).coerceAtMost(sh - 1)
                val wy = fy - y0
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    val px = pixels[idx]
                    val a = (px ushr 24) and 0xFF
                    if (a == 0) continue
                    val fx = (x * (sw - 1)).toFloat() / max(1, w - 1)
                    val x0 = fx.toInt().coerceIn(0, sw - 1)
                    val x1 = (x0 + 1).coerceAtMost(sw - 1)
                    val wx = fx - x0
                    val g00 = glowSmall[y0 * sw + x0]
                    val g10 = glowSmall[y0 * sw + x1]
                    val g01 = glowSmall[y1 * sw + x0]
                    val g11 = glowSmall[y1 * sw + x1]
                    val gr = bilinearChannel(g00, g10, g01, g11, 16, wx, wy) * bloomAmt
                    val gg = bilinearChannel(g00, g10, g01, g11, 8, wx, wy) * bloomAmt
                    val gb = bilinearChannel(g00, g10, g01, g11, 0, wx, wy) * bloomAmt
                    val r = ((px ushr 16) and 0xFF) / 255f
                    val g = ((px ushr 8) and 0xFF) / 255f
                    val b = (px and 0xFF) / 255f
                    val nr = (1f - (1f - r) * (1f - gr)).coerceIn(0f, 1f)
                    val ng = (1f - (1f - g) * (1f - gg)).coerceIn(0f, 1f)
                    val nb = (1f - (1f - b) * (1f - gb)).coerceIn(0f, 1f)
                    pixels[idx] = (a shl 24) or
                        ((nr * 255f).roundToInt() shl 16) or
                        ((ng * 255f).roundToInt() shl 8) or
                        (nb * 255f).roundToInt()
                }
            }
        }

        // Pass 4: Soft Blur (downsampled 2-pass separable box blur for smooth dreamy look)
        val blurNorm = (params.blur / 100f).coerceIn(0f, 1f)
        if (blurNorm >= 0.01f && w >= 4 && h >= 4) {
            val blurRadius = max(1, (min(w, h) * 0.032f * blurNorm).roundToInt()).coerceAtMost(24)
            val pass1 = separableBoxBlurArgb(pixels, w, h, blurRadius)
            val blurred = separableBoxBlurArgb(pass1, w, h, blurRadius)
            val mix = blurNorm.coerceIn(0f, 1f)
            for (i in 0 until total) {
                val px = pixels[i]
                val a = (px ushr 24) and 0xFF
                if (a == 0) continue
                val bp = blurred[i]
                val nr = ((((px ushr 16) and 0xFF) * (1f - mix)) + (((bp ushr 16) and 0xFF) * mix)).roundToInt().coerceIn(0, 255)
                val ng = ((((px ushr 8) and 0xFF) * (1f - mix)) + (((bp ushr 8) and 0xFF) * mix)).roundToInt().coerceIn(0, 255)
                val nb = (((px and 0xFF) * (1f - mix)) + ((bp and 0xFF) * mix)).roundToInt().coerceIn(0, 255)
                pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        // Pass 5: Particles / Film Grain
        val grainStrength = (params.grain / 100f).coerceIn(0f, 1f) * 34f
        if (grainStrength >= 0.4f) {
            var state = (frameSeed * 747796405) xor 0x2C1B3C6D
            for (i in 0 until total) {
                val px = pixels[i]
                val a = (px ushr 24) and 0xFF
                if (a == 0) continue
                state = state xor (state shl 13)
                state = state xor (state ushr 17)
                state = state xor (state shl 5)
                val noise = (((state and 0xFFFF) / 32767.5f) - 1f) * grainStrength
                val nInt = noise.roundToInt()
                val r = (((px ushr 16) and 0xFF) + nInt).coerceIn(0, 255)
                val g = (((px ushr 8) and 0xFF) + nInt).coerceIn(0, 255)
                val b = ((px and 0xFF) + nInt).coerceIn(0, 255)
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Auto Adjust pixel analyzer: inspects real luminance histogram, dynamic range, white balance cast,
     * and saturation from a decoded video/photo Bitmap to propose corrective adjustment settings.
     */
    fun analyzeBitmapForAutoAdjust(bitmap: Bitmap?): ColorAdjustParams {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return ColorAdjustParams(contrast = 10f, saturation = 8f)
        }
        val w = bitmap.width
        val h = bitmap.height
        val stepX = max(1, w / 48)
        val stepY = max(1, h / 48)
        val lumas = ArrayList<Float>(2500)
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumSat = 0.0
        var count = 0

        val hsv = FloatArray(3)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val a = (px ushr 24) and 0xFF
                if (a > 24) {
                    val r = ((px ushr 16) and 0xFF) / 255f
                    val g = ((px ushr 8) and 0xFF) / 255f
                    val b = (px and 0xFF) / 255f
                    val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                    lumas.add(luma)
                    sumR += r
                    sumG += g
                    sumB += b
                    android.graphics.Color.RGBToHSV((r * 255f).roundToInt(), (g * 255f).roundToInt(), (b * 255f).roundToInt(), hsv)
                    sumSat += hsv[1]
                    count++
                }
                x += stepX
            }
            y += stepY
        }
        if (count == 0 || lumas.isEmpty()) {
            return ColorAdjustParams(contrast = 8f, saturation = 6f)
        }

        lumas.sort()
        val p05 = lumas[(lumas.size * 0.05f).toInt().coerceIn(0, lumas.lastIndex)]
        val p95 = lumas[(lumas.size * 0.95f).toInt().coerceIn(0, lumas.lastIndex)]
        val meanLuma = lumas.average().toFloat()
        val meanSat = (sumSat / count).toFloat()
        val avgR = (sumR / count).toFloat()
        val avgB = (sumB / count).toFloat()

        // 1. Exposure / Shadows / Highlights targeting balanced midtone (~0.48)
        val lumaErr = 0.48f - meanLuma
        val recExposure = (lumaErr * 68f).coerceIn(-28f, 34f)
        val recShadows = if (p05 < 0.14f) ((0.14f - p05) * 140f).coerceIn(0f, 26f) else 0f
        val recHighlights = if (p95 > 0.92f) (-(p95 - 0.92f) * 240f).coerceIn(-26f, 0f) else 0f
        val recBrightness = (lumaErr * 16f).coerceIn(-8f, 10f)

        // 2. Contrast based on dynamic range spread
        val span = (p95 - p05).coerceAtLeast(0.05f)
        val recContrast = ((0.76f - span) * 44f).coerceIn(-12f, 26f)

        // 3. White balance Temperature correction from Red vs Blue gray-world balance
        val rbDiff = avgR - avgB // + = too warm, - = too cool
        val recTemp = (-rbDiff * 65f).coerceIn(-24f, 24f)

        // 4. Saturation balance targeting vivid natural ~0.36
        val recSat = ((0.36f - meanSat) * 48f).coerceIn(-14f, 24f)

        return ColorAdjustParams(
            brightness = recBrightness,
            contrast = recContrast,
            saturation = recSat,
            exposure = recExposure,
            temperature = recTemp,
            highlights = recHighlights,
            shadows = recShadows,
            clarity = 6f
        )
    }

    fun scaleParamsByIntensity(base: ColorAdjustParams, intensityPct: Float): ColorAdjustParams {
        val factor = (intensityPct / 100f).coerceIn(0f, 1f)
        if (factor <= 0.005f) return ColorAdjustParams()
        val scaledHsl = base.hsl.mapValues { (_, v) ->
            HslBandAdjustment(v.hue * factor, v.saturation * factor, v.luminance * factor)
        }
        val scaledCurves = if (base.curves.isNeutral()) CurveChannelData() else CurveChannelData(
            rgb = lerpCurvePoints(base.curves.rgb, factor),
            red = lerpCurvePoints(base.curves.red, factor),
            green = lerpCurvePoints(base.curves.green, factor),
            blue = lerpCurvePoints(base.curves.blue, factor)
        )
        val scaledWheels = if (base.colorWheels.isNeutral()) ColorWheelsData() else ColorWheelsData(
            shadows = ColorWheelZone(
                base.colorWheels.shadows.tintX * factor,
                base.colorWheels.shadows.tintY * factor,
                base.colorWheels.shadows.luminance * factor
            ),
            midtones = ColorWheelZone(
                base.colorWheels.midtones.tintX * factor,
                base.colorWheels.midtones.tintY * factor,
                base.colorWheels.midtones.luminance * factor
            ),
            highlights = ColorWheelZone(
                base.colorWheels.highlights.tintX * factor,
                base.colorWheels.highlights.tintY * factor,
                base.colorWheels.highlights.luminance * factor
            )
        )
        return ColorAdjustParams(
            brightness = (base.brightness * factor).coerceIn(-50f, 50f),
            contrast = (base.contrast * factor).coerceIn(-50f, 50f),
            saturation = (base.saturation * factor).coerceIn(-50f, 50f),
            exposure = (base.exposure * factor).coerceIn(-50f, 50f),
            temperature = (base.temperature * factor).coerceIn(-50f, 50f),
            highlights = (base.highlights * factor).coerceIn(-50f, 50f),
            shadows = (base.shadows * factor).coerceIn(-50f, 50f),
            sharpen = (base.sharpen * factor).coerceIn(0f, 100f),
            clarity = (base.clarity * factor).coerceIn(-50f, 50f),
            fade = (base.fade * factor).coerceIn(0f, 100f),
            grain = (base.grain * factor).coerceIn(0f, 100f),
            hdr = (base.hdr * factor).coerceIn(0f, 100f),
            bloom = (base.bloom * factor).coerceIn(0f, 100f),
            blur = (base.blur * factor).coerceIn(0f, 100f),
            rgbShift = (base.rgbShift * factor).coerceIn(0f, 100f),
            rgbCyan = base.rgbCyan.coerceIn(0f, 100f),
            bloomWarmth = base.bloomWarmth.coerceIn(0f, 100f),
            hsl = scaledHsl,
            curves = scaledCurves,
            colorWheels = scaledWheels
        )
    }

    private fun lerpCurvePoints(points: List<CurvePoint>, factor: Float): List<CurvePoint> =
        points.map { p -> CurvePoint(p.x, (p.x + (p.y - p.x) * factor).coerceIn(0f, 1f)) }

    private fun bilinearChannel(
        c00: Int,
        c10: Int,
        c01: Int,
        c11: Int,
        shift: Int,
        wx: Float,
        wy: Float
    ): Float {
        val v00 = (c00 ushr shift) and 0xFF
        val v10 = (c10 ushr shift) and 0xFF
        val v01 = (c01 ushr shift) and 0xFF
        val v11 = (c11 ushr shift) and 0xFF
        val top = v00 + (v10 - v00) * wx
        val bot = v01 + (v11 - v01) * wx
        return (top + (bot - top) * wy) / 255f
    }

    private fun separableBoxBlurArgb(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val r = radius.coerceAtMost(max(1, min(w, h) - 1))
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val window = 2 * r + 1

        // Horizontal sliding-window pass
        for (y in 0 until h) {
            val rowOff = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (dx in -r..r) {
                val cx = dx.coerceIn(0, w - 1)
                val p = src[rowOff + cx]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                val a = (src[rowOff + x] ushr 24) and 0xFF
                tmp[rowOff + x] = (a shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                val xo = (x - r).coerceIn(0, w - 1)
                val xi = (x + r + 1).coerceIn(0, w - 1)
                val po = src[rowOff + xo]
                val pi = src[rowOff + xi]
                sr += ((pi ushr 16) and 0xFF) - ((po ushr 16) and 0xFF)
                sg += ((pi ushr 8) and 0xFF) - ((po ushr 8) and 0xFF)
                sb += (pi and 0xFF) - (po and 0xFF)
            }
        }

        // Vertical sliding-window pass
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (dy in -r..r) {
                val cy = dy.coerceIn(0, h - 1)
                val p = tmp[cy * w + x]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                val idx = y * w + x
                val a = (tmp[idx] ushr 24) and 0xFF
                out[idx] = (a shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                val yo = (y - r).coerceIn(0, h - 1)
                val yi = (y + r + 1).coerceIn(0, h - 1)
                val po = tmp[yo * w + x]
                val pi = tmp[yi * w + x]
                sr += ((pi ushr 16) and 0xFF) - ((po ushr 16) and 0xFF)
                sg += ((pi ushr 8) and 0xFF) - ((po ushr 8) and 0xFF)
                sb += (pi and 0xFF) - (po and 0xFF)
            }
        }
        return out
    }

    private fun wheelTintRgb(zone: ColorWheelZone): FloatArray {
        val mag = hypot(zone.tintX, zone.tintY).coerceIn(0f, 1f)
        if (mag < 0.01f) return floatArrayOf(0f, 0f, 0f)
        val angleDeg = ((atan2(zone.tintY, zone.tintX) * 180.0 / PI).toFloat() + 360f) % 360f
        val rgb = FloatArray(3)
        // Map wheel angle smoothly to RGB push (0=Red, 120=Green, 240=Blue)
        val rad = angleDeg * (PI / 180.0)
        val rW = cos(rad).toFloat()
        val gW = cos(rad - 2.0 * PI / 3.0).toFloat()
        val bW = cos(rad - 4.0 * PI / 3.0).toFloat()
        val gain = mag * 0.24f
        rgb[0] = rW * gain
        rgb[1] = gW * gain
        rgb[2] = bW * gain
        return rgb
    }

    private fun applyHslToPixel(
        r: Float,
        g: Float,
        b: Float,
        bandAdjusts: Array<HslBandAdjustment>
    ): FloatArray {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        if (delta < 0.004f) return floatArrayOf(r, g, b)

        var hue = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        if (hue < 0f) hue += 360f
        val sat = delta / (1f - abs(2f * l - 1f)).coerceAtLeast(0.001f)

        var hueShift = 0f
        var satShift = 0f
        var lumShift = 0f
        val bands = HslColorBand.entries
        for (i in bands.indices) {
            val adj = bandAdjusts[i]
            if (adj.isNeutral()) continue
            val band = bands[i]
            var dHue = abs(hue - band.centerHueDeg)
            if (dHue > 180f) dHue = 360f - dHue
            if (dHue < band.halfWidthDeg) {
                val w = 1f - (dHue / band.halfWidthDeg)
                val smoothW = w * w * (3f - 2f * w)
                hueShift += (adj.hue / 50f) * 32f * smoothW
                satShift += (adj.saturation / 50f) * 0.85f * smoothW
                lumShift += (adj.luminance / 50f) * 0.32f * smoothW
            }
        }
        if (hueShift == 0f && satShift == 0f && lumShift == 0f) return floatArrayOf(r, g, b)

        val newH = ((hue + hueShift) % 360f + 360f) % 360f
        val newS = (sat * (1f + satShift)).coerceIn(0f, 1f)
        val newL = (l + lumShift * sat.coerceIn(0.15f, 1f)).coerceIn(0f, 1f)
        return hslToRgb(newH, newS, newL)
    }

    private fun hslToRgb(hDeg: Float, s: Float, l: Float): FloatArray {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs(((hDeg / 60f) % 2f) - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when {
            hDeg < 60f -> Triple(c, x, 0f)
            hDeg < 120f -> Triple(x, c, 0f)
            hDeg < 180f -> Triple(0f, c, x)
            hDeg < 240f -> Triple(0f, x, c)
            hDeg < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf(
            (r1 + m).coerceIn(0f, 1f),
            (g1 + m).coerceIn(0f, 1f),
            (b1 + m).coerceIn(0f, 1f)
        )
    }

    fun buildCurveLut(rawPoints: List<CurvePoint>): FloatArray {
        val lut = FloatArray(256)
        val pts = (if (rawPoints.size >= 2) rawPoints else CurveChannelData.defaultCurvePoints())
            .sortedBy { it.x }
            .map { CurvePoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }

        for (i in 0..255) {
            val x = i / 255f
            if (x <= pts.first().x) {
                lut[i] = pts.first().y
                continue
            }
            if (x >= pts.last().x) {
                lut[i] = pts.last().y
                continue
            }
            var seg = 0
            while (seg < pts.size - 2 && x > pts[seg + 1].x) {
                seg++
            }
            val p0 = pts[(seg - 1).coerceAtLeast(0)]
            val p1 = pts[seg]
            val p2 = pts[seg + 1]
            val p3 = pts[(seg + 2).coerceAtMost(pts.lastIndex)]
            val span = (p2.x - p1.x).coerceAtLeast(0.0001f)
            val t = ((x - p1.x) / span).coerceIn(0f, 1f)
            // Catmull-Rom smooth spline with overshoot clamp
            val t2 = t * t
            val t3 = t2 * t
            val y = 0.5f * (
                (2f * p1.y) +
                    (-p0.y + p2.y) * t +
                    (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 +
                    (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3
                )
            lut[i] = y.coerceIn(0f, 1f)
        }
        return lut
    }

    fun toJson(params: ColorAdjustParams): String {
        val obj = JSONObject().apply {
            put("brightness", params.brightness.toDouble())
            put("contrast", params.contrast.toDouble())
            put("saturation", params.saturation.toDouble())
            put("exposure", params.exposure.toDouble())
            put("temperature", params.temperature.toDouble())
            put("highlights", params.highlights.toDouble())
            put("shadows", params.shadows.toDouble())
            put("sharpen", params.sharpen.toDouble())
            put("clarity", params.clarity.toDouble())
            put("fade", params.fade.toDouble())
            put("grain", params.grain.toDouble())
            put("hdr", params.hdr.toDouble())
            put("bloom", params.bloom.toDouble())
            put("blur", params.blur.toDouble())
            put("rgbShift", params.rgbShift.toDouble())
            put("rgbCyan", params.rgbCyan.toDouble())
            put("bloomWarmth", params.bloomWarmth.toDouble())
            if (params.hsl.values.any { !it.isNeutral() }) {
                val hslObj = JSONObject()
                params.hsl.forEach { (band, adj) ->
                    if (!adj.isNeutral()) {
                        hslObj.put(band.name, JSONObject().apply {
                            put("h", adj.hue.toDouble())
                            put("s", adj.saturation.toDouble())
                            put("l", adj.luminance.toDouble())
                        })
                    }
                }
                put("hsl", hslObj)
            }
            if (!params.curves.isNeutral()) {
                put("curves", JSONObject().apply {
                    put("rgb", serializeCurvePoints(params.curves.rgb))
                    put("red", serializeCurvePoints(params.curves.red))
                    put("green", serializeCurvePoints(params.curves.green))
                    put("blue", serializeCurvePoints(params.curves.blue))
                })
            }
            if (!params.colorWheels.isNeutral()) {
                put("wheels", JSONObject().apply {
                    put("shadows", serializeWheelZone(params.colorWheels.shadows))
                    put("midtones", serializeWheelZone(params.colorWheels.midtones))
                    put("highlights", serializeWheelZone(params.colorWheels.highlights))
                })
            }
        }
        return obj.toString()
    }

    fun fromJson(raw: String?): ColorAdjustParams {
        if (raw.isNullOrBlank()) return ColorAdjustParams()
        return try {
            val obj = JSONObject(raw)
            val hslMap = mutableMapOf<HslColorBand, HslBandAdjustment>()
            val hslObj = obj.optJSONObject("hsl")
            if (hslObj != null) {
                HslColorBand.entries.forEach { band ->
                    val bObj = hslObj.optJSONObject(band.name)
                    if (bObj != null) {
                        val adj = HslBandAdjustment(
                            hue = bObj.optDouble("h", 0.0).toFloat(),
                            saturation = bObj.optDouble("s", 0.0).toFloat(),
                            luminance = bObj.optDouble("l", 0.0).toFloat()
                        )
                        if (!adj.isNeutral()) hslMap[band] = adj
                    }
                }
            }
            val curvesObj = obj.optJSONObject("curves")
            val curves = if (curvesObj != null) {
                CurveChannelData(
                    rgb = deserializeCurvePoints(curvesObj.optJSONArray("rgb")),
                    red = deserializeCurvePoints(curvesObj.optJSONArray("red")),
                    green = deserializeCurvePoints(curvesObj.optJSONArray("green")),
                    blue = deserializeCurvePoints(curvesObj.optJSONArray("blue"))
                )
            } else CurveChannelData()
            val wheelsObj = obj.optJSONObject("wheels")
            val wheels = if (wheelsObj != null) {
                ColorWheelsData(
                    shadows = deserializeWheelZone(wheelsObj.optJSONObject("shadows")),
                    midtones = deserializeWheelZone(wheelsObj.optJSONObject("midtones")),
                    highlights = deserializeWheelZone(wheelsObj.optJSONObject("highlights"))
                )
            } else ColorWheelsData()

            ColorAdjustParams(
                brightness = obj.optDouble("brightness", 0.0).toFloat(),
                contrast = obj.optDouble("contrast", 0.0).toFloat(),
                saturation = obj.optDouble("saturation", 0.0).toFloat(),
                exposure = obj.optDouble("exposure", 0.0).toFloat(),
                temperature = obj.optDouble("temperature", 0.0).toFloat(),
                highlights = obj.optDouble("highlights", 0.0).toFloat(),
                shadows = obj.optDouble("shadows", 0.0).toFloat(),
                sharpen = obj.optDouble("sharpen", 0.0).toFloat(),
                clarity = obj.optDouble("clarity", 0.0).toFloat(),
                fade = obj.optDouble("fade", 0.0).toFloat(),
                grain = obj.optDouble("grain", 0.0).toFloat(),
                hdr = obj.optDouble("hdr", 0.0).toFloat(),
                bloom = obj.optDouble("bloom", 0.0).toFloat(),
                blur = obj.optDouble("blur", 0.0).toFloat(),
                rgbShift = obj.optDouble("rgbShift", 0.0).toFloat(),
                rgbCyan = obj.optDouble("rgbCyan", 0.0).toFloat(),
                bloomWarmth = obj.optDouble("bloomWarmth", 0.0).toFloat(),
                hsl = hslMap,
                curves = curves,
                colorWheels = wheels
            )
        } catch (_: Exception) {
            ColorAdjustParams()
        }
    }

    fun toPresetMap(params: ColorAdjustParams): Map<String, String> = mapOf(
        "adjustJson" to toJson(params),
        "brightness" to params.brightness.toString(),
        "contrast" to params.contrast.toString(),
        "saturation" to params.saturation.toString(),
        "sharpness" to params.sharpen.toString()
    )

    fun fromPresetMap(map: Map<String, String>): ColorAdjustParams {
        val rawJson = map["adjustJson"]
        if (!rawJson.isNullOrBlank()) {
            return fromJson(rawJson)
        }
        return ColorAdjustParams(
            brightness = map["brightness"]?.toFloatOrNull() ?: 0f,
            contrast = map["contrast"]?.toFloatOrNull() ?: 0f,
            saturation = map["saturation"]?.toFloatOrNull() ?: 0f,
            sharpen = map["sharpness"]?.toFloatOrNull() ?: 0f
        )
    }

    private fun serializeCurvePoints(points: List<CurvePoint>): JSONArray {
        val arr = JSONArray()
        points.forEach { p ->
            arr.put(JSONObject().apply {
                put("x", p.x.toDouble())
                put("y", p.y.toDouble())
            })
        }
        return arr
    }

    private fun deserializeCurvePoints(arr: JSONArray?): List<CurvePoint> {
        if (arr == null || arr.length() < 2) return CurveChannelData.defaultCurvePoints()
        val out = mutableListOf<CurvePoint>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(CurvePoint(o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat()))
        }
        return if (out.size >= 2) out else CurveChannelData.defaultCurvePoints()
    }

    private fun serializeWheelZone(z: ColorWheelZone): JSONObject = JSONObject().apply {
        put("tx", z.tintX.toDouble())
        put("ty", z.tintY.toDouble())
        put("lum", z.luminance.toDouble())
    }

    private fun deserializeWheelZone(obj: JSONObject?): ColorWheelZone {
        if (obj == null) return ColorWheelZone()
        return ColorWheelZone(
            tintX = obj.optDouble("tx", 0.0).toFloat(),
            tintY = obj.optDouble("ty", 0.0).toFloat(),
            luminance = obj.optDouble("lum", 0.0).toFloat()
        )
    }
}
