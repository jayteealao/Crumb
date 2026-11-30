import { onCall, HttpsError } from "firebase-functions/v2/https";
import { logger } from "firebase-functions/v2";
import type {
  DocumentReference,
  QueryDocumentSnapshot,
} from "firebase-admin/firestore";


/** How long the erasure holds the poll lease: longer than any single poll. */
const ERASURE_LEASE_MS = 15 * 60_000;

const BATCH_SIZE = 499; // Firestore batch limit is 500 ops; stay one below.
const PAGE_SIZE = 499;

// All sub-collection names that live under `users/{uid}/`.
const USER_SUBCOLLECTIONS = [
  "tweets",
  "metrics",
  "twitter_users",
  "includes",
  "media",
  "sync_status",
  "textAnnotations",
] as const;

/**
 * Erases all data held for the authenticated caller and deletes their Firebase
 * Auth account. Satisfies GDPR Art. 17 / CCPA § 1798.105 "right to erasure".
 *
 * Deletion cascade (all scoped strictly to the caller's own UID):
 *   0. Stop polling first: unlink, hold the poll lease for the erasure, and
 *      delete the GCP Secret Manager refresh-token secret, so no scheduled poll
 *      starts during the sweep and none can start after it.
 *   1. Firestore sub-collections under `users/{uid}/`:
 *      tweets, metrics, twitter_users, includes, media, sync_status,
 *      textAnnotations  — paged in 500-doc batches to stay within Firestore
 *      limits.
 *   2. The top-level `users/{uid}` document itself.
 *   3. The Firebase Auth user record — the account is gone after this step.
 *   4. A second sweep, for any write a poll already in flight when the erasure
 *      started made after the first sweep.
 *
 * @param request - callable request; `request.data` is ignored.
 *   `request.auth` must be present.
 * @returns `{ ok: true }` — the client should sign out and navigate to the
 *   login screen after receiving this.
 * @throws {HttpsError} `"unauthenticated"` – when `request.auth` is absent.
 * @throws {HttpsError} `"internal"` – when any server-side step fails.
 */
export const deleteAccount = onCall(
  { region: "europe-west2", timeoutSeconds: 540, memory: "512MiB" },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign-in required");
    }

    const uid = request.auth.uid;

    const { db } = await import("../lib/admin");
    const { deleteRefreshToken } = await import("../lib/secrets");
    const { getAuth } = await import("firebase-admin/auth");
    const { Timestamp } = await import("firebase-admin/firestore");

    const database = db();

    // ── 0. Stop polling before deleting anything ─────────────────────────
    const now = Timestamp.now();
    await database.doc(`users/${uid}/sync_status/state`).set(
      {
        linked: false,
        poll_lease: {
          holder: "erasure",
          acquired_at: now,
          expires_at: Timestamp.fromMillis(now.toMillis() + ERASURE_LEASE_MS),
        },
      },
      { merge: true },
    );
    let secretDeleteFailed = false;
    try {
      await deleteRefreshToken(uid);
    } catch (err) {
      // Not fatal to the erasure (the Auth deletion is the critical step), but a
      // live X credential outliving the account needs an operator: ERROR, with
      // the uid as the handle for the secret.
      secretDeleteFailed = true;
      logger.error("delete_account_secret_orphaned", {
        uid,
        error: (err as Error).message,
        stack: (err as Error).stack,
      });
    }

    // ── 1. Delete all Firestore sub-collections ──────────────────────────
    const sweepCollection = async (subcol: string): Promise<number> => {
      let deleted = 0;
      {
        const colRef = database.collection(`users/${uid}/${subcol}`);
        let lastDoc: QueryDocumentSnapshot | undefined;
        let pageEmpty = false;

        while (!pageEmpty) {
          let query = colRef.orderBy("__name__").limit(PAGE_SIZE);
          if (lastDoc) query = query.startAfter(lastDoc);

          const snap = await query.get();
          if (snap.empty) {
            pageEmpty = true;
            break;
          }

          // Commit deletions in BATCH_SIZE chunks so we never exceed the 500-op
          // limit even if PAGE_SIZE is bumped in the future.
          const refs: DocumentReference[] = snap.docs.map((d) => d.ref);
          for (let i = 0; i < refs.length; i += BATCH_SIZE) {
            const chunk = refs.slice(i, i + BATCH_SIZE);
            const batch = database.batch();
            for (const ref of chunk) {
              batch.delete(ref);
            }
            await batch.commit();
            deleted += chunk.length;
          }

          lastDoc = snap.docs[snap.docs.length - 1];
          if (snap.docs.length < PAGE_SIZE) {
            pageEmpty = true;
          }
        }
      }

      return deleted;
    };
    const sweep = async (): Promise<number> => {
      // The data collections are independent, so they are swept in parallel;
      // sync_status (which holds the erasure's poll lease) goes last.
      const counts = await Promise.all(
        USER_SUBCOLLECTIONS.filter((c) => c !== "sync_status").map(
          sweepCollection,
        ),
      );
      const statusCount = await sweepCollection("sync_status");
      // ── 2. Delete the top-level users/{uid} document ─────────────────────
      await database.doc(`users/${uid}`).delete();
      return counts.reduce((a, b) => a + b, statusCount);
    };
    let totalDeleted = await sweep();

    // ── 3. Delete the Firebase Auth user ─────────────────────────────────
    try {
      await getAuth().deleteUser(uid);
    } catch (err) {
      logger.error("delete_account_auth_failed", {
        uid,
        error: (err as Error).message,
        stack: (err as Error).stack,
      });
      throw new HttpsError("internal", "auth_delete_failed");
    }

    // ── 4. Second sweep for writes of a poll that was already in flight ──
    totalDeleted += await sweep();

    logger.info("delete_account_complete", {
      uid,
      firestoreDocsDeleted: totalDeleted,
      secretDeleteFailed,
    });
    return { ok: true };
  },
);
