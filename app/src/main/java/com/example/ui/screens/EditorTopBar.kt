package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*

@Composable
fun EditorTopBar(
    selectedResolution: String,
    onResolutionChange: (String) -> Unit,
    selectedFps: String,
    onFpsChange: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onExportClick: () -> Unit
) {
    val themeState = LocalAppThemeState.current
    val isLight = themeState.themeMode.isLight
    val topBarBg = if (isLight) Color(0xFFFFFFFF) else Color(0xFF0F0F0F)
    val titleTextColor = if (isLight) Color(0xFF0F172A) else Color.White
    val chipBg = if (isLight) Color(0xFFF1F5F9) else Color(0xFF1E1E1E)
    val chipText = if (isLight) Color(0xFF0F172A) else Color.White

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(topBarBg)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left: Back Arrow & Title
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier
                    .background(chipBg, CircleShape)
                    .border(1.dp, themeState.activeGlowColor.copy(alpha = 0.35f), CircleShape)
                    .size(36.dp)
                    .testTag("back_button")
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = themeState.activeGlowColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(themeState.activeGlowColor)
                )
                Text(
                    text = "Editing Core",
                    color = themeState.activeGlowColor,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp,
                    letterSpacing = 0.5.sp
                )
            }
        }

        // Center: Dropdown Selectors for Resolution (420P-4K) and Frame Rate (10-120 FPS)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Resolution Dropdown Button
            Box(modifier = Modifier.wrapContentSize(Alignment.TopCenter)) {
                var expandedRes by remember { mutableStateOf(false) }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(chipBg)
                        .border(1.dp, themeState.activeGlowColor.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                        .clickable { expandedRes = !expandedRes }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("resolution_dropdown_button")
                ) {
                    Text(
                        text = selectedResolution.uppercase(),
                        color = themeState.activeGlowColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Dropdown Arrow",
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(16.dp)
                    )
                }

                DropdownMenu(
                    expanded = expandedRes,
                    onDismissRequest = { expandedRes = false },
                    modifier = Modifier
                        .background(if (isLight) Color(0xFFFFFFFF) else Color(0xFF161616))
                        .border(width = 1.dp, color = themeState.activeGlowColor.copy(alpha = 0.5f), shape = RoundedCornerShape(8.dp))
                ) {
                    listOf("420P", "720P", "1080P", "2K", "4K").forEach { res ->
                        val isSelected = selectedResolution.equals(res, ignoreCase = true)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = res,
                                    color = if (isSelected) themeState.activeGlowColor else chipText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            },
                            onClick = {
                                onResolutionChange(res)
                                expandedRes = false
                            },
                            modifier = Modifier.testTag("resolution_" + res.lowercase())
                        )
                    }
                }
            }

            // FPS Dropdown Button
            Box(modifier = Modifier.wrapContentSize(Alignment.TopCenter)) {
                var expandedFps by remember { mutableStateOf(false) }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(chipBg)
                        .border(1.dp, themeState.activeGlowColor.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                        .clickable { expandedFps = !expandedFps }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("fps_dropdown_button")
                ) {
                    Text(
                        text = "${selectedFps}FPS",
                        color = themeState.activeGlowColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "FPS Dropdown Arrow",
                        tint = themeState.activeGlowColor,
                        modifier = Modifier.size(16.dp)
                    )
                }

                DropdownMenu(
                    expanded = expandedFps,
                    onDismissRequest = { expandedFps = false },
                    modifier = Modifier
                        .background(if (isLight) Color(0xFFFFFFFF) else Color(0xFF161616))
                        .border(width = 1.dp, color = themeState.activeGlowColor.copy(alpha = 0.5f), shape = RoundedCornerShape(8.dp))
                ) {
                    listOf("60", "30", "24", "20", "10").forEach { fpsVal ->
                        val isSelected = selectedFps == fpsVal
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "$fpsVal FPS",
                                    color = if (isSelected) themeState.activeGlowColor else chipText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            },
                            onClick = {
                                onFpsChange(fpsVal)
                                expandedFps = false
                            },
                            modifier = Modifier.testTag("fps_$fpsVal")
                        )
                    }
                }
            }
        }

        // Right: Quick Export button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val themeState = LocalAppThemeState.current
            val exportTextColor = if (themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE) Color(0xFF0F172A) else Color.White

            // Quick Export button with Enchanted Glow
            Button(
                onClick = onExportClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = themeState.activeGlowColor,
                    contentColor = exportTextColor
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(32.dp)
                    .enchantedGlow(
                        glowColor = themeState.activeGlowColor,
                        radius = 8.dp,
                        enabled = themeState.isGlowEnabled
                    )
                    .testTag("export_button"),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = "Export icon",
                        tint = exportTextColor,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        "EXPORT",
                        color = exportTextColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
