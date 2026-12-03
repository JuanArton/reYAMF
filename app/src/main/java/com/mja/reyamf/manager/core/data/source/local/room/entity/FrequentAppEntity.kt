package com.mja.reyamf.manager.core.data.source.local.room.entity

import androidx.room.Entity

@Entity(
    tableName = "frequentApp",
    primaryKeys = ["packageName", "userId"]
)
data class FrequentAppEntity(
    val packageName: String,
    val userId: Int,
    val launchCount: Int,
    val lastLaunchedAt: Long
)
