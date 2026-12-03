package com.github.jayteealao.crumbs.designsystem.components

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.test.FakeImageLoaderEngine
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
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
@Config(sdk = [34])
class ProfileComponentsTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    // Deterministic Coil fake: every avatar request resolves synchronously to a solid mid-gray
    // drawable. With the default loader the placeholder URLs go to the network, and whether the
    // load fails before the capture depends on the host's resolver, so the goldens flaked on CI.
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

    @Test
    fun profile_medium_noStats_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "johndoe",
                            displayName = "John Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                        ),
                    size = ProfileSize.Medium,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_medium_noStats_light.png")
    }

    @Test
    fun profile_medium_noStats_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "johndoe",
                            displayName = "John Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                        ),
                    size = ProfileSize.Medium,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_medium_noStats_dark.png")
    }

    @Test
    fun profile_medium_withStats_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "johndoe",
                            displayName = "John Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                            followerCount = 1234,
                            postCount = 567,
                        ),
                    size = ProfileSize.Medium,
                    showStats = true,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_medium_withStats_light.png")
    }

    @Test
    fun profile_medium_withStats_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "johndoe",
                            displayName = "John Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                            followerCount = 1234,
                            postCount = 567,
                        ),
                    size = ProfileSize.Medium,
                    showStats = true,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_medium_withStats_dark.png")
    }

    @Test
    fun profile_small_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "janedoe",
                            displayName = "Jane Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Reddit,
                        ),
                    size = ProfileSize.Small,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_small_light.png")
    }

    @Test
    fun profile_small_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "janedoe",
                            displayName = "Jane Doe",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Reddit,
                        ),
                    size = ProfileSize.Small,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_small_dark.png")
    }

    @Test
    fun profile_large_withStats_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "popular_user",
                            displayName = "Popular User",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                            verified = true,
                            followerCount = 1500000,
                            postCount = 8900,
                        ),
                    size = ProfileSize.Large,
                    showStats = true,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_large_withStats_light.png")
    }

    @Test
    fun profile_large_withStats_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                UserProfileDisplay(
                    profile =
                        UserProfile(
                            username = "popular_user",
                            displayName = "Popular User",
                            avatarUrl = "https://via.placeholder.com/150",
                            source = BookmarkSource.Twitter,
                            verified = true,
                            followerCount = 1500000,
                            postCount = 8900,
                        ),
                    size = ProfileSize.Large,
                    showStats = true,
                )
            }
        }

        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/UserProfileDisplay_large_withStats_dark.png")
    }
}
