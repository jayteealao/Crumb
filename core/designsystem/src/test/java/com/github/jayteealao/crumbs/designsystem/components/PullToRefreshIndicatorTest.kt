package com.github.jayteealao.crumbs.designsystem.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PullToRefreshIndicatorTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun refreshing_showsTheSquareIndicator_idleShowsNothing() {
        var refreshing by androidx.compose.runtime.mutableStateOf(true)
        composeTestRule.setContent {
            CrumbsTheme {
                CrumbsPullToRefreshIndicator(state = rememberPullToRefreshState(), isRefreshing = refreshing)
            }
        }
        composeTestRule.onNodeWithTag("pull-to-refresh-indicator").assertIsDisplayed()
        refreshing = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pull-to-refresh-indicator").assertDoesNotExist()
    }
}
