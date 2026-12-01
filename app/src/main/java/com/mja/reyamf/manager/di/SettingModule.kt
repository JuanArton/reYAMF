package com.mja.reyamf.manager.di

import com.mja.reyamf.manager.core.domain.repository.ISettingRepository
import com.mja.reyamf.manager.core.domain.usecase.SettingUseCase
import com.mja.reyamf.manager.core.domain.usecase.SettingUseCaseImpl
import com.mja.reyamf.manager.core.repository.SettingRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Suppress("unused")
@Module
@InstallIn(SingletonComponent::class)
abstract class SettingModule {
    @Binds
    @Singleton
    abstract fun bindSettingRepository(
        settingRepository: SettingRepository
    ): ISettingRepository

    @Binds
    @Singleton
    abstract fun bindSettingUseCase(
        settingUseCase: SettingUseCaseImpl
    ): SettingUseCase
}
