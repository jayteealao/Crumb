import { HttpsError } from "firebase-functions/v2/https";

import { db } from "./admin";

/** Firestore document the security rules also consult: `{ emails: { [email]: true } }`. */
export const ALLOWLIST_DOC_PATH = "config/allowed_emails";

/** Structural subset of a callable's `request.auth` (avoids importing the private AuthData type). */
export interface CallableAuth {
  uid: string;
  token?: { email?: unknown; email_verified?: unknown };
}

/**
 * Server-side twin of the `firestore.rules` allowlist gate.
 *
 * The rules gate every client read/write under `users/{uid}/**` on the caller's email being
 * present in `config/allowed_emails`, but callables and the OAuth callback write through the
 * Admin SDK — which bypasses the rules — so without this guard ANY Google account that can sign
 * into the Firebase project could link an X account, mint a per-uid Secret Manager secret, be
 * included in the twice-daily poll and drive the backfill callables' outbound fetches on the
 * operator's quota. Every side-effecting callable calls this before its first write.
 *
 * Fails CLOSED: a missing allowlist doc, a missing/unverified email claim or an absent entry
 * all deny — exactly like the rules' `get(...)` against a missing document.
 *
 * @throws {HttpsError} `"unauthenticated"` when `auth` is absent.
 * @throws {HttpsError} `"permission-denied"` when the caller's email is not allowlisted.
 */
export async function assertAllowlisted(auth: CallableAuth | undefined): Promise<void> {
  if (!auth) {
    throw new HttpsError("unauthenticated", "Sign-in required");
  }
  const email = auth.token?.email;
  if (typeof email !== "string" || email.length === 0) {
    throw new HttpsError("permission-denied", "not_allowlisted");
  }
  // An email/password account can claim any address without proving it owns
  // it, so an unverified claim never matches the allowlist.
  if (auth.token?.email_verified !== true) {
    throw new HttpsError("permission-denied", "not_allowlisted");
  }
  const snap = await db().doc(ALLOWLIST_DOC_PATH).get();
  const emails = ((snap.data() ?? {}) as { emails?: Record<string, unknown> }).emails ?? {};
  if (emails[email] !== true) {
    throw new HttpsError("permission-denied", "not_allowlisted");
  }
}
