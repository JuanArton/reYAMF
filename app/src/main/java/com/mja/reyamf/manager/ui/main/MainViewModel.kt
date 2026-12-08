package com.mja.reyamf.manager.ui.main

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mja.reyamf.BuildConfig
import com.mja.reyamf.manager.core.domain.usecase.SettingUseCase
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.sidebar.SidebarService
import com.mja.reyamf.xposed.IOpenCountListener
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private data class Activation(val status: ActivationStatus, val versionText: String)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val settingUseCase: SettingUseCase,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val openCount = MutableStateFlow(0)
    private val activation = MutableStateFlow(loadActivation())

    private val openCountListener = object : IOpenCountListener.Stub() {
        override fun onUpdate(count: Int) {
            openCount.value = count
        }
    }

    val uiState: StateFlow<MainUiState> = combine(
        settingUseCase.config,
        settingUseCase.sidebarSwipeToExpand,
        openCount,
        activation
    ) { config, swipeToExpand, count, act ->
        MainUiState(
            status = act.status,
            versionText = act.versionText,
            openCount = count,
            config = config,
            sidebarSwipeToExpand = swipeToExpand
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = currentUiState()
    )

    init {
        YAMFManagerProxy.registerOpenCountListener(openCountListener)

        YAMFManagerProxy.addServiceConnectedListener { activation.value = loadActivation() }
    }

    override fun onCleared() {
        super.onCleared()
        YAMFManagerProxy.unregisterOpenCountListener(openCountListener)
    }

    fun createWindow() = YAMFManagerProxy.createWindow()

    fun currentToWindow() = YAMFManagerProxy.currentToWindow()

    fun setEnableSidebar(enabled: Boolean) =
        settingUseCase.updateConfig { it.copy(enableSidebar = enabled) }

    fun setLaunchSidebarAtBoot(enabled: Boolean) =
        settingUseCase.updateConfig { it.copy(launchSideBarAtBoot = enabled) }

    fun setSidebarPosition(right: Boolean) {
        settingUseCase.updateConfig { it.copy(sidebarPosition = right) }
        restartSidebar(delayMillis = 1000)
    }

    fun setSidebarSwipeToExpand(enabled: Boolean) {
        settingUseCase.setSidebarSwipeToExpand(enabled)
        SidebarService.setSwipeToExpand(enabled)
    }

    fun setSidebarTransparency(percent: Int) {
        settingUseCase.updateConfig { it.copy(sidebarTransparency = percent) }
        restartSidebar(delayMillis = 500)
    }

    fun setSidebarPillWidth(dp: Float) {
        settingUseCase.updateConfig { it.copy(sidebarPillWidth = dp) }
        restartSidebar(delayMillis = 500)
    }

    fun setSidebarPillHeight(dp: Int) {
        settingUseCase.updateConfig { it.copy(sidebarPillHeight = dp) }
        restartSidebar(delayMillis = 500)
    }

    fun launchSidebar() = startSidebarService()

    private fun restartSidebar(delayMillis: Long) {
        viewModelScope.launch {
            startSidebarService()
            delay(delayMillis)
            startSidebarService()
        }
    }

    private fun startSidebarService() {
        context.startService(Intent(context, SidebarService::class.java))
    }

    private fun currentUiState() = MainUiState(
        status = activation.value.status,
        versionText = activation.value.versionText,
        openCount = openCount.value,
        config = settingUseCase.config.value,
        sidebarSwipeToExpand = settingUseCase.sidebarSwipeToExpand.value
    )

    private fun loadActivation(): Activation {
        val status = when (YAMFManagerProxy.buildTime) {
            0L -> ActivationStatus.NOT_ACTIVATED
            BuildConfig.BUILD_TIME -> ActivationStatus.ACTIVATED
            else -> ActivationStatus.NEED_REBOOT
        }
        val versionText = when (status) {
            ActivationStatus.ACTIVATED -> buildString {
                append(YAMFManagerProxy.versionName)
                append(" (${YAMFManagerProxy.versionCode})")
            }
            ActivationStatus.NEED_REBOOT -> buildString {
                append("system: ${YAMFManagerProxy.versionName} (${YAMFManagerProxy.versionCode})\n")
                append("module: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            ActivationStatus.NOT_ACTIVATED -> ""
        }
        return Activation(status, versionText)
    }
}
