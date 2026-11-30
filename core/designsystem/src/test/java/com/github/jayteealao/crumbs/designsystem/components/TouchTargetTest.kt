package com.github.jayteealao.crumbs.designsystem.components

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Small text controls must still give a finger a 48dp target. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TouchTargetTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun assertTarget(
        tag: String,
        min: Int = 48,
    ) {
        composeTestRule
            .onNodeWithTag(tag, useUnmergedTree = true)
            .assertHeightIsAtLeast(min.dp)
            .assertWidthIsAtLeast(min.dp)
    }

    @Test
    fun snackbarAction_is48dp() {
        composeTestRule.setContent {
            CrumbsTheme { CrumbsSnackbar(message = "Bookmark deleted", actionLabel = "Undo", onAction = {}) }
        }
        assertTarget("snackbar-action")
    }

    @Test
    fun filterChipDismiss_andAddTagChip_are48dp_tagChipIs32dpTall() {
        composeTestRule.setContent {
            CrumbsTheme {
                androidx.compose.foundation.layout.Column {
                    CrumbsFilterChipActive(label = "read", onDismiss = {})
                    CrumbsAddTagChip(onClick = {})
                    CrumbsTagChip(label = "read", onClick = {})
                }
            }
        }
        assertTarget("filter-chip-dismiss-read")
        assertTarget("add-tag-chip")
        composeTestRule.onNodeWithTag("tag-chip-read", useUnmergedTree = true).assertHeightIsAtLeast(32.dp)
    }
}
