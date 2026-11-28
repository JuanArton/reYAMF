package android.app

import java.lang.reflect.Method

object ITaskStackListenerProxy {
    private val onTaskMovedToFrontMethod: Method by lazy {
        TaskStackListener::class.java.getMethod(
            "onTaskMovedToFront",
            ActivityManager.RunningTaskInfo::class.java
        )
    }
    private val onTaskDescriptionChangedMethod: Method by lazy {
        TaskStackListener::class.java.getMethod(
            "onTaskDescriptionChanged",
            ActivityManager.RunningTaskInfo::class.java
        )
    }
    private val onTaskRemovalStartedMethod: Method by lazy {
        TaskStackListener::class.java.getMethod(
            "onTaskRemovalStarted",
            ActivityManager.RunningTaskInfo::class.java
        )
    }
    private val onTaskRemovedMethod: Method by lazy {
        TaskStackListener::class.java.getMethod(
            "onTaskRemoved",
            Int::class.javaPrimitiveType
        )
    }

    fun newInstance(
        @Suppress("UNUSED_PARAMETER") classLoader: ClassLoader,
        intercept: (Array<Any?>, Method) -> Any?
    ): ITaskStackListener {
        return object : TaskStackListener() {
            override fun onTaskMovedToFront(taskInfo: ActivityManager.RunningTaskInfo?) {
                intercept(arrayOf(taskInfo), onTaskMovedToFrontMethod)
            }

            override fun onTaskDescriptionChanged(taskInfo: ActivityManager.RunningTaskInfo?) {
                intercept(arrayOf(taskInfo), onTaskDescriptionChangedMethod)
            }

            override fun onTaskRemovalStarted(taskInfo: ActivityManager.RunningTaskInfo?) {
                intercept(arrayOf(taskInfo), onTaskRemovalStartedMethod)
            }

            override fun onTaskRemoved(taskId: Int) {
                intercept(arrayOf(taskId), onTaskRemovedMethod)
            }
        }
    }
}
