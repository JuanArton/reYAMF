package com.mja.reyamf.xposed.hook

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.UserHandle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.drawable.toBitmap
import com.mja.reyamf.R
import com.mja.reyamf.xposed.compat.XpEnv
import com.mja.reyamf.xposed.compat.XpEnv.moduleRes
import com.mja.reyamf.xposed.compat.argTypes
import com.mja.reyamf.xposed.compat.args
import com.mja.reyamf.xposed.compat.callMethod
import com.mja.reyamf.xposed.compat.findAllMethods
import com.mja.reyamf.xposed.compat.findConstructor
import com.mja.reyamf.xposed.compat.findField
import com.mja.reyamf.xposed.compat.findMethod
import com.mja.reyamf.xposed.compat.findMethodOrNull
import com.mja.reyamf.xposed.compat.getIntField
import com.mja.reyamf.xposed.compat.getObject
import com.mja.reyamf.xposed.compat.getObjectField
import com.mja.reyamf.xposed.compat.hookAfter
import com.mja.reyamf.xposed.compat.hookBefore
import com.mja.reyamf.xposed.compat.hookReplace
import com.mja.reyamf.xposed.compat.hookReturnConstant
import com.mja.reyamf.xposed.compat.invokeMethod
import com.mja.reyamf.xposed.compat.invokeMethodAuto
import com.mja.reyamf.xposed.compat.invokeMethodAutoAs
import com.mja.reyamf.xposed.compat.loadClass
import com.mja.reyamf.xposed.compat.loadClassOrNull
import com.mja.reyamf.xposed.compat.newInstance
import com.mja.reyamf.xposed.compat.paramCount
import com.mja.reyamf.xposed.compat.XpParam
import com.mja.reyamf.xposed.services.YAMFManager
import com.mja.reyamf.xposed.utils.log
import com.mja.reyamf.xposed.utils.registerReceiver
import java.lang.reflect.Proxy


object HookLauncher {
    const val TAG = "reYAMF_HookLauncher"
    const val ACTION_RECEIVE_LAUNCHER_CONFIG =
        "com.mja.reyamf.ACTION_RECEIVE_LAUNCHER_CONFIG"

    const val EXTRA_HOOK_RECENT = "hookRecent"
    const val EXTRA_HOOK_TASKBAR = "hookTaskbar"
    const val EXTRA_HOOK_POPUP = "hookPopup"
    const val EXTRA_HOOK_TRANSIENT_TASKBAR = "hookTransientTaskbar"

    private var isRegistered = false

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun install(classLoader: ClassLoader, packageName: String) {
        loadClassOrNull("com.android.launcher3.Launcher") ?: return
        loadClass("com.android.launcher3.Launcher", classLoader).findMethod {
            name == "onCreate"
        }.hookAfter {
            if (!isRegistered) {
                val activity = it.thisObject as Activity
                val application = activity.application
                application.registerReceiver(ACTION_RECEIVE_LAUNCHER_CONFIG) { _, intent ->
                    val hookRecent = intent.getBooleanExtra(EXTRA_HOOK_RECENT, false)
                    val hookTaskbar = intent.getBooleanExtra(EXTRA_HOOK_TASKBAR, false)
                    val hookPopup = intent.getBooleanExtra(EXTRA_HOOK_POPUP, false)
                    val hookTransientTaskbar =
                        intent.getBooleanExtra(EXTRA_HOOK_TRANSIENT_TASKBAR, false)
                    log(
                        TAG,
                        "receive config hookRecent=$hookRecent hookTaskbar=$hookTaskbar hookPopup=$hookPopup hookTranslucentTaskbar=$hookTransientTaskbar"
                    )
                    if (hookRecent) runCatching { hookRecent(classLoader, packageName) }.onFailure { e ->
                        log(TAG, "hook recent failed", e) }
                    if (hookTaskbar) runCatching { hookTaskbar(classLoader, packageName) }.onFailure { e ->
                        log(TAG, "hook taskbar failed", e) }
                    if (hookPopup) runCatching { hookPopup(classLoader, packageName) }.onFailure { e ->
                        log(TAG, "hook popup failed", e) }
                    if (hookTransientTaskbar) runCatching { hookTransientTaskbar(classLoader, packageName) }.onFailure { e ->
                        log(TAG, "hook transient failed", e) }
                    application.unregisterReceiver(this)
                }
                application.sendBroadcast(Intent(YAMFManager.ACTION_GET_LAUNCHER_CONFIG).apply {
                    `package` = "android"
                    putExtra("sender", application.packageName)
                })

                isRegistered = true
            }
        }
    }

    private fun hookRecent(classLoader: ClassLoader, packageName: String) {
        log(TAG, "hooking recent $packageName")
        loadClass("com.android.quickstep.TaskOverlayFactory", classLoader)
            .findAllMethods { name == "getEnabledShortcuts" }
            .hookAfter { param ->
                @SuppressLint("UseCompatLoadingForDrawables")
                val taskView = param.args[0] as View
                val shortcuts = param.result as MutableList<Any>
                val itemInfo = getObjectField(shortcuts[0], "mItemInfo")!!

                var task: Any? = null

                runCatching {
                    task = callMethod(taskView, "getTask")
                }.onFailure {
                    val taskContainers = getObjectField(taskView, "taskContainers") as List<*>
                    val firstContainer = taskContainers[0]
                    task = getObjectField(firstContainer, "task")
                }

                val activity = taskView.context
                val key = getObjectField(task, "key")
                val taskId = getIntField(key, "id")

                val userId = getIntField(key, "userId")

                val classRemoteActionShortcut =
                    loadClass("com.android.launcher3.popup.RemoteActionShortcut", classLoader)

                val intent = Intent(YAMFManager.ACTION_OPEN_IN_YAMF).apply {
                    setPackage("android")
                }

                runCatching {
                    val itemInfoTmp =
                        itemInfo.javaClass.newInstance(args(itemInfo), argTypes(itemInfo.javaClass))
                    val topComponent = callMethod(itemInfoTmp, "getTargetComponent") as ComponentName
                    intent.putExtra(YAMFManager.EXTRA_COMPONENT_NAME, topComponent)
                }.onFailure {
                    val topComponent = extractComponentInfo(itemInfo.toString()).toString()
                    intent.putExtra(YAMFManager.EXTRA_COMPONENT_NAME, topComponent)
                }
                intent.putExtra(YAMFManager.EXTRA_TASK_ID, taskId)
                intent.putExtra(YAMFManager.EXTRA_USER_ID, userId)
                intent.putExtra(YAMFManager.EXTRA_SOURCE, YAMFManager.SOURCE_RECENT)

                val action = RemoteAction(
                    Icon.createWithBitmap(
                        moduleRes.getDrawable(R.drawable.ic_picture_in_picture_alt_24, null)
                            .toBitmap()
                    ),
                    moduleRes.getString(R.string.open_with_yamf), // + if (BuildConfig.DEBUG) " ($taskId)" else "",
                    "",
                    PendingIntent.getBroadcast(
                        XpEnv.currentApplication(),
                        1345,
                        intent,
                        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
                val c = classRemoteActionShortcut.constructors[0]
                val shortcut = when (c.parameterCount) {
                    4 -> c.newInstance(action, activity, itemInfo, null)
                    3 -> c.newInstance(action, activity, itemInfo)
                    else -> {
                        log(
                            TAG,
                            "unknown RemoteActionShortcut constructor: ${c.toGenericString()}"
                        )
                        null
                    }
                }

                if (shortcut != null) {
                    shortcuts.add(shortcut)
                }
            }
    }

    private fun hookTaskbar(classLoader: ClassLoader, packageName: String) {
        log(TAG, "hooking taskbar $packageName")
        loadClass("com.android.launcher3.taskbar.TaskbarActivityContext", classLoader).apply {
            findMethodOrNull { name == "startItemInfoActivity" }
                ?.hookReplace {
                    val infoIntent = it.args[0].invokeMethodAutoAs<Intent>("getIntent")!!
                    val intent = Intent(YAMFManager.ACTION_OPEN_IN_YAMF).apply {
                        setPackage("android")
                        putExtra(YAMFManager.EXTRA_COMPONENT_NAME, infoIntent.component)
                        putExtra(YAMFManager.EXTRA_SOURCE, YAMFManager.SOURCE_TASKBAR)
                    }
                    XpEnv.currentApplication().sendBroadcast(intent)
                }
            val classWorkspaceiteminfo =
                loadClass("com.android.launcher3.model.data.WorkspaceItemInfo", classLoader)
            findMethod { name == "onTaskbarIconClicked" }
                .hookBefore {
                    val tag = it.args[0].invokeMethodAuto("getTag")!!
                    if (classWorkspaceiteminfo.isInstance(tag)) {
                        val infoIntent = tag.invokeMethodAutoAs<Intent>("getIntent")!!
                        val intent = Intent(YAMFManager.ACTION_OPEN_IN_YAMF).apply {
                            setPackage("android")
                            putExtra(YAMFManager.EXTRA_COMPONENT_NAME, infoIntent.component)
                            putExtra(YAMFManager.EXTRA_SOURCE, YAMFManager.SOURCE_TASKBAR)
                        }
                        XpEnv.currentApplication().sendBroadcast(intent)
                        it.result = Unit
                    }
                }
        }

    }

    private var proxyClass: Any? = null

    @SuppressLint("UseCompatLoadingForDrawables")
    private fun handleProxyMethod(param: XpParam) {
        val methodName = param.method.name
        val _this = param.thisObject
        when (methodName) {
            "onClick" -> {
                val mItemInfo = _this.getObject("mItemInfo")
                val componentName = mItemInfo.invokeMethod("getTargetComponent") as ComponentName
                val userId = (mItemInfo.getObject("user") as UserHandle)
                XpEnv.currentApplication()
                    .sendBroadcast(Intent(YAMFManager.ACTION_OPEN_APP).apply {
                        setPackage("android")
                        putExtra(YAMFManager.EXTRA_COMPONENT_NAME, componentName)
                        putExtra(YAMFManager.EXTRA_USER_ID, userId)
                        putExtra(YAMFManager.EXTRA_SOURCE, YAMFManager.SOURCE_POPUP)
                    })
                _this.invokeMethodAuto("dismissTaskMenuView")
                param.result = Unit
            }

            "setIconAndContentDescriptionFor" -> {
                val view = param.args[0] as ImageView
                view.setImageDrawable(
                    moduleRes.getDrawable(
                        R.drawable.ic_picture_in_picture_alt_24,
                        null
                    )
                )
                view.contentDescription = moduleRes.getString(R.string.open_with_yamf)
                param.result = Unit
            }

            "setIconAndLabelFor" -> {
                val iconView = param.args[0] as View
                val labelView = param.args[1] as TextView
                iconView.background =
                    moduleRes.getDrawable(R.drawable.ic_picture_in_picture_alt_24, null)
                labelView.text = moduleRes.getString(R.string.open_with_yamf)
                param.result = Unit
            }
        }
    }

    private fun hookPopup(classLoader: ClassLoader, packageName: String) {
        log(TAG, "hooking popup $packageName")
//        loadClass("com.android.launcher3.Launcher")
//            .findMethod { name == "getSupportedShortcuts" }
//            .hookAfter {
//                val r = (it.result as Stream<*>).toArray()
//                it.result = Stream.of(*r, getOpenInYAMFSystemShortcutFactory(classLoader))
//            }
        loadClass("com.android.launcher3.popup.SystemShortcut", classLoader)
            .findField { name == "INSTALL" }
            .set(null, getOpenInYAMFSystemShortcutFactory(classLoader))
        loadClass("com.android.launcher3.popup.SystemShortcut", classLoader)
            .findAllMethods { true }
            .hookBefore {
                val thiz = it.thisObject
                if (thiz !== proxyClass) return@hookBefore
                handleProxyMethod(it)
            }
        loadClass("com.android.launcher3.popup.SystemShortcut\$Install", classLoader)
            .findAllMethods { true }
            .hookBefore {
                val thiz = it.thisObject
                if (thiz !== proxyClass) return@hookBefore
                handleProxyMethod(it)
            }
    }

    private fun getOpenInYAMFSystemShortcutFactory(classLoader: ClassLoader): Any {
        return Proxy.newProxyInstance(
            classLoader, arrayOf(loadClass("com.android.launcher3.popup.SystemShortcut\$Factory", classLoader))
        ) { _, method, args ->
            if (method.name != "getShortcut") return@newProxyInstance Unit
            return@newProxyInstance loadClass("com.android.launcher3.popup.SystemShortcut\$Install", classLoader)
                .findConstructor { paramCount == 3 }
                .newInstance(args[0], args[1], args[2])
                .also { proxyClass = it }
        }
    }

    private fun hookTransientTaskbar(classLoader: ClassLoader, packageName: String) {
        log(TAG, "hook transientTaskbar $packageName")
        loadClass("com.android.launcher3.util.DisplayController", classLoader)
            .findMethod { name == "isTransientTaskbar" }
            .hookReturnConstant(true)
    }

    fun extractComponentInfo(input: String): String? {
        val regex = Regex("""ComponentInfo\{[^}]+\}""")
        return regex.find(input)?.value
    }
}
