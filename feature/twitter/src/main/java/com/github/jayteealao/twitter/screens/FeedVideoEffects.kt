package com.github.jayteealao.twitter.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The effects every feed runs while it can bind the shared inline-video player: the Twitter
 * tab and the All tab's Twitter section both host the same [BookmarksViewModel] player, so
 * both run one copy of this.
 *
 * - Background / foreground: forwards ON_PAUSE / ON_RESUME to the view model so playback
 *   pauses and resumes with the app.
 * - Scroll-away: when the active video's row leaves [lazyListState]'s visible items, the
 *   surface is detached and playback stops, so the feed never keeps an off-screen player
 *   alive (the single-player memory invariant). A tab switch enters composition with no
 *   visible items on its first frame, so the active video is cleared there too.
 *
 * @param viewModel The feed view model that owns the shared player.
 * @param lazyListState The hosting list, hoisted so the visible-item check reads it.
 * @param activeVideoId Tweet id of the single active inline video, or null when none is playing.
 */
@Composable
fun FeedVideoEffects(
    viewModel: BookmarksViewModel,
    lazyListState: LazyListState,
    activeVideoId: String?,
) {
    // Background/foreground → pause/resume the shared player on ON_PAUSE/ON_RESUME.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> viewModel.onAppPaused()
                    Lifecycle.Event.ON_RESUME -> viewModel.onAppResumed()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // When the active video scrolls out of view, detach the surface + stop playback so the
    // feed never keeps an off-screen player alive (the single-player memory invariant).
    LaunchedEffect(activeVideoId) {
        val id = activeVideoId ?: return@LaunchedEffect
        snapshotFlow { lazyListState.layoutInfo.visibleItemsInfo.any { it.key == id } }
            .distinctUntilChanged()
            .collect { visible -> if (!visible) viewModel.clearActiveVideo() }
    }
}
