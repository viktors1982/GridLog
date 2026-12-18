package com.gridlog.energy.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gridlog.energy.GridLogContainer
import com.gridlog.energy.R
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.ui.screens.HeatCopScreen
import com.gridlog.energy.ui.screens.MetersScreen
import com.gridlog.energy.ui.screens.SettingsScreen
import com.gridlog.energy.ui.screens.SolarPvScreen
import com.gridlog.energy.ui.screens.SpotTariffScreen
import com.gridlog.energy.ui.theme.GridColors

private enum class GridTab(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector
) {
    SPOT("spot", R.string.nav_spot, Icons.Filled.Bolt),
    METERS("meters", R.string.nav_meters, Icons.Filled.Speed),
    SOLAR("solar", R.string.nav_solar, Icons.Filled.WbSunny),
    HEAT("heat", R.string.nav_heat, Icons.Filled.LocalFireDepartment),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.SettingsInputAntenna)
}

@Composable
fun GridLogRoot(
    container: GridLogContainer,
    settings: GridLogSettings
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: GridTab.SPOT.route

    val meters by container.repository.metersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val readings by container.repository.readingsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val leakCount = remember(meters, readings) {
        meters.count { UtilityMeterEngine.detectSilentLeakOrStandbyDrift(it, readings) != null }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                GridTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            if (tab == GridTab.METERS && leakCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(containerColor = GridColors.RedAlert) {
                                            Text(leakCount.toString(), fontSize = 9.sp)
                                        }
                                    }
                                ) {
                                    Icon(tab.icon, contentDescription = null)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = null)
                            }
                        },
                        label = { Text(stringResource(tab.labelRes), fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = GridTab.SPOT.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(GridTab.SPOT.route) {
                SpotTariffScreen(container = container, settings = settings)
            }
            composable(GridTab.METERS.route) {
                MetersScreen(container = container)
            }
            composable(GridTab.SOLAR.route) {
                SolarPvScreen(container = container, settings = settings)
            }
            composable(GridTab.HEAT.route) {
                HeatCopScreen(container = container, settings = settings)
            }
            composable(GridTab.SETTINGS.route) {
                SettingsScreen(container = container, settings = settings)
            }
        }
    }
}
