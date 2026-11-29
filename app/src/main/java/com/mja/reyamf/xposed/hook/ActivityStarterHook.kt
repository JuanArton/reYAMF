package com.mja.reyamf.xposed.hook

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.IPackageManagerHidden
import android.content.pm.PackageManager
import android.content.pm.PackageManagerHidden
import android.os.Binder
import android.os.UserHandle
import com.github.kyuubiran.ezxhelper.utils.argTypes
import com.github.kyuubiran.ezxhelper.utils.args
import com.github.kyuubiran.ezxhelper.utils.invokeMethod
import com.github.kyuubiran.ezxhelper.utils.newInstance
import com.mja.reyamf.common.runMain
import com.mja.reyamf.xposed.services.YAMFManager
import com.mja.reyamf.xposed.utils.Instances
import com.mja.reyamf.xposed.utils.getActivityInfoCompat
import com.mja.reyamf.xposed.utils.log
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Intercepts activity launches BEFORE they execute and redirects them to an active
 * reYAMF freeform window if — and ONLY if — the target package is already running on one
 * of reYAMF's virtual displays.
 *
 * Strategy: hookBefore ActivityStarter.execute():
 *   • Inspects mRequest BEFORE execution (note: afterHookedMethod cannot be used reliably
 *     because ActivityStarter.finally { onExecutionComplete() } resets mRequest to nulls).
 *   • When the target package AND user match an active reYAMF virtual display and the launch
 *     isn't already targeting that display, ABORTS/KILLS the original launch (`param.result = START_ABORTED`)
 *     and relaunches the cloned Intent directly targeting `launchDisplayId = targetDisplayId`.
 *   • Uses a ThreadLocal [relaunching] flag so our synchronous relaunch passes through untouched.
 */
object ActivityStarterHook {
    private const val TAG = "reYAMF_IntentRedirect"

    /**
     * ActivityManager.START_ABORTED (positive 102 in AOSP, fallback 102).
     * Returning a non-negative START_* code aborts the ActivityStarter without causing
     * Instrumentation.checkStartActivityResult() in the caller to throw an exception.
     */
    private val startAbortedCode: Int by lazy {
        runCatching {
            ActivityManager::class.java.getField("START_ABORTED").getInt(null)
        }.getOrElse {
            102
        }
    }

    /**
     * Set while we synchronously re-launch an intercepted intent from systemContext,
     * so the relaunched call passes straight through this hook untouched.
     */
    private val relaunching = ThreadLocal<Boolean>()

    fun install(classLoader: ClassLoader) {
        log(TAG, "Installing ActivityStarterHook (START_ABORTED=$startAbortedCode)")

        // Preferred: ActivityStarter.execute() — covers every launch path
        val installedStarter = runCatching {
            val starterClass = XposedHelpers.findClass(
                "com.android.server.wm.ActivityStarter", classLoader
            )
            val executeMethod = starterClass.declaredMethods.firstOrNull { m ->
                m.name == "execute" && m.parameterTypes.isEmpty()
            }
            if (executeMethod != null) {
                XposedBridge.hookMethod(executeMethod, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        runCatching { onExecuteBefore(param) }.onFailure {
                            log(TAG, "hook error in onExecuteBefore: ${it.message}", it)
                        }
                    }
                })
                log(TAG, "Hooked ActivityStarter.execute() [before]")
                true
            } else {
                log(TAG, "ActivityStarter.execute() not found, will try fallback")
                false
            }
        }.getOrDefault(false)

        if (installedStarter) return

        // Fallback: hook startActivityAsUser on ATMS
        runCatching {
            val atmsClass = XposedHelpers.findClass(
                "com.android.server.wm.ActivityTaskManagerService", classLoader
            )
            val method = atmsClass.declaredMethods.firstOrNull { m ->
                m.name == "startActivityAsUser" &&
                        m.parameterTypes.any { it == Intent::class.java }
            }
            if (method != null) {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        runCatching { onStartActivityAsUserBefore(param) }.onFailure {
                            log(TAG, "fallback hook error: ${it.message}", it)
                        }
                    }
                })
                log(TAG, "Hooked ATMS.startActivityAsUser() [before, fallback]")
            } else {
                log(TAG, "No suitable ATMS.startActivityAsUser overload found")
            }
        }.onFailure {
            log(TAG, "Failed to install fallback hook", it)
        }
    }

    // -------------------------------------------------------------------------
    // Before-hook for ActivityStarter.execute()
    // -------------------------------------------------------------------------

    private fun onExecuteBefore(param: XC_MethodHook.MethodHookParam) {
        if (!YAMFManager.isReady) return

        val starter = param.thisObject ?: return
        val request = runCatching {
            XposedHelpers.getObjectField(starter, "mRequest")
        }.getOrNull() ?: return

        val intent = runCatching {
            XposedHelpers.getObjectField(request, "intent") as? Intent
        }.getOrNull() ?: return

        val callingPackage = runCatching {
            XposedHelpers.getObjectField(request, "callingPackage") as? String
        }.getOrNull()

        val userId = runCatching {
            XposedHelpers.getIntField(request, "userId")
        }.getOrDefault(0)

        val requestActivityInfo = runCatching {
            XposedHelpers.getObjectField(request, "activityInfo") as? ActivityInfo
        }.getOrNull()

        val safeOptions = runCatching {
            XposedHelpers.getObjectField(request, "activityOptions")
        }.getOrNull()

        val existingLaunchDisplayId = extractLaunchDisplayId(safeOptions)

        handleLaunch(
            param = param,
            intent = intent,
            callingPackage = callingPackage,
            userId = userId,
            requestActivityInfo = requestActivityInfo,
            existingLaunchDisplayId = existingLaunchDisplayId,
            sourceTag = "execute"
        )
    }

    // -------------------------------------------------------------------------
    // Before-hook for ATMS.startActivityAsUser() fallback
    // -------------------------------------------------------------------------

    private fun onStartActivityAsUserBefore(param: XC_MethodHook.MethodHookParam) {
        if (!YAMFManager.isReady) return
        val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
        val callingPackage = param.args.getOrNull(1) as? String
        handleLaunch(
            param = param,
            intent = intent,
            callingPackage = callingPackage,
            userId = 0,
            requestActivityInfo = null,
            existingLaunchDisplayId = null,
            sourceTag = "atms"
        )
    }

    // -------------------------------------------------------------------------
    // Core decision, kill, and relaunch logic
    // -------------------------------------------------------------------------

    private fun handleLaunch(
        param: XC_MethodHook.MethodHookParam,
        intent: Intent,
        callingPackage: String?,
        userId: Int,
        requestActivityInfo: ActivityInfo?,
        existingLaunchDisplayId: Int?,
        sourceTag: String
    ) {
        val activeSessions = YAMFManager.hasActiveSessions()

        if (relaunching.get() == true) {
            if (activeSessions) {
                log(TAG, "[$sourceTag] RELAUNCH pass-through: intent=$intent launchDisplayId=$existingLaunchDisplayId")
            }
            return
        }

        if (!activeSessions) return

        val (resolvedInfo, targetPackage, pkgSource) = resolveTarget(intent, userId, requestActivityInfo)

        log(
            TAG,
            "[$sourceTag] caller=$callingPackage uid=${Binder.getCallingUid()} userId=$userId " +
                "targetPkg=$targetPackage($pkgSource) cmp=${intent.component} act=${intent.action} " +
                "flags=0x${Integer.toHexString(intent.flags)} reqDisplayId=$existingLaunchDisplayId " +
                "enabled=${YAMFManager.config.redirectIntentToFreeform} ${YAMFManager.debugActiveDisplays()}"
        )

        if (!YAMFManager.config.redirectIntentToFreeform) {
            log(TAG, "Skip: redirectIntentToFreeform is disabled")
            return
        }

        if (targetPackage == null) {
            log(TAG, "Skip: targetPackage resolved to null for intent=$intent")
            return
        }

        if (targetPackage == "com.mja.reyamf") {
            return
        }

        val targetDisplayId = YAMFManager.findDisplayIdForPackage(targetPackage, userId)
        if (targetDisplayId == null) {
            log(TAG, "No match: $targetPackage user=$userId is not active in any reYAMF window")
            return
        }

        if (existingLaunchDisplayId == targetDisplayId) {
            log(TAG, "Skip: $targetPackage is already targeting display $targetDisplayId")
            return
        }

        // Kill the original launch on display 0 / caller stack
        param.result = startAbortedCode
        log(
            TAG,
            "KILLED original intent ($sourceTag) for $targetPackage with START_ABORTED=$startAbortedCode; " +
                "relaunching to display=$targetDisplayId (launchMode=${resolvedInfo?.launchMode})"
        )

        val relaunchIntent = Intent(intent).apply {
            removeFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // For standard launchMode activities (when not singleTask/singleTop/singleInstance),
            // FLAG_ACTIVITY_NEW_TASK alone on an existing task can trigger START_TASK_TO_FRONT and
            // drop the new share intent instead of delivering it. Adding MULTIPLE_TASK ensures a
            // fresh ShareActivity instance is created on targetDisplayId if needed.
            if (resolvedInfo != null && resolvedInfo.launchMode == ActivityInfo.LAUNCH_MULTIPLE) {
                addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            }
        }

        val options = ActivityOptions.makeBasic().apply {
            launchDisplayId = targetDisplayId
            runCatching {
                invokeMethod("setCallerDisplayId", args(targetDisplayId), argTypes(Integer.TYPE))
            }
        }

        val userHandle = runCatching {
            UserHandle::class.java.newInstance(args(userId), argTypes(Integer.TYPE))
        }.getOrNull()

        relaunching.set(true)
        val token = Binder.clearCallingIdentity()
        try {
            log(
                TAG,
                "Relaunching via systemContext.startActivityAsUser: intent=$relaunchIntent " +
                    "flags=0x${Integer.toHexString(relaunchIntent.flags)} display=$targetDisplayId user=$userId"
            )
            Instances.systemContext.invokeMethod(
                "startActivityAsUser",
                args(relaunchIntent, options.toBundle(), userHandle),
                argTypes(Intent::class.java, android.os.Bundle::class.java, UserHandle::class.java)
            )
            log(TAG, "Relaunch startActivityAsUser succeeded for $targetPackage on display $targetDisplayId")
            runMain {
                YAMFManager.moveToTop(targetDisplayId)
            }
        } catch (t: Throwable) {
            log(TAG, "Relaunch FAILED for $targetPackage on display $targetDisplayId: ${t.message}", t)
        } finally {
            Binder.restoreCallingIdentity(token)
            relaunching.set(false)
        }
    }

    private fun resolveTarget(
        intent: Intent,
        userId: Int,
        requestActivityInfo: ActivityInfo?
    ): Triple<ActivityInfo?, String?, String> {
        if (requestActivityInfo != null) {
            return Triple(requestActivityInfo, requestActivityInfo.packageName, "request.activityInfo")
        }

        val token = Binder.clearCallingIdentity()
        try {
            val component = intent.component
            if (component != null) {
                val info = runCatching {
                    (Instances.iPackageManager as IPackageManagerHidden)
                        .getActivityInfoCompat(component, 0, userId)
                }.getOrNull()
                return Triple(info, component.packageName, "intent.component")
            }

            val explicitPkg = intent.`package`
            if (explicitPkg != null) {
                val info = runCatching {
                    (Instances.packageManager as PackageManagerHidden)
                        .queryIntentActivitiesAsUser(intent, PackageManager.MATCH_DEFAULT_ONLY, userId)
                        .firstOrNull()?.activityInfo
                }.getOrNull()
                return Triple(info, info?.packageName ?: explicitPkg, "intent.package")
            }

            val resolved = runCatching {
                (Instances.packageManager as PackageManagerHidden)
                    .queryIntentActivitiesAsUser(intent, PackageManager.MATCH_DEFAULT_ONLY, userId)
                    .firstOrNull()?.activityInfo
            }.getOrNull()

            return Triple(resolved, resolved?.packageName, "pm.query")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun extractLaunchDisplayId(safeOptions: Any?): Int? {
        if (safeOptions == null) return null
        return runCatching {
            val orig = XposedHelpers.getObjectField(safeOptions, "mOriginalOptions") as? ActivityOptions
            if (orig != null) return@runCatching orig.launchDisplayId
            val caller = XposedHelpers.getObjectField(safeOptions, "mCallerOptions") as? ActivityOptions
            caller?.launchDisplayId
        }.getOrNull()
    }
}
