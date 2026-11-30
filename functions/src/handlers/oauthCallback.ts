import { createHash } from "node:crypto";
import { onRequest } from "firebase-functions/v2/https";
import { logger } from "firebase-functions/v2";

/**
 * HTTP handler that receives the X/Twitter OAuth 2.0 PKCE authorization callback.
 *
 * @remarks
 * X redirects the user's browser here after they approve the OAuth consent screen.
 * The handler:
 * 1. Validates the `state` parameter by verifying the signed JWT minted by
 *    `mintOAuthState` (CSRF protection), then atomically consumes the server-side
 *    PKCE verifier stored under the state's nonce (single-use guard; the verifier
 *    never travels on the redirect URLs).
 * 2. Exchanges the `code` parameter for tokens at the X token endpoint
 *    (`grant_type=authorization_code`).
 * 3. Stores the resulting refresh token in Secret Manager via `setRefreshToken`.
 * 4. Sets `sync_status/state.linked = true` in Firestore.
 * 5. Runs `runPoll` and waits for it up to `FANOUT_BUDGET_MS` before redirecting,
 *    so on Gen 2 (Cloud Run) — where CPU is throttled once the response is sent —
 *    the first bookmarks are actually written rather than left to a frozen
 *    background task. A poll that outlives the budget keeps going best-effort and
 *    the app's own refresh picks up whatever remains.
 * 6. Redirects the browser to the deep-link URI `crumbs://graphitenerd.xyz/x-oauth-complete`
 *    on success, or `crumbs://graphitenerd.xyz/x-oauth-error?reason=<code>` on failure.
 *
 * All recoverable errors redirect to the error deep-link rather than returning
 * HTTP error statuses, ensuring the Android custom tab can hand off cleanly.
 *
 * @param req - Express-style HTTP request. Expected query params:
 *   - `code` (string) – authorization code from X.
 *   - `state` (string) – signed state token minted by `mintOAuthState`.
 * @param res - Express-style HTTP response. Responds with a 302 redirect on
 *   both success and most failure paths; 400 for missing/invalid params; 500
 *   for unexpected internal errors.
 */
const X_TOKEN_ENDPOINT = "https://api.x.com/2/oauth2/token";
const REDIRECT_URI = "https://europe-west2-crumbs-a4fdb.cloudfunctions.net/oauthCallback";
const DEEP_LINK_SUCCESS = "crumbs://graphitenerd.xyz/x-oauth-complete";
const DEEP_LINK_ERROR = "crumbs://graphitenerd.xyz/x-oauth-error";
// How long the callback waits for the first poll before redirecting (the onRequest
// default timeout is 60 s; this leaves ample headroom for the token exchange).
export const FANOUT_BUDGET_MS = 25_000;

/**
 * Await `work` for at most `budgetMs`; resolves `true` when it finished in time. The
 * timer is always cleared so a fast completion never leaves a dangling handle.
 */
export async function awaitWithinBudget(work: Promise<unknown>, budgetMs: number): Promise<boolean> {
  let handle: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      work.then(() => true),
      new Promise<boolean>((resolve) => {
        handle = setTimeout(() => resolve(false), budgetMs);
      }),
    ]);
  } finally {
    if (handle) clearTimeout(handle);
  }
}

function firstQueryValue(value: unknown): string | undefined {
  if (typeof value === "string") return value;
  if (Array.isArray(value) && typeof value[0] === "string") return value[0];
  return undefined;
}

export const oauthCallback = onRequest(async (req, res) => {
  try {
    const code = firstQueryValue(req.query.code);
    const state = firstQueryValue(req.query.state);

    if (!code || !state) {
      // X redirects with ?error=access_denied when the user cancels consent.
      logger.warn("oauth_callback_missing_params", {
        hasCode: Boolean(code),
        hasState: Boolean(state),
        error: firstQueryValue(req.query.error),
      });
      res.status(400).send("missing params");
      return;
    }

    const { verifyOAuthState } = await import("../lib/state");
    let claims;
    try {
      claims = await verifyOAuthState(state);
    } catch (err) {
      // An expired, forged or malformed state; also a signing-key or clock fault,
      // which would otherwise surface only as users failing to link.
      logger.warn("oauth_callback_state_rejected", { reason: (err as Error).message });
      res.status(400).send("invalid state");
      return;
    }

    const { getXClientCredentials, setRefreshToken } = await import("../lib/secrets");
    const { db } = await import("../lib/admin");
    const { FieldValue } = await import("firebase-admin/firestore");
    const { consumeCodeVerifier, InvalidPkceStateError } = await import("../lib/pkce");

    // Single-use nonce guard + PKCE verifier retrieval in one transaction: the
    // verifier doc under `oauth_nonces/{nonce}` must exist for this uid, be unused
    // and unexpired; consuming it stamps `usedAt` and deletes the verifier, so a
    // replayed callback URL is rejected and the secret never outlives the exchange.
    let codeVerifier: string;
    try {
      codeVerifier = await consumeCodeVerifier(claims.nonce, claims.uid);
    } catch (err: unknown) {
      if (err instanceof InvalidPkceStateError) {
        logger.warn("oauth_callback_nonce_rejected", {
          // A short digest ties retries of one callback together without
          // logging the nonce itself.
          nonceHash: createHash("sha256").update(claims.nonce).digest("hex").slice(0, 12),
          uid: claims.uid,
          reason: err.message,
        });
        res.status(400).send("invalid state");
        return;
      }
      throw err;
    }

    const { clientId, clientSecret } = await getXClientCredentials();
    const basic = Buffer.from(`${clientId}:${clientSecret}`, "utf8").toString("base64");

    const body = new URLSearchParams({
      code,
      grant_type: "authorization_code",
      redirect_uri: REDIRECT_URI,
      code_verifier: codeVerifier,
    });

    const response = await fetch(X_TOKEN_ENDPOINT, {
      method: "POST",
      headers: {
        "Content-Type": "application/x-www-form-urlencoded",
        Authorization: `Basic ${basic}`,
      },
      body,
    });

    const statusDoc = db().doc(`users/${claims.uid}/sync_status/state`);

    if (!response.ok) {
      const errorCode = await extractErrorCode(response);
      // A 4xx is the user's (an expired or reused code); a 5xx is X's outage or
      // our client misconfiguration and must reach error alerting.
      const level = response.status >= 500 ? "error" : "warn";
      logger[level]("oauth_callback_token_exchange_failed", {
        uid: claims.uid,
        status: response.status,
        error: errorCode,
      });
      await statusDoc.set(
        {
          linked: false,
          lastError: errorCode,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true },
      );
      res.redirect(302, `${DEEP_LINK_ERROR}?reason=${encodeURIComponent(errorCode)}`);
      return;
    }

    const payload = (await response.json()) as { refresh_token?: unknown };
    const refreshToken = typeof payload.refresh_token === "string" ? payload.refresh_token : null;
    if (!refreshToken) {
      logger.error("oauth_callback_missing_refresh_token", { uid: claims.uid });
      await statusDoc.set(
        {
          linked: false,
          lastError: "missing_refresh_token",
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true },
      );
      res.redirect(302, `${DEEP_LINK_ERROR}?reason=missing_refresh_token`);
      return;
    }

    await setRefreshToken(claims.uid, refreshToken);
    await statusDoc.set(
      {
        linked: true,
        lastPolledAt: null,
        lastError: null,
        // Re-resolve the X user on the next poll: this link may be another account.
        xUserId: FieldValue.delete(),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );

    logger.info("oauth_callback_linked", { uid: claims.uid });

    // Fan out to runPoll so the first bookmarks land before the app regains focus.
    // Awaited up to FANOUT_BUDGET_MS: after `res.redirect` a Gen 2 instance has its
    // CPU throttled, so a fire-and-forget poll could stall mid-run (holding the poll
    // lease until its TTL lapses). Errors are logged and never affect the redirect.
    const fanOut = (async () => {
      try {
        const { runPoll } = await import("../lib/poll");
        const result = await runPoll(claims.uid);
        logger.info("oauth_callback_fanout_poll", { uid: claims.uid, result });
      } catch (err) {
        logger.error("oauth_callback_fanout_poll_failed", {
          uid: claims.uid,
          error: (err as Error).message,
        });
      }
    })();
    const completed = await awaitWithinBudget(fanOut, FANOUT_BUDGET_MS);
    if (!completed) {
      logger.warn("oauth_callback_fanout_poll_over_budget", { uid: claims.uid, budgetMs: FANOUT_BUDGET_MS });
    }

    res.redirect(302, DEEP_LINK_SUCCESS);
  } catch (e) {
    logger.error("oauth_callback_unexpected", { error: (e as Error).message, stack: (e as Error).stack });
    res.status(500).send("internal");
  }
});

async function extractErrorCode(response: Response): Promise<string> {
  try {
    const parsed = (await response.json()) as { error?: unknown };
    if (typeof parsed.error === "string") return parsed.error;
  } catch {
    // fall through
  }
  return `http_${response.status}`;
}
