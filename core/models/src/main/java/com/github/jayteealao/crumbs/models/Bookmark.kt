package com.github.jayteealao.crumbs.models

/**
 * A single inline URL entity from the tweet body — offsets into [Bookmark.previewText] that
 * identify the t.co short-URL span, the human-readable [displayUrl] that replaces it in the
 * card body, and the real [expandedUrl] the browser opens when the span is tapped.
 *
 * Offsets are as returned by the Twitter API v2 (Unicode code-point positions). Reddit and
 * non-URL callers never set this; the default [Bookmark.textLinks] is `emptyList()`.
 */
data class BookmarkTextLink(
    val start: Int,
    val end: Int,
    val displayUrl: String,
    val expandedUrl: String,
)

/**
 * Unified bookmark model for Crumbs v2.0
 * Supports Twitter and Reddit content
 */
data class Bookmark(
    val id: String,
    val source: BookmarkSource,
    val author: String, // @username or u/username
    val title: String, // First line or extracted title
    val previewText: String, // 5-6 lines of content
    val imageUrl: String? = null,
    // All photo URLs for the post, in order. [imageUrl] stays the primary/single
    // back-compat URL (== imageUrls.firstOrNull()); this list drives the card's
    // 2×2 image grid and the full-screen viewer's pager. Defaults empty so Reddit
    // and every other caller are unaffected (mirrors the dbNumber precedent).
    val imageUrls: List<String> = emptyList(),
    val videoUrl: String? = null, // Video content URL (best progressive/HLS URL; back-compat single field)
    // Poster frame shown under the play badge before playback, and on the inline
    // player's shutter until the first video frame renders. Defaults null (Reddit
    // and non-video cards never set it).
    val videoThumbnailUrl: String? = null,
    // Ordered HLS / DASH / progressive stream variants for a video or animated_gif
    // tweet. The inline player selects HLS first, then DASH, then highest-bitrate
    // MP4 (see VariantSelection). A small core-models value type so core/designsystem
    // can build MediaItems without depending on feature/twitter. Defaults empty
    // (Reddit + every non-video caller), mirroring the imageUrls precedent.
    val videoVariants: List<VideoVariant> = emptyList(),
    // Outbound-link preview fields, set only for an external-link tweet (the
    // first non-twitter/x.com URL entity). [linkUrl] is the destination the
    // preview surface opens in the external browser; [linkDisplayUrl] is the
    // domain/short label; [linkTitle]/[linkDescription]/[linkImageUrl] are the
    // server-enriched OpenGraph metadata (any may be null → the card degrades to
    // a URL-only chip). All default null so Reddit + non-link cards are
    // unaffected (mirrors the imageUrls / videoVariants precedent).
    val linkUrl: String? = null,
    val linkDisplayUrl: String? = null,
    val linkTitle: String? = null,
    val linkDescription: String? = null,
    val linkImageUrl: String? = null,
    // Quoted-tweet (referenced-tweet) fields, set only when this tweet quotes another.
    // [quotedTweetId] != null ⇒ a quote was referenced; [quotedText] == null while
    // [quotedTweetId] != null ⇒ the quote is UNAVAILABLE (deleted/protected) and the
    // card renders a placeholder. [quotedTweetUrl] is the quoted tweet's permalink the
    // sub-card opens in the external browser. All default null so Reddit + non-quote
    // cards are unaffected (mirrors the link* / imageUrls precedent). Orthogonal to
    // [contentType] — a quote can co-exist with the parent's own text/image/video/link.
    val quotedTweetId: String? = null,
    val quotedText: String? = null,
    val quotedAuthorName: String? = null,
    val quotedAuthorHandle: String? = null,
    val quotedTweetUrl: String? = null,
    val contentType: ContentType,
    val savedAt: Long, // Timestamp when bookmark was saved
    val tags: List<String> = emptyList(),
    // Thread-specific fields
    val isThread: Boolean = false,
    // Bookmarked tweets in the conversation, this one included (Twitter only; 1 for
    // Reddit). The card renders `threadCount - 1` as "↳ + N MORE".
    val threadCount: Int = 1,
    // Status fields
    val isDeleted: Boolean = false, // Original source deleted/unavailable
    // True for a Twitter row synced before the server began stamping `retrievedAt`
    // (the pre-cutover corpus). Drives the one-shot on-view legacy repairs (media /
    // link re-fetch) so they never fire for rows the current sync already hydrated
    // in full — a text-only tweet is text-only, not "missing media". Always false for
    // Reddit.
    val isLegacyRow: Boolean = false,
    // Server-side flag from daily-poll: X has removed this bookmark and the
    // user has not yet confirmed/cancelled. Drives strikethrough rendering
    // and swipe affordances on Twitter rows; always `false` for Reddit.
    val pendingDelete: Boolean = false,
    // Original source URL
    val sourceUrl: String,
    // Source engagement count (likes/score). `null` when not yet wired from
    // the data layer; rendered as part of the meta row (e.g. "IMAGE · ↑ 2.4k")
    // and degrades gracefully to type-only when absent.
    val engagementCount: Int? = null,
    // Display-only "number in the DB" shown in each card's index strip. For
    // Twitter this is the SQLite rowid surfaced by the feed query; rendered
    // zero-padded (`%03d`) via the card's indexOverride. `0L` for sources that
    // do not surface it (Reddit), which renders as the legacy `000`. Not an
    // identifier — the rowid can change under VACUUM/migration.
    val dbNumber: Long = 0L,
    // Inline URL spans in the tweet body — each entry carries the [start,end)
    // offset into [previewText] (the t.co short URL), the [displayUrl] to show
    // in its place (e.g. "example.com/article"), and the [expandedUrl] the
    // browser opens when tapped. Empty for Reddit, pre-enrichment tweets, and
    // any tweet with no URL entities — the card falls back to plain-text render.
    // Sorted by [BookmarkTextLink.start] ascending at the mapper.
    val textLinks: List<BookmarkTextLink> = emptyList(),
) {
    companion object {
        /**
         * Sentinel [savedAt] value meaning "no parseable timestamp was available". Renders as
         * the `_` marker (never a fabricated "now") and sorts last because it is smaller than any
         * real epoch-millis. `Long.MIN_VALUE` cannot collide with Reddit's `createdUtc * 1000`,
         * which is always positive.
         */
        const val UNKNOWN_TIME: Long = Long.MIN_VALUE
    }
}

/**
 * Bookmark source platform
 */
enum class BookmarkSource {
    Twitter,
    Reddit,
    ;

    fun displayName(): String =
        when (this) {
            Twitter -> "Twitter"
            Reddit -> "Reddit"
        }
}

/**
 * Type of content in the bookmark
 */
enum class ContentType {
    Text, // Text-only post
    Image, // Post with image(s)
    Video, // Post with video
    Link, // Post with external link
    Thread, // Twitter thread
    ;

    fun iconDescription(): String =
        when (this) {
            Text -> "Text post"
            Image -> "Image post"
            Video -> "Video post"
            Link -> "Link post"
            Thread -> "Thread"
        }
}

/**
 * Helper function to format relative timestamps
 */
fun Long.toRelativeTime(): String {
    if (this == Bookmark.UNKNOWN_TIME) return "_"
    val now = System.currentTimeMillis()
    val diff = now - this

    return when {
        diff < 60_000 -> "just now"
        diff < 3600_000 -> "${diff / 60_000}m ago"
        diff < 86400_000 -> "${diff / 3600_000}h ago"
        diff < 604800_000 -> "${diff / 86400_000}d ago"
        diff < 2592000_000 -> "${diff / 604800_000}w ago"
        else -> "${diff / 2592000_000}mo ago"
    }
}
