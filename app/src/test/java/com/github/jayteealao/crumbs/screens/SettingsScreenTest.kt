package com.github.jayteealao.crumbs.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.jayteealao.twitter.data.dto.SyncStatus
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.firebase.Timestamp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsScreenTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val options =
        RoborazziOptions(
            compareOptions =
                RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.01f),
                ),
        )

    private val linkedStatus =
        SyncStatus(
            linked = true,
            lastPolledAt = Timestamp(Date(1_716_400_000_000L)),
            lastError = null,
            itemsAdded = 12,
            xUserId = "x-uid",
            latestTweetId = "1810000000000000000",
        )

    private val erroredStatus =
        SyncStatus(
            linked = false,
            lastPolledAt = Timestamp(Date(1_716_400_000_000L)),
            lastError = "invalid_grant",
        )

    @Test
    fun settings_linked_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                SettingsScreen(syncStatus = linkedStatus, onDisconnectClick = {})
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_linked_light.png", options)
    }

    @Test
    fun settings_linked_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                SettingsScreen(syncStatus = linkedStatus, onDisconnectClick = {})
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_linked_dark.png", options)
    }

    @Test
    fun settings_errored_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                SettingsScreen(syncStatus = erroredStatus, onDisconnectClick = {})
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_errored_light.png", options)
    }

    @Test
    fun settings_disconnected_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                SettingsScreen(syncStatus = SyncStatus(linked = false), onDisconnectClick = {})
            }
        }
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_disconnected_dark.png", options)
    }

    private fun openDisconnectConfirm() {
        composeTestRule.onNodeWithTag("settings-disconnect-x").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings-disconnect-overlay").assertIsDisplayed()
    }

    @Test
    fun settings_disconnectConfirm_light() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                SettingsScreen(syncStatus = linkedStatus, onDisconnectClick = {})
            }
        }
        openDisconnectConfirm()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_disconnectConfirm_light.png", options)
    }

    @Test
    fun settings_disconnectConfirm_dark() {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = true) {
                SettingsScreen(syncStatus = linkedStatus, onDisconnectClick = {})
            }
        }
        openDisconnectConfirm()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/SettingsScreen_disconnectConfirm_dark.png", options)
    }

    @Test
    fun settings_disconnectFailure_showsErrorAndDisablesWhileInFlight() {
        var inFlight by androidx.compose.runtime.mutableStateOf(true)
        var error by androidx.compose.runtime.mutableStateOf<String?>(null)
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                SettingsScreen(
                    syncStatus = linkedStatus,
                    onDisconnectClick = {},
                    disconnecting = inFlight,
                    disconnectError = error,
                )
            }
        }
        composeTestRule.onNodeWithTag("settings-disconnect-x").assertIsNotEnabled()
        inFlight = false
        error = "Couldn't disconnect X."
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings-disconnect-x").assertIsEnabled()
        composeTestRule.onNodeWithTag("settings-disconnect-error").assertIsDisplayed()
    }

    @Test
    fun settings_loading_showsChecking_andUnlinked_offersConnect() {
        var status by androidx.compose.runtime.mutableStateOf<SyncStatus?>(null)
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = false) {
                SettingsScreen(syncStatus = status, onDisconnectClick = {})
            }
        }
        composeTestRule.onNodeWithTag("settings-x-state").assertTextEquals("CHECKING...")
        status = SyncStatus(linked = false)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings-connect-x").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings-disconnect-x").assertDoesNotExist()
    }

    @Test
    fun syncErrorMessage_neverShowsTheRawCode() {
        org.junit.Assert.assertEquals("X access was revoked or has expired. Reconnect X.", syncErrorMessage("refresh_revoked"))
        org.junit.Assert.assertEquals("Sync failed. It will try again later.", syncErrorMessage("partial_page"))
    }
}
