package com.mja.reyamf.xposed.services

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ITaskStackListenerProxy
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.IPackageManagerHidden
import android.content.pm.PackageManagerHidden
import android.content.pm.UserInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.IRotationWatcher
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManagerHidden
import com.mja.reyamf.xposed.compat.argTypes
import com.mja.reyamf.xposed.compat.XpEnv
import com.mja.reyamf.xposed.compat.args
import com.mja.reyamf.xposed.compat.getIntField
import com.mja.reyamf.xposed.compat.getObject
import com.mja.reyamf.xposed.compat.getObjectAs
import com.mja.reyamf.xposed.compat.invokeMethod
import com.mja.reyamf.xposed.compat.invokeMethodAs
import com.mja.reyamf.BuildConfig
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.common.model.StartCmd
import com.mja.reyamf.common.runMain
import com.mja.reyamf.xposed.IAppIconCallback
import com.mja.reyamf.xposed.IAppLaunchListener
import com.mja.reyamf.xposed.IAppListCallback
import com.mja.reyamf.xposed.IOpenCountListener
import com.mja.reyamf.xposed.IWindowClient
import com.mja.reyamf.xposed.IYAMFManager
import com.mja.reyamf.xposed.hook.HookLauncher
import com.mja.reyamf.xposed.utils.Instances
import com.mja.reyamf.xposed.utils.Instances.systemContext
import com.mja.reyamf.xposed.utils.RunMainThreadQueue
import com.mja.reyamf.xposed.utils.componentName
import com.mja.reyamf.xposed.utils.getActivityInfoCompat
import com.mja.reyamf.xposed.utils.getTopRootTask
import com.mja.reyamf.xposed.utils.log
import com.mja.reyamf.xposed.utils.registerReceiver
import com.mja.reyamf.xposed.utils.startAuto
import rikka.hidden.compat.ActivityManagerApis
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/** One package running as one Android user. User 0 and user 10 are different apps. */
data class DisplayApp(val packageName: String, val userId: Int)

class VirtualDisplaySession(
    val displayId: Int,
    val virtualDisplay: VirtualDisplay,
    val rotationWatcher: IRotationWatcher.Stub,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun release() {
        runCatching { Instances.iWindowManager.removeRotationWatcher(rotationWatcher) }
        runCatching { virtualDisplay.surface = null }
        runCatching { virtualDisplay.release() }
    }
}

object YAMFManager : IYAMFManager.Stub() {
    private const val TAG = "reYAMFManager"

    const val ACTION_GET_LAUNCHER_CONFIG = "com.mja.reyamf.ACTION_GET_LAUNCHER_CONFIG"
    const val ACTION_OPEN_APP = "com.mja.reyamf.action.OPEN_APP"
    private const val ACTION_CURRENT_TO_WINDOW = "com.mja.reyamf.action.CURRENT_TO_WINDOW"
    private const val ACTION_OPEN_APP_LIST = "com.mja.reyamf.action.OPEN_APP_LIST"
    const val ACTION_OPEN_IN_YAMF = "com.mja.reyamf.ACTION_OPEN_IN_YAMF"
    const val ACTION_RESET_ALL_WINDOW = "com.mja.reyamf.ui.window.action.ACTION_RESET_ALL_WINDOW"

    const val EXTRA_COMPONENT_NAME = "componentName"
    const val EXTRA_USER_ID = "userId"
    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_SOURCE = "source"

    private const val SOURCE_UNSPECIFIED = 0
    const val SOURCE_RECENT = 1
    const val SOURCE_TASKBAR = 2
    const val SOURCE_POPUP = 3

    private val windowList = mutableListOf<Int>()
    private val sessions = ConcurrentHashMap<Int, VirtualDisplaySession>()
    private val windowClients = ConcurrentHashMap<IBinder, IWindowClient>()
    private val pendingWindows = ConcurrentHashMap<Int, Bundle>()
    // StartCmd deferred until the user-space surface is attached (avoids VD mirroring main display)
    private val pendingStartCmds = ConcurrentHashMap<Int, StartCmd>()
    private var sharedTaskStackListener: android.app.ITaskStackListener? = null

    /**
     * Maps displayId → packages currently on that reYAMF virtual display, including the user.
     * ActivityStarterHook redirects a launch only when the same package and the same user
     * are already on a window. User 0 and user 10 of one app stay in separate windows.
     */
    val displayPackages = ConcurrentHashMap<Int, MutableSet<DisplayApp>>()

    /** Maps taskId → virtual displayId so onTaskRemoved(int taskId) can clean up dead sessions. */
    private val taskDisplayMap = ConcurrentHashMap<Int, Int>()

    lateinit var config: Config
    val isReady: Boolean
        get() = ::config.isInitialized
    val configFile = File("/data/system/reYAMF.json")
    private var openWindowCount = 0
    private val iOpenCountListenerSet = mutableSetOf<IOpenCountListener>()
    private val appLaunchListeners = java.util.concurrent.CopyOnWriteArraySet<IAppLaunchListener>()
    lateinit var activityManagerService: Any
    var currentDisplayId = 0

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun systemReady() {
        Instances.init(activityManagerService)
        systemContext.registerReceiver(ACTION_OPEN_IN_YAMF, OpenInYAMFBroadcastReceiver)
        systemContext.registerReceiver(ACTION_CURRENT_TO_WINDOW) { _, _ ->
            currentToWindow()
        }
        systemContext.registerReceiver(ACTION_OPEN_APP_LIST) { _, _ ->
            val componentName = ComponentName("com.mja.reyamf", "com.mja.reyamf.manager.applist.AppListWindow")
            val intent = Intent().setComponent(componentName)
            XpEnv.currentApplication().startService(intent)
        }
        systemContext.registerReceiver(ACTION_OPEN_APP) { _, intent ->
            val componentName = intent.getParcelableExtra<ComponentName>(EXTRA_COMPONENT_NAME)
                ?: return@registerReceiver
            val userId = intent.getIntExtra(EXTRA_USER_ID, 0)
            createWindow(StartCmd(componentName = componentName, userId = userId))
        }
        systemContext.registerReceiver(ACTION_GET_LAUNCHER_CONFIG) { _, intent ->
            ActivityManagerApis.broadcastIntent(Intent(HookLauncher.ACTION_RECEIVE_LAUNCHER_CONFIG).apply {
                log(TAG, "send config: ${config.hookLauncher}")
                putExtra(HookLauncher.EXTRA_HOOK_RECENT, config.hookLauncher.hookRecents)
                putExtra(HookLauncher.EXTRA_HOOK_TASKBAR, config.hookLauncher.hookTaskbar)
                putExtra(HookLauncher.EXTRA_HOOK_POPUP, config.hookLauncher.hookPopup)
                putExtra(HookLauncher.EXTRA_HOOK_TRANSIENT_TASKBAR, config.hookLauncher.hookTransientTaskbar)
                `package` = intent.getStringExtra("sender")
            }, 0)
        }

        configFile.createNewFile()
        config = runCatching {
            gson.fromJson(configFile.readText(), Config::class.java)
        }.getOrNull() ?: Config()
        log(TAG, "config: $config")
        ensureSharedTaskStackListener()
    }

    private fun getTaskDisplayId(taskInfo: ActivityManager.RunningTaskInfo?): Int? {
        if (taskInfo == null) return null
        return runCatching {
            getIntField(taskInfo, "displayId")
        }.getOrNull()
    }

    private fun ensureSharedTaskStackListener() {
        if (sharedTaskStackListener != null) return
        runCatching {
            val listener = ITaskStackListenerProxy.newInstance(Instances.systemUiContext.classLoader) { args, method ->
                when (method.name) {
                    "onTaskMovedToFront" -> {
                        val taskInfo = args.getOrNull(0) as? ActivityManager.RunningTaskInfo
                        val taskDisplayId = getTaskDisplayId(taskInfo)
                        if (taskInfo != null && taskDisplayId != null && sessions.containsKey(taskDisplayId)) {
                            notifyTaskUpdated(taskDisplayId, taskInfo)
                        }
                    }
                    "onTaskDescriptionChanged" -> {
                        val taskInfo = args.getOrNull(0) as? ActivityManager.RunningTaskInfo
                        val taskDisplayId = getTaskDisplayId(taskInfo)
                        if (taskInfo != null && taskDisplayId != null && sessions.containsKey(taskDisplayId) && taskInfo.isVisible) {
                            notifyTaskUpdated(taskDisplayId, taskInfo)
                        }
                    }
                    "onTaskRemovalStarted" -> {
                        val taskInfo = args.getOrNull(0) as? ActivityManager.RunningTaskInfo
                        val taskDisplayId = getTaskDisplayId(taskInfo)
                        if (taskDisplayId != null && sessions.containsKey(taskDisplayId)) {
                            handleTaskEnded(taskDisplayId, taskInfo?.taskId ?: -1, "onTaskRemovalStarted")
                        }
                    }
                    "onTaskRemoved" -> {
                        val removedTaskId = args.getOrNull(0) as? Int
                        val taskDisplayId = removedTaskId?.let { taskDisplayMap.remove(it) }
                        if (taskDisplayId != null && sessions.containsKey(taskDisplayId)) {
                            handleTaskEnded(taskDisplayId, removedTaskId, "onTaskRemoved")
                        }
                    }
                }
            }
            Instances.activityTaskManager.registerTaskStackListener(listener)
            sharedTaskStackListener = listener
            log(TAG, "Registered shared TaskStackListener")
        }.onFailure {
            log(TAG, "Failed to register shared TaskStackListener", it)
        }
    }

    private fun handleTaskEnded(displayId: Int, endedTaskId: Int, source: String) {
        if (endedTaskId >= 0) taskDisplayMap.remove(endedTaskId)
        val session = sessions[displayId]
        if (pendingStartCmds.containsKey(displayId) || (session != null && System.currentTimeMillis() - session.createdAt < 2500L)) {
            log(TAG, "$source display=$displayId taskId=$endedTaskId ignored (startup in progress)")
            return
        }
        val token = Binder.clearCallingIdentity()
        val remaining = try {
            runCatching {
                Instances.activityTaskManager.getAllRootTaskInfosOnDisplay(displayId)
                    .count { it.taskId != endedTaskId }
            }.getOrDefault(0)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        if (remaining == 0) {
            log(TAG, "$source display=$displayId taskId=$endedTaskId remaining=0, removing window")
            notifyTaskRemoved(displayId)
        } else {
            log(TAG, "$source display=$displayId taskId=$endedTaskId remaining=$remaining, keeping window")
        }
    }

    private fun addWindow(id: Int) {
        windowList.add(0, id)
        currentDisplayId = id
        openWindowCount++
        notifyTopDisplayChanged(id)

        val toRemove = mutableSetOf<IOpenCountListener>()
        iOpenCountListenerSet.forEach {
            runCatching {
                it.onUpdate(openWindowCount)
            }.onFailure { _ ->
                toRemove.add(it)
            }
        }
        iOpenCountListenerSet.removeAll(toRemove)
    }

    fun removeWindow(id: Int) {
        windowList.remove(id)
        displayPackages.remove(id)
        taskDisplayMap.entries.removeIf { it.value == id }
        currentDisplayId = if (windowList.isNotEmpty()) windowList[0] else 0
        notifyTopDisplayChanged(currentDisplayId)
    }

    fun hasActiveSessions(): Boolean = sessions.isNotEmpty()

    fun debugActiveDisplays(): String {
        return "sessions=${sessions.keys}, displayPackages=$displayPackages"
    }

    /**
     * Returns the reYAMF virtual display where [packageName] is running as [userId],
     * or null when that user does not already have the package in a window.
     *
     * First checks the in-memory [displayPackages] cache (populated by notifyTaskUpdated).
     * If not found there, falls back to scanning all root tasks on each active display via ATMS.
     */
    fun findDisplayIdForPackage(packageName: String, userId: Int): Int? {
        val wanted = DisplayApp(packageName, userId)
        for ((displayId, packages) in displayPackages) {
            if (sessions.containsKey(displayId) && wanted in packages) return displayId
        }
        val token = Binder.clearCallingIdentity()
        try {
            for (displayId in sessions.keys) {
                runCatching {
                    Instances.activityTaskManager.getAllRootTaskInfosOnDisplay(displayId).forEach { task ->
                        if (task.getObjectAs<Int>("userId") != userId) return@forEach
                        val topPkg = task.topActivity?.packageName
                        val basePkg = task.baseActivity?.packageName
                        if (topPkg == packageName || basePkg == packageName) {
                            displayPackages.getOrPut(displayId) { ConcurrentHashMap.newKeySet() }.add(wanted)
                            return displayId
                        }
                    }
                }.onFailure {
                    log(TAG, "findDisplayIdForPackage scan failed for display $displayId", it)
                }
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        return null
    }

    fun isTop(id: Int) = if (windowList.isNotEmpty()) windowList[0] == id else true

    fun moveToTop(id: Int) {
        windowList.remove(id)
        windowList.add(0, id)
        currentDisplayId = id
        notifyTopDisplayChanged(id)
        focusVirtualDisplay(id)
    }

    fun onDisplayFocused(displayId: Int) {
        if (currentDisplayId == displayId) return
        currentDisplayId = displayId
        runMain {
            notifyFocusedDisplayChanged(displayId)
        }
    }

    private fun focusVirtualDisplay(displayId: Int) {
        if (displayId <= 0) return
        val token = Binder.clearCallingIdentity()
        try {
            runCatching {
                Instances.iWindowManager.invokeMethod(
                    "moveDisplayToTop",
                    args(displayId),
                    argTypes(Integer.TYPE)
                )
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    fun ensureWindowService() {
        val intent = Intent().setComponent(
            ComponentName("com.mja.reyamf", "com.mja.reyamf.manager.window.WindowService")
        )
        try {
            systemContext.startService(intent)
        } catch (e: Throwable) {
            log(TAG, "Failed to start WindowService", e)
        }
    }

    private fun calculateScreenInches(width: Int, height: Int): Float {
        val dm = systemContext.resources.displayMetrics
        val x = (width.toFloat() / dm.xdpi).pow(2)
        val y = (height.toFloat() / dm.ydpi).pow(2)
        return sqrt(x + y)
    }

    private fun calculateDpi(width: Int, height: Int, screenSizeInInches: Float): Int {
        val widthSqr = width.toFloat().pow(2)
        val heightSqr = height.toFloat().pow(2)
        val diagonalPixels = sqrt(widthSqr + heightSqr)
        return floor(diagonalPixels / screenSizeInInches).toInt()
    }

    private inline fun forEachWindowClient(action: (IWindowClient) -> Unit) {
        val iterator = windowClients.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            runCatching {
                action(entry.value)
            }.onFailure {
                iterator.remove()
            }
        }
    }

    private fun dispatchWindowCreated(displayId: Int, bundle: Bundle) {
        if (windowClients.isEmpty()) {
            pendingWindows[displayId] = bundle
            ensureWindowService()
            UserService.sendBinderToApp()
        } else {
            forEachWindowClient { client ->
                client.onWindowCreated(displayId, bundle)
            }
            if (windowClients.isEmpty()) {
                pendingWindows[displayId] = bundle
                ensureWindowService()
                UserService.sendBinderToApp()
            }
        }
    }

    fun notifyTopDisplayChanged(topDisplayId: Int) {
        forEachWindowClient { it.onTopDisplayChanged(topDisplayId) }
    }

    fun notifyFocusedDisplayChanged(focusedDisplayId: Int) {
        forEachWindowClient { it.onFocusedDisplayChanged(focusedDisplayId) }
    }

    fun notifyRotationChanged(displayId: Int, rotation: Int) {
        forEachWindowClient { it.onRotationChanged(displayId, rotation) }
    }

    fun notifyTaskRemoved(displayId: Int) {
        runMain {
            runCatching {
                forEachWindowClient { it.onTaskRemoved(displayId) }
                pendingStartCmds.remove(displayId)
                displayPackages.remove(displayId)
                sessions.remove(displayId)?.release()
                removeWindow(displayId)
            }.onFailure {
                log(TAG, "notifyTaskRemoved failed for display $displayId", it)
            }
        }
    }

    fun notifyTaskUpdated(displayId: Int, taskInfo: ActivityManager.RunningTaskInfo) {
        RunMainThreadQueue.add {
            runCatching {
                var backgroundColor = 0
                var statusBarColor = 0
                var navigationBarColor = 0
                var iconBitmap: Bitmap? = null
                var packageName: String? = null

                if (Build.VERSION.SDK_INT < 35) {
                    val topActivity = taskInfo.topActivity
                    val taskDescription = runCatching {
                        Instances.activityTaskManager.getTaskDescription(taskInfo.taskId)
                    }.getOrNull()
                    if (taskDescription != null) {
                        backgroundColor = taskDescription.backgroundColor
                        statusBarColor = taskDescription.backgroundColor
                        navigationBarColor = taskDescription.backgroundColor
                        iconBitmap = runCatching { taskDescription.icon }.getOrNull()
                    }
                    if (topActivity != null) {
                        packageName = topActivity.packageName
                        if (iconBitmap == null) {
                            runCatching {
                                val activityInfo = (Instances.iPackageManager as IPackageManagerHidden)
                                    .getActivityInfoCompat(topActivity, 0, taskInfo.getObjectAs("userId"))
                                val drawable = activityInfo.loadIcon(Instances.packageManager)
                                iconBitmap = drawableToBitmap(drawable)
                            }
                        }
                    }
                } else {
                    val activityManager = systemContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val runningTasks = activityManager.getRunningTasks(10)
                    for (task in runningTasks) {
                        if (task.taskId == taskInfo.taskId) {
                            packageName = task.baseActivity?.packageName ?: task.topActivity?.packageName
                            task.taskDescription?.let { td ->
                                backgroundColor = td.backgroundColor
                                statusBarColor = td.backgroundColor
                                navigationBarColor = td.backgroundColor
                                iconBitmap = runCatching { td.icon }.getOrNull()
                            }
                            break
                        }
                    }
                    if (packageName == null) {
                        packageName = taskInfo.baseActivity?.packageName ?: taskInfo.topActivity?.packageName
                    }
                    val targetActivity = taskInfo.topActivity ?: taskInfo.baseActivity
                    if (iconBitmap == null && targetActivity != null) {
                        runCatching {
                            val activityInfo = (Instances.iPackageManager as IPackageManagerHidden)
                                .getActivityInfoCompat(targetActivity, 0, taskInfo.getObjectAs("userId"))
                            val drawable = activityInfo.loadIcon(Instances.packageManager)
                            iconBitmap = drawableToBitmap(drawable)
                        }
                    }
                }

                // Track which packages & taskIds are active on this virtual display
                taskDisplayMap[taskInfo.taskId] = displayId
                val pkgsOnDisplay = displayPackages.getOrPut(displayId) {
                    ConcurrentHashMap.newKeySet()
                }
                val taskUserId = taskInfo.getObjectAs<Int>("userId")
                val added = listOfNotNull(
                    packageName,
                    taskInfo.topActivity?.packageName,
                    taskInfo.baseActivity?.packageName
                ).map { DisplayApp(it, taskUserId) }
                added.forEach { pkgsOnDisplay.add(it) }
                log(TAG, "notifyTaskUpdated display=$displayId taskId=${taskInfo.taskId} added=$added tracked=$pkgsOnDisplay")

                val bundle = Bundle().apply {
                    putInt("taskId", taskInfo.taskId)
                    putString("packageName", packageName)
                    putParcelable("icon", iconBitmap)
                    putInt("backgroundColor", backgroundColor)
                    putInt("statusBarColor", statusBarColor)
                    putInt("navigationBarColor", navigationBarColor)
                }

                forEachWindowClient { it.onTaskUpdated(displayId, bundle) }
            }.onFailure {
                log(TAG, "notifyTaskUpdated failed for display $displayId", it)
            }
        }
    }

    fun createWindow(startCmd: StartCmd?) {
        runCatching { Instances.iStatusBarService.collapsePanels() }
        runMain {
            runCatching {
                ensureSharedTaskStackListener()
                val width = config.defaultWindowWidth
                val height = config.defaultWindowHeight
                val screenInches = calculateScreenInches(width, height)
                val newDpi = calculateDpi(width, height, screenInches) - config.reduceDPI

                val virtualDisplay = Instances.displayManager.createVirtualDisplay(
                    "yamf${System.currentTimeMillis()}",
                    width,
                    height,
                    newDpi,
                    null,
                    config.flags or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                )
                val displayId = virtualDisplay.display.displayId
                (Instances.windowManager as WindowManagerHidden).setDisplayImePolicy(
                    displayId,
                    if (config.showImeInWindow) WindowManagerHidden.DISPLAY_IME_POLICY_LOCAL
                    else WindowManagerHidden.DISPLAY_IME_POLICY_FALLBACK_DISPLAY
                )

                val rotationWatcher = object : IRotationWatcher.Stub() {
                    override fun onRotationChanged(rotation: Int) {
                        runMain {
                            notifyRotationChanged(displayId, rotation)
                        }
                    }
                }

                for (attempt in 1..3) {
                    val ok = runCatching {
                        Instances.iWindowManager.watchRotation(rotationWatcher, displayId)
                    }.isSuccess
                    if (ok) break
                }

                val session = VirtualDisplaySession(displayId, virtualDisplay, rotationWatcher)
                sessions[displayId] = session
                addWindow(displayId)
                // Don't start the app yet — wait until the user-space surface is attached
                // (a VirtualDisplay with no surface and without OWN_CONTENT_ONLY mirrors the main
                // display, which causes the "duplicated screen" and duplicate-touch launcher crash)
                startCmd?.let { pendingStartCmds[displayId] = it }

                val bundle = Bundle().apply {
                    putString("configJson", gson.toJson(config))
                    putInt("width", width)
                    putInt("height", height)
                    putInt("dpi", newDpi)
                }
                dispatchWindowCreated(displayId, bundle)
            }.onFailure {
                log(TAG, "createWindow failed", it)
            }
        }
    }

    init {
        log(TAG, "reYAMF service initialized")
    }

    override fun getVersionName(): String {
        return BuildConfig.VERSION_NAME
    }

    override fun getVersionCode(): Int {
        return BuildConfig.VERSION_CODE
    }

    override fun getUid(): Int {
        return Process.myUid()
    }

    override fun createWindow() {
        runMain {
            createWindow(null)
        }
    }

    override fun getBuildTime(): Long {
        return BuildConfig.BUILD_TIME
    }

    override fun getConfigJson(): String {
        return gson.toJson(config)
    }

    override fun updateConfig(newConfig: String) {
        config = gson.fromJson(newConfig, Config::class.java)
        runMain {
            configFile.writeText(newConfig)
            Log.d(TAG, "updateConfig: $config")
        }
    }

    override fun registerOpenCountListener(iOpenCountListener: IOpenCountListener) {
        iOpenCountListenerSet.add(iOpenCountListener)
        iOpenCountListener.onUpdate(openWindowCount)
    }

    override fun unregisterOpenCountListener(iOpenCountListener: IOpenCountListener?) {
        iOpenCountListenerSet.remove(iOpenCountListener)
    }

    override fun registerAppLaunchListener(listener: IAppLaunchListener?) {
        listener?.let { appLaunchListeners.add(it) }
    }

    override fun unregisterAppLaunchListener(listener: IAppLaunchListener?) {
        listener?.let { appLaunchListeners.remove(it) }
    }

    fun notifyAppLaunched(packageName: String, userId: Int) {
        if (appLaunchListeners.isEmpty()) return
        val toRemove = mutableSetOf<IAppLaunchListener>()
        appLaunchListeners.forEach { listener ->
            runCatching {
                listener.onAppLaunched(packageName, userId)
            }.onFailure {
                toRemove.add(listener)
            }
        }
        if (toRemove.isNotEmpty()) {
            appLaunchListeners.removeAll(toRemove)
        }
    }

    override fun currentToWindow() {
        runMain {
            val task = getTopRootTask(0) ?: return@runMain

            if (task.baseActivity?.packageName != "com.android.launcher3") {
                createWindow(StartCmd(taskId = task.taskId))
            }
        }
    }

    override fun resetAllWindow() {
        runMain {
            runCatching { Instances.iStatusBarService.collapsePanels() }
            forEachWindowClient { it.onResetAllWindow() }
            systemContext.sendBroadcast(Intent(ACTION_RESET_ALL_WINDOW))
        }
    }

    override fun getAppList(): List<AppInfo?>? {
        return listOf()
    }

    override fun createWindowUserspace(appInfo: AppInfo?) {
        runMain {
            appInfo?.let {
                val pkg = it.activityInfo.packageName
                val existingDisplayId = findDisplayIdForPackage(pkg, it.userId)
                if (existingDisplayId != null && sessions.containsKey(existingDisplayId)) {
                    log(TAG, "createWindowUserspace: $pkg user=${it.userId} already active on display $existingDisplayId, bringing to front")
                    moveToTop(existingDisplayId)
                    return@runMain
                }
                createWindow(StartCmd(it.activityInfo.componentName, it.userId))
            }
        }
    }

    override fun getAppListAsync(callback: IAppListCallback) {
        runMain {
            var apps: List<ActivityInfo>
            val showApps: MutableList<AppInfo> = mutableListOf()
            val users = mutableMapOf<Int, String>()
            Instances.userManager.invokeMethodAs<List<UserInfo>>(
                "getUsers",
                args(true, true, true),
                argTypes(java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            )!!
                .filter { it.isProfile || it.isPrimary }
                .forEach {
                    users[it.id] = it.name
                }

            users.forEach { (userId, userName) ->
                apps = (Instances.packageManager as PackageManagerHidden).queryIntentActivitiesAsUser(
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                    }, 0, userId
                ).map { resolveInfo ->
                    // PackageManager reuses one ActivityInfo per component and rewrites it
                    // for the next user. Snapshot now so user 0 does not later look like user 10.
                    snapshotActivityInfo(
                        (Instances.iPackageManager as IPackageManagerHidden).getActivityInfoCompat(
                            ComponentName(
                                resolveInfo.activityInfo.packageName,
                                resolveInfo.activityInfo.name
                            ),
                            0,
                            userId
                        )
                    )
                }

                apps.forEach { activityInfo ->
                    showApps.add(AppInfo(activityInfo, userId, userName))
                }
            }

            showApps.chunked(5).forEach { chunk ->
                callback.onAppListReceived(chunk.toMutableList())
            }

            callback.onAppListFinished()
        }
    }

    private fun snapshotActivityInfo(activityInfo: ActivityInfo): ActivityInfo {
        val parcel = Parcel.obtain()
        return try {
            activityInfo.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            ActivityInfo.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        return when (drawable) {
            is BitmapDrawable -> drawable.bitmap
            is AdaptiveIconDrawable -> {
                val size = 108
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bitmap
            }
            else -> {
                val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 1
                val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 1
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bitmap
            }
        }
    }

    override fun getAppIcon(callback: IAppIconCallback, appInfo: AppInfo) {
        runMain {
            val drawable = appInfo.activityInfo.loadIcon(Instances.packageManager)
            val bitmap = drawableToBitmap(drawable) ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            val byteArray = stream.toByteArray()
            callback.onResult(byteArray)
        }
    }

    override fun collapseStatusBarPanel() {
        runMain {
            Instances.iStatusBarService.collapsePanels()
        }
    }

    override fun registerWindowClient(client: IWindowClient) {
        runMain {
            val binder = client.asBinder()
            windowClients[binder] = client
            runCatching {
                binder.linkToDeath({
                    runMain { windowClients.remove(binder) }
                }, 0)
            }

            if (pendingWindows.isNotEmpty()) {
                val iterator = pendingWindows.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    runCatching {
                        client.onWindowCreated(entry.key, entry.value)
                        iterator.remove()
                    }
                }
            }
            if (currentDisplayId != 0) {
                runCatching { client.onTopDisplayChanged(currentDisplayId) }
            }
        }
    }

    override fun unregisterWindowClient(client: IWindowClient?) {
        runMain {
            client?.let { windowClients.remove(it.asBinder()) }
        }
    }

    override fun setWindowSurface(displayId: Int, surface: Surface?) {
        runMain {
            sessions[displayId]?.let { session ->
                session.virtualDisplay.surface = surface
            }
            // Now that the surface is attached, it is safe to start/move the app onto the
            // VirtualDisplay.  Doing this earlier would leave the VD surface-less which causes it
            // to mirror Display 0 — producing the "duplicated screen" and duplicate-touch crashes.
            if (surface != null) {
                pendingStartCmds.remove(displayId)?.also { cmd ->
                    cmd.startAuto(displayId)
                    focusVirtualDisplay(displayId)
                    // Eagerly seed displayPackages with the starting package or tasks on displayId
                    val pkgs = displayPackages.getOrPut(displayId) { ConcurrentHashMap.newKeySet() }
                    val cmdUserId = cmd.userId
                    if (cmdUserId != null) {
                        cmd.componentName?.packageName?.let { pkgs.add(DisplayApp(it, cmdUserId)) }
                    }
                    runCatching {
                        Instances.activityTaskManager.getAllRootTaskInfosOnDisplay(displayId).forEach { task ->
                            taskDisplayMap[task.taskId] = displayId
                            task.topActivity?.packageName?.let { pkgs.add(DisplayApp(it, task.getObjectAs("userId"))) }
                            task.baseActivity?.packageName?.let { pkgs.add(DisplayApp(it, task.getObjectAs("userId"))) }
                        }
                    }
                    log(TAG, "setWindowSurface display=$displayId seeded packages=$pkgs (cmd=$cmd)")
                }
            }
        }
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        runMain {
            sessions[displayId]?.let { session ->
                session.virtualDisplay.resize(width, height, dpi)
            }
        }
    }

    override fun injectMotionEvent(displayId: Int, event: MotionEvent) {
        if (displayId <= 0) return
        val token = Binder.clearCallingIdentity()
        try {
            val newEvent = MotionEvent.obtain(event)
            newEvent.invokeMethod("setDisplayId", args(displayId), argTypes(Integer.TYPE))
            Instances.inputManager.injectInputEvent(newEvent, 0)
            newEvent.recycle()
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun moveToFullscreen(displayId: Int) {
        val token = Binder.clearCallingIdentity()
        try {
            runMain {
                getTopRootTask(displayId)?.let { task ->
                    Instances.activityTaskManager.moveRootTaskToDisplay(task.taskId, 0)
                }
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun destroyWindow(displayId: Int) {
        runMain {
            pendingStartCmds.remove(displayId)
            displayPackages.remove(displayId)
            sessions.remove(displayId)?.release()
            removeWindow(displayId)
        }
    }

    override fun windowMovedToTop(displayId: Int) {
        runMain {
            moveToTop(displayId)
        }
    }

    private val OpenInYAMFBroadcastReceiver: BroadcastReceiver.(Context, Intent) -> Unit =
        { _: Context, intent: Intent ->
            val taskId = intent.getIntExtra(EXTRA_TASK_ID, 0)
            val componentName =
                intent.getParcelableExtra(EXTRA_COMPONENT_NAME, ComponentName::class.java)
            val userId = intent.getIntExtra(EXTRA_USER_ID, 0)
            val source = intent.getIntExtra(EXTRA_SOURCE, SOURCE_UNSPECIFIED)
            createWindow(StartCmd(componentName, userId, taskId))

            if (source == SOURCE_RECENT && config.recentBackHome) {
                val down = KeyEvent(
                    SystemClock.uptimeMillis(),
                    SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_HOME,
                    0
                ).apply {
                    this.source = InputDevice.SOURCE_KEYBOARD
                    this.invokeMethod("setDisplayId", args(0), argTypes(Integer.TYPE))
                }
                Instances.inputManager.injectInputEvent(down, 0)
                val up = KeyEvent(
                    SystemClock.uptimeMillis(),
                    SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_UP,
                    KeyEvent.KEYCODE_HOME,
                    0
                ).apply {
                    this.source = InputDevice.SOURCE_KEYBOARD
                    this.invokeMethod("setDisplayId", args(0), argTypes(Integer.TYPE))
                }
                Instances.inputManager.injectInputEvent(up, 0)
            }
        }
}
