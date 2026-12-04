package com.mja.reyamf.manager.core.domain.repository

import com.mja.reyamf.common.model.Config
import kotlinx.coroutines.flow.StateFlow

interface ISettingRepository {
    val config: StateFlow<Config>

    val useAppList: StateFlow<Boolean>

    val sidebarSwipeToExpand: StateFlow<Boolean>

    fun updateConfig(transform: (Config) -> Config)

    fun setUseAppList(enabled: Boolean)

    fun setSidebarSwipeToExpand(enabled: Boolean)
}
