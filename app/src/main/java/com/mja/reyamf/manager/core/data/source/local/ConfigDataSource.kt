package com.mja.reyamf.manager.core.data.source.local

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.manager.services.YAMFManagerProxy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConfigDataSource @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val KEY_USE_APP_LIST = "useAppList"
        const val KEY_SIDEBAR_SWIPE_TO_EXPAND = "sidebarSwipeToExpand"
    }

    private val preferences: SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<Config> = _config.asStateFlow()

    private val _useAppList = MutableStateFlow(preferences.getBoolean(KEY_USE_APP_LIST, true))
    val useAppList: StateFlow<Boolean> = _useAppList.asStateFlow()

    private val _sidebarSwipeToExpand =
        MutableStateFlow(preferences.getBoolean(KEY_SIDEBAR_SWIPE_TO_EXPAND, true))
    val sidebarSwipeToExpand: StateFlow<Boolean> = _sidebarSwipeToExpand.asStateFlow()

    fun setUseAppList(enabled: Boolean): Boolean {
        if (_useAppList.value == enabled) return false
        _useAppList.value = enabled
        preferences.edit().putBoolean(KEY_USE_APP_LIST, enabled).apply()
        return true
    }

    fun setSidebarSwipeToExpand(enabled: Boolean) {
        if (_sidebarSwipeToExpand.value == enabled) return
        _sidebarSwipeToExpand.value = enabled
        preferences.edit().putBoolean(KEY_SIDEBAR_SWIPE_TO_EXPAND, enabled).apply()
    }

    private fun loadConfig(): Config {
        val json = YAMFManagerProxy.configJson
        if (json.isBlank()) return Config()

        return runCatching {
            gson.fromJson(json, Config::class.java)?.deepCopy()
        }.getOrNull() ?: Config()
    }

    fun updateConfig(updated: Config) {
        _config.value = updated
    }

    fun reload() {
        _config.value = loadConfig()
    }
}

internal fun Config.deepCopy(): Config = copy(
    hookLauncher = hookLauncher.copy(),
    favApps = favApps.toMutableList()
)
