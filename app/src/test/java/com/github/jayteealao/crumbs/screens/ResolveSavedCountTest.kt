package com.github.jayteealao.crumbs.screens

import com.github.jayteealao.crumbs.designsystem.components.BottomNavTab
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the SAVED-header count: the X-backed tabs (Twitter/All/Map) report the saved rows on the
 * device whether or not X is linked, matching the feed, which keeps showing them. Reddit has no
 * count wired and reports 0.
 *
 * Also pins the `countLabel` incompleteness signal: when `isSyncIncomplete = true` the header
 * shows "NNN CATCHING UP" instead of "NNN SAVED" so a partial corpus is never presented as
 * authoritative.
 */
class ResolveSavedCountTest {
    @Test
    fun twitterBackedTabs_countTheSavedRows_linkedOrNot() {
        for (tab in listOf(BottomNavTab.TWITTER, BottomNavTab.ALL, BottomNavTab.MAP)) {
            assertEquals(12, resolveSavedCount(tab, twitterCount = 12))
        }
        // Zero count renders `000 SAVED` via the existing countLabel formatting.
        assertEquals("000 SAVED", HomeUiState(itemCount = 0).countLabel)
    }

    @Test
    fun linked_twitterBackedTabs_passCountThrough() {
        for (tab in listOf(BottomNavTab.TWITTER, BottomNavTab.ALL, BottomNavTab.MAP)) {
            assertEquals(42, resolveSavedCount(tab, twitterCount = 42))
        }
    }

    @Test
    fun reddit_reportsZeroInBothLinkStates() {
        assertEquals(0, resolveSavedCount(BottomNavTab.REDDIT, twitterCount = 42))
    }

    // AC3: incompleteness signal — countLabel shows "NNN CATCHING UP" when isSyncIncomplete.
    @Test
    fun syncIncomplete_countLabel_showsCatchingUp() {
        assertEquals(
            "042 CATCHING UP",
            HomeUiState(itemCount = 42, isSyncIncomplete = true).countLabel,
        )
    }

    @Test
    fun syncComplete_countLabel_showsSaved() {
        assertEquals(
            "042 SAVED",
            HomeUiState(itemCount = 42, isSyncIncomplete = false).countLabel,
        )
    }

    @Test
    fun syncIncomplete_zeroCount_showsCatchingUp() {
        assertEquals(
            "000 CATCHING UP",
            HomeUiState(itemCount = 0, isSyncIncomplete = true).countLabel,
        )
    }
}
