import type { ErrorEvent } from "@sentry/nextjs";
import { describe, expect, it } from "vitest";

import { scrubSentryEvent } from "./sentryScrubber";

describe("scrubSentryEvent", () => {
  it("strips request headers, cookies, query strings, bodies, user info, and auth tokens", () => {
    const event: ErrorEvent = {
      type: undefined,
      user: { id: "u1", email: "user@example.com", ip_address: "10.0.0.1" },
      request: {
        url: "https://app.example.com/auth/callback?code=secret-code&state=secret-state",
        method: "GET",
        headers: { Authorization: "Bearer secret-jwt", Cookie: "diligence_sid=abc" },
        cookies: { diligence_sid: "abc" },
        query_string: "code=secret-code&state=secret-state",
        data: { password: "secret" },
      },
      breadcrumbs: [
        {
          category: "http",
          data: {
            url: "https://app.example.com/api/me?token=xyz",
            "url.query": "token=xyz",
            headers: { "Set-Cookie": "sid=1" },
            authorization: "Bearer top-secret",
          },
        },
      ],
      extra: {
        Authorization: "Bearer another",
        note: "Bearer eyJ.abc.def at /cb?code=123&state=456&ok=1",
      },
    };

    const scrubbed = scrubSentryEvent(event);
    expect(scrubbed.user).toBeUndefined();
    expect(scrubbed.request?.headers).toBeUndefined();
    expect(scrubbed.request?.cookies).toBeUndefined();
    expect(scrubbed.request?.query_string).toBeUndefined();
    expect(scrubbed.request?.data).toBeUndefined();
    expect(scrubbed.request?.url).toBe("https://app.example.com/auth/callback");
    expect(scrubbed.breadcrumbs?.[0]?.data).toEqual({
      url: "https://app.example.com/api/me",
    });
    expect(scrubbed.extra).toEqual({
      note: "Bearer [Filtered] at /cb?code=[Filtered]&state=[Filtered]&ok=1",
    });
  });
});
