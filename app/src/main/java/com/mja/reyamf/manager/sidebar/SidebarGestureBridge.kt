package com.mja.reyamf.manager.sidebar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Shared in-process state synchronizing interactive finger-driven expansion between
 * [SidebarService] (which holds the active touch stream) and [SidebarMenuService]
 * (which renders the expanding menu overlay).
 */
object SidebarGestureBridge {
    var isDragging by mutableStateOf(false)
    var dragProgress by mutableFloatStateOf(0f)
    var commitEventId by mutableIntStateOf(0)
    var shouldCommit by mutableStateOf(false)
    var pillTopOnScreenY by mutableIntStateOf(-1)

    fun beginDrag(initialProgress: Float) {
        shouldCommit = false
        isDragging = true
        dragProgress = initialProgress
    }

    fun updateDrag(progress: Float) {
        dragProgress = progress
    }

    fun finishDrag(commit: Boolean) {
        isDragging = false
        shouldCommit = commit
        commitEventId++
    }

    fun beginTapOpen() {
        isDragging = false
        dragProgress = 0f
        shouldCommit = true
        commitEventId++
    }

    fun reset() {
        isDragging = false
        dragProgress = 0f
        shouldCommit = false
    }
}
