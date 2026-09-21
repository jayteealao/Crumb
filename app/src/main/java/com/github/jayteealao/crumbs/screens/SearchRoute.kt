package com.github.jayteealao.crumbs.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController

/**
 * Navigation entry point for the search destination. Hoists [SearchViewModel] state into
 * [SearchScreen] and routes user actions back to the VM or the navigation graph. A tap on a
 * Twitter hit opens the in-app tweet detail; a Reddit hit opens via Intent.ACTION_VIEW.
 *
 * @param navController Used to pop back to the home feed or navigate forward to ThreadDetail.
 * @param viewModel Provides query state, search results, and recent-search history.
 */
@Composable
fun SearchRoute(
    navController: NavController,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val query by viewModel.query.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val recent by viewModel.recentSearches.collectAsStateWithLifecycle()

    SearchScreen(
        query = query,
        uiState = uiState,
        recentSearches = recent,
        onQueryChange = viewModel::onQueryChanged,
        onSubmit = viewModel::onSearchSubmitted,
        onBack = { navController.popBackStack() },
        onRecentSelected = viewModel::onRecentSearchSelected,
        onBookmarkClick = { bookmark ->
            viewModel.onSearchSubmitted()
            when (val action = tapActionFor(bookmark)) {
                is TapAction.OpenDetail -> navController.navigate(detailRoute(action.bookmarkId))
                is TapAction.ViewExternal -> openExternal(context, action.url)
            }
        },
    )
}
