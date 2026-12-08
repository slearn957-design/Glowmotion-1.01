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

/**
 * Parses Glowmation XML, JSON, or key=value preset snippets into a SavedEffectPreset.
 * Returns null if the snippet is empty or contains no recognized preset parameters.
 */
fun parseTemplatePresetCode(rawCode: String): SavedEffectPreset? {
    val trimmed = rawCode.trim()
    if (trimmed.isEmpty()) return null

    val params = mutableMapOf<String, String>()
    var presetName = "Custom XML Preset"

    // 1. JSON format
    if (trimmed.startsWith("{")) {
        try {
            val obj = JSONObject(trimmed)
            presetName = obj.optString("name", presetName).ifBlank { presetName }
            listOf("filter", "effect", "brightness", "contrast", "saturation", "sharpness", "speed", "text", "ratio")
                .forEach { key ->
                    if (obj.has(key)) {
                        val v = obj.optString(key, "")
                        if (v.isNotBlank()) params[key] = v
                    }
                }
        } catch (_: Exception) {
            return null
        }
    } else if (trimmed.contains("<") && trimmed.contains(">")) {
        // 2. XML attribute / tag parser (e.g. <preset name="..." filter="Vapor" effect="Cold Blue" speed="1.2" />)
        val attrRegex = Regex("""(\w+)\s*=\s*["']([^"']+)["']""")
        attrRegex.findAll(trimmed).forEach { match ->
            val k = match.groupValues[1].lowercase()
            val v = match.groupValues[2].trim()
            if (k == "name" && v.isNotBlank()) {
                presetName = v
            } else if (v.isNotBlank()) {
                params[k] = v
            }
        }
        val tagRegex = Regex("""<(\w+)>([^<]+)</\1>""")
        tagRegex.findAll(trimmed).forEach { match ->
            val k = match.groupValues[1].lowercase()
            val v = match.groupValues[2].trim()
            if (k == "name" && v.isNotBlank()) {
                presetName = v
            } else if (v.isNotBlank()) {
                params[k] = v
            }
        }
    } else {
        // 3. Key=value / key:value lines
        trimmed.lines().forEach { line ->
            val sepIdx = line.indexOf('=').takeIf { it > 0 } ?: line.indexOf(':').takeIf { it > 0 } ?: -1
            if (sepIdx > 0) {
                val k = line.substring(0, sepIdx).trim().lowercase()
                val v = line.substring(sepIdx + 1).trim()
                if (k == "name" && v.isNotBlank()) {
                    presetName = v
                } else if (v.isNotBlank()) {
                    params[k] = v
                }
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
                    try {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (!content.isNullOrBlank()) {
                    code = content.take(12_000)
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
                            xmlFilePicker.launch(arrayOf("text/*", "application/xml", "application/json", "*/*"))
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
