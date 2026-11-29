package com.mja.reyamf.manager.core.data.source.local.room.entity

import android.content.pm.ActivityInfo
import androidx.room.Entity

@Entity(
    tableName = "sidebarApp",
    primaryKeys = ["componentName", "userId"]
)
data class AppInfoEntity(
    val activityInfo: ActivityInfo,
    val userId: Int,
    val userName: String,
    val componentName: String,
)
