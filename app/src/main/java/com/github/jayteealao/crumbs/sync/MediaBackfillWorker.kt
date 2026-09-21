package com.github.jayteealao.crumbs.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import timber.log.Timber
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Tally for one backfill sweep pass: how many tweets were processed, how many carried data
 * back, whether the bound was hit, and the keyset cursor to RESUME from next time (the last
 * id processed; empty when the sweep drained to the end).
 */
internal data class SweepResult(
    val processed: Int,
    val recovered: Int,
    val capped: Boolean,
    val lastCursor: String = "",
)

/**
 * One-time legacy-corpus repair for bookmarks synced before the cloud poll wrote the
 * full entity set. Despite the name (kept so the WorkManager unique-work name and the
 * SharedPreferences generation flag stay stable across installs), it runs FOUR sweeps,
 * each re-pulling one kind of missing data from Firestore idempotently
 * (IGNORE-on-conflict) via the corresponding
 * [com.github.jayteealao.twitter.data.Repository] re-fetch:
 *  - media-less tweets → `refetchTweetMedia` (photo/video rows);
 *  - video tweets with no stream variants → `refetchTweetMedia`;
 *  - external-link tweets with no resolved preview → `refetchTweetLinks`;
 *  - quote tweets whose quoted body never landed → `refetchTweetQuotes`.
 * A fifth legacy repair belongs here as another sweep, not in a new worker. When data
 * lands, Room's InvalidationTracker re-emits the card (and the IMAGE / ARTICLE type
 * filters and counts complete for those tweets).
 *
 * Runs exactly once per install: a SharedPreferences flag (set on a successful
 * sweep) short-circuits every later enqueue. Mirrors [TwitterSyncWorker]'s
 * EntryPoint + default-WorkerFactory pattern (no Hilt WorkerFactory). Each sweep is
 * bounded ([MAX_BACKFILL_TWEETS]) and network-constrained so it cannot fan out
 * unboundedly; a cap hit is logged rather than silently truncated, and the per-sweep
 * keyset cursor is PERSISTED so the next attempt resumes where this one stopped.
 * Without that, the media-less and external-link page queries — whose result sets
 * keep genuinely text-only / link-less tweets after a no-op re-fetch — would re-pull
 * the same first 500 tweets' full entity sets on every retry, forever.
 */
class MediaBackfillWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val entry = EntryPointAccessors.fromApplication(ctx, SyncEntryPoint::class.java)
        val uid =
            entry
                .authGateway()
                .currentUser.value
                ?.uid
        if (uid.isNullOrEmpty()) {
            // No signed-in user yet — do not mark done; a later launch or a fresh
            // sign-in re-enqueues (the flag is still unset, KEEP allows re-run).
            Timber.tag(TAG).d("skip uid=null")
            return Result.success()
        }
        if (isBackfillDone(ctx, uid)) {
            Timber.tag(TAG).d("already_done uid=$uid; skipping")
            return Result.success()
        }

        val syncFacade = entry.twitterSyncFacade()
        val repository = entry.repository()
        val cursors = SweepCursors(ctx, uid)

        // Cumulative count across all four sweeps, surfaced as a NON-foreground
        // progress notification so the otherwise-silent legacy backfill is visible
        // in the shade. No setForeground → no claim on the shared Android-15 dataSync
        // 6h budget. Cleared in `finally` once the worker returns (best-effort).
        var totalProcessed = 0
        val onPageProcessed: (Int) -> Unit = { pageSize ->
            totalProcessed += pageSize
            SyncNotifications.notifyBackfillProgress(ctx, totalProcessed)
        }

        return try {
            // Pass 1: legacy media-less tweets (image-rendering). Pass 2: video / animated_gif
            // rows whose stream variants synced empty before the v15 column existed (inline video).
            val media =
                runBackfillSweep(
                    "media-less",
                    { after -> syncFacade.getTweetsWithoutMedia(after, BATCH_SIZE) },
                    { id -> repository.refetchTweetMedia(id) },
                    onPageProcessed,
                    startCursor = cursors.get("media-less"),
                ).also { cursors.put("media-less", it) }
            val variants =
                runBackfillSweep(
                    "variants-empty",
                    { after -> syncFacade.getVideoTweetsWithoutVariants(after, BATCH_SIZE) },
                    { id -> repository.refetchTweetMedia(id) },
                    onPageProcessed,
                    startCursor = cursors.get("variants-empty"),
                ).also { cursors.put("variants-empty", it) }
            // Pass 3: external-link tweets with no url-entity row, repaired from the server-side
            // link enrichment via refetchTweetLinks (link previews); the media sweep's
            // refetchTweetMedia early-returns for media-less tweets, so links need their own pass.
            val links =
                runBackfillSweep(
                    "external-link",
                    { after -> syncFacade.getExternalLinkTweetsWithoutPreview(after, BATCH_SIZE) },
                    { id -> repository.refetchTweetLinks(id) },
                    onPageProcessed,
                    startCursor = cursors.get("external-link"),
                ).also { cursors.put("external-link", it) }
            // Pass 4: tweets that reference a quoted tweet whose body never landed
            // locally, repaired from the server-written quoted doc via refetchTweetQuotes
            // (quoted tweets); resolves the FK-free junction so the card renders the quote.
            val quotes =
                runBackfillSweep(
                    "quoted-body",
                    { after -> syncFacade.getQuoteTweetsWithoutBody(after, BATCH_SIZE) },
                    { id -> repository.refetchTweetQuotes(id) },
                    onPageProcessed,
                    startCursor = cursors.get("quoted-body"),
                ).also { cursors.put("quoted-body", it) }

            // H1 fix: only stamp the generation as done when ALL sweeps drained fully
            // (none were capped). If any sweep hit the cap, more tweets remain — return
            // retry() so WorkManager re-runs the worker and continues draining. The
            // generation flag is NOT advanced so a future run picks up from a fresh sweep.
            val allComplete = !media.capped && !variants.capped && !links.capped && !quotes.capped
            Timber.tag(TAG).i(
                "sweep_pass media[processed=${media.processed} recovered=${media.recovered} " +
                    "capped=${media.capped}] variants[processed=${variants.processed} " +
                    "recovered=${variants.recovered} capped=${variants.capped}] " +
                    "links[processed=${links.processed} recovered=${links.recovered} capped=${links.capped}] " +
                    "quotes[processed=${quotes.processed} recovered=${quotes.recovered} capped=${quotes.capped}] " +
                    "allComplete=$allComplete",
            )
            if (allComplete) {
                markBackfillDone(ctx, uid)
                cursors.clear()
                Timber.tag(TAG).i("completed all sweeps; generation stamped done")
                Result.success()
            } else if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                // The persisted cursors make every retry drain NEW ids, so the retries converge.
                Timber.tag(TAG).d("sweep capped; scheduling retry to drain remaining tweets from the saved cursors")
                Result.retry()
            } else {
                // Bounded: stop this chain without stamping done. The next app start
                // re-enqueues (flag unset) and resumes from the saved cursors.
                Timber.tag(TAG).w("sweep capped after $runAttemptCount attempts; deferring the remainder to the next launch")
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "backfill_failed attempt=$runAttemptCount")
            // Do NOT mark done on failure — retry with backoff, then give up (the
            // lazy on-view path still repairs cards as they are viewed).
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
        } finally {
            // Clear the progress notification whatever the outcome — best-effort.
            SyncNotifications.cancelBackfill(ctx)
        }
    }

    /**
     * Per-uid, per-generation resume cursors for each sweep so a capped run's next attempt
     * (or the next launch) continues from where it stopped instead of re-sweeping the same
     * first page window. Cleared once every sweep has drained.
     */
    internal class SweepCursors(
        context: Context,
        private val uid: String,
    ) {
        private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private fun key(label: String) = "${KEY_CURSOR_PREFIX}${uid}_${CURRENT_GENERATION}_$label"

        fun get(label: String): String = prefs.getString(key(label), "") ?: ""

        fun put(
            label: String,
            result: SweepResult,
        ) {
            // A drained sweep (not capped) resets so a later generation re-sweeps from the top.
            val value = if (result.capped) result.lastCursor else ""
            prefs.edit().putString(key(label), value).apply()
        }

        fun clear() {
            val editor = prefs.edit()
            prefs.all.keys
                .filter { it.startsWith("${KEY_CURSOR_PREFIX}${uid}_") }
                .forEach { editor.remove(it) }
            editor.apply()
        }
    }

    companion object {
        internal const val TAG = "MediaBackfill"
        const val UNIQUE_NAME = "twitter-media-backfill"
        const val MAX_RETRY_ATTEMPTS = 3
        const val BATCH_SIZE = 25

        // One-time bound on Firestore fan-out: each tweet re-fetch is a full entity
        // pull, so this caps the worst-case read amplification for a large corpus.
        const val MAX_BACKFILL_TWEETS = 500

        private const val PREFS_NAME = "media_backfill_prefs"

        // Legacy boolean flag (pre-generation): a `true` value means the original
        // backfill completed and is treated as generation 1.
        private const val KEY_DONE_PREFIX = "media_backfill_done_"

        // Current per-UID marker: the last backfill GENERATION this account completed.
        private const val KEY_GEN_PREFIX = "media_backfill_gen_"

        /**
         * The backfill generation this build requires. Bumped to 2 for the v18→v19 media
         * wipe (wrong-media-attached fix): the migration empties tweetMedia/mediaKeys, so a
         * device that already finished the original (generation-1) sweep MUST re-pull once to
         * refill them with the server-corrected attribution. Bump again to force any future
         * one-time re-pull; the lazy on-scroll re-fetch still heals visible cards meanwhile.
         */
        const val CURRENT_GENERATION = 2

        /** Legacy boolean key — kept for back-compat reads; embeds the UID per account. */
        private fun doneKey(uid: String) = "$KEY_DONE_PREFIX$uid"

        /** Current generation key — embeds the UID so each account tracks its own progress. */
        private fun genKey(uid: String) = "$KEY_GEN_PREFIX$uid"

        /**
         * The highest backfill generation this UID has completed. Prefers the explicit
         * generation int; falls back to the legacy boolean (`true` ⇒ generation 1) for installs
         * that completed before the generation marker existed; 0 when nothing has run.
         */
        private fun completedGeneration(
            context: Context,
            uid: String,
        ): Int {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(genKey(uid))) return prefs.getInt(genKey(uid), 0)
            return if (prefs.getBoolean(doneKey(uid), false)) 1 else 0
        }

        private fun isBackfillDone(
            context: Context,
            uid: String,
        ): Boolean = completedGeneration(context, uid) >= CURRENT_GENERATION

        private fun markBackfillDone(
            context: Context,
            uid: String,
        ) {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(genKey(uid), CURRENT_GENERATION)
                .apply()
        }

        private const val KEY_CURSOR_PREFIX = "media_backfill_cursor_"

        private fun buildRequest(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<MediaBackfillWorker>()
                .setConstraints(
                    Constraints
                        .Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

        /**
         * Enqueue the one-time backfill. KEEP coalesces against any worker still alive
         * from a prior process. The per-UID run-once guard is checked inside [doWork]
         * once the signed-in UID is resolved; the enqueue-site guard is omitted because
         * the UID is not available here without loading the Hilt entry-point.
         * Safe to call from app start and on fresh sign-in; wrapped so a missing
         * WorkManager (Robolectric / pre-init) cannot crash the caller.
         */
        fun enqueueOnce(context: Context) {
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_NAME,
                    ExistingWorkPolicy.KEEP,
                    buildRequest(),
                )
                Timber.tag(TAG).d("enqueue_ok")
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "enqueue_failed (likely test env or pre-init)")
            }
        }
    }
}

/**
 * One keyset-paginated sweep, extracted as a top-level suspend so Robolectric tests
 * can drive it without a Hilt harness ([MediaBackfillWorker.doWork] resolves the
 * entry point and cannot run under a plain unit test). Pages through [page] from an
 * opaque keyset cursor, repairs each id via [refetch] (idempotent, IGNORE-on-conflict),
 * counts how many actually carried data back, and reports each page's size to
 * [onPageProcessed] so the caller can surface progress. Bounded by
 * [MediaBackfillWorker.MAX_BACKFILL_TWEETS]; a cap hit is reported via [SweepResult.capped]
 * (logged, not silently truncated).
 *
 * The page fetch is wrapped so a transient error propagates to the caller (which
 * returns `Result.retry()` without stamping the generation done); a [CancellationException]
 * is rethrown so worker cancellation is honored. [startCursor] resumes a previously capped
 * sweep; [SweepResult.lastCursor] is the id to resume from next time.
 */
internal suspend fun runBackfillSweep(
    label: String,
    page: suspend (cursor: String) -> List<String>,
    refetch: suspend (id: String) -> Boolean,
    onPageProcessed: (pageSize: Int) -> Unit = {},
    startCursor: String = "",
): SweepResult {
    var cursor = startCursor
    var processed = 0
    var recovered = 0
    while (processed < MediaBackfillWorker.MAX_BACKFILL_TWEETS) {
        val ids =
            try {
                page(cursor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(MediaBackfillWorker.TAG).w(e, "page fetch failed for $label cursor=$cursor; will retry")
                throw e
            }
        if (ids.isEmpty()) break
        for (id in ids) {
            if (runCatching { refetch(id) }.getOrDefault(false)) {
                recovered++
            }
            processed++
        }
        onPageProcessed(ids.size)
        cursor = ids.last()
    }
    val capped = processed >= MediaBackfillWorker.MAX_BACKFILL_TWEETS
    if (capped) {
        Timber.tag(MediaBackfillWorker.TAG).w(
            "backfill cap (${MediaBackfillWorker.MAX_BACKFILL_TWEETS}) reached for $label; " +
                "remaining tweets will be re-swept on retry",
        )
    }
    return SweepResult(processed, recovered, capped, lastCursor = cursor)
}
