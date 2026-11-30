package com.github.jayteealao.crumbs.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.github.jayteealao.crumbs.Screens
import com.github.jayteealao.twitter.screens.BookmarksViewModel
import com.github.jayteealao.twitter.screens.DisconnectEvent

/**
 * Navigation entry point for the settings destination. Observes sync status from
 * [BookmarksViewModel] and handles the disconnect flow, navigating to the ConnectX screen
 * after a successful disconnect event.
 *
 * @param navController Used to navigate to ConnectX and clear the settings back-stack entry after disconnect.
 * @param bookmarksViewModel Provides sync status and the disconnect action for the X account.
 */
@Composable
fun SettingsRoute(
    navController: NavHostController,
    bookmarksViewModel: BookmarksViewModel,
) {
    val syncStatus by bookmarksViewModel.syncStatus.collectAsStateWithLifecycle()
    var disconnecting by remember { mutableStateOf(false) }
    var disconnectError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        bookmarksViewModel.disconnectEvents.collect { event ->
            disconnecting = false
            when (event) {
                is DisconnectEvent.Success -> {
                    navController.navigate(Screens.CONNECTX.name) {
                        popUpTo(Screens.SETTINGS.name) { inclusive = true }
                    }
                }

                // A failed disconnect is privacy-relevant: say so, and keep the person
                // here to retry (the account is still connected).
                is DisconnectEvent.Failure -> {
                    disconnectError = "Couldn't disconnect X. Check your connection and try again."
                }
            }
        }
    }

    SettingsScreen(
        syncStatus = syncStatus,
        disconnecting = disconnecting,
        disconnectError = disconnectError,
        onDisconnectClick = {
            disconnectError = null
            disconnecting = true
            bookmarksViewModel.disconnectX()
        },
        onConnectClick = { navController.navigate(Screens.CONNECTX.name) },
        onDeleteAccountClick = {
            navController.navigate(Screens.DELETE_ACCOUNT.name)
        },
    )
}
