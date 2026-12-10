import net from "node:net";
import type { Browser, BrowserContext, Page } from "@playwright/test";

import { type RoleName, statePath } from "./auth";

/** The project the flow specs work in (tests/e2e/fixtures/seed.sh, or E2E_PROJECT_ID for a prepared one). */
export const projectId = () => process.env.E2E_PROJECT_ID;

const openContexts: BrowserContext[] = [];

/** Flushes backend Redis rate-limit keys in DB 0 without wiping frontend BFF sessions in DB 1. */
export async function resetRateLimits(): Promise<void> {
  const redisAuth = process.env.REDIS_PASSWORD;
  const lua =
    "local k=redis.call('KEYS','diligence:ratelimit:*'); if #k>0 then return redis.call('DEL',unpack(k)) end; return 0";
  return new Promise((resolve) => {
    const socket = net.createConnection({ host: "127.0.0.1", port: 6379 }, () => {
      const authCmd = redisAuth ? `AUTH ${redisAuth}\r\n` : "";
      socket.write(`${authCmd}SELECT 0\r\nEVAL "${lua}" 0\r\nQUIT\r\n`);
    });
    socket.on("data", () => {});
    socket.on("close", () => resolve());
    socket.on("error", () => resolve());
  });
}

/** A page signed in as the role, in its own browser context (like a separate person on another machine). */
export async function as(browser: Browser, role: RoleName): Promise<Page> {
  const context = await browser.newContext({ storageState: statePath(role) });
  openContexts.push(context);
  return context.newPage();
}

/** Closes all role contexts opened via `as()` during a test so pages do not leak across serial runs. */
export async function closeSessions(): Promise<void> {
  const contexts = openContexts.splice(0, openContexts.length);
  await Promise.all(contexts.map((ctx) => ctx.close().catch(() => {})));
}
