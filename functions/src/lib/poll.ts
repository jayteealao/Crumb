// Shared X-bookmarks poll engine. Invoked by:
//   - handlers/dailyPoll.ts  (onSchedule, twice daily UTC)
//   - handlers/triggerPoll.ts (onCall, on-demand)
//
// Invariants:
//   - Every Firestore write goes through a path guard that asserts the doc path
//     starts with `users/${uid}/`. A guard violation throws before any write.
//   - The poll-lease + lastPolledAt write is in a `finally` block: even on
//     uncaught exception, the lease is released so the next caller does not
//     have to wait for the 30s TTL.
//   - The refresh-token is persisted via `setRefreshToken` ONLY when X returns
//     a rotated token (`response.refresh_token !== storedRt`). X v2 refresh
//     tokens are single-use in 2026, so a missed rotation breaks the user.
//   - Firestore batched writes are capped at 450 ops per commit (Firestore hard
//     cap is 500; 450 leaves headroom).
//   - X bookmarks request is locked to max_results=50 because max_results=100
//     has an active pagination bug (see lib/twitter-api.ts).

import { logger } from "firebase-functions/v2";
import { FieldPath, FieldValue, Timestamp } from "firebase-admin/firestore";
import type { DocumentReference, WriteBatch, Firestore } from "firebase-admin/firestore";

import { db } from "./admin";
import { buildBookmarksUrl, USERS_ME_URL } from "./twitter-api";
import { normalizeCreatedAt } from "./tweet-utils";
import { assertValidUid } from "./uid";
import {
  refreshXToken,
  NoRefreshTokenError,
  RefreshRevokedError,
  RotatedTokenNotSavedError,
} from "./oauthRefresh";
import {
  ownedMediaFor,
  buildPageMediaMap,
  mediaDocData,
  mediaJunctionData,
  mediaJunctionDocId,
} from "./media-attribution";

const BATCH_SIZE = 450;
const DEBOUNCE_MS = 60_000;
const LEASE_TTL_MS = 30_000;
const MAX_RETRIES = 3;
const BACKOFF_BASE_MS = 1_000;
const MAX_BACKOFF_WAIT_MS = 60_000;
// Per-request budget for the X API. Without it a stalled socket rides undici's ~300 s
// default headers/body timeouts, holding the worker (and starving the sequential
// dailyPoll tail) for minutes while the 30 s poll lease has long expired.
const REQUEST_TIMEOUT_MS = 20_000;
// The X bookmarks endpoint only returns the most recent 800 bookmarks. A stored
// bookmark missing from a list that reached this cap may simply have aged out of
// the window, so removal is only provable when X returned fewer than this many.
const BOOKMARK_WINDOW_CAP = 800;

export type PollFailureReason =
  | "refresh_revoked"
  | "rate_limited"
  | "no_refresh_token"
  | "missing_x_user_id"
  | "x_user_lookup_failed"
  | "in_progress"
  | "debounced"
  // X answered 402: the X developer account has no API credits left.
  | "x_payment_required"
  // X answered 401/403 to a bookmark or user request with a fresh access token.
  | "x_unauthorized"
  // X answered 5xx, or the network failed, on every retry.
  | "x_unavailable"
  // X answered another non-success status.
  | "x_request_failed"
  // The token refresh failed for a reason other than a revoked grant.
  | "refresh_failed"
  // X rotated the refresh token but the new one could not be stored.
  | "token_not_saved"
  // An unexpected error (a failed write, an unreadable X response) ended the poll.
  | "poll_failed";

export type PollResult =
  | { ok: true; itemsAdded: number; itemsFlaggedPendingDelete: number }
  | { ok: false; reason: "debounced"; retryAfter: number }
  | { ok: false; reason: Exclude<PollFailureReason, "debounced"> };

export interface PollOptions {
  reason?: "scheduled" | "trigger";
  /**
   * Page the whole bookmark list instead of stopping at the first stored tweet,
   * so bookmarks removed on X can be flagged `pending_delete`. An incremental
   * poll stops at the first stored tweet and therefore never sees a removal.
   * The pass only runs when the stored corpus fits inside the X window (see
   * BOOKMARK_WINDOW_CAP); above it no removal can be proven, so the poll stays
   * incremental and spends no extra X reads.
   */
  reconcile?: boolean;
}

interface TweetData {
  id: string;
  public_metrics?: Record<string, unknown>;
  referenced_tweets?: Array<{ id: string; type: string }>;
  entities?: { annotations?: Array<{ type: string; start: number; end: number; normalized_text?: string }> };
  // The tweet's OWN media keys (requested via the attachments.media_keys expansion
  // and spread onto the stored doc). Typed explicitly — not left to the index
  // signature — so the media-attribution loop reads it without an `unknown` cast.
  attachments?: { media_keys?: string[] };
  [key: string]: unknown;
}

interface IncludesData {
  users?: Array<{ id: string; [key: string]: unknown }>;
  media?: Array<{ media_key: string; [key: string]: unknown }>;
  tweets?: Array<{ id: string; [key: string]: unknown }>;
}

interface BookmarksPage {
  data?: TweetData[];
  includes?: IncludesData;
  meta?: { next_token?: string };
}

interface LeaseState {
  holder: string;
  acquired_at: Timestamp;
  expires_at: Timestamp;
}

interface SyncStatusData {
  linked?: boolean;
  lastPolledAt?: Timestamp;
  lastError?: string | null;
  xUserId?: string;
  // BigInt-string of the numerically-largest stored tweet id. Seeded by
  // scripts/backfill-tweet-id-field.mjs and maintained by runPoll's success
  // path. Used as the stop-on-overlap boundary; replaces the broken
  // `orderBy("id", "desc").limit(1)` which compared snowflakes lexicographically.
  latest_tweet_id?: string;
  // The X user whose bookmarks set latest_tweet_id. A link to another X account
  // resolves a different id, and the old boundary must not stop its polls.
  latest_tweet_x_user_id?: string;
  poll_lease?: LeaseState | null;
  [key: string]: unknown;
}

function assertPathScoped(path: string, uid: string): void {
  const prefix = `users/${uid}/`;
  if (!path.startsWith(prefix)) {
    throw new Error(`path_guard_violation: ${path}`);
  }
}

// Numeric-snowflake comparison helpers. In production every tweet id is a
// valid u64 snowflake string, so BigInt conversion succeeds. Test fixtures
// use synthetic ids like `T1` that are not numeric — fall back to string
// equality (NOT lex `<`/`>`, which is the original defect for mixed-length
// snowflakes).
function isAtOrBelowBoundary(id: string, boundary: string): boolean {
  try {
    return BigInt(id) <= BigInt(boundary);
  } catch {
    return id === boundary;
  }
}


// `onBeforeWait` runs before every backoff sleep so the caller can keep its poll lease
// alive across a wait that may exceed the lease TTL (a 429 reset can be ~60 s).
// The failure reason for a bookmark or user request that did not succeed: the
// status of the last answer, or undefined when the network failed every time.
// Only a 429 is a rate limit; a 402 (no API credits) or an outage must not show
// to the user as one.
export function failureForStatus(
  status: number | undefined,
): Exclude<PollFailureReason, "debounced"> {
  if (status === undefined) return "x_unavailable";
  if (status === 429) return "rate_limited";
  if (status === 402) return "x_payment_required";
  if (status === 401 || status === 403) return "x_unauthorized";
  if (status >= 500) return "x_unavailable";
  return "x_request_failed";
}

// The request path with the X user id masked and the query (pagination token)
// dropped, so retry logs carry no per-user identifiers.
function endpointOf(url: string): string {
  try {
    return new URL(url).pathname.replace(/\/users\/[^/]+/, "/users/:id");
  } catch {
    return "unparseable";
  }
}

interface BackoffOutcome {
  /** The successful (or non-retryable) response; null when every retry failed. */
  resp: Response | null;
  /** The status of the last answer, undefined when the network failed. */
  lastStatus?: number;
}

async function fetchWithBackoff(
  url: string,
  accessToken: string,
  onBeforeWait: () => Promise<void> = async () => {},
): Promise<BackoffOutcome> {
  let lastStatus: number | undefined;
  for (let attempt = 0; attempt <= MAX_RETRIES; attempt++) {
    let resp: Response;
    try {
      // M7: wrap the bare fetch() so DNS/TCP/network errors are retried by the
      // same backoff logic instead of propagating uncaught out of the caller.
      // A per-request timeout turns a stalled socket into a retryable error.
      resp = await fetch(url, {
        headers: { Authorization: `Bearer ${accessToken}` },
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      });
    } catch (networkErr) {
      if (attempt === MAX_RETRIES) {
        logger.warn("daily_poll_network_error_exhausted", {
          endpoint: endpointOf(url),
          attempt,
          code: (networkErr as Error).message,
        });
        return { resp: null, lastStatus };
      }
      const waitMs = Math.min(BACKOFF_BASE_MS * Math.pow(2, attempt), MAX_BACKOFF_WAIT_MS);
      logger.warn("daily_poll_network_error_retry", {
        endpoint: endpointOf(url),
        attempt,
        code: (networkErr as Error).message,
        waitMs,
      });
      await onBeforeWait();
      await new Promise((r) => setTimeout(r, waitMs));
      continue;
    }
    lastStatus = resp.status;
    if (resp.status !== 429 && resp.status < 500) return { resp, lastStatus };
    if (attempt === MAX_RETRIES) return { resp: null, lastStatus };
    const resetHeader = resp.headers.get("x-rate-limit-reset");
    let waitMs: number;
    if (resetHeader) {
      const resetUnix = Number(resetHeader);
      if (Number.isFinite(resetUnix)) {
        waitMs = Math.max(0, resetUnix * 1000 - Date.now() + 1_000);
      } else {
        waitMs = BACKOFF_BASE_MS * Math.pow(2, attempt);
      }
    } else {
      waitMs = BACKOFF_BASE_MS * Math.pow(2, attempt);
    }
    const capped = Math.min(waitMs, MAX_BACKOFF_WAIT_MS);
    logger.warn("daily_poll_backoff", {
      endpoint: endpointOf(url),
      attempt,
      status: resp.status,
      waitMs: capped,
    });
    await onBeforeWait();
    await new Promise((r) => setTimeout(r, capped));
  }
  return { resp: null, lastStatus };
}

interface StoredScan {
  /** Stored bookmark ids (quoted-tweet bodies excluded). */
  existingIds: Set<string>;
  /** Stored bookmark ids the user already confirmed deleted. */
  deletedSet: Set<string>;
  /** Stored bookmarks that are neither quoted bodies nor deleted. */
  liveCount: number;
}

// One projected read of the stored corpus. Quoted-tweet body docs are stored
// referenced=true and are NOT the user's bookmarks, so X never echoes them; they
// are left out so the diff never flags a quoted body pending_delete.
async function scanStoredBookmarks(database: Firestore, uid: string): Promise<StoredScan> {
  const snap = await database
    .collection(`users/${uid}/tweets`)
    .select("referenced", "deleted")
    .get();
  const existingIds = new Set<string>();
  const deletedSet = new Set<string>();
  for (const d of snap.docs) {
    const data = (d.data() as Record<string, unknown>) ?? {};
    if (data.referenced === true) continue;
    existingIds.add(d.id);
    if (data.deleted === true) deletedSet.add(d.id);
  }
  return { existingIds, deletedSet, liveCount: existingIds.size - deletedSet.size };
}

// The ids among `ids` that are stored as real bookmarks (not quoted bodies),
// read in `in` chunks of 30 (the Firestore limit for a documentId `in` filter).
async function storedBookmarkIdsAmong(
  database: Firestore,
  uid: string,
  ids: string[],
): Promise<Set<string>> {
  const stored = new Set<string>();
  for (let i = 0; i < ids.length; i += 30) {
    const snap = await database
      .collection(`users/${uid}/tweets`)
      .where(FieldPath.documentId(), "in", ids.slice(i, i + 30))
      .get();
    for (const d of snap.docs) {
      if ((d.data() as Record<string, unknown>)?.referenced !== true) stored.add(d.id);
    }
  }
  return stored;
}

async function releaseLeaseWithError(
  database: Firestore,
  uid: string,
  errorCode: string,
  opts: { setUnlinked?: boolean } = {},
): Promise<void> {
  const statusRef = database.doc(`users/${uid}/sync_status/state`);
  assertPathScoped(statusRef.path, uid);
  const patch: Record<string, unknown> = {
    poll_lease: null,
    lastError: errorCode,
    updatedAt: FieldValue.serverTimestamp(),
  };
  if (opts.setUnlinked) {
    patch.linked = false;
  }
  await statusRef.set(patch, { merge: true });
}

// Sub-step 4g: flag every stored bookmark the poll did not see as
// pending_delete. Only called when the poll saw the whole list X holds; a
// bookmark the user already deleted keeps its deleted state unflagged.
async function flagRemovedBookmarks(
  database: Firestore,
  uid: string,
  existingIds: Set<string>,
  deletedSet: Set<string>,
  seenIds: Set<string>,
): Promise<number> {
  const pdWrites: Array<[DocumentReference, Record<string, unknown>]> = [];
  for (const id of existingIds) {
    if (seenIds.has(id) || deletedSet.has(id)) continue;
    const docRef = database.doc(`users/${uid}/tweets/${id}`);
    assertPathScoped(docRef.path, uid);
    pdWrites.push([
      docRef,
      {
        pending_delete: true,
        pending_delete_detected_at: Timestamp.now(),
        updatedAt: FieldValue.serverTimestamp(),
      },
    ]);
  }
  // Same 450-chunk commit pattern as the collection writes (500-op hard cap).
  for (let i = 0; i < pdWrites.length; i += BATCH_SIZE) {
    const batch: WriteBatch = database.batch();
    for (const [ref, data] of pdWrites.slice(i, i + BATCH_SIZE)) {
      batch.set(ref, data, { merge: true });
    }
    await batch.commit();
  }
  return pdWrites.length;
}

interface PollOutcome {
  pollFailed: PollFailureReason | null;
  collectedCount: number;
  resolvedXUserId?: string;
  newLatestTweetId?: string;
}

// Sub-step 4h: release the lease and write sync_status (always runs, from
// runPoll's finally). A failed poll records its reason; a clean one records the
// sync and the new bookmark boundary.
//
// Observability: the firebase-functions logger buffers async, so on Gen 2
// post-response CPU throttling its log lines can be lost. Wrap the work
// in a 5s Promise.race timeout, then emit BOTH the firebase logger line
// (for normal cases) AND a synchronous console.error JSON envelope (for
// when the logger's async flush is too slow). stderr is captured
// immediately by Cloud Logging.
async function writeFinalStatus(
  database: Firestore,
  uid: string,
  statusRef: DocumentReference,
  outcome: PollOutcome,
): Promise<void> {
  const { pollFailed, collectedCount, resolvedXUserId, newLatestTweetId } = outcome;
  const finallyWork = async (): Promise<void> => {
    if (pollFailed) {
      await releaseLeaseWithError(database, uid, pollFailed, {
        setUnlinked: pollFailed === "refresh_revoked",
      });
    } else {
      const finalPatch: Record<string, unknown> = {
        linked: true,
        lastPolledAt: FieldValue.serverTimestamp(),
        lastError: null,
        itemsAdded: collectedCount,
        poll_lease: null,
        updatedAt: FieldValue.serverTimestamp(),
      };
      if (resolvedXUserId) {
        finalPatch.xUserId = resolvedXUserId;
        finalPatch.latest_tweet_x_user_id = resolvedXUserId;
      }
      if (newLatestTweetId) finalPatch.latest_tweet_id = newLatestTweetId;
      await statusRef.set(finalPatch, { merge: true });
    }
  };
  let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      finallyWork(),
      new Promise<never>((_, reject) => {
        timeoutHandle = setTimeout(
          () => reject(new Error("finally_timeout_5s")),
          5000,
        );
      }),
    ]);
  } catch (e) {
    const msg = (e as Error).message;
    const where = msg === "finally_timeout_5s" ? "timeout" : "throw";
    logger.error("daily_poll_finally_failed", { uid, code: msg, where });
    // Synchronous fallback bypasses the firebase-functions logger's async
    // flush path; stderr is captured immediately by Cloud Logging.
    // eslint-disable-next-line no-console
    console.error(
      JSON.stringify({
        severity: "ERROR",
        message: "daily_poll_finally_failed",
        uid,
        code: msg,
        where,
      }),
    );
  } finally {
    if (timeoutHandle) clearTimeout(timeoutHandle);
  }
}

type ClaimResult =
  | { kind: "debounced"; retryAfter: number }
  | { kind: "in_progress" }
  | { kind: "acquired"; holder: string };

// Sub-step 4a: the lease + debounce transaction. A trigger poll inside the
// debounce window, or any poll while another holds an unexpired lease, is
// refused; otherwise this poll takes the lease.
function claimPollLease(
  database: Firestore,
  statusRef: DocumentReference,
  opts: PollOptions,
): Promise<ClaimResult> {
  return database.runTransaction(async (tx) => {
    const snap = await tx.get(statusRef);
    const data = (snap.data() ?? {}) as SyncStatusData;
    const now = Timestamp.now();

    if (opts.reason === "trigger" && data.lastPolledAt) {
      const elapsedMs = now.toMillis() - data.lastPolledAt.toMillis();
      if (elapsedMs < DEBOUNCE_MS) {
        return {
          kind: "debounced" as const,
          retryAfter: Math.ceil((DEBOUNCE_MS - elapsedMs) / 1000),
        };
      }
    }

    const lease = data.poll_lease;
    if (lease && lease.expires_at && lease.expires_at.toMillis() > now.toMillis()) {
      return { kind: "in_progress" as const };
    }

    const holder = `${opts.reason ?? "unknown"}_${now.toMillis()}_${Math.random().toString(36).slice(2, 10)}`;
    tx.set(
      statusRef,
      {
        poll_lease: {
          holder,
          acquired_at: now,
          expires_at: Timestamp.fromMillis(now.toMillis() + LEASE_TTL_MS),
        },
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    return { kind: "acquired" as const, holder };
  });
}

export async function runPoll(uid: string, opts: PollOptions = {}): Promise<PollResult> {
  assertValidUid(uid);
  const database = db();
  const statusRef = database.doc(`users/${uid}/sync_status/state`);
  assertPathScoped(statusRef.path, uid);

  // Sub-step 4a: lease + debounce transaction.
  const claim = await claimPollLease(database, statusRef, opts);

  if (claim.kind === "debounced") {
    return { ok: false, reason: "debounced", retryAfter: claim.retryAfter };
  }
  if (claim.kind === "in_progress") {
    return { ok: false, reason: "in_progress" };
  }

  let collectedCount = 0;
  let flaggedCount = 0;
  let resolvedXUserId: string | undefined;
  let pollFailed: PollFailureReason | null = null;
  // Set only on the success return. A poll that throws mid-run must not be
  // recorded as a clean sync (which would also arm the trigger debounce).
  let succeeded = false;
  let newLatestTweetId: string | undefined;

  try {
    // Sub-step 4b: refresh-token grant + conditional rotation persist.
    let accessToken: string;
    try {
      ({ accessToken } = await refreshXToken(uid));
    } catch (err) {
      if (err instanceof NoRefreshTokenError) {
        pollFailed = "no_refresh_token";
        logger.warn("daily_poll_no_refresh_token", { uid });
        return { ok: false, reason: "no_refresh_token" };
      }
      if (err instanceof RefreshRevokedError) {
        pollFailed = "refresh_revoked";
        logger.warn("daily_poll_refresh_revoked", { uid });
        return { ok: false, reason: "refresh_revoked" };
      }
      if (err instanceof RotatedTokenNotSavedError) {
        pollFailed = "token_not_saved";
        return { ok: false, reason: "token_not_saved" };
      }
      pollFailed = "refresh_failed";
      logger.warn("daily_poll_refresh_failed", { uid, code: (err as Error).message });
      return { ok: false, reason: "refresh_failed" };
    }

    // Sub-step 4c: X user-id lookup with cache.
    const statusSnap = await statusRef.get();
    const currentStatus = (statusSnap.data() ?? {}) as SyncStatusData;
    let xUserId = currentStatus.xUserId;
    if (!xUserId) {
      const { resp: meResp, lastStatus: meStatus } = await fetchWithBackoff(USERS_ME_URL, accessToken);
      if (!meResp || !meResp.ok) {
        // A rate limit, a 402 or an outage is reported as itself; any other
        // failed lookup keeps the lookup-specific code.
        const status = meResp?.status ?? meStatus;
        const reason = failureForStatus(status);
        const lookupReason = reason === "x_request_failed" ? "x_user_lookup_failed" : reason;
        pollFailed = lookupReason;
        logger.warn("daily_poll_users_me_failed", { uid, status, reason: lookupReason });
        return { ok: false, reason: lookupReason };
      }
      const me = (await meResp.json()) as { data?: { id?: string } };
      if (!me.data?.id) {
        pollFailed = "missing_x_user_id";
        logger.warn("daily_poll_users_me_empty", { uid });
        return { ok: false, reason: "missing_x_user_id" };
      }
      xUserId = me.data.id;
    }
    resolvedXUserId = xUserId;

    // Sub-step 4d: paginated bookmark fetch with stop-on-overlap.
    //
    // `latest_tweet_id` is the BigInt-max-string of stored tweet ids — seeded
    // by scripts/backfill-tweet-id-field.mjs and re-written by this function's
    // success-path finally patch (see `newLatestTweetId` below). It replaces
    // an earlier `orderBy("id", "desc").limit(1)` query that compared snowflake
    // strings lexicographically (2017-era 18-char ids sorted AFTER 2024+
    // 19-char ids because `'9' > '2'` at position 0), which caused
    // stop-on-overlap to mis-fire and the function to silently drop work.
    const boundaryOwner = currentStatus.latest_tweet_x_user_id;
    const latestIdInDb: string | undefined =
      boundaryOwner && boundaryOwner !== xUserId ? undefined : currentStatus.latest_tweet_id;

    // A reconcile pass reads the stored corpus first so it can tell whether the
    // whole list fits under the X window; only then is a full walk worth its reads.
    let storedScan: StoredScan | undefined;
    let fullScan = false;
    if (opts.reconcile) {
      storedScan = await scanStoredBookmarks(database, uid);
      fullScan = storedScan.liveCount < BOOKMARK_WINDOW_CAP;
    }

    const collected: Array<{ tweet: TweetData; includes?: IncludesData }> = [];
    const seenIds = new Set<string>();
    // Stored bookmarks flagged pending_delete that X lists again: the user
    // re-bookmarked them, so the flag is cleared below.
    const reappearedIds: string[] = [];
    let nextToken: string | undefined;
    let stop = false;
    let stoppedOnOverlap = false;

    // Keep the poll lease valid for the full (multi-page) poll. LEASE_TTL_MS is
    // a short 30s TTL chosen for fast crash recovery, but a real poll can run
    // far longer than that across pages — without renewal the lease would expire
    // mid-run and a concurrent scheduled/trigger poll could acquire it and race
    // our refresh-token rotation, writes, and pending-delete diff. Renew per
    // page under a guard that only extends a lease we still hold; a crashed
    // instance simply stops renewing and the short TTL frees it for the next.
    const leaseHolder = claim.holder;
    let renewFailureLogged = false;
    const renewLease = async (): Promise<void> => {
      try {
        await database.runTransaction(async (tx) => {
          const snap = await tx.get(statusRef);
          const lease = (snap.data() as SyncStatusData | undefined)?.poll_lease;
          if (!lease || lease.holder !== leaseHolder) return;
          tx.set(
            statusRef,
            {
              poll_lease: {
                ...lease,
                expires_at: Timestamp.fromMillis(
                  Timestamp.now().toMillis() + LEASE_TTL_MS,
                ),
              },
            },
            { merge: true },
          );
        });
      } catch (e) {
        // Best-effort renewal; on failure the lease keeps its prior TTL. Logged
        // once per poll so a later lease race can be traced to this failure.
        if (!renewFailureLogged) {
          renewFailureLogged = true;
          logger.warn("daily_poll_lease_renew_failed", { uid, error: (e as Error).message });
        }
      }
    };

    do {
      await renewLease();
      const url = buildBookmarksUrl(xUserId, nextToken);
      const { resp, lastStatus } = await fetchWithBackoff(url, accessToken, renewLease);
      if (!resp || !resp.ok) {
        const status = resp?.status ?? lastStatus;
        const reason = failureForStatus(status);
        pollFailed = reason;
        logger.warn("daily_poll_bookmarks_failed", { uid, status, reason });
        return { ok: false, reason };
      }
      const json = (await resp.json()) as BookmarksPage;
      const page = json.data ?? [];
      for (const tweet of page) {
        // BigInt comparison: snowflake ids are variable-length numeric strings;
        // lexicographic compare misclassifies 18-char (2017-era) vs 19-char
        // (2024+) ids. `<=` includes the boundary tweet itself as still-present.
        if (latestIdInDb && isAtOrBelowBoundary(tweet.id, latestIdInDb)) {
          // An at-or-below-boundary id is USUALLY already synced — but the
          // bookmarks endpoint is ordered by bookmark ACTIVITY, not tweet age,
          // so a freshly bookmarked OLD tweet also lands here. Treat it as the
          // overlap boundary ONLY if the doc actually exists; otherwise it is a
          // new bookmark of an old tweet and must be collected, not dropped.
          const existingRef = database.doc(`users/${uid}/tweets/${tweet.id}`);
          assertPathScoped(existingRef.path, uid);
          const existing = await existingRef.get();
          if (existing.exists && (existing.data() as Record<string, unknown> | undefined)?.referenced !== true) {
            // Genuinely already stored as a BOOKMARK → real overlap. Record as seen
            // but do not re-write. An incremental poll finishes THIS page and then
            // stops: the list is ordered by bookmark activity, so a re-bookmarked
            // stored tweet can sit ahead of new bookmarks on the same page, and
            // breaking here would drop them on every later poll. A reconcile pass
            // keeps walking so every still-bookmarked tweet is seen.
            seenIds.add(tweet.id);
            if ((existing.data() as Record<string, unknown> | undefined)?.pending_delete === true) {
              reappearedIds.push(tweet.id);
            }
            if (!fullScan) {
              stoppedOnOverlap = true;
              stop = true;
            }
            continue;
          }
          // Not stored yet — or stored only as another tweet's quoted body
          // (referenced=true) — → fall through and collect it as a new bookmark;
          // the tweet write below promotes a quoted body with `referenced: false`.
        }
        seenIds.add(tweet.id);
        collected.push({ tweet, includes: json.includes });
      }
      nextToken = json.meta?.next_token;
    } while (!stop && nextToken);

    collectedCount = collected.length;

    // Pre-write snapshot of the stored corpus, read BEFORE the batch commit so a
    // concurrent poll that writes new docs between our commit and this read cannot
    // cause those freshly-written docs to appear as "unseen" in the diff (sub-step 4g).
    // It also drives two write-time guards below: a quoted body must never overwrite a
    // real bookmark's doc, and the pending_delete flag skips already-deleted docs.
    //
    // PERF note: `.select("referenced", "deleted")` projects only the two fields
    // (plus the document ID) so each returned stub is minimal, and carrying `deleted`
    // here removes the second read pass the pending_delete diff used to make. A full
    // keyset/incremental redesign (storing known ids in a summary doc) would eliminate
    // the O(n) scan entirely; that larger redesign remains as future work.
    // Ids collected THIS poll as real bookmarks — a quoted body for one of these must
    // not be enqueued (path dedup keeps whichever write came first, and a quoted body
    // processed before its own collected entry would otherwise win).
    const collectedIds = new Set(collected.map(({ tweet }) => tweet.id));
    // The whole-corpus scan is needed only when the diff can flag something (the
    // poll saw the whole list). The common incremental poll that stopped on
    // overlap reads just the quoted ids it is about to write, so it no longer
    // bills one read per stored doc on every run.
    let existingIds: Set<string>;
    let deletedSet: Set<string>;
    if (storedScan || !stoppedOnOverlap) {
      ({ existingIds, deletedSet } = storedScan ?? (await scanStoredBookmarks(database, uid)));
    } else {
      const quotedIds = new Set<string>();
      for (const { tweet } of collected) {
        for (const r of tweet.referenced_tweets ?? []) {
          if (r.type === "quoted" && !collectedIds.has(r.id)) quotedIds.add(r.id);
        }
      }
      existingIds = await storedBookmarkIdsAmong(database, uid, [...quotedIds]);
      deletedSet = new Set<string>();
    }

    // Sub-step 4f: batched writes with content-derived composite IDs.
    const writes: Array<[DocumentReference, Record<string, unknown>]> = [];
    const seenRefs = new Set<string>();

    function enqueue(ref: DocumentReference, data: Record<string, unknown>): void {
      assertPathScoped(ref.path, uid);
      if (seenRefs.has(ref.path)) return;
      seenRefs.add(ref.path);
      writes.push([ref, data]);
    }

    for (const { tweet, includes } of collected) {
      const { public_metrics, ...tweetWithoutMetrics } = tweet;
      // Tweet doc: spread the raw X-API snake_case payload first (preserves
      // every field for future readers), then overlay camelCase aliases the
      // Android FirestoreTweet / FirestoreRepository.getAllTweetIds reader
      // requires. Without these, getAllTweetIds() returns 0 ids and the
      // device's Room cache never hydrates from server-written docs.
      const tweetDoc: Record<string, unknown> = {
        ...tweetWithoutMetrics,
        tweetId: tweet.id,
        authorId: (tweet as Record<string, unknown>).author_id,
        // Normalize the camelCase createdAt the Android reader and orderBy("createdAt")
        // depend on to canonical ISO-8601; the raw snake_case created_at from the spread
        // above is left verbatim for future readers.
        createdAt: normalizeCreatedAt((tweet as Record<string, unknown>).created_at),
        conversationId: (tweet as Record<string, unknown>).conversation_id,
        inReplyToUserId: (tweet as Record<string, unknown>).in_reply_to_user_id,
        // Explicit so a doc that previously existed only as another tweet's quoted
        // body (referenced=true) is PROMOTED to a real bookmark by this merge.
        referenced: false,
        pending_delete: false,
        updatedAt: FieldValue.serverTimestamp(),
        // First-seen / poll observation time. The X v2 bookmarks API exposes no true
        // bookmark timestamp, so this stamps when the poll first collected the tweet. Only
        // tweets in `collected` reach this loop (ids strictly above the stored boundary),
        // so it is written once and never overwritten on later polls.
        retrievedAt: FieldValue.serverTimestamp(),
      };
      enqueue(database.doc(`users/${uid}/tweets/${tweet.id}`), tweetDoc);

      if (public_metrics && typeof public_metrics === "object") {
        // Metrics doc: same shape contract — snake_case raw + camelCase aliases
        // the Android FirestoreMetrics reader expects (likeCount, retweetCount,
        // replyCount, quoteCount, bookmarkCount, impressionCount).
        const pm = public_metrics as Record<string, unknown>;
        enqueue(database.doc(`users/${uid}/metrics/${tweet.id}`), {
          ...pm,
          tweetId: tweet.id,
          likeCount: pm.like_count,
          retweetCount: pm.retweet_count,
          replyCount: pm.reply_count,
          quoteCount: pm.quote_count,
          bookmarkCount: pm.bookmark_count,
          impressionCount: pm.impression_count,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      const includesUsers = includes?.users ?? [];
      for (const u of includesUsers) {
        // User doc: snake_case raw + camelCase aliases for Android FirestoreUser
        // (userId, profileImageUrl, verifiedType, followersCount, etc.).
        const ur = u as Record<string, unknown>;
        const userPublicMetrics =
          (ur.public_metrics as Record<string, unknown> | undefined) ?? {};
        enqueue(database.doc(`users/${uid}/twitter_users/${u.id}`), {
          ...ur,
          userId: u.id,
          profileImageUrl: ur.profile_image_url,
          verifiedType: ur.verified_type,
          pinnedTweetId: ur.pinned_tweet_id,
          createdAt: ur.created_at,
          followersCount: userPublicMetrics.followers_count,
          followingCount: userPublicMetrics.following_count,
          tweetCount: userPublicMetrics.tweet_count,
          listedCount: userPublicMetrics.listed_count,
          updatedAt: FieldValue.serverTimestamp(),
        });
        // No `{tweetId}_user_{userId}` includes junction is written: includes.users
        // is the whole page's bag, so a junction per (tweet, user) pair was a
        // page-sized cross-product of writes, and no reader uses user junctions
        // (the device resolves authors from twitter_users by authorId).
      }

      // M5: build the page-level media map once per (tweet, includes) pair here.
      // The same includes object is shared across the top-level tweet and its
      // quoted body, so we build the map once per collected entry and pass it in.
      // Attribute media to THIS tweet by its OWN attachments.media_keys, not the
      // page-level includes.media bag. includes.media is page-scoped (every media
      // object for every tweet on the page); the previous "loop the whole bag per
      // tweet" wrote a cross-product of includes junction docs, so a neighbour's
      // media — most visibly a quoted/co-page tweet's image or video — was recorded
      // as this tweet's own and rendered on the wrong card. ownedMediaFor resolves
      // only the keys this tweet names against the page bag. The media doc + the
      // camelCase/variant mapping are identical to before (lib/media-attribution.ts);
      // only WHICH (tweet, media) junctions are written changed.
      const pageMediaMap = buildPageMediaMap(includes?.media);
      for (const { mediaKey, media } of ownedMediaFor(tweet, pageMediaMap, tweet.id)) {
        enqueue(
          database.doc(`users/${uid}/media/${mediaKey}`),
          mediaDocData(media, FieldValue.serverTimestamp()),
        );
        enqueue(
          database.doc(`users/${uid}/includes/${mediaJunctionDocId(tweet.id, mediaKey)}`),
          mediaJunctionData(tweet.id, mediaKey),
        );
      }

      const refs = tweet.referenced_tweets ?? [];
      const includesTweets = includes?.tweets ?? [];
      for (const r of refs) {
        enqueue(database.doc(`users/${uid}/includes/${tweet.id}_ref_${r.id}`), {
          tweetId: tweet.id,
          referencedTweetId: r.id,
          type: r.type,
          kind: "referenced_tweet",
        });

        // Persist the quoted tweet's body as a referenced=true tweet doc so the
        // Android card can render the quote (author + text). The X API already
        // returns the body in includes.tweets[] (the referenced_tweets.id +
        // referenced_tweets.id.author_id expansions); we just never wrote it.
        //
        // Only `quoted` references carry a body we surface — replied_to/retweeted
        // are excluded. A deleted/protected/suspended quote is silently omitted
        // from includes.tweets (no errors[]), so we write only the _ref_ doc above
        // and the client renders the "unavailable" placeholder.
        //
        // `referenced: true` keeps it out of the top-level feed: the Android reader
        // skips referenced docs in getAllTweetIds and the server pending_delete diff
        // excludes them (see sub-step 4g), and the quoted author was already written
        // by the includes.users loop above. The quoted body is keyed by its own id and
        // enqueue() dedups by path, so a quote shared by several bookmarked tweets in
        // one page is written once.
        //
        // A tweet the user bookmarked — in an EARLIER poll (`existingIds`, a stored doc
        // without `referenced`) or in THIS one (`collectedIds`) — must keep its real doc:
        // a `{merge: true}` write of `referenced: true` here would silently flip that
        // bookmark out of every count, diff and client enumeration. Skip the body write
        // for those ids (the media attribution below is harmless either way).
        if (r.type === "quoted") {
          const qt = includesTweets.find((t) => t.id === r.id);
          const isRealBookmark = qt !== undefined && (existingIds.has(qt.id) || collectedIds.has(qt.id));
          if (qt && !isRealBookmark) {
            const qtr = qt as Record<string, unknown>;
            const { public_metrics: _qtMetrics, ...qtWithoutMetrics } = qtr;
            enqueue(database.doc(`users/${uid}/tweets/${qt.id}`), {
              ...qtWithoutMetrics,
              tweetId: qt.id,
              authorId: qtr.author_id,
              createdAt: normalizeCreatedAt(qtr.created_at),
              conversationId: qtr.conversation_id,
              inReplyToUserId: qtr.in_reply_to_user_id,
              referenced: true,
              pending_delete: false,
              updatedAt: FieldValue.serverTimestamp(),
            });

            // Attribute the quoted tweet's OWN media to its body doc. X v2 does NOT
            // promote a quoted tweet's media into the quoter's attachments.media_keys —
            // it lives on the quoted tweet object in includes.tweets (the global
            // attachments.media_keys expansion populates it), and the media objects are
            // in the same page-level includes.media bag. Mirrors the top-level write so
            // the quoted block renders its own image/video on the correct (quoted) tweet.
            for (const { mediaKey, media } of ownedMediaFor(qt, pageMediaMap, qt.id as string)) {
              enqueue(
                database.doc(`users/${uid}/media/${mediaKey}`),
                mediaDocData(media, FieldValue.serverTimestamp()),
              );
              enqueue(
                database.doc(`users/${uid}/includes/${mediaJunctionDocId(qt.id, mediaKey)}`),
                mediaJunctionData(qt.id, mediaKey),
              );
            }
          }
        }
      }

      const annotations = tweet.entities?.annotations ?? [];
      for (const ann of annotations) {
        enqueue(
          database.doc(
            `users/${uid}/textAnnotations/${tweet.id}_${ann.type}_${ann.start}_${ann.end}`,
          ),
          { tweetId: tweet.id, ...ann },
        );
      }
    }

    // A flagged bookmark that X lists again was re-bookmarked: clear the flag so
    // the card stops rendering as pending removal.
    for (const id of reappearedIds) {
      enqueue(database.doc(`users/${uid}/tweets/${id}`), {
        pending_delete: false,
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    // Sub-step 4g: pending_delete diff.
    //
    // Semantics: a stored tweet is "still present" if X echoed it in this poll's
    // response stream (collected as new, or met as a stored tweet). When
    // stop-on-overlap fires, nothing below the first stored tweet was examined, so
    // no stored tweet can be flagged. When pagination completes naturally (no
    // overlap, as in a reconcile pass) and the list is under the X window, the
    // response covers everything X has → unseen stored ids are safely flaggable.
    //
    // The pre-write snapshot (`existingIds` / `deletedSet`) was read above, before
    // the write loop, for exactly this reason.

    // Commit writes in 450-op chunks.
    for (let i = 0; i < writes.length; i += BATCH_SIZE) {
      const batch: WriteBatch = database.batch();
      const chunk = writes.slice(i, i + BATCH_SIZE);
      for (const [ref, data] of chunk) {
        batch.set(ref, data, { merge: true });
      }
      await batch.commit();
    }
    // Removal is provable only when this poll saw the WHOLE list X holds: it did
    // not stop on overlap (an incremental poll never pages past the first stored
    // tweet, so everything below it is unknown) and X returned fewer bookmarks than
    // its 800 window (a capped list drops old bookmarks that are still saved).
    if (!stoppedOnOverlap && seenIds.size < BOOKMARK_WINDOW_CAP) {
      flaggedCount = await flagRemovedBookmarks(database, uid, existingIds, deletedSet, seenIds);
    }

    // Compute new BigInt-max boundary for the success-path patch (used in
    // finally below). Newer collected ids supersede the existing cache.
    // Wrapped in try/catch: defensive against non-numeric ids (test fixtures
    // use synthetic strings; production snowflakes are always numeric).
    if (collected.length > 0) {
      try {
        const base = latestIdInDb ? BigInt(latestIdInDb) : 0n;
        const newMax = collected.reduce(
          (max, { tweet }) => (BigInt(tweet.id) > max ? BigInt(tweet.id) : max),
          base,
        );
        if (newMax > 0n && (!latestIdInDb || newMax > BigInt(latestIdInDb))) {
          newLatestTweetId = newMax.toString();
        }
      } catch {
        // Non-numeric id — skip cache update; the existing cache stays.
      }
    }

    succeeded = true;
    return {
      ok: true,
      itemsAdded: collectedCount,
      itemsFlaggedPendingDelete: flaggedCount,
    };
  } finally {
    if (!succeeded && !pollFailed) pollFailed = "poll_failed";
    await writeFinalStatus(database, uid, statusRef, {
      pollFailed,
      collectedCount,
      resolvedXUserId,
      newLatestTweetId,
    });
  }
}
