package com.github.jayteealao.crumbs.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the re-read of the Twitter feed gate on sign-in: a first Google sign-in finishes without
 * an ON_START, so without this effect the feed stayed on the CONNECT empty state after install.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefreshSyncStatusOnSignInTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun signInAfterLaunch_refreshesTheFeedGateOnce() {
        val signedIn = mutableStateOf(false)
        var refreshes = 0
        composeTestRule.setContent {
            RefreshSyncStatusOnSignIn(isSignedIn = signedIn.value, refresh = { refreshes++ })
        }
        composeTestRule.waitForIdle()
        assertEquals("No refresh while signed out", 0, refreshes)

        signedIn.value = true
        composeTestRule.waitForIdle()
        assertEquals("A fresh sign-in must re-read the feed gate", 1, refreshes)

        // Recomposition with the same signed-in state must not read again.
        composeTestRule.waitForIdle()
        assertEquals(1, refreshes)
    }

    @Test
    fun sessionPresentAtFirstComposition_refreshesOnce() {
        var refreshes = 0
        composeTestRule.setContent {
            RefreshSyncStatusOnSignIn(isSignedIn = true, refresh = { refreshes++ })
        }
        composeTestRule.waitForIdle()
        assertEquals(1, refreshes)
    }

    @Test
    fun signOutThenSignIn_refreshesAgain() {
        val signedIn = mutableStateOf(true)
        var refreshes = 0
        composeTestRule.setContent {
            RefreshSyncStatusOnSignIn(isSignedIn = signedIn.value, refresh = { refreshes++ })
        }
        composeTestRule.waitForIdle()
        signedIn.value = false
        composeTestRule.waitForIdle()
        signedIn.value = true
        composeTestRule.waitForIdle()
        assertEquals(2, refreshes)
    }
}
