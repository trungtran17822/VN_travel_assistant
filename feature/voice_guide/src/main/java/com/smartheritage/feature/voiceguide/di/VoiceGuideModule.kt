package com.smartheritage.feature.voiceguide.di

import com.smartheritage.feature.voiceguide.HybridLocalTtsEngine
import com.smartheritage.feature.voiceguide.LocalTtsEngine
import com.smartheritage.feature.voiceguide.LocalWhisperAsr
import com.smartheritage.feature.voiceguide.OfflineAudioCaptureAsr
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceGuideModule {

    @Binds
    @Singleton
    abstract fun bindLocalWhisperAsr(
        impl: OfflineAudioCaptureAsr,
    ): LocalWhisperAsr

    @Binds
    @Singleton
    abstract fun bindLocalTtsEngine(
        impl: HybridLocalTtsEngine,
    ): LocalTtsEngine
}
