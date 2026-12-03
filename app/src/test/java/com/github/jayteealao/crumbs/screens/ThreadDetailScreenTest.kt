package com.github.jayteealao.crumbs.screens

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.test.FakeImageLoaderEngine
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.crumbs.models.BookmarkTextLink
import com.github.jayteealao.crumbs.models.ContentType
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.collections.immutable.persistentListOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ThreadDetailScreenTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    // Deterministic Coil fake: every image request resolves synchronously to a solid mid-gray
    // drawable. With the app's real loader the fixture URLs fail on DNS, and whether that error
    // lands before the capture (clearing the accent loading background) depends on the host's
    // resolver, so the media golden differed between WSL and the CI runner.
    @Before
    fun installFakeImageLoader() {
        val engine =
            FakeImageLoaderEngine
                .Builder()
                .default(ColorDrawable(Color.rgb(0x88, 0x88, 0x88)))
                .build()
        Coil.setImageLoader(
            ImageLoader
                .Builder(ApplicationProvider.getApplicationContext())
                .components { add(engine) }
                .build(),
        )
    }

    @After
    fun resetImageLoader() {
        Coil.reset()
    }

    private val options =
        RoborazziOptions(
            compareOptions =
                RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.01f),
                ),
        )

    private fun root() =
        Bookmark(
            id = "root",
            source = BookmarkSource.Twitter,
            author = "@compose",
            title = "Brutalist thread root",
            previewText = "Root tweet preview text body content goes here.",
            contentType = ContentType.Thread,
            // Offset from the current clock keeps the relative-time label stable across recording dates.
            savedAt = System.currentTimeMillis() - 3_600_000L,
            isThread = true,
            threadCount = 3,
            sourceUrl = "https://twitter.com/compose/status/root",
            dbNumber = 245,
        )

    private fun reply(
        id: String,
        text: String,
    ) = root().copy(
        id = id,
        previewText = text,
        contentType = ContentType.Text,
    )

    /**
     * A single tweet whose body spans nine explicit lines, so the feed's 5-line clamp would cut
     * it and the unclamped detail render is measurably taller. One inline link in the last line.
     */
    private fun singleRoot(): Bookmark {
        val shortUrl = "https://t.co/cleanarch"
        val text =
            listOf(
                "Most Android apps end up with a mess of",
                "ViewModels doing IO, Repositories returning",
                "Flows of Flows, and Use Cases that are just",
                "pass-through methods. Clean Architecture is",
                "not a religion. It is three rules: depend",
                "inward, keep IO at the edges, and do not let",
                "frameworks dictate your domain shape. The",
                "fix is boring: map at the boundary.",
                "Notes: $shortUrl",
            ).joinToString("\n")
        val start = text.indexOf(shortUrl)
        return Bookmark(
            id = "single",
            source = BookmarkSource.Twitter,
            author = "@architectpatterns",
            title = "",
            previewText = text,
            contentType = ContentType.Text,
            savedAt = System.currentTimeMillis() - 86_400_000L,
            tags = listOf("architecture", "android"),
            isThread = false,
            sourceUrl = "https://twitter.com/architectpatterns/status/single",
            dbNumber = 247,
            textLinks =
                listOf(
                    BookmarkTextLink(
                        start = start,
                        end = start + shortUrl.length,
                        displayUrl = "github.com/architectpatterns/clean",
                        expandedUrl = "https://github.com/architectpatterns/clean",
                    ),
                ),
        )
    }

    /** A single tweet with a four-image grid and a quoted tweet on the same card. */
    private fun mediaRoot() =
        singleRoot().copy(
            id = "media",
            previewText = "Four photos from the workshop, and the thread that started it all.",
            contentType = ContentType.Image,
            imageUrl = "https://img/1.jpg",
            imageUrls = listOf("https://img/1.jpg", "https://img/2.jpg", "https://img/3.jpg", "https://img/4.jpg"),
            textLinks = emptyList(),
            quotedTweetId = "q1",
            quotedText = "Ship the boring version first. Then measure.",
            quotedAuthorName = "Compose Team",
            quotedAuthorHandle = "@compose",
            quotedTweetUrl = "https://twitter.com/compose/status/q1",
            dbNumber = 248,
        )

    private fun thread() =
        ThreadDetailUiState.Loaded(
            root = root(),
            replies =
                persistentListOf(
                    reply("r1", "Reply one — short answer."),
                    reply("r2", "Reply two — slightly longer answer with more words."),
                ),
        )

    private fun single(root: Bookmark = singleRoot()) = ThreadDetailUiState.Loaded(root = root, replies = persistentListOf())

    private fun setScreen(
        uiState: ThreadDetailUiState,
        darkTheme: Boolean = false,
        onClose: () -> Unit = {},
        onOpenExternal: () -> Unit = {},
        onRootCardLongPress: (Bookmark, androidx.compose.ui.geometry.Offset) -> Unit = { _, _ -> },
    ) {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = darkTheme) {
                ThreadDetailScreen(
                    uiState = uiState,
                    onClose = onClose,
                    onOpenExternal = onOpenExternal,
                    onRootCardLongPress = onRootCardLongPress,
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // Goldens
    // -----------------------------------------------------------------------

    @Test
    fun threadDetail_loaded_light() {
        setScreen(thread())
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/ThreadDetailScreen_loaded_light.png", options)
    }

    @Test
    fun threadDetail_empty_dark() {
        setScreen(ThreadDetailUiState.Loaded(root = root(), replies = persistentListOf()), darkTheme = true)
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/ThreadDetailScreen_empty_dark.png", options)
    }

    @Test
    fun threadDetail_singleTweet_light() {
        setScreen(single())
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/ThreadDetailScreen_singleTweet_light.png", options)
    }

    @Test
    fun threadDetail_singleTweet_dark() {
        setScreen(single(), darkTheme = true)
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/ThreadDetailScreen_singleTweet_dark.png", options)
    }

    @Test
    fun threadDetail_singleTweetMedia_light() {
        setScreen(single(mediaRoot()))
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/ThreadDetailScreen_singleTweetMedia_light.png", options)
    }

    // -----------------------------------------------------------------------
    // Behaviour
    // -----------------------------------------------------------------------

    // AC-3: the whole body renders. Nine lines at 18 sp measure 162 dp; the feed's five-line
    // clamp would measure 90 dp.
    @Test
    fun singleTweet_bodyIsUnclamped() {
        setScreen(single())
        composeTestRule.onNodeWithTag("card-body-text").assertHeightIsAtLeast(120.dp)
    }

    // AC-8: a single tweet shows only the root card, with tweet chrome in the filter bar.
    @Test
    fun singleTweet_showsNoReplySection() {
        setScreen(single())
        composeTestRule.onNodeWithText("VIEWING TWEET").assertIsDisplayed()
        // The bookmark number sits in the filter bar's count cell and in the root card's index cell.
        composeTestRule.onAllNodesWithText("247").assertCountEquals(2)
        composeTestRule.onNodeWithTag("thread-reply-row-1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("thread-detail-empty-replies").assertDoesNotExist()
        composeTestRule.onNodeWithTag("thread-detail-loading").assertDoesNotExist()
        composeTestRule.onNodeWithTag("thread-detail-error").assertDoesNotExist()
    }

    // AC-7: a thread keeps its chrome and its reply rows.
    @Test
    fun thread_showsThreadChrome() {
        setScreen(thread())
        composeTestRule.onNodeWithText("VIEWING THREAD").assertIsDisplayed()
        composeTestRule.onNodeWithText("THREAD · 2 ↕").assertIsDisplayed()
        composeTestRule.onNodeWithTag("thread-reply-row-1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("thread-reply-row-2").assertIsDisplayed()
    }

    // While loading, the filter cell is blank so a thread never flashes VIEWING TWEET.
    @Test
    fun loading_showsBlankFilterCell() {
        setScreen(ThreadDetailUiState.Loading)
        composeTestRule.onNodeWithTag("thread-detail-loading").assertIsDisplayed()
        composeTestRule.onNodeWithText("VIEWING TWEET").assertDoesNotExist()
        composeTestRule.onNodeWithText("VIEWING THREAD").assertDoesNotExist()
    }

    // AC-5: the OPEN cell is the sort cell of the filter bar.
    @Test
    fun sortCell_firesOnOpenExternal() {
        var opened = 0
        setScreen(single(), onOpenExternal = { opened++ })
        composeTestRule.onNodeWithText("OPEN ↗").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter-bar-sort").performClick()
        assertEquals(1, opened)
    }

    // AC-10: the close action pops the destination.
    @Test
    fun trailing_firesOnClose() {
        var closed = 0
        setScreen(single(), onClose = { closed++ })
        composeTestRule.onNodeWithTag("top-bar-trailing-close").performClick()
        assertEquals(1, closed)
    }

    // AC-6: a long-press on the root card reports the root bookmark.
    @Test
    fun rootCard_longPress_firesCallback() {
        var pressed: Bookmark? = null
        setScreen(single(), onRootCardLongPress = { b, _ -> pressed = b })
        composeTestRule
            .onNode(hasTestTag("thread-root-card").or(hasTestTag("bookmark-card")))
            .performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        assertEquals("single", pressed?.id)
        assertTrue(pressed?.tags == listOf("architecture", "android"))
    }
}
