package com.smartheritage.core.orchestrator.di

import com.smartheritage.core.orchestrator.pipeline.HardwarePipeline
import com.smartheritage.core.orchestrator.pipeline.OnDeviceHardwarePipeline
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class OrchestratorModule {
    @Binds
    @Singleton
    abstract fun bindHardwarePipeline(
        impl: OnDeviceHardwarePipeline,
    ): HardwarePipeline
}
