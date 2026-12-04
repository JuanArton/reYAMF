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

    override fun updateConfig(transform: (Config) -> Config) =
        settingRepository.updateConfig(transform)

    override fun setUseAppList(enabled: Boolean) =
        settingRepository.setUseAppList(enabled)

    override fun setSidebarSwipeToExpand(enabled: Boolean) =
        settingRepository.setSidebarSwipeToExpand(enabled)
}
