import { expect, test } from "@playwright/test";

const TENANT_A = {
  id: "11111111-1111-1111-1111-111111111111",
  slug: "acme",
  name: "Acme Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "admin-1",
  version: 0,
  createdAt: "2026-12-30T10:00:00Z",
  updatedAt: "2026-12-30T10:00:00Z",
};

const TENANT_B = {
  id: "99999999-9999-9999-9999-999999999999",
  slug: "globex",
  name: "Globex Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "admin-1",
  version: 0,
  createdAt: "2026-12-30T10:00:00Z",
  updatedAt: "2026-12-30T10:00:00Z",
};

const INSTALL_ID = "22222222-2222-2222-2222-222222222222";
const REPO_ID = "33333333-3333-3333-3333-333333333333";

test("authenticated admin connects sample repository, syncs, runs full and incremental scans, and tenant B is isolated", async ({
  page,
}) => {
  const installationsByTenant: Record<string, Array<Record<string, unknown>>> = {
    [TENANT_A.id]: [],
    [TENANT_B.id]: [],
  };
  const reposByTenant: Record<string, Array<Record<string, unknown>>> = {
    [TENANT_A.id]: [],
    [TENANT_B.id]: [],
  };
  const scansByTenant: Record<string, Array<Record<string, unknown>>> = {
    [TENANT_A.id]: [],
    [TENANT_B.id]: [],
  };

  await page.route("**/api/v1/auth/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        authenticated: true,
        userId: "admin-1",
        email: "admin@acme.local",
        displayName: "Alice Admin",
        roles: ["ORG_ADMIN", "ENGINEER"],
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

  await page.route("**/api/v1/source-control/overview", (route) => {
    const tenantId = route.request().headers()["x-tenant-id"] || TENANT_A.id;
    const installs = installationsByTenant[tenantId] || [];
    const repos = reposByTenant[tenantId] || [];
    const scans = scansByTenant[tenantId] || [];
    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        totalInstallations: installs.length,
        activeInstallations: installs.length,
        totalRepositories: repos.length,
        connectedRepositories: repos.length,
        sampleRepositories: repos.length,
        activeScanJobs: scans.filter((s) => s.status === "QUEUED").length,
        sampleConnectorEnabled: true,
        installations: installs,
        recentSynchronizations: repos,
        recentScanJobs: scans,
      }),
    });
  });

  await page.route("**/api/v1/repositories**", async (route) => {
    const req = route.request();
    const url = req.url();
    const tenantId = req.headers()["x-tenant-id"] || TENANT_A.id;

    if (url.endsWith("/connections/github") && req.method() === "POST") {
      const install = {
        id: INSTALL_ID,
        tenantId,
        provider: "SAMPLE",
        externalInstallationId: 990001,
        accountLogin: "terra-prime-samples",
        accountType: "SAMPLE_ORG",
        apiBaseUrl: "sample://local-fixtures",
        repositorySelection: "ALL",
        permissions: { contents: "read", metadata: "read" },
        installationStatus: "ACTIVE",
        createdBy: "admin-1",
        suspendedAt: null,
        lastSyncedAt: "2026-12-30T10:00:00Z",
        version: 0,
        createdAt: "2026-12-30T10:00:00Z",
        updatedAt: "2026-12-30T10:00:00Z",
      };
      const repo = {
        id: REPO_ID,
        tenantId,
        installationId: INSTALL_ID,
        provider: "SAMPLE",
        externalRepositoryId: 9001001,
        owner: "terra-prime-samples",
        name: "acme-payments-service",
        fullName: "terra-prime-samples/acme-payments-service",
        description: "Sample Java payments repo",
        defaultBranch: "main",
        visibility: "PRIVATE",
        archived: false,
        htmlUrl: "https://sample.terraprime.local/terra-prime-samples/acme-payments-service",
        sample: true,
        lastSyncedAt: "2026-12-30T10:00:00Z",
        connectionStatus: "CONNECTED",
        lastError: null,
        ownerUserId: "admin-1",
        ownerTeamId: null,
        version: 0,
        createdAt: "2026-12-30T10:00:00Z",
        updatedAt: "2026-12-30T10:00:00Z",
      };
      installationsByTenant[tenantId] = [install];
      reposByTenant[tenantId] = [repo];
      return route.fulfill({ status: 201, contentType: "application/json", body: JSON.stringify(install) });
    }

    if (url.endsWith(`/repositories/${REPO_ID}/sync`) && req.method() === "POST") {
      const repo = reposByTenant[tenantId]?.[0];
      if (!repo) {
        return route.fulfill({ status: 404, contentType: "application/json", body: JSON.stringify({ title: "Not Found", status: 404 }) });
      }
      repo.lastSyncedAt = "2026-12-30T10:05:00Z";
      return route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(repo) });
    }

    if (url.includes(`/repositories/${REPO_ID}/scans`)) {
      if (req.method() === "POST") {
        const body = JSON.parse(req.postData() || "{}") as {
          scanType: string;
          branch?: string;
          requestedCommitSha?: string;
          baseCommitSha?: string;
        };
        const scanId = `55555555-5555-5555-5555-00000000000${scansByTenant[tenantId].length + 1}`;
        const job = {
          id: scanId,
          tenantId,
          repositoryId: REPO_ID,
          scanType: body.scanType,
          requestedBy: "admin-1",
          requestedCommitSha: body.requestedCommitSha || "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
          baseCommitSha: body.baseCommitSha || null,
          branch: body.branch || "main",
          prNumber: null,
          changedFiles: [],
          idempotencyKey: null,
          deliveryId: null,
          status: "COMPLETED",
          priority: 5,
          attemptCount: 1,
          maxAttempts: 3,
          correlationId: "corr-e2e",
          preparationSummary: { stage: "stage-4-preparation-only", astParsingImplemented: false },
          failureReason: null,
          version: 1,
          createdAt: "2026-12-30T10:06:00Z",
          startedAt: "2026-12-30T10:06:01Z",
          completedAt: "2026-12-30T10:06:02Z",
          updatedAt: "2026-12-30T10:06:02Z",
        };
        scansByTenant[tenantId] = [job, ...scansByTenant[tenantId]];
        return route.fulfill({ status: 201, contentType: "application/json", body: JSON.stringify(job) });
      }
      const list = scansByTenant[tenantId] || [];
      return route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ items: list, page: 0, size: 20, totalElements: list.length, totalPages: 1 }),
      });
    }

    if (url.endsWith(`/repositories/${REPO_ID}`)) {
      const repo = reposByTenant[tenantId]?.[0];
      if (!repo) {
        return route.fulfill({ status: 404, contentType: "application/json", body: JSON.stringify({ title: "Not Found", status: 404 }) });
      }
      return route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          repository: repo,
          branches: [
            {
              id: "br-1",
              tenantId,
              repositoryId: REPO_ID,
              name: "main",
              latestCommitSha: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
              isDefault: true,
              updatedAt: "2026-12-30T10:00:00Z",
            },
          ],
          recentCommits: [
            {
              sha: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60002",
              message: "feat: add Idempotency-Key header",
              authorName: "Sample Engineer",
              authorEmail: "eng@sample.terraprime.local",
              committedAt: "2026-12-30T09:50:00Z",
              parentSha: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
            },
          ],
        }),
      });
    }

    const repos = reposByTenant[tenantId] || [];
    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ items: repos, page: 0, size: 12, totalElements: repos.length, totalPages: 1 }),
    });
  });

  await page.route("**/api/v1/scans**", (route) => {
    const tenantId = route.request().headers()["x-tenant-id"] || TENANT_A.id;
    const list = scansByTenant[tenantId] || [];
    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ items: list, page: 0, size: 30, totalElements: list.length, totalPages: 1 }),
    });
  });

  // 1. Connect sample repository connector
  await page.goto("/source-control/connect");
  await page.getByRole("button", { name: "Connect Sample Repository Connector" }).click();
  await expect(page.getByText(/Installation Connected: terra-prime-samples/i)).toBeVisible();

  // 2. Navigate to inventory and open repository detail
  await page.getByRole("link", { name: "Browse Inventory" }).click();
  await expect(page.getByText("terra-prime-samples/acme-payments-service")).toBeVisible();
  await expect(page.getByText("SAMPLE DATA")).toBeVisible();
  await page.getByRole("link", { name: /Open Repository/i }).click();

  // 3. Trigger sync & create FULL + INCREMENTAL scan jobs
  await page.getByRole("button", { name: "Sync Now" }).click();
  await page.getByRole("button", { name: "Queue Scan Job" }).click();
  await page.getByLabel("Scan Type").selectOption("INCREMENTAL");
  await page.getByLabel("Base Commit SHA (Incremental)").fill("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001");
  await page.getByRole("button", { name: "Queue Scan Job" }).click();

  await expect(page.getByText(/INCREMENTAL ·/i)).toBeVisible();
  await expect(page.getByText(/FULL ·/i)).toBeVisible();

  // 4. Verify scan history on /scans & verify Tenant B isolation
  await page.getByRole("link", { name: "Scan Jobs" }).click();
  await expect(page.getByText(/Stage 4 preparation complete/i).first()).toBeVisible();

  await page.getByLabel("Active Tenant").selectOption(TENANT_B.id);
  await expect(page.getByText(/No scan jobs found for this tenant/i)).toBeVisible();
});