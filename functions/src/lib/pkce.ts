import { FieldValue } from "firebase-admin/firestore";

import { db } from "./admin";

/**
 * Server-side PKCE verifier store, keyed by the OAuth state nonce.
 *
 * RFC 7636 §4.1 requires the client to keep `code_verifier` private, so it must NOT ride in
 * the `state` parameter: the state is signed but not encrypted, is sent to X on the authorize
 * URL and echoed back on the callback URL — visible to the authorization server, the Custom
 * Tab / browser history, proxies and anyone observing the redirect. A party holding
 * `code` + such a state (+ the client secret) could exchange the code directly at X.
 *
 * Instead `mintOAuthState` persists the verifier here and `oauthCallback` consumes it in a
 * transaction that doubles as the single-use nonce guard: the doc must exist, belong to the
 * same uid, be unused and unexpired; on consumption the verifier is deleted from the doc so
 * it never outlives the exchange. The collection keeps its historical name so the Firestore
 * TTL policy on `expiresAt` continues to prune it.
 */
export const PKCE_COLLECTION = "oauth_nonces";

export class InvalidPkceStateError extends Error {
  constructor(reason: string) {
    super(`invalid_pkce_state_${reason}`);
    this.name = "InvalidPkceStateError";
  }
}

export async function storeCodeVerifier(
  uid: string,
  nonce: string,
  codeVerifier: string,
  expiresAt: Date,
): Promise<void> {
  // create() (not set) so a nonce collision — astronomically unlikely, 256 random bits —
  // fails loudly instead of overwriting another flow's verifier.
  await db().doc(`${PKCE_COLLECTION}/${nonce}`).create({
    uid,
    cv: codeVerifier,
    createdAt: FieldValue.serverTimestamp(),
    expiresAt,
  });
}

/**
 * Atomically consume the verifier for `nonce`. Throws [InvalidPkceStateError] when the doc
 * is missing (never minted / already pruned), was minted for another uid, was already used
 * (replay), or has expired.
 */
export async function consumeCodeVerifier(nonce: string, uid: string): Promise<string> {
  const ref = db().doc(`${PKCE_COLLECTION}/${nonce}`);
  return await db().runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    if (!snap.exists) throw new InvalidPkceStateError("unknown_nonce");
    const data = (snap.data() ?? {}) as {
      uid?: unknown;
      cv?: unknown;
      usedAt?: unknown;
      expiresAt?: { toMillis?: () => number } | Date;
    };
    if (data.uid !== uid) throw new InvalidPkceStateError("uid_mismatch");
    if (data.usedAt) throw new InvalidPkceStateError("replay");
    const expiresMs =
      data.expiresAt instanceof Date
        ? data.expiresAt.getTime()
        : data.expiresAt?.toMillis?.();
    if (typeof expiresMs === "number" && expiresMs < Date.now()) {
      throw new InvalidPkceStateError("expired");
    }
    if (typeof data.cv !== "string" || data.cv.length === 0) {
      throw new InvalidPkceStateError("missing_verifier");
    }
    tx.set(ref, { usedAt: FieldValue.serverTimestamp(), cv: FieldValue.delete() }, { merge: true });
    return data.cv;
  });
}
