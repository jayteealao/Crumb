package com.github.jayteealao.crumbs.designsystem.components

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.crumbs.models.ContentType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A card removed on X: swipe right removes, swipe left keeps, and both are a11y actions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingDeleteSwipeTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val pending =
        Bookmark(
            id = "p1",
            source = BookmarkSource.Twitter,
            author = "@a",
            title = "t",
            previewText = "removed on X",
            contentType = ContentType.Text,
            savedAt = 0L,
            tags = emptyList(),
            sourceUrl = "https://x.com/i/web/status/1",
            pendingDelete = true,
        )

    private val calls = mutableListOf<String>()

    private fun show() {
        composeTestRule.setContent {
            CrumbsTheme {
                CrumbsBookmarkCard(
                    bookmark = pending,
                    onCardClick = {},
                    onConfirmDeletePending = { calls += "remove:$it" },
                    onCancelDeletePending = { calls += "keep:$it" },
                )
            }
        }
    }

    @Test
    fun swipeRight_removes() {
        show()
        composeTestRule.onNodeWithTag("bookmark-card-pending-p1").performTouchInput { swipeRight() }
        composeTestRule.waitForIdle()
        assertEquals(listOf("remove:p1"), calls)
    }

    @Test
    fun swipeLeft_keeps() {
        show()
        composeTestRule.onNodeWithTag("bookmark-card-pending-p1").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()
        assertEquals(listOf("keep:p1"), calls)
    }

    @Test
    fun accessibilityActions_removeAndKeep() {
        show()
        val actions =
            composeTestRule
                .onNodeWithTag("bookmark-card-pending-p1")
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        assertEquals(listOf("Remove", "Keep"), actions.map { it.label })
        composeTestRule.runOnIdle { actions.forEach { it.action() } }
        assertEquals(listOf("remove:p1", "keep:p1"), calls)
    }
}
