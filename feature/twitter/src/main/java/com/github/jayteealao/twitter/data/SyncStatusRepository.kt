package com.github.jayteealao.twitter.data

import com.github.jayteealao.twitter.data.dto.SyncStatus
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads `users/{uid}/sync_status/state` from Firestore. One-shot per refresh —
 * no live listener — and throttled to one server round-trip every 5 seconds so
 * rapid foreground transitions do not hammer Firestore.
 *
 * On offline or timeout the last good value is retained; `null` only means the
 * doc has not been read yet for the current user. The very first refresh of a
 * process seeds the value from Firestore's local cache before the server read so
 * the feed gate does not wait on a network round-trip (or stay closed offline).
 */
@Singleton
class SyncStatusRepository
    @Inject
    constructor(
        private val firestore: FirebaseFirestore,
        private val auth: FirebaseAuth,
    ) {
        private val _flow = MutableStateFlow<SyncStatus?>(null)
        val flow: StateFlow<SyncStatus?> = _flow.asStateFlow()

        @Volatile
        private var lastFetchMs: Long = 0L

        // Set only by [seedForDebug]: the seeded value stands in for the server read,
        // so a refresh without a signed-in user (the debug skip-auth path) keeps it.
        @Volatile
        private var debugSeeded: Boolean = false

        // Serializes the throttle check-then-fetch so two concurrent callers that
        // both clear the throttle window do not each issue a server round-trip.
        private val refreshMutex = Mutex()

        /**
         * Returns the current `SyncStatus` for the signed-in user. If [force] is
         * `false` and the last successful fetch was within [THROTTLE_MS], returns
         * the cached value without a network round-trip.
         */
        suspend fun refresh(force: Boolean = false): SyncStatus? {
            if (debugSeeded) return _flow.value
            val uid =
                auth.currentUser?.uid ?: run {
                    _flow.value = null
                    return null
                }

            if (!force && isWithinThrottle()) {
                return _flow.value
            }

            return refreshMutex.withLock {
                // Re-check inside the lock: a concurrent caller may have completed a
                // fetch while we waited, so skip the duplicate server round-trip.
                if (!force && isWithinThrottle()) {
                    return@withLock _flow.value
                }
                // Time-to-content must not wait on the network: until the first server
                // answer the feed gate (`linked`) is unknown and the route shows the
                // CONNECT empty state — even offline, over a fully cached Room corpus.
                // Seed the last-known value from Firestore's local cache (fast, no
                // network) and let the server read below merely update it. The throttle
                // clock is NOT touched so the authoritative read still happens.
                if (_flow.value == null) {
                    runCatching {
                        withTimeout(CACHE_READ_TIMEOUT_MS) {
                            statusDoc(uid).get(Source.CACHE).await()
                        }
                    }.onSuccess { cached ->
                        if (cached.exists()) _flow.value = parse(cached.data)
                    }.onFailure { Timber.d("sync_status cache miss (first run?): ${it.message}") }
                }
                try {
                    val snapshot =
                        withTimeout(READ_TIMEOUT_MS) {
                            statusDoc(uid).get(Source.SERVER).await()
                        }
                    val parsed = parse(snapshot.data)
                    _flow.value = parsed
                    lastFetchMs = System.currentTimeMillis()
                    parsed
                } catch (e: TimeoutCancellationException) {
                    Timber.w(e, "sync_status read timed out; keeping cached value")
                    _flow.value
                } catch (e: Exception) {
                    Timber.w(e, "sync_status read failed (offline?); keeping cached value")
                    _flow.value
                }
            }
        }

        private fun statusDoc(uid: String) =
            firestore
                .collection("users")
                .document(uid)
                .collection("sync_status")
                .document("state")

        private fun isWithinThrottle(): Boolean {
            val now = System.currentTimeMillis()
            return lastFetchMs != 0L && now - lastFetchMs < THROTTLE_MS
        }

        private fun parse(data: Map<String, Any?>?): SyncStatus {
            if (data == null) return SyncStatus()
            return SyncStatus(
                linked = data["linked"] as? Boolean ?: false,
                lastPolledAt = data["lastPolledAt"] as? Timestamp,
                lastError = data["lastError"] as? String,
                itemsAdded = (data["itemsAdded"] as? Number)?.toInt(),
                xUserId = data["xUserId"] as? String,
                latestTweetId = data["latest_tweet_id"] as? String,
            )
        }

        /**
         * Debug-only mutator used by Maestro pre-seeds (`debug_action=seed_sync_status`).
         * Bypasses Firestore — pushes a synthesized `SyncStatus` straight into the
         * flow and pins it, so a later refresh (signed in or not) returns the seed
         * instead of wiping it. Production callers MUST NOT invoke this.
         */
        fun seedForDebug(status: SyncStatus?) {
            _flow.value = status
            lastFetchMs = System.currentTimeMillis()
            debugSeeded = true
        }

        companion object {
            const val THROTTLE_MS = 5_000L
            private const val READ_TIMEOUT_MS = 8_000L
            private const val CACHE_READ_TIMEOUT_MS = 1_500L
        }
    }
