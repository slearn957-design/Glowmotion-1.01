package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import com.example.utils.ProjectPersistenceManager
import com.example.utils.SavedEffectPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

private fun normalizePresetKey(rawKey: String): String {
    return when (rawKey.trim().lowercase()) {
        "title", "presetname", "preset_name" -> "name"
        "aspect", "aspectratio", "aspect_ratio" -> "ratio"
        "speedmultiplier", "speed_multiplier", "playbackspeed", "playback_speed" -> "speed"
        "colorfilter", "color_filter", "lut" -> "filter"
        "fx", "effectname", "effect_name" -> "effect"
        "caption", "subtitle", "label" -> "text"
        "colorbrightness", "color_brightness" -> "brightness"
        "colorcontrast", "color_contrast" -> "contrast"
        "colorsaturation", "color_saturation" -> "saturation"
        "imagesharpness", "image_sharpness" -> "sharpness"
        else -> rawKey.trim().lowercase()
    }
}

/**
 * Parses Glowmation XML, Alight Motion XML, JSON, or key=value preset snippets into a SavedEffectPreset.
 * Returns null if the snippet is empty or contains no recognized preset parameters.
 */
fun parseTemplatePresetCode(rawCode: String): SavedEffectPreset? {
    val cleanedInput = rawCode
        .removePrefix("\uFEFF")
        .replace(Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL)), " ")
        .replace(Regex("<\\?.*?\\?>", setOf(RegexOption.DOT_MATCHES_ALL)), " ")
        .trim()
    if (cleanedInput.isEmpty()) return null

    val params = mutableMapOf<String, String>()
    var presetName = "Custom XML Preset"

    fun recordParam(rawKey: String, rawValue: String) {
        val v = rawValue.trim()
        if (v.isBlank()) return
        val k = normalizePresetKey(rawKey)
        if (k == "name") {
            presetName = v
        } else if (k.isNotBlank()) {
            params[k] = v
        }
    }

    // 1. JSON format (flat or nested {"name":..., "params": {...}})
    if (cleanedInput.startsWith("{")) {
        try {
            val obj = JSONObject(cleanedInput)
            val keysIter = obj.keys()
            while (keysIter.hasNext()) {
                val key = keysIter.next()
                val nested = obj.optJSONObject(key)
                if (nested != null) {
                    val nestedIter = nested.keys()
                    while (nestedIter.hasNext()) {
                        val nk = nestedIter.next()
                        recordParam(nk, nested.optString(nk, ""))
                    }
                } else {
                    recordParam(key, obj.optString(key, ""))
                }
            }
        } catch (_: Exception) {
            return null
        }
    } else if (cleanedInput.contains("<") && cleanedInput.contains(">")) {
        // 2. XML attribute / tag parser (Glowmation <preset .../>, <property name="k" value="v"/>, Alight Motion <scene>/<effect>)
        val propRegex1 = Regex("""<(?:property|param)\b[^>]*\bname\s*=\s*["']([^"']+)["'][^>]*\bvalue\s*=\s*["']([^"']+)["'][^>]*/?>""", RegexOption.IGNORE_CASE)
        val propRegex2 = Regex("""<(?:property|param)\b[^>]*\bvalue\s*=\s*["']([^"']+)["'][^>]*\bname\s*=\s*["']([^"']+)["'][^>]*/?>""", RegexOption.IGNORE_CASE)
        propRegex1.findAll(cleanedInput).forEach { match ->
            recordParam(match.groupValues[1], match.groupValues[2])
        }
        propRegex2.findAll(cleanedInput).forEach { match ->
            recordParam(match.groupValues[2], match.groupValues[1])
        }
        val withoutPropTags = propRegex2.replace(propRegex1.replace(cleanedInput, " "), " ")

        val attrRegex = Regex("""([\w:-]+)\s*=\s*["']([^"']+)["']""")
        attrRegex.findAll(withoutPropTags).forEach { match ->
            val rawK = match.groupValues[1].substringAfterLast(':').lowercase()
            val v = match.groupValues[2].trim()
            if (rawK == "id" && v.contains("alightcreative", ignoreCase = true) && !params.containsKey("effect")) {
                val effectShort = v.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                if (effectShort.isNotBlank()) params["effect"] = effectShort
            } else {
                recordParam(rawK, v)
            }
        }
        val tagRegex = Regex("""<([\w:-]+)>([^<]+)</\1>""")
        tagRegex.findAll(withoutPropTags).forEach { match ->
            val rawK = match.groupValues[1].substringAfterLast(':')
            val v = match.groupValues[2].trim()
            recordParam(rawK, v)
        }
        // Derive ratio from XML width/height when ratio attribute wasn't explicit
        if (!params.containsKey("ratio")) {
            val w = params["width"]?.toIntOrNull()
            val h = params["height"]?.toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) {
                params["ratio"] = when {
                    w * 16 == h * 9 -> "9:16"
                    w * 9 == h * 16 -> "16:9"
                    w == h -> "1:1"
                    w * 3 == h * 4 -> "4:3"
                    else -> "Custom_${w}_${h}"
                }
            }
        }
    } else {
        // 3. Key=value / key:value lines
        cleanedInput.lines().forEach { line ->
            val sepIdx = line.indexOf('=').takeIf { it > 0 } ?: line.indexOf(':').takeIf { it > 0 } ?: -1
            if (sepIdx > 0) {
                val k = line.substring(0, sepIdx).trim()
                val v = line.substring(sepIdx + 1).trim()
                recordParam(k, v)
            }
        }
    }

    val recognizedKeys = setOf("filter", "effect", "brightness", "contrast", "saturation", "sharpness", "speed", "text", "ratio")
    val filtered = params.filterKeys { it in recognizedKeys }
    if (filtered.isEmpty()) return null

    return SavedEffectPreset(
        id = UUID.randomUUID().toString(),
        name = presetName,
        source = "Creator Studio XML",
        params = filtered,
        createdAtMs = System.currentTimeMillis()
    )
}

@Composable
fun CreatorStudioScreen(
    onLaunchTool: (toolName: String) -> Unit = {},
    onApplyPreset: (presetId: String, ratio: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == BgDark

    var code by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isErrorMessage by remember { mutableStateOf(false) }

    val xmlFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val content = withContext(Dispatchers.IO) {
                    val raw = try {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    } catch (_: Exception) {
                        null
                    } ?: try {
                        context.contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream()?.bufferedReader()?.use { it.readText() }
                    } catch (_: Exception) {
                        null
                    } ?: uri.path?.let { p ->
                        try { java.io.File(p).takeIf { it.exists() }?.readText() } catch (_: Exception) { null }
                    }
                    raw?.removePrefix("\uFEFF")
                }
                if (!content.isNullOrBlank()) {
                    code = content.take(512_000)
                    isErrorMessage = false
                    statusMessage = "Loaded preset file (${code.length} chars). Tap Apply to load into Editor."
                } else {
                    isErrorMessage = true
                    statusMessage = "Unable to read text from selected file."
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text("Creator Studio 🎨", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(modifier = Modifier.height(4.dp))
        Text("Edit, animate & build your project", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Spacer(modifier = Modifier.height(24.dp))

        val items = remember(isDark, onLaunchTool) {
            listOf(
                ToolData("CC", "", Icons.Default.ColorLens, if (isDark) PurpleLight else PurpleDark) { onLaunchTool("Filter") },
                ToolData("Text", "", Icons.Default.Title, if (isDark) Color.White else PurplePrimary) { onLaunchTool("Text") },
                ToolData("Effects", "", Icons.Default.FlashOn, if (isDark) PurpleGlow else PurpleDark) { onLaunchTool("Effects") },
                ToolData("Animation", "", Icons.Default.FlashOn, if (isDark) PurpleLight else PurplePrimary) { onLaunchTool("Position") },
                ToolData("Shake Effects", "", Icons.Default.Waves, if (isDark) Color.White else PurpleDark) { onLaunchTool("Shake") },
                ToolData("Quality / Adj.", "", Icons.Default.Tune, if (isDark) PurpleGlow else PurplePrimary) { onLaunchTool("Adjustment") }
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (i in items.indices step 2) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StudioBtn(tool = items[i], modifier = Modifier.weight(1f))
                    if (i + 1 < items.size) {
                        StudioBtn(tool = items[i + 1], modifier = Modifier.weight(1f))
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Code, contentDescription = null, tint = if (isDark) PurpleLight else PurpleDark)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Template Code", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        statusMessage = null
                    },
                    placeholder = {
                        Text(
                            "Paste XML or JSON preset, e.g.\n<preset name=\"Neon\" filter=\"Vapor\" effect=\"Cold Blue\" speed=\"1.2\" />",
                            fontSize = 11.sp
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        focusedBorderColor = if (isDark) PurpleLight else PurpleDark,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    ),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = if (isDark) Color.White else PurpleDark,
                        fontSize = 12.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                )

                if (statusMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = statusMessage!!,
                        fontSize = 11.sp,
                        color = if (isErrorMessage) MaterialTheme.colorScheme.error else Color(0xFF10B981)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(
                        onClick = {
                            xmlFilePicker.launch(arrayOf("text/*", "application/xml", "text/xml", "application/json", "application/octet-stream", "*/*"))
                        },
                        contentPadding = PaddingValues(vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(38.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Upload XML", color = if (isDark) PurpleLight else PurpleDark)
                    }
                    Button(
                        onClick = {
                            val parsed = parseTemplatePresetCode(code)
                            if (parsed == null) {
                                isErrorMessage = true
                                statusMessage = "Enter valid XML/JSON preset attributes (filter, effect, brightness, contrast, speed, ratio, or text)."
                            } else {
                                scope.launch {
                                    val savedOk = withContext(Dispatchers.IO) {
                                        ProjectPersistenceManager.savePreset(context, parsed)
                                    }
                                    if (savedOk) {
                                        isErrorMessage = false
                                        statusMessage = "Preset '${parsed.name}' saved!"
                                        onApplyPreset(parsed.id, parsed.params["ratio"] ?: "9:16")
                                    } else {
                                        isErrorMessage = true
                                        statusMessage = "Could not save preset to local storage."
                                    }
                                }
                            }
                        },
                        contentPadding = PaddingValues(vertical = 0.dp),
                        modifier = Modifier.weight(0.8f).height(38.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (isDark) PurplePrimary else PurpleDark),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Apply", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun StudioBtn(tool: ToolData, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.clickable { tool.onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 20.dp, horizontal = 10.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(tool.icon, contentDescription = null, tint = tool.color, modifier = Modifier.size(26.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text(tool.name, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}
