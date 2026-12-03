package com.mja.reyamf.xposed.compat

import android.app.Application
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import io.github.libxposed.api.XposedInterface

object XpEnv {

    @Volatile
    var module: XposedInterface? = null
        private set

    @Volatile
    var modulePath: String = ""
        private set

    @Volatile
    var classLoader: ClassLoader? = null
        private set

    @Volatile
    var packageName: String = ""
        private set

    private var cachedModuleRes: Resources? = null

    fun initModule(module: XposedInterface) {
        this.module = module
        modulePath = runCatching {
            module.moduleApplicationInfo.sourceDir.orEmpty()
        }.getOrElse { "" }
    }

    fun bindClassLoader(loader: ClassLoader, pkg: String) {
        classLoader = loader
        packageName = pkg
    }

    fun requireClassLoader(): ClassLoader =
        classLoader ?: error("reYAMF: hook class loader has not been bound yet")

    private var cachedApplication: Application? = null

    fun currentApplication(): Application {
        cachedApplication?.let { return it }
        val threadClass = Class.forName("android.app.ActivityThread")
        val thread = threadClass.getMethod("currentActivityThread").invoke(null)
            ?: error("reYAMF: no ActivityThread in this process")
        val application = threadClass.getMethod("getApplication").invoke(thread) as? Application
            ?: error("reYAMF: ActivityThread has no Application yet")
        cachedApplication = application
        return application
    }

    fun currentActivityThread(): Any? = runCatching {
        Class.forName("android.app.ActivityThread").getMethod("currentActivityThread").invoke(null)
    }.getOrNull()

    fun log(tag: String, message: String) {
        val m = module
        if (m == null) {
            Log.i(tag, message)
            return
        }
        runCatching { m.log(Log.INFO, tag, message) }.onFailure { Log.i(tag, message) }
    }

    fun log(tag: String, message: String, t: Throwable?) {
        val m = module
        if (m == null) {
            Log.e(tag, message, t)
            return
        }
        runCatching {
            if (t == null) m.log(Log.ERROR, tag, message) else m.log(Log.ERROR, tag, message, t)
        }.onFailure { Log.e(tag, message, t) }
    }

    val moduleRes: Resources
        get() {
            cachedModuleRes?.let { return it }
            val res = moduleResourcesFromHost() ?: moduleResourcesFromApk() ?: Resources.getSystem()
            cachedModuleRes = res
            return res
        }

    fun addModuleAssetPath(resources: Resources) {
        runCatching {
            val path = modulePath
            require(path.isNotEmpty()) { "module path is unknown" }
            val am = resources.assets
            val addAssetPath = AssetManager::class.java
                .getDeclaredMethod("addAssetPath", String::class.java)
                .apply { isAccessible = true }
            addAssetPath.invoke(am, path)
        }.onFailure { log("reYAMF", "addModuleAssetPath failed", it) }
    }

    private fun moduleResourcesFromHost(): Resources? {
        val application = runCatching { currentApplication() }.getOrNull() ?: return null
        val pkg = runCatching { module?.moduleApplicationInfo?.packageName }.getOrNull() ?: return null
        return runCatching {
            application.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY).resources
        }.getOrNull()
    }

    private fun moduleResourcesFromApk(): Resources? {
        val path = modulePath.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val am = AssetManager::class.java.getDeclaredConstructor().newInstance()
            val addAssetPath = AssetManager::class.java
                .getDeclaredMethod("addAssetPath", String::class.java)
                .apply { isAccessible = true }
            addAssetPath.invoke(am, path)
            val system = Resources.getSystem()
            Resources(am, system.displayMetrics, system.configuration)
        }.getOrNull()
    }
}
