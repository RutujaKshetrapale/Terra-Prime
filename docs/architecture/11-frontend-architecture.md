# TERRA PRIME — Frontend Architecture

> **Purpose:** Enterprise SaaS UI architecture using React, TypeScript, Vite, Tailwind CSS, shadcn/ui, Cytoscape.js, and React Flow.
> **Cross-References:** [02-functional-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/02-functional-requirements.md) | [10-security-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/10-security-architecture.md)

---

## 1. Design Philosophy: Enterprise Engineering Intelligence UI

TERRA PRIME is designed like a high-density, calm, precision engineering intelligence console (comparable in rigor to Datadog / Backstage / Linear / GitHub Security) rather than a generic admin template:
- **Evidence-First Views:** Every risk badge, breaking-change alert, and AI finding links directly to exact JSON Pointers, code line diffs, and affected service nodes.
- **Explicit Uncertainty Visuals:** Static edges (`dashed`), Runtime edges (`solid`), and AI Semantic warnings (`amber badge + confidence % + "Requires Verification"`) are visually unmistakable.
- **Fast Triage:** Keyboard-friendly command palette (`Ctrl/Cmd+K`), saved filters by Service Tier / Team, and deep-linkable URLs for PR checks and approval reviews.

---

## 2. Application Layout & Navigation Map

```
+-----------------------------------------------------------------------+
| Top Bar: Tenant Switcher | Global Search (Cmd+K) | Notifications | User|
+------------------+----------------------------------------------------+
| Left Sidebar     | Main Workspace                                     |
| - Overview       |                                                    |
| - API Registry   |  [Breadcrumbs / Context Header / Action Buttons]   |
| - Repositories   |                                                    |
| - Dependency Map |  [High-Density Split Panes, Diffs, Graphs,        |
| - Compatibility  |   Risk Breakdown Cards, or Streaming AI Panel]     |
| - Test Factory   |                                                    |
| - Release Risk   |                                                    |
| - Approvals (3)  |                                                    |
| - Command Center |                                                    |
| - Admin & Policy |                                                    |
+------------------+----------------------------------------------------+
```

### Core Views & Visualization Library Allocation
| Route | View | Key Features | Visualization Tool |
| :--- | :--- | :--- | :--- |
| `/overview` | Executive & Engineering Dashboard | API health summary, active high-risk PRs, spec drift count, pending approvals | Recharts / SVG KPI sparklines |
| `/registry` | API Registry & Detail | Searchable inventory by tier/team/lifecycle, OpenAPI 3.1 rendered docs, version timeline | shadcn/ui DataTable + Redoc/OpenAPI viewer |
| `/repositories` | Repository Management | GitHub App installations, scan history, language/framework badges, trigger scan | shadcn/ui Table + Scan Log drawer |
| `/contracts/compare` | Contract Comparison | Side-by-side OpenAPI 3.1 diff + JSON Pointer tree + spec-vs-code drift highlights | Split diff viewer |
| `/dependencies` | Dependency Graph Explorer | Interactive blast radius (1–3 hops), toggle Static vs Runtime layers, tier/team filter | **Cytoscape.js** (network topology & blast radius) |
| `/compatibility/:id` | Compatibility Report | Deterministic rule violations + AI semantic warnings (w/ evidence & confidence) | Tabbed findings + code snippet viewer |
| `/tests` | AI Test Factory | Generated Pact/REST Assured/Vitest code review, approve/reject, CI execution status | Code diff + review checklist |
| `/releases` & `/approvals` | Release Risk & Approval Workflows | Risk score breakdown (0–100), policy gate status, **React Flow** approval pipeline diagram, Approve/Reject modal w/ mandatory justification | **React Flow** (workflow stage & policy gate graph) |
| `/command-center` | AI Engineering Command Center | Streaming natural-language investigation, inline clickable citations to APIs/nodes | SSE Markdown + citation chips |
| `/admin` | Organization & Tenant Admin | Team mappings, OPA threshold settings, GitHub secrets status, Audit Log explorer | shadcn/ui Forms & Tables |

> **Strict Library Separation:**
> - Use **Cytoscape.js** *only* for large-scale API/service dependency network graphs and blast-radius exploration (supports force/dagre layouts, edge styling for static vs runtime, and node clustering).
> - Use **React Flow** *only* for node-based workflow/pipeline visualization (e.g., Release Governance & Cloud Workflows approval stage status, Scan-to-Risk pipeline progress).

---

## 3. Recommended Frontend Folder Structure

```text
apps/web/
├── public/
├── src/
│   ├── app/
│   │   ├── router.tsx              # Route definitions + RBAC route guards
│   │   ├── providers.tsx           # QueryClient, AuthProvider, ThemeProvider, Toast
│   │   └── layout/                 # AppShell, Sidebar, TopBar, CommandPalette
│   ├── features/
│   │   ├── auth/                   # Keycloak OIDC PKCE client, useAuth, RequireRole
│   │   ├── overview/
│   │   ├── registry/               # API list, detail, OpenAPI viewer
│   │   ├── repositories/           # GitHub connections, scan triggers/logs
│   │   ├── contracts/              # Contract diff viewer
│   │   ├── dependencies/           # CytoscapeWrapper, BlastRadiusPanel
│   │   ├── compatibility/          # Deterministic & Semantic findings UI
│   │   ├── test-factory/           # Generated test review & Pact status
│   │   ├── releases/               # Risk breakdown, ReactFlowApprovalGraph, DecisionModal
│   │   ├── command-center/         # SSE chat stream, citation cards
│   │   └── admin/                  # Tenants, teams, OPA config, audit logs
│   ├── shared/
│   │   ├── api/                    # Typed OpenAPI-generated fetch client + interceptors
│   │   ├── components/ui/          # shadcn/ui primitives (Button, Badge, Dialog, Sheet...)
│   │   ├── components/domain/      # SeverityBadge, ConfidenceMeter, EvidenceCitation
│   │   ├── hooks/                  # useDebounce, useTenant, useSSE
│   │   └── types/                  # Shared DTOs & ProblemDetail error types
│   └── main.tsx
├── index.html
├── tailwind.config.ts
└── vite.config.ts
```

---

## 4. State Management, API Client & Auth Strategy

- **Server State:** **TanStack Query (React Query)** for all backend reads/mutations, cursor pagination, optimistic UI on test reviews, and automatic cache invalidation after approval decisions.
- **Client UI State:** **Zustand** (minimal) for ephemeral workspace state (selected tenant context, graph filter toggles, sidebar collapse, command palette state).
- **API Client Strategy:** TypeScript types and client hooks generated directly from backend OpenAPI 3.1 contracts (`openapi-typescript` / `orval`) against `/api/v1/...`. Requests use `credentials: 'include'` (BFF session cookie), attach `X-XSRF-TOKEN` on mutating methods, and propagate `X-Correlation-Id`.
- **Authentication & Route Protection (BFF Pattern):**
  - Uses **BFF authentication via `api-gateway`**: no OAuth access/refresh tokens exist in JS memory or Web Storage.
  - Unauthenticated calls (`401` or `/api/v1/auth/me` unauthenticated) redirect the browser to `/oauth2/authorization/keycloak` (OIDC Authorization Code + PKCE handled server-side at `api-gateway`).
  - `<RequirePermission role="..." />` reads user claims from `/api/v1/auth/me` to hide/guard restricted routes (e.g., `/admin`), while backend OPA remains the authoritative security enforcement layer.
- **Error Handling & Resilience:**
  - Global RFC 9457 `ProblemDetails` parser mapping `401` (re-auth), `403` (permission explanation banner), `409` (policy/approval gate alert), and `5xx` (Sentry capture + correlation ID copy button for support).
  - Per-feature React `ErrorBoundary` around Cytoscape.js and React Flow canvases so heavy graph crashes never take down the entire shell.
