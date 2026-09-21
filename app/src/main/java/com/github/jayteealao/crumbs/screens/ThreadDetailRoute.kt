package com.github.jayteealao.crumbs.screens

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.github.jayteealao.crumbs.data.shareUrl
import com.github.jayteealao.crumbs.designsystem.components.BookmarkAction
import com.github.jayteealao.crumbs.designsystem.components.BookmarkActionsOverlay
import com.github.jayteealao.crumbs.designsystem.components.CrumbsImageViewer
import com.github.jayteealao.crumbs.designsystem.components.rememberLongPressState
import com.github.jayteealao.twitter.screens.BookmarksViewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Navigation entry point for the tweet detail destination. Resolves [ThreadDetailViewModel]
 * from the Hilt graph, merges the root's tags from [BookmarksViewModel], and forwards the state
 * into [ThreadDetailScreen]. The `OPEN ↗` cell, inline links, the quoted sub-card, and the
 * long-press OPEN action all start the system view intent; DELETE from the long-press overlay
 * soft-deletes with an undo snackbar hosted on this screen, then pops back to the feed when the
 * snackbar ends without UNDO.
 *
 * @param navController Used to pop back to the feed or search when the user closes the detail.
 * @param bookmarksViewModel The home feed's view model: tag map, tag save, soft delete and undo.
 * @param viewModel Loads the root tweet and its replies and exposes them as [ThreadDetailUiState].
 */
@Composable
fun ThreadDetailRoute(
    navController: NavController,
    bookmarksViewModel: BookmarksViewModel,
    viewModel: ThreadDetailViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val tagsMap by bookmarksViewModel.tagsForTweet.collectAsStateWithLifecycle()
    val allTags by bookmarksViewModel.allTags.collectAsStateWithLifecycle()

    val loaded = uiState as? ThreadDetailUiState.Loaded
    val rootId = loaded?.root?.id
    // The DAO row carries no tags; the feed's tag map does. One load per root id.
    LaunchedEffect(rootId) {
        if (rootId != null) bookmarksViewModel.loadTagsForTweet(rootId)
    }
    val screenState =
        if (loaded != null) {
            val root = loaded.root
            loaded.copy(root = root.copy(tags = tagsMap[root.id] ?: root.tags))
        } else {
            uiState
        }

    val lps = rememberLongPressState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var imageViewer by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }

    ThreadDetailScreen(
        uiState = screenState,
        onClose = { navController.popBackStack() },
        onOpenExternal = { loaded?.let { openExternal(context, it.root.sourceUrl) } },
        onRootCardLongPress = { bookmark, offset ->
            lps.bookmark = bookmark
            lps.anchor = offset
        },
        onLinkClick = { url -> openExternal(context, url) },
        onQuoteClick = { url -> openExternal(context, url) },
        onImageClick = { index -> loaded?.let { imageViewer = it.root.imageUrls to index } },
        snackbarHostState = snackbarHostState,
    )

    imageViewer?.let { (urls, initialIndex) ->
        CrumbsImageViewer(
            imageUrls = urls,
            initialIndex = initialIndex,
            onDismiss = { imageViewer = null },
        )
    }

    // Composed after the screen, as the home host does, so the scrim covers the top bar and
    // the filter bar and an outside tap only dismisses the overlay.
    val activeBookmark = lps.bookmark
    BookmarkActionsOverlay(
        visible = activeBookmark != null,
        bookmark = activeBookmark,
        currentTags = (activeBookmark?.let { tagsMap[it.id] } ?: emptyList()).toImmutableList(),
        availableTags = allTags.toImmutableList(),
        onDismiss = { lps.dismiss() },
        onActionSelect = { action ->
            val b = activeBookmark ?: return@BookmarkActionsOverlay
            lps.dismiss()
            when (action) {
                BookmarkAction.Tag -> {
                    Unit
                }

                // handled inside the overlay (tag editor)
                BookmarkAction.Open -> {
                    Timber.d("Detail long-press: OPEN")
                    openExternal(context, b.sourceUrl)
                }

                BookmarkAction.Share -> {
                    Timber.d("Detail long-press: SHARE")
                    shareUrl(context, b.sourceUrl, "Share tweet")
                }

                BookmarkAction.Delete -> {
                    Timber.d("Detail long-press: DELETE")
                    bookmarksViewModel.softDelete(b.id)
                    // The home host's undo collector is out of composition while this
                    // destination is on top, so the undo path lives here: UNDO restores in
                    // place; a dismissal pops back to the feed the card is leaving.
                    scope.launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message = "BOOKMARK DELETED",
                                actionLabel = "UNDO",
                                duration = SnackbarDuration.Short,
                            )
                        if (result == SnackbarResult.ActionPerformed) {
                            bookmarksViewModel.undoDelete(b.id)
                        } else {
                            navController.popBackStack()
                        }
                    }
                }
            }
        },
        onTagsSave = { tags ->
            val b = activeBookmark ?: return@BookmarkActionsOverlay
            bookmarksViewModel.saveTags(b.id, tags.toList())
        },
    )
}
