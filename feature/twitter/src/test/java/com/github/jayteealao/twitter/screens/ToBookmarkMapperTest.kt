package com.github.jayteealao.twitter.screens

import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkTextLink
import com.github.jayteealao.crumbs.models.ContentType
import com.github.jayteealao.crumbs.models.toRelativeTime
import com.github.jayteealao.twitter.models.QuotedTweetData
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TweetMediaEntity
import com.github.jayteealao.twitter.models.TweetReferencedTweets
import com.github.jayteealao.twitter.models.TweetTextEntityAnnotation
import com.github.jayteealao.twitter.models.TwitterUserEntity
import com.github.jayteealao.twitter.models.Variant
import com.github.jayteealao.twitter.util.parseTweetTimestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the [toBookmark] timestamp-selection contract
 * (server `retrievedAt` → tweet `createdAt` → [Bookmark.UNKNOWN_TIME] sentinel)
 * and the multi-photo media mapping (all photo URLs → `imageUrls`, first → `imageUrl`).
 */
class ToBookmarkMapperTest {
    private fun photo(
        key: String,
        url: String?,
    ) = TweetMediaEntity(
        mediaKey = key,
        type = "photo",
        url = url,
        durationMs = 0,
        height = 0,
        width = 0,
        previewImageUrl = null,
        altText = null,
        tweetId = "t1",
    )

    private fun video(
        key: String,
        type: String = "video",
        url: String? = null,
        previewImageUrl: String? = "https://img/poster.jpg",
        variants: List<Variant>? = null,
    ) = TweetMediaEntity(
        mediaKey = key,
        type = type,
        url = url,
        durationMs = 30000,
        height = 720,
        width = 1280,
        previewImageUrl = previewImageUrl,
        altText = null,
        tweetId = "t1",
        videoVariants = variants,
    )

    private fun urls(
        expandedUrl: String?,
        displayUrl: String? = null,
        title: String? = null,
        description: String? = null,
        imageUrl: String? = null,
    ) = TweetTextEntityAnnotation(
        id = null,
        start = 0,
        end = 0,
        product = null,
        status = null,
        tag = null,
        title = title,
        description = description,
        imageUrl = imageUrl,
        url = "https://t.co/x",
        expandedUrl = expandedUrl,
        displayUrl = displayUrl,
        unwoundUrl = null,
        mediaKey = null,
        normalizedText = null,
        tweetId = "t1",
        type = "urls",
    )

    private fun quotedRef(
        id: String,
        type: String = "quoted",
        parent: String = "t1",
    ) = TweetReferencedTweets(type = type, id = id, tweetId = parent)

    private fun quotedBody(
        id: String = "q1",
        text: String = "the quoted body",
        withAuthor: Boolean = true,
    ) = QuotedTweetData(
        tweet =
            TweetEntity(
                id = id,
                text = text,
                createdAt = "2026-05-01T00:00:00.000Z",
                authorId = "qu1",
                conversationId = id,
                inReplyToUserId = null,
                lang = "en",
                referenced = true,
            ),
        author =
            if (withAuthor) {
                TwitterUserEntity(
                    id = "qu1",
                    name = "Quoted Author",
                    username = "quoted_author",
                    profileImageUrl = null,
                    verified = false,
                    verifiedType = null,
                    description = null,
                    mentionedIn = null,
                )
            } else {
                null
            },
    )

    private fun tweetData(
        text: String = "hello world",
        createdAt: String = "2026-05-13T12:22:37.000Z",
        retrievedAt: Long? = null,
        media: List<TweetMediaEntity> = emptyList(),
        textAnnotations: List<TweetTextEntityAnnotation> = emptyList(),
        referencedTweets: List<TweetReferencedTweets> = emptyList(),
        quotedTweets: List<QuotedTweetData> = emptyList(),
        conversationId: String = "t1",
        threadCount: Int = 1,
    ): TweetData =
        TweetData(
            tweet =
                TweetEntity(
                    id = "t1",
                    text = text,
                    createdAt = createdAt,
                    authorId = "u1",
                    conversationId = conversationId,
                    inReplyToUserId = null,
                    lang = "en",
                    retrievedAt = retrievedAt,
                ),
            user =
                TwitterUserEntity(
                    id = "u1",
                    name = "Tester",
                    username = "tester",
                    profileImageUrl = null,
                    verified = false,
                    verifiedType = null,
                    description = null,
                    mentionedIn = null,
                ),
            publicMetrics = null,
            media = media,
            includes = emptyList(),
            tweetTextAnnotation = textAnnotations,
            referencedTweets = referencedTweets,
            quotedTweets = quotedTweets,
            threadCount = threadCount,
        )

    @Test
    fun isThread_true_whenAnotherBookmarkedTweetSharesConversation() {
        val bookmark = tweetData(threadCount = 2).toBookmark()
        assertTrue(bookmark.isThread)
        assertEquals(2, bookmark.threadCount)
    }

    @Test
    fun isThread_true_whenConversationDiffersFromId_countStaysOne() {
        val bookmark = tweetData(conversationId = "root-1").toBookmark()
        assertTrue(bookmark.isThread)
        assertEquals(1, bookmark.threadCount)
    }

    @Test
    fun isThread_false_forPlainTweet() {
        val bookmark = tweetData().toBookmark()
        assertFalse(bookmark.isThread)
        assertEquals(1, bookmark.threadCount)
    }

    @Test
    fun threadCount_passesThrough() {
        assertEquals(7, tweetData(threadCount = 7).toBookmark().threadCount)
    }

    @Test
    fun usesServerRetrievedAtWhenPresent() {
        val saved =
            tweetData(
                createdAt = "2020-09-16T17:51:39.000Z",
                retrievedAt = 1_700_000_000_000L,
            ).toBookmark().savedAt
        assertEquals(1_700_000_000_000L, saved)
    }

    @Test
    fun fallsBackToCreatedAtWhenRetrievedAtNull() {
        val expected = parseTweetTimestamp("2020-09-16T17:51:39.000Z")
        val saved =
            tweetData(
                createdAt = "2020-09-16T17:51:39.000Z",
                retrievedAt = null,
            ).toBookmark().savedAt
        assertEquals(expected, saved)
    }

    @Test
    fun parsesLegacyV1_1CreatedAtFallback() {
        val expected = parseTweetTimestamp("Wed Sep 16 17:51:39 +0000 2020")
        val saved =
            tweetData(
                createdAt = "Wed Sep 16 17:51:39 +0000 2020",
                retrievedAt = null,
            ).toBookmark().savedAt
        assertEquals(expected, saved)
    }

    @Test
    fun unparseableCreatedAtAndNoRetrievedAt_yieldsUnknownTimeSentinelAndUnderscoreLabel() {
        val bookmark = tweetData(createdAt = "not a date", retrievedAt = null).toBookmark()
        assertEquals(Bookmark.UNKNOWN_TIME, bookmark.savedAt)
        assertEquals("_", bookmark.savedAt.toRelativeTime())
    }

    @Test
    fun allPhotoUrlsMapToImageUrlsInOrder_andImageUrlIsTheFirst() {
        val bookmark =
            tweetData(
                media =
                    listOf(
                        photo("k1", "https://img/1.jpg"),
                        photo("k2", "https://img/2.jpg"),
                        photo("k3", "https://img/3.jpg"),
                    ),
            ).toBookmark()
        assertEquals(
            listOf("https://img/1.jpg", "https://img/2.jpg", "https://img/3.jpg"),
            bookmark.imageUrls,
        )
        assertEquals("https://img/1.jpg", bookmark.imageUrl)
        assertEquals(ContentType.Image, bookmark.contentType)
    }

    @Test
    fun photosWithNullUrlAreSkippedFromImageUrls() {
        val bookmark =
            tweetData(
                media =
                    listOf(
                        photo("k1", "https://img/1.jpg"),
                        photo("k2", null),
                        photo("k3", "https://img/3.jpg"),
                    ),
            ).toBookmark()
        assertEquals(listOf("https://img/1.jpg", "https://img/3.jpg"), bookmark.imageUrls)
        assertEquals("https://img/1.jpg", bookmark.imageUrl)
    }

    @Test
    fun noPhotosYieldsEmptyImageUrlsAndNullImageUrl() {
        val bookmark = tweetData(media = emptyList()).toBookmark()
        assertTrue(bookmark.imageUrls.isEmpty())
        assertNull(bookmark.imageUrl)
    }

    @Test
    fun videoMediaMapsToVideoContentTypeWithVariantsThumbnailAndHlsBestUrl() {
        val bookmark =
            tweetData(
                media =
                    listOf(
                        video(
                            "vk1",
                            variants =
                                listOf(
                                    Variant(bitRate = 0, contentType = "application/x-mpegURL", url = "https://v/master.m3u8"),
                                    Variant(bitRate = 832000, contentType = "video/mp4", url = "https://v/480.mp4"),
                                    Variant(bitRate = 2176000, contentType = "video/mp4", url = "https://v/720.mp4"),
                                ),
                        ),
                    ),
            ).toBookmark()
        assertEquals(ContentType.Video, bookmark.contentType)
        assertEquals("https://img/poster.jpg", bookmark.videoThumbnailUrl)
        assertEquals(3, bookmark.videoVariants.size)
        // HLS is preferred for the back-compat single videoUrl.
        assertEquals("https://v/master.m3u8", bookmark.videoUrl)
    }

    @Test
    fun animatedGifMapsToVideoContentType() {
        val bookmark =
            tweetData(
                media =
                    listOf(
                        video(
                            "gk1",
                            type = "animated_gif",
                            variants = listOf(Variant(bitRate = 0, contentType = "video/mp4", url = "https://v/gif.mp4")),
                        ),
                    ),
            ).toBookmark()
        assertEquals(ContentType.Video, bookmark.contentType)
        assertEquals("https://v/gif.mp4", bookmark.videoUrl)
    }

    @Test
    fun legacyVideoWithNoVariantsFallsBackToFlatUrlAndEmptyVariants() {
        val bookmark =
            tweetData(
                media = listOf(video("vk2", url = "https://v/legacy.mp4", variants = null)),
            ).toBookmark()
        assertEquals(ContentType.Video, bookmark.contentType)
        assertTrue(bookmark.videoVariants.isEmpty())
        assertEquals("https://v/legacy.mp4", bookmark.videoUrl)
        assertEquals("https://img/poster.jpg", bookmark.videoThumbnailUrl)
    }

    @Test
    fun noVideoYieldsEmptyVideoVariantsAndNullVideoFields() {
        val bookmark = tweetData(media = emptyList()).toBookmark()
        assertTrue(bookmark.videoVariants.isEmpty())
        assertNull(bookmark.videoUrl)
        assertNull(bookmark.videoThumbnailUrl)
    }

    @Test
    fun externalUrlEntityMapsToLinkContentTypeWithPreviewFields() {
        val bookmark =
            tweetData(
                text = "great read https://t.co/x",
                textAnnotations =
                    listOf(
                        urls(
                            expandedUrl = "https://example.com/article",
                            displayUrl = "example.com/article",
                            title = "Brutalist Web Design",
                            description = "A guide.",
                            imageUrl = "https://cdn.example.com/og.jpg",
                        ),
                    ),
            ).toBookmark()
        assertEquals(ContentType.Link, bookmark.contentType)
        assertEquals("https://example.com/article", bookmark.linkUrl)
        assertEquals("example.com/article", bookmark.linkDisplayUrl)
        assertEquals("Brutalist Web Design", bookmark.linkTitle)
        assertEquals("A guide.", bookmark.linkDescription)
        assertEquals("https://cdn.example.com/og.jpg", bookmark.linkImageUrl)
    }

    @Test
    fun internalXComUrlIsNotTreatedAsAnExternalLink() {
        val bookmark =
            tweetData(
                text = "quote tweet https://t.co/x",
                textAnnotations = listOf(urls(expandedUrl = "https://x.com/user/status/123")),
            ).toBookmark()
        assertEquals(ContentType.Text, bookmark.contentType)
        assertNull(bookmark.linkUrl)
    }

    @Test
    fun displayUrlFallsBackToExpandedHostWhenAbsent() {
        val bookmark =
            tweetData(
                textAnnotations = listOf(urls(expandedUrl = "https://www.example.com/path/to/article")),
            ).toBookmark()
        assertEquals(ContentType.Link, bookmark.contentType)
        // www. is stripped; host only.
        assertEquals("example.com", bookmark.linkDisplayUrl)
    }

    @Test
    fun mediaPrecedenceWinsOverLink_photoPlusLinkIsImage() {
        val bookmark =
            tweetData(
                text = "photo + link https://t.co/x",
                media = listOf(photo("k1", "https://img/1.jpg")),
                textAnnotations = listOf(urls(expandedUrl = "https://example.com/article")),
            ).toBookmark()
        assertEquals(ContentType.Image, bookmark.contentType)
        // Link fields are still populated, but the card renders the image band (precedence).
        assertEquals("https://example.com/article", bookmark.linkUrl)
    }

    @Test
    fun noUrlAnnotationYieldsNullLinkFieldsAndTextType() {
        val bookmark = tweetData(text = "plain text, no link").toBookmark()
        assertEquals(ContentType.Text, bookmark.contentType)
        assertNull(bookmark.linkUrl)
        assertNull(bookmark.linkDisplayUrl)
        assertNull(bookmark.linkTitle)
        assertNull(bookmark.linkImageUrl)
    }

    @Test
    fun quotedBodyPresentMapsToQuotedFieldsAndHandlePermalink() {
        val bookmark =
            tweetData(
                referencedTweets = listOf(quotedRef("q1")),
                quotedTweets = listOf(quotedBody(id = "q1")),
            ).toBookmark()
        assertEquals("q1", bookmark.quotedTweetId)
        assertEquals("the quoted body", bookmark.quotedText)
        assertEquals("Quoted Author", bookmark.quotedAuthorName)
        assertEquals("@quoted_author", bookmark.quotedAuthorHandle)
        assertEquals("https://twitter.com/quoted_author/status/q1", bookmark.quotedTweetUrl)
    }

    @Test
    fun quotedReferenceWithNoBodyIsUnavailableWithHandlelessPermalink() {
        val bookmark =
            tweetData(
                referencedTweets = listOf(quotedRef("q2")),
                quotedTweets = emptyList(),
            ).toBookmark()
        // quotedTweetId set + quotedText null is the "unavailable" signal the card reads.
        assertEquals("q2", bookmark.quotedTweetId)
        assertNull(bookmark.quotedText)
        assertNull(bookmark.quotedAuthorName)
        assertNull(bookmark.quotedAuthorHandle)
        assertEquals("https://x.com/i/status/q2", bookmark.quotedTweetUrl)
    }

    @Test
    fun quotedBodyWithMissingAuthorFallsBackToHandlelessPermalink() {
        val bookmark =
            tweetData(
                referencedTweets = listOf(quotedRef("q3")),
                quotedTweets = listOf(quotedBody(id = "q3", withAuthor = false)),
            ).toBookmark()
        assertEquals("q3", bookmark.quotedTweetId)
        assertEquals("the quoted body", bookmark.quotedText)
        assertNull(bookmark.quotedAuthorName)
        assertNull(bookmark.quotedAuthorHandle)
        assertEquals("https://x.com/i/status/q3", bookmark.quotedTweetUrl)
    }

    @Test
    fun repliedToOrRetweetedReferenceYieldsNoQuoteFields() {
        val bookmark =
            tweetData(
                referencedTweets = listOf(quotedRef("r1", type = "replied_to")),
            ).toBookmark()
        assertNull(bookmark.quotedTweetId)
        assertNull(bookmark.quotedText)
    }

    @Test
    fun noReferenceYieldsNullQuoteFields() {
        val bookmark = tweetData().toBookmark()
        assertNull(bookmark.quotedTweetId)
        assertNull(bookmark.quotedText)
        assertNull(bookmark.quotedAuthorName)
        assertNull(bookmark.quotedAuthorHandle)
        assertNull(bookmark.quotedTweetUrl)
    }

    // ── textLinks tests ──────────────────────────────────────────────────────

    private fun urlAnnotation(
        start: Int,
        end: Int,
        expandedUrl: String,
        displayUrl: String,
        title: String? = null,
        description: String? = null,
        imageUrl: String? = null,
    ) = TweetTextEntityAnnotation(
        id = null,
        start = start,
        end = end,
        product = null,
        status = null,
        tag = null,
        title = title,
        description = description,
        imageUrl = imageUrl,
        url = "https://t.co/x",
        expandedUrl = expandedUrl,
        displayUrl = displayUrl,
        unwoundUrl = null,
        mediaKey = null,
        normalizedText = null,
        tweetId = "t1",
        type = "urls",
    )

    @Test
    fun multiUrlTweet_populatesTextLinksWithCorrectOffsetsAndUrls() {
        // "Check out https://t.co/aaa and https://t.co/bbb for more info."
        // first link @11..34, second link @39..62 (contrived offsets)
        val bookmark =
            tweetData(
                text = "Check out https://t.co/aaa and https://t.co/bbb for more info.",
                textAnnotations =
                    listOf(
                        urlAnnotation(10, 33, "https://example.com/article", "example.com/article"),
                        urlAnnotation(38, 61, "https://other.org/page", "other.org/page"),
                    ),
            ).toBookmark()
        assertEquals(2, bookmark.textLinks.size)
        assertEquals(BookmarkTextLink(10, 33, "example.com/article", "https://example.com/article"), bookmark.textLinks[0])
        assertEquals(BookmarkTextLink(38, 61, "other.org/page", "https://other.org/page"), bookmark.textLinks[1])
    }

    @Test
    fun noUrlAnnotations_yieldsEmptyTextLinks() {
        val bookmark = tweetData(text = "plain text with no links").toBookmark()
        assertTrue(bookmark.textLinks.isEmpty())
    }

    @Test
    fun singleExternalLinkAnnotation_populatesTextLinksAndLinkUrlBoth() {
        // The same external URL entity populates BOTH linkUrl/linkDisplayUrl (preview card)
        // AND textLinks (inline body span) — they are complementary, not exclusive.
        val bookmark =
            tweetData(
                text = "Read this: https://t.co/xyz",
                textAnnotations =
                    listOf(
                        urlAnnotation(
                            start = 11,
                            end = 26,
                            expandedUrl = "https://example.com/article",
                            displayUrl = "example.com/article",
                            title = "Article Title",
                            description = "Article description",
                        ),
                    ),
            ).toBookmark()
        // Preview card fields populated
        assertEquals("https://example.com/article", bookmark.linkUrl)
        assertEquals("example.com/article", bookmark.linkDisplayUrl)
        assertEquals("Article Title", bookmark.linkTitle)
        // textLinks also populated for the inline body span
        assertEquals(1, bookmark.textLinks.size)
        assertEquals("example.com/article", bookmark.textLinks[0].displayUrl)
        assertEquals("https://example.com/article", bookmark.textLinks[0].expandedUrl)
    }
}
