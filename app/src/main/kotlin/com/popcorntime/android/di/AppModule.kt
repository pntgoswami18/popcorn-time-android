package com.popcorntime.android.di

import android.content.Context
import com.popcorntime.android.data.torrent.TorrentStreamServer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    // The Butter / popcorn-ru API mirror lists now live in TorrentSourcePrefs
    // (DEFAULT_MOVIE_SERVERS / DEFAULT_SHOW_SERVERS) so they can be overridden by
    // the user at runtime; MovieApiService / ShowApiService read them from there.

    @Provides
    @Singleton
    fun provideTorrentCacheDir(@ApplicationContext context: Context): File =
        File(context.cacheDir, "torrents").also { it.mkdirs() }

    @Provides
    @Singleton
    fun provideTorrentStreamServer(): TorrentStreamServer = TorrentStreamServer()
}
