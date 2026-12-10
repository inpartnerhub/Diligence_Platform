import { randomBytes } from "node:crypto";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const store = new Map<string, string>();
const listeners = new Map<string, Array<(...args: unknown[]) => void>>();
const mockConnect = vi.fn();
const mockCreateClient = vi.fn();

vi.mock("server-only", () => ({}));
vi.mock("redis", () => {
  const client = {
    on: (event: string, handler: (...args: unknown[]) => void) => {
      const list = listeners.get(event) ?? [];
      list.push(handler);
      listeners.set(event, list);
      return client;
    },
    connect: () => mockConnect(client),
    get: async (key: string) => store.get(key) ?? null,
    set: async (key: string, value: string) => void store.set(key, value),
    del: async (key: string) => void store.delete(key),
  };
  return {
    createClient: (options: unknown) => {
      mockCreateClient(options);
      return client;
    },
  };
});

import { readSession, type SessionData, writeSession } from "./session-store";

const session: SessionData = {
  accessToken: "access-token-value",
  refreshToken: "refresh-token-value",
  idToken: "id-token-value",
  expiresAt: 1_900_000_000,
  user: { id: "u1", name: "User", email: "user@example.com", roles: [] },
};
const key = () => randomBytes(32).toString("base64");

function emit(event: string) {
  for (const handler of listeners.get(event) ?? []) {
    handler();
  }
}

describe("session store encryption (#172)", () => {
  beforeEach(() => {
    store.clear();
    listeners.clear();
    mockCreateClient.mockClear();
    mockConnect.mockReset().mockImplementation(async (client) => client);
    (globalThis as unknown as { diligenceRedis?: unknown }).diligenceRedis = undefined;
    vi.stubEnv("REDIS_URL", "redis://localhost:6379/1");
    vi.stubEnv("REDIS_PASSWORD", "");
    vi.stubEnv("SESSION_ENCRYPTION_KEY", key());
    vi.stubEnv("SESSION_ENCRYPTION_KEY_PREVIOUS", "");
  });

  afterEach(() => vi.unstubAllEnvs());

  it("stores no readable token in Redis and reads the session back", async () => {
    await writeSession("sid", session, 600);

    const raw = store.get("diligence:session:sid") ?? "";
    expect(raw).toMatch(/^enc1\./);
    for (const secret of [
      "access-token-value",
      "refresh-token-value",
      "id-token-value",
      "user@example.com",
    ]) {
      expect(raw).not.toContain(secret);
    }
    expect(await readSession("sid")).toEqual(session);
  });

  it("keeps sessions across a key rotation while the previous key is configured", async () => {
    const old = process.env.SESSION_ENCRYPTION_KEY ?? "";
    await writeSession("sid", session, 600);

    vi.stubEnv("SESSION_ENCRYPTION_KEY", key());
    vi.stubEnv("SESSION_ENCRYPTION_KEY_PREVIOUS", old);
    expect(await readSession("sid")).toEqual(session);

    vi.stubEnv("SESSION_ENCRYPTION_KEY_PREVIOUS", "");
    expect(await readSession("sid")).toBeNull();
  });

  it("treats a plaintext record from before #172 as no session", async () => {
    store.set("diligence:session:sid", JSON.stringify(session));

    expect(await readSession("sid")).toBeNull();
  });

  it("passes redisPassword separately and configures fail-fast socket options", async () => {
    vi.stubEnv("REDIS_PASSWORD", "p@ss:w/ord?#1");
    await readSession("sid");

    expect(mockCreateClient).toHaveBeenCalledWith(
      expect.objectContaining({
        url: "redis://localhost:6379/1",
        password: "p@ss:w/ord?#1",
        disableOfflineQueue: true,
        socket: expect.objectContaining({
          connectTimeout: 3000,
          reconnectStrategy: expect.any(Function),
        }),
      }),
    );

    const opts = mockCreateClient.mock.calls[0]?.[0] as {
      socket: { reconnectStrategy: (retries: number) => number | false };
    };
    expect(opts.socket.reconnectStrategy(1)).toBe(200);
    expect(opts.socket.reconnectStrategy(10)).toBe(2000);
    expect(opts.socket.reconnectStrategy(11)).toBe(false);
  });

  it("clears the cached connection on connect failure and end event so subsequent calls recover", async () => {
    mockConnect.mockRejectedValueOnce(new Error("SocketTimeoutError"));
    await expect(readSession("sid")).rejects.toThrow("SocketTimeoutError");

    await expect(readSession("sid")).resolves.toBeNull();
    expect(mockCreateClient).toHaveBeenCalledTimes(2);

    emit("end");
    await expect(readSession("sid")).resolves.toBeNull();
    expect(mockCreateClient).toHaveBeenCalledTimes(3);
  });
});
