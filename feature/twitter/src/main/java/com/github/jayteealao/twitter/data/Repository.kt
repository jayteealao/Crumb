package com.github.jayteealao.twitter.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.github.jayteealao.crumbs.data.DeletedBookmarkRepository
import com.github.jayteealao.crumbs.data.FilterState
import com.github.jayteealao.crumbs.data.TagRepository
import com.github.jayteealao.crumbs.data.di.ApplicationScope
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.twitter.data.firestore.FirestoreBookmarkWriter
import com.github.jayteealao.twitter.data.firestore.FirestoreRepository
import com.github.jayteealao.twitter.models.TagEntity
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.models.TweetTagCrossRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Repository
    @Inject
    constructor(
        private val tweetDao: TweetDao,
        private val authPref: Prefs,
        private val firestoreRepository: FirestoreRepository,
        private val bookmarkWriter: FirestoreBookmarkWriter,
        private val deletedBookmarkRepository: DeletedBookmarkRepository,
        private val callableService: TwitterCallableService,
        @ApplicationScope private val scope: CoroutineScope,
        private val syncEnqueuer: TwitterSyncEnqueuer,
    ) : TagRepository {
        private val fetchMutex = Mutex()

        private val _isRefreshing = MutableStateFlow(false)

        /**
         * Combines the brief in-flight `triggerPoll` flag with the long-running
         * WorkManager state for the unique sync worker. The UI spinner therefore
         * stays up across backgrounding, recreation, and process death — driven
         * by `WorkInfo.State.{ENQUEUED, RUNNING}` for the duration of the worker
         * + the local `_isRefreshing` window while we wait on `triggerPoll`.
         */
        val isRefreshing: StateFlow<Boolean> =
            combine(
                _isRefreshing.asStateFlow(),
                syncEnqueuer.observeIsRunning(),
            ) { triggering, syncing -> triggering || syncing }
                .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

        private val _snackbarEvents = MutableSharedFlow<TwitterSnackbarEvent>(replay = 0, extraBufferCapacity = 4)
        val snackbarEvents: SharedFlow<TwitterSnackbarEvent> = _snackbarEvents.asSharedFlow()

        companion object {
            // Cap the size of any `IN (:ids)` list so a large paging snapshot cannot
            // exceed SQLite's default 999 host-parameter limit. 900 leaves headroom
            // for any other bound parameters in the same statement.
            const val MAX_IN_CLAUSE_PARAMS = 900
        }

        /**
         * Pull-to-refresh entry point. Calls the server-side `triggerPoll` callable
         * to wake the daily-poll function, then enqueues the local
         * `TwitterSyncWorker` so any newly-arrived Firestore docs are streamed
         * into Room. The worker is enqueued unique-by-uid with `KEEP` policy so
         * back-to-back pull gestures coalesce instead of stacking.
         *
         * The `isRefreshing` state surfaced to the UI is driven by the worker's
         * `WorkInfo` (see `BookmarksViewModel`) so it survives backgrounding and
         * activity recreation. This method's `_isRefreshing` flag only covers the
         * brief `triggerPoll` callable window; once the callable returns and the
         * worker is enqueued, the WorkInfo flow takes over.
         *
         * `triggerPoll` failures still flow through `_snackbarEvents` so the UI
         * can surface "debounced" / "in progress" / generic-failure copy.
         */
        suspend fun refreshBookmarks() {
            if (!fetchMutex.tryLock()) {
                Timber.d("refreshBookmarks: another refresh in flight, skipping")
                return
            }
            _isRefreshing.value = true
            try {
                val result = runCatching { callableService.triggerPoll() }
                val payload = result.getOrNull()
                val ok = payload?.get("ok") as? Boolean ?: false
                val itemsAdded = (payload?.get("itemsAdded") as? Number)?.toInt() ?: 0
                // Enqueue the local sync (REPLACE — supersedes a wedged worker) even when
                // triggerPoll failed: a prior poll (e.g. the oauthCallback fan-out) may
                // have written docs the device hasn't synced yet. The ONE exception is a
                // steady-state launch: the poll succeeded with nothing new AND the
                // cold-start worker the auth listener enqueued is already draining —
                // REPLACE-ing it there would discard its in-flight enumeration and
                // restart it for no gain (two worker starts per app launch).
                val syncAlreadyRunning = syncEnqueuer.observeIsRunning().first()
                if (ok && itemsAdded == 0 && syncAlreadyRunning) {
                    Timber.d("refreshBookmarks: poll found nothing new and a sync is already running; not restarting it")
                } else {
                    syncEnqueuer.enqueueRefresh()
                }

                if (payload == null) {
                    Timber.w("triggerPoll returned no payload; assuming failure")
                    _snackbarEvents.tryEmit(
                        TwitterSnackbarEvent.GenericFailure(result.exceptionOrNull()?.message ?: "no_response"),
                    )
                    return
                }

                if (!ok) {
                    val reason = payload["reason"] as? String
                    val event =
                        when (reason) {
                            // retryAfter is only populated for the debounced result, so it is
                            // read inside that branch rather than unconditionally.
                            "debounced" -> TwitterSnackbarEvent.Debounced((payload["retryAfter"] as? Number)?.toInt())

                            "in_progress" -> TwitterSnackbarEvent.InProgress

                            else -> TwitterSnackbarEvent.GenericFailure(reason ?: "unknown")
                        }
                    _snackbarEvents.tryEmit(event)
                }
            } finally {
                _isRefreshing.value = false
                fetchMutex.unlock()
            }
        }

        /**
         * Server-side disconnect. Deletes the Secret Manager refresh token and
         * flips sync_status.linked=false; on success the local Prefs are cleared
         * so the device never carries the X credential again.
         */
        suspend fun disconnectX(): Result<Unit> =
            runCatching {
                callableService.disconnectX()
                authPref.clearAllTokens()
                Timber.d("Twitter tokens cleared after server-side disconnect")
            }

        fun pagingTweetData(filter: FilterState): Flow<PagingData<TweetData>> {
            val type = filter.type.name
            val pagingSource =
                if (filter.selectedTags.isNotEmpty()) {
                    { tweetDao.getTweetsByTagsTombstoneAware(filter.selectedTags.toList(), type) }
                } else {
                    { tweetDao.getTweetsTombstoneAware(type) }
                }
            return Pager(
                // Placeholders OFF: with them on, Room's LimitOffsetPagingSource reports the full
                // row count and the feed's item lambda composes nothing for the null (unloaded)
                // slots, so a fling into the placeholder region composes thousands of zero-height
                // items in one frame on a large corpus. Loaded-only item counts also let the
                // per-snapshot tag batch re-run on every page append.
                config = PagingConfig(pageSize = 20, enablePlaceholders = false),
                pagingSourceFactory = pagingSource,
            ).flow
        }

        /**
         * Reactive count of the feed the SAVED header reports. Built from the **same**
         * [FilterState] tags/no-tags branch and the **same** `:type` predicate as
         * [pagingTweetData], so the header tracks the visible list exactly. `distinctUntilChanged`
         * collapses no-op re-emissions from unrelated table churn during sync drains.
         */
        fun countFlow(filter: FilterState): Flow<Int> {
            val type = filter.type.name
            val source =
                if (filter.selectedTags.isNotEmpty()) {
                    tweetDao.countByTagsTombstoneAware(filter.selectedTags.toList(), type)
                } else {
                    tweetDao.countTombstoneAware(type)
                }
            return source.distinctUntilChanged()
        }

        suspend fun softDelete(id: String) {
            deletedBookmarkRepository.softDelete(id, BookmarkSource.Twitter)
        }

        /**
         * Undo of a delete (long-press or confirmed swipe). Removes the local tombstone and
         * best-effort clears any server-side `deleted` stamp, so the aggregate count, the
         * poll's pending-delete diff and other devices stop treating the bookmark as gone.
         * A long-press delete never stamped the server; the clear is then a harmless no-op
         * write (or a swallowed failure when the doc is absent).
         */
        suspend fun undoDelete(id: String) {
            deletedBookmarkRepository.undoDelete(id, BookmarkSource.Twitter)
            runCatching { bookmarkWriter.clearDeleted(id) }
                .onFailure { Timber.w(it, "undoDelete: Firestore clear failed for id=$id") }
        }

        /**
         * Swipe-right confirm: persist a Room tombstone (so the row disappears from
         * the paging Flow immediately) then stamp the server doc as deleted. The
         * Firestore write is best-effort offline — Room is the source of UI truth.
         */
        suspend fun confirmDeletePending(id: String) {
            deletedBookmarkRepository.softDelete(id, BookmarkSource.Twitter)
            runCatching { bookmarkWriter.markDeleted(id) }
                .onFailure { Timber.w(it, "confirmDeletePending: Firestore mark failed for id=$id") }
        }

        /**
         * Swipe-left cancel: clear the local `pending_delete` flag first so the
         * card flips back to normal styling immediately, then sync to Firestore.
         */
        suspend fun cancelDeletePending(id: String) {
            tweetDao.updatePendingDelete(id, false)
            runCatching { bookmarkWriter.cancelPendingDelete(id) }
                .onFailure { Timber.w(it, "cancelDeletePending: Firestore clear failed for id=$id") }
        }

        // Tag operations
        override suspend fun addTagToTweet(
            tweetId: String,
            tagName: String,
        ) {
            // Insert the tag if it doesn't exist
            tweetDao.insertTag(TagEntity(tagName))
            // Link the tag to the tweet
            tweetDao.insertTweetTag(TweetTagCrossRef(tweetId, tagName))
        }

        override suspend fun removeTagFromTweet(
            tweetId: String,
            tagName: String,
        ) {
            tweetDao.deleteTweetTag(tweetId, tagName)
        }

        override suspend fun getTagsForTweet(tweetId: String): List<String> = tweetDao.getTagsForTweet(tweetId)

        override suspend fun getTagsForItems(ids: List<String>): Map<String, List<String>> {
            if (ids.isEmpty()) return emptyMap()
            // Chunk the IN-clause to stay under SQLite's host-parameter limit, then
            // merge the per-chunk rows. Each id lands in exactly one chunk, so a flat
            // overwrite-merge cannot drop or double-count tags.
            val tagsById = mutableMapOf<String, List<String>>()
            ids.chunked(MAX_IN_CLAUSE_PARAMS).forEach { chunk ->
                tweetDao
                    .getTagsForTweets(chunk)
                    .groupBy({ it.tweetId }, { it.tagName })
                    .forEach { (id, tags) -> tagsById[id] = tags }
            }
            // Inject an explicit empty entry for every requested id with no tags so the
            // ViewModel's overwrite-merge clears chips for ids whose tags were removed.
            ids.forEach { id -> tagsById.getOrPut(id) { emptyList() } }
            return tagsById
        }

        override suspend fun getAllTags(): List<String> = tweetDao.getAllTags().map { it.name }

        override suspend fun saveTags(
            tweetId: String,
            tags: List<String>,
        ) {
            tweetDao.saveTagsAtomic(tweetId, tags)
        }

        /**
         * Clear all Twitter tokens to force re-authentication.
         */
        suspend fun logout() {
            authPref.clearAllTokens()
            Timber.d("Twitter tokens cleared")
        }
    }
