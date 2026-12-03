package com.mja.reyamf.common.model

data class FrequentApp(
    val packageName: String,
    val userId: Int,
    val launchCount: Int,
    val lastLaunchedAt: Long
)
