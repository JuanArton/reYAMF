package com.mja.reyamf.manager.services

import android.os.IBinder
import android.os.IBinder.DeathRecipient
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.xposed.IAppIconCallback
import com.mja.reyamf.xposed.IAppLaunchListener
import com.mja.reyamf.xposed.IAppListCallback
import com.mja.reyamf.xposed.IOpenCountListener
import com.mja.reyamf.xposed.IWindowClient
import com.mja.reyamf.xposed.IYAMFManager
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

object YAMFManagerProxy : IYAMFManager, DeathRecipient {
    private const val TAG = "reYAMFManagerProxy"

    private class ServiceProxy(private val obj: IYAMFManager) : InvocationHandler {
        override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
            val result = method.invoke(obj, *args.orEmpty())
            if (method.name != "injectMotionEvent") {
                if (result == null) Log.i(TAG, "Call service method ${method.name}")
                else Log.i(
                    TAG,
                    "Call service method ${method.name} with result " + result.toString().take(20)
                )
            }
            return result
        }
    }

    @Volatile
    private var service: IYAMFManager? = null
    private val serviceConnectedListeners = mutableListOf<() -> Unit>()

    fun addServiceConnectedListener(listener: () -> Unit) {
        synchronized(serviceConnectedListeners) {
            serviceConnectedListeners.add(listener)
            if (service != null) {
                listener()
            }
        }
    }

    fun removeServiceConnectedListener(listener: () -> Unit) {
        synchronized(serviceConnectedListeners) {
            serviceConnectedListeners.remove(listener)
        }
    }

    fun linkService(binder: IBinder) {
        service = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(IYAMFManager::class.java),
            ServiceProxy(IYAMFManager.Stub.asInterface(binder))
        ) as IYAMFManager
        binder.linkToDeath(this, 0)
        synchronized(serviceConnectedListeners) {
            serviceConnectedListeners.forEach { runCatching { it() } }
        }
    }

    override fun binderDied() {
        service = null
        Log.e(TAG, "Binder died")
    }

    override fun asBinder() = service?.asBinder()

    override fun getVersionName(): String? {
        return service?.versionName
    }

    override fun getVersionCode() = service?.versionCode ?: 0

    override fun getUid() = service?.uid ?: -1

    override fun createWindow() {
        service?.createWindow()
    }

    override fun getBuildTime(): Long {
        return service?.buildTime ?: 0
    }

    override fun getConfigJson(): String {
        return service?.configJson ?: "{}"
    }

    override fun updateConfig(newConfig: String) {
        service?.updateConfig(newConfig)
    }

    override fun registerOpenCountListener(iOpenCountListener: IOpenCountListener) {
        service?.registerOpenCountListener(iOpenCountListener)
    }

    override fun unregisterOpenCountListener(iOpenCountListener: IOpenCountListener) {
        service?.unregisterOpenCountListener(iOpenCountListener)
    }

    override fun currentToWindow() {
        service?.currentToWindow()
    }

    override fun resetAllWindow() {
        service?.resetAllWindow()
    }

    override fun getAppList(): List<AppInfo?>? {
        return service?.getAppList()
    }

    override fun createWindowUserspace(appInfo: AppInfo?) {
        service?.createWindowUserspace(appInfo)
    }

    override fun getAppListAsync(callback: IAppListCallback) {
        service?.getAppListAsync(callback)
    }

    override fun getAppIcon(callback: IAppIconCallback, appInfo: AppInfo) {
        service?.getAppIcon(callback, appInfo)
    }

    override fun collapseStatusBarPanel() {
        service?.collapseStatusBarPanel()
    }

    override fun registerWindowClient(client: IWindowClient) {
        service?.registerWindowClient(client)
    }

    override fun unregisterWindowClient(client: IWindowClient?) {
        service?.unregisterWindowClient(client)
    }

    override fun setWindowSurface(displayId: Int, surface: Surface?) {
        service?.setWindowSurface(displayId, surface)
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        service?.resizeVirtualDisplay(displayId, width, height, dpi)
    }

    override fun injectMotionEvent(displayId: Int, event: MotionEvent) {
        service?.injectMotionEvent(displayId, event)
    }

    override fun moveToFullscreen(displayId: Int) {
        service?.moveToFullscreen(displayId)
    }

    override fun destroyWindow(displayId: Int) {
        service?.destroyWindow(displayId)
    }

    override fun windowMovedToTop(displayId: Int) {
        service?.windowMovedToTop(displayId)
    }

    override fun registerAppLaunchListener(listener: IAppLaunchListener?) {
        service?.registerAppLaunchListener(listener)
    }

    override fun unregisterAppLaunchListener(listener: IAppLaunchListener?) {
        service?.unregisterAppLaunchListener(listener)
    }
}
