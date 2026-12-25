package com.smartheritage.core.airuntime.di

import com.smartheritage.core.airuntime.DeterministicRagResponder
import com.smartheritage.core.airuntime.LocalLlmBridge
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AiRuntimeModule {
    @Binds
    @Singleton
    abstract fun bindLocalLlmBridge(
        impl: DeterministicRagResponder,
    ): LocalLlmBridge
}
