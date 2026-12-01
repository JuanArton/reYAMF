package com.mja.reyamf.manager.ui.setting

import com.mja.reyamf.common.model.Config

data class SettingUiState(
    val config: Config = Config(),
    val useAppList: Boolean = true
)
