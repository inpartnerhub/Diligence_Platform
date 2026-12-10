import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("server-only", () => ({}));
vi.mock("@/lib/auth/session", () => ({ getSession: vi.fn() }));
vi.mock("@/lib/config/env", () => ({
  serverEnv: {
    appBaseUrl: "https://app.example.com",
    apiBaseUrl: "http://backend:8080",
    trustedProxyHops: 0,
  },
}));
vi.mock("./client", () => ({ forwardedFor: vi.fn(async () => ({})) }));
vi.mock("@/lib/log", () => ({ logError: vi.fn() }));

import { getSession } from "@/lib/auth/session";

import { proxyGet, proxyMultipart } from "./proxy";

describe("API proxy hardening", () => {
  const originalFetch = globalThis.fetch;

  beforeEach(() => {
    vi.mocked(getSession)
      .mockReset()
      .mockResolvedValue({
        accessToken: "token-1",
        expiresAt: 9_999_999_999,
        user: { id: "u", name: "U", email: "u@x.test", roles: ["ANALYST"] },
      });
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
  });

  it("returns 502 RFC 9457 Problem JSON when upstream GET fetch throws", async () => {
    globalThis.fetch = vi.fn().mockRejectedValue(new Error("ECONNREFUSED")) as typeof fetch;
    const controller = new AbortController();

    const response = await proxyGet("/api/v1/projects/p1/export", "", controller.signal);

    expect(response.status).toBe(502);
    expect(response.headers.get("content-type")).toContain("application/problem+json");
    expect(await response.json()).toMatchObject({ status: 502, title: "Bad Gateway" });
    expect(globalThis.fetch).toHaveBeenCalledWith(
      expect.any(URL),
      expect.objectContaining({ signal: controller.signal }),
    );
  });

  it("returns 503 when session resolution fails", async () => {
    vi.mocked(getSession).mockRejectedValue(new Error("Redis down"));

    const response = await proxyGet("/api/v1/projects/p1/export");

    expect(response.status).toBe(503);
    expect(response.headers.get("content-type")).toContain("application/problem+json");
  });

  it("rejects cross-site multipart uploads via Sec-Fetch-Site", async () => {
    const req = new Request("https://app.example.com/api/upload", {
      method: "POST",
      headers: { "sec-fetch-site": "cross-site" },
    });

    const response = await proxyMultipart(req, "/api/v1/projects/p1/folders/f1/documents");
    expect(response.status).toBe(403);
  });

  it("returns 502 RFC 9457 Problem JSON when upstream multipart fetch throws", async () => {
    globalThis.fetch = vi.fn().mockRejectedValue(new Error("socket hang up")) as typeof fetch;
    const req = new Request("https://app.example.com/api/upload", {
      method: "POST",
      headers: { origin: "https://app.example.com", "sec-fetch-site": "same-origin" },
    });

    const response = await proxyMultipart(req, "/api/v1/projects/p1/folders/f1/documents");

    expect(response.status).toBe(502);
    expect(response.headers.get("content-type")).toContain("application/problem+json");
    expect(globalThis.fetch).toHaveBeenCalledWith(
      expect.any(URL),
      expect.objectContaining({ signal: req.signal }),
    );
  });
});
