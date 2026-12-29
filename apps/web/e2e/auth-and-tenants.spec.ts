import { expect, test } from "@playwright/test";

test("unauthenticated visitor sees Keycloak BFF login and role-protected route redirects safely", async ({ page }) => {
  await page.route("**/api/v1/auth/me", (route) =>
    route.fulfill({ status: 401, contentType: "application/json", body: "{}" })
  );

  await page.goto("/audit-logs");
  await expect(page.getByRole("button", { name: /Sign in with Keycloak/i })).toBeVisible();
});

test("viewer attempting restricted /audit-logs route is redirected to Access Denied", async ({ page }) => {
  await page.route("**/api/v1/auth/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        authenticated: true,
        userId: "viewer-1",
        email: "viewer@acme.local",
        displayName: "Vera Viewer",
        roles: ["VIEWER"],
      }),
    })
  );
  await page.route("**/api/v1/tenants**", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ items: [], page: 0, size: 50, totalElements: 0, totalPages: 1 }),
    })
  );

  await page.goto("/audit-logs");
  await expect(page.getByText(/Access Denied \(403\)/i)).toBeVisible();
});
