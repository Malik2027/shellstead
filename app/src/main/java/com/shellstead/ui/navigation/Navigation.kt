package com.shellstead.ui.navigation

import androidx.compose.animation.*
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.shellstead.ui.connections.ConnectionEditScreen
import com.shellstead.ui.connections.ConnectionListScreen
import com.shellstead.ui.settings.SettingsScreen
import com.shellstead.ui.terminal.TerminalScreen
import com.shellstead.ui.sftp.SftpScreen

/**
 * Navigation route constants.
 */
object Routes {
    const val CONNECTIONS = "connections"
    const val CONNECTION_EDIT = "connection_edit/{connectionId}"
    const val CONNECTION_CREATE = "connection_create"
    const val TERMINAL = "terminal/{connectionId}"
    const val SFTP = "sftp/{connectionId}"
    const val SETTINGS = "settings"

    fun terminalRoute(connectionId: Long) = "terminal/$connectionId"
    fun sftpRoute(connectionId: Long) = "sftp/$connectionId"
    fun connectionEditRoute(connectionId: Long) = "connection_edit/$connectionId"
}

/**
 * Main navigation host for the app.
 */
@Composable
fun AppNavHost(
    navController: NavHostController
) {
    NavHost(
        navController = navController,
        startDestination = Routes.CONNECTIONS,
        enterTransition = { fadeIn(initialAlpha = 0.3f) + slideInHorizontally { it } },
        exitTransition = { fadeOut(targetAlpha = 0.3f) + slideOutHorizontally { -it } },
        popEnterTransition = { fadeIn(initialAlpha = 0.3f) + slideInHorizontally { -it } },
        popExitTransition = { fadeOut(targetAlpha = 0.3f) + slideOutHorizontally { it } }
    ) {
        composable(Routes.CONNECTIONS) {
            ConnectionListScreen(
                onConnect = { connectionId ->
                    navController.navigate(Routes.terminalRoute(connectionId))
                },
                onEditConnection = { connectionId ->
                    navController.navigate(Routes.connectionEditRoute(connectionId))
                },
                onCreateConnection = {
                    navController.navigate(Routes.CONNECTION_CREATE)
                }
            )
        }

        composable(
            route = Routes.CONNECTION_EDIT,
            arguments = listOf(navArgument("connectionId") { type = NavType.LongType })
        ) { backStackEntry ->
            val connectionId = backStackEntry.arguments?.getLong("connectionId") ?: return@composable
            ConnectionEditScreen(
                connectionId = connectionId,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.CONNECTION_CREATE) {
            ConnectionEditScreen(
                connectionId = null,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.TERMINAL,
            arguments = listOf(navArgument("connectionId") { type = NavType.LongType })
        ) { backStackEntry ->
            val connectionId = backStackEntry.arguments?.getLong("connectionId") ?: return@composable
            TerminalScreen(
                connectionId = connectionId,
                onNavigateBack = { navController.popBackStack() },
                onOpenSftp = {
                    navController.navigate(Routes.sftpRoute(connectionId))
                },
                onSwitchSession = { other ->
                    navController.navigate(Routes.terminalRoute(other)) {
                        popUpTo(Routes.TERMINAL) { inclusive = true }
                    }
                }
            )
        }

        composable(
            route = Routes.SFTP,
            arguments = listOf(navArgument("connectionId") { type = NavType.LongType })
        ) { backStackEntry ->
            val connectionId = backStackEntry.arguments?.getLong("connectionId") ?: return@composable
            SftpScreen(
                connectionId = connectionId,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen()
        }
    }
}
