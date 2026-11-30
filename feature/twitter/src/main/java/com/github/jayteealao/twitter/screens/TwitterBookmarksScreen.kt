package com.github.jayteealao.twitter.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.navigation.NavController
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.github.jayteealao.crumbs.data.openExternalUrl
import com.github.jayteealao.crumbs.designsystem.components.CrumbsButton
import com.github.jayteealao.crumbs.designsystem.components.CrumbsImageViewer
import com.github.jayteealao.crumbs.designsystem.components.CrumbsPullToRefreshIndicator
import com.github.jayteealao.crumbs.designsystem.components.CrumbsVideoViewer
import com.github.jayteealao.crumbs.designsystem.components.EmptyState
import com.github.jayteealao.crumbs.designsystem.components.LoadingCard
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsSpacing
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.data.toBookmark as toBookmarkImpl

@androidx.compose.runtime.Immutable
data class TwitterBookmarksUiState(
    val loggedIn: Boolean = false,
    val isRefreshing: Boolean = false,
    val tagsMap: Map<String, List<String>> = emptyMap(),
)

/**
 * Paged feed of Twitter bookmarks with pull-to-refresh. Shows a connect-account prompt when the
 * user is not linked to Twitter, skeleton loading cards while the first page loads, and an error
 * state on failure.
 *
 * @param uiState Snapshot of login state, refresh indicator, and the tag map.
 * @param pagedBookmarks Paged [TweetData] from the database, or `null` when the user is not logged in.
 * @param onOpenDetail Called with the [Bookmark] when the user taps a bookmark card; the host opens
 *   the in-app tweet detail.
 * @param onLongPress Called with the [Bookmark] and screen-space anchor on long-press for the action overlay.
 * @param onLoadTagsForIds Called with a batch of tweet ids when a new page snapshot is visible.
 * @param onRefresh Called when the user pulls to refresh; triggers a server-side bookmark poll.
 * @param onConnectClick Called when the user taps the connect CTA in the logged-out empty state.
 * @param onConfirmDeletePending Called with the tweet id when the user confirms a swipe-to-delete.
 * @param onCancelDeletePending Called with the tweet id when the user cancels a pending delete.
 * @param onRequestMediaRefetch Called with a tweet id when a media-less card scrolls into view, so
 *   the data layer can attempt a single-tweet media re-fetch for the legacy (pre-cutover) corpus.
 * @param onLinkClick Called with the outbound link URL when the user taps a card's link preview;
 *   opens the destination in the external browser (the rest of the card keeps the permalink tap).
 * @param onRequestLinkRefetch Called with a tweet id when an external-link card with no preview data
 *   scrolls into view, so the data layer can pull its server-enriched url entity (legacy corpus).
 * @param onQuoteClick Called with the quoted tweet's permalink when the user taps a card's quoted
 *   sub-card; opens it in the external browser (the rest of the card keeps the parent permalink).
 * @param onRequestQuoteRefetch Called with a tweet id when a card whose quote is unavailable
 *   (referenced but no body) scrolls into view, so the data layer can pull the server-written
 *   quoted body (legacy corpus).
 * @param videoPlayer The shared ExoPlayer, bound to whichever card matches [activeVideoId] (or to
 *   the full-screen viewer when [videoViewerOpen]); null until the first video play.
 * @param activeVideoId Tweet id of the single active inline video, or null when none is playing.
 * @param videoViewerOpen Whether the full-screen video viewer is open (it borrows [videoPlayer]).
 * @param onVideoPlay Called when the user taps a video card's play badge — make it the active video.
 * @param onVideoExpand Called when the user taps a video card's expand affordance.
 * @param onVideoViewerDismiss Called when the full-screen video viewer is dismissed.
 * @param lazyListState Hoisted so the host can detach the player when the active video scrolls away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwitterBookmarksScreen(
    uiState: TwitterBookmarksUiState,
    pagedBookmarks: LazyPagingItems<TweetData>?,
    onOpenDetail: (Bookmark) -> Unit,
    onLongPress: (Bookmark, Offset) -> Unit,
    onLoadTagsForIds: (List<String>) -> Unit,
    onRefresh: () -> Unit,
    onConnectClick: () -> Unit,
    onConfirmDeletePending: (String) -> Unit = {},
    onCancelDeletePending: (String) -> Unit = {},
    onRequestMediaRefetch: (String) -> Unit = {},
    onLinkClick: (String) -> Unit = {},
    onRequestLinkRefetch: (String) -> Unit = {},
    onQuoteClick: (String) -> Unit = {},
    onRequestQuoteRefetch: (String) -> Unit = {},
    videoPlayer: Player? = null,
    activeVideoId: String? = null,
    videoViewerOpen: Boolean = false,
    onVideoPlay: (Bookmark) -> Unit = {},
    onVideoExpand: (Bookmark) -> Unit = {},
    onVideoViewerDismiss: () -> Unit = {},
    lazyListState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    if (!uiState.loggedIn) {
        EmptyState(
            title = "CONNECT X",
            message = "Sign in to start saving and viewing your bookmarks.",
            actionText = "CONNECT X",
            onActionClick = onConnectClick,
            modifier =
                modifier
                    .testTag("twitter-bookmarks-empty"),
        )
        return
    }

    // Single batch tag load per page-snapshot change — replaces per-item LaunchedEffect.
    val itemIds =
        remember(pagedBookmarks?.itemCount) {
            val count = pagedBookmarks?.itemCount ?: 0
            (0 until count).mapNotNull { pagedBookmarks?.peek(it)?.tweet?.id }
        }
    LaunchedEffect(itemIds) {
        if (itemIds.isNotEmpty()) onLoadTagsForIds(itemIds)
    }

    // Full-screen image viewer state — non-null while open. Set from a card's
    // onImageClick (the tapped image's index into that bookmark's imageUrls).
    var imageViewer by remember { mutableStateOf<ImageViewerTarget?>(null) }
    val spacing = LocalCrumbsSpacing.current

    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        state = pullState,
        // The design system's square indicator, not Material's rounded disc.
        indicator = {
            CrumbsPullToRefreshIndicator(
                state = pullState,
                isRefreshing = uiState.isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier =
            modifier
                .fillMaxSize()
                .testTag("twitter-bookmarks-screen"),
    ) {
        LazyColumn(
            state = lazyListState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag("twitter-bookmarks-feed"),
            contentPadding = contentPadding,
        ) {
            when (pagedBookmarks?.loadState?.refresh) {
                is LoadState.Loading -> {
                    items(5) {
                        LoadingCard(
                            hasImage = it % 2 == 0,
                            modifier = Modifier.padding(horizontal = spacing.lg),
                        )
                    }
                }

                is LoadState.Error -> {
                    item {
                        EmptyState(
                            title = "ERROR LOADING CRUMBS",
                            message = "Your saved bookmarks couldn't be loaded. Try again.",
                            actionText = "RETRY",
                            onActionClick = { pagedBookmarks?.retry() },
                            modifier = Modifier.padding(spacing.lg),
                        )
                    }
                }

                else -> {
                    Unit
                }
            }
            if (pagedBookmarks != null) {
                items(
                    count = pagedBookmarks.itemCount,
                    key = pagedBookmarks.itemKey { it.tweet.id },
                ) { index ->
                    val tweetData = pagedBookmarks[index]
                    if (tweetData != null) {
                        val id = tweetData.tweet.id
                        val tags = uiState.tagsMap[id] ?: emptyList()
                        val bookmark = remember(tweetData, tags) { tweetData.toBookmark(tags) }
                        // Legacy repair effects, player binding and the card call are shared
                        // with the All tab's Twitter section via TwitterFeedCard.
                        TwitterFeedCard(
                            bookmark = bookmark,
                            onCardClick = onOpenDetail,
                            onLongPress = onLongPress,
                            onImageClick = { tappedIndex ->
                                imageViewer = ImageViewerTarget(bookmark.imageUrls, tappedIndex)
                            },
                            onLinkClick = onLinkClick,
                            onQuoteClick = onQuoteClick,
                            onRequestMediaRefetch = onRequestMediaRefetch,
                            onRequestLinkRefetch = onRequestLinkRefetch,
                            onRequestQuoteRefetch = onRequestQuoteRefetch,
                            videoPlayer = videoPlayer,
                            activeVideoId = activeVideoId,
                            videoViewerOpen = videoViewerOpen,
                            onVideoPlay = onVideoPlay,
                            onVideoExpand = onVideoExpand,
                            onConfirmDeletePending = onConfirmDeletePending,
                            onCancelDeletePending = onCancelDeletePending,
                        )
                    }
                }
                when (pagedBookmarks.loadState.append) {
                    is LoadState.Loading -> {
                        item {
                            LoadingCard(
                                hasImage = false,
                                modifier = Modifier.padding(horizontal = spacing.lg),
                            )
                        }
                    }

                    else -> {
                        Unit
                    }
                }
                if (pagedBookmarks.loadState.refresh is LoadState.NotLoading &&
                    pagedBookmarks.itemCount == 0
                ) {
                    item {
                        EmptyState(
                            title = "NO CRUMBS YET",
                            message = "Start saving tweets to see them here.",
                            modifier = Modifier.padding(spacing.lg),
                        )
                    }
                }
            }
        }

        imageViewer?.let { target ->
            CrumbsImageViewer(
                imageUrls = target.images,
                initialIndex = target.index,
                onDismiss = { imageViewer = null },
            )
        }

        // Full-screen video expand surface. Hosts the shared player while open; the inline
        // card is passed null (above) so only one surface binds the player at a time.
        if (videoViewerOpen) {
            CrumbsVideoViewer(
                player = videoPlayer,
                onDismiss = onVideoViewerDismiss,
            )
        }
    }
}

/** Open-state for the full-screen image viewer: the tweet's photos + the tapped page. */
@androidx.compose.runtime.Immutable
private data class ImageViewerTarget(
    val images: List<String>,
    val index: Int,
)

// Route — owns Hilt ViewModel injection, paging, and the inline-video plumbing. The
// long-press actions overlay is owned by the home host, which composes it above the
// scaffold chrome; this route only reports the press through [onLongPress].

/**
 * Navigation entry point for the Twitter tab inside [HomeScreen]. Injects ViewModels, collects
 * paged bookmark data, and reports long-presses to the host, which owns the shared actions
 * overlay (open, share, delete, tag-edit) so its scrim covers the home chrome.
 *
 * @param navController Used to navigate to the ConnectX destination from the logged-out empty state.
 * @param contentPadding Padding from the parent scaffold passed down to the lazy list.
 * @param onLongPress Called with the [Bookmark] and screen-space anchor when a card is long-pressed.
 * @param onOpenDetail Called with the bookmark id when a card is tapped; the host navigates to the
 *   tweet detail, because this module cannot see the app navigation graph.
 * @param twitterAuthCode OAuth auth code forwarded from the deep-link intent, if present.
 * @param bookmarksViewModel Provides paging data, sync status, and tag/delete operations.
 * @param loginViewModel Provides legacy access-token state (kept for parity with the Reddit path).
 */
@Composable
fun TwitterBookmarksRoute(
    navController: NavController,
    contentPadding: PaddingValues,
    onLongPress: (Bookmark, Offset) -> Unit,
    onOpenDetail: (String) -> Unit,
    twitterAuthCode: String? = "",
    bookmarksViewModel: BookmarksViewModel = hiltViewModel(),
    loginViewModel: LoginViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val pagedBookmarks = bookmarksViewModel.pagingFlowData().collectAsLazyPagingItems()
    // Server-driven gate: sync_status.linked is the authoritative source after the
    // server-side cutover. The legacy isAccessTokenAvailable read Prefs.accessCode,
    // which is permanently empty post-cutover and would freeze the screen on the
    // "CONNECT X" empty state even after a successful server-side link.
    val syncStatus by bookmarksViewModel.syncStatus.collectAsStateWithLifecycle()
    val linked = syncStatus?.linked == true
    // The saved feed stays visible when X is unlinked (access revoked, or the person
    // disconnected) but bookmarks are on the device: the reconnect banner above the
    // list carries the prompt. The CONNECT empty state is only for an account with
    // nothing saved. A first page still loading counts as "has rows" so a cached
    // corpus never flashes the empty state.
    val hasSavedRows =
        pagedBookmarks.itemCount > 0 || pagedBookmarks.loadState.refresh is LoadState.Loading
    val loggedIn = linked || hasSavedRows
    val tagsMap by bookmarksViewModel.tagsForTweet.collectAsStateWithLifecycle()
    val isRefreshing by bookmarksViewModel.isRefreshing.collectAsStateWithLifecycle()

    // Inline-video plumbing. The list state is hoisted so the active video can be detached
    // when it scrolls out of view; the shared player is read straight off the VM (it is
    // null until the first play, and recomposition is driven by the two state flows below).
    val lazyListState = rememberLazyListState()
    val activeVideoId by bookmarksViewModel.activeVideoId.collectAsStateWithLifecycle()
    val videoViewerOpen by bookmarksViewModel.videoViewerOpen.collectAsStateWithLifecycle()

    // Pause/resume with the app and detach the player when its row scrolls away; shared
    // with the All tab's Twitter section, which binds the same player.
    FeedVideoEffects(viewModel = bookmarksViewModel, lazyListState = lazyListState, activeVideoId = activeVideoId)

    // Server-side polling owns initial fetch (dailyPoll / triggerPoll fan-out
    // from oauthCallback). The local Firestore one-shot read in Repository.init
    // hydrates the UI on app start. Once per login, not once per entry into
    // composition: a return from the tweet detail re-enters this route, and
    // without the gate every return started a sync poll and showed the refresh
    // indicator over the feed the user just left.
    var refreshedForLogin by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(linked) {
        if (linked && !refreshedForLogin) {
            bookmarksViewModel.refresh()
            refreshedForLogin = true
        }
        if (!linked) refreshedForLogin = false
    }

    TwitterBookmarksScreen(
        uiState =
            TwitterBookmarksUiState(
                loggedIn = loggedIn,
                isRefreshing = isRefreshing,
                tagsMap = tagsMap,
            ),
        pagedBookmarks = if (loggedIn) pagedBookmarks else null,
        onOpenDetail = { bookmark -> onOpenDetail(bookmark.id) },
        onLongPress = onLongPress,
        onLoadTagsForIds = { ids -> bookmarksViewModel.loadTagsForItems(ids) },
        onRefresh = { bookmarksViewModel.refresh() },
        // Server-side OAuth: navigate to the dedicated CONNECTX route so the
        // Custom Tabs + deep-link round-trip lives in one place. Route name
        // mirrors the app-level Screens.CONNECTX enum.
        onConnectClick = { navController.navigate("CONNECTX") },
        onConfirmDeletePending = { id -> bookmarksViewModel.confirmDeletePending(id) },
        onCancelDeletePending = { id -> bookmarksViewModel.cancelDeletePending(id) },
        onRequestMediaRefetch = { id -> bookmarksViewModel.refetchMediaIfMissing(id) },
        // Link preview tap → open the outbound destination in the EXTERNAL browser
        // (not Custom Tabs, per the AC). CATEGORY_BROWSABLE + an ActivityNotFound
        // guard mirror the standard external-link launch; the whole-card tap opens
        // the in-app tweet detail via onOpenDetail above.
        onLinkClick = { url -> openExternalUrl(context, url) },
        onRequestLinkRefetch = { id -> bookmarksViewModel.refetchLinksIfMissing(id) },
        // Quoted sub-card tap → open the quoted tweet's permalink in the EXTERNAL
        // browser (mirrors onLinkClick); the whole-card tap opens the in-app tweet detail
        // via onOpenDetail above. The non-consuming gesture in the card routes them apart.
        onQuoteClick = { url -> openExternalUrl(context, url) },
        onRequestQuoteRefetch = { id -> bookmarksViewModel.refetchQuotesIfMissing(id) },
        videoPlayer = bookmarksViewModel.player,
        activeVideoId = activeVideoId,
        videoViewerOpen = videoViewerOpen,
        onVideoPlay = { bookmark -> bookmarksViewModel.playVideo(bookmark) },
        onVideoExpand = { bookmark -> bookmarksViewModel.expandVideo(bookmark) },
        onVideoViewerDismiss = { bookmarksViewModel.closeVideoViewer() },
        lazyListState = lazyListState,
        contentPadding = contentPadding,
    )
}

/**
 * Public helper used by AllBookmarksScreen + tests. Kept as a top-level extension
 * in this package so existing imports from cross-module consumers remain valid.
 * The mapping logic lives in [com.github.jayteealao.twitter.data.toBookmark].
 */
fun TweetData.toBookmark(tags: List<String> = emptyList()): Bookmark = toBookmarkImpl(tags)

@Preview(name = "Twitter Bookmarks Empty Light", showBackground = true)
@Composable
private fun PreviewTwitterEmptyLight() {
    CrumbsTheme(darkTheme = false) {
        TwitterBookmarksScreen(
            uiState = TwitterBookmarksUiState(loggedIn = false),
            pagedBookmarks = null,
            onOpenDetail = {},
            onLongPress = { _, _ -> },
            onLoadTagsForIds = {},
            onRefresh = {},
            onConnectClick = {},
        )
    }
}

@Preview(name = "Twitter Bookmarks Empty Dark", showBackground = true)
@Composable
private fun PreviewTwitterEmptyDark() {
    CrumbsTheme(darkTheme = true) {
        TwitterBookmarksScreen(
            uiState = TwitterBookmarksUiState(loggedIn = false),
            pagedBookmarks = null,
            onOpenDetail = {},
            onLongPress = { _, _ -> },
            onLoadTagsForIds = {},
            onRefresh = {},
            onConnectClick = {},
        )
    }
}
