package com.github.jayteealao.crumbs.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.reddit.models.RedditPostData
import com.github.jayteealao.reddit.models.RedditPostEntity
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TweetMediaEntity
import com.github.jayteealao.twitter.models.TweetPublicMetrics
import com.github.jayteealao.twitter.models.TwitterUserEntity
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class AllBookmarksScreenTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val options =
        RoborazziOptions(
            compareOptions =
                RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.01f),
                ),
        )

    @Test
    fun allBookmarksScreen_empty_light() {
        composeTestRule.setContent {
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
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/AllBookmarksScreen_empty_light.png", options)
    }

    @Test
    fun allBookmarksScreen_empty_dark() {
        composeTestRule.setContent {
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
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/AllBookmarksScreen_empty_dark.png", options)
    }

    // AC line 69 — empty-state CTA invokes the connect-account callback.
    @Test
    fun emptyState_connectAccountCta_invokesCallback() {
        var fired = false
        composeTestRule.setContent {
            CrumbsTheme {
                AllBookmarksScreen(
                    uiState = AllBookmarksUiState(),
                    twitterItems = null,
                    redditItems = null,
                    onCardClick = {},
                    onLongPress = { _, _ -> },
                    onConnectAccountClick = { fired = true },
                    onLoadTags = {},
                    onLoadTwitterTags = {},
                    onLoadRedditTags = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("empty-state-cta").performClick()
        assertTrue(fired)
    }

    // -----------------------------------------------------------------------
    // Populated Twitter section — index parity and media wiring with the Twitter tab.
    // The fixture is a video tweet with a poster and no synced stream variants (the
    // legacy shape), rowid 247, rendered through PagingData.from on the real
    // collectAsLazyPagingItems path.
    // -----------------------------------------------------------------------

    private fun tweetEntity(id: String) =
        TweetEntity(
            id = id,
            text = "Tweet text for $id",
            createdAt = "2024-01-01T00:00:00.000Z",
            authorId = "user1",
            conversationId = "",
            inReplyToUserId = null,
            lang = "en",
            referenced = false,
            order = 0,
            pendingDelete = false,
        )

    private fun userEntity() =
        TwitterUserEntity(
            id = "user1",
            name = "Test User",
            username = "testuser",
            profileImageUrl = null,
            verified = false,
            verifiedType = null,
            description = null,
            mentionedIn = null,
        )

    private fun legacyVideoTweet(id: String) =
        TweetData(
            tweet = tweetEntity(id),
            user = userEntity(),
            publicMetrics =
                TweetPublicMetrics(
                    retweetCount = 0,
                    replyCount = 0,
                    likeCount = 0,
                    quoteCount = 0,
                    viewCount = 0,
                    tweetId = id,
                ),
            media =
                listOf(
                    TweetMediaEntity(
                        mediaKey = "m1",
                        type = "video",
                        url = null,
                        durationMs = 0,
                        height = 720,
                        width = 1280,
                        previewImageUrl = "https://example.invalid/poster.jpg",
                        altText = null,
                        tweetId = id,
                        videoVariants = null,
                    ),
                ),
            includes = emptyList(),
            tweetTextAnnotation = emptyList(),
            dbRowId = 247,
        )

    private fun setPopulatedTwitterSection(
        onVideoExpand: (Bookmark) -> Unit = {},
        onRequestMediaRefetch: (String) -> Unit = {},
    ) {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                AllBookmarksScreen(
                    uiState = AllBookmarksUiState(twitterConnected = true),
                    twitterItems = flowOf(PagingData.from(listOf(legacyVideoTweet("video-1")))).collectAsLazyPagingItems(),
                    redditItems = null,
                    onCardClick = {},
                    onLongPress = { _, _ -> },
                    onConnectAccountClick = {},
                    onLoadTags = {},
                    onLoadTwitterTags = {},
                    onLoadRedditTags = {},
                    onVideoExpand = onVideoExpand,
                    onRequestMediaRefetch = onRequestMediaRefetch,
                )
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithTag("bookmark-card").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun redditPost(id: String) =
        RedditPostData(
            post =
                RedditPostEntity(
                    id = id,
                    name = "t3_$id",
                    title = "A saved post",
                    selftext = "Body of the saved post.",
                    author = "someone",
                    subreddit = "androiddev",
                    subredditPrefixed = "r/androiddev",
                    createdUtc = 1_700_000_000L,
                    url = "https://reddit.com/r/androiddev/$id",
                    permalink = "/r/androiddev/$id",
                    thumbnail = null,
                    numComments = 3,
                    score = 12,
                    isSelf = true,
                    isVideo = false,
                    domain = "self.androiddev",
                    linkFlairText = null,
                    gilded = 0,
                    over18 = false,
                ),
        )

    // AC-2 / AC-9: a card tap reports the whole Bookmark, so the route can send a Twitter
    // card to the in-app detail and a Reddit card to the system view intent.
    @Test
    fun populatedFeed_tap_reportsBookmarkWithSource() {
        val tapped = mutableListOf<Bookmark>()
        val settled = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                AllBookmarksScreen(
                    uiState = AllBookmarksUiState(twitterConnected = true, redditConnected = true),
                    // Settled load states so no skeleton row sits above the cards and both
                    // sections fit the viewport (a lazy row off screen has no node to click).
                    twitterItems = flowOf(PagingData.from(listOf(legacyVideoTweet("video-1")), settled)).collectAsLazyPagingItems(),
                    redditItems = flowOf(PagingData.from(listOf(redditPost("post-1")), settled)).collectAsLazyPagingItems(),
                    onCardClick = { tapped.add(it) },
                    onLongPress = { _, _ -> },
                    onConnectAccountClick = {},
                    onLoadTags = {},
                    onLoadTwitterTags = {},
                    onLoadRedditTags = {},
                )
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithTag("bookmark-card").fetchSemanticsNodes().size == 2
        }
        composeTestRule.onAllNodesWithTag("bookmark-card")[0].performClick()
        composeTestRule.onAllNodesWithTag("bookmark-card")[1].performClick()
        assertEquals(listOf("video-1", "post-1"), tapped.map { it.id })
        assertEquals(listOf(BookmarkSource.Twitter, BookmarkSource.Reddit), tapped.map { it.source })
    }

    @Test
    fun twitterRow_indexStrip_showsDbNumber() {
        setPopulatedTwitterSection()
        // The index cell shows the rowid the feed query surfaces, as on the Twitter tab,
        // instead of the card's default 000.
        composeTestRule.onNodeWithText("247").assertIsDisplayed()
    }

    @Test
    fun twitterRow_videoExpand_reportsBookmark() {
        var expanded: Bookmark? = null
        setPopulatedTwitterSection(onVideoExpand = { expanded = it })
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithTag("bookmark-card-video-expand").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("bookmark-card-video-expand").performClick()
        assertEquals("video-1", expanded?.id)
    }

    @Test
    fun twitterRow_legacyVideo_requestsMediaRefetch() {
        val refetched = mutableListOf<String>()
        setPopulatedTwitterSection(onRequestMediaRefetch = { refetched.add(it) })
        composeTestRule.waitForIdle()
        // No synced variants on the fixture, so the legacy re-fetch effect fires exactly once.
        assertEquals(listOf("video-1"), refetched)
    }
}
