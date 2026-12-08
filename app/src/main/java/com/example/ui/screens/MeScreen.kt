package com.example.ui.screens

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.R
import com.example.ui.theme.*
import com.example.utils.ProjectPersistenceManager
import com.example.utils.SavedEffectPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class ExportedAssetItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val mimeType: String,
    val contentUri: Uri?,
    val localFile: File?
)

private fun scanSavedExports(context: Context): List<ExportedAssetItem> {
    val results = mutableListOf<ExportedAssetItem>()
    val seenNames = mutableSetOf<String>()

    // 1. Scan MediaStore Movies for Glowmation exports
    try {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.MIME_TYPE
        )
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%Glowmation%")
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "Glowmation_${id}.mp4"
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                seenNames.add(name)
                results.add(
                    ExportedAssetItem(
                        id = "ms_$id",
                        name = name,
                        sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L),
                        modifiedMs = cursor.getLong(dateCol) * 1000L,
                        mimeType = cursor.getString(mimeCol) ?: "video/mp4",
                        contentUri = uri,
                        localFile = null
                    )
                )
            }
        }
    } catch (_: Exception) { }

    // 2. Scan internal/external app export folders (videos, AI audio, generated art, subtitles)
    val dirsToScan = listOfNotNull(
        context.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
        File(context.filesDir, "glowmation_exports"),
        File(context.filesDir, "ai_assets")
    )
    for (dir in dirsToScan) {
        if (!dir.exists() || !dir.isDirectory) continue
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.length() > 0L && !seenNames.contains(f.name)) {
                val ext = f.extension.lowercase()
                val mime = when (ext) {
                    "mp4", "mov" -> "video/mp4"
                    "wav", "mp3", "m4a" -> "audio/*"
                    "png", "jpg", "jpeg" -> "image/*"
                    "srt" -> "text/plain"
                    else -> "*/*"
                }
                val uri = try {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                } catch (_: Exception) {
                    null
                }
                results.add(
                    ExportedAssetItem(
                        id = f.absolutePath,
                        name = f.name,
                        sizeBytes = f.length(),
                        modifiedMs = f.lastModified(),
                        mimeType = mime,
                        contentUri = uri,
                        localFile = f
                    )
                )
            }
        }
    }
    return results.sortedByDescending { it.modifiedMs }
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024f
    if (kb < 1024f) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024f
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeScreen(
    refreshTrigger: Int = 0,
    onOpenPresetInEditor: (presetId: String, ratio: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background == BgDark
    val themeState = LocalAppThemeState.current

    var projectCount by remember { mutableIntStateOf(0) }
    var presets by remember { mutableStateOf<List<SavedEffectPreset>>(emptyList()) }
    var exports by remember { mutableStateOf<List<ExportedAssetItem>>(emptyList()) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var showPresetsSheet by remember { mutableStateOf(false) }
    var showDownloadsSheet by remember { mutableStateOf(false) }
    var showHelpSheet by remember { mutableStateOf(false) }

    LaunchedEffect(refreshTrigger, reloadNonce) {
        withContext(Dispatchers.IO) {
            projectCount = ProjectPersistenceManager.listProjects(context).size
            presets = ProjectPersistenceManager.listPresets(context)
            exports = scanSavedExports(context)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Profile Card
        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                colors = listOf(Color(0xFF0A0618), Color(0xFF1F1147))
                            )
                        )
                        .border(1.dp, themeState.activeGlowColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = "GM Logo",
                        modifier = Modifier.size(46.dp)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text("GM Motion Studio", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text("Creator Pro • Local Studio Workspace", fontSize = 12.sp, color = themeState.activeGlowColor)
                }
            }
        }

        val statColor = themeState.activeGlowColor

        // Stats Row (100% real counts from local persistence & exports)
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatBox(projectCount.toString(), "Projects", Modifier.weight(1f), statColor)
            StatBox(presets.size.toString(), "Presets", Modifier.weight(1f), MaterialTheme.colorScheme.onSurface)
            StatBox(exports.size.toString(), "Exports", Modifier.weight(1f), themeState.activeGlowColor)
        }

        // Settings Grid
        val items = remember(isDark, themeState.activeGlowColor, presets.size, exports.size) {
            listOf(
                ToolData(
                    name = "Theme & Style",
                    desc = "Colors, Fonts & Glow",
                    icon = Icons.Default.Palette,
                    color = themeState.activeGlowColor,
                    onClick = { themeState.showThemeSettingsDialog = true }
                ),
                ToolData(
                    name = "My Presets",
                    desc = "${presets.size} Saved Effects",
                    icon = Icons.Default.Star,
                    color = if (isDark) Gold else Color(0xFFD97706),
                    onClick = { showPresetsSheet = true }
                ),
                ToolData(
                    name = "Downloads",
                    desc = "${exports.size} Assets & Exports",
                    icon = Icons.Default.Download,
                    color = if (isDark) Color.White else PurpleDark,
                    onClick = {
                        reloadNonce++
                        showDownloadsSheet = true
                    }
                ),
                ToolData(
                    name = "Help & Support",
                    desc = "Editor User Guide",
                    icon = Icons.Default.Help,
                    color = if (isDark) PurpleGlow else PurpleDark,
                    onClick = { showHelpSheet = true }
                )
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (i in items.indices step 2) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ToolCard(tool = items[i], modifier = Modifier.weight(1f))
                    if (i + 1 < items.size) {
                        ToolCard(tool = items[i + 1], modifier = Modifier.weight(1f))
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    if (showPresetsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPresetsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("My Saved Presets (${presets.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(12.dp))
                if (presets.isEmpty()) {
                    Text(
                        "No saved presets yet. Save a preset from Templates or Creator Studio XML/JSON to reuse it anytime.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 360.dp)
                    ) {
                        items(presets, key = { it.id }) { preset ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(preset.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${preset.source} · ${preset.params.entries.take(3).joinToString(" · ") { "${it.key}: ${it.value}" }}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                showPresetsSheet = false
                                                onOpenPresetInEditor(preset.id, preset.params["ratio"] ?: "9:16")
                                            }
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Apply Preset", tint = themeState.activeGlowColor)
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        ProjectPersistenceManager.deletePreset(context, preset.id)
                                                    }
                                                    reloadNonce++
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete Preset", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showDownloadsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDownloadsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("Saved Exports & Assets (${exports.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(12.dp))
                if (exports.isEmpty()) {
                    Text(
                        "No exported videos or AI assets found yet. Export a project or generate an asset in AI Studio to see it here.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 380.dp)
                    ) {
                        items(exports, key = { it.id }) { item ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${formatBytesCompact(item.sizeBytes)} · ${item.mimeType}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (item.contentUri != null) {
                                            IconButton(
                                                onClick = {
                                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = item.mimeType
                                                        putExtra(Intent.EXTRA_STREAM, item.contentUri)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(Intent.createChooser(shareIntent, "Share ${item.name}"))
                                                }
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = "Share Export", tint = themeState.activeGlowColor)
                                            }
                                        }
                                        if (item.localFile != null) {
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            item.localFile.delete()
                                                        }
                                                        reloadNonce++
                                                    }
                                                }
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = "Delete File", tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showHelpSheet) {
        ModalBottomSheet(
            onDismissRequest = { showHelpSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Glowmation Studio Quick Guide", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("• Layers & Z-Order: Open Layers to select, rename, lock, hide, delete, or long-press drag tracks to reorder foreground/background.", fontSize = 12.sp)
                Text("• Crop & 1:1 Circle: Drag handles directly on the canvas or switch to Circle for true circular framing independent of canvas zoom.", fontSize = 12.sp)
                Text("• Motion Tracking: Place the target point, run sequential frame tracking, and toggle Stabilize or Lock Object with anti-zigzag smoothing.", fontSize = 12.sp)
                Text("• Cutout & Chroma Key: Each Main and Overlay clip maintains independent Cutout, Chroma Color, Feather, and Spill Suppression.", fontSize = 12.sp)
                Text("• Audio & Export: Audio tracks only accept verified audio streams with real decoded PCM waveforms and gap-free Media3 MP4 export.", fontSize = 12.sp)
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}

@Composable
fun StatBox(value: String, label: String, modifier: Modifier = Modifier, color: Color) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Spacer(modifier = Modifier.height(2.dp))
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
