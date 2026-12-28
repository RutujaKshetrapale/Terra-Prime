# TERRA PRIME — System Architecture

> **Purpose:** High-level logical & runtime architecture, module-to-service mapping, technology stack alignment, and flagged architectural tensions.
> **Cross-References:** [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [06-database-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/06-database-architecture.md) | [17-architecture-decisions.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/17-architecture-decisions.md)

---

## 1. Architectural Strategy: Modular Services Over Microservice Sprawl

Although TERRA PRIME has **8 logical product modules** and **14 candidate capabilities**, deploying 14 separate microservices in Stage 1–8 would introduce excessive operational overhead, distributed consistency bugs, and network latency without scaling benefit.

Instead, TERRA PRIME adopts a **Domain-Consolidated Microservices Architecture** consisting of:
- **1 Frontend SPA** (`terra-prime-web`)
- **1 Edge Gateway** (`api-gateway`)
- **5 Core Java 21 / Spring Boot Domain Services** (`platform-core-service`, `api-registry-service`, `code-intelligence-service`, `dependency-graph-service`, `release-governance-service`)
- **1 Python 3.12+ / FastAPI AI Orchestrator** (`ai-orchestrator-service` using Google ADK + Vertex AI Gemini)
- **1 Isolated Sandboxed Parser Worker** (`polyglot-parser-worker` for untrusted Python/TypeScript/Semgrep/Tree-sitter static analysis)
- **1 Asynchronous Analytics Pipeline** (Pub/Sub → BigQuery sink for Looker Studio reporting)

Every domain service owns its dedicated PostgreSQL schema (or Neo4j graph) and communicates asynchronously via **Google Cloud Pub/Sub** using the **Transactional Outbox Pattern**. Synchronous HTTP calls between backend services are strictly minimized and reserved for low-latency read queries or Gateway routing.

---

## 2. System Context & Container Architecture Diagram

```mermaid
flowchart TB
    subgraph External["External Systems & Users"]
        User["Enterprise Engineers & Approvers"]
        GitHub["GitHub Cloud / GHES (GitHub App & Webhooks)"]
        CI["CI/CD Pipelines (Pact, REST Assured, OTel)"]
        SSO["Enterprise IdP (SAML / OIDC)"]
    end

    subgraph Edge["Edge & Identity Layer"]
        Web["Frontend SPA (React + TypeScript + Vite)"]
        GW["API Gateway (Spring Cloud Gateway)"]
        KC["Keycloak (OIDC / JWT)"]
        OPA["Open Policy Agent (RBAC/ABAC Engine)"]
    end

    subgraph CoreServices["Core Domain Services (Java 21 / Spring Boot)"]
        Platform["platform-core-service (Tenants, Approvals, Notifications, Audit)"]
        Registry["api-registry-service (Inventory, OpenAPI 3.1 Diff, Deterministic Compat)"]
        CodeIntel["code-intelligence-service (GitHub App, Webhooks, JavaParser/OpenRewrite)"]
        DepGraph["dependency-graph-service (Static + Runtime Dependency Projection)"]
        RelGov["release-governance-service (Test Registry, Pact, Release Risk Engine)"]
    end

    subgraph Workers["Isolated Execution & AI Layer"]
        Parser["polyglot-parser-worker (Ephemeral Sandbox: Tree-sitter, LibCST, TS API, Semgrep)"]
        AI["ai-orchestrator-service (Python 3.12 + FastAPI + Google ADK + Vertex AI Gemini)"]
    end

    subgraph Infra["Data, Messaging & Workflows"]
        PG[("PostgreSQL + pgvector (Schema-Isolated + RLS)")]
        Neo[("Neo4j AuraDB (Dependency Graph)")]
        Redis[("Redis (Cache & Rate Limits)")]
        PubSub["Google Cloud Pub/Sub"]
        WF["Google Cloud Workflows (Human Approval Orchestration)"]
        BQ[("BigQuery + Looker Studio")]
    end

    User --> Web
    Web --> GW
    User -.-> KC
    SSO -.-> KC
    GitHub -->|"Webhooks (HMAC)"| GW
    CI -->|"Test Results / OTel"| GW

    GW --> Platform
    GW --> Registry
    GW --> CodeIntel
    GW --> DepGraph
    GW --> RelGov
    GW --> AI
    GW -.-> Redis

    Platform -.-> OPA
    Registry -.-> OPA
    RelGov -.-> OPA
    AI -.-> OPA

    CodeIntel -->|"Ephemeral Job / gRPC-stdin"| Parser
    CodeIntel -.->|"Pull Repo Snapshot"| GitHub

    Platform --> PG
    Registry --> PG
    RelGov --> PG
    AI --> PG
    DepGraph --> Neo
    DepGraph --> PG
    AI -.-> Redis
    Registry -.-> Redis

    Platform <--> PubSub
    Registry <--> PubSub
    CodeIntel <--> PubSub
    DepGraph <--> PubSub
    RelGov <--> PubSub
    AI <--> PubSub

    RelGov --> WF
    WF --> Platform
    PubSub --> BQ
```

---

## 3. Product Module to Service Responsibility Matrix

| Product Module | Primary Owning Service | Supporting Service(s) | Primary Data Store | AI Role |
| :--- | :--- | :--- | :--- | :--- |
| **1. API Registry** | `api-registry-service` | `platform-core-service` (owners/tenants) | PostgreSQL (`registry` schema) | None (deterministic) |
| **2. API Discovery** | `code-intelligence-service` | `polyglot-parser-worker`, `api-registry-service` | PostgreSQL (`code_intel` schema) | None in extraction (deterministic AST) |
| **3. Contract Intelligence** | `api-registry-service` | `code-intelligence-service` | PostgreSQL (`registry` schema) | None in diffing (deterministic OpenAPI 3.1 IR) |
| **4. Dependency Intelligence** | `dependency-graph-service` | `code-intelligence-service` | Neo4j + PostgreSQL (`dependency` schema) | Optional query explanation in Command Center |
| **5. Compatibility Engine** | `api-registry-service` (Deterministic) | `ai-orchestrator-service` (Semantic) | PostgreSQL (`compatibility` schema) | Semantic interpretation w/ evidence & confidence |
| **6. AI Test Factory** | `release-governance-service` (Registry/Exec) | `ai-orchestrator-service` (Synthesis) | PostgreSQL (`release` schema) | Generates Pact & regression test drafts |
| **7. Release Risk Intelligence** | `release-governance-service` | `platform-core-service`, Cloud Workflows, `ai-orchestrator-service` | PostgreSQL (`release` & `platform` schemas) | Explains risk & migration plan; NEVER approves |
| **8. AI Engineering Command Center** | `ai-orchestrator-service` | All read APIs + `pgvector` + Neo4j | PostgreSQL (`ai_orchestration` + `pgvector`) | Multi-agent ADK investigation & summaries |
| **Cross-Cutting: Tenant/Auth/Audit** | `platform-core-service` | `api-gateway`, Keycloak, OPA | PostgreSQL (`platform` schema) | None |
| **Cross-Cutting: Analytics** | Pub/Sub → BigQuery Sink | Looker Studio | BigQuery | None |

---

## 4. Candidate Service Boundaries Evaluation (14 Responsibilities → 7 Runtime Services)

| Candidate Responsibility (PRD Sec 5) | Decision | Justification |
| :--- | :--- | :--- |
| 1. API Gateway | **Standalone (`api-gateway`)** | Single ingress, JWT verification, rate limiting, correlation IDs |
| 2. Identity & Access Integration | **Merged into `platform-core-service`** | Tightly coupled to tenant provisioning, RBAC mappings, and audit logs |
| 3. Tenant Management | **Merged into `platform-core-service`** | Shared transactional boundary with orgs, users, quotas |
| 4. API Registry | **Merged with Contract & Compat Core (`api-registry-service`)** | Specs, versions, diffs, and deterministic compatibility rules operate on the same immutable contract IR |
| 5. Repository Integration | **Merged with Code Intelligence (`code-intelligence-service`)** | GitHub App auth, webhook verification, snapshot fetch, and AST scan form one cohesive ingestion pipeline |
| 6. Code Intelligence | **Java orchestrator + `polyglot-parser-worker`** | Isolates untrusted repo parsing (Python LibCST, TS Compiler API, Semgrep) into sandboxed zero-egress containers |
| 7. Contract Analysis | **Inside `api-registry-service`** | Eliminates large OpenAPI payload serialization across two Java services |
| 8. Dependency Intelligence | **Standalone (`dependency-graph-service`)** | Owns Neo4j operational lifecycle, Cypher optimization, and runtime OTel span ingestion |
| 9. Compatibility Analysis | **Split cleanly: Deterministic in `api-registry-service`, Semantic AI in `ai-orchestrator-service`** | Enforces strict boundary between deterministic rules and LLM inference |
| 10. Test Generation | **Split cleanly: Tracking/Pact in `release-governance-service`, AI synthesis in `ai-orchestrator-service`** | Keeps Java test/release governance deterministic and Python ADK focused on generation |
| 11. Release Risk Analysis | **Standalone (`release-governance-service`)** | Owns risk scoring, test verification gating, and release assessment lifecycle |
| 12. AI Agent Orchestration | **Standalone (`ai-orchestrator-service`)** | Python 3.12+ / FastAPI / Google ADK / Vertex AI runtime stack |
| 13. Notification & Workflow Mgmt | **Merged into `platform-core-service` + Cloud Workflows** | Approvals, audit logs, and notifications share tenant/user/policy context |
| 14. Analytics & Reporting | **Async Pub/Sub → BigQuery Sink (MVP); optional query API (Post-MVP)** | No synchronous OLTP service required for BI dashboards |

---

## 5. Flagged Contradictions & Stack Tensions

Per Stage 0 governance rules, the following tensions in the confirmed technology stack are explicitly surfaced:

1. **Node.js Requirement Implied by TypeScript Compiler API:**
   - *Tension:* Confirmed backend runtime stacks are **Java 21** and **Python 3.12+**, yet Code Intelligence requires the **TypeScript Compiler API** (which runs on Node.js) and **Semgrep**.
   - *Resolution:* Package Node.js (headless `node` runtime solely for `typescript` AST extraction), Python `LibCST`, `tree-sitter`, and `semgrep` inside an isolated, non-HTTP `polyglot-parser-worker` container image invoked as an ephemeral sandboxed job by `code-intelligence-service`.
2. **Polyglot Persistence Operational Weight in MVP:**
   - *Tension:* Running Cloud SQL (PostgreSQL + pgvector), Neo4j AuraDB, Redis Memorystore, Keycloak, and BigQuery simultaneously raises baseline cloud cost and cognitive load in MVP.
   - *Resolution:* In MVP, use single-instance Cloud SQL (schema-per-service), Neo4j AuraDB Professional (smallest tier), Memorystore Basic, and defer BigQuery/Looker Studio dashboards to Post-MVP while still emitting structured events.
3. **OPA Policy Enforcement Placement (Gateway vs Domain Services):**
   - *Tension:* Gateway only holds JWT claims (`tenant_id`, `roles`), not domain attributes (`service_tier`, `risk_score`, `repo_visibility`).
   - *Resolution:* Gateway performs authentication + coarse RBAC + rate limiting; domain services invoke co-located OPA sidecars/libraries for fine-grained ABAC.
4. **OpenAPI 3.1 vs Legacy OpenAPI 3.0.x & Springdoc Defaults:**
   - *Tension:* Real-world enterprise repos predominantly contain OpenAPI 3.0.x specs (`nullable: true`, older Swagger annotations) rather than strict OpenAPI 3.1 (`JSON Schema 2020-12`).
   - *Resolution:* `api-registry-service` normalizes both 3.0.x and 3.1.0 documents into an internal canonical OpenAPI 3.1 IR prior to diffing.
5. **Pact (Consumer-Driven) vs OpenAPI (Provider-First):**
   - *Tension:* Pact verifies concrete consumer interaction expectations, whereas OpenAPI describes the provider's full contract surface.
   - *Resolution:* Treat them as complementary layers in `release-governance-service`—OpenAPI diffing catches structural regressions across all schemas, while Pact contracts verify high-value consumer-specific expectations.
