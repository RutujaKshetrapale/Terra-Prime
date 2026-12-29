import { expect, test } from "@playwright/test";

const TENANT_A = {
  id: "11111111-1111-1111-1111-111111111111",
  slug: "acme",
  name: "Acme Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "eng-1",
  version: 0,
  createdAt: "2026-12-29T10:00:00Z",
  updatedAt: "2026-12-29T10:00:00Z",
};

const TENANT_B = {
  id: "99999999-9999-9999-9999-999999999999",
  slug: "globex",
  name: "Globex Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "eng-1",
  version: 0,
  createdAt: "2026-12-29T10:00:00Z",
  updatedAt: "2026-12-29T10:00:00Z",
};

const SERVICE_ID = "22222222-2222-2222-2222-222222222222";
const API_ID = "33333333-3333-3333-3333-333333333333";
const V1_ID = "44444444-4444-4444-4444-444444444444";
const V2_ID = "55555555-5555-5555-5555-555555555555";

test("authenticated user registers service, API, uploads 2 OpenAPI versions, explores endpoints, and tenant B is isolated", async ({
  page,
}) => {
  const servicesByTenant: Record<string, Array<Record<string, unknown>>> = {
    [TENANT_A.id]: [],
    [TENANT_B.id]: [],
  };
  const apisByTenant: Record<string, Array<Record<string, unknown>>> = {
    [TENANT_A.id]: [],
    [TENANT_B.id]: [],
  };
  const versionsByApi: Record<string, Array<Record<string, unknown>>> = {};

  await page.route("**/api/v1/auth/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        authenticated: true,
        userId: "eng-1",
        email: "eng@acme.local",
        displayName: "Evan Engineer",
        roles: ["ENGINEER", "ORG_ADMIN"],
      }),
    })
  );

  await page.route("**/api/v1/tenants**", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        items: [TENANT_A, TENANT_B],
        page: 0,
        size: 50,
        totalElements: 2,
        totalPages: 1,
      }),
    })
  );

  await page.route("**/api/v1/services**", async (route) => {
    const req = route.request();
    const tenantId = req.headers()["x-tenant-id"] || TENANT_A.id;
    if (req.method() === "POST") {
      const body = JSON.parse(req.postData() || "{}") as Record<string, unknown>;
      const record = {
        id: SERVICE_ID,
        tenantId,
        name: body.name,
        slug: body.slug,
        description: body.description ?? null,
        ownerTeamId: null,
        ownerUserId: "eng-1",
        ownerContact: "eng@acme.local",
        criticalityTier: body.criticalityTier ?? "TIER_2",
        lifecycleStatus: "ACTIVE",
        version: 0,
        createdBy: "eng-1",
        createdAt: "2026-12-29T10:00:00Z",
        updatedAt: "2026-12-29T10:00:00Z",
      };
      servicesByTenant[tenantId].push(record);
      return route.fulfill({ status: 201, contentType: "application/json", body: JSON.stringify(record) });
    }
    const list = servicesByTenant[tenantId] || [];
    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ items: list, page: 0, size: 12, totalElements: list.length, totalPages: 1 }),
    });
  });

  await page.route("**/api/v1/apis**", async (route) => {
    const req = route.request();
    const url = req.url();
    const tenantId = req.headers()["x-tenant-id"] || TENANT_A.id;
    const tenantApis = apisByTenant[tenantId] || [];

    if (url.includes("/versions") && url.includes("/endpoints")) {
      const isV2 = url.includes(V2_ID);
      const endpoints = isV2
        ? [
            {
              id: "ep-1",
              tenantId,
              apiId: API_ID,
              apiVersionId: V2_ID,
              path: "/v2/payments",
              httpMethod: "POST",
              operationId: "createPaymentV2",
              summary: "Create payment v2",
              description: null,
              tags: ["Payments"],
              deprecated: false,
              createdAt: "2026-12-29T10:02:00Z",
            },
          ]
        : [
            {
              id: "ep-0",
              tenantId,
              apiId: API_ID,
              apiVersionId: V1_ID,
              path: "/v1/payments/{id}",
              httpMethod: "GET",
              operationId: "getPayment",
              summary: "Get payment status",
              description: null,
              tags: ["Payments"],
              deprecated: false,
              createdAt: "2026-12-29T10:01:00Z",
            },
          ];
      return route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ items: endpoints, page: 0, size: 100, totalElements: endpoints.length, totalPages: 1 }),
      });
    }

    if (url.endsWith("/versions") || url.includes("/versions?")) {
      if (req.method() === "POST") {
        const body = JSON.parse(req.postData() || "{}") as { versionLabel: string };
        const existing = versionsByApi[API_ID] || [];
        const id = existing.length === 0 ? V1_ID : V2_ID;
        for (const item of existing) {
          item.latest = false;
        }
        const ver = {
          id,
          tenantId,
          apiId: API_ID,
          versionLabel: body.versionLabel,
          sourceOpenApiVersion: existing.length === 0 ? "3.0.3" : "3.1.0",
          canonicalOpenApiVersion: "3.1.0",
          sourceFormat: "YAML",
          contentHash: (existing.length === 0 ? "a" : "b").repeat(64),
          validationStatus: "VALID",
          validationWarnings: [],
          endpointCount: 1,
          latest: true,
          createdBy: "eng-1",
          createdAt: "2026-12-29T10:01:00Z",
        };
        versionsByApi[API_ID] = [ver, ...existing];
        if (tenantApis[0]) {
          tenantApis[0].latestVersionId = id;
          tenantApis[0].latestVersionLabel = body.versionLabel;
        }
        return route.fulfill({ status: 201, contentType: "application/json", body: JSON.stringify(ver) });
      }
      const list = versionsByApi[API_ID] || [];
      return route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ items: list, page: 0, size: 30, totalElements: list.length, totalPages: 1 }),
      });
    }

    if (url.endsWith(`/api/v1/apis/${API_ID}`)) {
      if (tenantApis.length === 0) {
        return route.fulfill({ status: 404, contentType: "application/json", body: JSON.stringify({ title: "Not Found", status: 404 }) });
      }
      return route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(tenantApis[0]) });
    }

    if (req.method() === "POST") {
      const body = JSON.parse(req.postData() || "{}") as Record<string, unknown>;
      const record = {
        id: API_ID,
        tenantId,
        serviceId: body.serviceId,
        serviceName: "Payments Core",
        serviceSlug: "payments-core",
        name: body.name,
        slug: body.slug,
        description: body.description ?? null,
        apiType: "REST",
        lifecycleStatus: "DRAFT",
        ownerTeamId: null,
        ownerUserId: "eng-1",
        ownerContact: "eng@acme.local",
        latestVersionId: null,
        latestVersionLabel: null,
        version: 0,
        createdBy: "eng-1",
        createdAt: "2026-12-29T10:00:00Z",
        updatedAt: "2026-12-29T10:00:00Z",
      };
      apisByTenant[tenantId].push(record);
      return route.fulfill({ status: 201, contentType: "application/json", body: JSON.stringify(record) });
    }

    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ items: tenantApis, page: 0, size: 15, totalElements: tenantApis.length, totalPages: 1 }),
    });
  });

  // 1. Create a service
  await page.goto("/services");
  await page.getByLabel("Service Name").fill("Payments Core");
  await page.getByLabel("Slug").fill("payments-core");
  await page.getByRole("button", { name: "Register Service" }).click();
  await expect(page.getByText("Payments Core")).toBeVisible();

  // 2. Register an API
  await page.getByRole("link", { name: "API Inventory" }).click();
  await page.getByLabel("API Name").fill("Payments REST API");
  await page.getByLabel("Slug").fill("payments-rest");
  await page.getByRole("button", { name: "Register API" }).click();
  await expect(page.getByText("Payments REST API")).toBeVisible();

  // 3. Open API detail, upload OpenAPI v1.0.0 & inspect endpoint
  await page.getByRole("link", { name: /Open API & Versions/i }).click();
  await page.getByLabel("Confirm Version Label").fill("1.0.0");
  await page.getByLabel(/Or Paste OpenAPI/i).fill("openapi: 3.0.3\ninfo:\n  title: Payments\n  version: 1.0.0");
  await page.getByRole("button", { name: "Validate & Save Version" }).click();
  await expect(page.getByText(/Published immutable version v1.0.0/i)).toBeVisible();
  await expect(page.getByText("/v1/payments/{id}")).toBeVisible();

  // 4. Upload second version v2.0.0 and verify version history
  await page.getByLabel("Confirm Version Label").fill("2.0.0");
  await page.getByLabel(/Or Paste OpenAPI/i).fill("openapi: 3.1.0\ninfo:\n  title: Payments\n  version: 2.0.0");
  await page.getByRole("button", { name: "Validate & Save Version" }).click();
  await expect(page.getByText(/Published immutable version v2.0.0/i)).toBeVisible();
  await expect(page.getByText("v1.0.0", { exact: true })).toBeVisible();
  await expect(page.getByText("v2.0.0", { exact: true })).toBeVisible();
  await expect(page.getByText("/v2/payments")).toBeVisible();

  // 5. Switch active tenant to Globex -> Tenant A service/API records are completely absent
  await page.getByLabel("Active Tenant").selectOption(TENANT_B.id);
  await page.getByRole("link", { name: "Services" }).click();
  await expect(page.getByText(/No services match your filter criteria/i)).toBeVisible();
  await page.getByRole("link", { name: "API Inventory" }).click();
  await expect(page.getByText(/No APIs registered matching your filter criteria/i)).toBeVisible();
});
