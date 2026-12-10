"use client";

import * as Sentry from "@sentry/nextjs";
import { useEffect } from "react";

/**
 * Last-resort boundary for when the root layout itself fails: global-error replaces the layout entirely, so there
 * is no i18n provider, no Ant Design stylesheet and no CSP style nonce here. It is deliberately self-contained —
 * plain HTML with inline style attributes only (permitted by `style-src-attr 'unsafe-inline'`), with no <style>
 * element or component CSS that the page CSP would block (issue #79).
 */
export default function GlobalError({ error }: { error: Error & { digest?: string } }) {
  useEffect(() => {
    Sentry.captureException(error);
  }, [error]);
  return (
    <html lang="en" style={{ colorScheme: "light" }}>
      <body
        style={{
          margin: 0,
          fontFamily: "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif",
          backgroundColor: "#f5f8fc",
          color: "#1e293b",
        }}
      >
        <main
          style={{
            minHeight: "100vh",
            display: "flex",
            flexDirection: "column",
            alignItems: "center",
            justifyContent: "center",
            padding: "2rem",
          }}
        >
          <div
            style={{
              maxWidth: 440,
              width: "100%",
              background: "#ffffff",
              border: "1px solid #e6edf6",
              borderRadius: "12px",
              boxShadow: "0 12px 32px rgba(3, 9, 23, 0.08)",
              overflow: "hidden",
              textAlign: "center",
            }}
          >
            <div
              style={{
                height: 4,
                background: "linear-gradient(90deg, #1976d3 0%, #3f9bf6 65%, #f9d67c 100%)",
              }}
            />
            <div
              style={{
                padding: "2rem",
                display: "flex",
                flexDirection: "column",
                gap: "1rem",
                alignItems: "center",
              }}
            >
              <h1 style={{ fontSize: "1.5rem", margin: 0, color: "#030917" }}>Something went wrong</h1>
              <p style={{ margin: 0, color: "#526480", lineHeight: 1.5 }}>
                An unexpected error occurred. Please reload the page or try again later.
              </p>
              <button
                type="button"
                onClick={() => window.location.reload()}
                style={{
                  padding: "0.55rem 1.25rem",
                  fontSize: "0.95rem",
                  fontWeight: 500,
                  color: "#fff",
                  background: "#1976d3",
                  border: "none",
                  borderRadius: "8px",
                  cursor: "pointer",
                  boxShadow: "0 2px 6px rgba(25, 118, 211, 0.24)",
                }}
              >
                Reload
              </button>
            </div>
          </div>
        </main>
      </body>
    </html>
  );
}
