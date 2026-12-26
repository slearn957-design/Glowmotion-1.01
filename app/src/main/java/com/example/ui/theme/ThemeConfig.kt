package com.example.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

enum class AppThemeMode(
    val displayName: String,
    val previewPrimary: Color,
    val previewBg: Color,
    val isLight: Boolean = false
) {
    GOLDEN("Royal Gold", AmberGoldPrimary, BgDark, isLight = false),
    PURPLE("Cyber Purple", Color(0xFFA855F7), Color(0xFF0D0B14), isLight = false),
    BLUE("Electric Blue", Color(0xFF3B82F6), Color(0xFF0A0E17), isLight = false),
    RED("Crimson Red", Color(0xFFEF4444), Color(0xFF110A0A), isLight = false),
    WHITE("Pearl White", AmberGoldDark, Color(0xFFFFFFFF), isLight = true)
}

enum class AppFontChoice(val displayName: String, val fontFamily: FontFamily) {
    MODERN_SANS("Modern Sans", FontFamily(Font(R.font.outfit))),
    CINEMATIC_GROTESK("Cinematic Grotesk", FontFamily(Font(R.font.space_grotesk))),
    ROUNDED("Rounded", FontFamily.SansSerif),
    MONOSPACE("Monospace", FontFamily.Monospace)
}

class AppThemeState {
    var themeMode by mutableStateOf(AppThemeMode.GOLDEN)
    var fontChoice by mutableStateOf(AppFontChoice.MODERN_SANS)
    var isGlowEnabled by mutableStateOf(false)
    var showThemeSettingsDialog by mutableStateOf(false)

    val activeGlowColor: Color
        get() = when (themeMode) {
            AppThemeMode.GOLDEN -> AmberGoldPrimary
            AppThemeMode.PURPLE -> Color(0xFFA855F7)
            AppThemeMode.BLUE -> Color(0xFF38BDF8)
            AppThemeMode.RED -> Color(0xFFEF4444)
            AppThemeMode.WHITE -> AmberGoldPrimary // In White theme, buttons have glowing golden accent!
        }

    val isDark: Boolean
        get() = !themeMode.isLight
}

val LocalAppThemeState = staticCompositionLocalOf { AppThemeState() }

// Color schemes for each theme option
val GoldenColorScheme: ColorScheme = darkColorScheme(
    primary = AmberGoldPrimary,
    secondary = AmberGoldDark,
    tertiary = AmberGoldGlow,
    background = BgDark,
    surface = SurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onPrimary = Color.Black,
    onSecondary = Color.White,
    onTertiary = Color.Black,
    onBackground = TextPrimaryDark,
    onSurface = TextPrimaryDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = BorderDark
)

val PurpleColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFA855F7),
    secondary = Color(0xFF9333EA),
    tertiary = Color(0xFFC084FC),
    background = Color(0xFF0D0B14),
    surface = Color(0xFF161322),
    surfaceVariant = Color(0xFF211D32),
    onPrimary = Color.Black,
    onSecondary = Color.White,
    onTertiary = Color.Black,
    onBackground = Color(0xFFFAF5FF),
    onSurface = Color(0xFFFAF5FF),
    onSurfaceVariant = Color(0xFFD8B4FE),
    outline = Color(0xFF322B4A)
)

val BlueColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF0284C7),
    tertiary = Color(0xFF60A5FA),
    background = Color(0xFF080C14),
    surface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFF1E293B),
    onPrimary = Color.Black,
    onSecondary = Color.White,
    onTertiary = Color.Black,
    onBackground = Color(0xFFF0F9FF),
    onSurface = Color(0xFFF0F9FF),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF1E2E48)
)

val RedColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFEF4444),
    secondary = Color(0xFFDC2626),
    tertiary = Color(0xFFF87171),
    background = Color(0xFF110A0A),
    surface = Color(0xFF1C1212),
    surfaceVariant = Color(0xFF2A1B1B),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.Black,
    onBackground = Color(0xFFFEF2F2),
    onSurface = Color(0xFFFEF2F2),
    onSurfaceVariant = Color(0xFFFCA5A5),
    outline = Color(0xFF422828)
)

// Flawless High-Contrast White Theme (Pure white background, bold ink-black text, golden buttons)
val WhiteColorScheme: ColorScheme = lightColorScheme(
    primary = AmberGoldDark,
    secondary = AmberGoldPrimary,
    tertiary = AmberGoldDeep,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFFF1F5F9),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF020617), // Deep ink black - 100% crystal-clear contrast
    onSurface = Color(0xFF0F172A),    // Crisp dark charcoal text
    onSurfaceVariant = Color(0xFF334155), // Bold dark slate for subtitles/secondary text
    outline = Color(0xFFCBD5E1)
)

fun getColorSchemeForTheme(themeMode: AppThemeMode): ColorScheme {
    return when (themeMode) {
        AppThemeMode.GOLDEN -> GoldenColorScheme
        AppThemeMode.PURPLE -> PurpleColorScheme
        AppThemeMode.BLUE -> BlueColorScheme
        AppThemeMode.RED -> RedColorScheme
        AppThemeMode.WHITE -> WhiteColorScheme
    }
}

fun createCustomTypography(fontChoice: AppFontChoice): Typography {
    val family = fontChoice.fontFamily
    return Typography(
        displayLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 32.sp),
        displayMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 28.sp),
        displaySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 24.sp),
        headlineLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 22.sp),
        headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        headlineSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
        titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 16.sp),
        titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
        titleSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 13.sp),
        bodyLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
        bodySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 11.sp),
        labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 12.sp),
        labelMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 11.sp),
        labelSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 10.sp)
    )
}

/**
 * Enchanted Button Glow Modifier
 * Generates an ambient breathing luminescence and radiant aura behind interactive buttons
 * using pure hardware-accelerated Compose layers (no BlurMaskFilter stalls on RenderThread).
 */
@Composable
fun Modifier.enchantedGlow(
    glowColor: Color = AmberGoldPrimary,
    cornerRadius: Dp = 12.dp,
    radius: Dp = 14.dp,
    enabled: Boolean = true,
    isGlowActive: Boolean = enabled
): Modifier {
    val active = enabled && isGlowActive
    if (!active) return this

    val infiniteTransition = rememberInfiniteTransition(label = "enchanted_glow")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    return this.drawBehind {
        val radiusPx = radius.toPx().coerceAtLeast(2f)
        val cornerPx = cornerRadius.toPx()
        val steps = 3
        for (i in steps downTo 1) {
            val fraction = i / steps.toFloat()
            val spread = radiusPx * 0.45f * fraction
            val layerAlpha = pulseAlpha * (0.14f / i)
            val cr = cornerPx + spread * 0.5f
            drawRoundRect(
                color = glowColor.copy(alpha = layerAlpha),
                topLeft = Offset(-spread, -spread),
                size = Size(size.width + spread * 2f, size.height + spread * 2f),
                cornerRadius = CornerRadius(cr, cr)
            )
        }
    }
}

/**
 * Enchanted Button Glow Modifier using AppThemeState
 */
@Composable
fun Modifier.enchantedGlow(
    themeState: AppThemeState,
    cornerRadius: Dp = 12.dp,
    radius: Dp = 14.dp
): Modifier = this.enchantedGlow(
    glowColor = themeState.activeGlowColor,
    cornerRadius = cornerRadius,
    radius = radius,
    enabled = themeState.isGlowEnabled
)

