package com.github.jayteealao.twitter.screens

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.github.jayteealao.crumbs.data.FilterState
import com.github.jayteealao.crumbs.data.TagFilterDelegate
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.twitter.data.LegacyCorpusRepair
import com.github.jayteealao.twitter.data.Repository
import com.github.jayteealao.twitter.data.SyncReconciler
import com.github.jayteealao.twitter.data.SyncStatusRepository
import com.github.jayteealao.twitter.data.TwitterSnackbarEvent
import com.github.jayteealao.twitter.data.dto.SyncStatus
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.player.VariantSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BookmarksViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val savedStateHandle: SavedStateHandle,
        private val repository: Repository,
        private val syncStatusRepository: SyncStatusRepository,
        private val syncReconciler: SyncReconciler,
        private val legacyCorpusRepair: LegacyCorpusRepair,
    ) : ViewModel() {
        init {
            // Kick off an initial sync_status read so the reconnect banner can
            // render before the user touches anything. Server-side polling owns
            // the actual bookmark fetching post-cutover.
            viewModelScope.launch { syncStatusRepository.refresh() }
        }

        val isRefreshing: StateFlow<Boolean> = repository.isRefreshing

        val syncStatus: StateFlow<SyncStatus?> = syncStatusRepository.flow

        val snackbarEvents: SharedFlow<TwitterSnackbarEvent> = repository.snackbarEvents

        // Filter state + tag cache, shared with the Reddit feed's ViewModel via the
        // delegate so the two feeds cannot drift.
        private val tagFilter = TagFilterDelegate(repository, viewModelScope)
        val filter: StateFlow<FilterState> = tagFilter.filter

        val pagingFlow: Flow<PagingData<TweetData>> =
            filter
                .flatMapLatest { state -> repository.pagingTweetData(state) }
                .cachedIn(viewModelScope)

        /**
         * Live count of the current Twitter feed for the SAVED header. Re-derives on every
         * [filter] change (tag or type) via the same repository source the paging feed uses,
         * so the header and the visible list stay in lockstep. `stateIn` + `WhileSubscribed`
         * keeps the underlying count query observed only while the UI is on-screen; seeds `0`
         * (which the header renders as `000`) until the first emission.
         */
        val itemCount: StateFlow<Int> =
            filter
                .flatMapLatest { state -> repository.countFlow(state) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

        /**
         * Delegates the reconciler's completeness signal from [Repository]. True while local Room
         * count is below the Firestore server total (beyond tolerance) and the fill sync is in
         * flight; auto-clears reactively once Room catches up. Observed by [HomeRoute] to drive
         * the "CATCHING UP" count-header affordance.
         */
        val isSyncIncomplete: StateFlow<Boolean> = syncReconciler.isSyncIncomplete

        /**
         * Cold-start completeness check: compare local Room count against the Firestore server
         * total and re-kick the sync if short. Runs at most once per process lifetime (AtomicBoolean
         * gate in [Repository]). Called from [HomeRoute] via a [LaunchedEffect] keyed on sign-in.
         */
        fun checkAndReconcile() {
            viewModelScope.launch { syncReconciler.reconcileIfIncomplete() }
        }

        fun pagingFlowData(): Flow<PagingData<TweetData>> = pagingFlow

        fun refresh() {
            viewModelScope.launch {
                withContext(Dispatchers.IO) {
                    repository.refreshBookmarks()
                    // Re-read sync_status so a freshly-linked user sees lastPolledAt
                    // advance without waiting for the next foreground transition.
                    syncStatusRepository.refresh(force = true)
                }
            }
        }

        fun refreshSyncStatus() {
            viewModelScope.launch { syncStatusRepository.refresh() }
        }

        // Per-session deduplication for on-view lazy re-fetches (media / link / quote).
        // Each kind gets its own slot in the map so a tweet that needs both a link and
        // a media re-fetch is retried once per kind, not once total. The backing sets
        // are ConcurrentHashMap-based so they are safe under any dispatcher (including
        // test dispatchers that may not be single-threaded).
        private val refetchAttempts: MutableMap<String, MutableSet<String>> =
            Collections.synchronizedMap(HashMap())

        private fun lazyRefetch(
            kind: String,
            tweetId: String,
            block: suspend () -> Unit,
        ) {
            val seen =
                refetchAttempts.getOrPut(kind) {
                    Collections.newSetFromMap(ConcurrentHashMap())
                }
            if (!seen.add(tweetId)) return
            viewModelScope.launch { runCatching { block() } }
        }

        /**
         * Lazy on-view media re-fetch (image-rendering AC). Attempts at most one
         * re-fetch per tweet per session; on success Room invalidation re-emits the
         * paged card with its images. A tweet with no media in Firestore settles to
         * text-only and is not retried until the next session (the one-time backfill
         * worker repairs the back-catalogue in bulk).
         */
        fun refetchMediaIfMissing(tweetId: String) = lazyRefetch("media", tweetId) { legacyCorpusRepair.refetchTweetMedia(tweetId) }

        /**
         * Lazy on-view link re-fetch (link-previews AC). Attempts at most one re-fetch per
         * tweet per session; on success the server-enriched url entity lands and Room
         * invalidation re-emits the card as a Link with its preview.
         */
        fun refetchLinksIfMissing(tweetId: String) = lazyRefetch("link", tweetId) { legacyCorpusRepair.refetchTweetLinks(tweetId) }

        /**
         * Lazy on-view quoted-body re-fetch (quoted-tweets AC). Attempts at most one
         * re-fetch per tweet per session; on success the server-written quoted body lands
         * and Room invalidation re-emits the card with the rendered quote.
         */
        fun refetchQuotesIfMissing(tweetId: String) = lazyRefetch("quote", tweetId) { legacyCorpusRepair.refetchTweetQuotes(tweetId) }

        // ---- Inline video (single shared, leak-free ExoPlayer) ----
        //
        // The feed is the only video surface, so one player scoped to this ViewModel is
        // enough: it is created lazily on first play, survives config changes (the VM
        // outlives recomposition), and is released in [onCleared] (frees the decoder lease
        // when the user leaves the feed). A `@Singleton` app-wide player was rejected (it
        // would hold a decoder off-screen) and a `remember`ed composable player was rejected
        // (lost across config changes). All player mutation + [release] happens on the main
        // thread (these methods are called from composition / lifecycle callbacks) — never
        // from a background dispatcher, which is the most common Media3 wrong-thread crash.

        private var exoPlayer: ExoPlayer? = null

        /** Tweet id of the single active video card, or null when none is playing inline. */
        private val _activeVideoId = MutableStateFlow<String?>(null)
        val activeVideoId: StateFlow<String?> = _activeVideoId.asStateFlow()

        /** True while the full-screen video viewer is open (it borrows the same shared player). */
        private val _videoViewerOpen = MutableStateFlow(false)
        val videoViewerOpen: StateFlow<Boolean> = _videoViewerOpen.asStateFlow()

        /** Whether playback was running when the app backgrounded, so ON_RESUME can restore it. */
        private var wasPlayingBeforePause = false

        /** The shared player for the UI to bind to the active card / viewer surface. Null until first play. */
        val player: ExoPlayer? get() = exoPlayer

        private fun obtainPlayer(): ExoPlayer =
            exoPlayer ?: ExoPlayer
                .Builder(context)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    // handleAudioFocus =
                    true,
                ).setHandleAudioBecomingNoisy(true)
                .build()
                .also { exoPlayer = it }

        /**
         * Make [bookmark] the single active inline video and start playback. Selects the best
         * stream (HLS → DASH → highest-bitrate MP4) via [VariantSelection]; falls back to the
         * flat [Bookmark.videoUrl]. No playable source → no-op (the card stays on its poster).
         */
        fun playVideo(bookmark: Bookmark) {
            val item =
                VariantSelection.toMediaItem(bookmark.videoVariants)
                    ?: bookmark.videoUrl?.let { MediaItem.fromUri(it) }
                    ?: return
            val p = obtainPlayer()
            p.setMediaItem(item)
            p.prepare()
            p.playWhenReady = true
            _activeVideoId.value = bookmark.id
        }

        /** Open the full-screen viewer for [bookmark], starting playback first if it is not already active. */
        fun expandVideo(bookmark: Bookmark) {
            if (_activeVideoId.value != bookmark.id) playVideo(bookmark)
            _videoViewerOpen.value = true
        }

        fun closeVideoViewer() {
            _videoViewerOpen.value = false
        }

        /**
         * The active video card scrolled out of view: detach the surface and stop playback so a
         * scrolling feed keeps at most one live, audible player. The player instance is retained
         * (a later tap re-uses it); it is fully released only in [onCleared].
         */
        fun clearActiveVideo() {
            val p = exoPlayer ?: return
            p.playWhenReady = false
            p.clearVideoSurface()
            _activeVideoId.value = null
        }

        /** Lifecycle ON_PAUSE: pause, remembering whether to resume on ON_RESUME. */
        fun onAppPaused() {
            val p = exoPlayer ?: return
            wasPlayingBeforePause = p.isPlaying
            p.pause()
        }

        /** Lifecycle ON_RESUME: resume only if playback was running when we backgrounded. */
        fun onAppResumed() {
            val p = exoPlayer ?: return
            if (wasPlayingBeforePause) p.play()
        }

        override fun onCleared() {
            super.onCleared()
            // Main-thread release — frees the decoder lease when the feed VM is destroyed.
            exoPlayer?.release()
            exoPlayer = null
        }

        fun onTypeChipToggled(typeId: String) = tagFilter.onTypeChipToggled(typeId)

        fun onTagToggled(tag: String) = tagFilter.onTagToggled(tag)

        fun onTagsApplied(tags: Set<String>) = tagFilter.onTagsApplied(tags)

        fun clearTagFilter() = tagFilter.clearTagFilter()

        fun softDelete(id: String) {
            viewModelScope.launch { repository.softDelete(id) }
        }

        fun undoDelete(id: String) {
            viewModelScope.launch { repository.undoDelete(id) }
        }

        fun confirmDeletePending(id: String) {
            viewModelScope.launch { repository.confirmDeletePending(id) }
        }

        fun cancelDeletePending(id: String) {
            viewModelScope.launch { repository.cancelDeletePending(id) }
        }

        // Tag operations — the state machine lives in [TagFilterDelegate].

        /** tweet id → tag names for every tweet whose tags have been loaded this session. */
        val tagsForTweet: StateFlow<Map<String, List<String>>> = tagFilter.tagsForItem

        val allTags: StateFlow<List<String>> = tagFilter.allTags

        init {
            loadAllTags()
        }

        fun loadTagsForTweet(tweetId: String) = tagFilter.loadTagsForItem(tweetId)

        fun loadTagsForItems(ids: List<String>) = tagFilter.loadTagsForItems(ids)

        fun loadAllTags() = tagFilter.loadAllTags()

        fun saveTags(
            tweetId: String,
            tags: List<String>,
        ) = tagFilter.saveTags(tweetId, tags)

        fun logout() {
            viewModelScope.launch {
                repository.logout()
            }
        }

        private val _disconnectEvents = MutableSharedFlow<DisconnectEvent>(replay = 0, extraBufferCapacity = 1)
        val disconnectEvents: SharedFlow<DisconnectEvent> = _disconnectEvents

        fun disconnectX() {
            viewModelScope.launch {
                repository
                    .disconnectX()
                    .onSuccess {
                        syncStatusRepository.refresh(force = true)
                        _disconnectEvents.tryEmit(DisconnectEvent.Success)
                    }.onFailure { e ->
                        _disconnectEvents.tryEmit(DisconnectEvent.Failure(e.message ?: "disconnect_failed"))
                    }
            }
        }
    }

sealed interface DisconnectEvent {
    data object Success : DisconnectEvent

    data class Failure(
        val reason: String,
    ) : DisconnectEvent
}
