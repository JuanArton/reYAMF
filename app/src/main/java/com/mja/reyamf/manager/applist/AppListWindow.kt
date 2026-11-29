package com.mja.reyamf.manager.applist

import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mja.reyamf.R
import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.manager.core.domain.repository.IReyamfRepository
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.ui.applist.AppListScreen
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import com.mja.reyamf.manager.utils.OverlayLifecycleOwner
import com.mja.reyamf.xposed.IAppListCallback
import com.mja.reyamf.xposed.utils.vibratePhone
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class AppListWindow : LifecycleService() {
    companion object {
        const val TAG = "reYAMF_AppListWindow"
    }

    @Inject
    lateinit var iReyamfRepository: IReyamfRepository

    private lateinit var windowManager: WindowManager
    private lateinit var composeView: ComposeView

    private val allApps = mutableStateListOf<AppInfo>()
    private var isLoading by mutableStateOf(true)
    private val users = mutableStateListOf<Pair<Int, String>>()
    private var selectedUserId by mutableIntStateOf(0)

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onCreate() {
        super.onCreate()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
                    AppListScreen(
                        apps = allApps,
                        isLoading = isLoading,
                        users = users,
                        selectedUserId = selectedUserId,
                        onUserSelected = { selectedUserId = it },
                        onAppClick = { appInfo ->
                            YAMFManagerProxy.createWindowUserspace(forSelectedUser(appInfo))
                            close()
                        },
                        onAppLongClick = { appInfo ->
                            val pinned = forSelectedUser(appInfo)
                            lifecycleScope.launch(Dispatchers.IO) {
                                iReyamfRepository.insertAppInfo(pinned)
                            }
                            vibratePhone(this@AppListWindow)
                            Toast.makeText(
                                this@AppListWindow,
                                getString(R.string.app_added_to_sidebar),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onDismiss = {
                            close()
                        }
                    )
                }
            }
        }

        windowManager.addView(composeView, params)
        loadApps()
    }

    /**
     * Same launcher component exists on user 0 and the cloned user. Save and open
     * whichever user tab is open, not whichever [AppInfo] the grid cell still holds.
     */
    private fun forSelectedUser(appInfo: AppInfo): AppInfo {
        if (users.isEmpty()) return appInfo
        val userName = users.firstOrNull { it.first == selectedUserId }?.second ?: appInfo.userName
        return appInfo.copy(userId = selectedUserId, userName = userName)
    }

    private fun loadApps() {
        isLoading = true
        YAMFManagerProxy.getAppListAsync(object : IAppListCallback.Stub() {
            override fun onAppListReceived(appList: MutableList<AppInfo>) {
                lifecycleScope.launch(Dispatchers.Main) {
                    allApps.addAll(appList)
                }
            }

            override fun onAppListFinished() {
                lifecycleScope.launch(Dispatchers.Main) {
                    val userIds = allApps.map { it.userId }.distinct()
                    val userList = userIds.map { id ->
                        id to (allApps.firstOrNull { it.userId == id }?.userName ?: "User $id")
                    }
                    users.clear()
                    users.addAll(userList)
                    if (userIds.isNotEmpty() && !userIds.contains(selectedUserId)) {
                        selectedUserId = userIds[0]
                    }
                    isLoading = false
                }
            }
        })
    }

    private fun close() {
        stopSelf()
    }

    override fun onDestroy() {
        try {
            windowManager.removeView(composeView)
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
