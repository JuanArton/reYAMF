package com.mja.reyamf.manager.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import com.mja.reyamf.BuildConfig
import com.mja.reyamf.R
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.common.runMain
import com.mja.reyamf.manager.applist.AppListWindow
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.sidebar.Action
import com.mja.reyamf.manager.sidebar.SidebarService
import com.mja.reyamf.manager.ui.setting.SettingActivity
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import com.mja.reyamf.xposed.IOpenCountListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var openCount by mutableIntStateOf(0)
    private var configState by mutableStateOf(Config())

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

    private val openCountListener = object : IOpenCountListener.Stub() {
        override fun onUpdate(count: Int) {
            runMain {
                openCount = count
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        YAMFManagerProxy.registerOpenCountListener(openCountListener)

        val loadedConfig = runCatching {
            gson.fromJson(YAMFManagerProxy.configJson, Config::class.java)
        }.getOrNull() ?: Config()
        configState = loadedConfig

        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }

        val buildTime = YAMFManagerProxy.buildTime
        val status = when (buildTime) {
            0L -> ActivationStatus.NOT_ACTIVATED
            BuildConfig.BUILD_TIME -> ActivationStatus.ACTIVATED
            else -> ActivationStatus.NEED_REBOOT
        }

        val versionText = when (status) {
            ActivationStatus.ACTIVATED -> buildString {
                append(YAMFManagerProxy.versionName)
                append(" (${YAMFManagerProxy.versionCode})")
            }
            ActivationStatus.NEED_REBOOT -> buildString {
                append("system: ${YAMFManagerProxy.versionName} (${YAMFManagerProxy.versionCode})\n")
                append("module: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            else -> ""
        }

        setContent {
            ReyamfTheme {
                MainScreen(
                    status = status,
                    versionText = versionText,
                    openCount = openCount,
                    config = configState,
                    onConfigChange = { newConfig ->
                        configState = newConfig
                        YAMFManagerProxy.updateConfig(gson.toJson(newConfig))
                    },
                    onLaunchSidebar = {
                        launchSidebar(Action.START.name)
                    },
                    onSidebarPositionChanged = {
                        CoroutineScope(Dispatchers.IO).launch {
                            launchSidebar(Action.STOP.name)
                            delay(1000)
                            launchSidebar(Action.START.name)
                        }
                    },
                    onSidebarTransparencyChanged = { value ->
                        configState.sidebarTransparency = value
                        YAMFManagerProxy.updateConfig(gson.toJson(configState))
                        launchSidebar(Action.STOP.name)
                        Handler(Looper.getMainLooper()).postDelayed({
                            runCatching { launchSidebar(Action.START.name) }
                        }, 500)
                    },
                    onMenuAction = { actionId ->
                        handleMenuAction(actionId)
                    }
                )
            }
        }
    }

    private fun handleMenuAction(actionId: Int) {
        when (actionId) {
            R.id.new_window -> YAMFManagerProxy.createWindow()
            R.id.current_to_window -> YAMFManagerProxy.currentToWindow()
            R.id.open_app_list -> startService(Intent(this, AppListWindow::class.java))
            R.id.settings -> startActivity(Intent(this, SettingActivity::class.java))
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

    private fun launchSidebar(action: String) {
        startService(Intent(this, SidebarService::class.java))
    }

    override fun onDestroy() {
        super.onDestroy()
        YAMFManagerProxy.unregisterOpenCountListener(openCountListener)
    }
}
