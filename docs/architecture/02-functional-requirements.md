# TERRA PRIME — Functional Requirements Specification

> **Purpose:** Detailed verifiable functional behaviors mapped to platform modules and services.
> **Cross-References:** [01-product-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/01-product-requirements.md) | [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [07-api-and-event-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/07-api-and-event-architecture.md)

---

## 1. Tenant, Identity & Governance (`platform-core-service`)

- **FR-IAM-01 (Tenant Onboarding):** System administrators can provision isolated tenants (`tenant_id`, slug, plan tier, encryption key reference, data retention policy).
- **FR-IAM-02 (OIDC Federation):** Users authenticate via Keycloak (supporting enterprise SSO via SAML 2.0 / OIDC) receiving signed JWTs containing `sub`, `tenant_id`, `roles`, and `groups`.
- **FR-IAM-03 (RBAC + ABAC Evaluation):** Every protected action evaluates Role-Based Access Control (`ORG_ADMIN`, `PLATFORM_ARCHITECT`, `API_OWNER`, `ENGINEER`, `RELEASE_APPROVER`, `SECURITY_AUDITOR`, `VIEWER`) plus Attribute-Based Access Control via Open Policy Agent (`tenant_id`, `service_tier`, `repo_visibility`, `risk_level`, `environment`).
- **FR-IAM-04 (Audit Logging):** Every mutating API call, policy decision, approval action, and AI agent tool invocation writes an append-only audit event (`actor`, `tenant_id`, `action`, `resource`, `decision`, `correlation_id`, `timestamp`).

## 2. API Registry & Contract Intelligence (`api-registry-service`)

- **FR-REG-01 (Service & API Registration):** Engineers or automated discovery pipelines can register services and APIs with unique `(tenant_id, service_slug, api_slug)` identifiers, team ownership, criticality tier (`TIER_1`..`TIER_3`), and lifecycle status.
- **FR-REG-02 (Immutable Contract Versions):** Each API version stores the raw specification (JSON/YAML), a canonicalized OpenAPI 3.1 Intermediate Representation (IR), SHA-256 content hash, source commit SHA, and version tag. Duplicate hashes for the same branch/commit are idempotently deduplicated.
- **FR-REG-03 (Canonical Normalization):** OpenAPI 3.0.x specifications (e.g., `nullable: true`, `definitions` / `components`, Swagger 2.0 reject/convert warnings) are deterministically normalized into OpenAPI 3.1 IR before comparison.
- **FR-REG-04 (Deterministic Structural Diff):** Given `(base_version_id, target_version_id)` or `(base_commit_spec, pr_head_spec)`, the engine outputs a deterministic JSON Diff Manifest enumerating:
  - Added / removed / renamed paths and HTTP methods
  - Added / removed / modified query, path, header, cookie parameters
  - Request and response schema modifications (type widening/narrowing, format changes, `required` additions/removals, enum additions/removals, `nullable`/type array changes, `min`/`max`/`pattern` constraint tightening/loosening)
  - Security scheme changes and HTTP status code changes
  - `deprecated: true` additions/removals
- **FR-REG-05 (Spec-to-Code Drift Detection):** When a repository has both a committed OpenAPI file and AST-extracted endpoints, the service flags discrepancies (undocumented endpoints, missing response fields, mismatched HTTP methods).

## 3. Repository Integration & Code Intelligence (`code-intelligence-service`)

- **FR-CODE-01 (GitHub App Installation & Verification):** Tenants install the TERRA PRIME GitHub App. Webhook endpoints validate `X-Hub-Signature-256` using tenant-scoped webhook secrets stored in Secret Manager before parsing payloads.
- **FR-CODE-02 (Full & Incremental Scanning):**
  - Initial connection triggers a **Full Repository Scan** on the default branch.
  - Push and Pull Request (`opened`, `synchronize`, `reopened`) webhooks trigger **Incremental Scans** scoped to changed files plus transitively impacted DTO/client files.
- **FR-CODE-03 (Language & Framework Detection):** Identifies Java (Spring `@RestController`, `@RequestMapping`, JAX-RS), Python (FastAPI `@app.get`/`APIRouter`, Flask Blueprints, DRF ViewSets), and TypeScript (NestJS `@Controller`, Express/Fastify routers).
- **FR-CODE-04 (AST-Based API & Client Extraction):**
  - Parses source files via Tree-sitter + language-specific analyzers (JavaParser/OpenRewrite, Python `ast`/LibCST, TypeScript Compiler API) inside isolated sandboxed workers.
  - Extracts producer endpoints + DTO schemas AND consumer call sites (RestTemplate/WebClient/Feign, `httpx`/`requests`/`aiohttp`, `fetch`/`axios`/generated OpenAPI clients).
- **FR-CODE-05 (Large Repository Protection):** Enforces configurable file size limits, ignore patterns (`.terraignore`, `node_modules`, `target`, `dist`), shallow git clone (`depth=1` or merge-base diff), and scan timeouts with partial-failure reporting.

## 4. Dependency Intelligence (`dependency-graph-service`)

- **FR-DEP-01 (Graph Projection):** Maintains Neo4j nodes and relationships for `Organization`, `Repository`, `Service`, `Api`, `ApiVersion`, `Endpoint`, `CodeReference`, and `RuntimeObservation`.
- **FR-DEP-02 (Static vs Runtime Separation):** Static edges are tagged `discovery_source: "STATIC_CODE"` with static confidence (`LOW` / `MEDIUM` / `HIGH` based on literal URL match vs variable interpolation); runtime edges are tagged `discovery_source: "RUNTIME_TELEMETRY"` with `last_observed_at`, `request_rate`, and `error_rate`.
- **FR-DEP-03 (Blast Radius Traversal):** Given a set of changed endpoints, computes direct (1-hop) and transitive (N-hop, cycle-safe) affected consumer services, repositories, and owning teams within `< 500ms` p95 for graphs up to 50,000 nodes.
- **FR-DEP-04 (Runtime Telemetry Ingestion — Post-MVP):** Accepts OpenTelemetry span batches or gateway traffic summaries via authenticated API/Pub/Sub, correlates HTTP target routes to registered `Endpoint` nodes, and upserts `RUNTIME_OBSERVED` relationships.

## 5. Compatibility Engine (`api-registry-service` + `ai-orchestrator-service`)

- **FR-CMP-01 (Deterministic Compatibility Rules):** Applies a versioned rule catalog (e.g., `CMP-REQ-001` added required request field = `BREAKING`; `CMP-RES-004` removed response field = `BREAKING`; `CMP-RES-009` added optional response field = `NON_BREAKING`; `CMP-ENUM-002` added response enum value = `POTENTIALLY_BREAKING` depending on strict client mode).
- **FR-CMP-02 (Context-Aware Impact Weighting):** Cross-references violated rules against Dependency Intelligence consumer counts: a breaking change on an endpoint with 0 observed/static consumers is flagged differently from one consumed by 14 Tier-1 services.
- **FR-CMP-03 (Semantic Compatibility Analysis — Post-MVP):** For modified endpoints, the Semantic Compatibility Agent inspects code diffs, docstrings/Javadocs, validation annotations, and past contract versions to flag non-structural risks (e.g., currency unit shift, timezone assumption change, semantic status redefinition). Every semantic finding MUST include:
  - `finding_summary`
  - `evidence_refs[]` (file path, line range, symbol, quote)
  - `confidence_score` (`0.0–1.0`) and `confidence_band` (`LOW`, `MEDIUM`, `HIGH`)
  - `verification_status: "REQUIRES_HUMAN_VERIFICATION"`

## 6. AI Test Factory (`release-governance-service` + `ai-orchestrator-service`)

- **FR-TST-01 (Contract & Regression Test Synthesis — Post-MVP):** Generates runnable test artifacts (Pact consumer/provider contract JSON + JUnit 5/REST Assured, Pytest, or Vitest skeletons) grounded in the actual diff and consumer usage patterns.
- **FR-TST-02 (Prioritization):** Ranks generated test scenarios by `(consumer_tier * traffic_or_static_confidence * change_severity)`.
- **FR-TST-03 (Review & Execution Tracking):** Engineers review, edit, approve, or reject generated tests. CI pipelines report execution outcomes via REST API (`/api/v1/test-executions`), updating the release assessment's verification status.

## 7. Release Risk Intelligence & Approval Workflows (`release-governance-service` + `platform-core-service`)

- **FR-RSK-01 (Deterministic Risk Calculation):** Computes a weighted `risk_score` (0–100) and `risk_level` (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`) from deterministic inputs:
  - Max deterministic compatibility severity
  - Count and tier of affected downstream consumers
  - Spec-to-code drift presence
  - Test verification status (Pact/regression pass/fail/missing)
  - Historical failure signal weight (Post-MVP)
- **FR-RSK-02 (Policy-Driven Approval Routing):** Evaluates OPA release policies. When approval is required (e.g., `risk_score >= 60` or `affected_tier1_consumers > 0`), creates an `ApprovalRequest` orchestrated via Google Cloud Workflows, notifies designated approvers (API owner, consumer leads, release manager), and reports `pending` check status to GitHub PR.
- **FR-RSK-03 (Explicit Human Decision):** Approvers review the compatibility report, blast radius, and semantic warnings in the UI, and submit `APPROVE` (with mandatory justification for high-risk overrides) or `REJECT`. Decision updates GitHub PR check status and writes an immutable audit entry.

## 8. AI Engineering Command Center (`ai-orchestrator-service`)

- **FR-CMD-01 (Natural-Language Investigation):** Engineers ask questions such as *"What breaks if we remove `payment.legacyStatus`?"* or *"How should `checkout-bff` migrate off `/v1/payments/authorize`?"*.
- **FR-CMD-02 (Multi-Agent Tool Grounding):** The Engineering Assistant Agent delegates to specialized read-only tools (Registry lookup, Neo4j impact query, pgvector semantic search, Compatibility report reader) strictly scoped to the caller's `tenant_id` and ABAC permissions.
- **FR-CMD-03 (Migration Recommendations):** Produces phased migration playbooks (expand-and-contract steps, deprecation timeline, consumer checklist, and Java OpenRewrite recipe hints where applicable) with citations to real endpoints and repositories.
