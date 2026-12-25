package com.smartheritage.core.thermal.di

import com.smartheritage.core.thermal.AndroidThermalAdaptiveController
import com.smartheritage.core.thermal.ThermalAdaptiveController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ThermalModule {
    @Binds
    @Singleton
    abstract fun bindThermalAdaptiveController(
        impl: AndroidThermalAdaptiveController,
    ): ThermalAdaptiveController
}
