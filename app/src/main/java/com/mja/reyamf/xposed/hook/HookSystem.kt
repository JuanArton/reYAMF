package com.mja.reyamf.xposed.hook

import android.content.Intent
import android.content.pm.IPackageManager
import android.os.IBinder
import com.mja.reyamf.BuildConfig
import com.mja.reyamf.xposed.compat.findAllMethods
import com.mja.reyamf.xposed.compat.findMethod
import com.mja.reyamf.xposed.compat.getIntField
import com.mja.reyamf.xposed.compat.hookAfter
import com.mja.reyamf.xposed.compat.hookBefore
import com.mja.reyamf.xposed.compat.loadClass
import com.mja.reyamf.xposed.services.UserService
import com.mja.reyamf.xposed.services.YAMFManager
import com.mja.reyamf.xposed.utils.log
import com.qauxv.util.Initiator
import io.github.libxposed.api.XposedInterface
import kotlin.concurrent.thread


object HookSystem {
    private const val TAG = "reYAMF_HookSystem"

    fun install(classLoader: ClassLoader) {
        log(TAG, "xposed init")
        log(TAG, "buildtype: ${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}")
        Initiator.init(classLoader)
        ActivityStarterHook.install(classLoader)

        var serviceManagerHook: XposedInterface.HookHandle? = null
        serviceManagerHook = loadClass("android.os.ServiceManager", classLoader).findMethod {
            name == "addService"
        }.hookBefore { param ->
            if (param.args[0] == "package") {
                serviceManagerHook?.unhook()
                val pms = param.args[1] as IPackageManager
                log(TAG, "Got pms: $pms")
                thread {
                    runCatching {
                        UserService.register(pms)
                        log(TAG, "UserService started")
                    }.onFailure {
                        log(TAG, "UserService failed to start", it)
                    }
                }
            }
        }

        var activityManagerServiceSystemReadyHook: XposedInterface.HookHandle? = null
        activityManagerServiceSystemReadyHook =
            loadClass("com.android.server.am.ActivityManagerService", classLoader)
                .findMethod { name == "systemReady" }
                .hookAfter {
                    activityManagerServiceSystemReadyHook?.unhook()
                    YAMFManager.activityManagerService = it.thisObject!!
                    YAMFManager.systemReady()
                    log(TAG, "system ready")
                }

        runCatching {
            loadClass("com.android.server.am.ActivityManagerService", classLoader)
                .findMethod { name == "checkBroadcastFromSystem" }
                .hookBefore {
                    val intent = it.args[0] as Intent
                    if (intent.action == HookLauncher.ACTION_RECEIVE_LAUNCHER_CONFIG)
                        it.result = Unit
                }
        }.onFailure {
            log(TAG, "ActivityManagerService checkBroadcastFromSystem fail")
        }

        runCatching {
            loadClass("com.android.server.am.BroadcastController", classLoader)
                .findMethod { name == "checkBroadcastFromSystem" }
                .hookBefore {
                    val intent = it.args[0] as Intent
                    if (intent.action == HookLauncher.ACTION_RECEIVE_LAUNCHER_CONFIG)
                        it.result = Unit
                }
        }.onFailure {
            log(TAG, "BroadcastController checkBroadcastFromSystem fail")
        }

        try {
            loadClass("com.android.server.wm.InputMonitor", classLoader)
                .findAllMethods {
                    name == "requestFocus" &&
                        parameterTypes[0] == IBinder::class.java &&
                        parameterTypes[1] == String::class.java
                }
                .hookBefore { param ->
                    val displayId = getIntField(param.thisObject, "mDisplayId")
                    YAMFManager.currentDisplayId = displayId
                }
        } catch (e: Throwable) {
            log(TAG, "Error hooking requestFocus: ${e.message}", e)
        }
    }
}
