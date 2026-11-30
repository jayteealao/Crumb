package com.github.jayteealao.twitter.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.github.jayteealao.crumbs.designsystem.components.CrumbsBookmarkCard
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsSpacing
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.ContentType

/**
 * The legacy-corpus repair rules, in ONE place. Both feeds (the Twitter tab and the All
 * tab's Twitter section) used to carry a verbatim copy of these predicates; a change to one
 * silently left the other on the old rule. Each rule is gated on [Bookmark.isLegacyRow]
 * where the repair only makes sense for rows the pre-cutover sync left incomplete —
 * without that gate every text/link card entering composition (including prefetch)
 * issued a 5–8 query single-tweet Firestore re-fetch, once per session, forever.
 */
object LegacyRepair {
    /**
     * A legacy media-less card, or a legacy video card whose stream variants never synced
     * (the column was added empty for the pre-cutover corpus), needs its media re-pulled.
     */
    fun needsMedia(bookmark: Bookmark): Boolean =
        bookmark.isLegacyRow &&
            (
                (bookmark.imageUrls.isEmpty() && bookmark.videoUrl == null) ||
                    (bookmark.contentType == ContentType.Video && bookmark.videoVariants.isEmpty())
            )

    /**
     * A legacy external-looking tweet (its text carries a URL) with no resolved link entity
     * yet — its server-enriched url row may have landed since it was first synced. Bounded
     * to non-media cards so image/video tweets that also contain a link are not re-pulled.
     */
    fun needsLink(bookmark: Bookmark): Boolean =
        bookmark.isLegacyRow &&
            bookmark.linkUrl == null &&
            bookmark.contentType != ContentType.Image &&
            bookmark.contentType != ContentType.Video &&
            bookmark.previewText.contains("http")

    /**
     * The tweet references a quote (quotedTweetId set) but its body never landed
     * (quotedText null → "unavailable"). The server may have written the body since this
     * tweet was synced, on any row — so this rule is not legacy-gated; the set of
     * quote-unavailable rows is small and each is attempted once per session.
     */
    fun needsQuote(bookmark: Bookmark): Boolean = bookmark.quotedTweetId != null && bookmark.quotedText == null
}

/**
 * One Twitter bookmark card as rendered by every feed: the three one-shot legacy repair
 * effects ([LegacyRepair], deduped per session in the ViewModel; on success Room's
 * InvalidationTracker re-emits the card), the shared-player binding (exactly one surface
 * — this card or the full-screen viewer — holds the player at a time), the rowid index
 * strip, and the [CrumbsBookmarkCard] call itself. Both the Twitter tab and the All tab
 * compose this so the two feeds cannot drift.
 */
@Composable
fun TwitterFeedCard(
    bookmark: Bookmark,
    onCardClick: (Bookmark) -> Unit,
    onLongPress: (Bookmark, Offset) -> Unit,
    onImageClick: (Int) -> Unit,
    onLinkClick: (String) -> Unit,
    onQuoteClick: (String) -> Unit,
    onRequestMediaRefetch: (String) -> Unit,
    onRequestLinkRefetch: (String) -> Unit,
    onRequestQuoteRefetch: (String) -> Unit,
    videoPlayer: Player?,
    activeVideoId: String?,
    videoViewerOpen: Boolean,
    onVideoPlay: (Bookmark) -> Unit,
    onVideoExpand: (Bookmark) -> Unit,
    onConfirmDeletePending: (String) -> Unit = {},
    onCancelDeletePending: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val id = bookmark.id
    if (LegacyRepair.needsMedia(bookmark)) {
        LaunchedEffect(id) { onRequestMediaRefetch(id) }
    }
    if (LegacyRepair.needsLink(bookmark)) {
        LaunchedEffect("link-$id") { onRequestLinkRefetch(id) }
    }
    if (LegacyRepair.needsQuote(bookmark)) {
        LaunchedEffect("quote-$id") { onRequestQuoteRefetch(id) }
    }
    // Bind the shared player to this card only when it is the single active video AND
    // the full-screen viewer is closed.
    val cardPlayer = if (!videoViewerOpen && id == activeVideoId) videoPlayer else null
    CrumbsBookmarkCard(
        bookmark = bookmark,
        onCardClick = { onCardClick(bookmark) },
        onLongPress = onLongPress,
        onConfirmDeletePending = onConfirmDeletePending,
        onCancelDeletePending = onCancelDeletePending,
        // The bookmark's DB rowid (zero-padded) in the index strip instead of the default
        // "000". `%03d` is min-width, so rowids above 999 render in full, untruncated.
        indexOverride = "%03d".format(bookmark.dbNumber),
        onImageClick = onImageClick,
        onLinkClick = onLinkClick,
        onQuoteClick = onQuoteClick,
        videoPlayer = cardPlayer,
        onVideoPlay = { onVideoPlay(bookmark) },
        onVideoExpand = { onVideoExpand(bookmark) },
        modifier = modifier.padding(horizontal = LocalCrumbsSpacing.current.lg, vertical = 6.dp),
    )
}
