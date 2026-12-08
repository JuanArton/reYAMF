package com.mja.reyamf.manager.core.repository

import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.manager.core.data.source.local.ConfigDataSource
import com.mja.reyamf.manager.core.data.source.local.deepCopy
import com.mja.reyamf.manager.core.domain.repository.ISettingRepository
import com.mja.reyamf.manager.services.YAMFManagerProxy
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingRepository @Inject constructor(
    private val dataSource: ConfigDataSource
) : ISettingRepository {
    override val config: StateFlow<Config> = dataSource.config

    override val useAppList: StateFlow<Boolean> = dataSource.useAppList

    override val sidebarSwipeToExpand: StateFlow<Boolean> = dataSource.sidebarSwipeToExpand

    override val sidebarPillWidth: StateFlow<Float> = dataSource.sidebarPillWidth

    override val sidebarPillHeight: StateFlow<Int> = dataSource.sidebarPillHeight

    private var hasLocalEdits = false

    init {
        YAMFManagerProxy.addServiceConnectedListener { reload() }
    }

    override fun updateConfig(transform: (Config) -> Config) {
        hasLocalEdits = true
        val updated = transform(config.value.deepCopy())
        dataSource.updateConfig(updated)
        YAMFManagerProxy.updateConfig(gson.toJson(updated))
    }

    override fun setUseAppList(enabled: Boolean) {
        dataSource.setUseAppList(enabled)
    }

    override fun setSidebarSwipeToExpand(enabled: Boolean) {
        dataSource.setSidebarSwipeToExpand(enabled)
    }

    override fun setSidebarPillWidth(dp: Float) {
        dataSource.setSidebarPillWidth(dp)
    }

    override fun setSidebarPillHeight(dp: Int) {
        dataSource.setSidebarPillHeight(dp)
    }

    private fun reload() {
        if (hasLocalEdits) return
        dataSource.reload()
    }
}
