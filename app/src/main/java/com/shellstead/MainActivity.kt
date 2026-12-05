package com.shellstead

import android.app.KeyguardManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.shellstead.security.AppLockPolicy
import com.shellstead.security.SecurityPrefs
import com.shellstead.ui.common.WindowLayout
import com.shellstead.ui.lock.LockScreen
import com.shellstead.ui.navigation.AppNavHost
import com.shellstead.ui.navigation.Routes
import com.shellstead.ui.theme.ShellsteadTheme

class MainActivity : ComponentActivity() {

    private lateinit var securityPrefs: SecurityPrefs
    private var unlocked by mutableStateOf(false)
    private var backgroundedAt: Long? = null

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) unlocked = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        securityPrefs = SecurityPrefs(this)
        unlocked = !isLockRequired()

        setContent {
            ShellsteadTheme {
                if (unlocked) ShellsteadMainScreen() else LockScreen(onUnlock = ::requestUnlock)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        applyScreenshotPolicy()
        val needsUnlock = AppLockPolicy.needsUnlock(
            lockEnabled = securityPrefs.lockEnabled,
            deviceSecure = isDeviceSecure(),
            backgroundedAtMillis = backgroundedAt.takeIf { unlocked },
            nowMillis = SystemClock.elapsedRealtime()
        )
        if (needsUnlock) {
            unlocked = false
            requestUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        backgroundedAt = SystemClock.elapsedRealtime()
    }

    private fun isDeviceSecure() = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    private fun isLockRequired() = securityPrefs.lockEnabled && isDeviceSecure()

    private fun applyScreenshotPolicy() {
        if (securityPrefs.blockScreenshots) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun requestUnlock() {
        val intent = getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent("Unlock Shellstead", "Confirm your screen lock to continue")
        if (intent == null) unlocked = true else authLauncher.launch(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellsteadMainScreen() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // Determine if bottom bar should be visible
    val showBottomBar = currentDestination?.hierarchy?.any { dest ->
        dest.route in listOf(Routes.CONNECTIONS, Routes.SETTINGS)
    } == true

    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val useRail = WindowLayout.useNavigationRail(config.screenWidthDp, config.screenHeightDp)

    val navigateTo: (BottomNavItem) -> Unit = { item ->
        navController.navigate(item.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val isSelected: (BottomNavItem) -> Boolean = { item ->
        currentDestination?.hierarchy?.any { it.route == item.route } == true
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar && !useRail) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = NavigationBarDefaults.Elevation
                ) {
                    BottomNavItem.entries.forEach { item ->
                        NavigationBarItem(
                            icon = { Icon(imageVector = item.icon, contentDescription = item.title) },
                            label = { Text(item.title) },
                            selected = isSelected(item),
                            onClick = { navigateTo(item) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(modifier = Modifier.padding(innerPadding)) {
            if (showBottomBar && useRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    Spacer(Modifier.weight(1f))
                    BottomNavItem.entries.forEach { item ->
                        NavigationRailItem(
                            icon = { Icon(imageVector = item.icon, contentDescription = item.title) },
                            label = { Text(item.title) },
                            selected = isSelected(item),
                            onClick = { navigateTo(item) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                AppNavHost(navController = navController)
            }
        }
    }
}

/**
 * Bottom navigation items using enum for sealed class pattern.
 */
enum class BottomNavItem(
    val route: String,
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    CONNECTIONS(
        route = Routes.CONNECTIONS,
        title = "Connections",
        icon = Icons.Filled.Dns
    ),
    SETTINGS(
        route = Routes.SETTINGS,
        title = "Settings",
        icon = Icons.Filled.Settings
    );

    companion object {
        val entries = listOf(CONNECTIONS, SETTINGS)
    }
}
