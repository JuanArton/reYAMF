package com.mja.reyamf.manager.ui.setting

import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.preference.PreferenceManager
import com.mja.reyamf.common.gson
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import com.mja.reyamf.common.model.Config as YAMFConfig

class SettingActivity : ComponentActivity() {

    companion object {
        val flags = listOf(
            "VIRTUAL_DISPLAY_FLAG_PUBLIC",                          // 1 << 0
            "VIRTUAL_DISPLAY_FLAG_PRESENTATION",                    // 1 << 1
            "VIRTUAL_DISPLAY_FLAG_SECURE",                          // 1 << 2
            "VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY",                // 1 << 3
            "VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR",                     // 1 << 4
            "VIRTUAL_DISPLAY_FLAG_CAN_SHOW_WITH_INSECURE_KEYGUARD", // 1 << 5
            "VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH",                  // 1 << 6
            "VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT",            // 1 << 7
            "VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL",      // 1 << 8
            "VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS",  // 1 << 9
            "VIRTUAL_DISPLAY_FLAG_TRUSTED",                         // 1 << 10
            "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP",               // 1 << 11
            "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED",                 // 1 << 12
            "VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED",         // 1 << 13
        )
    }

    private var configState by mutableStateOf(YAMFConfig())
    private var useAppListState by mutableStateOf(true)
    private val preference: SharedPreferences by lazy { PreferenceManager.getDefaultSharedPreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val loadedConfig = runCatching {
            gson.fromJson(YAMFManagerProxy.configJson, YAMFConfig::class.java)
        }.getOrNull() ?: YAMFConfig()
        configState = loadedConfig
        useAppListState = preference.getBoolean("useAppList", true)

        setContent {
            ReyamfTheme {
                SettingScreen(
                    config = configState,
                    useAppList = useAppListState,
                    onConfigChange = { newConfig ->
                        configState = newConfig
                        YAMFManagerProxy.updateConfig(gson.toJson(newConfig))
                    },
                    onUseAppListChange = { isChecked ->
                        useAppListState = isChecked
                        preference.edit().putBoolean("useAppList", isChecked).apply()
                    },
                    onNavigateBack = { finish() }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        YAMFManagerProxy.updateConfig(gson.toJson(configState))
    }
}
