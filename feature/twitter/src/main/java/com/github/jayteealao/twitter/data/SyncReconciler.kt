package com.github.jayteealao.twitter.data

import com.github.jayteealao.crumbs.data.di.ApplicationScope
import com.github.jayteealao.twitter.data.firestore.FirestoreRepository
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cold-start corpus completeness: compares the server's bookmark count with the
 * device's, re-kicks a full sync when the device is short, and drives the
 * "CATCHING UP" header signal ([isSyncIncomplete]) until the device catches up.
 * Split out of [Repository], which keeps the feed paging, counts and refresh.
 */
@Singleton
class SyncReconciler
    @Inject
    constructor(
        private val tweetDao: TweetDao,
        private val firestoreRepository: FirestoreRepository,
        private val syncEnqueuer: TwitterSyncEnqueuer,
        private val auth: FirebaseAuth,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private companion object {
            // Absorbs concurrent in-flight deletes (tombstone written to Room before Firestore;
            // 1–2 events typical) plus the Firestore→Room write-race window during the count
            // queries. Chosen well below any real shortfall (690+ on a partial corpus) while
            // generous enough to never false-positive on a healthy corpus.
            // sdlc-debt: fixed constant; could be a DataStore-backed tunable if the tolerance
            // needs per-user calibration. Upgrade: replace with a persisted preference.
            private const val RECONCILIATION_TOLERANCE = 5L

            // Backstop for the auto-clear watcher (see reconcileIfIncomplete): bounds how long
            // the watcher will suspend waiting for the local count to catch up to the server
            // threshold before giving up. Generous relative to a healthy refill (which should
            // complete in seconds to low minutes) so it never races a real in-flight sync, but
            // finite so a stalled/failed refill cannot leave "CATCHING UP" shown forever.
            private const val RECONCILE_WATCH_TIMEOUT_MS = 5 * 60_000L
        }

        // Per-uid one-shot gate: Set.add(uid) returns true on the first (real) call for that
        // uid this process lifetime; subsequent calls for the SAME uid see false and return
        // immediately without issuing a Firestore read. Keyed by uid (not a single process-wide
        // flag) so an in-process account switch (sign-out/sign-in) re-triggers reconciliation
        // for the newly-signed-in uid instead of being silently defeated by the previous
        // account's check. Removed from the set on a transient count-query failure so the next
        // cold-start for that uid can retry. ConcurrentHashMap.newKeySet is thread-safe for
        // concurrent add/remove from multiple callers.
        private val reconciledUids = ConcurrentHashMap.newKeySet<String>()

        private val _isSyncIncomplete = MutableStateFlow(false)

        /**
         * True while reconciliation detected local < server (beyond tolerance) and the
         * fill sync is in flight. Auto-clears reactively when the live Room count crosses
         * the server threshold. Drives the "CATCHING UP" count-header affordance in the UI.
         */
        val isSyncIncomplete: StateFlow<Boolean> = _isSyncIncomplete.asStateFlow()

        /**
         * Cold-start completeness check. Runs at most once per signed-in uid per process
         * lifetime (the [reconciledUids] gate, keyed by uid so an in-process account switch
         * re-triggers the check for the new account) to avoid repeated Firestore reads.
         *
         * Compares the Firestore aggregate bookmark count against the local Room count.
         * When the gap exceeds [RECONCILIATION_TOLERANCE], re-kicks a cold-start sync with the
         * cursor rewound (the worker owns the rewind; see below for why), and
         * activates [isSyncIncomplete] to surface the "CATCHING UP" header signal. The signal
         * auto-clears reactively once the Room count reaches the server threshold — no explicit
         * "sync complete" callback required — bounded by [RECONCILE_WATCH_TIMEOUT_MS] so a
         * stalled refill cannot leave the signal stuck forever.
         *
         * On a count-query failure the gate is reset so the next cold-start can retry.
         * Returns true if a reconcile-triggered sync was kicked; false in all other cases.
         */
        suspend fun reconcileIfIncomplete(): Boolean =
            withContext(Dispatchers.IO) {
                val uid =
                    auth.currentUser?.uid ?: run {
                        Timber.tag("Reconcile").d("reconcile_skipped reason=not_authenticated")
                        return@withContext false
                    }
                if (!reconciledUids.add(uid)) {
                    Timber.tag("Reconcile").d("reconcile_skipped reason=already_checked_this_session uid=$uid")
                    return@withContext false
                }
                val serverTotal =
                    firestoreRepository.getServerBookmarkCount().getOrElse { e ->
                        Timber.tag("Reconcile").w(e, "reconcile_aborted reason=count_query_failed")
                        reconciledUids.remove(uid) // allow retry on next cold-start
                        return@withContext false
                    }
                // Synced rows INCLUDING local tombstones: a long-press delete keeps both the row
                // and the server doc, so it must not open a gap (see TweetDao.countSynced).
                val localCount = tweetDao.countSynced().toLong()
                val gap = serverTotal - localCount
                Timber.tag("Reconcile").d(
                    "reconcile_check server=$serverTotal local=$localCount gap=$gap tolerance=$RECONCILIATION_TOLERANCE",
                )
                if (gap > RECONCILIATION_TOLERANCE) {
                    _isSyncIncomplete.value = true
                    // Rewind-and-refill. A corpus that already finished backfilling (tail floor
                    // reached, head watermark advanced) but then lost local rows would otherwise
                    // re-run TwitterSyncWorker against a cursor that considers the whole range
                    // already covered — a structural no-op that re-fetches nothing. The rewind is
                    // OWNED BY THE WORKER (enqueueReconcile = REPLACE + a rewind flag): rewinding
                    // the persisted row from here would race the cold-start worker the auth
                    // listener already started, which read the old cursor into memory and would
                    // upsert its advanced cursor straight over the rewind on its next commit, while
                    // a KEEP enqueue would be dropped. REPLACE stops that worker first; the fresh
                    // one ignores the persisted cursor and re-enumerates from scratch. Safe because
                    // every aggregate insert is IGNORE-on-conflict — rows the device already has
                    // are no-ops on re-fetch and only the genuinely missing rows land.
                    syncEnqueuer.enqueueReconcile()
                    Timber.tag("Reconcile").d("reconcile_kick_sync gap=$gap exceeds_tolerance cursor_rewound=true")
                    // Auto-clear: suspend until Room's live count crosses the server threshold,
                    // then flip the signal off. Flow.first { } cancels itself after the predicate
                    // fires. Runs on the application scope (not the caller's) so the watcher
                    // outlives the LaunchedEffect that triggered checkAndReconcile.
                    // Bounded by RECONCILE_WATCH_TIMEOUT_MS as a backstop: if the server deletes
                    // docs between the count query and the sync, or the refill stalls/fails, the
                    // local count may never reach `target`. Without a timeout the watcher — and the
                    // "CATCHING UP" header — would live until the app process dies. On timeout we
                    // still clear the signal (rather than leaking the coroutine indefinitely) and
                    // log a distinct reason so a stuck refill is diagnosable from logs.
                    val target = serverTotal - RECONCILIATION_TOLERANCE
                    scope.launch(Dispatchers.IO) {
                        val reachedTarget =
                            withTimeoutOrNull(RECONCILE_WATCH_TIMEOUT_MS) {
                                tweetDao.countSyncedFlow().first { it.toLong() >= target }
                            }
                        _isSyncIncomplete.value = false
                        if (reachedTarget == null) {
                            Timber.tag("Reconcile").w(
                                "reconcile_watch_timeout target=$target timeout_ms=$RECONCILE_WATCH_TIMEOUT_MS",
                            )
                        } else {
                            Timber.tag("Reconcile").d("reconcile_cleared local_count_reached=$target")
                        }
                    }
                    true
                } else {
                    _isSyncIncomplete.value = false
                    Timber.tag("Reconcile").d("reconcile_noop gap=$gap within_tolerance")
                    false
                }
            }
    }
