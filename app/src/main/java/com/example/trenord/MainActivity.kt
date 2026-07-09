package com.example.trenord

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.trenord.ui.detail.DetailScreen
import com.example.trenord.ui.detail.DetailViewModel
import com.example.trenord.ui.home.HomeScreen
import com.example.trenord.ui.home.HomeViewModel
import com.example.trenord.ui.picker.PickerScreen
import com.example.trenord.ui.picker.PickerViewModel
import com.example.trenord.ui.settings.SettingsScreen
import com.example.trenord.ui.settings.SettingsViewModel
import com.example.trenord.ui.theme.TRENOrdTheme
import com.example.trenord.work.LineMonitorWorker

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        val container = (application as TrenordApp).container
        setContent {
            TRENOrdTheme {
                AppNav(container)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun AppNav(container: AppContainer) {
    val navController = rememberNavController()
    val context = androidx.compose.ui.platform.LocalContext.current

    // Pianifica il monitor in background secondo le impostazioni correnti.
    LaunchedEffect(Unit) {
        if (container.settingsRepository.current().notificationsEnabled) {
            LineMonitorWorker.schedule(context)
        }
    }

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            val vm: HomeViewModel = viewModel(factory = viewModelFactory {
                initializer { HomeViewModel(container) }
            })
            HomeScreen(
                viewModel = vm,
                onOpenLine = { navController.navigate("detail/$it") },
                onAddLines = { navController.navigate("picker") },
                onSettings = { navController.navigate("settings") },
            )
        }
        composable("picker") {
            val vm: PickerViewModel = viewModel(factory = viewModelFactory {
                initializer { PickerViewModel(container) }
            })
            PickerScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(
            route = "detail/{lineId}",
            arguments = listOf(navArgument("lineId") { type = NavType.StringType }),
        ) { entry ->
            val lineId = entry.arguments?.getString("lineId").orEmpty()
            val vm: DetailViewModel = viewModel(key = "detail-$lineId", factory = viewModelFactory {
                initializer { DetailViewModel(container, lineId) }
            })
            DetailScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable("settings") {
            val vm: SettingsViewModel = viewModel(factory = viewModelFactory {
                initializer {
                    SettingsViewModel(container) { enabled ->
                        if (enabled) LineMonitorWorker.schedule(context)
                        else LineMonitorWorker.cancel(context)
                    }
                }
            })
            SettingsScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
    }
}
