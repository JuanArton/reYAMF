package com.mja.reyamf.xposed

import com.mja.reyamf.xposed.compat.XpEnv
import com.mja.reyamf.xposed.hook.HookLauncher
import com.mja.reyamf.xposed.hook.HookSystem
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

class ReyamfXposedModule : XposedModule() {

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        XpEnv.initModule(this)
        XpEnv.log(TAG, "module loaded in ${param.processName} (systemServer=${param.isSystemServer})")
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        XpEnv.bindClassLoader(param.classLoader, "android")
        HookSystem.install(param.classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        XpEnv.bindClassLoader(param.classLoader, param.packageName)
        HookLauncher.install(param.classLoader, param.packageName)
    }

    companion object {
        const val TAG = "reYAMF"
    }
}
