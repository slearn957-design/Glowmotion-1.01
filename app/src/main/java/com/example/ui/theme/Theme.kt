package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

@Composable
fun MyApplicationTheme(
    appThemeState: AppThemeState? = null,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val effectiveThemeState = appThemeState ?: remember {
        AppThemeState().apply {
            if (!darkTheme) {
                themeMode = AppThemeMode.WHITE
            }
        }
    }

    val colorScheme = getColorSchemeForTheme(effectiveThemeState.themeMode)
    val typography = remember(effectiveThemeState.fontChoice) {
        createCustomTypography(effectiveThemeState.fontChoice)
    }

    CompositionLocalProvider(LocalAppThemeState provides effectiveThemeState) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
