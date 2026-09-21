package com.github.jayteealao.crumbs.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.github.jayteealao.crumbs.Screens
import com.github.jayteealao.crumbs.auth.SessionViewModel
import com.github.jayteealao.crumbs.designsystem.components.CrumbsBookmarkCard
import com.github.jayteealao.crumbs.designsystem.components.CrumbsImageViewer
import com.github.jayteealao.crumbs.designsystem.components.CrumbsVideoViewer
import com.github.jayteealao.crumbs.designsystem.components.EmptyState
import com.github.jayteealao.crumbs.designsystem.components.LoadingCard
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsTypography
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.ContentType
import com.github.jayteealao.reddit.models.RedditPostData
import com.github.jayteealao.reddit.screens.RedditViewModel
import com.github.jayteealao.reddit.screens.toBookmark
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.screens.BookmarksViewModel
import com.github.jayteealao.twitter.screens.FeedVideoEffects
import com.github.jayteealao.twitter.screens.toBookmark
import timber.log.Timber

@androidx.compose.runtime.Immutable
data class AllBookmarksUiState(
    val twitterConnected: Boolean = false,
    val redditConnected: Boolean = false,
    val tagsMap: Map<String, List<String>> = emptyMap(),
)

/**
 * Unified feed that interleaves Twitter and Reddit bookmarks in a single scrollable list.
 * Shows an empty-state prompt when neither source is connected, or per-section loading /
 * error states as paged data loads.
 *
 * @param uiState Connection flags for each source and the shared tag map.
 * @param twitterItems Paged Twitter bookmark data, or `null` when Twitter is not connected.
 * @param redditItems Paged Reddit bookmark data, or `null` when Reddit is not connected.
 * @param onCardClick Called with the [Bookmark] when the user taps a bookmark card; the caller
 *   decides between the in-app detail (Twitter) and the system view intent (Reddit).
 * @param onLongPress Called with the [Bookmark] and screen-space anchor when the user long-presses a card.
 * @param onConnectAccountClick Called when the user taps the connect-account CTA in the empty state.
 * @param onLoadTags Called with a single bookmark id to lazily load its tags (legacy path).
 * @param onLoadTwitterTags Called with a batch of Twitter bookmark ids when a new page snapshot is available.
 * @param onLoadRedditTags Called with a batch of Reddit bookmark ids when a new page snapshot is available.
 * @param onLinkClick Called with the outbound link URL when the user taps a Twitter card's link preview.
 * @param onQuoteClick Called with the quoted tweet's permalink when the user taps a Twitter card's quoted sub-card.
 * @param onRequestMediaRefetch Called with a tweet id when a media-less or variant-less Twitter card
 *   scrolls into view, so the data layer can re-pull its media (legacy corpus); parity with the Twitter tab.
 * @param onRequestLinkRefetch Called with a tweet id when an external-link Twitter card with no preview
 *   data scrolls into view (legacy corpus).
 * @param onRequestQuoteRefetch Called with a tweet id when a Twitter card whose quote is unavailable
 *   scrolls into view (legacy corpus).
 * @param videoPlayer The shared ExoPlayer, bound to whichever Twitter card matches [activeVideoId]
 *   (or to the full-screen viewer when [videoViewerOpen]); null until the first video play.
 * @param activeVideoId Tweet id of the single active inline video, or null when none is playing.
 * @param videoViewerOpen Whether the full-screen video viewer is open (it borrows [videoPlayer]).
 * @param onVideoPlay Called when the user taps a video card's play badge — make it the active video.
 * @param onVideoExpand Called when the user taps a video card's expand affordance.
 * @param onVideoViewerDismiss Called when the full-screen video viewer is dismissed.
 * @param lazyListState Hoisted so the host can detach the player when the active video scrolls away.
 */
@Composable
fun AllBookmarksScreen(
    uiState: AllBookmarksUiState,
    twitterItems: LazyPagingItems<TweetData>?,
    redditItems: LazyPagingItems<RedditPostData>?,
    onCardClick: (Bookmark) -> Unit,
    onLongPress: (Bookmark, Offset) -> Unit,
    onConnectAccountClick: () -> Unit,
    onLoadTags: (String) -> Unit,
    onLoadTwitterTags: (List<String>) -> Unit,
    onLoadRedditTags: (List<String>) -> Unit,
    onLinkClick: (String) -> Unit = {},
    onQuoteClick: (String) -> Unit = {},
    onRequestMediaRefetch: (String) -> Unit = {},
    onRequestLinkRefetch: (String) -> Unit = {},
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
    val hasAnySource = uiState.twitterConnected || uiState.redditConnected
    val typography = LocalCrumbsTypography.current
    val colors = LocalCrumbsColors.current

    if (!hasAnySource) {
        EmptyState(
            title = "NO CRUMBS YET",
            message = "Connect an account to start saving bookmarks.",
            actionText = "CONNECT AN ACCOUNT",
            onActionClick = onConnectAccountClick,
            modifier =
                modifier
                    .testTag("all-bookmarks-empty"),
        )
        return
    }

    // Single batch tag load per page-snapshot change — replaces per-item LaunchedEffect.
    val twitterIds =
        remember(twitterItems?.itemSnapshotList) {
            twitterItems?.itemSnapshotList?.mapNotNull { it?.tweet?.id } ?: emptyList()
        }
    LaunchedEffect(twitterIds) {
        if (twitterIds.isNotEmpty()) onLoadTwitterTags(twitterIds)
    }

    val redditIds =
        remember(redditItems?.itemSnapshotList) {
            redditItems?.itemSnapshotList?.mapNotNull { it?.post?.id } ?: emptyList()
        }
    LaunchedEffect(redditIds) {
        if (redditIds.isNotEmpty()) onLoadRedditTags(redditIds)
    }

    // Full-screen image viewer state — non-null while open: the tapped Twitter card's
    // photos and the tapped page. The screen owns it, as the Twitter tab does.
    var imageViewer by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .testTag("all-bookmarks-screen"),
    ) {
        LazyColumn(
            state = lazyListState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag("all-bookmarks-feed"),
            contentPadding = contentPadding,
        ) {
            if (uiState.twitterConnected && twitterItems != null) {
                item("twitter-header") {
                    Text(
                        text = "TWITTER",
                        style = typography.titleSection,
                        color = colors.ink,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                renderPagingSection(
                    items = twitterItems,
                    tagsMap = uiState.tagsMap,
                    idOf = { it.tweet.id },
                    toBookmark = { item, tags -> item.toBookmark(tags) },
                    emptyTitle = "NO TWITTER CRUMBS YET",
                    emptyMessage = "Start saving tweets to see them here.",
                ) { bookmark ->
                    val id = bookmark.id
                    // Legacy re-fetch effects, as on the Twitter tab: a media-less card, or a
                    // video card whose stream variants never synced, asks the data layer to
                    // re-pull its media once per session; without this PLAY stays inert on a
                    // legacy video row because playVideo has no variant and no videoUrl.
                    val needsMediaRefetch =
                        (bookmark.imageUrls.isEmpty() && bookmark.videoUrl == null) ||
                            (bookmark.contentType == ContentType.Video && bookmark.videoVariants.isEmpty())
                    if (needsMediaRefetch) {
                        LaunchedEffect(id) { onRequestMediaRefetch(id) }
                    }
                    val needsLinkRefetch =
                        bookmark.linkUrl == null &&
                            bookmark.contentType != ContentType.Image &&
                            bookmark.contentType != ContentType.Video &&
                            bookmark.previewText.contains("http")
                    if (needsLinkRefetch) {
                        LaunchedEffect("link-$id") { onRequestLinkRefetch(id) }
                    }
                    val needsQuoteRefetch = bookmark.quotedTweetId != null && bookmark.quotedText == null
                    if (needsQuoteRefetch) {
                        LaunchedEffect("quote-$id") { onRequestQuoteRefetch(id) }
                    }
                    CrumbsBookmarkCard(
                        bookmark = bookmark,
                        onCardClick = { onCardClick(bookmark) },
                        onLongPress = onLongPress,
                        // Twitter rows show the rowid the feed query surfaces, as on the
                        // Twitter tab; Reddit rows have dbNumber = 0 and keep 000.
                        indexOverride = "%03d".format(bookmark.dbNumber),
                        onImageClick = { tappedIndex -> imageViewer = bookmark.imageUrls to tappedIndex },
                        onLinkClick = onLinkClick,
                        onQuoteClick = onQuoteClick,
                        // Bind the shared player to this card only when it is the single active
                        // video AND the full-screen viewer is closed, so exactly one surface
                        // holds the player at a time.
                        videoPlayer = if (!videoViewerOpen && id == activeVideoId) videoPlayer else null,
                        onVideoPlay = { onVideoPlay(bookmark) },
                        onVideoExpand = { onVideoExpand(bookmark) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (uiState.redditConnected && redditItems != null) {
                item("reddit-header") {
                    Text(
                        text = "REDDIT",
                        style = typography.titleSection,
                        color = colors.ink,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                renderPagingSection(
                    items = redditItems,
                    tagsMap = uiState.tagsMap,
                    idOf = { it.post.id },
                    toBookmark = { item, tags -> item.toBookmark(tags) },
                    emptyTitle = "NO REDDIT CRUMBS YET",
                    emptyMessage = "Start saving Reddit posts to see them here.",
                ) { bookmark ->
                    CrumbsBookmarkCard(
                        bookmark = bookmark,
                        onCardClick = { onCardClick(bookmark) },
                        onLongPress = onLongPress,
                        indexOverride = "%03d".format(bookmark.dbNumber),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        }

        imageViewer?.let { (urls, initialIndex) ->
            CrumbsImageViewer(
                imageUrls = urls,
                initialIndex = initialIndex,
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

private fun <T : Any> androidx.compose.foundation.lazy.LazyListScope.renderPagingSection(
    items: LazyPagingItems<T>,
    tagsMap: Map<String, List<String>>,
    idOf: (T) -> String,
    toBookmark: (T, List<String>) -> Bookmark,
    emptyTitle: String,
    emptyMessage: String,
    card: @Composable (Bookmark) -> Unit,
) {
    when (items.loadState.refresh) {
        is LoadState.Loading -> {
            items(3) {
                LoadingCard(
                    hasImage = it % 2 == 0,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        is LoadState.Error -> {
            item("error") {
                EmptyState(
                    title = "ERROR LOADING CRUMBS",
                    message = "SOMETHING WENT WRONG. PULL TO REFRESH TO TRY AGAIN.",
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        else -> {
            Unit
        }
    }
    items(
        count = items.itemCount,
        key = items.itemKey { idOf(it) },
    ) { index ->
        val item = items[index]
        if (item != null) {
            val id = idOf(item)
            val tags = tagsMap[id] ?: emptyList()
            val bookmark = toBookmark(item, tags)
            card(bookmark)
        }
    }
    if (items.loadState.refresh is LoadState.NotLoading && items.itemCount == 0) {
        item("empty") {
            EmptyState(
                title = emptyTitle,
                message = emptyMessage,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

// Route — owns Hilt ViewModel injection and paging. The long-press actions overlay is owned
// by the home host, which composes it above the scaffold chrome; this route only reports the
// press through [onLongPress].

/**
 * Navigation entry point for the "All" tab inside [HomeScreen]. Injects ViewModels, collects
 * paged data from both sources, and reports long-presses to the host, which owns the shared
 * actions overlay (open, share, delete, tag-edit) so its scrim covers the home chrome.
 *
 * @param contentPadding Padding from the parent scaffold passed down to the lazy list.
 * @param onLongPress Called with the [Bookmark] and screen-space anchor when a card is long-pressed.
 * @param sessionViewModel Provides the Firebase-auth-derived signed-in signal for feed gating.
 *   Combined with [bookmarksViewModel]'s `syncStatus.linked` (matching HomeRoute) so the
 *   Twitter section is only treated as connected once the account is actually linked.
 * @param redditViewModel Provides Reddit login state and paging data.
 * @param bookmarksViewModel Provides Twitter paging data and tag operations.
 * @param navController Used to open the tweet detail from a Twitter card tap and to reach the
 *   login screen from the empty-state CTA.
 */
@Composable
fun AllBookmarksRoute(
    contentPadding: PaddingValues,
    onLongPress: (Bookmark, Offset) -> Unit,
    sessionViewModel: SessionViewModel = hiltViewModel(),
    redditViewModel: RedditViewModel = hiltViewModel(),
    bookmarksViewModel: BookmarksViewModel = hiltViewModel(),
    navController: NavController? = null,
) {
    val context = LocalContext.current

    val twitterItems = bookmarksViewModel.pagingFlowData().collectAsLazyPagingItems()
    // Firebase auth is the authoritative gate for the Twitter feed section — replaces
    // the legacy isAccessTokenAvailable signal from LoginViewModel. Combined with
    // sync_status.linked (mirrors HomeRoute's gating) so a Firebase-signed-in but
    // X-unlinked user sees the connect CTA instead of an empty "connected" feed.
    val isSignedIn by sessionViewModel.isSignedIn.collectAsStateWithLifecycle()
    val syncStatus by bookmarksViewModel.syncStatus.collectAsStateWithLifecycle()
    val twitterLinked = isSignedIn && syncStatus?.linked == true
    val redditItems = redditViewModel.pagingFlowData().collectAsLazyPagingItems()
    val redditLoggedIn by redditViewModel.isAccessTokenAvailable.collectAsStateWithLifecycle()

    // Inline-video plumbing for the Twitter section: the same shared player, viewer state
    // and effects the Twitter tab runs, so a video card behaves the same on both tabs.
    val lazyListState = rememberLazyListState()
    val activeVideoId by bookmarksViewModel.activeVideoId.collectAsStateWithLifecycle()
    val videoViewerOpen by bookmarksViewModel.videoViewerOpen.collectAsStateWithLifecycle()
    FeedVideoEffects(viewModel = bookmarksViewModel, lazyListState = lazyListState, activeVideoId = activeVideoId)

    val twitterTagsMap by bookmarksViewModel.tagsForTweet.collectAsStateWithLifecycle()
    val redditTagsMap by redditViewModel.tagsForTweet.collectAsStateWithLifecycle()
    // Twitter and Reddit ids occupy disjoint namespaces, so this union is collision-free.
    // Merging both maps lets Reddit bookmarks resolve their own chips on the mixed ALL
    // feed — previously every id was routed through the Twitter-only tag query.
    val tagsMap = twitterTagsMap + redditTagsMap

    AllBookmarksScreen(
        uiState =
            AllBookmarksUiState(
                twitterConnected = twitterLinked,
                redditConnected = redditLoggedIn,
                tagsMap = tagsMap,
            ),
        twitterItems = if (twitterLinked) twitterItems else null,
        redditItems = if (redditLoggedIn) redditItems else null,
        onCardClick = { bookmark ->
            when (val action = tapActionFor(bookmark)) {
                is TapAction.OpenDetail -> navController?.navigate(detailRoute(action.bookmarkId))
                is TapAction.ViewExternal -> openExternal(context, action.url)
            }
        },
        onLongPress = onLongPress,
        onConnectAccountClick = {
            navController?.navigate(Screens.LOGINSCREEN.name)
        },
        onLoadTags = { id -> bookmarksViewModel.loadTagsForTweet(id) },
        onLoadTwitterTags = { ids -> bookmarksViewModel.loadTagsForItems(ids) },
        onLoadRedditTags = { ids -> redditViewModel.loadTagsForItems(ids) },
        onLinkClick = { url -> openInBrowser(context, url) },
        onQuoteClick = { url -> openInBrowser(context, url) },
        onRequestMediaRefetch = bookmarksViewModel::refetchMediaIfMissing,
        onRequestLinkRefetch = bookmarksViewModel::refetchLinksIfMissing,
        onRequestQuoteRefetch = bookmarksViewModel::refetchQuotesIfMissing,
        videoPlayer = bookmarksViewModel.player,
        activeVideoId = activeVideoId,
        videoViewerOpen = videoViewerOpen,
        onVideoPlay = bookmarksViewModel::playVideo,
        onVideoExpand = bookmarksViewModel::expandVideo,
        onVideoViewerDismiss = bookmarksViewModel::closeVideoViewer,
        lazyListState = lazyListState,
        contentPadding = contentPadding,
    )
}

/**
 * Opens [url] in the external browser (not Custom Tabs): CATEGORY_BROWSABLE plus an
 * ActivityNotFound guard, the same launch the Twitter tab uses for link previews and
 * quoted tweets.
 */
private fun openInBrowser(
    context: Context,
    url: String,
) {
    val intent =
        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
    runCatching { context.startActivity(intent) }
        .onFailure { Timber.w(it, "No browser to open link: $url") }
}

// `RedditPostData.toBookmark` lives in feature/reddit
// (com.github.jayteealao.reddit.screens.toBookmark). Importing it here keeps
// the conversion logic single-sourced — the duplicate that used to live below
// drifted from the reddit copy and is removed.

@Preview(name = "AllBookmarks Empty Light", showBackground = true)
@Composable
private fun PreviewAllBookmarksEmptyLight() {
    CrumbsTheme(darkTheme = false) {
        AllBookmarksScreen(
            uiState = AllBookmarksUiState(),
            twitterItems = null,
            redditItems = null,
            onCardClick = {},
            onLongPress = { _, _ -> },
            onConnectAccountClick = {},
            onLoadTags = {},
            onLoadTwitterTags = {},
            onLoadRedditTags = {},
        )
    }
}

@Preview(name = "AllBookmarks Empty Dark", showBackground = true)
@Composable
private fun PreviewAllBookmarksEmptyDark() {
    CrumbsTheme(darkTheme = true) {
        AllBookmarksScreen(
            uiState = AllBookmarksUiState(),
            twitterItems = null,
            redditItems = null,
            onCardClick = {},
            onLongPress = { _, _ -> },
            onConnectAccountClick = {},
            onLoadTags = {},
            onLoadTwitterTags = {},
            onLoadRedditTags = {},
        )
    }
}
