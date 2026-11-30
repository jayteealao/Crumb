package com.github.jayteealao.crumbs.screens

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.navigation.NavHostController
import com.github.jayteealao.crumbs.Screens
import com.github.jayteealao.twitter.oauth.OAuthResult
import com.github.jayteealao.twitter.oauth.TwitterOAuthCoordinator
import com.github.jayteealao.twitter.screens.BookmarksViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Session-scoped flag tracking whether the user dismissed the blocking
 * onboarding step with "Skip for now". Singleton so the NavHost route
 * guard reads the same flag the ConnectXRoute writes.
 */
@Singleton
class ConnectXSkipState
    @Inject
    constructor() {
        @Volatile var skipped: Boolean = false
    }

@HiltViewModel
class ConnectXViewModel
    @Inject
    constructor(
        val skipState: ConnectXSkipState,
    ) : ViewModel()

/**
 * Navigation entry point for the ConnectX destination. Launches the Twitter OAuth Custom Tabs
 * flow via [TwitterOAuthCoordinator] and navigates home on success or shows the failure inline.
 *
 * @param navController Used to navigate back to Home on OAuth success or after the user skips.
 * @param twitterOAuthCoordinator Drives the Custom Tabs OAuth launch and emits [OAuthResult] events.
 * @param bookmarksViewModel Refreshes sync status after a successful connection.
 * @param viewModel Holds the session-scoped [ConnectXSkipState] flag written on skip.
 */
@Composable
fun ConnectXRoute(
    navController: NavHostController,
    twitterOAuthCoordinator: TwitterOAuthCoordinator,
    bookmarksViewModel: BookmarksViewModel,
    viewModel: ConnectXViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var connecting by remember { mutableStateOf(false) }
    // Shown inline on the screen until the next attempt: a Toast vanished in a few
    // seconds and left this blocking screen with no trace of what went wrong.
    var connectError by remember { mutableStateOf<String?>(null) }

    // Closing the consent tab (or pressing Back in it) brings the app back with no
    // result, which left the button stuck on CONNECTING. When the app returns from
    // the tab still waiting, give a late redirect a moment to arrive, then re-enable
    // the button.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var leftForConsent = false
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        if (connecting) leftForConsent = true
                    }

                    Lifecycle.Event.ON_RESUME -> {
                        if (connecting && leftForConsent) {
                            leftForConsent = false
                            coroutineScope.launch {
                                delay(CONSENT_RETURN_GRACE_MS)
                                connecting = false
                            }
                        }
                    }

                    else -> {
                        Unit
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Observe coordinator results; navigate forward on success.
    LaunchedEffect(twitterOAuthCoordinator) {
        twitterOAuthCoordinator.results.collect { result ->
            connecting = false
            // Replayed results (redirect delivered to a fresh activity instance) are handled
            // here exactly once; consume so a later re-entry does not replay them.
            twitterOAuthCoordinator.consume()
            when (result) {
                is OAuthResult.Success -> {
                    // No toast: the feed starts its first sync on arrival and shows the
                    // refresh indicator while bookmarks load.
                    bookmarksViewModel.refreshSyncStatus()
                    navController.navigate(Screens.HOMESCREEN.screenRoute(false)) {
                        popUpTo(Screens.CONNECTX.name) { inclusive = true }
                    }
                }

                is OAuthResult.Failure -> {
                    Timber.w("OAuth failure: ${result.reason}")
                    connectError =
                        when (result.reason) {
                            OAuthResult.Failure.REASON_UNAUTHENTICATED -> "Sign in to connect X. Please sign in first."
                            else -> "Couldn't connect to X. Please try again."
                        }
                }
            }
        }
    }

    ConnectXOnboardingScreen(
        connecting = connecting,
        error = connectError,
        onConnect = {
            val activity = context as? Activity ?: return@ConnectXOnboardingScreen
            connectError = null
            connecting = true
            coroutineScope.launch {
                runCatching { twitterOAuthCoordinator.launchAuthorize(activity) }
                    .onFailure {
                        connecting = false
                        connectError = "Couldn't open X sign-in. Please try again."
                    }
            }
        },
        onSkip = {
            viewModel.skipState.skipped = true
            navController.navigate(Screens.HOMESCREEN.screenRoute(false)) {
                popUpTo(Screens.CONNECTX.name) { inclusive = true }
            }
        },
    )
}

/** How long a return from the consent tab waits for a late redirect before re-enabling CONNECT. */
private const val CONSENT_RETURN_GRACE_MS = 1_500L
