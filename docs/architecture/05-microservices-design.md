# TERRA PRIME — Microservices Design Specification

> **Purpose:** Detailed architectural contract for every deployable service in TERRA PRIME, covering ownership, endpoints, events, dependencies, scaling, security, and phase.
> **Cross-References:** [04-system-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/04-system-architecture.md) | [06-database-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/06-database-architecture.md) | [07-api-and-event-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/07-api-and-event-architecture.md)

---

## 1. Service Summary Catalog

| # | Service Name | Stack | DB Ownership | Phase |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `api-gateway` | Java 21, Spring Cloud Gateway | None (Redis for rate-limits) | MVP |
| 2 | `platform-core-service` | Java 21, Spring Boot | PostgreSQL (`platform` schema) | MVP |
| 3 | `api-registry-service` | Java 21, Spring Boot | PostgreSQL (`registry`, `compatibility` schemas) | MVP |
| 4 | `code-intelligence-service` | Java 21, Spring Boot + `polyglot-parser-worker` | PostgreSQL (`code_intel` schema) + GCS snapshot cache | MVP |
| 5 | `dependency-graph-service` | Java 21, Spring Boot | Neo4j + PostgreSQL (`dependency` schema) | MVP |
| 6 | `release-governance-service` | Java 21, Spring Boot | PostgreSQL (`release` schema) | MVP (Core Risk) / Post-MVP (Test Factory) |
| 7 | `ai-orchestrator-service` | Python 3.12+, FastAPI, Google ADK, Vertex AI | PostgreSQL (`ai_orchestration` + `pgvector`) + Redis | Post-MVP |
| 8 | `analytics-sink` | Managed Pub/Sub → BigQuery Subscription / Cloud Run | BigQuery | Post-MVP |

---

## 2. Detailed Service Specifications

### 2.1 `api-gateway`
- **Business Responsibility:** Single external HTTP ingress, TLS termination (behind GCP Load Balancer), BFF OIDC Authorization Code + PKCE authentication, server-side token relay, CSRF protection, tenant context extraction, distributed rate limiting, and request routing.
- **Core Features:**
  - Acts as OAuth2 BFF: completes Keycloak OIDC Authorization Code + PKCE login, stores access/refresh tokens server-side in Redis-backed Spring Session, issues `HttpOnly; Secure; SameSite=Lax` session cookies to the React SPA, enforces CSRF (`X-XSRF-TOKEN`) on state-changing routes, and relays bearer JWTs downstream via `TokenRelay`.
  - Routes `/api/v1/**` to internal backend services; routes `/webhooks/github` directly to `code-intelligence-service` (bypassing OIDC/CSRF checks, enforcing HMAC verification downstream).
  - Validates Keycloak JWT signatures via JWKS cache (for both BFF-relayed sessions and direct machine/CI bearer tokens).
  - Injects immutable `X-Correlation-Id`, `X-Tenant-Id`, `X-Actor-Id`, `X-Actor-Roles` headers (stripping any client-spoofed internal headers!).
  - Enforces per-tenant and per-IP token-bucket rate limiting backed by Redis.
- **Technology:** Java 21, Spring Cloud Gateway (Reactive/WebFlux), Spring Security OAuth2 Client & Resource Server, Spring Session Redis.
- **Database Ownership:** None (uses Redis keyspaces `ratelimit:*` and `spring:session:*`).
- **REST Endpoints:** Proxy routes `/api/v1/**`, `/webhooks/github`, `/actuator/health`.
- **Published / Consumed Events:** None.
- **External Integrations:** Keycloak JWKS endpoint.
- **Dependencies:** Redis, Keycloak, downstream microservices.
- **Scaling:** Horizontal stateless pods (HPA on CPU/RPS); 2–10 replicas.
- **Security:** TLS 1.3, header sanitization (strips `X-Internal-*` and `X-Tenant-Id` from untrusted callers), CORS strict allowlist, OWASP security headers.
- **Phase:** **MVP**.

---

### 2.2 `platform-core-service`
- **Business Responsibility:** Tenant lifecycle, organization/team structure, user role projections, OPA policy bridge, human approval workflows, notifications, and centralized immutable audit log.
- **Core Features:**
  - Tenant onboarding, settings, and quota configuration.
  - Team and API ownership directory synced/linked with Keycloak groups.
  - Human Approval state machine (`PENDING`, `APPROVED`, `REJECTED`, `EXPIRED`) integrating with Google Cloud Workflows callbacks.
  - Notification dispatcher (Slack webhook, Email/SMTP, generic webhook).
  - Append-only compliance Audit Log API (ingesting both local mutations and `AuditEventRecorded` Pub/Sub events from other services).
- **Technology:** Java 21, Spring Boot, Spring Security, Flyway, OPA REST/sidecar client.
- **Database Ownership:** PostgreSQL `platform` schema (`tenants`, `teams`, `users_projection`, `approval_requests`, `approval_decisions`, `notification_channels`, `audit_logs`, `outbox_events`).
- **REST Endpoints:**
  - `POST/GET /api/v1/tenants`
  - `GET/POST/PATCH /api/v1/teams`
  - `GET/POST /api/v1/approvals`, `POST /api/v1/approvals/{id}/decision`
  - `GET /api/v1/audit-logs`
  - `POST /api/v1/policies/evaluate` (internal/admin)
- **Published Events:** `TenantProvisioned`, `ApprovalRequested`, `ApprovalCompleted`.
- **Consumed Events:** `ReleaseRiskCalculated` (creates approval when policy mandates), `AuditEventRecorded` (from all services).
- **External Integrations:** Keycloak Admin API, Slack/Email providers, Google Cloud Workflows callback API, OPA.
- **Dependencies:** PostgreSQL, Pub/Sub, OPA, Keycloak.
- **Scaling:** 2–6 replicas; low write volume, high audit-write throughput (batch/async audit consumer).
- **Security:** Strict `ORG_ADMIN` / `RELEASE_APPROVER` OPA enforcement; audit table `INSERT`-only DB role for service account (no `UPDATE`/`DELETE`).
- **Phase:** **MVP**.

---

### 2.3 `api-registry-service`
- **Business Responsibility:** Authoritative catalog of Services, APIs, Endpoints, immutable OpenAPI 3.1 contract versions, deterministic contract diffing, and deterministic compatibility rule evaluation.
- **Core Features:**
  - CRUD and lifecycle management (`draft`, `active`, `deprecated`, `sunset`, `retired`) for APIs and Services.
  - OpenAPI 3.0.x / 3.1.0 canonicalization into OpenAPI 3.1 IR.
  - Spec-to-code drift comparator (comparing extracted AST endpoints vs committed OpenAPI files).
  - Deterministic Structural Diff Engine (JSON Pointer level diff).
  - Deterministic Compatibility Rule Engine (50+ versioned backward/forward compatibility rules).
- **Technology:** Java 21, Spring Boot, Swagger Parser / custom OpenAPI 3.1 IR normalizer, Flyway, Redis cache.
- **Database Ownership:** PostgreSQL `registry` & `compatibility` schemas (`services`, `apis`, `api_versions`, `endpoints`, `contract_diffs`, `compatibility_assessments`, `compatibility_findings`, `outbox_events`).
- **REST Endpoints:**
  - `GET/POST/PATCH /api/v1/services`
  - `GET/POST/PATCH /api/v1/apis`, `GET /api/v1/apis/{id}/versions`
  - `POST /api/v1/apis/{id}/versions` (spec upload / sync)
  - `POST /api/v1/contracts/compare`
  - `GET /api/v1/compatibility/assessments/{id}`
- **Published Events:** `ApiDiscovered`, `ApiContractChanged`, `CompatibilityAssessmentCompleted`.
- **Consumed Events:** `RepositoryScanCompleted` (ingests extracted OpenAPI/AST contracts), `CompatibilityAssessmentRequested`.
- **External Integrations:** None directly.
- **Dependencies:** PostgreSQL, Redis, Pub/Sub, OPA.
- **Scaling:** 2–10 replicas; stateless diffing CPU-bound during large spec comparisons.
- **Security:** Tenant RLS + ABAC checks on confidential/internal API tiers.
- **Phase:** **MVP**.

---

### 2.4 `code-intelligence-service` (+ `polyglot-parser-worker`)
- **Business Responsibility:** Source control integration (GitHub App), webhook ingestion, repository snapshot retrieval, language/framework detection, AST parsing, API/DTO extraction, and static consumer call-site discovery.
- **Core Features:**
  - GitHub App installation lifecycle, installation token minting (JWT signed with KMS/Secret Manager private key).
  - Webhook signature validation (`X-Hub-Signature-256`) and fast async enqueue.
  - Full & incremental git diff / snapshot orchestration.
  - Java AST extraction (JavaParser + OpenRewrite + Tree-sitter) inside service or worker.
  - Dispatches Python (`LibCST`), TypeScript (`TypeScript Compiler API`), and `Semgrep` tasks to isolated `polyglot-parser-worker` containers.
  - Emits normalized `DiscoveredApiContract` and `StaticDependencyBatch` payloads.
- **Technology:** Java 21, Spring Boot, JavaParser, OpenRewrite, `java-tree-sitter`, JGit/Git CLI, containerized `polyglot-parser-worker` (Python 3.12 + Node.js 20 LTS + Semgrep + Tree-sitter).
- **Database Ownership:** PostgreSQL `code_intel` schema (`scm_connections`, `repositories`, `scan_jobs`, `scan_file_hashes`, `extracted_symbols`, `outbox_events`) + ephemeral GCS bucket for compressed scan artifacts.
- **REST Endpoints:**
  - `POST /webhooks/github`
  - `GET/POST /api/v1/integrations/github/installations`
  - `GET/POST /api/v1/repositories`, `POST /api/v1/repositories/{id}/scans`
  - `GET /api/v1/scans/{scanId}`
- **Published Events:** `RepositoryConnected`, `RepositoryScanRequested`, `RepositoryScanCompleted`, `PullRequestCheckRequested`.
- **Consumed Events:** `RepositoryScanRequested`, `ApprovalCompleted` (to post GitHub PR commit status/check run).
- **External Integrations:** GitHub REST/GraphQL API (future: GitLab/Bitbucket via `SourceControlConnector` SPI).
- **Dependencies:** PostgreSQL, Pub/Sub, Secret Manager, GCS, `polyglot-parser-worker`.
- **Scaling:** API pods: 2–4; Worker pool: KEDA/HPA scaled on `RepositoryScanRequested` Pub/Sub backlog (0–30 pods).
- **Security:** **Highest untrusted-input risk.** `polyglot-parser-worker` runs with non-root UID, read-only rootfs, zero network egress (`NetworkPolicy`), strict CPU/memory/timeout limits; never executes repository build scripts (`mvn`, `npm install`, `pip install`).
- **Phase:** **MVP**.

---

### 2.5 `dependency-graph-service`
- **Business Responsibility:** Manages the enterprise API dependency graph in Neo4j, reconciles static code references with runtime telemetry observations, and computes downstream blast radius.
- **Core Features:**
  - Upserts graph topology (`Organization`, `Repository`, `Service`, `Api`, `ApiVersion`, `Endpoint`, `CodeReference`, `RuntimeObservation`).
  - Separates `STATIC_INFERRED` relationships from `RUNTIME_OBSERVED` relationships.
  - Computes 1-hop and N-hop transitive blast radius, critical path detection, and circular dependency alerts.
  - Serves Cytoscape.js-ready subgraph payloads (paginated/depth-bounded to protect browser performance).
  - Post-MVP: Ingests OpenTelemetry trace spans and gateway access summaries.
- **Technology:** Java 21, Spring Boot, Spring Data Neo4j / Neo4j Java Driver, Flyway (for Postgres watermark table).
- **Database Ownership:** **Neo4j** (authoritative graph) + PostgreSQL `dependency` schema (`ingestion_watermarks`, `runtime_sources`, `outbox_events`).
- **REST Endpoints:**
  - `GET /api/v1/dependencies/services/{serviceId}/graph?depth=2`
  - `GET /api/v1/dependencies/endpoints/{endpointId}/blast-radius`
  - `POST /api/v1/dependencies/runtime-observations` (Post-MVP OTel/gateway ingestion)
- **Published Events:** `DependencyGraphUpdated`.
- **Consumed Events:** `RepositoryScanCompleted` (static call sites), `ApiDiscovered`, `RuntimeTelemetryBatchReceived` (Post-MVP).
- **External Integrations:** OpenTelemetry Collector / Apigee telemetry export (Post-MVP).
- **Dependencies:** Neo4j AuraDB, PostgreSQL, Redis (cached subgraph queries), Pub/Sub.
- **Scaling:** 2–6 replicas; read-heavy graph traversals cached in Redis with version-key invalidation on `DependencyGraphUpdated`.
- **Security:** Tenant-isolated Cypher query builder (mandatory `tenantId` parameter injection checked via unit/integration guardrails).
- **Phase:** **MVP** (static graph & blast radius); **Post-MVP** (runtime telemetry).

---

### 2.6 `release-governance-service`
- **Business Responsibility:** Aggregates deterministic compatibility results, blast radius, test verification status, and historical failure signals into Release Risk Assessments; manages Pact & generated test registries; triggers human approval workflows.
- **Core Features:**
  - Deterministic Risk Score calculator (0–100) with explainable factor breakdown.
  - Triggers Google Cloud Workflows for changes requiring human approval.
  - Post-MVP: Stores AI-generated test drafts, tracks engineer review status (`GENERATED` → `APPROVED`), integrates with Pact Broker / CI test execution webhooks, and ingests historical deployment failure rates.
- **Technology:** Java 21, Spring Boot, Flyway, Google Cloud Workflows Client SDK.
- **Database Ownership:** PostgreSQL `release` schema (`release_assessments`, `risk_factors`, `generated_tests`, `pact_verifications`, `test_executions`, `incident_signals`, `outbox_events`).
- **REST Endpoints:**
  - `GET/POST /api/v1/releases/assessments`
  - `GET /api/v1/releases/assessments/{id}`
  - `GET/PATCH /api/v1/tests/generated/{id}` (Post-MVP)
  - `POST /api/v1/tests/executions` (CI callback, Post-MVP)
- **Published Events:** `ReleaseRiskCalculated`, `TestGenerationRequested`, `ApprovalRequested` (via Cloud Workflows / `platform-core-service`).
- **Consumed Events:** `CompatibilityAssessmentCompleted`, `DependencyGraphUpdated`, `TestGenerationCompleted`, `ApprovalCompleted`.
- **External Integrations:** Google Cloud Workflows, Pact Broker (Post-MVP).
- **Dependencies:** PostgreSQL, `api-registry-service` (read), `dependency-graph-service` (read), `platform-core-service` (approval state), Pub/Sub.
- **Scaling:** 2–5 replicas.
- **Security:** Strict RBAC/ABAC; **enforces invariant that no API endpoint exists to auto-approve a production release by a non-human/service principal.**
- **Phase:** **MVP** (Deterministic Risk + Approval trigger); **Post-MVP** (Test Factory tracking + Historical signals).

---

### 2.7 `ai-orchestrator-service`
- **Business Responsibility:** Multi-agent AI execution engine powered by Google ADK and Vertex AI Gemini for semantic compatibility reasoning, test generation, migration advice, risk narratives, and the AI Engineering Command Center.
- **Core Features:**
  - Hosts bounded ADK agents (`SemanticCompatibilityAgent`, `TestGenerationAgent`, `MigrationAdvisorAgent`, `EngineeringAssistantAgent`).
  - Manages `pgvector` embeddings for API specs, endpoint descriptions, AST summaries, and historical findings.
  - Exposes SSE streaming endpoint for Command Center chat + async Pub/Sub handlers for semantic analysis and test generation.
  - Enforces structured Pydantic JSON outputs, evidence citations, confidence scores, token budgets, and prompt-injection guards.
- **Technology:** Python 3.12+, FastAPI, Pydantic v2, Google Agent Development Kit (ADK), Vertex AI SDK (`google-genai` / Vertex Gemini), SQLAlchemy/asyncpg + `pgvector`, Redis.
- **Database Ownership:** PostgreSQL `ai_orchestration` schema (`agent_runs`, `agent_tool_calls`, `chat_sessions`, `chat_messages`, `knowledge_embeddings` with `pgvector`) + Redis (`ai_session:*`).
- **REST Endpoints:**
  - `POST /api/v1/ai/command-center/chat` (SSE streaming)
  - `GET /api/v1/ai/runs/{runId}`
  - `POST /api/v1/ai/semantic-analysis` (internal/async trigger)
- **Published Events:** `SemanticCompatibilityCompleted`, `TestGenerationCompleted`, `AuditEventRecorded`.
- **Consumed Events:** `CompatibilityAssessmentCompleted` (triggers semantic enrichment when code diff exists), `TestGenerationRequested`, `ApiContractChanged` (re-indexes `pgvector` embeddings).
- **External Integrations:** Google Vertex AI (Gemini models + `text-embedding-004`).
- **Dependencies:** PostgreSQL (`pgvector`), Redis, Pub/Sub, OPA, read-only internal APIs (`api-registry-service`, `dependency-graph-service`, `release-governance-service`, `code-intelligence-service`).
- **Scaling:** 2–8 replicas; async I/O bound waiting on Vertex AI API latency; token-rate-limited per tenant.
- **Security:** Tool calls execute *only* with caller's `tenant_id` and OPA-checked read permissions; **zero write access to GitHub repos or deployment systems**; strict prompt-injection isolation wrappers around untrusted repo text.
- **Phase:** **Post-MVP** (Stages 9–11).

---

### 2.8 `analytics-sink` (Event-to-BigQuery Pipeline)
- **Business Responsibility:** Streams domain events (`ApiDiscovered`, `CompatibilityAssessmentCompleted`, `ReleaseRiskCalculated`, `ApprovalCompleted`) into BigQuery for historical trend reporting and Looker Studio executive dashboards.
- **Architectural Independence:** Consumes exclusively via isolated Pub/Sub subscriptions with its own DLQ; BigQuery outages, schema lags, or throttling never block or degrade compatibility, dependency, or release governance processing.
- **Technology:** Google Cloud Pub/Sub BigQuery Subscription (managed, zero-code where schema matches) or lightweight Cloud Run transform job → BigQuery.
- **Database Ownership:** BigQuery dataset `terra_prime_analytics` (tenant-partitioned tables).
- **Phase:** **Post-MVP / Enterprise**.
