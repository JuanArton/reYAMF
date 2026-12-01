package com.mja.reyamf.manager.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.mja.reyamf.R
import com.mja.reyamf.manager.ui.main.MainScreen
import com.mja.reyamf.manager.ui.setting.SettingScreen

object Routes {
    const val MAIN = "main"
    const val SETTINGS = "settings"
}

@Composable
fun ReyamfNavHost(
    navController: NavHostController,
    onMenuAction: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Routes.MAIN,
        modifier = modifier
    ) {
        composable(Routes.MAIN) {
            MainScreen(
                viewModel = hiltViewModel(),
                onMenuAction = { actionId ->
                    if (actionId == R.id.settings) {
                        navController.navigate(Routes.SETTINGS)
                    } else {
                        onMenuAction(actionId)
                    }
                }
            )
        }
        composable(Routes.SETTINGS) {
            SettingScreen(
                viewModel = hiltViewModel(),
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
