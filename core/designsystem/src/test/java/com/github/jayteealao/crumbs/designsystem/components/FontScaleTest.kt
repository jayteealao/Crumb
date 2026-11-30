package com.github.jayteealao.crumbs.designsystem.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.BookmarkSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dense chrome rows keep their size at normal text and grow at the largest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontScaleTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun heights(fontScale: Float): Map<String, Dp> {
        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                CrumbsTheme {
                    Column {
                        CrumbsBottomNav(selected = BottomNavTab.entries.first(), onTabSelected = {})
                        CrumbsFilterBar(
                            countLabel = "042 SAVED",
                            filterLabel = "FILTER: 1 ACTIVE",
                            sortLabel = "SORT NEW",
                            onFilterClick = {},
                            onSortClick = {},
                        )
                        CrumbsIndexStrip(index = "001", source = BookmarkSource.Twitter, author = "a", trailing = "1d")
                    }
                }
            }
        }
        return listOf("nav-tab-${BottomNavTab.entries.first().name.lowercase()}", "filter-bar-count", "index-strip")
            .associateWith { tag ->
                val b = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                b.bottom - b.top
            }
    }

    @Test
    fun normalText_keepsTheDesignedHeights() {
        val h = heights(1f)
        assertEquals(52.dp, h.getValue("nav-tab-${BottomNavTab.entries.first().name.lowercase()}"))
        assertEquals(24.dp, h.getValue("index-strip"))
        assertEquals(34f, h.getValue("filter-bar-count").value, 0.5f)
    }

    @Test
    fun largestText_growsTheRows() {
        // 3x so the nav label (16sp line) outgrows the 52dp bar too.
        val h = heights(3.5f)
        assertTrue("nav ${h.values}", h.getValue("nav-tab-${BottomNavTab.entries.first().name.lowercase()}") > 52.dp)
        assertTrue("index ${h.values}", h.getValue("index-strip") > 24.dp)
        assertTrue("filter ${h.values}", h.getValue("filter-bar-count") > 34.dp)
    }
}
