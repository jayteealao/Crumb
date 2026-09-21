package com.github.jayteealao.crumbs.designsystem.components

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.intercept.Interceptor
import coil.test.FakeImageLoaderEngine
import com.github.jayteealao.crumbs.designsystem.TestCrumbsTheme
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.crumbs.models.ContentType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Roborazzi screenshot tests for CrumbsBookmarkCard variants.
 */
@OptIn(ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CardComponentsTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    // Deterministic Coil fake: every image request resolves to a solid mid-gray
    // drawable synchronously, so the single-image / 2×2 grid / "+N" goldens render
    // a stable, network-free bitmap instead of the accent loading placeholder.
    @Before
    fun installFakeImageLoader() {
        val engine =
            FakeImageLoaderEngine
                .Builder()
                .default(ColorDrawable(Color.rgb(0x88, 0x88, 0x88)))
                .build()
        val imageLoader =
            ImageLoader
                .Builder(ApplicationProvider.getApplicationContext())
                .components { add(engine) }
                .build()
        Coil.setImageLoader(imageLoader)
    }

    @After
    fun resetImageLoader() {
        Coil.reset()
    }

    // Sample bookmark data
    private val twitterTextBookmark =
        Bookmark(
            id = "1",
            source = BookmarkSource.Twitter,
            author = "@designpatterns",
            title = "Understanding SOLID Principles",
            previewText =
                "Let me explain the five SOLID principles that every developer should know. " +
                    "These fundamental concepts will help you write better, more maintainable code.",
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 3600000,
            tags = listOf("programming", "design"),
            sourceUrl = "https://twitter.com/i/web/status/123",
        )

    private val twitterThreadBookmark =
        Bookmark(
            id = "2",
            source = BookmarkSource.Twitter,
            author = "@architectpatterns",
            title = "Clean Architecture Thread",
            previewText =
                "1/ Let's talk about Clean Architecture and why it matters for modern Android development. " +
                    "This is going to be a detailed thread...",
            contentType = ContentType.Thread,
            savedAt = System.currentTimeMillis() - 86400000,
            tags = listOf("architecture", "android"),
            isThread = true,
            threadCount = 12,
            sourceUrl = "https://twitter.com/i/web/status/124",
        )

    private val redditPostBookmark =
        Bookmark(
            id = "3",
            source = BookmarkSource.Reddit,
            author = "u/androiddev",
            title = "Tips for optimizing RecyclerView performance",
            previewText =
                "Here are some lesser-known tips for getting better performance out of RecyclerView. " +
                    "These helped me reduce jank significantly in my production app.",
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 172800000,
            tags = listOf("android", "performance"),
            sourceUrl = "https://reddit.com/r/androiddev/comments/abc123",
        )

    private val deletedBookmark =
        Bookmark(
            id = "4",
            source = BookmarkSource.Twitter,
            author = "@deleteduser",
            title = "This tweet has been deleted",
            previewText = "This content is no longer available.",
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 604800000,
            isDeleted = true,
            sourceUrl = "https://twitter.com/i/web/status/125",
        )

    private val singleImageBookmark =
        Bookmark(
            id = "img-1",
            source = BookmarkSource.Twitter,
            author = "@photographer",
            title = "Single photo bookmark",
            previewText = "One image renders in the 16:7 media band.",
            imageUrl = "https://img/single.jpg",
            imageUrls = listOf("https://img/single.jpg"),
            contentType = ContentType.Image,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/200",
        )

    private val twoImageBookmark =
        Bookmark(
            id = "img-2",
            source = BookmarkSource.Twitter,
            author = "@gallery",
            title = "Two photo bookmark",
            previewText = "Two images render as a single grid row.",
            imageUrl = "https://img/1.jpg",
            imageUrls = listOf("https://img/1.jpg", "https://img/2.jpg"),
            contentType = ContentType.Image,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/201",
        )

    private val fourImageBookmark =
        Bookmark(
            id = "img-4",
            source = BookmarkSource.Twitter,
            author = "@gallery",
            title = "Four photo bookmark",
            previewText = "Four images render as a 2×2 grid.",
            imageUrl = "https://img/1.jpg",
            imageUrls =
                listOf(
                    "https://img/1.jpg",
                    "https://img/2.jpg",
                    "https://img/3.jpg",
                    "https://img/4.jpg",
                ),
            contentType = ContentType.Image,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/202",
        )

    private val overflowImageBookmark =
        Bookmark(
            id = "img-6",
            source = BookmarkSource.Twitter,
            author = "@gallery",
            title = "Six photo bookmark",
            previewText = "More than four images collapse to a +N scrim on the 4th tile.",
            imageUrl = "https://img/1.jpg",
            imageUrls =
                listOf(
                    "https://img/1.jpg",
                    "https://img/2.jpg",
                    "https://img/3.jpg",
                    "https://img/4.jpg",
                    "https://img/5.jpg",
                    "https://img/6.jpg",
                ),
            contentType = ContentType.Image,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/203",
        )

    private val videoBookmark =
        Bookmark(
            id = "vid-1",
            source = BookmarkSource.Twitter,
            author = "@filmmaker",
            title = "Video bookmark",
            previewText = "A tweet with inline video plays on tap in the 16:7 band.",
            contentType = ContentType.Video,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/204",
            videoThumbnailUrl = "https://img/poster.jpg",
        )

    private val linkPreviewBookmark =
        Bookmark(
            id = "link-1",
            source = BookmarkSource.Twitter,
            author = "@reader",
            title = "Worth a read on brutalist design",
            previewText = "Sharing this great piece on raw, honest web interfaces.",
            contentType = ContentType.Link,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/205",
            linkUrl = "https://brutalist-web.design/",
            linkDisplayUrl = "brutalist-web.design",
            linkTitle = "Guidelines for Brutalist Web Design",
            linkDescription = "Raw content, honest materials, and a focus on the reader over decoration.",
            linkImageUrl = "https://img/og.jpg",
        )

    private val linkPreviewUrlOnlyBookmark =
        Bookmark(
            id = "link-2",
            source = BookmarkSource.Twitter,
            author = "@reader",
            title = "A link with no preview metadata",
            previewText = "When OG fetch yields nothing, the card degrades to a URL-only chip.",
            contentType = ContentType.Link,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/206",
            linkUrl = "https://example.com/article",
            linkDisplayUrl = "example.com/article",
        )

    private val quotedTweetBookmark =
        Bookmark(
            id = "quote-1",
            source = BookmarkSource.Twitter,
            author = "@commenter",
            title = "Adding my take on this",
            previewText = "This thread completely reframed how I think about it.",
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/207",
            quotedTweetId = "999",
            quotedText = "The original insight everyone keeps quoting: simplicity scales, cleverness doesn't.",
            quotedAuthorName = "Original Author",
            quotedAuthorHandle = "@original",
            quotedTweetUrl = "https://twitter.com/original/status/999",
        )

    private val quotedTweetUnavailableBookmark =
        Bookmark(
            id = "quote-2",
            source = BookmarkSource.Twitter,
            author = "@commenter",
            title = "Quoting a since-deleted tweet",
            previewText = "The quoted tweet is gone, so the sub-card shows the placeholder.",
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 3600000,
            sourceUrl = "https://twitter.com/i/web/status/208",
            quotedTweetId = "404",
            quotedTweetUrl = "https://x.com/i/status/404",
        )

    // Lays out to well over 5 lines at bodyMono 12.sp on the default test width,
    // so the golden shows the 5-line clamp and the ellipsis on line 5.
    private val twitterLongTextBookmark =
        twitterTextBookmark.copy(
            id = "31",
            previewText =
                "Long-form tweet. The card shows the first five lines of the preview and " +
                    "ends the fifth line with an ellipsis. The rest of the tweet is read on " +
                    "the detail screen, not on the card. Mono type, ink strokes, no Material " +
                    "ripple. The index strip above still carries the source, the author, and " +
                    "the relative age. Nothing else on the card moves when the preview grows " +
                    "from three lines to five, and the footer keeps its dashed divider.",
        )

    private val twitterPendingDeleteLongTextBookmark =
        twitterLongTextBookmark.copy(
            id = "32",
            pendingDelete = true,
        )

    // CrumbsBookmarkCard Tests

    @Test
    fun bookmarkCard_twitterText_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(
                    bookmark = twitterTextBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterText_light.png")
    }

    @Test
    fun bookmarkCard_twitterText_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(
                    bookmark = twitterTextBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterText_dark.png")
    }

    @Test
    fun bookmarkCard_twitterThread_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(
                    bookmark = twitterThreadBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterThread_light.png")
    }

    @Test
    fun bookmarkCard_redditPost_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(
                    bookmark = redditPostBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_redditPost_light.png")
    }

    @Test
    fun bookmarkCard_deleted_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(
                    bookmark = deletedBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_deleted_light.png")
    }

    // Pins the index strip rendering a real, > 3-digit DB number (rowid) instead of the
    // default "000" — the value is passed pre-formatted through indexOverride, exactly as
    // the Twitter feed call site does (`"%03d".format(bookmark.dbNumber)`).
    @Test
    fun bookmarkCard_largeDbNumber_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(
                    bookmark = twitterTextBookmark.copy(dbNumber = 1234L),
                    onCardClick = {},
                    indexOverride = "%03d".format(1234L),
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_largeDbNumber_light.png")
    }

    // Image media goldens — the fake Coil loader renders every photo as a solid
    // gray tile so layout (16:7 band, 2×2 grid, "+N" overflow scrim) is the subject.

    @Test
    fun bookmarkCard_singleImage_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = singleImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_singleImage_light.png")
    }

    @Test
    fun bookmarkCard_twoImageGrid_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twoImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twoImageGrid_light.png")
    }

    @Test
    fun bookmarkCard_fourImageGrid_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = fourImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_fourImageGrid_light.png")
    }

    @Test
    fun bookmarkCard_overflowImageGrid_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = overflowImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_overflowImageGrid_light.png")
    }

    // Video poster golden: with no player attached the 16:7 band shows the Coil poster
    // (solid gray via the fake) under the brutalist "[ PLAY ]" badge + "[ FULL ]" expand
    // affordance. The playing surface itself is not goldennable (poster state only).
    @Test
    fun bookmarkCard_videoPoster_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = videoBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_videoPoster_light.png")
    }

    // Link preview goldens — the fake Coil loader renders the OG image as a solid
    // gray band so the brutalist panel layout (ink border, title, description,
    // accent domain) is the subject.

    @Test
    fun bookmarkCard_linkPreview_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = linkPreviewBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_linkPreview_light.png")
    }

    // URL-only fallback: no OG metadata, so the panel shows the domain as the title
    // and the accent domain line, with no image band.
    @Test
    fun bookmarkCard_linkPreviewUrlOnly_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = linkPreviewUrlOnlyBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_linkPreviewUrlOnly_light.png")
    }

    // Quoted-tweet goldens — the brutalist quoted sub-card renders after the media
    // slot (orthogonal to contentType). Available state shows the author line + body;
    // the unavailable state shows the placeholder line.

    @Test
    fun bookmarkCard_quotedTweet_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = quotedTweetBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_quotedTweet_light.png")
    }

    @Test
    fun bookmarkCard_quotedTweetUnavailable_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = quotedTweetUnavailableBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_quotedTweetUnavailable_light.png")
    }

    // Accent (#FF5A1F) loading placeholder. The class-level fake loader settles
    // synchronously (which clears the placeholder), so this test installs a loader
    // whose request never completes: AsyncImage stays in the loading state, leaving
    // CrumbsCardMediaImage's accent Box visible in the 16:7 band at capture time.
    // The interceptor parks on awaitCancellation() (it is not a busy loop), so
    // `settled` never flips and waitForIdle still returns a laid-out frame.
    @Test
    fun bookmarkCard_imageLoadingPlaceholder_light() {
        val hangingLoader =
            ImageLoader
                .Builder(ApplicationProvider.getApplicationContext())
                .components { add(Interceptor { awaitCancellation() }) }
                .build()
        Coil.setImageLoader(hangingLoader)

        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = singleImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_imageLoadingPlaceholder_light.png")
    }

    // Dark-theme siblings — one per light-only state above, so every card state
    // carries a golden in both themes.

    @Test
    fun bookmarkCard_twitterThread_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(
                    bookmark = twitterThreadBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterThread_dark.png")
    }

    @Test
    fun bookmarkCard_redditPost_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(
                    bookmark = redditPostBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_redditPost_dark.png")
    }

    @Test
    fun bookmarkCard_deleted_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(
                    bookmark = deletedBookmark,
                    onCardClick = {},
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_deleted_dark.png")
    }

    @Test
    fun bookmarkCard_largeDbNumber_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(
                    bookmark = twitterTextBookmark.copy(dbNumber = 1234L),
                    onCardClick = {},
                    indexOverride = "%03d".format(1234L),
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_largeDbNumber_dark.png")
    }

    @Test
    fun bookmarkCard_singleImage_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = singleImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_singleImage_dark.png")
    }

    @Test
    fun bookmarkCard_twoImageGrid_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = twoImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twoImageGrid_dark.png")
    }

    @Test
    fun bookmarkCard_fourImageGrid_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = fourImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_fourImageGrid_dark.png")
    }

    @Test
    fun bookmarkCard_overflowImageGrid_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = overflowImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_overflowImageGrid_dark.png")
    }

    @Test
    fun bookmarkCard_videoPoster_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = videoBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_videoPoster_dark.png")
    }

    @Test
    fun bookmarkCard_linkPreview_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = linkPreviewBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_linkPreview_dark.png")
    }

    @Test
    fun bookmarkCard_linkPreviewUrlOnly_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = linkPreviewUrlOnlyBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_linkPreviewUrlOnly_dark.png")
    }

    @Test
    fun bookmarkCard_quotedTweet_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = quotedTweetBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_quotedTweet_dark.png")
    }

    @Test
    fun bookmarkCard_quotedTweetUnavailable_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = quotedTweetUnavailableBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_quotedTweetUnavailable_dark.png")
    }

    @Test
    fun bookmarkCard_imageLoadingPlaceholder_dark() {
        val hangingLoader =
            ImageLoader
                .Builder(ApplicationProvider.getApplicationContext())
                .components { add(Interceptor { awaitCancellation() }) }
                .build()
        Coil.setImageLoader(hangingLoader)

        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = singleImageBookmark, onCardClick = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_imageLoadingPlaceholder_dark.png")
    }

    // Round 5 — Twitter cards carry no title row and clamp the preview at 5 lines;
    // the pending-delete strike moves to the body, one line per laid-out line.

    @Test
    fun bookmarkCard_twitterLongText_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterLongTextBookmark, onCardClick = {})
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterLongText_light.png")
    }

    @Test
    fun bookmarkCard_twitterLongText_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = twitterLongTextBookmark, onCardClick = {})
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterLongText_dark.png")
    }

    @Test
    fun bookmarkCard_twitterPendingDeleteLongText_light() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterPendingDeleteLongTextBookmark, onCardClick = {})
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterPendingDeleteLongText_light.png")
    }

    @Test
    fun bookmarkCard_twitterPendingDeleteLongText_dark() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = true) {
                CrumbsBookmarkCard(bookmark = twitterPendingDeleteLongTextBookmark, onCardClick = {})
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/CrumbsBookmarkCard_twitterPendingDeleteLongText_dark.png")
    }

    @Test
    fun twitterCard_hasNoTitleRow_andBodyCarriesBodyTag() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterTextBookmark, onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("card-title").assertDoesNotExist()
        composeTestRule.onNodeWithTag("card-body-text").assertIsDisplayed()
    }

    @Test
    fun redditCard_keepsTitleRow() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = redditPostBookmark, onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("card-title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("card-body-text").assertIsDisplayed()
    }

    @Test
    fun twitterPendingCard_carriesStrikethroughTagOnBody() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterPendingDeleteLongTextBookmark, onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("bookmark-card-strikethrough").assertIsDisplayed()
        composeTestRule.onNodeWithTag("card-body-text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("card-title").assertDoesNotExist()
    }

    @Test
    fun twitterThread_rendersOthersCount() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterThreadBookmark, onCardClick = {})
            }
        }

        // threadCount counts the conversation's bookmarked tweets including this one (12).
        composeTestRule.onNodeWithTag("card-thread-more").assertTextEquals("↳ + 11 MORE")
    }

    @Test
    fun twitterThread_twoTweets_rendersOneMore() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterThreadBookmark.copy(threadCount = 2), onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("card-thread-more").assertTextEquals("↳ + 1 MORE")
    }

    @Test
    fun twitterThread_loneReply_rendersZeroMore() {
        // A reply whose conversation holds no other bookmarked tweet is still a thread
        // (conversation id differs from the tweet id) with threadCount = 1, so the
        // continuation block renders and reads "+ 0 MORE".
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterThreadBookmark.copy(threadCount = 1), onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("card-thread-more").assertIsDisplayed()
        composeTestRule.onNodeWithTag("card-thread-more").assertTextEquals("↳ + 0 MORE")
    }

    @Test
    fun twitterThread_expanded_hidesContinuation() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = twitterThreadBookmark, onCardClick = {}, isExpanded = true)
            }
        }

        composeTestRule.onNodeWithTag("card-thread-more").assertDoesNotExist()
        composeTestRule.onNodeWithTag("card-body-text").assertIsDisplayed()
    }

    @Test
    fun redditPost_hasNoContinuation() {
        composeTestRule.setContent {
            TestCrumbsTheme(darkTheme = false) {
                CrumbsBookmarkCard(bookmark = redditPostBookmark, onCardClick = {})
            }
        }

        composeTestRule.onNodeWithTag("card-thread-more").assertDoesNotExist()
    }
}
