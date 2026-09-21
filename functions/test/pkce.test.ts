// Unit tests for lib/pkce.ts — the server-side PKCE verifier store that doubles as the
// single-use nonce guard for oauthCallback.

import { createFakeDb, type FakeContext } from "./fakes/firestore";

jest.mock("../src/lib/admin", () => ({
  db: jest.fn(),
  app: jest.fn(),
}));

jest.mock("firebase-admin/firestore", () => ({
  FieldValue: {
    serverTimestamp: jest.fn(() => "<server-ts>"),
    delete: jest.fn(() => "<delete>"),
  },
}));

import { db as mockedDbFn } from "../src/lib/admin";
import { storeCodeVerifier, consumeCodeVerifier, InvalidPkceStateError, PKCE_COLLECTION } from "../src/lib/pkce";

const mockedDb = mockedDbFn as jest.Mock;

function setupFake(): FakeContext {
  const ctx = createFakeDb();
  mockedDb.mockReturnValue(ctx.db);
  return ctx;
}

const CV = "verifier-43chars-AAAAAAAAAAAAAAAAAAAAAAAA";
const future = () => new Date(Date.now() + 600_000);

describe("pkce verifier store", () => {
  beforeEach(() => jest.clearAllMocks());

  it("stores then consumes exactly once; the verifier is removed on consumption", async () => {
    const ctx = setupFake();
    await storeCodeVerifier("uid1", "n1", CV, future());
    expect(await consumeCodeVerifier("n1", "uid1")).toBe(CV);
    const stamped = ctx.journal.find(
      (e) => e.op === "set" && e.path === `${PKCE_COLLECTION}/n1` && (e as { data: Record<string, unknown> }).data.usedAt,
    );
    expect(stamped).toBeDefined();
    expect((stamped as { data: Record<string, unknown> }).data.cv).toBe("<delete>");
    // Replay is rejected.
    await expect(consumeCodeVerifier("n1", "uid1")).rejects.toBeInstanceOf(InvalidPkceStateError);
  });

  it("rejects an unknown nonce", async () => {
    setupFake();
    await expect(consumeCodeVerifier("never-minted", "uid1")).rejects.toThrow("invalid_pkce_state_unknown_nonce");
  });

  it("rejects a nonce minted for another uid", async () => {
    setupFake();
    await storeCodeVerifier("uid1", "n2", CV, future());
    await expect(consumeCodeVerifier("n2", "uid2")).rejects.toThrow("invalid_pkce_state_uid_mismatch");
  });

  it("rejects an expired verifier", async () => {
    setupFake();
    await storeCodeVerifier("uid1", "n3", CV, new Date(Date.now() - 1_000));
    await expect(consumeCodeVerifier("n3", "uid1")).rejects.toThrow("invalid_pkce_state_expired");
  });
});
