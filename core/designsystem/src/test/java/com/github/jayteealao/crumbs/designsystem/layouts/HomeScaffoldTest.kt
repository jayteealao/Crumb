package com.github.jayteealao.crumbs.designsystem.layouts

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.drawToBitmap
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeScaffoldTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun homeScaffold_default_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScaffold(
                    topBar = { StubBlock(label = "topBar", heightDp = 88) },
                    filterBar = { StubBlock(label = "filterBar", heightDp = 34) },
                    bottomBar = { StubBlock(label = "bottomBar", heightDp = 52) },
                ) { padding ->
                    Box(
                        Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScaffold_default_light.png")
    }

    @Test
    fun homeScaffold_default_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                HomeScaffold(
                    topBar = { StubBlock(label = "topBar", heightDp = 88) },
                    filterBar = { StubBlock(label = "filterBar", heightDp = 34) },
                    bottomBar = { StubBlock(label = "bottomBar", heightDp = 52) },
                ) { padding ->
                    Box(
                        Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScaffold_default_dark.png")
    }

    @Test
    fun homeScaffold_withBanner_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                HomeScaffold(
                    topBar = { StubBlock(label = "topBar", heightDp = 88) },
                    banner = { StubBlock(label = "ERR · RECONNECT TWITTER", heightDp = 56) },
                    filterBar = { StubBlock(label = "filterBar", heightDp = 34) },
                    bottomBar = { StubBlock(label = "bottomBar", heightDp = 52) },
                ) { padding ->
                    Box(
                        Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScaffold_withBanner_light.png")
    }

    @Test
    fun homeScaffold_withBanner_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                HomeScaffold(
                    topBar = { StubBlock(label = "topBar", heightDp = 88) },
                    banner = { StubBlock(label = "ERR · RECONNECT TWITTER", heightDp = 56) },
                    filterBar = { StubBlock(label = "filterBar", heightDp = 34) },
                    bottomBar = { StubBlock(label = "bottomBar", heightDp = 52) },
                ) { padding ->
                    Box(
                        Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .background(LocalCrumbsColors.current.surface),
                    )
                }
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/HomeScaffold_withBanner_dark.png")
    }

    // The strip behind the system navigation buttons must be opaque. Robolectric
    // reports a zero navigation-bar inset, so these tests dispatch a synthetic
    // 48 px inset on the ComposeView after setContent and then read one pixel
    // from the strip below the 52 dp bottom bar. Content ignores the scaffold
    // padding and fills the whole root with a marker colour absent from both
    // palettes, the way the scrolled feed sits under the bar, so a translucent
    // strip would expose the marker. No golden is recorded here.

    @Test
    fun homeScaffold_bottomBarStripIsOpaque_light() {
        assertBottomStripOpaque(darkTheme = false, expectedBackground = Color(0xFFEFEEE9))
    }

    @Test
    fun homeScaffold_bottomBarStripIsOpaque_dark() {
        assertBottomStripOpaque(darkTheme = true, expectedBackground = Color(0xFF0B0B0B))
    }

    private fun assertBottomStripOpaque(
        darkTheme: Boolean,
        expectedBackground: Color,
    ) {
        val marker = Color(0xFF00FF00)
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = darkTheme) {
                HomeScaffold(
                    topBar = { StubBlock(label = "topBar", heightDp = 88) },
                    filterBar = { StubBlock(label = "filterBar", heightDp = 34) },
                    bottomBar = { StubBlock(label = "bottomBar", heightDp = 52) },
                ) { _ ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(marker),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Dispatch on the ComposeView, not the decor view: the decor's own
        // listener would consume the inset before Compose sees it.
        composeTestRule.activityRule.scenario.onActivity { activity ->
            val composeView =
                activity
                    .findViewById<ViewGroup>(android.R.id.content)
                    .getChildAt(0)
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAV_INSET_PX))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(composeView, insets)
            composeView.requestLayout()
        }
        composeTestRule.waitForIdle()

        val density = composeTestRule.density
        val rootBounds = composeTestRule.onRoot().getBoundsInRoot()
        // The tag sits after navigationBarsPadding(), so the tagged node is the
        // 52 dp slot content and the inset strip is the gap below it.
        val barBounds = composeTestRule.onNodeWithTag("home-scaffold-bottombar").getBoundsInRoot()
        val stripHeightPx = with(density) { (rootBounds.bottom - barBounds.bottom).roundToPx() }
        val barHeightPx = with(density) { barBounds.height.roundToPx() }
        // Precondition: the synthetic inset reached the bottom bar Box.
        assertEquals("the inset strip must sit below the 52 dp bottom bar", NAV_INSET_PX, stripHeightPx)
        assertEquals("the bottom bar slot must stay 52 dp", with(density) { 52.dp.roundToPx() }, barHeightPx)

        // captureToImage() waits for a window draw callback that Robolectric's
        // paused looper never delivers; draw the ComposeView into a bitmap directly.
        var captured: Bitmap? = null
        composeTestRule.activityRule.scenario.onActivity { activity ->
            captured =
                activity
                    .findViewById<ViewGroup>(android.R.id.content)
                    .getChildAt(0)
                    .drawToBitmap()
        }
        val bitmap = requireNotNull(captured)
        val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height - NAV_INSET_PX / 2)
        assertNotEquals("the strip must not show the content underneath", marker.toArgb(), pixel)
        assertEquals("the strip must be the theme background", expectedBackground.toArgb(), pixel)
    }

    private companion object {
        const val NAV_INSET_PX = 48
    }
}

@Composable
private fun StubBlock(
    label: String,
    heightDp: Int,
) {
    val colors = LocalCrumbsColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .background(colors.ink.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = colors.ink)
    }
}
