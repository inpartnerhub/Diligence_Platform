import { beforeEach, describe, expect, it, vi } from "vitest";

// getSession talks to Next.js cookies, Redis and Keycloak; all three are replaced here (#174).
vi.mock("server-only", () => ({}));
vi.mock("next/headers", () => ({ cookies: vi.fn(), headers: vi.fn() }));
vi.mock("next/navigation", () => ({ redirect: vi.fn() }));
vi.mock("iron-session", () => ({ getIronSession: vi.fn(async () => ({ sid: "sid-1" })) }));
vi.mock("./oidc", () => ({ oidcConfiguration: vi.fn() }));
vi.mock("@/lib/config/env", () => ({ serverEnv: { sessionSecret: "x".repeat(32), secureCookies: false } }));
vi.mock("./session-store", () => ({ readSession: vi.fn(), updateSession: vi.fn(), deleteSession: vi.fn() }));
vi.mock("openid-client", () => ({ refreshTokenGrant: vi.fn() }));

import * as client from "openid-client";

import { getSession, safeReturnTo } from "./session";
import { deleteSession, readSession, updateSession } from "./session-store";

const jwt = (payload: object) => `h.${Buffer.from(JSON.stringify(payload)).toString("base64url")}.s`;
const now = () => Math.floor(Date.now() / 1000);

describe("getSession refresh (#174)", () => {
  beforeEach(() => {
    vi.mocked(client.refreshTokenGrant).mockReset();
    vi.mocked(deleteSession).mockReset().mockResolvedValue(undefined);
    vi.mocked(updateSession).mockReset().mockResolvedValue(undefined);
    vi.mocked(readSession)
      .mockReset()
      .mockResolvedValue({
        accessToken: "old",
        refreshToken: "refresh",
        expiresAt: now() - 1, // access token expired: refresh needed
        createdAt: now() - 50 * 60, // signed in 50 minutes ago
        user: { id: "u", name: "U", email: "u@x.test", roles: ["ANALYST"] },
      });
  });

  it("keeps an active user signed in past 30 minutes with the new refresh token's lifetime", async () => {
    vi.mocked(client.refreshTokenGrant).mockResolvedValue({
      access_token: jwt({ sub: "u", realm_access: { roles: ["analyst"] } }),
      refresh_token: "refresh-2",
      expires_in: 300,
      refresh_expires_in: 1800,
      claims: () => undefined,
    } as never);

    const session = await getSession();

    expect(session?.refreshToken).toBe("refresh-2");
    expect(updateSession).toHaveBeenCalledWith("sid-1", expect.anything(), 1800);
    expect(deleteSession).not.toHaveBeenCalled();
  });

  it("deduplicates concurrent refresh calls for the same session id", async () => {
    let resolveRefresh!: (value: never) => void;
    vi.mocked(client.refreshTokenGrant).mockReturnValue(
      new Promise((resolve) => {
        resolveRefresh = resolve;
      }),
    );

    const p1 = getSession();
    const p2 = getSession();
    // Allow both calls to pass readSession and enter the single-flight map.
    await new Promise((r) => setTimeout(r, 10));
    resolveRefresh({
      access_token: jwt({ sub: "u", realm_access: { roles: ["analyst"] } }),
      refresh_token: "refresh-2",
      expires_in: 300,
      refresh_expires_in: 1800,
      claims: () => undefined,
    } as never);

    const [s1, s2] = await Promise.all([p1, p2]);
    expect(client.refreshTokenGrant).toHaveBeenCalledTimes(1);
    expect(s1?.refreshToken).toBe("refresh-2");
    expect(s2?.refreshToken).toBe("refresh-2");
  });

  it("returns the newer session from Redis when another replica rotated the token first", async () => {
    const fresh = {
      accessToken: "rotated-by-peer",
      refreshToken: "refresh-peer",
      expiresAt: now() + 300,
      createdAt: now() - 50 * 60,
      user: { id: "u", name: "U", email: "u@x.test", roles: ["ANALYST" as const] },
    };
    vi.mocked(readSession)
      .mockResolvedValueOnce({
        accessToken: "old",
        refreshToken: "refresh",
        expiresAt: now() - 1,
        createdAt: now() - 50 * 60,
        user: { id: "u", name: "U", email: "u@x.test", roles: ["ANALYST"] },
      })
      .mockResolvedValueOnce(fresh);
    vi.mocked(client.refreshTokenGrant).mockRejectedValue(
      Object.assign(new Error("err"), { error: "invalid_grant" }),
    );

    const session = await getSession();

    expect(session).toEqual(fresh);
    expect(deleteSession).not.toHaveBeenCalled();
  });

  it("deletes the stored session when the refresh is refused with invalid_grant", async () => {
    vi.mocked(client.refreshTokenGrant).mockRejectedValue(new Error("invalid_grant"));

    expect(await getSession()).toBeNull();
    expect(deleteSession).toHaveBeenCalledWith("sid-1");
    expect(updateSession).not.toHaveBeenCalled();
  });

  it("keeps the stored session on transient network or 5xx refresh failures", async () => {
    vi.mocked(client.refreshTokenGrant).mockRejectedValue(new Error("fetch failed: ECONNREFUSED"));

    expect(await getSession()).toBeNull();
    expect(deleteSession).not.toHaveBeenCalled();
    expect(updateSession).not.toHaveBeenCalled();
  });
});

describe("safeReturnTo", () => {
  it("allows normalized relative application paths", () => {
    expect(safeReturnTo("/")).toBe("/");
    expect(safeReturnTo("/projects/123?tab=requests#item-9")).toBe("/projects/123?tab=requests#item-9");
    expect(safeReturnTo("/" + "a".repeat(1023))).toBe("/" + "a".repeat(1023));
  });

  it("rejects open-redirect payloads including tabs, newlines, backslashes, and oversized values", () => {
    expect(safeReturnTo(null)).toBe("/");
    expect(safeReturnTo(undefined)).toBe("/");
    expect(safeReturnTo("")).toBe("/");
    expect(safeReturnTo("https://evil.example/path")).toBe("/");
    expect(safeReturnTo("//evil.example")).toBe("/");
    expect(safeReturnTo("///evil.example")).toBe("/");
    expect(safeReturnTo("/\\evil.example")).toBe("/");
    expect(safeReturnTo("\\evil.example")).toBe("/");
    expect(safeReturnTo("/\t//evil.example")).toBe("/");
    expect(safeReturnTo("/\n//evil.example")).toBe("/");
    expect(safeReturnTo("/projects\r/1")).toBe("/");
    expect(safeReturnTo("/projects\u0000/1")).toBe("/");
    expect(safeReturnTo("/projects\u007f/1")).toBe("/");
    expect(safeReturnTo("javascript:alert(1)")).toBe("/");
    expect(safeReturnTo("http://placeholder.invalid/projects")).toBe("/");
    expect(safeReturnTo("/" + "a".repeat(1024))).toBe("/");
  });
});
