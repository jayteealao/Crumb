package com.github.jayteealao.crumbs.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import timber.log.Timber

/**
 * The ONE outbound launcher for every surface (feed cards, link previews, quoted
 * sub-cards, long-press "Open", the Reddit tab). `ACTION_VIEW` + `CATEGORY_BROWSABLE`
 * so a link always resolves to a browser-capable handler, with an
 * ActivityNotFound guard: a device without a browser logs instead of crashing the
 * screen. Feature modules and the app module all call this so the guard and the
 * category cannot drift between call sites.
 */
fun openExternalUrl(
    context: Context,
    url: String,
) {
    val uri = Uri.parse(url)
    // Bookmark URLs come from tweets: only web links are opened, never an
    // intent:, file: or app-specific scheme.
    if (uri.scheme?.lowercase() !in setOf("http", "https")) {
        Timber.w("Refusing to open a non-web link")
        return
    }
    val intent =
        Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
    runCatching { context.startActivity(intent) }
        .onFailure { Timber.w(it, "No activity to open: $url") }
}

/**
 * The ONE share launcher: `ACTION_SEND` text/plain of [url] behind a chooser titled
 * [chooserTitle]. Guarded like [openExternalUrl].
 */
fun shareUrl(
    context: Context,
    url: String,
    chooserTitle: String,
) {
    val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
    runCatching { context.startActivity(Intent.createChooser(shareIntent, chooserTitle)) }
        .onFailure { Timber.w(it, "No activity to share: $url") }
}
