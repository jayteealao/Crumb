import { onCall, HttpsError } from "firebase-functions/v2/https";

import { assertAllowlisted } from "../lib/allowlist";

/**
 * On-demand X/Twitter bookmark poll triggered by the Android client (e.g. pull-to-refresh).
 *
 * @remarks
 * Configured with a 60 s timeout to accommodate a single-user backfill within
 * Gen 2 callable limits. Soft failures are returned as structured response
 * objects rather than thrown errors so the client can render them as distinct
 * UI states.
 *
 * @param request - Firebase callable request; `request.data` is ignored (no
 *   input payload required). `request.auth` must be present.
 * @returns runPoll's `PollResult`. On success:
 *   `{ ok: true, itemsAdded, itemsFlaggedPendingDelete }`. On a soft failure:
 *   `{ ok: false, reason }`, plus `retryAfter` (seconds) when `reason` is
 *   `"debounced"`. `reason` is one of `PollFailureReason` in lib/poll.ts:
 *   debounced, in_progress, no_refresh_token, refresh_revoked, refresh_failed,
 *   token_not_saved, rate_limited, x_payment_required, x_unauthorized,
 *   x_unavailable, x_request_failed, missing_x_user_id, x_user_lookup_failed,
 *   poll_failed.
 * @throws {HttpsError} `"unauthenticated"` – when `request.auth` is absent.
 * @throws {HttpsError} `"permission-denied"` (`not_allowlisted`) – when the
 *   caller's verified email is not on the allowlist.
 */
export const triggerPoll = onCall(
  { region: "europe-west2", timeoutSeconds: 60 },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign-in required");
    }
    await assertAllowlisted(request.auth);
    const { runPoll } = await import("../lib/poll");
    return await runPoll(request.auth.uid, { reason: "trigger" });
  },
);
