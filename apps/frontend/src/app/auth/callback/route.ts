import { randomUUID } from "node:crypto";

import { cookies } from "next/headers";
import { NextResponse, type NextRequest } from "next/server";
import * as client from "openid-client";

import { LOCALE_COOKIE, toLocale } from "@/i18n/locales";
import { oidcConfiguration } from "@/lib/auth/oidc";
import { loginTransaction } from "@/lib/auth/login-transaction";
import { hasApplicationRole, safeReturnTo, sessionCookie, userFromTokens } from "@/lib/auth/session";
import { sessionTtlSeconds } from "@/lib/auth/session-lifetime";
import { deleteSession, writeSession } from "@/lib/auth/session-store";
import { serverEnv } from "@/lib/config/env";
import { logError } from "@/lib/log";

export const dynamic = "force-dynamic";

function callbackErrorPage(status: number, detail: string): Response {
  const html = `<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>InPartner Diligence</title></head>
<body>
<h1>Sign-in could not be completed</h1>
<p>${detail}</p>
<p><a href="/auth/login">Try again</a></p>
</body>
</html>
`;
  return new Response(html, { status, headers: { "Content-Type": "text/html; charset=utf-8" } });
}

export async function GET(request: NextRequest) {
  const store = await cookies();
  const tx = await loginTransaction();
  const { codeVerifier, state, returnTo = "/" } = tx;
  tx.destroy();
  if (!codeVerifier || !state) {
    return callbackErrorPage(400, "Your sign-in session expired or was invalid.");
  }

  // Rebuild the callback URL on the public origin: behind a proxy request.url carries the internal host.
  const currentUrl = new URL(`${serverEnv.appBaseUrl}/auth/callback${request.nextUrl.search}`);
  let tokens: Awaited<ReturnType<typeof client.authorizationCodeGrant>>;
  try {
    tokens = await client.authorizationCodeGrant(oidcConfiguration(), currentUrl, {
      pkceCodeVerifier: codeVerifier,
      expectedState: state,
    });
  } catch (error) {
    logError("OIDC callback failed", error);
    const status =
      error instanceof client.AuthorizationResponseError ||
      (error instanceof client.ResponseBodyError && error.status < 500) ||
      error instanceof client.ClientError
        ? 400
        : 502;
    return callbackErrorPage(status, "Authentication with the identity provider failed.");
  }

  const user = userFromTokens(tokens.access_token, tokens.claims());
  if (!hasApplicationRole(user)) {
    // No session for an account without a role (#152); end the identity provider session so the user can sign in
    // with another account, then explain why.
    const endSession = client.buildEndSessionUrl(oidcConfiguration(), {
      client_id: serverEnv.oidcClientId,
      post_logout_redirect_uri: `${serverEnv.appBaseUrl}/auth/no-access`,
      ...(tokens.id_token && { id_token_hint: tokens.id_token }),
    });
    return NextResponse.redirect(endSession);
  }

  const session = await sessionCookie();
  if (session.sid) {
    await deleteSession(session.sid).catch(() => undefined);
  }

  const sessionId = randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const refreshLifetime = sessionTtlSeconds((tokens as Record<string, unknown>).refresh_expires_in, now, now);
  try {
    await writeSession(
      sessionId,
      {
        accessToken: tokens.access_token,
        refreshToken: tokens.refresh_token,
        idToken: tokens.id_token,
        expiresAt: now + (tokens.expires_in ?? 60),
        createdAt: now,
        user,
      },
      refreshLifetime,
    );
    session.sid = sessionId;
    await session.save();
  } catch (error) {
    logError("Failed to persist session during callback", error);
    return callbackErrorPage(502, "Session could not be established.");
  }

  // Adopt the language stored in the user's profile, if the backend knows it.
  try {
    const profile = await fetch(new URL("/api/v1/me", serverEnv.apiBaseUrl), {
      headers: { Authorization: `Bearer ${tokens.access_token}`, Accept: "application/json" },
      cache: "no-store",
      signal: AbortSignal.timeout(3000),
    });
    if (profile.ok) {
      const { locale } = (await profile.json()) as { locale?: string };
      store.set(LOCALE_COOKIE, toLocale(locale), { path: "/", sameSite: "lax", maxAge: 60 * 60 * 24 * 365 });
    }
  } catch {
    // Non-critical: keep the current language.
  }

  return NextResponse.redirect(new URL(safeReturnTo(returnTo), serverEnv.appBaseUrl));
}
