package com.github.jayteealao.crumbs.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.github.jayteealao.crumbs.Screens
import com.github.jayteealao.crumbs.auth.SessionViewModel
import com.github.jayteealao.crumbs.data.BannerState
import com.github.jayteealao.crumbs.data.SnackbarBus
import com.github.jayteealao.crumbs.data.SnackbarEvent
import com.github.jayteealao.crumbs.data.SyncErrorBus
import com.github.jayteealao.crumbs.data.SyncErrorEvent
import com.github.jayteealao.crumbs.data.shareUrl
import com.github.jayteealao.crumbs.designsystem.components.BookmarkAction
import com.github.jayteealao.crumbs.designsystem.components.BookmarkActionsOverlay
import com.github.jayteealao.crumbs.designsystem.components.BottomNavTab
import com.github.jayteealao.crumbs.designsystem.components.rememberLongPressState
import com.github.jayteealao.crumbs.models.Bookmark
import com.github.jayteealao.crumbs.models.BookmarkSource
import com.github.jayteealao.reddit.screens.RedditBookmarksRoute
import com.github.jayteealao.reddit.screens.RedditViewModel
import com.github.jayteealao.twitter.data.TwitterSnackbarEvent
import com.github.jayteealao.twitter.screens.BookmarksViewModel
import com.github.jayteealao.twitter.screens.LoginViewModel
import com.github.jayteealao.twitter.screens.TwitterBookmarksRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Holder Hilt-provided services for HomeRoute. Lives at the route scope so that
 * tab-switching does not tear down event collectors.
 */
@HiltViewModel
class HomeServicesViewModel
    @Inject
    constructor(
        val syncErrorBus: SyncErrorBus,
        val snackbarBus: SnackbarBus,
    ) : ViewModel()

/**
 * Navigation entry point for the home destination. Wires Hilt ViewModels to [HomeScreen] and
 * coordinates cross-tab concerns such as reconnect banners, snackbar feedback, filter state, and
 * the long-press [BookmarkActionsOverlay] shared by the Twitter, Reddit, and All tabs.
 *
 * @param navController Used to navigate to Search, ConnectX, and OAuth redirect destinations.
 * @param twitterAuthCode OAuth authorization code forwarded from the deep-link intent, if present.
 * @param loginViewModel Provides Twitter access-token availability and user info.
 * @param redditViewModel Provides Reddit access-token availability, filter state, and auth intent.
 * @param bookmarksViewModel Provides Twitter bookmark paging, filter state, and sync status.
 * @param services Hilt-scoped holder for [SyncErrorBus] and [SnackbarBus] whose lifetimes must
 *   outlive individual tab recompositions.
 */
@Composable
fun HomeRoute(
    navController: NavController,
    twitterAuthCode: String = "",
    loginViewModel: LoginViewModel = hiltViewModel(),
    redditViewModel: RedditViewModel = hiltViewModel(),
    bookmarksViewModel: BookmarksViewModel = hiltViewModel(),
    services: HomeServicesViewModel = hiltViewModel(),
    sessionViewModel: SessionViewModel = hiltViewModel(),
) {
    val context = LocalContext.current

    // Saveable so a return from the tweet detail lands on the tab the user left: the NavHost
    // removes this destination from composition while the detail is on top.
    var selectedTab by rememberSaveable { mutableStateOf(BottomNavTab.TWITTER) }
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var twitterBanner by remember { mutableStateOf<BannerState?>(null) }
    var redditBanner by remember { mutableStateOf<BannerState?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    // One long-press state for every tab: the three feed routes report the press and the
    // overlay is composed once, above the home chrome, through HomeScreen's actionsOverlay slot.
    val lps = rememberLongPressState()

    // POST_NOTIFICATIONS (API 33+) launcher. The outcome is best-effort: whether the
    // user grants or denies, the sync still runs — only the shade entry depends on it.
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { /* no-op: degrade gracefully on deny */ }

    // collectAsStateWithLifecycle stops collecting when the route goes off-
    // screen (e.g. settings deep-link) so background flows don't keep waking
    // the route just to drop emissions on the floor.
    val twitterFilter by bookmarksViewModel.filter.collectAsStateWithLifecycle()
    val redditFilter by redditViewModel.filter.collectAsStateWithLifecycle()
    // Firebase-derived signed-in signal — single source of truth for all HomeRoute
    // effects that previously keyed on the legacy Twitter access-token flag.
    val isSignedIn by sessionViewModel.isSignedIn.collectAsStateWithLifecycle()
    val redditAccess by redditViewModel.isAccessTokenAvailable.collectAsStateWithLifecycle()
    val syncStatus by bookmarksViewModel.syncStatus.collectAsStateWithLifecycle()
    // Live Twitter feed count for the SAVED header; tracks the active tag/type filter.
    val twitterCount by bookmarksViewModel.itemCount.collectAsStateWithLifecycle()
    // Completeness-reconcile signal: true while a fill sync is in flight after detecting
    // local < server. Guarded on twitterLinked at the HomeUiState construction site so a
    // brief sign-in race cannot flash "CATCHING UP" before syncStatus resolves.
    val isSyncIncomplete by bookmarksViewModel.isSyncIncomplete.collectAsStateWithLifecycle()
    // User tags per source, surfaced as the Tags section in the filter overlay.
    // Loads asynchronously at VM init; the section appears on the next emission.
    val twitterAllTags by bookmarksViewModel.allTags.collectAsStateWithLifecycle()
    val redditAllTags by redditViewModel.allTags.collectAsStateWithLifecycle()
    // Per-bookmark tags for the long-press overlay's CURRENT TAGS row, one map per source.
    val twitterTagsMap by bookmarksViewModel.tagsForTweet.collectAsStateWithLifecycle()
    val redditTagsMap by redditViewModel.tagsForItem.collectAsStateWithLifecycle()

    // Reconnect banner reflects sync_status.linked from the server doc; takes
    // precedence over the legacy 401 banner because the new server-driven
    // flow makes the device's access-token state irrelevant.
    LaunchedEffect(syncStatus?.linked, syncStatus?.lastError) {
        val linked = syncStatus?.linked
        if (linked == false) {
            // RECONNECT only when the server recorded a failure (revoked or expired
            // access); a never-linked or deliberately disconnected account is asked
            // to CONNECT.
            twitterBanner =
                if (syncStatus?.lastError.isNullOrBlank()) {
                    BannerState(
                        source = BookmarkSource.Twitter,
                        kicker = "CONNECT X",
                        detail = "Connect X to sync your bookmarks",
                        ctaLabel = "CONNECT",
                    )
                } else {
                    xReconnectBanner
                }
        } else if (linked == true) {
            twitterBanner = null
        }
    }

    // Surface triggerPoll feedback (debounce / in-progress) as snackbars on
    // the home host so the user sees pull-to-refresh outcomes. collectLatest (not
    // collect) cancels an in-flight showSnackbar when a newer event arrives, so a
    // superseded transient "Fetching…" is dropped instead of queuing behind a
    // long-lived snackbar (e.g. "BOOKMARK DELETED").
    LaunchedEffect(Unit) {
        bookmarksViewModel.snackbarEvents.collectLatest { event ->
            val message =
                when (event) {
                    is TwitterSnackbarEvent.Debounced -> {
                        val secs = event.retryAfterSeconds ?: 60
                        "FETCH PAUSED. TRY AGAIN IN $secs SECONDS."
                    }

                    is TwitterSnackbarEvent.InProgress -> {
                        "Fetching your bookmarks..."
                    }

                    is TwitterSnackbarEvent.GenericFailure -> {
                        "Couldn't fetch bookmarks. Please try again."
                    }
                }
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Re-keyed on Firebase auth rather than the legacy Twitter token: a signed-in
    // Firebase session is the authoritative signal that the user has an active account.
    LaunchedEffect(isSignedIn) {
        if (isSignedIn) {
            twitterBanner = null
            // Drop the replay slot so a warm-start subscription does not
            // resurrect the stale auth event the next time the route mounts.
            services.syncErrorBus.clear()
        }
    }

    // Ask once for POST_NOTIFICATIONS the first time the user reaches the feed with a
    // Firebase session, so sync-progress and completion notifications are visible. One-shot
    // and API-gated; the foreground-service notification runs without the grant, so a
    // denial only suppresses the shade entry — the sync itself is unaffected.
    LaunchedEffect(isSignedIn) {
        if (isSignedIn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            maybeRequestPostNotifications(context, notificationPermissionLauncher)
        }
    }
    // Cold-start completeness check: once per authenticated session, compare local Room count
    // against the Firestore server total and re-kick the sync if short. Keyed on isSignedIn
    // so it fires on sign-in and is a no-op (AtomicBoolean gate) on tab switches or
    // recompositions within the same session. Independent of the other LaunchedEffect(isSignedIn)
    // blocks; each key is evaluated independently by the Compose runtime.
    LaunchedEffect(isSignedIn) {
        if (isSignedIn) bookmarksViewModel.checkAndReconcile()
    }
    // The Twitter feed gate (sync_status.linked) is otherwise read only at ViewModel creation
    // and on ON_START. A first sign-in completes inside the same activity start (the account
    // sheet and the notification prompt only pause the activity), so both reads ran with no
    // user and the feed stayed on the CONNECT empty state over a fully synced corpus until the
    // app was backgrounded. Re-read it whenever a Firebase session appears.
    RefreshSyncStatusOnSignIn(isSignedIn = isSignedIn, refresh = bookmarksViewModel::refreshSyncStatus)

    LaunchedEffect(redditAccess) {
        if (redditAccess) {
            redditBanner = null
            services.syncErrorBus.clear()
        }
    }

    // derivedStateOf collapses transitive recompositions: callers reading
    // activeFilter/activeBanner only invalidate when the *resolved* value
    // changes, not on every twitter/reddit emission.
    val activeFilter by remember {
        derivedStateOf {
            when (selectedTab) {
                BottomNavTab.TWITTER -> twitterFilter
                BottomNavTab.REDDIT -> redditFilter
                BottomNavTab.ALL -> twitterFilter
                BottomNavTab.MAP -> twitterFilter
            }
        }
    }
    val activeBanner by remember {
        derivedStateOf {
            when (selectedTab) {
                BottomNavTab.TWITTER -> twitterBanner
                BottomNavTab.REDDIT -> redditBanner
                else -> null
            }
        }
    }
    // Tab-aware SAVED count: Twitter (and the Twitter-backed ALL/MAP tabs) report the
    // live Twitter feed count; Reddit has no count wired and keeps the legacy `000`.
    // The feed shows saved X bookmarks whether or not X is currently linked, so the
    // header counts them in both states too.
    val activeCount by remember {
        derivedStateOf {
            resolveSavedCount(
                tab = selectedTab,
                twitterCount = twitterCount,
            )
        }
    }
    // Tags follow the same tab routing as the filter: Reddit reads its own tag
    // set; Twitter/All/Map share the Twitter (bookmarks) tag set.
    val activeAllTags by remember {
        derivedStateOf {
            when (selectedTab) {
                BottomNavTab.REDDIT -> redditAllTags
                else -> twitterAllTags
            }
        }
    }

    LaunchedEffect(Unit) {
        services.syncErrorBus.events.collect { event ->
            when (event) {
                // The same banner as a server-reported revoke: one name, one message.
                is SyncErrorEvent.TwitterAuth401 -> {
                    twitterBanner = xReconnectBanner
                }

                is SyncErrorEvent.RedditAuth401 -> {
                    redditBanner =
                        BannerState(
                            source = BookmarkSource.Reddit,
                            kicker = "ERR · RECONNECT REDDIT",
                            detail = "Reddit session expired. Tap to reconnect.",
                            ctaLabel = "RECONNECT",
                        )
                }

                is SyncErrorEvent.Other -> {
                    Unit
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        services.snackbarBus.events.collect { event ->
            when (event) {
                is SnackbarEvent.UndoableDelete -> {
                    val result =
                        snackbarHostState.showSnackbar(
                            message = "BOOKMARK DELETED",
                            actionLabel = "UNDO",
                            duration = SnackbarDuration.Short,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        when (event.source) {
                            BookmarkSource.Twitter -> bookmarksViewModel.undoDelete(event.id)
                            BookmarkSource.Reddit -> redditViewModel.undoDelete(event.id)
                        }
                    }
                }
            }
        }
    }

    HomeScreen(
        uiState =
            HomeUiState(
                selectedTab = selectedTab,
                isSearchActive = isSearchActive,
                searchQuery = searchQuery,
                selectedFilterChipIds = filterChipIdsFor(activeFilter),
                bannerState = activeBanner,
                itemCount = activeCount,
                // Guard on twitterLinked: the reconciler requires auth; showing "CATCHING UP"
                // before syncStatus resolves would be misleading.
                isSyncIncomplete = isSyncIncomplete && syncStatus?.linked == true,
            ),
        onTabSelected = { selectedTab = it },
        onSearchQueryChange = { searchQuery = it },
        onSearchActiveChange = { active ->
            isSearchActive = active
            if (active) {
                navController.navigate(Screens.SEARCHSCREEN.name)
            }
        },
        onChipToggled = { id ->
            // Tag chip ids are namespaced `tag:<name>`; dispatchChipToggle strips the prefix and
            // routes to the tag filter, while bare type ids route to the type filter. Per-tab
            // routing follows the existing pattern: Reddit -> redditViewModel, else bookmarksViewModel.
            dispatchChipToggle(
                chipId = id,
                onType = { typeId ->
                    when (selectedTab) {
                        BottomNavTab.TWITTER, BottomNavTab.ALL, BottomNavTab.MAP -> bookmarksViewModel.onTypeChipToggled(typeId)
                        BottomNavTab.REDDIT -> redditViewModel.onTypeChipToggled(typeId)
                    }
                },
                onTag = { tag ->
                    when (selectedTab) {
                        BottomNavTab.REDDIT -> redditViewModel.onTagToggled(tag)
                        else -> bookmarksViewModel.onTagToggled(tag)
                    }
                },
            )
        },
        onSortClick = { /* sort dialog deferred to a follow-up slice */ },
        onBannerCta = {
            when (activeBanner?.source) {
                // X reconnect routes through the dedicated ConnectX destination
                // so the Custom Tabs + deep-link round-trip lives in one place.
                BookmarkSource.Twitter -> {
                    navController.navigate(Screens.CONNECTX.name)
                }

                BookmarkSource.Reddit -> {
                    val intent: Intent? = redditViewModel.authIntent()
                    intent?.let {
                        try {
                            context.startActivity(it)
                        } catch (e: ActivityNotFoundException) {
                            Timber.e(e, "No activity to handle OAuth intent")
                            snackbarScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = "NO BROWSER FOUND. INSTALL A WEB BROWSER TO OPEN LINKS.",
                                    duration = SnackbarDuration.Long,
                                )
                            }
                        }
                    }
                }

                null -> {
                    Unit
                }
            }
        },
        snackbarHostState = snackbarHostState,
        allTags = activeAllTags,
        actionsOverlay = {
            val activeBookmark = lps.bookmark
            val currentTags =
                activeBookmark?.let { b ->
                    when (b.source) {
                        BookmarkSource.Twitter -> twitterTagsMap[b.id]
                        BookmarkSource.Reddit -> redditTagsMap[b.id]
                    }
                } ?: emptyList()
            BookmarkActionsOverlay(
                visible = activeBookmark != null,
                bookmark = activeBookmark,
                currentTags = currentTags.toImmutableList(),
                // The tab-routed tag set: Reddit's own on the Reddit tab, the Twitter set
                // elsewhere, which is what each tab suggested before the overlay was shared.
                availableTags = activeAllTags.toImmutableList(),
                onDismiss = { lps.dismiss() },
                onActionSelect = { action ->
                    val b = activeBookmark ?: return@BookmarkActionsOverlay
                    // Dismiss the overlay before running the action so it doesn't linger
                    // on screen behind the launched intent / completed mutation.
                    lps.dismiss()
                    when (action) {
                        BookmarkAction.Tag -> {
                            Unit
                        }

                        // handled inside the overlay (tag editor)
                        BookmarkAction.Open -> {
                            Timber.d("Home long-press: OPEN")
                            openExternal(context, b.sourceUrl)
                        }

                        BookmarkAction.Share -> {
                            Timber.d("Home long-press: SHARE")
                            val chooserTitle =
                                when (b.source) {
                                    BookmarkSource.Twitter -> "Share tweet"
                                    BookmarkSource.Reddit -> "Share post"
                                }
                            shareUrl(context, b.sourceUrl, chooserTitle)
                        }

                        BookmarkAction.Delete -> {
                            Timber.d("Home long-press: DELETE")
                            when (b.source) {
                                BookmarkSource.Twitter -> bookmarksViewModel.softDelete(b.id)
                                BookmarkSource.Reddit -> redditViewModel.softDelete(b.id)
                            }
                        }
                    }
                },
                onTagsSave = { tags ->
                    // Source-route the save so Reddit tags do not land in the Twitter
                    // cross-ref (whose FK to tweetEntity would crash).
                    val b = activeBookmark ?: return@BookmarkActionsOverlay
                    when (b.source) {
                        BookmarkSource.Twitter -> bookmarksViewModel.saveTags(b.id, tags.toList())
                        BookmarkSource.Reddit -> redditViewModel.saveTags(b.id, tags.toList())
                    }
                },
            )
        },
    ) { tab, padding ->
        val onLongPress: (Bookmark, Offset) -> Unit = { bookmark, offset ->
            lps.bookmark = bookmark
            lps.anchor = offset
        }
        when (tab) {
            BottomNavTab.TWITTER -> {
                TwitterBookmarksRoute(
                    navController = navController,
                    contentPadding = padding,
                    twitterAuthCode = twitterAuthCode,
                    bookmarksViewModel = bookmarksViewModel,
                    loginViewModel = loginViewModel,
                    onLongPress = onLongPress,
                    // The feature module cannot see the app nav graph, so it reports the tap
                    // and the route text is built here, in the one place that owns it.
                    onOpenDetail = { id -> navController.navigate(detailRoute(id)) },
                )
            }

            BottomNavTab.REDDIT -> {
                RedditBookmarksRoute(
                    navController = navController,
                    contentPadding = padding,
                    redditViewModel = redditViewModel,
                    onLongPress = onLongPress,
                )
            }

            BottomNavTab.ALL -> {
                AllBookmarksRoute(
                    contentPadding = padding,
                    bookmarksViewModel = bookmarksViewModel,
                    redditViewModel = redditViewModel,
                    onLongPress = onLongPress,
                    navController = navController,
                )
            }

            BottomNavTab.MAP -> {
                MapViewRoute(contentPadding = padding)
            }
        }
    }
}

/**
 * SAVED-header count for the active [tab]. Reddit has no count wired and always reports 0; the
 * X-backed tabs (Twitter/All/Map) report [twitterCount], the X bookmarks on the device. They are
 * counted while X is unlinked too, because the feed keeps showing them then (sign-out wipes them,
 * so they always belong to the signed-in account). Pure so it is unit-testable without Compose.
 */
internal fun resolveSavedCount(
    tab: BottomNavTab,
    twitterCount: Int,
): Int =
    when (tab) {
        BottomNavTab.REDDIT -> 0

        BottomNavTab.TWITTER,
        BottomNavTab.ALL,
        BottomNavTab.MAP,
        -> twitterCount
    }

private const val SYNC_NOTIFICATION_PREFS = "sync_notification_prefs"
private const val KEY_POST_NOTIFICATIONS_ASKED = "post_notifications_asked"

/**
 * Request POST_NOTIFICATIONS at most once. No-ops when the grant already exists or
 * when we have asked before (a persisted flag), so the prompt never nags — the user
 * can still enable notifications from system settings. Caller must gate on
 * [Build.VERSION_CODES.TIRAMISU]; below that the permission does not exist.
 */
private fun maybeRequestPostNotifications(
    context: Context,
    launcher: ManagedActivityResultLauncher<String, Boolean>,
) {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        == PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    val prefs = context.getSharedPreferences(SYNC_NOTIFICATION_PREFS, Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_POST_NOTIFICATIONS_ASKED, false)) return
    prefs.edit().putBoolean(KEY_POST_NOTIFICATIONS_ASKED, true).apply()
    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
}

/**
 * Calls [refresh] each time [isSignedIn] becomes true, including on first composition with a
 * session already present. Used to re-read the Twitter feed gate once a Firebase user exists.
 */
@Composable
internal fun RefreshSyncStatusOnSignIn(
    isSignedIn: Boolean,
    refresh: () -> Unit,
) {
    LaunchedEffect(isSignedIn) {
        if (isSignedIn) refresh()
    }
}

/** The banner for X access that was revoked or has expired. */
private val xReconnectBanner =
    BannerState(
        source = BookmarkSource.Twitter,
        kicker = "RECONNECT X",
        detail = "Your X connection needs renewing",
        ctaLabel = "RECONNECT",
    )
