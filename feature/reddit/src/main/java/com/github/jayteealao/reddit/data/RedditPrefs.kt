package com.github.jayteealao.reddit.data

import android.content.Context
import com.github.jayteealao.pref.migrateTokenToEncrypted
import com.github.jayteealao.pref.readEncryptedString
import com.github.jayteealao.pref.readString
import com.github.jayteealao.pref.writeEncryptedString
import com.github.jayteealao.pref.writeString
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Preferences wrapper for Reddit authentication tokens. The access and refresh
 * tokens are stored AES-GCM encrypted (Keystore key); a plaintext value written
 * by an older version is re-encrypted the first time it is read.
 */
@Singleton
class RedditPrefs
    @Inject
    constructor(
        @ApplicationContext val context: Context,
    ) {
        val accessToken: Flow<String> = encryptedToken(ACCESS_TOKEN)
        val refreshToken: Flow<String> = encryptedToken(REFRESH_TOKEN)
        val username: Flow<String> = context.readString(USERNAME)

        suspend fun saveAccessToken(token: String) {
            context.writeEncryptedString(ACCESS_TOKEN, token)
        }

        suspend fun saveRefreshToken(token: String) {
            context.writeEncryptedString(REFRESH_TOKEN, token)
        }

        suspend fun saveUsername(username: String) {
            context.writeString(USERNAME, username)
        }

        suspend fun clearTokens() {
            context.writeEncryptedString(ACCESS_TOKEN, "")
            context.writeEncryptedString(REFRESH_TOKEN, "")
            context.writeString(USERNAME, "")
        }

        private fun encryptedToken(key: String): Flow<String> =
            flow {
                context.migrateTokenToEncrypted(key)
                emitAll(context.readEncryptedString(key))
            }

        companion object {
            private const val ACCESS_TOKEN = "reddit_access_token"
            private const val REFRESH_TOKEN = "reddit_refresh_token"
            private const val USERNAME = "reddit_username"
        }
    }
