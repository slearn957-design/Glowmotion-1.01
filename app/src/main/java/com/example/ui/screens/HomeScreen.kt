package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import com.example.utils.ProjectPersistenceManager
import com.example.utils.SavedProjectSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    refreshTrigger: Int = 0,
    onCreateClick: () -> Unit,
    onStudioClick: () -> Unit,
    onOpenAIStudio: () -> Unit = {},
    onOpenProject: (projectId: String, ratio: String) -> Unit = { _, _ -> },
    onLaunchTool: (ratio: String, toolName: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var savedProjects by remember { mutableStateOf<List<SavedProjectSummary>>(emptyList()) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTrigger, reloadNonce) {
        savedProjects = withContext(Dispatchers.IO) {
            ProjectPersistenceManager.listProjects(context)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(14.dp)
    ) {
        HeroCard(onCreateClick)
        androidx.compose.ui.viewinterop.AndroidView(factory = { com.example.astra.AstraTools().invoke(it) })

        Spacer(modifier = Modifier.height(18.dp))
        Text(
            "RECENT PROJECTS",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        RecentRow(
            savedProjects = savedProjects,
            onCreateClick = onCreateClick,
            onOpenProject = onOpenProject,
            onRenameProject = { id, newName ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        ProjectPersistenceManager.renameProject(context, id, newName)
                    }
                    reloadNonce++
                }
            },
            onDeleteProject = { id ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        ProjectPersistenceManager.deleteProject(context, id)
                    }
                    reloadNonce++
                }
            }
        )

        Spacer(modifier = Modifier.height(18.dp))
        Text(
            "TOOLS",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        ToolGrid(
            onStudioClick = onStudioClick,
            onOpenAIStudio = onOpenAIStudio,
            onLaunchTool = onLaunchTool
        )
    }
}

@Composable
fun HeroCard(onCreateClick: () -> Unit) {
    val themeState = LocalAppThemeState.current
    val isWhiteTheme = themeState.themeMode == AppThemeMode.WHITE
    val isDark = MaterialTheme.colorScheme.background == BgDark && !isWhiteTheme

    val cardColors = if (isWhiteTheme) {
        listOf(
            Color(0xFFFFFBEB),
            Color(0xFFFEF3C7),
            Color(0xFFFDE68A)
        )
    } else if (isDark) {
        listOf(
            themeState.activeGlowColor.copy(alpha = 0.10f),
            Color(0xFF202226),
            Color(0xFF17191C)
        )
    } else {
        listOf(
            themeState.activeGlowColor.copy(alpha = 0.35f),
            MaterialTheme.colorScheme.surface
        )
    }

    val buttonGradient = listOf(
        themeState.activeGlowColor,
        themeState.activeGlowColor.copy(alpha = 0.85f)
    )
    val buttonContentColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) {
        Color(0xFF0F172A)
    } else {
        Color.White
    }

    val cardTitleColor = if (isWhiteTheme) Color(0xFF0F172A) else Color.White
    val cardSubtitleColor = if (isWhiteTheme) Color(0xFF334155) else Color.White.copy(alpha = 0.85f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                brush = Brush.linearGradient(colors = cardColors)
            )
            .clickable { onCreateClick() }
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Column {
                Text(
                    "Create New Project",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = cardTitleColor
                    )
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    "Start with a photo or video. Add layers, sound and keyframes.",
                    fontSize = 11.sp,
                    color = cardSubtitleColor,
                    lineHeight = 14.sp
                )
            }

            Button(
                onClick = onCreateClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier
                    .width(160.dp)
                    .height(42.dp)
                    .enchantedGlow(
                        glowColor = themeState.activeGlowColor,
                        isGlowActive = themeState.isGlowEnabled,
                        cornerRadius = 9.dp
                    )
                    .background(
                        brush = Brush.linearGradient(colors = buttonGradient),
                        shape = RoundedCornerShape(9.dp)
                    )
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = buttonContentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Create Project",
                    color = buttonContentColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
fun RecentRow(
    savedProjects: List<SavedProjectSummary>,
    onCreateClick: () -> Unit,
    onOpenProject: (String, String) -> Unit,
    onRenameProject: (String, String) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    val themeState = LocalAppThemeState.current
    val newActionColor = themeState.activeGlowColor
    var renameTarget by remember { mutableStateOf<SavedProjectSummary?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SavedProjectSummary?>(null) }

    if (renameTarget != null) {
        val target = renameTarget!!
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Project", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("Project Name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = renameDraft.trim()
                        if (cleaned.isNotEmpty()) {
                            onRenameProject(target.id, cleaned)
                        }
                        renameTarget = null
                    }
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (deleteTarget != null) {
        val target = deleteTarget!!
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Project?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = { Text("\"${target.name}\" and its local timeline state will be removed.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteProject(target.id)
                        deleteTarget = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(
                modifier = Modifier
                    .width(72.dp)
                    .height(82.dp)
                    .clickable { onCreateClick() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Create New", tint = newActionColor, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("New", fontSize = 10.sp, color = newActionColor, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (savedProjects.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .width(184.dp)
                        .height(82.dp)
                        .clickable { onCreateClick() },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "No Saved Projects Yet",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Tap + New to create or import media.",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(savedProjects, key = { it.id }) { project ->
                var menuExpanded by remember { mutableStateOf(false) }
                val iconTint = if (themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else themeState.activeGlowColor
                val icon = if (project.mainMediaType.equals("Photo", ignoreCase = true)) Icons.Default.Image else Icons.Default.Movie
                val formattedTime = remember(project.updatedAtMs) {
                    SimpleDateFormat("MMM d", Locale.US).format(Date(project.updatedAtMs))
                }

                Card(
                    modifier = Modifier
                        .width(142.dp)
                        .height(82.dp)
                        .clickable { onOpenProject(project.id, project.ratio) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Box(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
                                    Surface(
                                        color = iconTint.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text(
                                            text = project.ratio,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = iconTint,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }

                                Box {
                                    IconButton(
                                        onClick = { menuExpanded = true },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = "Project Actions",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Open") },
                                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            onClick = {
                                                menuExpanded = false
                                                onOpenProject(project.id, project.ratio)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Rename") },
                                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            onClick = {
                                                menuExpanded = false
                                                renameDraft = project.name
                                                renameTarget = project
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                deleteTarget = project
                                            }
                                        )
                                    }
                                }
                            }

                            Column {
                                Text(
                                    text = project.name,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${project.layerCount} layers · $formattedTime",
                                    fontSize = 8.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

data class RecentItemData(val name: String, val icon: ImageVector, val color: Color)

@Composable
fun ToolGrid(
    onStudioClick: () -> Unit,
    onOpenAIStudio: () -> Unit,
    onLaunchTool: (String, String) -> Unit
) {
    val themeState = LocalAppThemeState.current
    val accent = themeState.activeGlowColor

    val tools = remember(accent, onStudioClick, onOpenAIStudio, onLaunchTool) {
        listOf(
            ToolData("AI Lab Studio", "Generate & Enhance", Icons.Default.AutoAwesome, accent) { onOpenAIStudio() },
            ToolData("Creator Studio", "Animate & Build", Icons.Default.ColorLens, accent) { onStudioClick() },
            ToolData("Motion Blur", "Smooth FX", Icons.Default.CameraAlt, accent) { onLaunchTool("9:16", "Motion Blur") },
            ToolData("Motion Track", "AI Tracking", Icons.Default.Star, accent) { onLaunchTool("9:16", "Motion Track") },
            ToolData("AI Voice Clean", "Enhance Audio", Icons.Default.Mic, accent) { onLaunchTool("9:16", "Sound") }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in tools.indices step 2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolCard(tool = tools[i], modifier = Modifier.weight(1f))
                if (i + 1 < tools.size) {
                    ToolCard(tool = tools[i + 1], modifier = Modifier.weight(1f))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
fun ToolCard(tool: ToolData, modifier: Modifier = Modifier) {
    val iconColor = tool.color

    Card(
        modifier = modifier.clickable { tool.onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(10.dp)
        ) {
            Icon(tool.icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                tool.name,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                tool.desc,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

data class ToolData(val name: String, val desc: String, val icon: ImageVector, val color: Color, val onClick: () -> Unit = {})
