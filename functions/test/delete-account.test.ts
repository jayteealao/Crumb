// Unit tests for handlers/deleteAccount.ts (onCall v2).

import { createFakeDb, type FakeContext } from "./fakes/firestore";

jest.mock("../src/lib/admin", () => ({
  db: jest.fn(),
  app: jest.fn(),
}));

jest.mock("../src/lib/secrets", () => ({
  deleteRefreshToken: jest.fn(),
}));

const deleteUser = jest.fn(async () => undefined);
jest.mock("firebase-admin/auth", () => ({
  getAuth: () => ({ deleteUser }),
}));

jest.mock("firebase-admin/firestore", () => ({
  Timestamp: {
    now: () => ({ toMillis: () => Date.now() }),
    fromMillis: (ms: number) => ({ toMillis: () => ms }),
  },
}));

const logSpy = { info: jest.fn(), warn: jest.fn(), error: jest.fn() };
jest.mock("firebase-functions/v2", () => {
  const actual = jest.requireActual("firebase-functions/v2");
  return { ...actual, logger: logSpy };
});

import { db as mockedDbFn } from "../src/lib/admin";
import { deleteRefreshToken as mockedDeleteRt } from "../src/lib/secrets";
import { deleteAccount } from "../src/handlers/deleteAccount";

const mockedDb = mockedDbFn as jest.Mock;
const mockedDeleteRefreshToken = mockedDeleteRt as jest.Mock;

type Runner = {
  run: (request: { auth?: { uid: string }; data?: unknown; rawRequest?: unknown }) => Promise<unknown>;
};

function setupFake(): FakeContext {
  const ctx = createFakeDb();
  mockedDb.mockReturnValue(ctx.db);
  return ctx;
}

describe("deleteAccount", () => {
  beforeEach(() => jest.clearAllMocks());

  it("stops polling and deletes the token before sweeping the data", async () => {
    const ctx = setupFake();
    ctx.seed("users/uid1/sync_status/state", { linked: true });
    ctx.seed("users/uid1/tweets/1", { id: "1" });
    const order: string[] = [];
    mockedDeleteRefreshToken.mockImplementation(async () => {
      order.push(`secret:tweets=${ctx.store.has("users/uid1/tweets/1")}`);
    });

    const result = await (deleteAccount as unknown as Runner).run({ auth: { uid: "uid1" }, data: {} });

    expect(result).toEqual({ ok: true });
    expect(order).toEqual(["secret:tweets=true"]);
    const firstSet = ctx.journal.find((e) => e.op === "set");
    expect(firstSet).toMatchObject({
      path: "users/uid1/sync_status/state",
      data: { linked: false, poll_lease: { holder: "erasure" } },
    });
    expect(ctx.store.has("users/uid1/tweets/1")).toBe(false);
    expect(ctx.store.has("users/uid1/sync_status/state")).toBe(false);
    expect(deleteUser).toHaveBeenCalledWith("uid1");
  });

  it("logs an orphaned secret at ERROR and still completes the erasure", async () => {
    setupFake();
    mockedDeleteRefreshToken.mockRejectedValue(new Error("sm down"));

    const result = await (deleteAccount as unknown as Runner).run({ auth: { uid: "uid1" }, data: {} });

    expect(result).toEqual({ ok: true });
    expect(logSpy.error.mock.calls.map((c) => c[0])).toContain("delete_account_secret_orphaned");
    expect(deleteUser).toHaveBeenCalledWith("uid1");
  });
});
