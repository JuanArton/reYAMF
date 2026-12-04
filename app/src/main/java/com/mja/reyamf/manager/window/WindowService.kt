package com.mja.reyamf.manager.window

import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mja.reyamf.common.runMain
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.xposed.IWindowClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WindowService : LifecycleService() {

    companion object {
        const val TAG = "reYAMF_WindowService"
        @Volatile
        private var instance: WindowService? = null

        fun getCollapsedEdgeObstacles(excludeDisplayId: Int, onRight: Boolean): List<IntRange> {
            val service = instance ?: return emptyList()
            return service.activeWindows.values
                .mapNotNull { window ->
                    if (window.displayId == excludeDisplayId) null
                    else window.getCollapsedVerticalRange(onRight)
                }
        }

        fun repositionCollapsedWindows() {
            val service = instance ?: return
            runMain {
                service.activeWindows.values.forEach { it.avoidSidebarOverlap() }
            }
        }
    }

    private val activeWindows = mutableMapOf<Int, AppWindow>()
    private var isRegistered = false
    @Volatile
    private var isServiceDestroyed = false

    private val serviceConnectedListener: () -> Unit = {
        if (!isRegistered && !isServiceDestroyed && YAMFManagerProxy.asBinder() != null) {
            runCatching {
                YAMFManagerProxy.registerWindowClient(windowClient)
                isRegistered = true
                Log.d(TAG, "WindowClient registered successfully")
            }.onFailure { e ->
                Log.e(TAG, "Failed to register WindowClient", e)
            }
        }
    }

    private val windowClient = object : IWindowClient.Stub() {
        override fun onWindowCreated(displayId: Int, windowConfig: Bundle) {
            if (isServiceDestroyed) {
                throw IllegalStateException("WindowService is destroyed")
            }
            lifecycleScope.launch(Dispatchers.Main) {
                if (isServiceDestroyed || activeWindows.containsKey(displayId)) return@launch
                Log.d(TAG, "onWindowCreated: displayId=$displayId")
                val appWindow = AppWindow(
                    context = this@WindowService,
                    displayId = displayId,
                    configBundle = windowConfig,
                    onDestroyCallback = { id ->
                        activeWindows.remove(id)
                        Log.d(TAG, "Window $id removed. Remaining: ${activeWindows.size}")
                    }
                )
                activeWindows[displayId] = appWindow
            }
        }

        override fun onTaskUpdated(displayId: Int, taskData: Bundle) {
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows[displayId]?.updateTask(taskData)
            }
        }

        override fun onTaskRemoved(displayId: Int) {
            Log.d(TAG, "onTaskRemoved: displayId=$displayId")
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows[displayId]?.performClose()
            }
        }

        override fun onRotationChanged(displayId: Int, rotation: Int) {
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows[displayId]?.rotate(rotation)
            }
        }

        override fun onTopDisplayChanged(topDisplayId: Int) {
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows.values.forEach { it.onTopDisplayChanged(topDisplayId) }
            }
        }

        override fun onFocusedDisplayChanged(focusedDisplayId: Int) {
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows.values.forEach { it.onFocusedDisplayChanged(focusedDisplayId) }
            }
        }

        override fun onResetAllWindow() {
            lifecycleScope.launch(Dispatchers.Main) {
                activeWindows.values.forEach { it.resetWindow() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        isServiceDestroyed = false
        YAMFManagerProxy.addServiceConnectedListener(serviceConnectedListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!isRegistered) {
            serviceConnectedListener()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isServiceDestroyed = true
        YAMFManagerProxy.removeServiceConnectedListener(serviceConnectedListener)
        runCatching {
            if (isRegistered) {
                YAMFManagerProxy.unregisterWindowClient(windowClient)
                isRegistered = false
            }
        }
        val windowsToDestroy = activeWindows.values.toList()
        windowsToDestroy.forEach { it.onDestroy() }
        activeWindows.clear()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val rotation = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val newOrientation = when (rotation) {
            Surface.ROTATION_90, Surface.ROTATION_270 -> 1
            else -> 0
        }
        activeWindows.values.forEach { it.onScreenOrientationChanged(newOrientation) }
    }
}
