package com.mja.reyamf.manager.core.domain.usecase

import com.mja.reyamf.common.model.Config
import com.mja.reyamf.manager.core.domain.repository.ISettingRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

class SettingUseCaseImpl @Inject constructor(
    private val settingRepository: ISettingRepository
) : SettingUseCase {
    override val config: StateFlow<Config> = settingRepository.config

    override val useAppList: StateFlow<Boolean> = settingRepository.useAppList

    override val sidebarSwipeToExpand: StateFlow<Boolean> = settingRepository.sidebarSwipeToExpand

    override val sidebarPillWidth: StateFlow<Float> = settingRepository.sidebarPillWidth

    override val sidebarPillHeight: StateFlow<Int> = settingRepository.sidebarPillHeight

    override fun updateConfig(transform: (Config) -> Config) =
        settingRepository.updateConfig(transform)

    override fun setUseAppList(enabled: Boolean) =
        settingRepository.setUseAppList(enabled)

    override fun setSidebarSwipeToExpand(enabled: Boolean) =
        settingRepository.setSidebarSwipeToExpand(enabled)

    override fun setSidebarPillWidth(dp: Float) =
        settingRepository.setSidebarPillWidth(dp)

    override fun setSidebarPillHeight(dp: Int) =
        settingRepository.setSidebarPillHeight(dp)
}
