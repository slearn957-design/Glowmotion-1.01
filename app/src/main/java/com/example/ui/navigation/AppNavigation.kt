package com.example.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.screens.EditorLaunchRequest
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.MainAppScreen

@Composable
fun AppNavigation(
    isDarkTheme: Boolean,
    onThemeToggle: () -> Unit
) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val isMainFocused = currentEntry?.destination?.route == "main"

    NavHost(navController = navController, startDestination = "main") {
        composable("main") {
            MainAppScreen(
                isDarkTheme = isDarkTheme,
                onThemeToggle = onThemeToggle,
                isScreenFocused = isMainFocused,
                onNavigateToEditor = { req: EditorLaunchRequest ->
                    val safeRatio = Uri.encode(req.ratio.ifBlank { "9:16" })
                    val queryParts = buildList {
                        req.projectId?.let { add("projectId=${Uri.encode(it)}") }
                        req.initialTool?.let { add("initialTool=${Uri.encode(it)}") }
                        req.presetId?.let { add("presetId=${Uri.encode(it)}") }
                    }
                    val route = if (queryParts.isEmpty()) {
                        "editor/$safeRatio"
                    } else {
                        "editor/$safeRatio?${queryParts.joinToString("&")}"
                    }
                    navController.navigate(route)
                }
            )
        }
        composable(
            route = "editor/{ratio}?projectId={projectId}&initialTool={initialTool}&presetId={presetId}",
            arguments = listOf(
                navArgument("ratio") { type = NavType.StringType },
                navArgument("projectId") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("initialTool") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("presetId") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val ratio = backStackEntry.arguments?.getString("ratio") ?: "9:16"
            val projectId = backStackEntry.arguments?.getString("projectId")
            val initialTool = backStackEntry.arguments?.getString("initialTool")
            val presetId = backStackEntry.arguments?.getString("presetId")
            EditorScreen(
                initialRatio = ratio,
                projectId = projectId,
                initialTool = initialTool,
                presetId = presetId,
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }
    }
}
