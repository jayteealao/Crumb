package com.github.jayteealao.twitter.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TweetPublicMetrics
import com.github.jayteealao.twitter.models.TwitterUserEntity
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TwitterBookmarksScreenTest {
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
    fun twitterBookmarksScreen_loggedOut_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                TwitterBookmarksScreen(
                    uiState = TwitterBookmarksUiState(loggedIn = false),
                    pagedBookmarks = null,
                    onOpenDetail = {},
                    onLongPress = { _, _ -> },
                    onLoadTags = {},
                    onLoadTagsForIds = {},
                    onRefresh = {},
                    onConnectClick = {},
                )
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/TwitterBookmarksScreen_loggedOut_light.png", options)
    }

    @Test
    fun twitterBookmarksScreen_loggedOut_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                TwitterBookmarksScreen(
                    uiState = TwitterBookmarksUiState(loggedIn = false),
                    pagedBookmarks = null,
                    onOpenDetail = {},
                    onLongPress = { _, _ -> },
                    onLoadTags = {},
                    onLoadTagsForIds = {},
                    onRefresh = {},
                    onConnectClick = {},
                )
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/TwitterBookmarksScreen_loggedOut_dark.png", options)
    }

    private fun textTweet(id: String) =
        TweetData(
            tweet =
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
                ),
            user =
                TwitterUserEntity(
                    id = "user1",
                    name = "Test User",
                    username = "testuser",
                    profileImageUrl = null,
                    verified = false,
                    verifiedType = null,
                    description = null,
                    mentionedIn = null,
                ),
            publicMetrics =
                TweetPublicMetrics(
                    retweetCount = 0,
                    replyCount = 0,
                    likeCount = 0,
                    quoteCount = 0,
                    viewCount = 0,
                    tweetId = id,
                ),
            media = emptyList(),
            includes = emptyList(),
            tweetTextAnnotation = emptyList(),
            dbRowId = 7,
        )

    // AC-1: a card tap reports the Bookmark to the host; the screen starts no intent itself.
    @Test
    fun populatedFeed_tap_reportsBookmark() {
        var tapped: Bookmark? = null
        // Settled load states so no skeleton rows sit above the card and push it off screen.
        val settled = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                TwitterBookmarksScreen(
                    uiState = TwitterBookmarksUiState(loggedIn = true),
                    pagedBookmarks = flowOf(PagingData.from(listOf(textTweet("tweet-1")), settled)).collectAsLazyPagingItems(),
                    onOpenDetail = { tapped = it },
                    onLongPress = { _, _ -> },
                    onLoadTags = {},
                    onLoadTagsForIds = {},
                    onRefresh = {},
                    onConnectClick = {},
                )
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithTag("bookmark-card").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onAllNodesWithTag("bookmark-card")[0].performClick()
        assertEquals("tweet-1", tapped?.id)
    }
}
