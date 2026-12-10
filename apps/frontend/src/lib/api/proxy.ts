import "server-only";

import { getSession } from "@/lib/auth/session";
import type { SessionData } from "@/lib/auth/session-store";
import { serverEnv } from "@/lib/config/env";
import { logError } from "@/lib/log";
import { isCrossSiteWrite } from "@/lib/security/crossSite";

import { backendUrl } from "./backendUrl";
import { forwardedFor } from "./client";

const PASSED_HEADERS = ["content-type", "content-disposition", "content-length"];

function problemResponse(status: number, detail: string, title?: string): Response {
  return Response.json(
    { status, ...(title && { title }), detail },
    { status, headers: { "Content-Type": "application/problem+json" } },
  );
}

async function resolveSession(): Promise<{ session: SessionData } | { error: Response }> {
  try {
    const session = await getSession();
    if (!session) {
      return { error: problemResponse(401, "Authentication required") };
    }
    return { session };
  } catch (error) {
    logError("Session unavailable in API proxy", error);
    return { error: problemResponse(503, "Session service temporarily unavailable", "Service Unavailable") };
  }
}

/**
 * Streams a binary backend response (preview pages, downloads) to the browser with the user's access token. Nothing
 * is cached: every response is watermarked for its viewer.
 */
export async function proxyGet(path: string, search = "", signal?: AbortSignal): Promise<Response> {
  const resolved = await resolveSession();
  if ("error" in resolved) return resolved.error;
  const { session } = resolved;
  const url = safeBackendUrl(path + search);
  if (!url) return invalidPath();
  let upstream: Response;
  try {
    upstream = await fetch(url, {
      headers: { Authorization: `Bearer ${session.accessToken}`, ...(await forwardedFor()) },
      cache: "no-store",
      signal,
    });
  } catch (error) {
    logError("Upstream GET proxy failed", error);
    return problemResponse(502, "Upstream service unavailable", "Bad Gateway");
  }
  const responseHeaders = new Headers({ "Cache-Control": "no-store, private" });
  for (const name of PASSED_HEADERS) {
    const value = upstream.headers.get(name);
    if (value) responseHeaders.set(name, value);
  }
  return new Response(upstream.body, { status: upstream.status, headers: responseHeaders });
}

/**
 * Streams a multipart upload to the backend with the user's access token (the browser never sees tokens). The body
 * is passed through without buffering, so large files do not hit server-action or proxy body limits. Cross-site
 * posts are rejected.
 */
export async function proxyMultipart(request: Request, path: string): Promise<Response> {
  if (isCrossSiteWrite(request.method, request.headers, serverEnv.appBaseUrl)) {
    return problemResponse(403, "Cross-origin upload rejected");
  }
  const resolved = await resolveSession();
  if ("error" in resolved) return resolved.error;
  const { session } = resolved;
  const url = safeBackendUrl(path);
  if (!url) return invalidPath();
  let upstream: Response;
  try {
    upstream = await fetch(url, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${session.accessToken}`,
        "Content-Type": request.headers.get("content-type") ?? "application/octet-stream",
        Accept: "application/json",
        ...(await forwardedFor()),
      },
      body: request.body,
      signal: request.signal,
      duplex: "half",
    } as RequestInit & { duplex: "half" });
  } catch (error) {
    logError("Upstream multipart proxy failed", error);
    return problemResponse(502, "Upstream service unavailable", "Bad Gateway");
  }
  const headers = new Headers({ "Content-Type": upstream.headers.get("content-type") ?? "application/json" });
  // A 503 from the backend's upload limit says when to retry (#142); the upload area follows it.
  const retryAfter = upstream.headers.get("retry-after");
  if (retryAfter) headers.set("Retry-After", retryAfter);
  return new Response(upstream.body, { status: upstream.status, headers });
}

export const segment = (value: string) => encodeURIComponent(value);

function safeBackendUrl(path: string): URL | undefined {
  try {
    return backendUrl(path, serverEnv.apiBaseUrl);
  } catch {
    return undefined;
  }
}

const invalidPath = () =>
  Response.json({ status: 400, detail: "Invalid resource identifier" }, { status: 400 });
