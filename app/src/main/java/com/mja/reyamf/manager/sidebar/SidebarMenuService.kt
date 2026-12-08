package com.mja.reyamf.manager.sidebar

import android.content.Intent
import android.content.res.Resources
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.juanarton.batterysense.batterymonitorservice.ServiceState
import com.juanarton.batterysense.batterymonitorservice.setServiceState
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.common.runMain
import com.mja.reyamf.manager.applist.AppListWindow
import com.mja.reyamf.manager.core.data.source.local.ConfigDataSource
import com.mja.reyamf.manager.core.domain.repository.IReyamfRepository
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.ui.sidebar.SidebarMenuScreen
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import com.mja.reyamf.manager.utils.OverlayLifecycleOwner
import com.mja.reyamf.xposed.IAppLaunchListener
import com.mja.reyamf.xposed.IAppListCallback
import com.mja.reyamf.xposed.utils.componentName
import com.mja.reyamf.xposed.utils.vibratePhone
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.mja.reyamf.common.model.Config as YAMFConfig

@AndroidEntryPoint
class SidebarMenuService : LifecycleService() {
    companion object {
        const val TAG = "reYAMF_SideBar"
        const val SERVICE_NOTIFICATION_ID = 1
        const val SERVICE_NOTIF_CHANNEL_ID = "BatteryMonitorChannel"
    }

    @Inject
    lateinit var iReyamfRepository: IReyamfRepository

    private lateinit var config: YAMFConfig
    private lateinit var windowManager: WindowManager
    private lateinit var composeView: ComposeView

    private val sidebarApps = mutableStateListOf<AppInfo>()
    private val frequentApps = mutableStateListOf<AppInfo>()
    private var isLoading by mutableStateOf(true)
    private var yOffsetPx by mutableIntStateOf(0)
    private var isRightSide by mutableStateOf(false)
    private var isAppLaunchListenerRegistered = false

    private val appLaunchListener = object : IAppLaunchListener.Stub() {
        override fun onAppLaunched(packageName: String?, userId: Int) {
            if (packageName.isNullOrBlank()) return
            iReyamfRepository.recordAppLaunch(packageName, userId)
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onCreate() {
        super.onCreate()
        config = gson.fromJson(YAMFManagerProxy.configJson, YAMFConfig::class.java)
        isRightSide = config.sidebarPosition
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        updatePosition()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            x = 0
            y = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            OverlayLifecycleOwner.attachToView(this)
            setContent {
                ReyamfTheme {
                    SidebarMenuScreen(
                        apps = sidebarApps,
                        frequentApps = frequentApps,
                        isLoading = isLoading,
                        isRightSide = isRightSide,
                        yOffsetPx = yOffsetPx,
                        pillWidth = ConfigDataSource.readPillWidth(this@SidebarMenuService).coerceIn(1f, 18f).dp,
                        pillHeight = ConfigDataSource.readPillHeight(this@SidebarMenuService).coerceIn(30, 300).dp,
                        onAppClick = { appInfo ->
                            handleAppClick(appInfo)
                        },
                        onAppLongClick = { appInfo ->
                            handleAppLongClick(appInfo)
                        },
                        onOpenAppList = {
                            runMain {
                                startService(Intent(this@SidebarMenuService, AppListWindow::class.java))
                            }
                            hideMenu()
                        },
                        onCurrentToWindow = {
                            YAMFManagerProxy.currentToWindow()
                            hideMenu()
                        },
                        onKillSidebar = {
                            killSidebar()
                        },
                        onDismiss = {
                            hideMenu()
                        },
                        onCancelDrag = {
                            cancelDrag()
                        }
                    )
                }
            }
        }

        windowManager.addView(composeView, params)
        runCatching {
            YAMFManagerProxy.registerAppLaunchListener(appLaunchListener)
            isAppLaunchListenerRegistered = true
        }
        loadSidebarApps()
    }

    private fun updatePosition() {
        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val isLandscape = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val position = if (!isLandscape) config.portraitY else config.landscapeY
        val halfPillHeightDp = ConfigDataSource.readPillHeight(this).coerceIn(30, 300) / 2f
        yOffsetPx = (Resources.getSystem().displayMetrics.heightPixels / 2 + position) -
                (halfPillHeightDp * resources.displayMetrics.density).toInt()
    }

    private fun loadSidebarApps() {
        isLoading = true
        lifecycleScope.launch(Dispatchers.IO) {
            val savedApps = iReyamfRepository.getAppInfoList().first()
            val frequentRecords = iReyamfRepository.getFrequentApps().first()
            val receivedApps = mutableListOf<AppInfo>()

            YAMFManagerProxy.getAppListAsync(object : IAppListCallback.Stub() {
                override fun onAppListReceived(appList: MutableList<AppInfo>) {
                    receivedApps.addAll(appList)
                }

                override fun onAppListFinished() {
                    lifecycleScope.launch(Dispatchers.Main) {
                        val commonApps = savedApps.filter { app1 ->
                            receivedApps.any { app2 ->
                                app1.userId == app2.userId &&
                                    app1.activityInfo.componentName == app2.activityInfo.componentName
                            }
                        }
                        val manualKeys = commonApps.map {
                            it.userId to it.activityInfo.packageName
                        }.toSet()
                        val manualComponents = commonApps.map {
                            it.userId to it.activityInfo.componentName
                        }.toSet()

                        val resolvedFrequentApps = frequentRecords.mapNotNull { record ->
                            receivedApps.firstOrNull { app ->
                                app.userId == record.userId &&
                                    app.activityInfo.packageName == record.packageName
                            }
                        }.filter { app ->
                            (app.userId to app.activityInfo.packageName) !in manualKeys &&
                                (app.userId to app.activityInfo.componentName) !in manualComponents
                        }.distinctBy {
                            it.userId to it.activityInfo.componentName
                        }.take(10)

                        sidebarApps.clear()
                        sidebarApps.addAll(commonApps)
                        frequentApps.clear()
                        frequentApps.addAll(resolvedFrequentApps)
                        isLoading = false
                    }
                }
            })
        }
    }

    private fun handleAppClick(appInfo: AppInfo) {
        YAMFManagerProxy.createWindowUserspace(appInfo)
        hideMenu()
    }

    private fun handleAppLongClick(appInfo: AppInfo) {
        lifecycleScope.launch(Dispatchers.IO) {
            iReyamfRepository.deleteAppInfo(appInfo)
            lifecycleScope.launch(Dispatchers.Main) {
                sidebarApps.remove(appInfo)
            }
        }
    }

    private fun cancelDrag() {
        SidebarGestureBridge.reset()
        try {
            windowManager.removeView(composeView)
            stopSelf()
        } catch (e: Exception) {
            Log.d("reYAMF", "Sidebar drag cancelled: ${e.message}")
        }
    }

    private fun hideMenu() {
        SidebarGestureBridge.reset()
        vibratePhone(this)
        try {
            windowManager.removeView(composeView)
            stopSelf()
            startService(Intent(this, SidebarService::class.java))
        } catch (e: Exception) {
            Log.d("reYAMF", "Sidebar killed: ${e.message}")
        }
        setServiceState(this, ServiceState.STOPPED)
    }

    private fun killSidebar() {
        SidebarGestureBridge.reset()
        SidebarService.clearPillBounds()
        try {
            windowManager.removeView(composeView)
            stopSelf()
        } catch (e: Exception) {
            Log.d("reYAMF", "Sidebar killed: ${e.message}")
        }
        setServiceState(this, ServiceState.STOPPED)
    }

    override fun onDestroy() {
        if (isAppLaunchListenerRegistered) {
            runCatching {
                YAMFManagerProxy.unregisterAppLaunchListener(appLaunchListener)
            }
            isAppLaunchListenerRegistered = false
        }
        try {
            windowManager.removeView(composeView)
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
