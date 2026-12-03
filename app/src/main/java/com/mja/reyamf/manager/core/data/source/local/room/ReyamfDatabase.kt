package com.mja.reyamf.manager.core.data.source.local.room

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mja.reyamf.manager.core.data.source.local.room.dao.ActivityInfoConverter
import com.mja.reyamf.manager.core.data.source.local.room.dao.AppInfoDao
import com.mja.reyamf.manager.core.data.source.local.room.dao.ComponentNameConverter
import com.mja.reyamf.manager.core.data.source.local.room.dao.FrequentAppDao
import com.mja.reyamf.manager.core.data.source.local.room.entity.AppInfoEntity
import com.mja.reyamf.manager.core.data.source.local.room.entity.FrequentAppEntity
import com.mja.reyamf.xposed.utils.componentName

@Database(entities = [
    AppInfoEntity::class,
    FrequentAppEntity::class,
], version = 6, exportSchema = false)
@TypeConverters(ActivityInfoConverter::class)
abstract class ReyamfDatabase : RoomDatabase() {
    abstract fun  appInfoDao(): AppInfoDao
    abstract fun frequentAppDao(): FrequentAppDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sidebarApp_new` (
                        `activityInfo` TEXT NOT NULL,
                        `userId` INTEGER NOT NULL,
                        `userName` TEXT NOT NULL,
                        `componentName` TEXT NOT NULL,
                        PRIMARY KEY(`componentName`, `userId`)
                    )
                    """.trimIndent()
                )
                val converter = ActivityInfoConverter()
                val cursor = db.query("SELECT activityInfo, userId, userName FROM sidebarApp")
                cursor.use {
                    var fallback = 0
                    while (it.moveToNext()) {
                        val encoded = it.getString(0)
                        val userId = it.getInt(1)
                        val userName = it.getString(2) ?: ""
                        val componentName = runCatching {
                            converter.toActivityInfo(encoded)?.componentName?.flattenToString()
                        }.getOrNull() ?: "legacy-${userId}-${fallback++}"
                        db.execSQL(
                            "INSERT OR REPLACE INTO sidebarApp_new (activityInfo, userId, userName, componentName) VALUES (?, ?, ?, ?)",
                            arrayOf(encoded, userId, userName, componentName)
                        )
                    }
                }
                db.execSQL("DROP TABLE sidebarApp")
                db.execSQL("ALTER TABLE sidebarApp_new RENAME TO sidebarApp")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `frequentApp` (
                        `packageName` TEXT NOT NULL,
                        `userId` INTEGER NOT NULL,
                        `launchCount` INTEGER NOT NULL,
                        `lastLaunchedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`, `userId`)
                    )
                    """.trimIndent()
                )
            }
        }
    }
}