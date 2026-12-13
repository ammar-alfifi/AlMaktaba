package com.mylibrary.personal.di

import com.mylibrary.personal.data.HttpGetTransport
import com.mylibrary.personal.data.HttpWebDavTransport
import com.mylibrary.personal.data.OpenLibraryClient
import com.mylibrary.personal.data.UrlConnectionGetTransport
import com.mylibrary.personal.data.WebDavTransport
import com.mylibrary.sync.kosync.KosyncClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Personal-build bindings (PLAN §2.1): everything here exists ONLY in `:app-personal`.
 *
 * The core app links none of these types — its graph has no kosync client, no HTTP transport
 * and no OpenLibrary client, which is what "no INTERNET in the core" means at the type level,
 * not just the manifest level.
 */
@Module
@InstallIn(SingletonComponent::class)
object PersonalModule {

    @Provides
    @Singleton
    fun provideHttpGetTransport(): HttpGetTransport = UrlConnectionGetTransport()

    @Provides
    @Singleton
    fun provideOpenLibraryClient(transport: HttpGetTransport): OpenLibraryClient =
        OpenLibraryClient(transport = transport)

    @Provides
    @Singleton
    fun provideWebDavTransport(): WebDavTransport = HttpWebDavTransport()

    /**
     * A factory, not a singleton: a [KosyncClient] is bound to one account's credentials, which
     * are user-entered settings in the personal build. Call it per sync operation.
     */
    @Provides
    @Singleton
    fun provideKosyncClientFactory(): (baseUrl: String, username: String, password: String) -> KosyncClient =
        { baseUrl, username, password -> KosyncClient(baseUrl, username, password) }
}
