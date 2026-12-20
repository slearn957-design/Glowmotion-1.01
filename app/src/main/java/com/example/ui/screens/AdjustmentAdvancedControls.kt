package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BgLight
import com.example.ui.theme.LocalAppThemeState
import com.example.utils.ColorAdjustParams
import com.example.utils.ColorAdjustmentEngine
import com.example.utils.ColorWheelZone
import com.example.utils.CurveChannelData
import com.example.utils.CurvePoint
import com.example.utils.HslBandAdjustment
import com.example.utils.HslColorBand
import com.example.utils.SavedEffectPreset
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
internal fun HslControlsPane(
    params: ColorAdjustParams,
    onUpdateParams: (ColorAdjustParams) -> Unit,
    onResetTool: () -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    var selectedBand by remember { mutableStateOf(HslColorBand.RED) }
    val bandAdj = params.hsl[selectedBand] ?: HslBandAdjustment()

    fun updateBand(updated: HslBandAdjustment) {
        val nextMap = params.hsl.toMutableMap()
        if (updated.isNeutral()) {
            nextMap.remove(selectedBand)
        } else {
            nextMap[selectedBand] = updated
        }
        onUpdateParams(params.copy(hsl = nextMap))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HslColorBand.entries.forEach { band ->
                    val isSel = band == selectedBand
                    val edited = params.hsl[band]?.isNeutral() == false
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .border(
                                width = if (isSel) 2.dp else 1.dp,
                                color = if (isSel) Color.White else if (edited) accentColor else Color.Transparent,
                                shape = CircleShape
                            )
                            .background(Color(band.swatchArgb), CircleShape)
                            .size(22.dp)
                            .clickable { selectedBand = band }
                            .testTag("adjust_hsl_band_${band.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (edited && !isSel) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .background(Color.White, CircleShape)
                            )
                        }
                    }
                }
            }
            SingleResetIconButton(
                onClick = onResetTool,
                subTextColor = subTextColor,
                contentDesc = "Reset HSL"
            )
        }

        CompactSignedRow(
            label = "${selectedBand.label} Hue",
            value = bandAdj.hue,
            valueRange = -50f..50f,
            accentColor = Color(selectedBand.swatchArgb),
            textColor = textColor,
            onValueChange = { updateBand(bandAdj.copy(hue = it)) },
            sliderTag = "adjust_hsl_hue_slider"
        )
        CompactSignedRow(
            label = "${selectedBand.label} Sat",
            value = bandAdj.saturation,
            valueRange = -50f..50f,
            accentColor = Color(selectedBand.swatchArgb),
            textColor = textColor,
            onValueChange = { updateBand(bandAdj.copy(saturation = it)) },
            sliderTag = "adjust_hsl_sat_slider"
        )
        CompactSignedRow(
            label = "${selectedBand.label} Lum",
            value = bandAdj.luminance,
            valueRange = -50f..50f,
            accentColor = Color(selectedBand.swatchArgb),
            textColor = textColor,
            onValueChange = { updateBand(bandAdj.copy(luminance = it)) },
            sliderTag = "adjust_hsl_lum_slider"
        )
    }
}

@Composable
internal fun CurvesControlsPane(
    params: ColorAdjustParams,
    onUpdateParams: (ColorAdjustParams) -> Unit,
    onResetTool: () -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    var activeChannel by remember { mutableStateOf("RGB") }
    val channelColor = when (activeChannel) {
        "Red" -> Color(0xFFEF4444)
        "Green" -> Color(0xFF22C55E)
        "Blue" -> Color(0xFF3B82F6)
        else -> accentColor
    }
    val rawPoints = params.curves.pointsFor(activeChannel)
    val latestPoints by rememberUpdatedState(rawPoints)
    val latestParams by rememberUpdatedState(params)
    val latestChannel by rememberUpdatedState(activeChannel)
    var draggingIdx by remember { mutableStateOf(-1) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(124.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Interactive 2D tone curve canvas
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF10131C))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .testTag("adjust_curves_canvas")
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
                    .pointerInput(activeChannel) {
                        detectTapGestures { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val nx = (offset.x / w).coerceIn(0.05f, 0.95f)
                            val ny = (1f - (offset.y / h)).coerceIn(0f, 1f)
                            val cur = latestPoints.sortedBy { it.x }.toMutableList()
                            val hit = cur.indexOfFirst { hypot((it.x - nx).toDouble(), (it.y - ny).toDouble()) < 0.09 }
                            if (hit >= 0) {
                                cur[hit] = CurvePoint(if (hit == 0) 0f else if (hit == cur.lastIndex) 1f else nx, ny)
                            } else if (cur.size < 6) {
                                cur.add(CurvePoint(nx, ny))
                                cur.sortBy { it.x }
                            }
                            onUpdateParams(
                                latestParams.copy(curves = latestParams.curves.withChannel(latestChannel, cur))
                            )
                        }
                    }
                    .pointerInput(activeChannel) {
                        detectDragGestures(
                            onDragStart = { start ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val nx = (start.x / w).coerceIn(0f, 1f)
                                val ny = (1f - (start.y / h)).coerceIn(0f, 1f)
                                val cur = latestPoints.sortedBy { it.x }
                                var bestIdx = -1
                                var bestDist = 1f
                                cur.forEachIndexed { idx, p ->
                                    val d = hypot((p.x - nx).toDouble(), (p.y - ny).toDouble()).toFloat()
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = idx
                                    }
                                }
                                draggingIdx = if (bestDist < 0.28f) bestIdx else 1.coerceIn(0, cur.lastIndex)
                            },
                            onDragEnd = { draggingIdx = -1 },
                            onDragCancel = { draggingIdx = -1 },
                            onDrag = { change, _ ->
                                change.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val nx = (change.position.x / w).coerceIn(0f, 1f)
                                val ny = (1f - (change.position.y / h)).coerceIn(0f, 1f)
                                val cur = latestPoints.sortedBy { it.x }.toMutableList()
                                val idx = draggingIdx.coerceIn(0, cur.lastIndex)
                                val clampedX = when (idx) {
                                    0 -> 0f
                                    cur.lastIndex -> 1f
                                    else -> nx.coerceIn(cur[idx - 1].x + 0.04f, cur[idx + 1].x - 0.04f)
                                }
                                cur[idx] = CurvePoint(clampedX, ny)
                                onUpdateParams(
                                    latestParams.copy(curves = latestParams.curves.withChannel(latestChannel, cur))
                                )
                            }
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                // 3x3 subtle grid + diagonal baseline
                for (i in 1..3) {
                    val x = w * (i / 4f)
                    val y = h * (i / 4f)
                    drawLine(Color.White.copy(alpha = 0.08f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                    drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, h), Offset(w, 0f), strokeWidth = 1.5f)

                val lut = ColorAdjustmentEngine.buildCurveLut(rawPoints)
                val path = Path()
                for (i in 0..64) {
                    val idx = ((i / 64f) * 255f).roundToInt().coerceIn(0, 255)
                    val px = (i / 64f) * w
                    val py = (1f - lut[idx]) * h
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path = path, color = channelColor, style = Stroke(width = 3.5f, cap = StrokeCap.Round))

                rawPoints.sortedBy { it.x }.forEach { pt ->
                    val cx = pt.x * w
                    val cy = (1f - pt.y) * h
                    drawCircle(color = channelColor, radius = 7f, center = Offset(cx, cy))
                    drawCircle(color = Color.White, radius = 4f, center = Offset(cx, cy))
                }
            }
        }

        // Right: Channel pills + Quick presets + Reset
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("RGB", "Red", "Green", "Blue").forEach { ch ->
                        val isSel = ch == activeChannel
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) channelColor.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, if (isSel) channelColor else Color.Transparent, RoundedCornerShape(6.dp))
                                .clickable { activeChannel = ch }
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                                .testTag("adjust_curve_channel_${ch.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = ch,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSel) textColor else subTextColor
                            )
                        }
                    }
                }
                SingleResetIconButton(
                    onClick = onResetTool,
                    subTextColor = subTextColor,
                    contentDesc = "Reset Curves"
                )
            }

            Text(
                text = "Drag curve points to shape $activeChannel tones",
                fontSize = 9.sp,
                color = subTextColor,
                maxLines = 1
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val presets = listOf(
                    "Linear" to CurveChannelData.defaultCurvePoints(),
                    "S-Curve" to listOf(
                        CurvePoint(0f, 0f),
                        CurvePoint(0.25f, 0.17f),
                        CurvePoint(0.75f, 0.84f),
                        CurvePoint(1f, 1f)
                    ),
                    "Matte" to listOf(
                        CurvePoint(0f, 0.10f),
                        CurvePoint(0.48f, 0.50f),
                        CurvePoint(1f, 0.94f)
                    )
                )
                presets.forEach { (label, pts) ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                onUpdateParams(
                                    params.copy(curves = params.curves.withChannel(activeChannel, pts))
                                )
                            }
                            .padding(vertical = 5.dp)
                            .testTag("adjust_curve_preset_${label.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColorWheelsControlsPane(
    params: ColorAdjustParams,
    onUpdateParams: (ColorAdjustParams) -> Unit,
    onResetTool: () -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    var activeZone by remember { mutableStateOf("Shadows") }
    val zone = when (activeZone) {
        "Midtones" -> params.colorWheels.midtones
        "Highlights" -> params.colorWheels.highlights
        else -> params.colorWheels.shadows
    }

    fun updateZone(newZone: ColorWheelZone) {
        val nextWheels = when (activeZone) {
            "Midtones" -> params.colorWheels.copy(midtones = newZone)
            "Highlights" -> params.colorWheels.copy(highlights = newZone)
            else -> params.colorWheels.copy(shadows = newZone)
        }
        onUpdateParams(params.copy(colorWheels = nextWheels))
    }

    val latestZone by rememberUpdatedState(zone)
    val latestActiveZone by rememberUpdatedState(activeZone)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(124.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Interactive 2D Color Wheel
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(1f)
                .clip(CircleShape)
                .background(Color(0xFF10131C))
                .testTag("adjust_wheel_canvas"),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .pointerInput(activeZone) {
                        fun updateFromPos(pos: Offset) {
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            val r = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(1f)
                            var nx = (pos.x - cx) / r
                            var ny = (pos.y - cy) / r
                            val mag = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                            if (mag > 1f) {
                                nx /= mag
                                ny /= mag
                            }
                            updateZone(latestZone.copy(tintX = nx, tintY = ny))
                        }
                        detectTapGestures { offset -> updateFromPos(offset) }
                    }
                    .pointerInput(latestActiveZone) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            val r = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(1f)
                            var nx = (change.position.x - cx) / r
                            var ny = (change.position.y - cy) / r
                            val mag = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                            if (mag > 1f) {
                                nx /= mag
                                ny /= mag
                            }
                            updateZone(latestZone.copy(tintX = nx, tintY = ny))
                        }
                    }
            ) {
                val radius = minOf(size.width, size.height) * 0.5f
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val sweepColors = listOf(
                    Color(0xFFEF4444),
                    Color(0xFFEAB308),
                    Color(0xFF22C55E),
                    Color(0xFF06B6D4),
                    Color(0xFF3B82F6),
                    Color(0xFFA855F7),
                    Color(0xFFEF4444)
                )
                drawCircle(
                    brush = Brush.sweepGradient(sweepColors, center = center),
                    radius = radius,
                    center = center,
                    alpha = 0.72f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFE2E8F0), Color.Transparent),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center,
                    alpha = 0.45f
                )
                drawCircle(Color.White.copy(alpha = 0.25f), radius = radius, center = center, style = Stroke(2f))
                drawCircle(Color.White.copy(alpha = 0.35f), radius = 3f, center = center)

                val px = center.x + zone.tintX * radius
                val py = center.y + zone.tintY * radius
                drawLine(Color.White.copy(alpha = 0.45f), center, Offset(px, py), strokeWidth = 2f)
                drawCircle(Color.White, radius = 8f, center = Offset(px, py))
                drawCircle(Color(0xFF0F172A), radius = 4.5f, center = Offset(px, py))
            }
        }

        // Right: Zone tabs + Luminance slider + tint readout
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Shadows", "Midtones", "Highlights").forEach { zName ->
                        val isSel = zName == activeZone
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) accentColor.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, if (isSel) accentColor else Color.Transparent, RoundedCornerShape(6.dp))
                                .clickable { activeZone = zName }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .testTag("adjust_wheel_zone_${zName.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (zName) {
                                    "Shadows" -> "Shad"
                                    "Midtones" -> "Mid"
                                    else -> "High"
                                },
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSel) accentColor else subTextColor
                            )
                        }
                    }
                }
                SingleResetIconButton(
                    onClick = onResetTool,
                    subTextColor = subTextColor,
                    contentDesc = "Reset Color Wheels"
                )
            }

            CompactSignedRow(
                label = "$activeZone Lum",
                value = zone.luminance,
                valueRange = -50f..50f,
                accentColor = accentColor,
                textColor = textColor,
                onValueChange = { updateZone(zone.copy(luminance = it)) },
                sliderTag = "adjust_wheel_lum_slider"
            )

            val tintPct = (hypot(zone.tintX.toDouble(), zone.tintY.toDouble()) * 100.0).roundToInt()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Tint Strength: $tintPct%", fontSize = 9.sp, color = subTextColor)
                TextButton(
                    onClick = { updateZone(zone.copy(tintX = 0f, tintY = 0f)) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Center Wheel", fontSize = 9.sp, color = accentColor)
                }
            }
        }
    }
}

@Composable
internal fun CompactSignedRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    textColor: Color,
    onValueChange: (Float) -> Unit,
    sliderTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            color = textColor,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(68.dp),
            maxLines = 1
        )
        ThinSlider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            activeColor = accentColor,
            modifier = Modifier
                .weight(1f)
                .height(24.dp)
                .testTag(sliderTag)
        )
        val rounded = value.roundToInt()
        val formatted = if (valueRange.start < 0f && rounded > 0) "+$rounded" else "$rounded"
        Text(
            text = formatted,
            fontSize = 9.sp,
            color = accentColor,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(28.dp)
        )
    }
}

@Composable
internal fun SingleResetIconButton(
    onClick: () -> Unit,
    subTextColor: Color,
    contentDesc: String,
    tag: String = "adjust_reset_single_button"
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(tag)
    ) {
        Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = contentDesc,
            tint = subTextColor,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
internal fun AdjustmentPresetsDialog(
    presets: List<SavedEffectPreset>,
    onSavePreset: (String) -> Unit,
    onApplyPreset: (SavedEffectPreset) -> Unit,
    onDeletePreset: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    var presetName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Custom Color Presets",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = textColor
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text("Preset name (e.g. Warm Film)", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("adjust_preset_name_input")
                )
                Button(
                    onClick = {
                        onSavePreset(presetName)
                        presetName = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("adjust_preset_save_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
                ) {
                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Current Settings", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                if (presets.isEmpty()) {
                    Text(
                        "No saved color presets yet.",
                        fontSize = 11.sp,
                        color = subTextColor
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(presets, key = { it.id }) { preset ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable {
                                        onApplyPreset(preset)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = preset.name,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = textColor,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeletePreset(preset.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete preset ${preset.name}",
                                        tint = Color(0xFFEF4444),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}
