package com.github.jayteealao.crumbs.di

import com.github.jayteealao.crumbs.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier

/** Whether this is a debug build. Inject it instead of reading `BuildConfig.DEBUG`, so tests can set it. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DebugBuild

@Module
@InstallIn(SingletonComponent::class)
object BuildFlagsModule {
    @Provides
    @DebugBuild
    fun provideDebugBuild(): Boolean = BuildConfig.DEBUG
}
