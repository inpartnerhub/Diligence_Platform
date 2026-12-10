import type { ErrorEvent } from "@sentry/nextjs";

const SENSITIVE_KEY =
  /^(authorization|cookie|set-cookie|code|state|token|access_token|refresh_token|id_token|password|secret)$/i;
const SENSITIVE_QUERY_PARAM = /([?&]|^)(code|state|token|access_token|refresh_token|id_token)=([^&\s#]*)/gi;

function stripQueryString(url: string): string {
  const index = url.indexOf("?");
  return index >= 0 ? url.slice(0, index) : url;
}

function scrubString(value: string): string {
  return value
    .replace(/\bBearer\s+[A-Za-z0-9._~+/-]+=*/gi, "Bearer [Filtered]")
    .replace(SENSITIVE_QUERY_PARAM, "$1$2=[Filtered]");
}

function scrubRecord(record: Record<string, unknown>, depth = 0): Record<string, unknown> {
  if (depth > 4) return record;
  const cleaned: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(record)) {
    if (SENSITIVE_KEY.test(key)) {
      continue;
    }
    if (typeof value === "string") {
      cleaned[key] = key.toLowerCase() === "url" ? stripQueryString(value) : scrubString(value);
    } else if (value && typeof value === "object" && !Array.isArray(value)) {
      cleaned[key] = scrubRecord(value as Record<string, unknown>, depth + 1);
    } else {
      cleaned[key] = value;
    }
  }
  return cleaned;
}

/**
 * Strips request headers, cookies, query strings, bodies, user info, and auth tokens from Sentry events
 * before transmission.
 */
export function scrubSentryEvent(event: ErrorEvent): ErrorEvent {
  if (event.request) {
    delete event.request.headers;
    delete event.request.cookies;
    delete event.request.query_string;
    delete event.request.data;
    delete event.request.env;
    if (event.request.url) {
      event.request.url = stripQueryString(event.request.url);
    }
  }
  delete event.user;

  if (event.breadcrumbs) {
    event.breadcrumbs = event.breadcrumbs.map((crumb) => {
      if (!crumb.data) return crumb;
      const nextData = scrubRecord(crumb.data);
      delete nextData.headers;
      delete nextData.cookies;
      delete nextData.body;
      delete nextData["url.query"];
      return { ...crumb, data: nextData };
    });
  }

  if (event.extra) {
    event.extra = scrubRecord(event.extra);
  }
  if (event.tags) {
    event.tags = scrubRecord(event.tags) as ErrorEvent["tags"];
  }
  return event;
}
