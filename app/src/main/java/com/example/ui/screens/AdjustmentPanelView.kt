package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BlurCircular
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Details
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Flare
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.HdrStrong
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Tonality
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BgLight
import com.example.ui.theme.LocalAppThemeState
import com.example.utils.AdjustmentLookPreset
import com.example.utils.ColorAdjustParams
import kotlin.math.abs
import kotlin.math.roundToInt

private data class AdjustToolItem(
    val id: String,
    val label: String,
    val testTag: String,
    val icon: ImageVector,
    val valueGetter: (ColorAdjustParams) -> Float = { 0f },
    val isEdited: (ColorAdjustParams) -> Boolean = { abs(valueGetter(it)) >= 0.5f },
    val minVal: Float = -50f,
    val maxVal: Float = 50f,
    val isLookPreset: Boolean = false
)

private val adjustTools = listOf(
    AdjustToolItem("Auto", "Auto", "adjust_tool_auto", Icons.Default.AutoFixHigh, { 0f }, { false }, 0f, 100f),
    AdjustToolItem("CC 1", "CC 1", "adjust_tool_cc1", Icons.Default.AutoAwesome, isEdited = { false }, isLookPreset = true),
    AdjustToolItem("CC 2", "CC 2", "adjust_tool_cc2", Icons.Default.FilterVintage, isEdited = { false }, isLookPreset = true),
    AdjustToolItem("CC 3", "CC 3", "adjust_tool_cc3", Icons.Default.ColorLens, isEdited = { false }, isLookPreset = true),
    AdjustToolItem("HDR", "HDR", "adjust_tool_hdr", Icons.Default.HdrStrong, isEdited = { false }, isLookPreset = true),
    AdjustToolItem("Glow", "Glow", "adjust_tool_glow", Icons.Default.LightMode, { it.bloom }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("HDR Detail", "HDR+", "adjust_tool_hdr_detail", Icons.Default.Flare, { it.hdr }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("Blur", "Blur", "adjust_tool_blur", Icons.Default.BlurOn, { it.blur }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("Brightness", "Brightness", "adjust_tool_brightness", Icons.Default.Brightness6, { it.brightness }),
    AdjustToolItem("Contrast", "Contrast", "adjust_tool_contrast", Icons.Default.Contrast, { it.contrast }),
    AdjustToolItem("Saturation", "Saturation", "adjust_tool_saturation", Icons.Default.Palette, { it.saturation }),
    AdjustToolItem("Exposure", "Exposure", "adjust_tool_exposure", Icons.Default.Exposure, { it.exposure }),
    AdjustToolItem("Temperature", "Temp", "adjust_tool_temperature", Icons.Default.Thermostat, { it.temperature }),
    AdjustToolItem("Highlights", "Highlights", "adjust_tool_highlights", Icons.Default.WbSunny, { it.highlights }),
    AdjustToolItem("Shadows", "Shadows", "adjust_tool_shadows", Icons.Default.Tonality, { it.shadows }),
    AdjustToolItem("Sharpen", "Sharpen", "adjust_tool_sharpen", Icons.Default.Details, { it.sharpen }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("Clarity", "Clarity", "adjust_tool_clarity", Icons.Default.Flare, { it.clarity }),
    AdjustToolItem("Fade", "Fade", "adjust_tool_fade", Icons.Default.BlurCircular, { it.fade }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("Particles", "Particles", "adjust_tool_particles", Icons.Default.Grain, { it.grain }, minVal = 0f, maxVal = 100f),
    AdjustToolItem("HSL", "HSL", "adjust_tool_hsl", Icons.Default.ColorLens, isEdited = { p -> p.hsl.values.any { !it.isNeutral() } }),
    AdjustToolItem("Curves", "Curves", "adjust_tool_curves", Icons.AutoMirrored.Filled.ShowChart, isEdited = { p -> !p.curves.isNeutral() }),
    AdjustToolItem("Color Wheels", "Wheels", "adjust_tool_wheels", Icons.Default.Tune, isEdited = { p -> !p.colorWheels.isNeutral() })
)

@Composable
fun AdjustmentPanelView(
    state: EditorStateHolder,
    onClose: () -> Unit,
    onApply: () -> Unit
) {
    val context = LocalContext.current
    val themeState = LocalAppThemeState.current
    val isDark = MaterialTheme.colorScheme.background != BgLight
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val accentColor = themeState.activeGlowColor
    val params = state.currentAdjustParams
    val activeSubTool = state.activeAdjustSubTool
    var showPresetsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        state.onRefreshAdjustmentPresets(context)
    }

    val targetClip = state.activeAdjustTargetClip
    val targetLabel = when (targetClip?.trackType?.lowercase()) {
        "adjustment" -> "Layer: ${targetClip.name}"
        "overlay" -> "Overlay: ${targetClip.name}"
        "main" -> "Clip: ${targetClip.name}"
        else -> "Master Adjust"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("adjustment_panel_root"),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 1. Compact Header: Active Target + Add Adjustment Layer + Presets
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (targetClip?.trackType == "adjustment") Color(0xFFA855F7).copy(alpha = 0.22f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = targetLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (targetClip?.trackType == "adjustment") Color(0xFFD8B4FE) else accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .border(BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)), RoundedCornerShape(6.dp))
                        .clickable { state.onAddAdjustmentLayer() }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .testTag("adjust_add_layer_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add Adjustment Layer", tint = accentColor, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("Adj Layer", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = accentColor)
                }

                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { showPresetsDialog = true }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .testTag("adjust_presets_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.BookmarkBorder, contentDescription = "Color Presets", tint = textColor, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Presets", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                }
            }
        }

        // 2. CapCut-style Horizontal Tool Strip (Auto first, then Basic, Detail, Advanced)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            adjustTools.forEach { tool ->
                val isSelected = activeSubTool == tool.id
                val isModified = when {
                    tool.id == "Auto" -> state.autoAdjustBaseParams != null
                    tool.isLookPreset -> state.activeAdjustLookId == tool.id
                    else -> tool.isEdited(params)
                }
                Column(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) accentColor.copy(alpha = 0.16f) else Color.Transparent)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) accentColor else Color.Transparent,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable {
                            if (tool.isLookPreset) {
                                state.onSelectAdjustmentLook(tool.id)
                            } else {
                                state.onActiveAdjustSubToolChange(tool.id)
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag(tool.testTag),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = tool.icon,
                        contentDescription = tool.label,
                        tint = if (isSelected) accentColor else if (isModified) textColor else subTextColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tool.label,
                        fontSize = 8.sp,
                        fontWeight = if (isSelected || isModified) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) accentColor else if (isModified) textColor else subTextColor,
                        maxLines = 1
                    )
                }
            }
        }

        // 3. Active Tool Control Area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when (activeSubTool) {
                "Auto" -> AutoAdjustControlPane(
                    state = state,
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor
                )
                "CC 1", "CC 2", "CC 3", "HDR" -> {
                    val preset = AdjustmentLookPreset.fromId(activeSubTool) ?: AdjustmentLookPreset.CC1
                    LookPresetControlPane(
                        preset = preset,
                        intensityPct = if (state.activeAdjustLookId == preset.id) state.activeAdjustLookIntensity else 100f,
                        params = params,
                        onIntensityChange = state.onAdjustLookIntensityChange,
                        onUpdateParams = state.onUpdateColorAdjustParams,
                        onResetLook = { state.onResetSingleAdjust(preset.id) },
                        onResetField = state.onResetSingleAdjust,
                        textColor = textColor,
                        subTextColor = subTextColor,
                        accentColor = accentColor
                    )
                }
                "HSL" -> HslControlsPane(
                    params = params,
                    onUpdateParams = state.onUpdateColorAdjustParams,
                    onResetTool = { state.onResetSingleAdjust("HSL") },
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor
                )
                "Curves" -> CurvesControlsPane(
                    params = params,
                    onUpdateParams = state.onUpdateColorAdjustParams,
                    onResetTool = { state.onResetSingleAdjust("Curves") },
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor
                )
                "Color Wheels" -> ColorWheelsControlsPane(
                    params = params,
                    onUpdateParams = state.onUpdateColorAdjustParams,
                    onResetTool = { state.onResetSingleAdjust("Color Wheels") },
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor
                )
                else -> {
                    val tool = adjustTools.find { it.id == activeSubTool } ?: adjustTools[1]
                    ScalarAdjustSliderPane(
                        tool = tool,
                        value = tool.valueGetter(params),
                        onValueChange = { newVal ->
                            state.onUpdateColorAdjustParams(applyScalarValue(params, tool.id, newVal))
                        },
                        onResetSingle = { state.onResetSingleAdjust(tool.id) },
                        textColor = textColor,
                        subTextColor = subTextColor,
                        accentColor = accentColor
                    )
                }
            }
        }

        // 4. CapCut Mobile Bottom Bar: Apply to all | Reset  ---  ✕ | ✓
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = state.onApplyAdjustToAll,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("adjust_apply_to_all_button")
                ) {
                    Icon(Icons.Default.DoneAll, contentDescription = null, tint = textColor, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Apply to all", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = textColor)
                }

                TextButton(
                    onClick = state.onResetAllAdjust,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("adjust_reset_all_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = subTextColor, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Reset", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = subTextColor)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        state.onSetComparingOriginal(false)
                        onClose()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("adjust_discard_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Discard Adjustments", tint = subTextColor, modifier = Modifier.size(18.dp))
                }

                IconButton(
                    onClick = {
                        state.onSetComparingOriginal(false)
                        onApply()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("adjust_confirm_button")
                ) {
                    Icon(Icons.Default.Check, contentDescription = "Confirm Adjustments", tint = accentColor, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    if (showPresetsDialog) {
        AdjustmentPresetsDialog(
            presets = state.customAdjustmentPresets,
            onSavePreset = state.onSaveAdjustmentPreset,
            onApplyPreset = state.onApplyAdjustmentPreset,
            onDeletePreset = state.onDeleteAdjustmentPreset,
            onDismiss = { showPresetsDialog = false }
        )
    }
}

@Composable
private fun AutoAdjustControlPane(
    state: EditorStateHolder,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.18f))
                    .border(1.dp, accentColor, RoundedCornerShape(8.dp))
                    .clickable(enabled = !state.isAutoAdjustAnalyzing) { state.onTriggerAutoAdjust() }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("adjust_auto_trigger_button"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.isAutoAdjustAnalyzing) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = accentColor)
                } else {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = accentColor, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (state.autoAdjustBaseParams == null) "Auto Balance" else "Re-analyze",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Intensity ${state.autoAdjustIntensity.roundToInt()}%",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    modifier = Modifier.testTag("adjust_active_value_text")
                )
                SingleResetIconButton(
                    onClick = { state.onResetSingleAdjust("Auto") },
                    subTextColor = subTextColor,
                    contentDesc = "Reset Auto Adjust"
                )
            }
        }

        ThinSlider(
            value = state.autoAdjustIntensity,
            onValueChange = {
                if (state.autoAdjustBaseParams == null) {
                    state.onTriggerAutoAdjust()
                } else {
                    state.onAutoAdjustIntensityChange(it)
                }
            },
            valueRange = 0f..100f,
            activeColor = accentColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("adjust_auto_intensity_slider")
        )

        Text(
            text = "Balances exposure, contrast, white balance, and vibrance automatically.",
            fontSize = 9.sp,
            color = subTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ScalarAdjustSliderPane(
    tool: AdjustToolItem,
    value: Float,
    onValueChange: (Float) -> Unit,
    onResetSingle: () -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tool.id,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = textColor
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val rounded = value.roundToInt()
                val formatted = if (tool.minVal < 0f && rounded > 0) "+$rounded" else "$rounded"
                Text(
                    text = formatted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                    modifier = Modifier.testTag("adjust_active_value_text")
                )
                SingleResetIconButton(
                    onClick = onResetSingle,
                    subTextColor = subTextColor,
                    contentDesc = "Reset ${tool.id}"
                )
            }
        }

        ThinSlider(
            value = value.coerceIn(tool.minVal, tool.maxVal),
            onValueChange = onValueChange,
            valueRange = tool.minVal..tool.maxVal,
            activeColor = accentColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("adjust_active_slider")
        )

        val hintText = when (tool.id) {
            "Brightness" -> "Uniform light level (-50..+50). Use Exposure/Shadows if darks wash out."
            "Exposure" -> "EV light gain — brightens midtones & highlights while keeping blacks deep."
            "Temperature" -> "Left for cooler blues, right for warmer amber tones."
            "Highlights" -> "Recovers bright skies/skin (-50) or boosts specular glow (+50)."
            "Shadows" -> "Lifts dark shadow detail (+50) or deepens mood (-50)."
            "Sharpen" -> "Crisps edge definition cleanly without excessive haloing."
            "Clarity" -> "Shapes midtone local contrast for punchy or dreamy look."
            "Fade" -> "Lifts black floor for a matte film look."
            "Particles" -> "Adds subtle organic film grain across the frame."
            "Glow" -> "Soft highlight bloom / white glow around bright edges (0..100)."
            "HDR Detail" -> "Dual-scale 4K HDR micro-contrast and crisp edge clarity (0..100)."
            "Blur" -> "Smooth dreamy softness across the image (0..100)."
            else -> "Neutral starts at 0. Drag slider or tap Reset for 0."
        }
        Text(
            text = hintText,
            fontSize = 9.sp,
            color = subTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LookPresetControlPane(
    preset: AdjustmentLookPreset,
    intensityPct: Float,
    params: ColorAdjustParams,
    onIntensityChange: (Float) -> Unit,
    onUpdateParams: (ColorAdjustParams) -> Unit,
    onResetLook: () -> Unit,
    onResetField: (String) -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("adjust_look_pane"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Header row: Look name + calibrated style badge + reset look
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = preset.label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                Text(
                    text = preset.subtitle,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = subTextColor
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${intensityPct.roundToInt()}%",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    modifier = Modifier.testTag("adjust_look_intensity_value")
                )
                SingleResetIconButton(
                    onClick = onResetLook,
                    subTextColor = subTextColor,
                    contentDesc = "Reset ${preset.label}"
                )
            }
        }

        // Primary look intensity bar (0..100%)
        ThinSlider(
            value = intensityPct.coerceIn(0f, 100f),
            onValueChange = onIntensityChange,
            valueRange = 0f..100f,
            activeColor = accentColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("adjust_look_intensity_slider")
        )

        // Direct editable Glow, Sharpen, HDR & Shadows sliders
        CompactLookSliderRow(
            label = "Glow",
            value = params.bloom,
            valueRange = 0f..100f,
            signed = false,
            onValueChange = { onUpdateParams(params.copy(bloom = it.coerceIn(0f, 100f))) },
            onReset = { onResetField("Glow") },
            textColor = textColor,
            subTextColor = subTextColor,
            accentColor = accentColor,
            sliderTag = "adjust_look_glow_slider"
        )
        CompactLookSliderRow(
            label = "Sharpen",
            value = params.sharpen,
            valueRange = 0f..100f,
            signed = false,
            onValueChange = { onUpdateParams(params.copy(sharpen = it.coerceIn(0f, 100f))) },
            onReset = { onResetField("Sharpen") },
            textColor = textColor,
            subTextColor = subTextColor,
            accentColor = accentColor,
            sliderTag = "adjust_look_sharpen_slider"
        )
        CompactLookSliderRow(
            label = "HDR",
            value = params.hdr,
            valueRange = 0f..100f,
            signed = false,
            onValueChange = { onUpdateParams(params.copy(hdr = it.coerceIn(0f, 100f))) },
            onReset = { onResetField("HDR Detail") },
            textColor = textColor,
            subTextColor = subTextColor,
            accentColor = accentColor,
            sliderTag = "adjust_look_hdr_slider"
        )
        CompactLookSliderRow(
            label = "Shadows",
            value = params.shadows,
            valueRange = -50f..50f,
            signed = true,
            onValueChange = { onUpdateParams(params.copy(shadows = it.coerceIn(-50f, 50f))) },
            onReset = { onResetField("Shadows") },
            textColor = textColor,
            subTextColor = subTextColor,
            accentColor = accentColor,
            sliderTag = "adjust_look_shadows_slider"
        )
    }
}

@Composable
private fun CompactLookSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    signed: Boolean,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color,
    sliderTag: String
) {
    val rounded = value.roundToInt()
    val valueText = if (signed && rounded > 0) "+$rounded" else "$rounded"
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = subTextColor,
            maxLines = 1,
            modifier = Modifier.width(44.dp)
        )
        ThinSlider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            activeColor = accentColor,
            modifier = Modifier
                .weight(1f)
                .testTag(sliderTag)
        )
        Text(
            text = valueText,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            modifier = Modifier.width(24.dp)
        )
        SingleResetIconButton(
            onClick = onReset,
            subTextColor = subTextColor,
            contentDesc = "Reset $label"
        )
    }
}

private fun applyScalarValue(params: ColorAdjustParams, toolId: String, newVal: Float): ColorAdjustParams {
    return when (toolId) {
        "Brightness" -> params.copy(brightness = newVal.coerceIn(-50f, 50f))
        "Contrast" -> params.copy(contrast = newVal.coerceIn(-50f, 50f))
        "Saturation" -> params.copy(saturation = newVal.coerceIn(-50f, 50f))
        "Exposure" -> params.copy(exposure = newVal.coerceIn(-50f, 50f))
        "Temperature" -> params.copy(temperature = newVal.coerceIn(-50f, 50f))
        "Highlights" -> params.copy(highlights = newVal.coerceIn(-50f, 50f))
        "Shadows" -> params.copy(shadows = newVal.coerceIn(-50f, 50f))
        "Sharpen" -> params.copy(sharpen = newVal.coerceIn(0f, 100f))
        "Clarity" -> params.copy(clarity = newVal.coerceIn(-50f, 50f))
        "Fade" -> params.copy(fade = newVal.coerceIn(0f, 100f))
        "Particles" -> params.copy(grain = newVal.coerceIn(0f, 100f))
        "HDR Detail" -> params.copy(hdr = newVal.coerceIn(0f, 100f))
        "Glow" -> params.copy(bloom = newVal.coerceIn(0f, 100f))
        "Blur" -> params.copy(blur = newVal.coerceIn(0f, 100f))
        else -> params
    }
}
