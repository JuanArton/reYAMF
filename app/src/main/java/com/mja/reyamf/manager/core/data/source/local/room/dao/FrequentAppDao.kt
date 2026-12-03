package com.mja.reyamf.manager.core.data.source.local.room.dao

import androidx.room.Dao
import androidx.room.Query
import com.mja.reyamf.manager.core.data.source.local.room.entity.FrequentAppEntity

@Dao
interface FrequentAppDao {
    @Query(
        """
        INSERT INTO frequentApp (packageName, userId, launchCount, lastLaunchedAt)
        VALUES (:packageName, :userId, 1, :timestamp)
        ON CONFLICT(packageName, userId) DO UPDATE SET
            launchCount = launchCount + 1,
            lastLaunchedAt = :timestamp
        """
    )
    fun recordAppLaunch(packageName: String, userId: Int, timestamp: Long)

    @Query("SELECT * FROM frequentApp ORDER BY launchCount DESC, lastLaunchedAt DESC")
    fun getFrequentApps(): List<FrequentAppEntity>
}
