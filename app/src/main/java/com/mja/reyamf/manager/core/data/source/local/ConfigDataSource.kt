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
        const val KEY_SIDEBAR_PILL_WIDTH = "sidebarPillWidth"
        const val KEY_SIDEBAR_PILL_HEIGHT = "sidebarPillHeight"
        const val DEFAULT_SIDEBAR_PILL_WIDTH = 3.5f
        const val DEFAULT_SIDEBAR_PILL_HEIGHT = 75

        fun readPillWidth(context: Context): Float =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getFloat(KEY_SIDEBAR_PILL_WIDTH, DEFAULT_SIDEBAR_PILL_WIDTH)

        fun readPillHeight(context: Context): Int =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getInt(KEY_SIDEBAR_PILL_HEIGHT, DEFAULT_SIDEBAR_PILL_HEIGHT)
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

    private val _sidebarPillWidth =
        MutableStateFlow(preferences.getFloat(KEY_SIDEBAR_PILL_WIDTH, DEFAULT_SIDEBAR_PILL_WIDTH))
    val sidebarPillWidth: StateFlow<Float> = _sidebarPillWidth.asStateFlow()

    private val _sidebarPillHeight =
        MutableStateFlow(preferences.getInt(KEY_SIDEBAR_PILL_HEIGHT, DEFAULT_SIDEBAR_PILL_HEIGHT))
    val sidebarPillHeight: StateFlow<Int> = _sidebarPillHeight.asStateFlow()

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

    fun setSidebarPillWidth(dp: Float) {
        if (_sidebarPillWidth.value == dp) return
        _sidebarPillWidth.value = dp
        preferences.edit().putFloat(KEY_SIDEBAR_PILL_WIDTH, dp).apply()
    }

    fun setSidebarPillHeight(dp: Int) {
        if (_sidebarPillHeight.value == dp) return
        _sidebarPillHeight.value = dp
        preferences.edit().putInt(KEY_SIDEBAR_PILL_HEIGHT, dp).apply()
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
