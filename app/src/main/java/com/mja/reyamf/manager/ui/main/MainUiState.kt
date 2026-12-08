package com.mja.reyamf.manager.ui.main

import com.mja.reyamf.common.model.Config

data class MainUiState(
    val status: ActivationStatus = ActivationStatus.NOT_ACTIVATED,
    val versionText: String = "",
    val openCount: Int = 0,
    val config: Config = Config(),
    val sidebarSwipeToExpand: Boolean = true,
    val sidebarPillWidth: Float = 3.5f,
    val sidebarPillHeight: Int = 75
)
