# TERRA PRIME — Database Architecture

> **Purpose:** Polyglot persistence design across PostgreSQL (relational + `pgvector`), Neo4j (dependency graph), and Redis (cache/rate-limits), enforcing strict schema-per-service ownership and multi-tenant isolation.
> **Cross-References:** [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [10-security-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/10-security-architecture.md)

---

## 1. Persistence Ownership Matrix

| Engine | Schema / Namespace | Owning Service | Primary Data | Isolation Mechanism |
| :--- | :--- | :--- | :--- | :--- |
| **PostgreSQL 16** | `platform` | `platform-core-service` | Tenants, teams, approval workflows, notifications, audit logs | `tenant_id` + PostgreSQL RLS |
| **PostgreSQL 16** | `registry`, `compatibility` | `api-registry-service` | Services, APIs, versions, specs, diffs, compatibility assessments | `tenant_id` + PostgreSQL RLS |
| **PostgreSQL 16** | `code_intel` | `code-intelligence-service` | GitHub installations, repos, scan jobs, file hash cache | `tenant_id` + PostgreSQL RLS |
| **PostgreSQL 16** | `dependency` | `dependency-graph-service` | Ingestion watermarks, runtime telemetry source configs | `tenant_id` + PostgreSQL RLS |
| **PostgreSQL 16** | `release` | `release-governance-service` | Release risk assessments, test registries, Pact/CI execution logs | `tenant_id` + PostgreSQL RLS |
| **PostgreSQL 16** | `ai_orchestration` + `pgvector` | `ai-orchestrator-service` | Agent runs, tool traces, chat history, vector embeddings | `tenant_id` + RLS + vector pre-filter |
| **Neo4j 5.x / AuraDB** | Graph Database | `dependency-graph-service` | Organizations, Repos, Services, APIs, Endpoints, Static & Runtime Edges | Mandatory `tenant_id` node property & indexed filter |
| **Redis 7.x** | Key prefixes | `api-gateway`, `api-registry-service`, `dependency-graph-service`, `ai-orchestrator-service` | Rate limits, hot OpenAPI specs, cached subgraphs, AI scratchpad | Key prefix `tp:{tenant_id}:...` |

> **Strict Rule:** Services MUST NOT perform cross-schema SQL joins or read another service's PostgreSQL tables directly. Cross-domain references store immutable UUIDs (`service_id`, `api_version_id`, `repository_id`) and synchronize via Pub/Sub events or read-only REST APIs.

---

## 2. PostgreSQL Entity-Relationship Diagram (Core Domains)

```mermaid
erDiagram
    TENANTS ||--o{ TEAMS : owns
    TENANTS ||--o{ REPOSITORIES : connects
    TENANTS ||--o{ SERVICES : contains
    TENANTS ||--o{ APPROVAL_REQUESTS : governs
    TENANTS ||--o{ AUDIT_LOGS : records

    TEAMS ||--o{ SERVICES : owns
    REPOSITORIES ||--o{ SCAN_JOBS : executes
    REPOSITORIES ||--o{ SERVICES : hosts

    SERVICES ||--o{ APIS : exposes
    APIS ||--o{ API_VERSIONS : versions
    API_VERSIONS ||--o{ ENDPOINTS : defines
    API_VERSIONS ||--o{ CONTRACT_DIFFS : compares
    API_VERSIONS ||--o{ COMPATIBILITY_ASSESSMENTS : evaluates

    COMPATIBILITY_ASSESSMENTS ||--o{ COMPATIBILITY_FINDINGS : produces
    COMPATIBILITY_ASSESSMENTS ||--o{ RELEASE_ASSESSMENTS : informs

    RELEASE_ASSESSMENTS ||--o{ RISK_FACTORS : breaks_down
    RELEASE_ASSESSMENTS ||--o{ GENERATED_TESTS : recommends
    RELEASE_ASSESSMENTS ||--o{ APPROVAL_REQUESTS : triggers
    APPROVAL_REQUESTS ||--o{ APPROVAL_DECISIONS : logs

    API_VERSIONS ||--o{ KNOWLEDGE_EMBEDDINGS : indexes
```

---

## 3. PostgreSQL Table Definitions (Key Tables & Schemas)

Every table includes `id UUID PRIMARY KEY`, `tenant_id UUID NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`, and `updated_at TIMESTAMPTZ`.

### 3.1 `platform` Schema (`platform-core-service`)
- **`platform.tenants`**: `id (PK)`, `slug (UNIQUE)`, `name`, `plan_tier` (`MVP_PRO`, `ENTERPRISE`), `status`, `kms_key_ref`, `retention_days INT`.
- **`platform.teams`**: `id (PK)`, `tenant_id`, `name`, `keycloak_group_id`, `slack_channel`, `escalation_email`.
- **`platform.approval_requests`**: `id (PK)`, `tenant_id`, `release_assessment_id`, `workflow_execution_id`, `required_approvers_json JSONB`, `status` (`PENDING`, `APPROVED`, `REJECTED`, `EXPIRED`), `expires_at`.
- **`platform.approval_decisions`**: `id (PK)`, `tenant_id`, `approval_request_id (FK)`, `approver_user_id`, `decision` (`APPROVE`, `REJECT`), `justification TEXT`, `decided_at`.
- **`platform.audit_logs`** (append-only partitioned monthly): `id (PK)`, `tenant_id`, `actor_id`, `actor_type` (`HUMAN`, `SERVICE`, `AGENT`), `action`, `resource_type`, `resource_id`, `outcome`, `correlation_id`, `metadata JSONB`, `recorded_at`.

### 3.2 `registry` & `compatibility` Schemas (`api-registry-service`)
- **`registry.services`**: `id (PK)`, `tenant_id`, `owner_team_id`, `repository_id`, `slug`, `name`, `criticality_tier` (`TIER_1`..`TIER_3`), `primary_language`, `UNIQUE(tenant_id, slug)`.
- **`registry.apis`**: `id (PK)`, `tenant_id`, `service_id (FK)`, `slug`, `title`, `protocol` (`REST`, `EVENT`), `lifecycle_status` (`DRAFT`, `ACTIVE`, `DEPRECATED`, `SUNSET`, `RETIRED`), `base_path`, `UNIQUE(tenant_id, service_id, slug)`.
- **`registry.api_versions`**: `id (PK)`, `tenant_id`, `api_id (FK)`, `version_label`, `git_commit_sha`, `git_branch`, `spec_source` (`EXTRACTED_AST`, `REPO_OPENAPI`, `MANUAL_UPLOAD`), `raw_spec_json JSONB`, `canonical_ir_json JSONB`, `spec_sha256 CHAR(64)`, `drift_status` (`IN_SYNC`, `DRIFT_DETECTED`, `UNKNOWN`).
- **`registry.endpoints`**: `id (PK)`, `tenant_id`, `api_version_id (FK)`, `http_method`, `path_template`, `operation_id`, `auth_schemes JSONB`, `is_deprecated BOOLEAN`.
- **`compatibility.contract_diffs`**: `id (PK)`, `tenant_id`, `base_version_id (FK)`, `target_version_id (FK)`, `diff_manifest_json JSONB`, `total_changes INT`, `breaking_changes INT`.
- **`compatibility.compatibility_assessments`**: `id (PK)`, `tenant_id`, `diff_id (FK)`, `pr_number`, `overall_severity` (`NON_BREAKING`, `POTENTIALLY_BREAKING`, `BREAKING`, `CRITICAL`), `deterministic_status`, `semantic_status` (`PENDING`, `COMPLETED`, `SKIPPED`, `FAILED`).
- **`compatibility.compatibility_findings`**: `id (PK)`, `tenant_id`, `assessment_id (FK)`, `rule_id`, `finding_origin` (`DETERMINISTIC_RULE`, `AI_SEMANTIC`), `severity`, `json_pointer`, `summary`, `evidence_refs JSONB`, `confidence_score NUMERIC(3,2)`.

### 3.3 `code_intel` Schema (`code-intelligence-service`)
- **`code_intel.scm_connections`**: `id (PK)`, `tenant_id`, `provider` (`GITHUB`, `GITLAB`, `BITBUCKET`), `installation_id`, `org_login`, `webhook_secret_ref`.
- **`code_intel.repositories`**: `id (PK)`, `tenant_id`, `connection_id (FK)`, `external_repo_id`, `full_name`, `default_branch`, `detected_languages JSONB`, `last_scanned_commit_sha`, `scan_status`.
- **`code_intel.scan_jobs`**: `id (PK)`, `tenant_id`, `repository_id (FK)`, `scan_type` (`FULL`, `INCREMENTAL_PUSH`, `INCREMENTAL_PR`), `base_sha`, `head_sha`, `pr_number`, `status` (`QUEUED`, `RUNNING`, `COMPLETED`, `PARTIAL_FAILURE`, `FAILED`), `files_parsed INT`, `duration_ms BIGINT`, `error_summary TEXT`.
- **`code_intel.scan_file_hashes`**: `id (PK)`, `tenant_id`, `repository_id (FK)`, `file_path`, `blob_sha`, `extracted_summary_hash`, `UNIQUE(tenant_id, repository_id, file_path)`.

### 3.4 `release` Schema (`release-governance-service`)
- **`release.release_assessments`**: `id (PK)`, `tenant_id`, `service_id`, `api_id`, `compatibility_assessment_id`, `git_commit_sha`, `pr_number`, `risk_score INT CHECK (risk_score BETWEEN 0 AND 100)`, `risk_level`, `affected_consumers_count INT`, `tier1_consumers_count INT`, `approval_required BOOLEAN`, `decision_status` (`OPEN`, `AWAITING_APPROVAL`, `APPROVED`, `REJECTED`).
- **`release.risk_factors`**: `id (PK)`, `tenant_id`, `release_assessment_id (FK)`, `factor_code`, `weight`, `raw_value`, `contribution_points`, `explanation`.
- **`release.generated_tests`**: `id (PK)`, `tenant_id`, `release_assessment_id (FK)`, `framework` (`PACT`, `REST_ASSURED`, `PYTEST`, `VITEST`), `target_consumer_service_id`, `test_artifact_text TEXT`, `priority_rank INT`, `review_status` (`GENERATED`, `APPROVED`, `REJECTED`).
- **`release.test_executions`**: `id (PK)`, `tenant_id`, `release_assessment_id (FK)`, `generated_test_id`, `ci_run_url`, `status` (`PASSED`, `FAILED`, `SKIPPED`), `executed_at`.

### 3.5 `ai_orchestration` Schema & `pgvector` (`ai-orchestrator-service`)
- **`ai_orchestration.agent_runs`**: `id (PK)`, `tenant_id`, `agent_name`, `trigger_type`, `actor_id`, `model_id`, `input_tokens INT`, `output_tokens INT`, `latency_ms INT`, `status`, `output_json JSONB`.
- **`ai_orchestration.agent_tool_calls`**: `id (PK)`, `tenant_id`, `agent_run_id (FK)`, `tool_name`, `args_sanitized JSONB`, `opa_decision`, `duration_ms INT`.
- **`ai_orchestration.knowledge_embeddings`**: `id (PK)`, `tenant_id`, `doc_type` (`ENDPOINT_SPEC`, `COMPAT_FINDING`, `CODE_SUMMARY`, `MIGRATION_GUIDE`), `source_entity_id UUID`, `service_id UUID`, `chunk_text TEXT`, `metadata JSONB`, `embedding VECTOR(768)`, `content_hash CHAR(64)`.

### 3.6 Shared Transactional Outbox Pattern (Every Service Schema)
Each service schema contains `<schema>.outbox_events`:
- `id UUID PK`, `tenant_id UUID`, `aggregate_type`, `aggregate_id`, `event_type`, `payload JSONB`, `correlation_id`, `published_at TIMESTAMPTZ NULL`, `retry_count INT DEFAULT 0`.

---

## 4. Indexing, Tenant Isolation & Migration Strategy

### 4.1 Indexing Strategy
- **Composite Tenant Prefix:** All B-tree indexes lead with `tenant_id` (e.g., `CREATE INDEX idx_apis_tenant_service ON registry.apis(tenant_id, service_id);`) so tenant-scoped queries never scan cross-tenant rows.
- **JSONB Indexes:** Selective GIN indexes only on queried paths (`compatibility_findings.evidence_refs` or `metadata` when filtered), avoiding over-indexing large `raw_spec_json` blobs.
- **pgvector Index:** `HNSW` index on `knowledge_embeddings.embedding` (`vector_cosine_ops`, `m = 16, ef_construction = 64`), combined with B-tree index on `(tenant_id, doc_type, service_id)`.

### 4.2 PostgreSQL Row-Level Security (RLS), Pool Safety & Background Jobs
Defense-in-depth beyond application `WHERE tenant_id = ?`:
```sql
ALTER TABLE registry.apis ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.apis FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_apis ON registry.apis
  USING (tenant_id = NULLIF(current_setting('app.current_tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant_id', true), '')::uuid);
```

- **Safe Connection-Pool Tenant-Context Handling:**
  - Never use session-level `SET app.current_tenant_id` without cleanup, as HikariCP/PgBouncer connection reuse would leak tenant state across requests.
  - **Mandatory Rule:** Tenant context MUST be applied via **transaction-scoped** `SELECT set_config('app.current_tenant_id', :tenantId, true)` (`is_local = true`) inside an active ACID transaction boundary (`@Transactional`), AND connection pool checkout/return hooks must execute `RESET app.current_tenant_id` as a safety net.
  - Queries executed with unset/empty `app.current_tenant_id` evaluate `NULLIF(..., '')::uuid` to `NULL`, returning **zero rows** (fail-closed) unless executing under an explicit system-bootstrap migration role.
- **Background-Job Tenant Isolation:**
  - Every Pub/Sub message, transactional outbox entry, scheduled reconciliation task, and scan job carries an explicit `tenantId`.
  - Background workers MUST iterate per tenant, validate `tenantId != null`, bind `TenantContext` + PostgreSQL transaction-local `app.current_tenant_id` for that single tenant's unit of work, and clear `TenantContext` in a `finally` block before processing the next message.
- **Automated RLS & Isolation Tests:**
  - CI runs Testcontainers PostgreSQL integration tests verifying: (a) Tenant A cannot read/update/delete Tenant B rows, (b) unset tenant context returns 0 rows (fail-closed), and (c) sequential pooled queries on a single HikariCP connection (`poolSize=1`) for Tenant A followed by Tenant B never leak Tenant A rows.

### 4.3 Flyway Migrations & Data Retention
- **Flyway:** Each Java service manages its own schema via `flyway_schema_history` inside its schema (`flyway.schemas=registry,compatibility`). `ai-orchestrator-service` uses Alembic (or Flyway SQL scripts executed by CI/migration job) scoped strictly to `ai_orchestration`.
- **Retention:**
  - `audit_logs`: Monthly range partitions; exported to BigQuery/GCS after 90 days in hot Postgres; retained 7 years in cold archive.
  - `scan_jobs` / intermediate diffs: Pruned after 90 days (latest default-branch & tagged release snapshots retained indefinitely).

---

## 5. Neo4j Graph Architecture (`dependency-graph-service`)

### 5.1 Node Labels & Properties
- `:Organization {tenant_id, org_id, name}`
- `:Repository {tenant_id, repo_id, full_name, provider}`
- `:Service {tenant_id, service_id, slug, tier, primary_language}`
- `:Api {tenant_id, api_id, slug, lifecycle_status}`
- `:ApiVersion {tenant_id, version_id, version_label, commit_sha}`
- `:Endpoint {tenant_id, endpoint_id, http_method, path_template, normalized_route}`
- `:CodeReference {tenant_id, ref_id, file_path, line_number, symbol_name, client_library}`
- `:RuntimeObservation {tenant_id, obs_id, source, window_start, window_end, rpm, error_rate}`

### 5.2 Relationship Types
```mermaid
flowchart LR
    Org[":Organization"] -->|OWNS_REPO| Repo[":Repository"]
    Org -->|OWNS_SERVICE| Svc[":Service"]
    Repo -->|IMPLEMENTS| Svc
    Svc -->|EXPOSES| Api[":Api"]
    Api -->|HAS_VERSION| Ver[":ApiVersion"]
    Ver -->|DEFINES| Ep[":Endpoint"]
    Svc -->|CONSUMES_STATIC {confidence, evidence_count}| Ep
    Svc -->|CALLS_AT_RUNTIME {rpm, p95_ms, last_seen}| Ep
    Svc -->|HAS_CODE_REF| CodeRef[":CodeReference"]
    CodeRef -->|TARGETS_ENDPOINT| Ep
    Svc -->|OBSERVED_IN| RtObs[":RuntimeObservation"]
    RtObs -->|INVOKED_ENDPOINT| Ep
```

### 5.3 Neo4j Constraints & Indexes
```cypher
CREATE CONSTRAINT tenant_service_unique IF NOT EXISTS
FOR (s:Service) REQUIRE (s.tenant_id, s.service_id) IS UNIQUE;

CREATE CONSTRAINT tenant_endpoint_unique IF NOT EXISTS
FOR (e:Endpoint) REQUIRE (e.tenant_id, e.endpoint_id) IS UNIQUE;

CREATE INDEX endpoint_route_idx IF NOT EXISTS
FOR (e:Endpoint) ON (e.tenant_id, e.http_method, e.normalized_route);
```

### 5.4 Representative Cypher Queries for Impact Analysis

**Query 1: Direct & Transitive Downstream Blast Radius (Static + Runtime Separated)**
```cypher
MATCH (target:Endpoint {tenant_id: $tenantId, endpoint_id: $endpointId})
OPTIONAL MATCH (directConsumer:Service {tenant_id: $tenantId})-[rel:CONSUMES_STATIC|CALLS_AT_RUNTIME]->(target)
WITH target, directConsumer, type(rel) AS edgeType, properties(rel) AS edgeProps
WHERE directConsumer IS NOT NULL
OPTIONAL MATCH downstreamPath = (directConsumer)<-[:CONSUMES_STATIC|CALLS_AT_RUNTIME*1..3]-(transitiveConsumer:Service {tenant_id: $tenantId})
RETURN
  directConsumer.service_id AS direct_service_id,
  directConsumer.slug AS direct_service_slug,
  directConsumer.tier AS direct_service_tier,
  edgeType,
  edgeProps,
  [n IN nodes(downstreamPath) | n.slug] AS transitive_chain
ORDER BY directConsumer.tier ASC, edgeType DESC;
```

**Query 2: Code-Level Evidence Lookup for a Static Dependency**
```cypher
MATCH (consumer:Service {tenant_id: $tenantId, service_id: $consumerId})-[:HAS_CODE_REF]->(ref:CodeReference {tenant_id: $tenantId})-[:TARGETS_ENDPOINT]->(ep:Endpoint {tenant_id: $tenantId, endpoint_id: $endpointId})
RETURN ref.file_path, ref.line_number, ref.symbol_name, ref.client_library
LIMIT 50;
```

---

## 6. `pgvector` Semantic Retrieval Design

- **Indexed Content:** Endpoint summaries (method + path + parameters + response schema summary + Javadoc/docstring), compatibility findings, historical migration notes, and approved runbooks. Raw whole-file source code is **NOT** blindly embedded to limit noise and leakage.
- **Embedding Generation:** When `ApiDiscovered` or `ApiContractChanged` fires, `ai-orchestrator-service` builds a deterministic text card, checks `content_hash` to skip unchanged specs, and calls Vertex AI `text-embedding-004` (`768` dimensions).
- **Pre-Filtered Hybrid Search:**
```sql
SELECT id, doc_type, source_entity_id, chunk_text, metadata,
       1 - (embedding <=> $1::vector) AS cosine_similarity
FROM ai_orchestration.knowledge_embeddings
WHERE tenant_id = $2
  AND ($3::text IS NULL OR doc_type = $3)
  AND ($4::uuid IS NULL OR service_id = $4)
ORDER BY embedding <=> $1::vector
LIMIT 12;
```
PostgreSQL 16 + `pgvector` 0.7+ iterative/HNSW scan ensures tenant pre-filtering executes safely without returning cross-tenant vectors.

---

## 7. Redis Caching & Invalidation Strategy

| Key Pattern | TTL | Owner | Invalidation Trigger |
| :--- | :--- | :--- | :--- |
| `tp:{tid}:rl:{actor}:{window}` | `60 s` | `api-gateway` | Sliding/token expiration |
| `tp:{tid}:spec:{apiVersionId}` | `24 h` | `api-registry-service` | Immutable version; never mutated (evict LRU) |
| `tp:{tid}:graph:svc:{serviceId}:d{depth}:v{graphEpoch}` | `15 m` | `dependency-graph-service` | Increment `tp:{tid}:graph:epoch` on `DependencyGraphUpdated` |
| `tp:{tid}:opa:decision:{hash}` | `30 s` | Domain services | Short TTL; immediately bypassed on role/approval mutations |
| `tp:{tid}:ai:chat:{sessionId}` | `2 h` | `ai-orchestrator-service` | Sliding TTL; persisted summary in PostgreSQL |
