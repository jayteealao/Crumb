package com.github.jayteealao.crumbs.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.data.BannerState
import com.github.jayteealao.crumbs.designsystem.components.BookmarkActionsOverlay
import com.github.jayteealao.crumbs.designsystem.components.BottomNavTab
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.crumbs.models.ContentType
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class HomeScreenTest {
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
    fun homeScreen_twitter_light() {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScreen(
                    uiState = HomeUiState(selectedTab = BottomNavTab.TWITTER),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScreen_twitter_light.png", options)
    }

    @Test
    fun homeScreen_twitter_withCount_light() {
        // Non-zero SAVED header: itemCount = 42 must render "042 SAVED" in the filter bar
        // instead of the long-standing "000" placeholder.
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScreen(
                    uiState = HomeUiState(selectedTab = BottomNavTab.TWITTER, itemCount = 42),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScreen_twitter_withCount_light.png", options)
    }

    @Test
    fun homeScreen_all_dark() {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                HomeScreen(
                    uiState = HomeUiState(selectedTab = BottomNavTab.ALL),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScreen_all_dark.png", options)
    }

    @Test
    fun homeScreen_withSyncErrorBanner_light() {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScreen(
                    uiState =
                        HomeUiState(
                            selectedTab = BottomNavTab.TWITTER,
                            bannerState =
                                BannerState(
                                    source = BookmarkSource.Twitter,
                                    kicker = "ERR · RECONNECT TWITTER",
                                    detail = "Twitter session expired. Tap to reconnect.",
                                    ctaLabel = "RECONNECT",
                                ),
                        ),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScreen_withSyncErrorBanner_light.png", options)
    }

    @Test
    fun homeScreen_bannerCta_click_invokesCallback() {
        // The banner CTA is the only escape from a broken sync state. Maestro
        // exercises the tap visually but does not assert the callback fires —
        // this Compose test pins the contract that clicking banner-cta routes
        // through to onBannerCta so the OAuth intent can be dispatched.
        var ctaFired = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScreen(
                    uiState =
                        HomeUiState(
                            selectedTab = BottomNavTab.TWITTER,
                            bannerState =
                                BannerState(
                                    source = BookmarkSource.Twitter,
                                    kicker = "ERR · RECONNECT TWITTER",
                                    detail = "Twitter session expired. Tap to reconnect.",
                                    ctaLabel = "RECONNECT",
                                ),
                        ),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = { ctaFired = true },
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("banner-cta").performClick()

        assertTrue(
            "Tapping banner-cta must invoke onBannerCta — this is the OAuth re-entry path",
            ctaFired,
        )
    }

    // Long-press overlay hoisted above the home chrome: with the overlay open, a tap on the
    // top-bar search action, the filter cell, or a bottom tab must land on the scrim (dismiss)
    // and never reach the control underneath. performClick injects a touch at the node's
    // centre, so the scrim composed after the scaffold receives it. The overlay stays visible
    // between clicks because the test never clears it; each click therefore lands on the scrim.
    @Test
    fun actionsOverlay_scrim_blocksTopBarFilterBarAndBottomNav() {
        var searchActivated = false
        var tabSelected: BottomNavTab? = null
        var dismissed = 0
        val bookmark =
            Bookmark(
                id = "t1",
                source = BookmarkSource.Twitter,
                author = "@tester",
                title = "Overlay fixture",
                previewText = "Overlay fixture",
                contentType = ContentType.Text,
                savedAt = Bookmark.UNKNOWN_TIME,
                sourceUrl = "https://x.com/tester/status/1",
            )
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScreen(
                    uiState = HomeUiState(selectedTab = BottomNavTab.ALL),
                    onTabSelected = { tabSelected = it },
                    onSearchQueryChange = {},
                    onSearchActiveChange = { searchActivated = it },
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                    actionsOverlay = {
                        BookmarkActionsOverlay(
                            visible = true,
                            bookmark = bookmark,
                            currentTags = persistentListOf(),
                            availableTags = persistentListOf(),
                            onDismiss = { dismissed++ },
                            onActionSelect = {},
                            onTagsSave = {},
                        )
                    },
                ) { _, _ -> }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("top-bar-trailing-search").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("filter-bar-cell").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav-tab-reddit").performClick()
        composeTestRule.waitForIdle()

        assertFalse("A tap on the search action under the open overlay must not open search", searchActivated)
        assertNull("A tap on a bottom tab under the open overlay must not switch the tab", tabSelected)
        assertEquals("Each of the three taps must land on the scrim and dismiss", 3, dismissed)
        composeTestRule.onNodeWithTag("filter-overlay").assertDoesNotExist()
    }

    @Test
    fun homeScreen_withSyncErrorBanner_dark() {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                HomeScreen(
                    uiState =
                        HomeUiState(
                            selectedTab = BottomNavTab.REDDIT,
                            bannerState =
                                BannerState(
                                    source = BookmarkSource.Reddit,
                                    kicker = "ERR · RECONNECT REDDIT",
                                    detail = "Reddit session expired. Tap to reconnect.",
                                    ctaLabel = "RECONNECT",
                                ),
                        ),
                    onTabSelected = {},
                    onSearchQueryChange = {},
                    onSearchActiveChange = {},
                    onChipToggled = {},
                    onSortClick = {},
                    onBannerCta = {},
                    snackbarHostState = SnackbarHostState(),
                ) { _, _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScreen_withSyncErrorBanner_dark.png", options)
    }
}
