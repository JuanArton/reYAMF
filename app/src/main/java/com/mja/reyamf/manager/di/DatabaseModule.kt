package com.mja.reyamf.manager.di

import android.content.Context
import androidx.room.Room
import com.mja.reyamf.manager.core.data.source.local.room.ReyamfDatabase
import com.mja.reyamf.manager.core.data.source.local.room.dao.AppInfoDao
import com.mja.reyamf.manager.core.data.source.local.room.dao.FrequentAppDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
class DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ReyamfDatabase {
        return Room.databaseBuilder(
            context,
            ReyamfDatabase::class.java,
            "reyamf.db"
        )
            .addMigrations(ReyamfDatabase.MIGRATION_4_5, ReyamfDatabase.MIGRATION_5_6)
            .fallbackToDestructiveMigration(false)
            .build()
    }

    @Provides
    @Singleton
    fun provideAppInfoDao(database: ReyamfDatabase): AppInfoDao = database.appInfoDao()

    @Provides
    @Singleton
    fun provideFrequentAppDao(database: ReyamfDatabase): FrequentAppDao = database.frequentAppDao()
}