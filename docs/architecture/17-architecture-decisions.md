# TERRA PRIME — Architecture Decision Records (ADRs) & Assumptions

> **Purpose:** Record binding architectural decisions, trade-offs, flagged stack contradictions, explicit assumptions, and unresolved questions requiring stakeholder sign-off.
> **Cross-References:** [04-system-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/04-system-architecture.md) | [18-risk-register.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/18-risk-register.md)

---

## 1. Architecture Decision Records (ADRs)

### ADR-001: Domain-Consolidated Services (7 Runtime Units) vs. 14 Microservices
- **Status:** Accepted
- **Context:** 14 candidate responsibilities were proposed. Creating 14 separate Spring Boot / Python deployments in MVP creates excessive boilerplate, cross-service latency, distributed failure modes, and high GKE baseline cost.
- **Decision:** Consolidate tightly coupled domains into 7 deployable services (`api-gateway`, `platform-core-service`, `api-registry-service`, `code-intelligence-service`, `dependency-graph-service`, `release-governance-service`, `ai-orchestrator-service`) + `polyglot-parser-worker` + async `analytics-sink`.
- **Trade-offs:** Slightly larger individual service codebases; mitigated via strict internal package boundaries so any module (e.g., `code-intelligence-service` vs `repository-service`) can be split out post-MVP if scaling profiles diverge.

### ADR-002: Schema-Per-Service in Shared PostgreSQL + RLS vs. Separate Database Instances per Service
- **Status:** Accepted (MVP & Mature)
- **Context:** Running 6 separate Cloud SQL instances multiplies GCP cost and connection management overhead.
- **Decision:** Use a single HA Cloud SQL PostgreSQL 16 instance (`pgvector` enabled) with **strict schema-per-service isolation**, separate PostgreSQL roles per schema (each role can only access its own schema), and **Row-Level Security (`tenant_id`)**.
- **Trade-offs:** Shared CPU/IOPS noisy-neighbor risk at extreme scale; mitigated via connection pooling (HikariCP / PgBouncer), query budgets, and easy future promotion of high-load schemas (`code_intel` or `ai_orchestration`) to dedicated Cloud SQL instances.

### ADR-003: Deterministic Compatibility & Risk Engine Separated from Vertex AI Agents
- **Status:** Accepted
- **Context:** LLMs are non-deterministic, costly per token, and vulnerable to prompt injection from untrusted repos.
- **Decision:** OpenAPI 3.1 diffing, compatibility rules, Neo4j graph traversal, and Release Risk scoring are 100% deterministic Java code. Google ADK + Gemini operates *only* for semantic reasoning, test synthesis, migration advice, and Command Center synthesis, always emitting bounded evidence & confidence.
- **Trade-offs:** Semantic rules require prompt engineering + golden evaluation datasets; deterministic core guarantees zero AI downtime blocks releases.

### ADR-004: Sandboxed `polyglot-parser-worker` Including Node.js Runtime
- **Status:** Accepted (Flags Stack Contradiction)
- **Context:** Confirmed stack specifies Java 21 + Python 3.12+ backend, yet Code Intelligence requires the **TypeScript Compiler API** (Node.js) and **Semgrep** alongside Python LibCST and Tree-sitter.
- **Decision:** Explicitly introduce headless **Node.js 20 LTS** strictly inside an isolated, zero-egress `polyglot-parser-worker` container alongside Python 3.12, Tree-sitter, and Semgrep—never as a web-serving backend tier.
- **Trade-offs:** One extra polyglot worker container image to patch/scan; dramatically improves TypeScript DTO/client extraction accuracy over regex/Tree-sitter alone.

### ADR-005: Google Cloud Workflows Strictly for Stateful Governance, Pub/Sub for Pipelines
- **Status:** Accepted
- **Context:** Using Cloud Workflows for every repo scan adds unnecessary orchestration overhead; conversely, using pure Pub/Sub for multi-day human approvals creates brittle timeout/escalation logic.
- **Decision:** Use Pub/Sub choreography for high-throughput ingestion/analysis pipelines, and Google Cloud Workflows exclusively for **Release Governance & Human Approval** orchestration.

### ADR-006: Cytoscape.js for Dependency Topology, React Flow for Approval Workflows
- **Status:** Accepted
- **Context:** Both libraries visualize node-edge graphs but serve different UX needs.
- **Decision:** Use **Cytoscape.js** for dense API/service dependency graphs (supports compound service grouping, static/runtime edge filtering, 100+ nodes). Use **React Flow** strictly for linear/branching Release Governance & Scan Pipeline stage visualizations.

### ADR-007: Canonical OpenAPI 3.1 Internal Representation (IR) Normalizing 3.0.x & 3.1.0
- **Status:** Accepted
- **Context:** Most enterprise repos still output OpenAPI 3.0.x (`nullable: true`, Swagger 2/3.0 quirks).
- **Decision:** Convert all ingested OpenAPI 3.0.x and 3.1.0 documents into a canonical OpenAPI 3.1 IR inside `api-registry-service` prior to diffing.

### ADR-008: Transactional Outbox + Idempotent Consumers (No 2PC)
- **Status:** Accepted
- **Context:** Writing to Postgres and publishing to Pub/Sub without atomicity causes lost events or ghost events.
- **Decision:** Mandatory `<schema>.outbox_events` table in every service + `processed_events` deduplication table in every consumer.

### ADR-009: BFF Authentication at `api-gateway` (Resolves UD-01)
- **Status:** Accepted
- **Context:** Storing OAuth2 tokens in browser memory/storage exposes tokens to XSS vectors and complicates enterprise session revocation.
- **Decision:** Implement Backend-for-Frontend (BFF) authentication at `api-gateway` using Spring Security OAuth2 Client (`Authorization Code Flow with PKCE`), server-side token storage (Redis-backed Spring Session), `HttpOnly; Secure; SameSite=Lax` cookies to the SPA, and double-submit/synchronizer CSRF protection (`X-XSRF-TOKEN`).
- **Trade-offs:** `api-gateway` requires Redis session state (already deployed for rate limiting); significantly hardens browser token security.

### ADR-010: GitHub Cloud & Cloud-Reachable GHES for MVP (Resolves UD-02)
- **Status:** Accepted
- **Context:** Private-network firewalled GHES requires an on-prem customer relay agent, delaying MVP delivery.
- **Decision:** MVP supports GitHub.com, GitHub Enterprise Cloud, and cloud-reachable GHES instances. Private-network scanner relay agents are deferred to Post-MVP / Enterprise.

### ADR-011: Neo4j Docker Local + Neo4j AuraDB MVP Cloud (Resolves UD-03)
- **Status:** Accepted (Subject to Validation)
- **Context:** Teams need fast local startup without cloud dependency while avoiding self-managed graph DB ops in production.
- **Decision:** Use `neo4j:5-community` in Docker Compose for local development and Neo4j AuraDB for MVP cloud deployment, subject to `europe-west4` region availability, private VPC peering/PrivateLink latency, and tier cost validation in Stage 12.

### ADR-012: Advisory GitHub PR Checks by Default (Resolves UD-04)
- **Status:** Accepted
- **Context:** Immediate mandatory merge blocking causes adoption friction during onboarding.
- **Decision:** Post advisory GitHub PR checks by default (`neutral`/`success` with risk summary). Repository administrators explicitly opt into branch-protection blocking per repository or tier.

### ADR-013: Primary GCP Region `europe-west4` Configurable via Terraform (Resolves UD-05)
- **Status:** Accepted
- **Context:** Launch architecture requires an EU-aligned default region without hardcoding region assumptions.
- **Decision:** Set `europe-west4` (Netherlands) as the default primary GCP region across Terraform root modules, parameterized via `var.primary_region`.

### ADR-014: Analytics Pipeline Independence
- **Status:** Accepted
- **Context:** BigQuery/Looker Studio ingestion outages or schema lag must never impair core API compatibility or release governance.
- **Decision:** `analytics-sink` consumes domain events strictly asynchronously from dedicated Pub/Sub subscriptions with isolated DLQs. Core services have zero runtime or compile-time dependency on BigQuery.

### ADR-015: Least-Privilege Non-Superuser DB Role (`terra_platform_app`) + `FORCE ROW LEVEL SECURITY` + Immutable Audit Trigger
- **Status:** Accepted (Implemented in Stage 2)
- **Context:** PostgreSQL table owners and superusers bypass RLS by default unless `FORCE ROW LEVEL SECURITY` is enabled and runtime services connect as a non-owner, `NOBYPASSRLS` role.
- **Decision:** Separate Flyway migration credentials (`terra_prime_dev`) from runtime application credentials (`terra_platform_app`, `NOSUPERUSER NOBYPASSRLS`), enable `FORCE ROW LEVEL SECURITY` on all `platform.*` tables, grant `SELECT, INSERT` only on `platform.audit_logs`, and enforce an immutable `BEFORE UPDATE OR DELETE` PostgreSQL trigger.

### ADR-016: Fail-Closed OPA Policy Evaluation + Transaction-Scoped `set_config(..., true)`
- **Status:** Accepted (Implemented in Stage 2)
- **Context:** Connection pools (HikariCP) reuse connections across tenants; OPA unavailability must never fail open.
- **Decision:** `TenantJdbcExecutor` binds `app.current_tenant_id` and `app.current_user_id` exclusively via transaction-local `set_config(..., true)` inside explicit ACID transactions alongside Hikari `connection-init-sql: "RESET ..."`. `OpaClient` fails closed (`false`) on any network error or malformed payload.

---

## 2. Explicit Architectural Assumptions

1. **Tenant Isolation Model:** Logical multi-tenancy (shared GKE + shared Cloud SQL w/ RLS + shared AuraDB w/ `tenant_id` filtering) is acceptable for target SaaS tiers. Dedicated single-tenant VPC deployments are deferred unless required by regulated banking/gov contracts.
2. **GitHub Cloud / GHES API Availability:** MVP target repositories are on GitHub.com, GHEC, or cloud-reachable GHES over HTTPS.
3. **Human Approval Authority:** Customer organizations already designate engineering owners/approvers in IdP groups or TERRA PRIME team mappings.
4. **Vertex AI Data Governance:** Enterprise customers accept GCP Vertex AI (zero data retention / no model training on prompts by Google Cloud enterprise terms) within `europe-west4` (or configured EU/US region).

---

## 3. Resolved Stage 0 Decisions Register

| ID | Decision Topic | Resolution | ADR | Status |
| :--- | :--- | :--- | :--- | :--- |
| **UD-01** | Frontend Token Storage | BFF auth at `api-gateway` with HTTP-only secure cookies, OIDC PKCE, server-side tokens, and CSRF protection | ADR-009 | **Resolved** |
| **UD-02** | GitHub Hosting Scope | GitHub.com, GitHub Enterprise Cloud, and cloud-reachable GHES for MVP; defer private-network relay | ADR-010 | **Resolved** |
| **UD-03** | Neo4j Hosting | Neo4j Docker locally; Neo4j AuraDB in MVP cloud (subject to region, networking, and cost validation) | ADR-011 | **Resolved** |
| **UD-04** | PR Merge Blocking Policy | Advisory GitHub PR checks by default; optional branch-protection blocking via explicit repo admin config | ADR-012 | **Resolved** |
| **UD-05** | Primary GCP Region | `europe-west4` primary region, parameterized via Terraform | ADR-013 | **Resolved** |
