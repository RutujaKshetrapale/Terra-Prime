import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi, beforeEach } from "vitest";
import App from "./App";

describe("App Stage 2 Identity & Governance", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("redirects unauthenticated user to Keycloak BFF Login page", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 }))
    );

    render(<App />);
    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Sign in with Keycloak/i })).toBeInTheDocument();
    });
  });

  it("renders authenticated workspace with tenant selector and navigation", async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/api/v1/auth/me")) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              authenticated: true,
              userId: "user-1",
              email: "admin@acme.local",
              displayName: "Alice Admin",
              roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"],
            }),
            { status: 200, headers: { "Content-Type": "application/json" } }
          )
        );
      }
      if (url.includes("/api/v1/tenants")) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              items: [
                {
                  id: "11111111-1111-1111-1111-111111111111",
                  slug: "acme",
                  name: "Acme Corp",
                  status: "ACTIVE",
                  planTier: "MVP_PRO",
                  config: {},
                  createdBy: "user-1",
                  version: 0,
                  createdAt: new Date().toISOString(),
                  updatedAt: new Date().toISOString(),
                },
              ],
              page: 0,
              size: 50,
              totalElements: 1,
              totalPages: 1,
            }),
            { status: 200, headers: { "Content-Type": "application/json" } }
          )
        );
      }
      return Promise.resolve(new Response(null, { status: 404 }));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<App />);

    await waitFor(() => {
      expect(screen.getByText("Enterprise Control Plane")).toBeInTheDocument();
      expect(screen.getByLabelText("Active Tenant")).toBeInTheDocument();
      expect(screen.getByText("Audit Logs")).toBeInTheDocument();
    });

    // Verify no OAuth tokens stored in Web Storage
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });
});
