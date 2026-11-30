import { onSchedule } from "firebase-functions/v2/scheduler";
import { logger } from "firebase-functions/v2";

/** Users polled in parallel per scheduled run (see the fan-out note in the handler). */
const POLL_CONCURRENCY = 4;

/**
 * Scheduled twice-daily X/Twitter bookmark poll for all linked users.
 *
 * @remarks
 * Runs at 09:00 and 21:00 UTC every day (`0 9,21 * * *`). Configured with
 * 540 s timeout (Gen 2 event-driven maximum) and 512 MiB memory to provide
 * headroom for large bookmark diff sets (~800 tweets).
 *
 * Iterates all users with `sync_status/state.linked == true` using a
 * Firestore `collectionGroup` query. Requires the `firestore.indexes.json`
 * single-field index on `sync_status.linked` to be deployed and built before
 * the first run. Per-user failures are caught and logged so one bad account
 * does not abort the batch.
 *
 * @param event - Cloud Scheduler event metadata (`event.scheduleTime`,
 *   `event.jobName`). No application-level input is required.
 * @returns `void` — side effects are written to Firestore and logged.
 */
export const dailyPoll = onSchedule(
  {
    schedule: "0 9,21 * * *",
    timeZone: "UTC",
    region: "europe-west2",
    timeoutSeconds: 540,
    memory: "512MiB",
  },
  async (event) => {
    const { db } = await import("../lib/admin");
    const { runPoll } = await import("../lib/poll");
    logger.info("daily_poll_started", {
      scheduleTime: event.scheduleTime,
      jobName: event.jobName,
    });

    const linkedSnap = await db()
      .collectionGroup("sync_status")
      .where("linked", "==", true)
      .get();

    // Fan users out with bounded concurrency. Strictly sequential polling let a few
    // slow or rate-limited users (each page can back off up to 60 s) starve the tail
    // of the linked-user list — the same users, every run — inside the 540 s budget.
    // Per-user leases in runPoll already serialise work per uid; the bound keeps the
    // shared X quota and the instance's sockets from being saturated.
    // The morning run walks each user's whole bookmark list once a day so a
    // bookmark removed on X is flagged pending_delete; the evening run stays
    // incremental to keep X reads low.
    const reconcile = new Date(event.scheduleTime ?? Date.now()).getUTCHours() < 12;
    const uids = linkedSnap.docs
      .map((doc) => doc.ref.parent.parent?.id)
      .filter((uid): uid is string => Boolean(uid));
    let next = 0;
    const worker = async (): Promise<void> => {
      while (next < uids.length) {
        const uid = uids[next++];
        try {
          const result = await runPoll(uid, { reason: "scheduled", reconcile });
          logger.info("daily_poll_user_completed", { uid, result });
        } catch (e) {
          logger.error("daily_poll_user_failed", { uid, error: (e as Error).message, stack: (e as Error).stack });
        }
      }
    };
    await Promise.all(
      Array.from({ length: Math.min(POLL_CONCURRENCY, uids.length) }, () => worker()),
    );

    logger.info("daily_poll_completed", { userCount: linkedSnap.docs.length });
  },
);
