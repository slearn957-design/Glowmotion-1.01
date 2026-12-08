package com.example.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.utils.ProjectPersistenceManager
import com.example.utils.SavedEffectPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PRESET_TEMPLATES = listOf(
    TemplateData(
        id = "tpl_sigma_edit",
        title = "Sigma Edit Pack",
        desc = "Cinematic transitions with neon glow effects",
        likes = "4.2k",
        tag = "Trending",
        fx = listOf("Vapor Glow", "1.25x Ramp", "Neon Title"),
        bgColor = Color(0xFF0F1F3D),
        presetParams = mapOf(
            "ratio" to "9:16",
            "filter" to "Vapor",
            "effect" to "Edge Flash",
            "contrast" to "75",
            "saturation" to "72",
            "speed" to "1.25",
            "text" to "SIGMA MODE"
        )
    ),
    TemplateData(
        id = "tpl_anime_intro",
        title = "Anime Intro Kit",
        desc = "Explosive anime-style intro with cold cyan & flash burst",
        likes = "8.7k",
        tag = "Hot",
        fx = listOf("Cold Blue", "RGB Glitch", "Fast Cut"),
        bgColor = Color(0xFF1F0B2E),
        presetParams = mapOf(
            "ratio" to "9:16",
            "filter" to "Tokyo",
            "effect" to "RGB Glitch",
            "contrast" to "80",
            "saturation" to "82",
            "speed" to "1.15",
            "text" to "EPISODE 01"
        )
    ),
    TemplateData(
        id = "tpl_gaming_reel",
        title = "Gaming Highlight Reel",
        desc = "Pro gaming montage with vibrant contrast & speed ramp",
        likes = "3.1k",
        tag = "Gaming",
        fx = listOf("Emerald Teal", "Cold Blue", "1.35x Clutch"),
        bgColor = Color(0xFF0B2038),
        presetParams = mapOf(
            "ratio" to "16:9",
            "filter" to "Emerald",
            "effect" to "Cold Blue",
            "contrast" to "78",
            "saturation" to "78",
            "speed" to "1.35",
            "text" to "CLUTCH HIGHLIGHT"
        )
    )
)

@Composable
fun TemplatesScreen(onUseTemplate: (presetId: String, ratio: String) -> Unit = { _, _ -> }) {
    val templates = PRESET_TEMPLATES
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { templates.size })

    Box(modifier = Modifier.fillMaxSize()) {
        androidx.compose.foundation.pager.VerticalPager(
            state = pagerState,
            key = { templates[it].id },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            TemplateCard(templates[page], onUseTemplate, Modifier.fillMaxSize())
        }
    }
}

@Composable
fun TemplateCard(
    template: TemplateData,
    onUseTemplate: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("glowmation_template_prefs", Context.MODE_PRIVATE) }

    var isLiked by remember(template.id) {
        mutableStateOf(prefs.getBoolean("liked_${template.id}", false))
    }
    var isSaved by remember(template.id) {
        mutableStateOf(prefs.getBoolean("saved_${template.id}", false))
    }
    var showSavedNotification by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(template.bgColor, Color(0xFF050709))
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)),
                        startY = 300f
                    )
                )
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 205.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconButtonWithLabel(
                icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                label = if (isLiked) "Liked" else template.likes,
                tint = if (isLiked) Color(0xFFEF4444) else Color.White,
                onClick = {
                    val next = !isLiked
                    isLiked = next
                    prefs.edit().putBoolean("liked_${template.id}", next).apply()
                }
            )

            IconButtonWithLabel(
                icon = if (isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                label = if (isSaved) "Saved" else "Save",
                tint = if (isSaved) Color(0xFFFBBF24) else Color.White,
                onClick = {
                    val next = !isSaved
                    isSaved = next
                    prefs.edit().putBoolean("saved_${template.id}", next).apply()
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            if (next) {
                                ProjectPersistenceManager.savePreset(
                                    context,
                                    SavedEffectPreset(
                                        id = template.id,
                                        name = template.title,
                                        source = "Templates",
                                        params = template.presetParams,
                                        createdAtMs = System.currentTimeMillis()
                                    )
                                )
                            } else {
                                ProjectPersistenceManager.deletePreset(context, template.id)
                            }
                        }
                        if (next) showSavedNotification = true
                    }
                }
            )

            IconButtonWithLabel(
                icon = Icons.Default.Share,
                label = "Share",
                tint = Color.White,
                onClick = {
                    val summary = "${template.title} — ${template.desc}\nPreset: ${template.presetParams.entries.joinToString(", ") { "${it.key}=${it.value}" }}"
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Glowmation Preset: ${template.title}")
                        putExtra(Intent.EXTRA_TEXT, summary)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share Template"))
                }
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 160.dp)
                .fillMaxWidth(0.75f)
        ) {
            Surface(
                color = Color.White.copy(alpha = 0.15f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Text(
                    text = "⚡ ${template.tag}",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                template.fx.forEach { fx ->
                    Surface(
                        color = Color.White.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(20.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                    ) {
                        Text(
                            text = fx,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Text(template.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(template.desc, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)

            Spacer(modifier = Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                ProjectPersistenceManager.savePreset(
                                    context,
                                    SavedEffectPreset(
                                        id = template.id,
                                        name = template.title,
                                        source = "Templates",
                                        params = template.presetParams,
                                        createdAtMs = System.currentTimeMillis()
                                    )
                                )
                            }
                            onUseTemplate(template.id, template.presetParams["ratio"] ?: "9:16")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    modifier = Modifier.height(44.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Use Template", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        AnimatedVisibility(
            visible = showSavedNotification,
            enter = fadeIn() + slideInVertically { -40 },
            exit = fadeOut() + slideOutVertically { -40 },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 80.dp)
        ) {
            Surface(
                color = Color(0xFF1E293B).copy(alpha = 0.95f),
                shape = RoundedCornerShape(24.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFBBF24).copy(alpha = 0.4f))
            ) {
                Text(
                    text = "Saved '${template.title}' to My Presets",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            LaunchedEffect(showSavedNotification) {
                delay(1800)
                showSavedNotification = false
            }
        }
    }
}

@Composable
fun IconButtonWithLabel(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(28.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

data class TemplateData(
    val id: String,
    val title: String,
    val desc: String,
    val likes: String,
    val tag: String,
    val fx: List<String>,
    val bgColor: Color,
    val presetParams: Map<String, String> = emptyMap()
)
