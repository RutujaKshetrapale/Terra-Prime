# TERRA PRIME — Product Requirements Document (PRD)

> **Scope:** Enterprise SaaS Requirements across MVP, Post-MVP, and Mature Enterprise Phases
> **Cross-References:** [00-product-vision.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/00-product-vision.md) | [02-functional-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/02-functional-requirements.md) | [16-implementation-roadmap.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/16-implementation-roadmap.md)

---

## 1. Release Tier Definitions

To avoid monolithic overbuilding while preserving enterprise-grade foundations, requirements are categorized into three release tiers:

| Tier | Target Audience | Core Objective |
| :--- | :--- | :--- |
| **MVP (Stages 1–8 + Core 10)** | Design partners & initial engineering orgs (10–50 microservices, GitHub-first) | Multi-tenant Auth/RBAC, API Registry, GitHub App discovery (Java/Python/TS), OpenAPI 3.1 contract diff, static Neo4j dependency graph, deterministic compatibility engine, basic release risk & human approval gate |
| **Post-MVP (Stages 9–11)** | Scaling engineering teams (50–300+ microservices) | AI Test Factory (Pact + regression generation), AI Semantic Compatibility Agent, Runtime dependency ingestion (OTel/gateway), Release Risk historical signals, AI Engineering Command Center, BigQuery analytics |
| **Enterprise Scale (Stage 12+)** | Large regulated enterprises (300–2000+ services) | GitLab & Bitbucket connectors, Apigee/Kong gateway ingestion adapters, custom OPA policy marketplace, automated OpenRewrite migration PR drafts (human-approved), Looker Studio executive packs, multi-region HA |

---

## 2. Module-by-Module Product Requirements

### Module 1 — API Registry
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-REG-01 | Maintain centralized tenant-isolated catalog of Services, APIs, Endpoints, and Versions | MVP | P0 |
| PRD-REG-02 | Track ownership (Team, Primary Owner, Slack/Email contacts) and Service Tier (`tier-1` critical to `tier-3`) | MVP | P0 |
| PRD-REG-03 | Manage API lifecycle states (`draft`, `active`, `deprecated`, `sunset`, `retired`) with transition timestamps | MVP | P0 |
| PRD-REG-04 | Store immutable OpenAPI 3.1 specification snapshots (and canonicalized JSON IR) per version/commit | MVP | P0 |
| PRD-REG-05 | Track API operational/health metadata (spec drift status, compatibility health, last verified timestamp) | MVP | P1 |
| PRD-REG-06 | Support manual spec upload/registration alongside automated repository-discovered sync | MVP | P1 |

### Module 2 — API Discovery
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-DSC-01 | Connect GitHub organizations/repositories via GitHub App installation & OAuth verification | MVP | P0 |
| PRD-DSC-02 | Perform full initial repository scans and incremental commit/PR-diff scans | MVP | P0 |
| PRD-DSC-03 | Detect languages and frameworks: Java (Spring MVC/WebFlux/JAX-RS), Python (FastAPI/Flask/Django REST), TypeScript (Express/NestJS/Fastify) | MVP | P0 |
| PRD-DSC-04 | Extract endpoints, schemas, auth annotations, and existing OpenAPI files from source repositories | MVP | P0 |
| PRD-DSC-05 | Synchronize discovered APIs into API Registry while preserving manual ownership/tier overrides | MVP | P1 |
| PRD-DSC-06 | Support GitLab and Bitbucket via pluggable Source Control Connector abstraction | Enterprise | P2 |

### Module 3 — Contract Intelligence
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-CNT-01 | Parse and validate OpenAPI 3.0.x and 3.1.0 documents into a canonical OpenAPI 3.1 internal model | MVP | P0 |
| PRD-CNT-02 | Compute deterministic structural diffs between any two contract versions (commit vs main, v1 vs v2) | MVP | P0 |
| PRD-CNT-03 | Classify changes across endpoints, methods, query/path/header params, request/response bodies, enums, nullability, and security schemes | MVP | P0 |
| PRD-CNT-04 | Detect spec-to-code drift (endpoints in code missing from OpenAPI spec or vice versa) | MVP | P1 |
| PRD-CNT-05 | Track deprecation markers, sunset headers/dates, and contract lineage timeline | MVP | P1 |

### Module 4 — Dependency Intelligence
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-DEP-01 | Model Organizations, Repositories, Services, APIs, Versions, Endpoints, and CodeReferences in Neo4j | MVP | P0 |
| PRD-DEP-02 | Detect static cross-repo consumer call sites (HTTP clients, generated SDKs, URL/path literals, OpenAPI client annotations) | MVP | P0 |
| PRD-DEP-03 | Visually distinguish `STATIC_INFERRED` edges from `RUNTIME_OBSERVED` edges with confidence scores | MVP | P0 |
| PRD-DEP-04 | Compute transitive downstream blast radius (N-hop consumer traversal) for any endpoint/API | MVP | P0 |
| PRD-DEP-05 | Ingest runtime dependency telemetry (OpenTelemetry service/span exports, gateway access summaries) | Post-MVP | P1 |
| PRD-DEP-06 | Ingest external catalog/gateway metadata from Apigee/Kong as enrichment sources | Enterprise | P2 |

### Module 5 — Compatibility Engine
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-CMP-01 | Evaluate deterministic backward-compatibility rules (and forward-compatibility where configured) | MVP | P0 |
| PRD-CMP-02 | Produce deterministic severity classifications (`NON_BREAKING`, `POTENTIALLY_BREAKING`, `BREAKING`, `CRITICAL`) | MVP | P0 |
| PRD-CMP-03 | Map compatibility violations directly to affected downstream consumers from Dependency Intelligence | MVP | P0 |
| PRD-CMP-04 | Detect potential semantic incompatibilities (unit changes, business rule shifts, precision loss, undocumented behavior) using AST diff + docs + AI | Post-MVP | P1 |
| PRD-CMP-05 | Require explicit evidence pointers and calibrated confidence (`0.0–1.0` / Low-Med-High) for all semantic findings | Post-MVP | P0 |

### Module 6 — AI Test Factory
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-TST-01 | Track consumer-driven Pact contracts and test execution history per API version | Post-MVP | P1 |
| PRD-TST-02 | Generate prioritized contract and regression test drafts (Pact, REST Assured/JUnit 5, Pytest, Vitest) from diffs and affected consumers | Post-MVP | P1 |
| PRD-TST-03 | Enforce human/CI review state (`GENERATED`, `REVIEWED`, `APPROVED`, `REJECTED`) before treating generated tests as passing gates | Post-MVP | P0 |
| PRD-TST-04 | Report test execution results back to Release Risk Intelligence | Post-MVP | P1 |

### Module 7 — Release Risk Intelligence
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-RSK-01 | Compute explainable Release Risk Score (0–100) with itemized factor breakdown | MVP (deterministic) / Post-MVP (historical) | P0 |
| PRD-RSK-02 | Combine compatibility severity, downstream consumer count/tier, spec drift, and test verification status | MVP | P0 |
| PRD-RSK-03 | Incorporate historical failure/incident signals for the service/endpoint | Post-MVP | P1 |
| PRD-RSK-04 | Route changes exceeding tenant risk thresholds through OPA-evaluated human approval workflows | MVP | P0 |
| PRD-RSK-05 | Maintain immutable audit records of risk reports, policy evaluations, approver identities, and rationale | MVP | P0 |
| PRD-RSK-06 | Enforce hard invariant: TERRA PRIME never auto-approves or triggers production deployment autonomously | MVP | P0 |

### Module 8 — AI Engineering Command Center
| ID | Requirement | Tier | Priority |
| :--- | :--- | :--- | :--- |
| PRD-CMD-01 | Provide natural-language engineering Q&A grounded via pgvector + Neo4j + Registry tools | Post-MVP | P1 |
| PRD-CMD-02 | Generate explainable impact summaries and consumer-specific migration recommendations (including OpenRewrite recipe suggestions for Java) | Post-MVP | P1 |
| PRD-CMD-03 | Enforce tenant/RBAC/ABAC authorization on every tool call made by AI agents | Post-MVP | P0 |
| PRD-CMD-04 | Provide executive engineering readiness & API health summaries | Post-MVP | P2 |

---

## 3. Explicit Assumptions & Constraints

1. **GitHub First:** MVP targets GitHub Cloud / GitHub Enterprise Server via GitHub Apps. GitLab/Bitbucket share the `SourceControlConnector` SPI designed in MVP but implemented later.
2. **Languages:** MVP static analysis supports Java 21/17+, Python 3.10+, and TypeScript 5+. Other languages (Go, C#, Rust) can still register OpenAPI specs manually or via CI upload in MVP.
3. **Runtime Telemetry Opt-In:** Enterprises may not grant production trace access on day one; therefore, the platform must deliver full value with static + OpenAPI analysis in MVP and layer runtime telemetry as an optional confidence-booster in Post-MVP.
4. **No Production Write Access:** GitHub App permissions in MVP are read-only for repository contents/metadata plus pull-request status checks/comments. Creating automated migration PRs (Enterprise tier) requires explicit separate opt-in scope and human merge.
