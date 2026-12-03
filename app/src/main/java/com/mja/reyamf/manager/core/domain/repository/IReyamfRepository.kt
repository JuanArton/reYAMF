package com.mja.reyamf.manager.core.domain.repository

import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.common.model.FrequentApp
import kotlinx.coroutines.flow.Flow

interface IReyamfRepository {
    fun insertAppInfo(appInfo: AppInfo)

    fun getAppInfoList(): Flow<List<AppInfo>>

    fun deleteAppInfo(appInfo: AppInfo)

    fun recordAppLaunch(packageName: String, userId: Int, timestamp: Long = System.currentTimeMillis())

    fun getFrequentApps(): Flow<List<FrequentApp>>
}