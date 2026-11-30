package com.github.jayteealao.twitter.oauth

import android.app.Activity
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.github.jayteealao.twitter.BuildConfig
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.tasks.await
import timber.log.Timber
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drives the X OAuth 2.1 PKCE handshake from the Android client:
 *   1. generate code_verifier locally,
 *   2. ping `warmUp` to wake the Cloud Function instance,
 *   3. call `mintOAuthState` with `code_verifier` → receives signed state JWT,
 *   4. launch Chrome Custom Tabs at the X authorize URL,
 *   5. consume the deep-link redirect (`crumbs://graphitenerd.xyz/x-oauth-*`).
 *
 * The verifier is *never* placed on the redirect URL — nor inside the `state`
 * (which is signed, not encrypted, and travels on the authorize/callback URLs):
 * `mintOAuthState` stores it server-side keyed by the state's nonce and
 * `oauthCallback` consumes it there. See RFC 7636 §4.1 / RFC 9700 / OAuth 2.1.
 *
 * Results are delivered on a `replay = 1` flow: the redirect can arrive in a NEW
 * activity instance (process death while in the Custom Tab, a low-memory kill),
 * whose `onCreate` dispatches the deep link before any collector exists — a
 * replay-less flow dropped the event and left the user on the Connect screen
 * although the server had linked the account. Consumers call [consume] once
 * they have handled a result so a later subscriber does not replay it.
 */
@Singleton
class TwitterOAuthCoordinator
    @Inject
    constructor(
        private val functions: FirebaseFunctions,
    ) {
        private val _results = MutableSharedFlow<OAuthResult>(replay = 1, extraBufferCapacity = 1)
        val results: SharedFlow<OAuthResult> = _results.asSharedFlow()

        // True between launching the X consent tab and receiving its redirect. The
        // custom-scheme redirect can be fired by any app or web page, so a result
        // is emitted only while this app actually has an authorize flow open.
        @Volatile
        private var authorizePending = false

        /** Marks an authorize flow as open; [launchAuthorize] calls it before the tab opens. */
        internal fun markAuthorizeLaunched() {
            authorizePending = true
        }

        /** Drop the replayed result once a consumer has acted on it. */
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        fun consume() {
            _results.resetReplayCache()
        }

        suspend fun launchAuthorize(activity: Activity) {
            val verifier = generateCodeVerifier()
            val challenge = sha256Base64Url(verifier)

            // Fire-and-forget warmup — keeps the oauthCallback Cloud Run instance
            // hot while the user is in the Custom Tab. Errors are swallowed.
            runCatching {
                functions.getHttpsCallable("warmUp").call().await()
            }.onFailure { Timber.w(it, "warmUp ping failed") }

            val state =
                try {
                    val data = mapOf("code_verifier" to verifier)
                    val result = functions.getHttpsCallable("mintOAuthState").call(data).await()

                    @Suppress("UNCHECKED_CAST")
                    val payload = result.data as? Map<String, Any?>
                    payload?.get("state") as? String
                        ?: throw IllegalStateException("mintOAuthState returned no state")
                } catch (e: FirebaseFunctionsException) {
                    Timber.e(e, "mintOAuthState failed: ${e.code}")
                    if (e.code == FirebaseFunctionsException.Code.UNAUTHENTICATED) {
                        // Surface as a distinct reason so the UI can show a sign-in-specific message
                        // rather than the generic "Couldn't connect to X" toast.
                        _results.tryEmit(OAuthResult.Failure(OAuthResult.Failure.REASON_UNAUTHENTICATED))
                    } else {
                        _results.tryEmit(OAuthResult.Failure("mint_state_failed"))
                    }
                    return
                }

            val authorizeUrl = buildAuthorizeUrl(state, challenge)
            markAuthorizeLaunched()
            val intent =
                CustomTabsIntent
                    .Builder()
                    .setShowTitle(true)
                    .build()
            intent.launchUrl(activity, Uri.parse(authorizeUrl))
        }

        /**
         * Called from the NavHost when the deep-link receipt fires. Parses the
         * URI and emits the result on the shared flow. Safe to call repeatedly.
         */
        fun handleDeepLink(uri: Uri) {
            if (uri.path == PATH_COMPLETE || uri.path == PATH_ERROR) {
                if (!authorizePending) {
                    Timber.w("TwitterOAuthCoordinator: ignoring an OAuth redirect with no authorize flow open")
                    return
                }
                authorizePending = false
            }
            when (uri.path) {
                PATH_COMPLETE -> {
                    _results.tryEmit(OAuthResult.Success)
                }

                PATH_ERROR -> {
                    // Only a short snake_case code (the shape the server sends) passes
                    // through; anything else from the link becomes "unknown".
                    val raw = uri.getQueryParameter("reason")
                    val reason = raw?.takeIf { REASON_PATTERN.matches(it) } ?: "unknown"
                    _results.tryEmit(OAuthResult.Failure(reason))
                }

                else -> {
                    Timber.w("TwitterOAuthCoordinator: unknown deep-link path ${uri.path}")
                }
            }
        }

        private fun generateCodeVerifier(): String {
            val bytes = ByteArray(VERIFIER_BYTES)
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        private fun sha256Base64Url(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
            return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        private fun buildAuthorizeUrl(
            state: String,
            challenge: String,
        ): String {
            val clientId = BuildConfig.TWITTER_CLIENT_ID
            return "https://x.com/i/oauth2/authorize" +
                "?response_type=code" +
                "&client_id=" + Uri.encode(clientId) +
                "&redirect_uri=" + Uri.encode(REDIRECT_URI) +
                "&scope=" + Uri.encode("tweet.read bookmark.read users.read offline.access") +
                "&state=" + Uri.encode(state) +
                "&code_challenge=" + Uri.encode(challenge) +
                "&code_challenge_method=S256"
        }

        companion object {
            private val REASON_PATTERN = Regex("[a-z0-9_]{1,64}")
            private const val VERIFIER_BYTES = 32
            private const val REDIRECT_URI =
                "https://europe-west2-crumbs-a4fdb.cloudfunctions.net/oauthCallback"
            const val PATH_COMPLETE = "/x-oauth-complete"
            const val PATH_ERROR = "/x-oauth-error"
            const val SCHEME_HOST = "crumbs://graphitenerd.xyz"
            const val DEEP_LINK_COMPLETE = "$SCHEME_HOST$PATH_COMPLETE"
            const val DEEP_LINK_ERROR = "$SCHEME_HOST$PATH_ERROR"
        }
    }

sealed class OAuthResult {
    object Success : OAuthResult()

    data class Failure(
        val reason: String,
    ) : OAuthResult() {
        companion object {
            /** Reason code emitted when the Firebase Auth session is absent. */
            const val REASON_UNAUTHENTICATED = "unauthenticated"
        }
    }
}
