# TERRA PRIME — Non-Functional Requirements (NFRs)

> **Approach:** Targets are explicitly separated into **MVP** (design-partner scale: up to 100 services/tenant, 20 concurrent tenants) and **Mature Production** (enterprise scale: 1,000+ services/tenant, 250+ tenants). Assumptions behind each metric are stated explicitly.
> **Cross-References:** [12-gcp-deployment-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/12-gcp-deployment-architecture.md) | [10-security-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/10-security-architecture.md)

---

## 1. Performance & Latency

| Metric | MVP Target | Mature Production Target | Assumptions & Measurement Basis |
| :--- | :--- | :--- | :--- |
| **API Gateway / Registry Read (p95)** | `< 250 ms` | `< 120 ms` | Cached tenant/API metadata in Redis; PostgreSQL indexed reads |
| **OpenAPI 3.1 Deterministic Diff** | `< 1.5 s` | `< 800 ms` | Specs up to 5 MB / 500 endpoints in `api-registry-service` |
| **Neo4j Blast Radius Query (3-hop, p95)** | `< 500 ms` | `< 250 ms` | Up to 10k nodes (MVP) / 100k nodes (Mature) with tenant-indexed `:Service` / `:Endpoint` labels |
| **Incremental PR Scan End-to-End** | `< 90 s` | `< 45 s` | PR touching <= 50 files; shallow diff clone; warm parser workers; excludes AI semantic step |
| **Full Repo Scan (50k LOC)** | `< 5 min` | `< 2.5 min` | Async background job; excludes `node_modules`/build artifacts |
| **AI Semantic Compatibility Analysis** | `< 25 s` (Post-MVP) | `< 15 s` | Async after deterministic diff; bounded context prompt (`<= 24k` tokens) via Vertex AI Gemini |
| **Command Center First Token (SSE)** | `< 3 s` (Post-MVP) | `< 2 s` | Streaming response; tool calls cached or parallelized |

---

## 2. Scalability

| Dimension | MVP Target | Mature Production Target | Scaling Mechanism |
| :--- | :--- | :--- | :--- |
| **Services per Tenant** | Up to 150 | Up to 2,500 | Partitioned Postgres queries + tenant-scoped Neo4j indexing |
| **APIs / Endpoints per Tenant** | Up to 3,000 endpoints | Up to 50,000 endpoints | Paginated APIs, Redis query caching, Graph depth limits |
| **Concurrent PR Webhook Bursts** | 25 webhooks/min | 500 webhooks/min | Pub/Sub buffering + KEDA/HPA scaling on `code-intelligence-service` and parser workers |
| **Concurrent Active Users** | 200 | 5,000 | Stateless Spring Boot / FastAPI pods on GKE Autopilot/Standard HPA |

---

## 3. Availability & Reliability

| Metric | MVP Target | Mature Production Target | Notes & Assumptions |
| :--- | :--- | :--- | :--- |
| **Control Plane / UI Availability** | `99.5%` (~3.6h/mo downtime budget) | `99.9%` (~43m/mo downtime budget) | **Assumption:** MVP runs single-region multi-zone GKE; Mature runs multi-zone HA with Cloud SQL HA + regional Redis |
| **Webhook Ingestion Durability** | `99.95%` | `99.99%` | Webhook handler validates HMAC signature and publishes immediately to Pub/Sub before returning `202 Accepted` |
| **Event Delivery Guarantee** | At-least-once + idempotent consumers | At-least-once + idempotent consumers | Transactional Outbox in Postgres + `event_id` deduplication table in every consumer |
| **Graceful AI Degradation** | Deterministic pipeline succeeds even if Vertex AI is unavailable | Deterministic pipeline succeeds + regional model fallback | AI failures never block deterministic compatibility diffing or risk calculation |

---

## 4. Security & Multi-Tenancy

- **Strict Tenant Isolation:** Every relational row carries `tenant_id` enforced at both application query scope AND PostgreSQL Row-Level Security (RLS) policies. Every Neo4j query must enforce `tenant_id` predicate. Every pgvector search requires mandatory `tenant_id` metadata pre-filter.
- **Encryption:** TLS 1.3 in transit (Gateway + internal mTLS via GKE Dataplane V2 / Anthos Service Mesh or Istio in Mature); AES-256 at rest (GCP default + Cloud KMS CMEK in Mature enterprise tier).
- **Untrusted Input Sandboxing:** Repository cloning, Tree-sitter, LibCST, TypeScript Compiler API, and Semgrep execute in ephemeral/unprivileged `polyglot-parser-worker` containers with read-only rootfs, CPU/memory cgroups, no Docker socket, and **no egress internet access**.
- **Prompt Injection Defense:** Source comments, commit messages, and OpenAPI descriptions are wrapped in strict structural delimiters, sanitized, and never allowed to invoke write tools or alter system instructions.
- **Auditability:** 100% of authentication failures, RBAC/ABAC denials, approval decisions, and AI tool calls logged with immutable `correlation_id` and `actor_id`.

---

## 5. Data Consistency, Backup & Disaster Recovery

| Requirement | MVP Target | Mature Production Target | Mechanism |
| :--- | :--- | :--- | :--- |
| **Relational Consistency** | ACID within service schema | ACID within service schema | Transactional Outbox prevents DB/Pub/Sub split-brain |
| **Cross-Store Consistency (PG ↔ Neo4j ↔ pgvector)** | Eventual consistency (`< 10 s` p95) | Eventual consistency (`< 5 s` p95) | Versioned projection events + periodic reconciliation job |
| **RPO (Recovery Point Objective)** | `<= 1 hour` | `<= 5 minutes` | Cloud SQL automated PITR + AuraDB snapshots |
| **RTO (Recovery Time Objective)** | `<= 4 hours` | `<= 30 minutes` | Terraform IaC + automated DB restore runbooks tested quarterly |
| **Data Retention** | Audit logs: 1 year; Scan artifacts: 90 days | Audit logs: 7 years (BigQuery archive); Specs: unlimited or configurable | Tiered archival from Cloud SQL to GCS/BigQuery |

---

## 6. Observability & Maintainability

- **Telemetry Standard:** OpenTelemetry SDKs across React, Java Spring Boot, and Python FastAPI exporting traces, metrics, and structured JSON logs to Google Cloud Operations Suite + Sentry for unhandled exceptions/frontend errors.
- **Trace Propagation:** W3C `traceparent` + custom `X-Correlation-Id` + `X-Tenant-Id` (never PII) propagated across HTTP, Pub/Sub attributes, Cloud Workflows, and Neo4j/Postgres queries.
- **AI Quality & Cost Controls:**
  - Golden evaluation dataset for Semantic Compatibility and Test Generation run on every prompt/model change.
  - Per-tenant daily/monthly Vertex AI token budgets, prompt caching where supported, and strict `max_output_tokens` + schema-constrained JSON outputs via Pydantic/Gemini structured output.

---

## 7. Cost Efficiency Guardrails

- **No LLM on Deterministic Work:** Structural diffs, rule checks, graph queries, and risk arithmetic cost `$0` in LLM tokens.
- **Model Tiering:** Use cost-efficient Gemini Flash models for initial classification/summarization and Gemini Pro models only for complex semantic compatibility reasoning, multi-agent planning, and test synthesis.
- **Incremental Scanning:** Analyze only changed files + AST dependents on PR commits instead of full-repo re-parsing.
