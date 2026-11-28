package com.mja.reyamf.xposed.utils

import com.mja.reyamf.common.runMain
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

object RunMainThreadQueue {
    private val queue = ConcurrentLinkedQueue<suspend CoroutineScope.() -> Unit>()
    private val isDraining = AtomicBoolean(false)

    fun add(run: suspend CoroutineScope.() -> Unit) {
        queue.offer(run)
        if (isDraining.compareAndSet(false, true)) {
            runMain {
                try {
                    while (true) {
                        val task = queue.poll()
                        if (task == null) {
                            isDraining.set(false)
                            // Re-check in case an item was offered right before isDraining was cleared
                            if (queue.isNotEmpty() && isDraining.compareAndSet(false, true)) {
                                continue
                            }
                            break
                        }
                        runCatching { task.invoke(this) }
                    }
                } catch (_: Throwable) {
                    isDraining.set(false)
                }
            }
        }
    }
}