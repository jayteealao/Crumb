package com.github.jayteealao.crumbs.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.components.ButtonStyle
import com.github.jayteealao.crumbs.designsystem.components.CrumbsButton
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsSpacing
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsTypography

/**
 * Blocking onboarding surface shown when the user is signed in but has not yet linked their X
 * account. Prompts the user to start the X OAuth flow or skip for now.
 *
 * @param onConnect Called when the user taps "Connect X"; the route launches Custom Tabs OAuth.
 * @param onSkip Called when the user taps "Skip for now"; sets the session skip flag and navigates home.
 * @param connecting `true` while the OAuth flow is in progress; disables the connect button and
 *   updates its label to "CONNECTING...".
 * @param error The last attempt's failure, shown under the button until the next attempt.
 */
@Composable
fun ConnectXOnboardingScreen(
    onConnect: () -> Unit,
    onSkip: () -> Unit,
    connecting: Boolean = false,
    error: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCrumbsColors.current
    val typography = LocalCrumbsTypography.current
    val spacing = LocalCrumbsSpacing.current
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.background)
                .padding(horizontal = spacing.xl, vertical = spacing.xxl)
                .testTag("connect-x-screen"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            text = "CONNECT X",
            style = typography.displaySmall,
            color = colors.ink,
            modifier = Modifier.testTag("connect-x-kicker"),
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            text = "Authorize Crumbs to read your X bookmarks. Your credentials are never stored on your device.",
            style = typography.bodyMono,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(spacing.xxl))
        CrumbsButton(
            onClick = onConnect,
            text = if (connecting) "CONNECTING..." else "CONNECT X",
            enabled = !connecting,
            modifier = Modifier.testTag("connect-x-button"),
        )
        if (error != null) {
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = error,
                style = typography.bodyMono,
                color = colors.error,
                modifier =
                    Modifier
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("connect-x-error"),
            )
        }
        Spacer(Modifier.height(spacing.md))
        CrumbsButton(
            onClick = onSkip,
            text = "SKIP FOR NOW",
            style = ButtonStyle.Ghost,
            modifier = Modifier.testTag("connect-x-skip"),
        )
    }
}
