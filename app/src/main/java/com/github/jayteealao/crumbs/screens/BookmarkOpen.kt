package com.github.jayteealao.crumbs.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.github.jayteealao.crumbs.Screens
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import timber.log.Timber

/**
 * What a tap on a bookmark card does. One decision shared by every feed surface, so the
 * Twitter tab, the All tab, and search cannot drift apart.
 */
sealed interface TapAction {
    /** Navigate to the in-app detail screen for [bookmarkId]. */
    data class OpenDetail(
        val bookmarkId: String,
    ) : TapAction

    /** Start the system view intent on [url] (the chooser or the default handler). */
    data class ViewExternal(
        val url: String,
    ) : TapAction
}

/**
 * A tap on a Twitter-source card opens the in-app detail screen; a Reddit card keeps the
 * system view intent. The `when` is exhaustive, so a new [BookmarkSource] fails to compile
 * here until it decides.
 */
fun tapActionFor(bookmark: Bookmark): TapAction =
    when (bookmark.source) {
        BookmarkSource.Twitter -> TapAction.OpenDetail(bookmark.id)
        BookmarkSource.Reddit -> TapAction.ViewExternal(bookmark.sourceUrl)
    }

/** The navigation route for the detail screen of [bookmarkId]; the one place the route text lives. */
fun detailRoute(bookmarkId: String): String = "${Screens.THREADDETAIL.name}?bookmarkId=$bookmarkId"

/**
 * Starts `ACTION_VIEW` on [url]. A missing handler is logged, not thrown, so a tap on a
 * device with no browser never crashes the screen.
 */
fun openExternal(
    context: Context,
    url: String,
) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
        .onFailure { Timber.w(it, "No activity to open: $url") }
}
