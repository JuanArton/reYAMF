package com.mja.reyamf.manager.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.net.toUri
import androidx.navigation.compose.rememberNavController
import com.mja.reyamf.R
import com.mja.reyamf.manager.applist.AppListWindow
import com.mja.reyamf.manager.ui.ReyamfNavHost
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Draw over other app permission not available. Closing the application",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }

        setContent {
            ReyamfTheme {
                val navController = rememberNavController()
                ReyamfNavHost(
                    navController = navController,
                    onMenuAction = ::handleMenuAction
                )
            }
        }
    }

    private fun handleMenuAction(actionId: Int) {
        when (actionId) {
            R.id.new_window -> viewModel.createWindow()
            R.id.current_to_window -> viewModel.currentToWindow()
            R.id.open_app_list -> startService(Intent(this, AppListWindow::class.java))
            R.id.settings -> Unit
            R.id.channel -> startActivity(Intent(Intent.ACTION_VIEW).apply {
                data = "https://t.me/+HjGegWE9jBM0N2Rl".toUri()
            })
            R.id.github -> startActivity(Intent(Intent.ACTION_VIEW).apply {
                data = "https://github.com/JuanArton/reYAMF".toUri()
            })
            R.id.donate -> startActivity(Intent(Intent.ACTION_VIEW).apply {
                data = "https://linktr.ee/jxuanlie".toUri()
            })
            R.id.donate2 -> startActivity(Intent(Intent.ACTION_VIEW).apply {
                data = "https://duzhaokun123.github.io/donate.html".toUri()
            })
        }
    }
}
