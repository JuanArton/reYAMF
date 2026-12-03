package com.mja.reyamf.manager.sidebar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import com.mja.reyamf.xposed.utils.dpToPx
import kotlin.math.abs
import com.juanarton.batterysense.batterymonitorservice.ServiceState
import com.juanarton.batterysense.batterymonitorservice.setServiceState
import com.mja.reyamf.R
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.runMain
import com.mja.reyamf.manager.core.domain.repository.IReyamfRepository
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.sidebar.SidebarMenuService.Companion.SERVICE_NOTIFICATION_ID
import com.mja.reyamf.manager.sidebar.SidebarMenuService.Companion.SERVICE_NOTIF_CHANNEL_ID
import com.mja.reyamf.manager.utils.OverlayLifecycleOwner
import com.mja.reyamf.xposed.IAppLaunchListener
import com.mja.reyamf.xposed.utils.vibratePhone
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.mja.reyamf.common.model.Config as YAMFConfig

@AndroidEntryPoint
class SidebarService : Service() {

    companion object {
        @Volatile
        private var instance: SidebarService? = null

        /** Keeps the sidebar pill above AppWindow's edge back-gesture overlays. */
        fun bringToFront() {
            val service = instance ?: return
            runMain {
                service.bringOverlayToFront()
            }
        }
    }

    @Inject
    lateinit var iReyamfRepository: IReyamfRepository

    lateinit var config: YAMFConfig
    private lateinit var composeView: ComposeView
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var windowManager: WindowManager
    private var isServiceRunning = false

    private var initialX: Int = 0
    private var initialY: Int = 0
    private var initialTouchX: Float = 0f
    private var initialTouchY: Float = 0f
    private var job: Job? = null
    private var movable = false
    private var swipeX = 0

    private var orientation = 0
    private var isAppLaunchListenerRegistered = false
    @Volatile
    private var isServiceDestroyed = false

    private val appLaunchListener = object : IAppLaunchListener.Stub() {
        override fun onAppLaunched(packageName: String?, userId: Int) {
            if (packageName.isNullOrBlank()) return
            iReyamfRepository.recordAppLaunch(packageName, userId)
        }
    }

    private val serviceConnectedListener: () -> Unit = {
        if (!isAppLaunchListenerRegistered && !isServiceDestroyed && YAMFManagerProxy.asBinder() != null) {
            runCatching {
                YAMFManagerProxy.registerAppLaunchListener(appLaunchListener)
                isAppLaunchListenerRegistered = true
            }.onFailure { e ->
                Log.e("reYAMF_SideBar", "Failed to register AppLaunchListener", e)
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        YAMFManagerProxy.addServiceConnectedListener(serviceConnectedListener)

        if (!isServiceRunning) {
            isServiceRunning = true
            initSidebar()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isServiceRunning) {
            isServiceRunning = true
            initSidebar()
        }
        return START_STICKY
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun initSidebar() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Reyamf)
        config = gson.fromJson(YAMFManagerProxy.configJson, YAMFConfig::class.java)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.NO_GRAVITY
            x = if (config.sidebarPosition) 100000 else -100000
        }

        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = display?.rotation ?: Surface.ROTATION_0
        params.y = when (rotation) {
            Surface.ROTATION_0, Surface.ROTATION_180 -> {
                orientation = 0
                config.portraitY
            }
            Surface.ROTATION_90, Surface.ROTATION_270 -> {
                orientation = 1
                config.landscapeY
            }
            else -> 0
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val pillAlpha = if (config.sidebarTransparency == 100) 0xFF else
            (config.sidebarTransparency * 255 / 100)
        val pillColor = android.graphics.Color.argb(pillAlpha, 0xAA, 0xAA, 0xAA)

        val isRight = config.sidebarPosition
        val owner = OverlayLifecycleOwner()
        lifecycleOwner = owner
        composeView = ComposeView(themedContext).apply {
            owner.attachTo(this)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setOnTouchListener { _, event ->
                handleTouchEvent(event)
            }
            setContent {
                Box(
                    modifier = Modifier.size(width = 25.dp, height = 75.dp),
                    contentAlignment = if (isRight) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .padding(
                                start = if (!isRight) 5.dp else 0.dp,
                                end = if (isRight) 5.dp else 0.dp
                            )
                            .size(width = 3.5.dp, height = 75.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(pillColor))
                    )
                }
            }
        }

        windowManager.addView(composeView, params)
        instance = this

        composeView.post {
            windowManager.updateViewLayout(composeView, params)
        }

        composeView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val currentDisplay = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val currentRotation = currentDisplay?.rotation ?: Surface.ROTATION_0
            val newOrientation = when (currentRotation) {
                Surface.ROTATION_90, Surface.ROTATION_270 -> 1
                else -> 0
            }
            val targetY = if (newOrientation == 0) config.portraitY else config.landscapeY
            if (orientation != newOrientation || params.y != targetY) {
                orientation = newOrientation
                params.y = targetY
                runCatching { windowManager.updateViewLayout(composeView, params) }
            }
        }
    }

    private fun handleTouchEvent(event: MotionEvent): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                storeTouchs(event)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                moveSidebar(event)
                true
            }
            MotionEvent.ACTION_UP -> {
                openApp(event)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                job?.cancel()
                movable = false
                true
            }
            else -> false
        }
    }

    private fun openApp(event: MotionEvent): Boolean {
        job?.cancel()
        val wasMovable = movable
        movable = false
        val isRight = config.sidebarPosition
        val deltaY = abs(event.rawY - initialTouchY)
        val deltaX = if (isRight) (initialTouchX - event.rawX) else (event.rawX - initialTouchX)
        val totalDelta = abs(event.rawX - initialTouchX) + deltaY
        val isTap = (!wasMovable && deltaY < 20.dpToPx()) || totalDelta < 15.dpToPx()
        val isSwipeIn = deltaX > 30.dpToPx()
        if (isTap || isSwipeIn) {
            vibratePhone(this)
            startService(Intent(this, SidebarMenuService::class.java))
            stopService()
            swipeX = 0
        }
        return true
    }

    private fun moveSidebar(event: MotionEvent): Boolean {
        swipeX = event.rawX.toInt()
        params.y = initialY + (event.rawY - initialTouchY).toInt()

        if (movable) {
            windowManager.updateViewLayout(composeView, params)

            val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)

            display?.let {
                when (it.rotation) {
                    Surface.ROTATION_0, Surface.ROTATION_180 -> {
                        config.portraitY = params.y
                    }
                    Surface.ROTATION_90, Surface.ROTATION_270 -> {
                        config.landscapeY = params.y
                    }
                }
            }

            YAMFManagerProxy.updateConfig(gson.toJson(config))
        }
        return true
    }

    private fun storeTouchs(event: MotionEvent): Boolean {
        startCounter()
        initialX = params.x
        initialY = params.y
        initialTouchX = event.rawX
        initialTouchY = event.rawY
        return true
    }

    private fun startCounter() {
        job = CoroutineScope(Dispatchers.IO).launch {
            delay(200)
            movable = true
            vibratePhone(this@SidebarService)
        }
    }

    private fun createNotification(): Notification {
        val channelId = SERVICE_NOTIF_CHANNEL_ID
        val channel = NotificationChannel(
            channelId,
            "reYAMF Sidebar Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Sidebar Service Running")
            .setContentText("reYAMF Sidebar Service")
            .build()
    }

    private fun bringOverlayToFront() {
        if (!isServiceRunning || !::composeView.isInitialized || !composeView.isAttachedToWindow) return
        runCatching {
            windowManager.removeViewImmediate(composeView)
            windowManager.addView(composeView, params)
        }
    }

    private fun unregisterAppLaunchListener() {
        isServiceDestroyed = true
        YAMFManagerProxy.removeServiceConnectedListener(serviceConnectedListener)
        if (isAppLaunchListenerRegistered) {
            runCatching {
                YAMFManagerProxy.unregisterAppLaunchListener(appLaunchListener)
            }
            isAppLaunchListenerRegistered = false
        }
    }

    private fun stopService() {
        if (instance === this) instance = null
        isServiceRunning = false
        unregisterAppLaunchListener()
        try {
            windowManager.removeView(composeView)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (e: Exception) {
            Log.d("reYAMF", "Sidebar killed: ${e.message}")
        }
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        setServiceState(this, ServiceState.STOPPED)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isServiceRunning = false
        unregisterAppLaunchListener()
        try {
            windowManager.removeView(composeView)
        } catch (_: Exception) {}
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        super.onDestroy()
    }
}
