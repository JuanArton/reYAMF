package com.mja.reyamf.manager.core.domain.repository

import com.mja.reyamf.common.model.Config
import kotlinx.coroutines.flow.StateFlow

interface ISettingRepository {
    val config: StateFlow<Config>

    val useAppList: StateFlow<Boolean>

    val sidebarSwipeToExpand: StateFlow<Boolean>

    val sidebarPillWidth: StateFlow<Float>

    val sidebarPillHeight: StateFlow<Int>

    fun updateConfig(transform: (Config) -> Config)

    fun setUseAppList(enabled: Boolean)

    fun setSidebarSwipeToExpand(enabled: Boolean)

    fun setSidebarPillWidth(dp: Float)

    fun setSidebarPillHeight(dp: Int)
}
