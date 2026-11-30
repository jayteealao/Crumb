// Unit tests for lib/allowlist.ts — the server-side twin of the firestore.rules
// allowlist gate. Fails closed on a missing doc, a missing email claim, or an absent entry.

import { createFakeDb, type FakeContext } from "./fakes/firestore";

jest.mock("../src/lib/admin", () => ({
  db: jest.fn(),
  app: jest.fn(),
}));

jest.mock("firebase-admin/firestore", () => ({
  FieldValue: { serverTimestamp: jest.fn(() => "<server-ts>") },
  Timestamp: { now: () => ({ toMillis: () => Date.now() }) },
}));

import { db as mockedDbFn } from "../src/lib/admin";
import { assertAllowlisted, ALLOWLIST_DOC_PATH } from "../src/lib/allowlist";
import { triggerPoll } from "../src/handlers/triggerPoll";

const mockedDb = mockedDbFn as jest.Mock;

function setupFake(): FakeContext {
  const ctx = createFakeDb();
  mockedDb.mockReturnValue(ctx.db);
  return ctx;
}

async function codeOf(p: Promise<unknown>): Promise<string | undefined> {
  try {
    await p;
    return undefined;
  } catch (e) {
    return (e as { code?: string }).code;
  }
}

describe("assertAllowlisted", () => {
  beforeEach(() => jest.clearAllMocks());

  it("throws unauthenticated when auth is absent", async () => {
    setupFake();
    expect(await codeOf(assertAllowlisted(undefined))).toBe("unauthenticated");
  });

  it("denies when the token carries no email claim", async () => {
    const ctx = setupFake();
    ctx.seed(ALLOWLIST_DOC_PATH, { emails: { "owner@example.com": true } });
    expect(await codeOf(assertAllowlisted({ uid: "u1" }))).toBe("permission-denied");
  });

  it("denies (fails closed) when the allowlist document is missing", async () => {
    setupFake();
    expect(
      await codeOf(assertAllowlisted({ uid: "u1", token: { email: "owner@example.com", email_verified: true } })),
    ).toBe("permission-denied");
  });

  it("denies an email that is not in the map (or mapped to a non-true value)", async () => {
    const ctx = setupFake();
    ctx.seed(ALLOWLIST_DOC_PATH, { emails: { "owner@example.com": true, "off@example.com": false } });
    expect(
      await codeOf(assertAllowlisted({ uid: "u1", token: { email: "stranger@example.com" } })),
    ).toBe("permission-denied");
    expect(
      await codeOf(assertAllowlisted({ uid: "u1", token: { email: "off@example.com" } })),
    ).toBe("permission-denied");
  });

  it("denies an allowlisted email whose claim is not verified", async () => {
    const ctx = setupFake();
    ctx.seed(ALLOWLIST_DOC_PATH, { emails: { "owner@example.com": true } });
    expect(
      await codeOf(
        assertAllowlisted({ uid: "u1", token: { email: "owner@example.com", email_verified: false } }),
      ),
    ).toBe("permission-denied");
    expect(
      await codeOf(assertAllowlisted({ uid: "u1", token: { email: "owner@example.com" } })),
    ).toBe("permission-denied");
  });

  it("allows an allowlisted email", async () => {
    const ctx = setupFake();
    ctx.seed(ALLOWLIST_DOC_PATH, { emails: { "owner@example.com": true } });
    await expect(
      assertAllowlisted({ uid: "u1", token: { email: "owner@example.com", email_verified: true } }),
    ).resolves.toBeUndefined();
  });

  it("gates a real callable (triggerPoll) before any side effect", async () => {
    const ctx = setupFake();
    ctx.seed(ALLOWLIST_DOC_PATH, { emails: { "owner@example.com": true } });
    ctx.seed("users/uid1/sync_status/state", { linked: true });
    const runner = triggerPoll as unknown as {
      run: (request: { auth?: unknown; data?: unknown; rawRequest?: unknown }) => Promise<unknown>;
    };
    expect(
      await codeOf(
        runner.run({ auth: { uid: "uid1", token: { email: "stranger@example.com" } }, data: {}, rawRequest: {} }),
      ),
    ).toBe("permission-denied");
    // No poll lease / status write happened for the rejected caller.
    const writes = ctx.journal.filter((e) => e.op === "set" && e.path.startsWith("users/uid1/"));
    expect(writes).toHaveLength(0);
  });
});
