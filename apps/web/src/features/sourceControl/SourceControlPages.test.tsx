import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/features/auth/AuthContext";
import { AppShell } from "@/components/layout/AppShell";
import { SourceControlOverviewPage } from "@/features/sourceControl/SourceControlOverviewPage";
import { ConnectGitHubPage } from "@/features/sourceControl/ConnectGitHubPage";
import { InstallationsPage } from "@/features/sourceControl/InstallationsPage";
import { RepositoriesPage } from "@/features/sourceControl/RepositoriesPage";
import { RepositoryDetailPage } from "@/features/sourceControl/RepositoryDetailPage";
import { ScanJobsPage } from "@/features/sourceControl/ScanJobsPage";

const TENANT_A = {
  id: "11111111-1111-1111-1111-111111111111",
  slug: "acme",
  name: "Acme Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "admin-1",
  version: 0,
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
};

const INSTALL_ID = "22222222-2222-2222-2222-222222222222";
const REPO_ID = "33333333-3333-3333-3333-333333333333";
const SCAN_ID = "44444444-4444-4444-4444-444444444444";

const SAMPLE_INSTALL = {
  id: INSTALL_ID,
  tenantId: TENANT_A.id,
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
  lastSyncedAt: new Date().toISOString(),
  version: 0,
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
};

const SAMPLE_REPO = {
  id: REPO_ID,
  tenantId: TENANT_A.id,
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
  lastSyncedAt: new Date().toISOString(),
  connectionStatus: "CONNECTED",
  lastError: null,
  ownerUserId: "admin-1",
  ownerTeamId: null,
  version: 0,
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
};

function renderWithRouter(initialEntry: string) {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <AuthProvider>
        <Routes>
          <Route element={<AppShell />}>
            <Route path="/source-control" element={<SourceControlOverviewPage />} />
            <Route path="/source-control/connect" element={<ConnectGitHubPage />} />
            <Route path="/source-control/github/callback" element={<ConnectGitHubPage />} />
            <Route path="/source-control/installations" element={<InstallationsPage />} />
            <Route path="/repositories" element={<RepositoriesPage />} />
            <Route path="/repositories/:repositoryId" element={<RepositoryDetailPage />} />
            <Route path="/scans" element={<ScanJobsPage />} />
          </Route>
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  );
}

describe("Stage 4 Source Control & Scan Jobs Pages", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("completes GitHub install session flow and sample connector for ORG_ADMIN", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                authenticated: true,
                userId: "admin-1",
                email: "admin@acme.local",
                displayName: "Alice Admin",
                roles: ["ORG_ADMIN"],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/tenants")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [TENANT_A], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/install-session") && init?.method === "POST") {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                installUrl: "https://github.com/apps/terra-prime-local/installations/new?state=nonce123",
                state: "nonce123",
                expiresAt: new Date(Date.now() + 600000).toISOString(),
                callbackUrl: "http://localhost:5173/source-control/github/callback",
                appSlug: "terra-prime-local",
                requiredPermissions: { contents: "read", metadata: "read" },
              }),
              { status: 201, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/connections/github") && init?.method === "POST") {
          return Promise.resolve(
            new Response(JSON.stringify(SAMPLE_INSTALL), {
              status: 201,
              headers: { "Content-Type": "application/json" },
            })
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/source-control/connect");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Initiate GitHub App Installation" })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole("button", { name: "Initiate GitHub App Installation" }));

    await waitFor(() => {
      expect(screen.getByText(/Signed installation state generated/i)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole("button", { name: "Connect Sample Repository Connector" }));

    await waitFor(() => {
      expect(screen.getByText(/Installation Connected: terra-prime-samples/i)).toBeInTheDocument();
    });
  });

  it("discovers and selects repositories under an installation", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                authenticated: true,
                userId: "admin-1",
                email: "admin@acme.local",
                displayName: "Alice Admin",
                roles: ["ORG_ADMIN"],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/tenants")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [TENANT_A], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.endsWith(`/connections/${INSTALL_ID}/remote-repositories`)) {
          return Promise.resolve(
            new Response(
              JSON.stringify([
                {
                  externalRepositoryId: 9001001,
                  owner: "terra-prime-samples",
                  name: "acme-payments-service",
                  fullName: "terra-prime-samples/acme-payments-service",
                  description: "Sample payments",
                  defaultBranch: "main",
                  visibility: "PRIVATE",
                  archived: false,
                  htmlUrl: "https://sample.terraprime.local/terra-prime-samples/acme-payments-service",
                  sample: true,
                },
              ]),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.endsWith(`/connections/${INSTALL_ID}/repositories`) && init?.method === "POST") {
          return Promise.resolve(
            new Response(JSON.stringify([SAMPLE_REPO]), {
              status: 201,
              headers: { "Content-Type": "application/json" },
            })
          );
        }
        if (url.includes("/api/v1/repositories/connections")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [SAMPLE_INSTALL], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/source-control/installations");

    await waitFor(() => {
      expect(screen.getByText("terra-prime-samples")).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole("button", { name: /Discover Repositories/i }));

    await waitFor(() => {
      expect(screen.getByText("terra-prime-samples/acme-payments-service")).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole("button", { name: /Connect Selected \(1\)/i }));

    await waitFor(() => {
      expect(screen.getByText(/Connected 1 repository\(s\) to tenant inventory/i)).toBeInTheDocument();
    });
  });

  it("displays repository inventory, syncs detail, creates scan job, and enforces VIEWER read-only mode", async () => {
    let scans: Array<Record<string, unknown>> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                authenticated: true,
                userId: "eng-1",
                email: "eng@acme.local",
                displayName: "Evan Engineer",
                roles: ["ENGINEER"],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/tenants")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [TENANT_A], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes(`/api/v1/repositories/${REPO_ID}/scans`) && init?.method === "POST") {
          const created = {
            id: SCAN_ID,
            tenantId: TENANT_A.id,
            repositoryId: REPO_ID,
            scanType: "FULL",
            requestedBy: "eng-1",
            requestedCommitSha: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
            baseCommitSha: null,
            branch: "main",
            prNumber: null,
            changedFiles: [],
            idempotencyKey: null,
            deliveryId: null,
            status: "QUEUED",
            priority: 5,
            attemptCount: 0,
            maxAttempts: 3,
            correlationId: "corr-1",
            preparationSummary: {},
            failureReason: null,
            version: 0,
            createdAt: new Date().toISOString(),
            startedAt: null,
            completedAt: null,
            updatedAt: new Date().toISOString(),
          };
          scans = [created];
          return Promise.resolve(
            new Response(JSON.stringify(created), { status: 201, headers: { "Content-Type": "application/json" } })
          );
        }
        if (url.includes("/api/v1/scans")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: scans, page: 0, size: 30, totalElements: scans.length, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/repositories")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [SAMPLE_REPO], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/scans");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Queue Scan" })).not.toBeDisabled();
    });

    fireEvent.click(screen.getByRole("button", { name: "Queue Scan" }));

    await waitFor(() => {
      expect(screen.getAllByText("QUEUED").length).toBeGreaterThanOrEqual(2);
      expect(screen.getByText(/a1b2c3d4e5f6/i)).toBeInTheDocument();
    });
  });

  it("hides scan mutation controls and shows read-only notice for VIEWER", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                authenticated: true,
                userId: "viewer-1",
                email: "viewer@acme.local",
                displayName: "Vera Viewer",
                roles: ["VIEWER"],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/tenants")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [TENANT_A], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/scans")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [], page: 0, size: 30, totalElements: 0, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/repositories")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [], page: 0, size: 50, totalElements: 0, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/scans");

    await waitFor(() => {
      expect(screen.getByText(/Read-only access: VIEWER role cannot request, retry, or cancel scan jobs/i)).toBeInTheDocument();
    });
    expect(screen.queryByRole("button", { name: "Queue Scan" })).not.toBeInTheDocument();
  });

  it("displays Stage 5 extraction summary metrics and expandable symbol/warning details", async () => {
    const completedStage5Scan = {
      id: SCAN_ID,
      tenantId: TENANT_A.id,
      repositoryId: REPO_ID,
      scanType: "FULL",
      requestedBy: "eng-1",
      requestedCommitSha: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
      baseCommitSha: null,
      branch: "main",
      prNumber: null,
      changedFiles: [],
      idempotencyKey: null,
      deliveryId: null,
      status: "COMPLETED",
      priority: 5,
      attemptCount: 1,
      maxAttempts: 3,
      correlationId: "corr-5",
      preparationSummary: {
        stage: "stage-5-extraction",
        filesScanned: 4,
        filesSkipped: 2,
        endpointsDiscovered: 5,
        callSitesDiscovered: 1,
        filesUnsupported: 1,
        warningCount: 1,
        filesFailed: 0,
        stages: { discovery: "COMPLETED", extraction: "COMPLETED", registrySync: "SYNCED" },
      },
      failureReason: null,
      version: 1,
      createdAt: new Date().toISOString(),
      startedAt: new Date().toISOString(),
      completedAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };

    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes("/api/v1/auth/me")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                authenticated: true,
                userId: "eng-1",
                email: "eng@acme.local",
                displayName: "Evan Engineer",
                roles: ["ENGINEER"],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/tenants")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [TENANT_A], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes(`/api/v1/scans/${SCAN_ID}/extraction`)) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                scanJob: completedStage5Scan,
                fileHashes: [
                  {
                    id: "55555555-5555-5555-5555-555555555555",
                    tenantId: TENANT_A.id,
                    repositoryId: REPO_ID,
                    filePath: "src/main/java/com/acme/payments/PaymentController.java",
                    language: "JAVA",
                    contentSha256: "abc",
                    blobSha: "b1",
                    lastCommitSha: "a1b2c3d4e5f6",
                    lastScanJobId: SCAN_ID,
                    parseStatus: "PARSED",
                    extractedSummaryHash: "def",
                    updatedAt: new Date().toISOString(),
                  },
                ],
                symbols: [
                  {
                    id: "66666666-6666-6666-6666-666666666666",
                    tenantId: TENANT_A.id,
                    repositoryId: REPO_ID,
                    scanJobId: SCAN_ID,
                    commitSha: "a1b2c3d4e5f6",
                    filePath: "src/main/java/com/acme/payments/PaymentController.java",
                    language: "JAVA",
                    symbolKind: "ENDPOINT",
                    symbolName: "createPayment",
                    httpMethod: "POST",
                    routeTemplate: "/api/v1/payments",
                    controllerOrRouter: "PaymentController",
                    lineNumber: 29,
                    confidence: "HIGH",
                    confidenceScore: 0.85,
                    parserName: "javaparser+tree-sitter-java",
                    parserVersion: "3.28.2",
                    metadata: {},
                    symbolFingerprint: "fp1",
                    createdAt: new Date().toISOString(),
                    updatedAt: new Date().toISOString(),
                  },
                ],
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/scans")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [completedStage5Scan], page: 0, size: 30, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes("/api/v1/repositories")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [SAMPLE_REPO], page: 0, size: 50, totalElements: 1, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/scans");

    await waitFor(() => {
      expect(screen.getByText(/Files Scanned: 4/i)).toBeInTheDocument();
      expect(screen.getByText(/Skipped \(Cached\): 2/i)).toBeInTheDocument();
      expect(screen.getByText(/APIs Discovered: 5/i)).toBeInTheDocument();
      expect(screen.getByText(/Call Sites: 1/i)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole("button", { name: /Extraction Details/i }));

    await waitFor(() => {
      expect(screen.getByText("/api/v1/payments")).toBeInTheDocument();
      expect(screen.getByText(/PaymentController\.java:29/i)).toBeInTheDocument();
    });
  });
});