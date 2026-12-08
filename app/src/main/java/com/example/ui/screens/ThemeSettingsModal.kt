package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.*

@Composable
fun ThemeSettingsModal(
    onDismiss: () -> Unit,
    themeState: AppThemeState = LocalAppThemeState.current
) {
    val isLight = themeState.themeMode.isLight
    val dialogBg = if (isLight) Color(0xFFFFFFFF) else Color(0xFF141721)
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = MaterialTheme.colorScheme.outline

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = dialogBg,
            tonalElevation = 12.dp,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(themeState.activeGlowColor.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ColorLens,
                                contentDescription = null,
                                tint = themeState.activeGlowColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Theme & Visual Style",
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = textPrimary
                            )
                            Text(
                                text = "Customize colors, typography & glow",
                                fontSize = 11.sp,
                                color = textSecondary
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Section 1: Themes
                Text(
                    text = "APP THEME",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = textSecondary,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.values().forEach { mode ->
                        val isSelected = themeState.themeMode == mode
                        val cardBorder = if (isSelected) themeState.activeGlowColor else borderColor
                        val cardBg = if (isSelected) {
                            themeState.activeGlowColor.copy(alpha = if (isLight) 0.12f else 0.18f)
                        } else {
                            if (isLight) Color(0xFFF8FAFC) else Color(0xFF1E2330)
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(if (isSelected) 2.dp else 1.dp, cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    themeState.themeMode = mode
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Color preview circle with glow
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(mode.previewPrimary)
                                        .border(2.dp, mode.previewBg, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = if (mode.isLight) Color.White else Color.Black,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = mode.displayName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = textPrimary
                                        )
                                        if (mode == AppThemeMode.GOLDEN) {
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = AmberGoldPrimary.copy(alpha = 0.2f)
                                            ) {
                                                Text(
                                                    text = "DEFAULT",
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = AmberGoldPrimary,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (mode == AppThemeMode.WHITE) {
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = Color(0xFF10B981).copy(alpha = 0.18f)
                                            ) {
                                                Text(
                                                    text = "HIGH CONTRAST",
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color(0xFF059669),
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = when (mode) {
                                            AppThemeMode.GOLDEN -> "Cinema obsidian with radiant amber gold buttons"
                                            AppThemeMode.PURPLE -> "Cyberpunk midnight with neon violet highlights"
                                            AppThemeMode.BLUE -> "Deep navy with electric sapphire & cyan accents"
                                            AppThemeMode.RED -> "Onyx volcanic dark with crimson ruby blazes"
                                            AppThemeMode.WHITE -> "Clean white surfaces, ink black text & glowing gold buttons"
                                        },
                                        fontSize = 10.sp,
                                        color = textSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Section 2: Fonts
                Text(
                    text = "TYPOGRAPHY FONT",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = textSecondary,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppFontChoice.values().take(2).forEach { choice ->
                        FontChoiceCard(
                            choice = choice,
                            isSelected = themeState.fontChoice == choice,
                            activeColor = themeState.activeGlowColor,
                            borderColor = borderColor,
                            textColor = textPrimary,
                            subTextColor = textSecondary,
                            modifier = Modifier.weight(1f),
                            onSelect = { themeState.fontChoice = choice }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppFontChoice.values().drop(2).forEach { choice ->
                        FontChoiceCard(
                            choice = choice,
                            isSelected = themeState.fontChoice == choice,
                            activeColor = themeState.activeGlowColor,
                            borderColor = borderColor,
                            textColor = textPrimary,
                            subTextColor = textSecondary,
                            modifier = Modifier.weight(1f),
                            onSelect = { themeState.fontChoice = choice }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Section 3: Enchanted Button Glow Toggle
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isLight) Color(0xFFF8FAFC) else Color(0xFF1E2330),
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .padding(14.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(themeState.activeGlowColor.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = themeState.activeGlowColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Enchanted Button Glow",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = textPrimary
                                )
                                Text(
                                    text = "Breathing luminous aura on buttons",
                                    fontSize = 10.sp,
                                    color = textSecondary
                                )
                            }
                        }

                        Switch(
                            checked = themeState.isGlowEnabled,
                            onCheckedChange = { themeState.isGlowEnabled = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = themeState.activeGlowColor
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Live Preview Button with Enchanted Glow
                val isGoldOrWhite = themeState.themeMode == AppThemeMode.GOLDEN || themeState.themeMode == AppThemeMode.WHITE
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = themeState.activeGlowColor,
                        contentColor = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .enchantedGlow(
                            glowColor = themeState.activeGlowColor,
                            enabled = themeState.isGlowEnabled
                        )
                ) {
                    Text(
                        text = "Apply & Done",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        color = if (isGoldOrWhite) Color(0xFF0F172A) else Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun FontChoiceCard(
    choice: AppFontChoice,
    isSelected: Boolean,
    activeColor: Color,
    borderColor: Color,
    textColor: Color,
    subTextColor: Color,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit
) {
    val family = choice.fontFamily
    val isLight = LocalAppThemeState.current.themeMode.isLight
    val bg = if (isSelected) {
        activeColor.copy(alpha = if (isLight) 0.12f else 0.18f)
    } else {
        if (isLight) Color(0xFFF8FAFC) else Color(0xFF1E2330)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) activeColor else borderColor),
        modifier = modifier.clickable { onSelect() }
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Aa",
                fontFamily = family,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) activeColor else textColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = choice.displayName,
                fontFamily = family,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) textColor else subTextColor,
                maxLines = 1
            )
        }
    }
}
