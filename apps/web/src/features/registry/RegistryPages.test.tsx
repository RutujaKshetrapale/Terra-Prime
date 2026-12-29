import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/features/auth/AuthContext";
import { AppShell } from "@/components/layout/AppShell";
import { ServicesPage } from "@/features/registry/ServicesPage";
import { ApisPage } from "@/features/registry/ApisPage";
import { ApiDetailPage } from "@/features/registry/ApiDetailPage";
import { ApiVersionDetailPage } from "@/features/registry/ApiVersionDetailPage";

const TENANT_A = {
  id: "11111111-1111-1111-1111-111111111111",
  slug: "acme",
  name: "Acme Corp",
  status: "ACTIVE",
  planTier: "MVP_PRO",
  config: {},
  createdBy: "eng-1",
  version: 0,
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
};

const SERVICE_ID = "22222222-2222-2222-2222-222222222222";
const API_ID = "33333333-3333-3333-3333-333333333333";
const VER_1_ID = "44444444-4444-4444-4444-444444444444";

function renderWithRouter(initialEntry: string) {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <AuthProvider>
        <Routes>
          <Route element={<AppShell />}>
            <Route path="/services" element={<ServicesPage />} />
            <Route path="/apis" element={<ApisPage />} />
            <Route path="/apis/:apiId" element={<ApiDetailPage />} />
            <Route path="/apis/:apiId/versions/:versionId" element={<ApiVersionDetailPage />} />
          </Route>
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  );
}

describe("Stage 3 API Registry Pages", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("renders empty state and creates a service for ENGINEER", async () => {
    let created = false;
    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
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
      if (url.includes("/api/v1/services") && init?.method === "POST") {
        created = true;
        return Promise.resolve(
          new Response(
            JSON.stringify({
              id: SERVICE_ID,
              tenantId: TENANT_A.id,
              name: "Payments Core",
              slug: "payments-core",
              description: "Ledger service",
              ownerTeamId: null,
              ownerUserId: "eng-1",
              ownerContact: "eng@acme.local",
              criticalityTier: "TIER_1",
              lifecycleStatus: "ACTIVE",
              version: 0,
              createdBy: "eng-1",
              createdAt: new Date().toISOString(),
              updatedAt: new Date().toISOString(),
            }),
            { status: 201, headers: { "Content-Type": "application/json" } }
          )
        );
      }
      if (url.includes("/api/v1/services")) {
        const items = created
          ? [
              {
                id: SERVICE_ID,
                tenantId: TENANT_A.id,
                name: "Payments Core",
                slug: "payments-core",
                description: "Ledger service",
                ownerTeamId: null,
                ownerUserId: "eng-1",
                ownerContact: "eng@acme.local",
                criticalityTier: "TIER_1",
                lifecycleStatus: "ACTIVE",
                version: 0,
                createdBy: "eng-1",
                createdAt: new Date().toISOString(),
                updatedAt: new Date().toISOString(),
              },
            ]
          : [];
        return Promise.resolve(
          new Response(
            JSON.stringify({ items, page: 0, size: 12, totalElements: items.length, totalPages: 1 }),
            { status: 200, headers: { "Content-Type": "application/json" } }
          )
        );
      }
      return Promise.resolve(new Response(null, { status: 404 }));
    });
    vi.stubGlobal("fetch", fetchMock);

    renderWithRouter("/services");

    await waitFor(() => {
      expect(screen.getByText(/No services match your filter criteria/i)).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText("Service Name"), { target: { value: "Payments Core" } });
    fireEvent.change(screen.getByLabelText("Slug"), { target: { value: "payments-core" } });
    fireEvent.click(screen.getByRole("button", { name: "Register Service" }));

    await waitFor(() => {
      expect(screen.getByText("Payments Core")).toBeInTheDocument();
      expect(screen.getByText("payments-core")).toBeInTheDocument();
    });
  });

  it("enforces read-only banner for VIEWER and hides mutation form", async () => {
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
        if (url.includes("/api/v1/services")) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ items: [], page: 0, size: 12, totalElements: 0, totalPages: 1 }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter("/services");

    await waitFor(() => {
      expect(screen.getByText(/Read-only access: VIEWER role cannot register or modify services/i)).toBeInTheDocument();
    });
    expect(screen.queryByRole("button", { name: "Register Service" })).not.toBeInTheDocument();
  });

  it("registers an API and displays validation error + success + version history + endpoints", async () => {
    let uploaded = false;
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
        if (url.endsWith(`/api/v1/apis/${API_ID}`)) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                id: API_ID,
                tenantId: TENANT_A.id,
                serviceId: SERVICE_ID,
                serviceName: "Payments Core",
                serviceSlug: "payments-core",
                name: "Payments REST API",
                slug: "payments-rest",
                description: "Payment endpoints",
                apiType: "REST",
                lifecycleStatus: "ACTIVE",
                ownerTeamId: null,
                ownerUserId: "eng-1",
                ownerContact: "eng@acme.local",
                latestVersionId: uploaded ? VER_1_ID : null,
                latestVersionLabel: uploaded ? "1.0.0" : null,
                version: 1,
                createdBy: "eng-1",
                createdAt: new Date().toISOString(),
                updatedAt: new Date().toISOString(),
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes(`/api/v1/apis/${API_ID}/versions/${VER_1_ID}/endpoints`)) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                items: [
                  {
                    id: "55555555-5555-5555-5555-555555555555",
                    tenantId: TENANT_A.id,
                    apiId: API_ID,
                    apiVersionId: VER_1_ID,
                    path: "/v1/payments/{paymentId}",
                    httpMethod: "GET",
                    operationId: "getPaymentById",
                    summary: "Retrieve payment status",
                    description: null,
                    tags: ["Payments"],
                    deprecated: false,
                    createdAt: new Date().toISOString(),
                  },
                ],
                page: 0,
                size: 100,
                totalElements: 1,
                totalPages: 1,
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes(`/api/v1/apis/${API_ID}/versions`) && init?.method === "POST") {
          const body = String(init.body || "");
          if (body.includes("invalid-external")) {
            return Promise.resolve(
              new Response(
                JSON.stringify({
                  title: "OpenAPI Validation Failed",
                  status: 400,
                  detail: "OpenAPI specification failed pre-normalization validation.",
                  errors: { "#/paths/$ref": "External or non-local $ref is prohibited" },
                }),
                { status: 400, headers: { "Content-Type": "application/json" } }
              )
            );
          }
          uploaded = true;
          return Promise.resolve(
            new Response(
              JSON.stringify({
                id: VER_1_ID,
                tenantId: TENANT_A.id,
                apiId: API_ID,
                versionLabel: "1.0.0",
                sourceOpenApiVersion: "3.0.3",
                canonicalOpenApiVersion: "3.1.0",
                sourceFormat: "YAML",
                contentHash: "a".repeat(64),
                validationStatus: "VALID",
                validationWarnings: [],
                endpointCount: 1,
                latest: true,
                createdBy: "eng-1",
                createdAt: new Date().toISOString(),
              }),
              { status: 201, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        if (url.includes(`/api/v1/apis/${API_ID}/versions`)) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                items: uploaded
                  ? [
                      {
                        id: VER_1_ID,
                        tenantId: TENANT_A.id,
                        apiId: API_ID,
                        versionLabel: "1.0.0",
                        sourceOpenApiVersion: "3.0.3",
                        canonicalOpenApiVersion: "3.1.0",
                        sourceFormat: "YAML",
                        contentHash: "a".repeat(64),
                        validationStatus: "VALID",
                        validationWarnings: [],
                        endpointCount: 1,
                        latest: true,
                        createdBy: "eng-1",
                        createdAt: new Date().toISOString(),
                      },
                    ]
                  : [],
                page: 0,
                size: 30,
                totalElements: uploaded ? 1 : 0,
                totalPages: 1,
              }),
              { status: 200, headers: { "Content-Type": "application/json" } }
            )
          );
        }
        return Promise.resolve(new Response(null, { status: 404 }));
      })
    );

    renderWithRouter(`/apis/${API_ID}`);

    await waitFor(() => {
      expect(screen.getByText("Payments REST API")).toBeInTheDocument();
    });

    // Submit invalid spec first
    fireEvent.change(screen.getByLabelText("Confirm Version Label"), { target: { value: "0.9.0" } });
    fireEvent.change(screen.getByLabelText("Or Paste OpenAPI YAML / JSON Directly"), {
      target: { value: "openapi: 3.1.0\n# invalid-external" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Validate & Save Version" }));

    await waitFor(() => {
      expect(screen.getByText(/External or non-local \$ref is prohibited/i)).toBeInTheDocument();
    });

    // Submit valid spec
    fireEvent.change(screen.getByLabelText("Confirm Version Label"), { target: { value: "1.0.0" } });
    fireEvent.change(screen.getByLabelText("Or Paste OpenAPI YAML / JSON Directly"), {
      target: { value: "openapi: 3.0.3\ninfo:\n  title: Payments\n  version: 1.0.0" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Validate & Save Version" }));

    await waitFor(() => {
      expect(screen.getByText(/Published immutable version v1.0.0/i)).toBeInTheDocument();
      expect(screen.getByText("/v1/payments/{paymentId}")).toBeInTheDocument();
    });
  });
});
