import * as Sentry from "@sentry/nextjs";

import { scrubSentryEvent } from "@/lib/security/sentryScrubber";

export async function register() {
  const dsn = process.env.SENTRY_DSN || process.env["NEXT_PUBLIC_SENTRY_DSN"];
  if (dsn) {
    Sentry.init({
      dsn,
      environment: process.env.APP_ENVIRONMENT || process.env["NEXT_PUBLIC_APP_ENVIRONMENT"],
      tracesSampleRate: 0, // tracing is handled by OpenTelemetry
      dataCollection: {
        userInfo: false,
        cookies: false,
        httpHeaders: false,
        httpBodies: [],
        urlQueryParams: false,
        stackFrameVariables: false,
      },
      beforeSend: scrubSentryEvent,
    });
  }
}

export const onRequestError = Sentry.captureRequestError;
