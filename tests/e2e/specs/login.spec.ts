import { expect, test } from "@playwright/test";

import { credentials, submitKeycloakLogin } from "../support/auth";
import { label } from "../support/i18n";

/**
 * Login → OTP → shell → navigation for an internal user (project manager created by `make keycloak-bootstrap`; every
 * role requires OTP, #161). Credentials: E2E_PM_USER / E2E_PM_PASSWORD / E2E_PM_TOTP_SECRET, or the KEYCLOAK_DEV_PM
 * and KEYCLOAK_DEV_TOTP_SECRET ones from .env.
 */
const pm = credentials("pm");

test.skip(!pm, "project manager credentials are required");

test("project manager signs in and sees the consultant navigation", async ({
  page,
}) => {
  await page.goto("/admin/users");
  await expect(page).toHaveURL(
    /\/realms\/diligence\/protocol\/openid-connect\/auth/,
  );

  await submitKeycloakLogin(page, pm!);

  // Not an admin: the admin page redirects home; consultant areas are in the menu, administration is not.
  const appHome = `${new URL(process.env.E2E_BASE_URL ?? "http://localhost:3000").origin}/`;
  await expect(page).toHaveURL(appHome);
  const nav = page.getByRole("menu");
  for (const key of ["nav.requests", "nav.dataRoom", "nav.findings"]) {
    await expect(nav.getByText(label(key, { exact: true })).first()).toBeVisible();
  }
  await expect(nav.getByText(label("nav.admin", { exact: true }))).toHaveCount(0);
});
