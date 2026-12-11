package com.boomai.ipoedge.ui.nav

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.boomai.ipoedge.ui.allotment.AllotmentScreen
import com.boomai.ipoedge.ui.detail.DetailScreen
import com.boomai.ipoedge.ui.home.HomeScreen
import com.boomai.ipoedge.ui.pans.PansScreen
import com.boomai.ipoedge.ui.watchlist.WatchlistScreen

private object Routes {
    const val IPOS = "ipos"
    const val ALLOTMENT = "allotment"
    const val ALLOTMENT_PATTERN = "allotment?ipoId={ipoId}"
    const val PANS = "pans"
    const val WATCHLIST = "watchlist"
    const val DETAIL = "detail"
    const val DETAIL_PATTERN = "detail/{id}"
}

private data class TopLevel(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val TOP_LEVEL = listOf(
    TopLevel(Routes.IPOS, "IPOs", Icons.Outlined.Home, Icons.Filled.Home),
    TopLevel(Routes.ALLOTMENT, "Allotment", Icons.Outlined.CheckCircle, Icons.Filled.CheckCircle),
    TopLevel(Routes.PANS, "My PANs", Icons.Outlined.CreditCard, Icons.Filled.CreditCard),
    TopLevel(Routes.WATCHLIST, "Watchlist", Icons.Outlined.StarBorder, Icons.Filled.Star),
)

/** [openIpoId]: set when a notification was tapped; consumed through [onOpenIpoHandled]. */
@Composable
fun AppNav(openIpoId: String?, onOpenIpoHandled: () -> Unit) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val destination = backStack?.destination

    LaunchedEffect(openIpoId) {
        if (openIpoId != null) {
            navController.navigate("${Routes.DETAIL}/${android.net.Uri.encode(openIpoId)}")
            onOpenIpoHandled()
        }
    }

    val showBottomBar = TOP_LEVEL.any { item -> destination?.hierarchy?.any { it.route?.startsWith(item.route) == true } == true }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    TOP_LEVEL.forEach { item ->
                        val selected = destination?.hierarchy?.any { it.route?.startsWith(item.route) == true } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(if (selected) item.selectedIcon else item.icon, contentDescription = null) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.IPOS,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable(Routes.IPOS) {
                HomeScreen(onOpenIpo = { navController.navigate("${Routes.DETAIL}/${android.net.Uri.encode(it)}") })
            }
            composable(
                route = Routes.ALLOTMENT_PATTERN,
                arguments = listOf(navArgument("ipoId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                AllotmentScreen(
                    initialIpoId = entry.arguments?.getString("ipoId"),
                    onAddPan = { navController.navigate(Routes.PANS) { launchSingleTop = true } },
                )
            }
            composable(Routes.PANS) { PansScreen() }
            composable(Routes.WATCHLIST) {
                WatchlistScreen(onOpenIpo = { navController.navigate("${Routes.DETAIL}/${android.net.Uri.encode(it)}") })
            }
            composable(
                route = Routes.DETAIL_PATTERN,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                DetailScreen(
                    ipoId = id,
                    onBack = { navController.popBackStack() },
                    onCheckAllotment = { ipoId ->
                        navController.navigate("${Routes.ALLOTMENT}?ipoId=${android.net.Uri.encode(ipoId)}") {
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}
