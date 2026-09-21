package com.github.jayteealao.crumbs.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.components.CrumbsBookmarkCard
import com.github.jayteealao.crumbs.designsystem.components.CrumbsFilterBar
import com.github.jayteealao.crumbs.designsystem.components.CrumbsSnackbar
import com.github.jayteealao.crumbs.designsystem.components.CrumbsTopBar
import com.github.jayteealao.crumbs.designsystem.components.TopBarAction
import com.github.jayteealao.crumbs.designsystem.layouts.HomeScaffold
import com.github.jayteealao.crumbs.designsystem.modifiers.dashedDivider
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsSpacing
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsStroke
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsTypography
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.crumbs.models.ContentType
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * Tweet detail: the root bookmark as a full card, with every line of its body, its media,
 * quoted tweet, and link preview as the feed card renders them. A thread adds compact numbered
 * reply rows below the root; a single tweet shows only the root card. Uses [HomeScaffold] with
 * no bottom nav bar.
 *
 * A bookmark is a thread when its loaded replies are not empty or its [Bookmark.isThread] flag
 * is set. The filter bar shows the bookmark number, `VIEWING TWEET` or `VIEWING THREAD`, and the
 * `OPEN ↗` cell, which is the screen's control for the system view intent. While loading, the
 * filter cell is blank so a thread never flashes `VIEWING TWEET`.
 *
 * @param uiState One of [ThreadDetailUiState.Loading], [ThreadDetailUiState.Error], or
 *   [ThreadDetailUiState.Loaded]; drives which body content is shown.
 * @param onClose Called when the user taps the close action in the top bar to pop this destination.
 * @param onOpenExternal Called when the user taps the `OPEN ↗` cell; the caller starts the view intent.
 * @param onRootCardLongPress Called with the root [Bookmark] and the press anchor; the caller mounts
 *   the actions overlay.
 * @param onLinkClick Called with the outbound URL when the user taps an inline link or the link preview.
 * @param onQuoteClick Called with the quoted tweet's permalink when the user taps the quoted sub-card.
 * @param onImageClick Called with the tapped image index when the user taps a photo in the media grid.
 * @param snackbarHostState Hosts the undo snackbar after a DELETE from the actions overlay.
 */
@Composable
fun ThreadDetailScreen(
    uiState: ThreadDetailUiState,
    onClose: () -> Unit,
    onOpenExternal: () -> Unit,
    onRootCardLongPress: (Bookmark, Offset) -> Unit = { _, _ -> },
    onLinkClick: (String) -> Unit = {},
    onQuoteClick: (String) -> Unit = {},
    onImageClick: (Int) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    modifier: Modifier = Modifier,
) {
    val loaded = uiState as? ThreadDetailUiState.Loaded
    val isThread = loaded != null && (loaded.replies.isNotEmpty() || loaded.root.isThread)
    HomeScaffold(
        modifier = modifier.testTag("thread-detail-screen"),
        topBar = {
            CrumbsTopBar(
                kickerText = null,
                trailing = TopBarAction.Close,
                onTrailingClick = onClose,
            )
        },
        filterBar = {
            // The filter bar hosts the detail chrome: the bookmark number in the count cell,
            // what is being viewed in the filter cell, and the OPEN control in the sort cell.
            CrumbsFilterBar(
                countLabel = loaded?.let { "%03d".format(it.root.dbNumber) } ?: "",
                filterLabel =
                    when {
                        loaded == null -> ""
                        isThread -> "VIEWING THREAD"
                        else -> "VIEWING TWEET"
                    },
                sortLabel = "OPEN ↗",
                onFilterClick = {},
                onSortClick = onOpenExternal,
                sortAccent = true,
                modifier = Modifier.testTag("thread-detail-filterbar"),
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                CrumbsSnackbar(
                    message = data.visuals.message,
                    actionLabel = data.visuals.actionLabel,
                    onAction = { data.performAction() },
                    modifier = Modifier.testTag("snackbar"),
                )
            }
        },
        bottomBar = {},
    ) { padding ->
        ThreadDetailBody(
            uiState = uiState,
            isThread = isThread,
            onRootCardLongPress = onRootCardLongPress,
            onLinkClick = onLinkClick,
            onQuoteClick = onQuoteClick,
            onImageClick = onImageClick,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        )
    }
}

@Composable
private fun ThreadDetailBody(
    uiState: ThreadDetailUiState,
    isThread: Boolean,
    onRootCardLongPress: (Bookmark, Offset) -> Unit,
    onLinkClick: (String) -> Unit,
    onQuoteClick: (String) -> Unit,
    onImageClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = LocalCrumbsTypography.current
    val colors = LocalCrumbsColors.current
    val spacing = LocalCrumbsSpacing.current

    Box(modifier = modifier.background(colors.background)) {
        when (uiState) {
            ThreadDetailUiState.Loading -> {
                Text(
                    text = "Loading thread…",
                    style = typography.bodyMono,
                    color = colors.onSurfaceVariant,
                    modifier =
                        Modifier
                            .padding(spacing.lg)
                            .testTag("thread-detail-loading"),
                )
            }

            is ThreadDetailUiState.Error -> {
                Text(
                    text = uiState.message,
                    style = typography.bodyMono,
                    color = colors.ink,
                    modifier =
                        Modifier
                            .padding(spacing.lg)
                            .testTag("thread-detail-error"),
                )
            }

            is ThreadDetailUiState.Loaded -> {
                LoadedThread(
                    root = uiState.root,
                    replies = uiState.replies,
                    isThread = isThread,
                    onRootCardLongPress = onRootCardLongPress,
                    onLinkClick = onLinkClick,
                    onQuoteClick = onQuoteClick,
                    onImageClick = onImageClick,
                )
            }
        }
    }
}

@Composable
private fun LoadedThread(
    root: Bookmark,
    replies: ImmutableList<Bookmark>,
    isThread: Boolean,
    onRootCardLongPress: (Bookmark, Offset) -> Unit,
    onLinkClick: (String) -> Unit,
    onQuoteClick: (String) -> Unit,
    onImageClick: (Int) -> Unit,
) {
    val spacing = LocalCrumbsSpacing.current
    LazyColumn(
        modifier =
            Modifier
                .fillMaxSize()
                .testTag("thread-detail-feed"),
        contentPadding =
            PaddingValues(
                start = spacing.lg,
                end = spacing.lg,
                top = spacing.md,
                bottom = spacing.lg,
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        item("root") {
            CrumbsBookmarkCard(
                bookmark = root,
                // The tweet is already open; the OPEN cell and the long-press OPEN action keep
                // the system view intent one tap away, so the card body itself is inert.
                onCardClick = {},
                onLongPress = onRootCardLongPress,
                onLinkClick = onLinkClick,
                onQuoteClick = onQuoteClick,
                onImageClick = onImageClick,
                index = 0,
                isExpanded = true,
                invertIndex = true,
                indexOverride = if (isThread) "THREAD · ${replies.size} ↕" else "%03d".format(root.dbNumber),
                modifier = Modifier.testTag("thread-root-card"),
            )
        }
        if (isThread && replies.isEmpty()) {
            item("empty-replies") {
                EmptyRepliesNote()
            }
        } else if (replies.isNotEmpty()) {
            itemsIndexed(replies, key = { _, r -> r.id }) { index, reply ->
                ThreadReplyRow(
                    index = index + 1,
                    text = reply.previewText,
                    modifier = Modifier.testTag("thread-reply-row-${index + 1}"),
                )
            }
        }
        // A single tweet adds nothing after the root card.
    }
}

@Composable
private fun EmptyRepliesNote() {
    val colors = LocalCrumbsColors.current
    val typography = LocalCrumbsTypography.current
    val spacing = LocalCrumbsSpacing.current
    Text(
        text = "No bookmarked replies in this thread.",
        style = typography.bodyMono,
        color = colors.onSurfaceVariant,
        modifier =
            Modifier
                .padding(top = spacing.lg)
                .testTag("thread-detail-empty-replies"),
    )
}

/**
 * Screen-local compact reply row. Per option-d-screens.jsx DThread lines
 * 614-630: 22 dp number-bullet box + mono text + dashed separator. Not
 * promoted to `core/designsystem/` until a second consumer materializes.
 */
@Composable
private fun ThreadReplyRow(
    index: Int,
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCrumbsColors.current
    val typography = LocalCrumbsTypography.current
    val spacing = LocalCrumbsSpacing.current
    val stroke = LocalCrumbsStroke.current
    Column(modifier = modifier.fillMaxWidth().testTag("thread-reply-row")) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            modifier = Modifier.padding(vertical = spacing.sm),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .background(colors.ink),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "%02d".format(index),
                    style = typography.metaMono,
                    color = colors.surface,
                )
            }
            Text(
                text = text,
                style = typography.bodyMono,
                color = colors.ink,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .dashedDivider(
                        color = colors.ink,
                        strokeWidth = stroke.hairline,
                        dashLengthDp = 4.dp,
                        gapDp = 3.dp,
                    ),
        )
    }
}

@Preview(name = "ThreadDetail Loaded Light", showBackground = true)
@Composable
private fun PreviewThreadLoadedLight() {
    val root = sampleBookmark()
    CrumbsTheme(darkTheme = false) {
        ThreadDetailScreen(
            uiState =
                ThreadDetailUiState.Loaded(
                    root = root,
                    replies =
                        persistentListOf(
                            root.copy(id = "r1", previewText = "Reply one — short answer."),
                            root.copy(id = "r2", previewText = "Reply two — longer answer with more text."),
                        ),
                ),
            onClose = {},
            onOpenExternal = {},
        )
    }
}

@Preview(name = "ThreadDetail Empty Dark", showBackground = true)
@Composable
private fun PreviewThreadEmptyDark() {
    CrumbsTheme(darkTheme = true) {
        ThreadDetailScreen(
            uiState =
                ThreadDetailUiState.Loaded(
                    root = sampleBookmark(),
                    replies = persistentListOf(),
                ),
            onClose = {},
            onOpenExternal = {},
        )
    }
}

private fun sampleBookmark() =
    Bookmark(
        id = "root-1",
        source = BookmarkSource.Twitter,
        author = "@compose",
        title = "Brutalist thread root",
        previewText = "Root tweet preview text body content goes here.",
        contentType = ContentType.Thread,
        savedAt = 1730000000000L,
        isThread = true,
        threadCount = 3,
        sourceUrl = "https://twitter.com/compose/status/root-1",
    )
