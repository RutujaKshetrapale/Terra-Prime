# TERRA PRIME — Implementation Roadmap (Stages 0–12)

> **Purpose:** Phased delivery roadmap aligning technical dependencies with MVP, Post-MVP, and Enterprise milestones.
> **Dependency Evaluation:** Note that the suggested Stage 0–12 sequence is technically sound with one critical refinement: **Stage 10's basic human approval gate (MVP deterministic risk + approval)** can be delivered right after Stage 8 (Compatibility Engine) as an MVP slice, while **Stage 9 (AI Test Factory)** and **Stage 11 (AI Engineering Command Center)** layer AI capabilities cleanly in Post-MVP so deterministic enterprise governance ships earlier without waiting on LLM evaluation pipelines.
> **Cross-References:** [01-product-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/01-product-requirements.md) | [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md)

---

## Release Scope Summary

- **MVP (Stages 1–8 + Stage 10A Core Governance):** Usable, secure multi-tenant platform with GitHub App discovery (Java/Python/TS), API Registry, OpenAPI 3.1 diffing, static Neo4j blast radius, deterministic compatibility rules, basic release risk scoring, and human approval workflow.
- **Post-MVP (Stages 9, 10B, 11):** AI Test Factory (Pact + generated tests), AI Semantic Compatibility Agent, Runtime OTel dependency ingestion, historical failure risk signals, AI Engineering Command Center, BigQuery analytics.
- **Enterprise Scale (Stage 12+):** Production GKE hardening, CMEK, GitLab/Bitbucket connectors, Apigee/Kong ingestion adapters, Looker Studio executive packs.

---

## Stage-by-Stage Specification

### Stage 0: Product Requirements & Architecture Blueprint *(Complete)*
- **Tier:** Foundation
- **Objectives:** Establish unified product vision, bounded microservices, database/event/security/AI/GCP architectures, and risk register prior to code generation.
- **Deliverables:** 19 architecture documents in `docs/architecture/`.
- **Acceptance Criteria:** Architecture consistency review passes with zero unowned capabilities or unresolved critical contradictions.

---

### Stage 1: Repository Foundation & Local Development Environment *(Complete)*
- **Tier:** MVP
- **Dependencies:** Stage 0 approved.
- **Objectives:** Scaffold monorepo, shared technical libraries, CI checks, and one-command local Docker Compose stack.
- **Features:** Parent Maven BOM, React Vite + Tailwind + shadcn/ui shell, FastAPI skeleton, `libs/java-common` (Outbox, RFC 9457, OTel, RLS), Docker Compose (`postgres-pgvector`, `neo4j`, `redis`, `keycloak`, `opa`, `pubsub-emulator`).
- **Services Involved:** All skeletons (`api-gateway`, `platform-core`, `api-registry`, `code-intelligence`, `dependency-graph`, `release-governance`, `ai-orchestrator`, `web`).
- **Database Changes:** Initial schemas & `outbox_events` tables via Flyway.
- **APIs & Events:** `/actuator/health`, `/healthz`, Pub/Sub emulator topic bootstrap script.
- **Tests:** Compose smoke test verifying all containers healthy; JUnit/Vitest/Pytest CI harness green.
- **Acceptance Criteria / DoD:** Fresh developer runs `docker compose up` and accesses empty authenticated UI shell without cloud credentials in `< 5 min`.

---

### Stage 2: Identity, Tenants & Access Control *(Complete)*
- **Tier:** MVP
- **Dependencies:** Stage 1.
- **Objectives:** Implement multi-tenant authentication, RBAC/ABAC via OPA, PostgreSQL RLS, and audit logging.
- **Features:** Keycloak realm & PKCE login flow, Gateway JWT validation & header sanitization, Tenant & Team CRUD, OPA Rego policy evaluation, immutable `audit_logs`.
- **Services Involved:** `api-gateway`, `platform-core-service`, `apps/web`, Keycloak, OPA.
- **Database Changes:** `platform.tenants`, `platform.teams`, `platform.audit_logs`, RLS policies across schemas.
- **APIs & Events:** `/api/v1/tenants`, `/api/v1/teams`, `/api/v1/audit-logs`, `TenantProvisioned`.
- **Tests:** Cross-tenant RLS isolation tests, header-spoofing security tests, OPA Rego unit tests (`opa test`).
- **Acceptance Criteria / DoD:** User in Tenant A receives `403`/`404` on Tenant B resources even with forged headers; every mutation writes an audit row.

---

### Stage 3: API Registry *(Complete)*
- **Tier:** MVP
- **Dependencies:** Stage 2.
- **Objectives:** Deliver centralized API inventory, ownership metadata, lifecycle states, and OpenAPI 3.1 storage.
- **Features:** Service & API registration, manual OpenAPI 3.0/3.1 upload, canonical 3.1 IR normalization, version history UI, Redis spec caching.
- **Services Involved:** `api-registry-service`, `apps/web`.
- **Database Changes:** `registry.services`, `registry.apis`, `registry.api_versions`, `registry.endpoints`.
- **APIs & Events:** `/api/v1/services`, `/api/v1/apis`, `/api/v1/apis/{id}/versions`, `ApiDiscovered`.
- **Tests:** OpenAPI 3.0→3.1 normalization unit tests, REST Assured CRUD & pagination tests, Playwright registry flow.
- **Acceptance Criteria / DoD:** Engineers can register services, upload OpenAPI specs, browse endpoints, and transition lifecycle states with full auditability.

---

### Stage 4: GitHub Integration & Repository Discovery *(Complete)*
- **Tier:** MVP
- **Dependencies:** Stage 2, Stage 3.
- **Objectives:** Connect GitHub repositories via GitHub App, verify webhooks, and manage full/incremental scan jobs.
- **Features:** GitHub App installation flow, HMAC-SHA256 webhook receiver with durable deduplication, `SourceControlConnector` SPI (`GitHubSourceControlConnector` + deterministic `SampleRepositoryConnector`), scan job queue & UI status dashboard, Pub/Sub transactional outbox & idempotent consumer.
- **Services Involved:** `code-intelligence-service`, `api-gateway`, `apps/web`.
- **Database Changes:** `code_intel.github_installations`, `code_intel.github_install_states`, `code_intel.repositories`, `code_intel.repository_branches`, `code_intel.repository_scan_jobs`, `code_intel.webhook_deliveries`.
- **APIs & Events:** `POST /webhooks/github`, `/api/v1/source-control/overview`, `/api/v1/repositories/**`, `/api/v1/scans/**`, `GitHubInstallationConnected`, `GitHubInstallationDisconnected`, `RepositoryConnected`, `RepositoryUpdated`, `RepositoryDisconnected`, `RepositoryScanRequested`, `RepositoryScanStarted`, `RepositoryScanCompleted`, `RepositoryScanFailed`.
- **Tests:** GitHub App JWT/token tests, HMAC signature & replay tests, Testcontainers PostgreSQL RLS + OPA + Pub/Sub Emulator integration test, Pact consumer/provider tests, Vitest & Playwright E2E.
- **Acceptance Criteria / DoD:** Pushing a commit or opening a PR in a connected GitHub repo reliably triggers a queued `scan_job` within 5 seconds.

---

### Stage 5: Code Intelligence & API Extraction
- **Tier:** MVP
- **Dependencies:** Stage 4.
- **Objectives:** Extract endpoints, DTO schemas, and static consumer call sites from Java, Python, and TypeScript repositories safely.
- **Features:** JavaParser/OpenRewrite + Tree-sitter Java extractor; zero-egress `polyglot-parser-worker` (Python LibCST, TypeScript Compiler API, Semgrep); incremental file-hash caching; Registry auto-sync.
- **Services Involved:** `code-intelligence-service`, `polyglot-parser-worker`, `api-registry-service`.
- **Database Changes:** `code_intel.scan_file_hashes`, `code_intel.extracted_symbols`.
- **APIs & Events:** `GET /api/v1/scans/{id}`, `RepositoryScanCompleted` → triggers `ApiDiscovered`.
- **Tests:** Fixture scan tests against real sample Spring Boot, FastAPI, and NestJS/Express repos in `tests/fixtures/`; sandbox no-egress security test.
- **Acceptance Criteria / DoD:** Scanning the 3-language sample payment ecosystem discovers all endpoints and client call sites with zero arbitrary code execution.

---

### Stage 6: Contract Intelligence
- **Tier:** MVP
- **Dependencies:** Stage 3, Stage 5.
- **Objectives:** Compute deterministic OpenAPI 3.1 contract diffs and detect spec-to-code drift.
- **Features:** Structural JSON-Pointer diff engine, PR base-vs-head comparison, spec-vs-AST drift detector, side-by-side Contract Diff UI.
- **Services Involved:** `api-registry-service`, `apps/web`.
- **Database Changes:** `compatibility.contract_diffs`, `registry.api_versions.drift_status`.
- **APIs & Events:** `POST /api/v1/contracts/compare`, `ApiContractChanged`.
- **Tests:** 30+ deterministic diff fixture tests (nested objects, `oneOf`/`anyOf`, enums, constraints, auth).
- **Acceptance Criteria / DoD:** Identical contract comparisons always yield identical deterministic diff manifests; drift warnings appear when code diverges from committed OpenAPI YAML.

---

### Stage 7: Dependency Intelligence
- **Tier:** MVP (Static Graph) / Post-MVP (Runtime Telemetry)
- **Dependencies:** Stage 5.
- **Objectives:** Build Neo4j dependency graph, compute blast radius, and render interactive Cytoscape.js topology.
- **Features:** Neo4j node/edge upsert consumer, static consumer-to-endpoint resolution with confidence scores, 1–3 hop blast-radius Cypher queries, Cytoscape.js explorer UI; *(Post-MVP)* OTel runtime span ingestion (`RUNTIME_OBSERVED` edges).
- **Services Involved:** `dependency-graph-service`, `apps/web`.
- **Database Changes:** Neo4j constraints/indexes + `dependency.ingestion_watermarks`.
- **APIs & Events:** `/api/v1/dependencies/services/{id}/graph`, `/api/v1/dependencies/endpoints/{id}/blast-radius`, `DependencyGraphUpdated`.
- **Tests:** Testcontainers Neo4j Cypher blast-radius & tenant-isolation tests; UI Cytoscape render tests.
- **Acceptance Criteria / DoD:** Removing or altering a payment endpoint highlights all direct and transitive consumers within `< 500ms` with clear Static vs Runtime distinction.

---

### Stage 8: Compatibility Engine
- **Tier:** MVP (Deterministic Rules) / Post-MVP (AI Semantic Agent)
- **Dependencies:** Stage 6, Stage 7.
- **Objectives:** Classify breaking vs non-breaking changes deterministically, weight by downstream consumers, and *(Post-MVP)* detect semantic incompatibilities via AI.
- **Features:** 50+ deterministic backward/forward compatibility rules, consumer-impact cross-referencing, PR Check feedback, Compatibility Report UI; *(Post-MVP)* `SemanticCompatibilityAgent` with evidence + confidence.
- **Services Involved:** `api-registry-service`, `dependency-graph-service`, `ai-orchestrator-service` *(Post-MVP)*, `apps/web`.
- **Database Changes:** `compatibility.compatibility_assessments`, `compatibility.compatibility_findings`.
- **APIs & Events:** `/api/v1/compatibility/assessments/{id}`, `CompatibilityAssessmentCompleted`, `SemanticCompatibilityCompleted` *(Post-MVP)*.
- **Tests:** Deterministic rule matrix unit tests; *(Post-MVP)* AI golden evaluation suite (dollars→cents, status shift, prompt-injection defense test).
- **Acceptance Criteria / DoD:** Breaking PR changes produce accurate severity reports; semantic warnings never appear without code evidence and confidence bounds.

---

### Stage 9: AI Test Factory
- **Tier:** Post-MVP
- **Dependencies:** Stage 8.
- **Objectives:** Generate prioritized consumer-driven Pact contracts and regression test drafts; track review & CI execution results.
- **Features:** `TestGenerationAgent` (Pact + JUnit 5/REST Assured + Pytest + Vitest drafts), human review UI (`GENERATED` → `APPROVED`), CI test execution webhook (`POST /api/v1/tests/executions`), Pact Broker status sync.
- **Services Involved:** `ai-orchestrator-service`, `release-governance-service`, `apps/web`.
- **Database Changes:** `release.generated_tests`, `release.test_executions`, `release.pact_verifications`.
- **APIs & Events:** `/api/v1/tests/generated`, `/api/v1/tests/executions`, `TestGenerationRequested`, `TestGenerationCompleted`.
- **Tests:** Pact consumer/provider verification test in `tests/e2e/`; generated test syntax validity checks in CI.
- **Acceptance Criteria / DoD:** On a breaking PR, TERRA PRIME generates runnable Pact/regression drafts prioritized by Tier-1 consumers and updates release status upon CI execution.

---

### Stage 10: Release Risk Intelligence & Human Approval Governance
- **Tier:** **Stage 10A (MVP Core)** / **Stage 10B (Post-MVP Historical & Test Signals)**
- **Dependencies:** Stage 8 *(10A)*, Stage 9 *(10B)*.
- **Objectives:** Compute explainable 0–100 Release Risk Score, orchestrate OPA-gated human approvals via Cloud Workflows, and update GitHub PR checks.
- **Features:** Deterministic risk factor breakdown, Cloud Workflows approval state machine, Slack/Email notifications, React Flow workflow visualization, Four-Eyes approval enforcement; *(10B)* historical incident signals + `RiskNarrativeAgent`.
- **Services Involved:** `release-governance-service`, `platform-core-service`, `code-intelligence-service`, Cloud Workflows, `apps/web`.
- **Database Changes:** `release.release_assessments`, `release.risk_factors`, `platform.approval_requests`, `platform.approval_decisions`.
- **APIs & Events:** `/api/v1/releases/assessments`, `/api/v1/approvals/{id}/decision`, `ReleaseRiskCalculated`, `ApprovalRequested`, `ApprovalCompleted`.
- **Tests:** End-to-end Playwright approval test; OPA Four-Eyes denial test; test verifying zero auto-approval code paths exist.
- **Acceptance Criteria / DoD:** High-risk PR blocks GitHub merge check (`pending`) until authorized human approvers submit an audited decision.

---

### Stage 11: AI Engineering Command Center
- **Tier:** Post-MVP
- **Dependencies:** Stages 7, 8, 9, 10.
- **Objectives:** Deliver conversational multi-agent engineering workspace backed by `pgvector`, Neo4j, and Registry tools.
- **Features:** `pgvector` indexing pipeline on `ApiDiscovered`/`ApiContractChanged`, `EngineeringAssistantAgent` + `MigrationAdvisorAgent`, streaming SSE UI with clickable citations, per-tenant token budget tracking.
- **Services Involved:** `ai-orchestrator-service`, `apps/web`.
- **Database Changes:** `ai_orchestration.knowledge_embeddings` (`pgvector` HNSW), `ai_orchestration.agent_runs`, `ai_orchestration.agent_tool_calls`.
- **APIs & Events:** `POST /api/v1/ai/command-center/chat` (SSE).
- **Tests:** Cross-tenant vector isolation test, restricted-repo ABAC denial test inside agent tool calls, citation-accuracy golden eval.
- **Acceptance Criteria / DoD:** Engineers query *"What breaks if we change `payment.amount`?"* and receive accurate, tenant-isolated, cited impact and migration guidance in `< 3s` first token.

---

### Stage 12: GCP Deployment, Observability & Production Hardening
- **Tier:** Enterprise Production Readiness
- **Dependencies:** MVP stages (1–8, 10A) for initial staging; Stages 9–11 for full rollout.
- **Objectives:** Provision production GCP infrastructure via Terraform, wire BigQuery analytics, harden security/DR, and run load/chaos tests.
- **Features:** Terraform modules (GKE, Cloud SQL, AuraDB peering, Memorystore, Pub/Sub, Workflows, Vertex AI Private Endpoint, Secret Manager, KMS CMEK), Cloud Armor WAF, BigQuery + Looker Studio dashboards, OTel + Sentry alerts, backup/restore drill; *(Enterprise connectors)* GitLab, Bitbucket, Apigee adapter.
- **Acceptance Criteria / DoD:** Automated Terraform apply to staging passes security scan (Checkov/Trivy), load test meets MVP/Prod p95 latency SLOs, and Cloud SQL PITR restore drill succeeds within RTO/RPO.
