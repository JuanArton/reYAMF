package com.mja.reyamf.manager.utils

import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.common.model.FrequentApp
import com.mja.reyamf.manager.core.data.source.local.room.entity.AppInfoEntity
import com.mja.reyamf.manager.core.data.source.local.room.entity.FrequentAppEntity
import com.mja.reyamf.xposed.utils.componentName

object DataMapper {
    fun appInfoToEntity(appInfo: AppInfo): AppInfoEntity =
        AppInfoEntity(
            appInfo.activityInfo,
            appInfo.userId,
            appInfo.userName,
            appInfo.activityInfo.componentName.flattenToString()
        )

    fun appInfoEntityToModel(appInfoEntity: AppInfoEntity): AppInfo =
        AppInfo(
            appInfoEntity.activityInfo,
            appInfoEntity.userId,
            appInfoEntity.userName
        )

    fun frequentAppEntityToModel(entity: FrequentAppEntity): FrequentApp =
        FrequentApp(
            entity.packageName,
            entity.userId,
            entity.launchCount,
            entity.lastLaunchedAt
        )
}