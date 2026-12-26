package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

data class EditorLaunchRequest(
    val ratio: String = "9:16",
    val projectId: String? = null,
    val initialTool: String? = null,
    val presetId: String? = null
)

@Composable
fun MainAppScreen(
    isDarkTheme: Boolean,
    onThemeToggle: () -> Unit,
    isScreenFocused: Boolean = true,
    onNavigateToEditor: (EditorLaunchRequest) -> Unit
) {
    var selectedTab by remember { mutableStateOf("home") }
    var showProjectModal by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(1) }
    var hasCompletedInitialFocus by remember { mutableStateOf(false) }

    LaunchedEffect(isScreenFocused, selectedTab) {
        if (isScreenFocused) {
            if (!hasCompletedInitialFocus) {
                hasCompletedInitialFocus = true
            } else {
                refreshTick++
            }
        }
    }

    Scaffold(
        topBar = {
            if (selectedTab != "templates") {
                TopBar(isDarkTheme = isDarkTheme, onThemeToggle = onThemeToggle)
            }
        },
        bottomBar = {
            CustomBottomNav(
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it },
                onCenterClick = { showProjectModal = true }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = if (selectedTab != "templates") innerPadding.calculateTopPadding() else 0.dp,
                    bottom = if (selectedTab != "templates") innerPadding.calculateBottomPadding() else 0.dp
                )
        ) {
            when (selectedTab) {
                "home" -> HomeScreen(
                    refreshTrigger = refreshTick,
                    onCreateClick = { showProjectModal = true },
                    onStudioClick = { selectedTab = "creator" },
                    onOpenAIStudio = { selectedTab = "ai" },
                    onOpenProject = { projectId, ratio ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, projectId = projectId))
                    },
                    onLaunchTool = { ratio, toolName ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, initialTool = toolName))
                    }
                )
                "templates" -> TemplatesScreen(
                    onUseTemplate = { presetId, ratio ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, presetId = presetId))
                    }
                )
                "ai" -> AIStudioScreen(
                    onOpenProjectInEditor = { projectId, ratio, tool ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, projectId = projectId, initialTool = tool))
                    }
                )
                "me" -> MeScreen(
                    refreshTrigger = refreshTick,
                    onOpenPresetInEditor = { presetId, ratio ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, presetId = presetId))
                    },
                    onOpenAssetProjectInEditor = { projectId, ratio, tool ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, projectId = projectId, initialTool = tool))
                    }
                )
                "creator" -> CreatorStudioScreen(
                    onLaunchTool = { toolName ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = "9:16", initialTool = toolName))
                    },
                    onApplyPreset = { presetId, ratio ->
                        onNavigateToEditor(EditorLaunchRequest(ratio = ratio, presetId = presetId))
                    }
                )
            }
        }
    }

    if (showProjectModal) {
        CreateProjectModal(
            onDismiss = { showProjectModal = false },
            onCreate = { ratio, _ ->
                showProjectModal = false
                onNavigateToEditor(EditorLaunchRequest(ratio = ratio))
            }
        )
    }
}

@Composable
fun TopBar(
    isDarkTheme: Boolean,
    onThemeToggle: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 16.dp, bottom = 8.dp)
            .height(58.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Glowmotion",
                fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                fontSize = 20.sp,
                letterSpacing = (-0.5).sp,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Theme Studio Palette button
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, themeState.activeGlowColor.copy(alpha = 0.5f)),
                modifier = Modifier
                    .size(34.dp)
                    .clickable { themeState.showThemeSettingsDialog = true }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Palette,
                        contentDescription = "Theme Studio",
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // PRO badge
            val proBadgeGradient = Brush.linearGradient(
                listOf(themeState.activeGlowColor, themeState.activeGlowColor.copy(alpha = 0.75f))
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .background(
                        proBadgeGradient,
                        RoundedCornerShape(20.dp)
                    )
            ) {
                val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE
                Text(
                    "PRO",
                    fontSize = 10.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                    color = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
            
            // Options icon - also triggers theme studio
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .size(34.dp)
                    .clickable { themeState.showThemeSettingsDialog = true }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "More",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun CustomBottomNav(
    selectedTab: String,
    onTabSelected: (String) -> Unit,
    onCenterClick: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val isTemplates = selectedTab == "templates"
    val bgColor = if (isTemplates) Color.Black.copy(alpha = 0.65f) else MaterialTheme.colorScheme.background
    val elevation = if (isTemplates) 0.dp else 8.dp

    Surface(
        color = bgColor,
        modifier = Modifier.fillMaxWidth(),
        shadowElevation = elevation
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavItem("home", "Home", Icons.Default.Home, selectedTab, isTemplates, onTabSelected)
            NavItem("templates", "Templates", Icons.Default.Movie, selectedTab, isTemplates, onTabSelected)
            
            // Center Add Button with glowing enchanted theme gradient
            val centerBtnGradient = Brush.linearGradient(
                listOf(themeState.activeGlowColor, themeState.activeGlowColor.copy(alpha = 0.85f))
            )
            val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .enchantedGlow(
                        glowColor = themeState.activeGlowColor,
                        isGlowActive = themeState.isGlowEnabled,
                        cornerRadius = 18.dp
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .background(centerBtnGradient)
                    .clickable { onCenterClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Create",
                    tint = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            
            NavItem("ai", "AI Studio", Icons.Default.AutoAwesome, selectedTab, isTemplates, onTabSelected)
            NavItem("me", "Me", Icons.Default.Person, selectedTab, isTemplates, onTabSelected)
        }
    }
}

@Composable
fun NavItem(
    id: String,
    label: String,
    icon: ImageVector,
    selectedTab: String,
    isTemplates: Boolean,
    onClick: (String) -> Unit
) {
    val themeState = LocalAppThemeState.current
    val isSelected = selectedTab == id
    val isWhiteTheme = themeState.themeMode == AppThemeMode.WHITE

    val color = when {
        isSelected -> themeState.activeGlowColor
        isTemplates -> Color.White.copy(alpha = 0.75f)
        isWhiteTheme -> Color(0xFF64748B)
        else -> Color(0xFF94A3B8)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .clickable { onClick(id) }
            .padding(8.dp)
            .width(60.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = color,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = color,
            fontWeight = if (isSelected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateProjectModal(
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit
) {
    val themeState = LocalAppThemeState.current
    var selectedRatio by remember { mutableStateOf("9:16") }
    var customWidth by remember { mutableStateOf("1080") }
    var customHeight by remember { mutableStateOf("1920") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Create Project", 
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            
            Spacer(modifier = Modifier.height(14.dp))
            
            // Compact Aspect Ratios Row / Grid
            val ratios = listOf("9:16", "16:9", "1:1", "4:3")
            Row(
                modifier = Modifier.fillMaxWidth(), 
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ratios.forEach { ratio ->
                    CompactRatioCard(
                        ratio = ratio,
                        selected = selectedRatio == ratio,
                        modifier = Modifier.weight(1f)
                    ) { selectedRatio = ratio }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Custom Aspect Ratio Pill
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selectedRatio == "Custom") themeState.activeGlowColor.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, 
                    if (selectedRatio == "Custom") themeState.activeGlowColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clickable { selectedRatio = "Custom" }
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AspectRatio,
                        contentDescription = null,
                        tint = if (selectedRatio == "Custom") themeState.activeGlowColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "Custom Aspect Ratio",
                        fontSize = 12.sp,
                        fontWeight = if (selectedRatio == "Custom") androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium,
                        color = if (selectedRatio == "Custom") themeState.activeGlowColor else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            // Custom Height/Width Inputs
            if (selectedRatio == "Custom") {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customWidth,
                        onValueChange = { newVal -> if (newVal.all { it.isDigit() }) customWidth = newVal },
                        label = { Text("Width", fontSize = 11.sp) },
                        placeholder = { Text("1080", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).height(52.dp)
                    )
                    OutlinedTextField(
                        value = customHeight,
                        onValueChange = { newVal -> if (newVal.all { it.isDigit() }) customHeight = newVal },
                        label = { Text("Height", fontSize = 11.sp) },
                        placeholder = { Text("1920", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).height(52.dp)
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(18.dp))
            
            val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE
            Row(
                modifier = Modifier.fillMaxWidth(), 
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(vertical = 0.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Text("Cancel", fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                }
                Button(
                    onClick = { 
                        val finalRatio = if (selectedRatio == "Custom") {
                            val w = customWidth.toIntOrNull() ?: 1080
                            val h = customHeight.toIntOrNull() ?: 1920
                            "Custom_${w}_${h}"
                        } else {
                            selectedRatio
                        }
                        onCreate(finalRatio, "2D") 
                    },
                    contentPadding = PaddingValues(vertical = 0.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .enchantedGlow(
                            glowColor = themeState.activeGlowColor,
                            isGlowActive = themeState.isGlowEnabled,
                            cornerRadius = 10.dp
                        ),
                    colors = ButtonDefaults.buttonColors(containerColor = themeState.activeGlowColor)
                ) {
                    Text(
                        "Create", 
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, 
                        color = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun CompactRatioCard(
    ratio: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val borderColor = if (selected) themeState.activeGlowColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    val bgColor = if (selected) themeState.activeGlowColor.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant
    
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = androidx.compose.foundation.BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .height(64.dp)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Visual ratio shape preview
            val shapeW = when (ratio) {
                "9:16" -> 10.dp
                "16:9" -> 20.dp
                "1:1" -> 14.dp
                "4:3" -> 18.dp
                else -> 14.dp
            }
            val shapeH = when (ratio) {
                "9:16" -> 18.dp
                "16:9" -> 11.dp
                "1:1" -> 14.dp
                "4:3" -> 13.dp
                else -> 14.dp
            }
            Box(
                modifier = Modifier
                    .size(width = shapeW, height = shapeH)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                ratio, 
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium,
                fontSize = 11.sp
            )
        }
    }
}
