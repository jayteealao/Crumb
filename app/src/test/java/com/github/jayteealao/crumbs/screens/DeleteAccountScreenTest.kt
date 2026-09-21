package com.github.jayteealao.crumbs.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.dropbox.differ.SimpleImageComparator
import com.github.jayteealao.crumbs.designsystem.theme.CrumbsTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DeleteAccountScreenTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val options =
        RoborazziOptions(
            compareOptions =
                RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.01f),
                ),
        )

    // isInProgress stays false in every test: the progress indicator is an
    // infinite animation and the compose clock would never idle.
    private fun setScreen(darkTheme: Boolean) {
        composeTestRule.setContent {
            CrumbsTheme(darkTheme = darkTheme) {
                DeleteAccountScreen(
                    isInProgress = false,
                    errorMessage = null,
                    onConfirmDelete = {},
                    onErrorDismiss = {},
                )
            }
        }
    }

    private fun openConfirmDialog() {
        composeTestRule.onNodeWithTag("delete-account-open-dialog").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("delete-account-confirm-dialog").assertIsDisplayed()
    }

    @Test
    fun deleteAccount_default_light() {
        setScreen(darkTheme = false)
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/DeleteAccountScreen_default_light.png", options)
    }

    @Test
    fun deleteAccount_confirm_light() {
        setScreen(darkTheme = false)
        openConfirmDialog()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/DeleteAccountScreen_confirm_light.png", options)
    }

    @Test
    fun deleteAccount_confirm_dark() {
        setScreen(darkTheme = true)
        openConfirmDialog()
        composeTestRule
            .onRoot()
            .captureRoboImage("src/test/screenshots/DeleteAccountScreen_confirm_dark.png", options)
    }
}
