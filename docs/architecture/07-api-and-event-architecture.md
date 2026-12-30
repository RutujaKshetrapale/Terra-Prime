# TERRA PRIME — API & Event-Driven Architecture

> **Purpose:** REST API design standards (`/api/v1/...`), Pub/Sub event schemas, transactional outbox guarantees, and Google Cloud Workflows boundaries.
> **Cross-References:** [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [06-database-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/06-database-architecture.md)

---

## 1. REST API Design Standards (`/api/v1/...`)

- **Versioning:** URL path prefix `/api/v1/...` (e.g., `/api/v1/apis`, `/api/v1/contracts/compare`). Breaking API changes introduce `/api/v2/...` with minimum 6-month deprecation window.
- **Specification & Docs:** Every Spring Boot service exposes Springdoc OpenAPI 3.1 JSON at `/v3/api-docs` (internal) aggregated by `api-gateway` Swagger UI for engineering inspection. FastAPI exposes OpenAPI 3.1 natively.
- **Standard Error Envelope (RFC 9457 Problem Details):**
  ```json
  {
    "type": "https://terraprime.dev/errors/breaking-change-blocked",
    "title": "Human Approval Required",
    "status": 409,
    "detail": "Release assessment risk score (82) exceeds threshold (60).",
    "correlationId": "corr-9f2c1e8b-...",
    "tenantId": "t-1042",
    "errors": []
  }
  ```
- **Pagination:** Cursor-based pagination (`?cursor=...&limit=50`) for large lists (`audit-logs`, `endpoints`, `scans`); offset/page optional for small admin tables.
- **Idempotency:** Mutating endpoints (`POST /api/v1/apis/{id}/versions`, `POST /api/v1/approvals/{id}/decision`) accept `Idempotency-Key` header.

### 1.1 Stage 2 Implemented Identity, Tenant, Team & Audit Endpoints
- **BFF Auth (`api-gateway`):**
  - `GET /oauth2/authorization/keycloak` (OIDC Authorization Code + PKCE S256 redirect)
  - `GET /api/v1/auth/me` (returns verified user profile; never exposes raw OAuth tokens)
  - `POST /api/v1/auth/logout` (CSRF-protected; invalidates Redis session, clears `SESSION` cookie, records `AUTH_LOGOUT` audit event)
- **Tenant, Team, Membership & Audit (`platform-core-service`):**
  - `POST /api/v1/tenants`, `GET /api/v1/tenants`, `GET /api/v1/tenants/{tenantId}`, `PATCH /api/v1/tenants/{tenantId}`
  - `POST /api/v1/tenants/{tenantId}/suspend`, `POST /api/v1/tenants/{tenantId}/activate`
  - `POST /api/v1/tenants/{tenantId}/members`, `GET /api/v1/tenants/{tenantId}/members`, `DELETE /api/v1/tenants/{tenantId}/members/{userId}`
  - `POST /api/v1/teams`, `GET /api/v1/teams`, `GET /api/v1/teams/{teamId}`
  - `GET /api/v1/tenants/{tenantId}/access-context` (verified membership, tenant role, lifecycle status, team IDs)
  - `GET /api/v1/audit-logs`, `POST /api/v1/audit-logs/auth-events`, `POST /api/v1/audit-logs/events`

### 1.2 Stage 3 Implemented API Registry Endpoints (`api-registry-service`)
- **Registry Overview & Status:**
  - `GET /api/v1/registry/status`, `GET /api/v1/registry/overview`
- **Services & APIs:**
  - `POST/GET /api/v1/services`, `GET/PATCH/DELETE /api/v1/services/{serviceId}`
  - `POST/GET /api/v1/apis`, `GET/PATCH/DELETE /api/v1/apis/{apiId}`
- **Immutable OpenAPI 3.0 / 3.1 Versions & Endpoints:**
  - `POST/GET /api/v1/apis/{apiId}/versions` (supports `application/json` & `multipart/form-data`)
  - `GET /api/v1/apis/{apiId}/versions/{versionId}`
  - `GET /api/v1/apis/{apiId}/versions/{versionId}/specification`
  - `GET /api/v1/apis/{apiId}/versions/{versionId}/endpoints`
- **Transactional Outbox Events Emitted:** `ServiceRegistered`, `ServiceUpdated`, `ApiRegistered`, `ApiUpdated`, `ApiVersionCreated`, `ApiLifecycleChanged`.

### 1.3 Stage 4 Implemented Source Control, Webhook & Scan Endpoints (`code-intelligence-service`)
- **Webhook Receiver (HMAC-SHA256 Verified, Replay Protected):**
  - `POST /webhooks/github` (`ping`, `installation`, `installation_repositories`, `repository`, `push`, `pull_request`)
- **Overview & Installations:**
  - `GET /api/v1/source-control/overview`
  - `POST /api/v1/repositories/connections/github/install-session`, `GET|POST /api/v1/repositories/connections/github/callback`
  - `POST /api/v1/repositories/connections/github`, `GET /api/v1/repositories/connections`, `DELETE /api/v1/repositories/connections/{connectionId}`
  - `GET /api/v1/repositories/connections/{connectionId}/remote-repositories`, `POST /api/v1/repositories/connections/{connectionId}/repositories`
- **Repository Discovery & Management:**
  - `GET /api/v1/repositories`, `GET /api/v1/repositories/{repositoryId}`
  - `GET /api/v1/repositories/{repositoryId}/branches`, `GET /api/v1/repositories/{repositoryId}/commits`
  - `POST /api/v1/repositories/{repositoryId}/sync`, `DELETE /api/v1/repositories/{repositoryId}/connection`
- **Scan Job Orchestration (Stage 4 Preparation):**
  - `POST /api/v1/repositories/{repositoryId}/scans`, `GET /api/v1/repositories/{repositoryId}/scans`
  - `GET /api/v1/scans`, `GET /api/v1/scans/{scanId}`, `POST /api/v1/scans/{scanId}/cancel`, `POST /api/v1/scans/{scanId}/retry`
- **Transactional Outbox Events Emitted:** `GitHubInstallationConnected`, `GitHubInstallationDisconnected`, `RepositoryConnected`, `RepositoryUpdated`, `RepositoryDisconnected`, `RepositoryScanRequested`, `RepositoryScanStarted`, `RepositoryScanCompleted`, `RepositoryScanFailed`.

---

## 2. Event-Driven Architecture (Google Cloud Pub/Sub)

### 2.1 Standard Event Envelope (AsyncAPI 3.0 Documented)
All Pub/Sub messages share a canonical JSON envelope validated against Pub/Sub Avro/JSON Schemas:

```json
{
  "eventId": "019412a1-7b33-7000-8a11-4f9e22c0a111",
  "eventType": "ApiContractChanged",
  "eventVersion": "1.0",
  "occurredAt": "2026-12-28T08:00:00Z",
  "tenantId": "8f2a9c10-...",
  "correlationId": "corr-4412b9...",
  "producer": "api-registry-service",
  "orderingKey": "tenant:8f2a9c10:api:331a",
  "payload": { }
}
```

### 2.2 End-to-End Event Flow Diagram

```mermaid
sequenceDiagram
    autonumber
    participant GH as GitHub App Webhook
    participant CI as code-intelligence-service
    participant PS as Google Cloud Pub/Sub
    participant REG as api-registry-service
    participant DEP as dependency-graph-service
    participant AI as ai-orchestrator-service
    participant REL as release-governance-service
    participant WF as Cloud Workflows
    participant PLT as platform-core-service

    GH->>CI: PR Webhook (HMAC Verified)
    CI->>PS: RepositoryScanRequested
    CI->>CI: AST & Polyglot Worker Scan
    CI->>PS: RepositoryScanCompleted (contracts + static call sites)

    par Contract Ingestion & Graph Update
        PS->>REG: RepositoryScanCompleted
        REG->>REG: Canonicalize 3.1 IR & Compute Diff
        REG->>PS: ApiDiscovered / ApiContractChanged
        REG->>REG: Deterministic Compat Rules
        REG->>PS: CompatibilityAssessmentCompleted
    and Graph Projection
        PS->>DEP: RepositoryScanCompleted / ApiDiscovered
        DEP->>DEP: Upsert Neo4j Nodes & STATIC_INFERRED Edges
        DEP->>PS: DependencyGraphUpdated
    end

    par Semantic AI Enrichment (Post-MVP)
        PS->>AI: CompatibilityAssessmentCompleted
        AI->>AI: Semantic Compat Agent (Evidence + Confidence)
        AI->>PS: SemanticCompatibilityCompleted
    and Risk Aggregation & Approval Workflow
        PS->>REL: CompatibilityAssessmentCompleted + DependencyGraphUpdated
        REL->>REL: Compute Deterministic Release Risk Score
        REL->>PS: ReleaseRiskCalculated
        REL->>WF: Start ReleaseGovernanceWorkflow (if policy triggers)
        WF->>PLT: Create ApprovalRequest & Notify Approvers
        PLT->>PS: ApprovalRequested
    end

    Note over PLT,WF: Human reviews evidence & submits APPROVE / REJECT
    PLT->>WF: Callback Decision
    PLT->>PS: ApprovalCompleted
    PS->>CI: ApprovalCompleted -> Update GitHub PR Check Status
```

---

## 3. Event Catalog Specification

| Event Type | Topic | Producer | Consumers | Ordering Key | Retry / DLQ |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `RepositoryConnected` | `tp.codeintel.repo` | `code-intelligence-service` | `dependency-graph-service`, `platform-core-service`, `analytics-sink` | `tenantId:repoId` | Exp backoff (10s–600s), 5 retries → DLQ |
| `RepositoryScanRequested` | `tp.codeintel.scan-cmd` | `code-intelligence-service` | `code-intelligence-service` (workers) | `tenantId:repoId` | Exp backoff, 3 retries → DLQ + mark scan `FAILED` |
| `RepositoryScanCompleted` | `tp.codeintel.scan-evt` | `code-intelligence-service` | `api-registry-service`, `dependency-graph-service` | `tenantId:repoId` | Exp backoff, 5 retries → DLQ |
| `ApiDiscovered` | `tp.registry.api` | `api-registry-service` | `dependency-graph-service`, `ai-orchestrator-service` (index), `analytics-sink` | `tenantId:apiId` | Exp backoff, 5 retries → DLQ |
| `ApiContractChanged` | `tp.registry.contract` | `api-registry-service` | `ai-orchestrator-service` (re-embed), `analytics-sink` | `tenantId:apiId` | Exp backoff, 5 retries → DLQ |
| `DependencyGraphUpdated` | `tp.dependency.graph` | `dependency-graph-service` | `release-governance-service`, `api-registry-service` (cache) | `tenantId:serviceId` | Exp backoff, 5 retries → DLQ |
| `CompatibilityAssessmentRequested` | `tp.compat.cmd` | `release-governance-service`, `api-registry-service` | `api-registry-service` | `tenantId:apiId` | Exp backoff, 5 retries → DLQ |
| `CompatibilityAssessmentCompleted` | `tp.compat.evt` | `api-registry-service` | `release-governance-service`, `ai-orchestrator-service`, `analytics-sink` | `tenantId:assessmentId` | Exp backoff, 5 retries → DLQ |
| `TestGenerationRequested` | `tp.testing.cmd` | `release-governance-service` | `ai-orchestrator-service` | `tenantId:assessmentId` | Exp backoff, 3 retries → DLQ |
| `TestGenerationCompleted` | `tp.testing.evt` | `ai-orchestrator-service` | `release-governance-service`, `analytics-sink` | `tenantId:assessmentId` | Exp backoff, 5 retries → DLQ |
| `ReleaseRiskCalculated` | `tp.release.risk` | `release-governance-service` | `platform-core-service`, `code-intelligence-service` (PR summary), `analytics-sink` | `tenantId:releaseId` | Exp backoff, 5 retries → DLQ |
| `ApprovalRequested` | `tp.governance.approval` | `platform-core-service` | `code-intelligence-service` (PR pending check), `analytics-sink` | `tenantId:approvalId` | Exp backoff, 5 retries → DLQ |
| `ApprovalCompleted` | `tp.governance.approval` | `platform-core-service` | `release-governance-service`, `code-intelligence-service` (PR pass/fail check), `analytics-sink` | `tenantId:approvalId` | Exp backoff, 5 retries → DLQ |

---

## 4. Transactional Outbox & Idempotency Guarantees

1. **Outbox Write:** Domain state change (e.g., saving `compatibility_assessments`) and inserting into `<schema>.outbox_events` commit in the **same local ACID PostgreSQL transaction**.
2. **Relay:** A lightweight outbox poller (or Debezium / `SKIP LOCKED` Spring scheduled publisher every 250ms) reads unpublished rows, publishes to Pub/Sub with `eventId` as message attribute, and sets `published_at`.
3. **Consumer Idempotency:** Every consuming service maintains `<schema>.processed_events(event_id UUID PRIMARY KEY, processed_at TIMESTAMPTZ)` inside the transaction handling the message. Duplicate deliveries from Pub/Sub at-least-once semantics are safely no-oped.
4. **Dead-Letter Replay:** DLQ messages trigger Cloud Monitoring alerts (`dlq_message_count > 0`) and can be inspected/replayed after bugfix via an admin replay CLI/endpoint preserving `correlationId`.

---

## 5. Google Cloud Workflows vs Pure Pub/Sub Boundary

| Pattern | Where Used | Why |
| :--- | :--- | :--- |
| **Pure Pub/Sub Choreography** | Repo scan → Contract extract → Graph update → Vector indexing → Analytics sink | High-volume, independent fan-out pipelines with no multi-day human pause |
| **Google Cloud Workflows Orchestration** | **Release Governance & Human Approval Lifecycle** (Post-assessment gate → Optional parallel test check → Human approval callback wait → Escalation/Timeout reminders → Final PR check update) | Requires durable long-lived waits (hours/days for human approval), explicit timeout/escalation timers, deterministic state auditability, and guaranteed callback resumption |
