package com.github.jayteealao.crumbs.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsStroke

/**
 * The pull-to-refresh indicator of the design system: a square, ink-stroked tile
 * with the Crumbs progress mark, in place of Material's rounded, elevated disc.
 * It follows the pull ([PullToRefreshState.distanceFraction]) and stays parked
 * below the top edge while [isRefreshing].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrumbsPullToRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCrumbsColors.current
    val stroke = LocalCrumbsStroke.current
    val fraction = if (isRefreshing) 1f else state.distanceFraction.coerceIn(0f, 1f)
    if (fraction == 0f) return
    Box(
        modifier =
            modifier
                .graphicsLayer {
                    // Slide in from above the top edge to its resting offset.
                    translationY = (fraction * (TILE.toPx() + REST.toPx())) - TILE.toPx()
                    alpha = fraction
                }.size(TILE)
                .background(colors.surface)
                .border(stroke.regular, colors.ink)
                .testTag("pull-to-refresh-indicator"),
        contentAlignment = Alignment.Center,
    ) {
        CrumbsProgressIndicator(
            size = ProgressSize.Small,
            progress = if (isRefreshing) null else fraction,
        )
    }
}

private val TILE = 40.dp
private val REST = 16.dp
