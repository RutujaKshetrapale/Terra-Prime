# TERRA PRIME — Product Vision

> **Tagline:** *Intelligence Beyond APIs.*
> **Category:** Enterprise API Intelligence, Compatibility & Evolution Platform
> **Document Status:** Stage 0 Blueprint (Draft for Review)

---

## 1. Executive Summary

Modern software enterprises operate distributed architectures spanning hundreds of microservices, thousands of REST/event APIs, polyglot repositories, and deeply tangled runtime dependencies. While API gateways, developer portals, and schema registries catalog *what* endpoints exist, they fail to answer the critical engineering questions that govern production stability:

1. **What actually changed in the source code versus the published specification?**
2. **Which downstream services, teams, and customer workflows depend on this exact field or behavior—both statically and in production traffic?**
3. **Could a "non-breaking" schema tweak silently corrupt downstream business semantics (e.g., changing units from dollars to cents, or changing sort/null semantics)?**
4. **What targeted contract and regression tests prove compatibility before merge?**
5. **What is the quantified release risk, what migration path minimizes disruption, and who must explicitly approve the release?**

**TERRA PRIME** closes this gap. It is an enterprise-grade API intelligence, compatibility, and release-governance platform that unifies **static source-code AST analysis**, **deterministic OpenAPI 3.1 contract diffing**, **Neo4j dependency graph intelligence**, **runtime telemetry correlation**, **AI-assisted semantic analysis & test synthesis**, and **human-in-the-loop release governance**.

---

## 2. The Enterprise Problem

### 2.1 Why Existing API Tooling Falls Short

| Pain Point | Traditional API Gateways & Portals | Source Control & CI Checks | TERRA PRIME Approach |
| :--- | :--- | :--- | :--- |
| **Spec Drift** | Rely on manually uploaded OpenAPI specs that drift from code | Linters check syntax, not cross-repo consumer impact | Extracts AST-level routes/DTOs directly from source code and reconciles against OpenAPI 3.1 |
| **Hidden Dependencies** | Only see traffic passing through one gateway | Know imports within one repo, blind to HTTP/event callers across 300 repos | Combines static cross-repo call-site detection with OpenTelemetry/gateway runtime observations in Neo4j |
| **Semantic Breakage** | Structural diff passes when field types stay identical | Unit tests pass locally in isolation | Flags unit/meaning/enum/precision shifts using AST diff + docs + historical context + bounded AI with evidence & confidence |
| **Manual Test Gaps** | Generic smoke tests; consumers discover breaks in staging/prod | Handwritten tests miss downstream consumer edge cases | Synthesizes Pact consumer-driven contracts and targeted regression scenarios prioritized by blast radius |
| **Unquantified Release Risk** | Binary pass/fail without business blast-radius context | PR approval lacks downstream team visibility | Computes explainable Release Risk Score and enforces policy-gated human approvals |

### 2.2 Signature Business Scenario: The Payment Service Response Change

Consider an enterprise operating **300 microservices** across Java, Python, and TypeScript:

1. **Detection:** A developer opens a pull request in `payment-core-service` (Java/Spring Boot) modifying the `/api/v1/payments/{id}` response DTO (`amount` type/semantics or `status` enum). The GitHub App webhook notifies TERRA PRIME.
2. **Code & Contract Extraction:** TERRA PRIME's Code Intelligence pipeline retrieves the PR diff and base branch snapshot, parses the Java AST via JavaParser/Tree-sitter, extracts the updated controller/DTO contract, normalizes it to OpenAPI 3.1, and links it to the registered API version in the **API Registry**.
3. **Deterministic Structural Diff:** The **Compatibility Engine** deterministically compares the baseline and proposed OpenAPI 3.1 contracts (fields, types, requiredness, enums, nullability, auth, status codes).
4. **Dependency Blast Radius:** The **Dependency Intelligence** module queries Neo4j for all downstream consumers of `POST/GET /api/v1/payments/{id}`—distinguishing **statically inferred callers** (e.g., `billing-worker` Python client, `checkout-bff` TypeScript client) from **runtime-observed callers** (e.g., `ledger-reconciliation` verified via OTel trace spans).
5. **Semantic Compatibility Check:** Even if `amount` remains `number` in JSON, code-level analysis sees a scale/comment change (`dollars` → `cents` or `BigDecimal` rounding mode change). The **Semantic Compatibility Agent** surfaces a *Semantic Warning* backed by exact AST diff lines, Javadoc/annotations, and an explicit confidence score—never asserting speculation as fact.
6. **Test Generation:** The **AI Test Factory** proposes prioritized Pact contract tests and REST Assured / Vitest regression cases targeting the affected downstream consumer expectations.
7. **Risk & Migration Guidance:** **Release Risk Intelligence** combines deterministic compatibility severity, consumer count/tier, test coverage, and historical incident signals to produce an explainable Risk Report and staged migration strategy (e.g., additive dual-field deprecation window + OpenRewrite migration recipe).
8. **Human Governance:** Based on OPA release policies (e.g., *High Risk + Tier-1 Payment Consumers*), TERRA PRIME routes the change through a **human approval workflow** involving the Payment API Owner and Billing Consumer Lead. **TERRA PRIME never autonomously approves or deploys a risky production change.**

---

## 3. Product Pillars & Design Philosophy

1. **Deterministic Core, AI-Assisted Intelligence:**
   Schema diffs, rule evaluation, graph traversal, and risk formulas must be **100% deterministic, reproducible, and auditable**. AI (Google ADK + Gemini on Vertex AI) is reserved strictly for tasks requiring semantic reasoning, natural-language explanation, test synthesis, and migration drafting.
2. **Code-First Truth + Runtime Verification:**
   Specifications are validated against actual source code ASTs, and static consumer inferences are explicitly separated from runtime-observed traffic in both data models and UI.
3. **Evidence & Uncertainty Transparency:**
   Every AI finding must cite source artifacts (file paths, commit SHAs, OpenAPI pointers, graph paths) and carry a calibrated confidence level.
4. **Human Sovereignty in Production Governance:**
   The platform recommends, scores, blocks via policy, and routes approvals—humans hold exclusive authority to approve high-risk releases or override policy gates.
5. **Enterprise Multi-Tenancy & Untrusted Code Isolation:**
   All repositories, specs, and commit messages are treated as untrusted input. Tenant data is strictly isolated across relational, graph, vector, and cache layers.

---

## 4. Target Personas

| Persona | Primary Goals | Key Modules Used |
| :--- | :--- | :--- |
| **Platform / Enterprise Architect** | Visibility across 300+ services, dependency governance, deprecation tracking, architecture compliance | Dependency Intelligence, API Registry, Command Center |
| **Backend / API Producer Engineer** | Fast PR feedback on breaking changes, migration plans, generated contract tests | Code Intelligence, Compatibility Engine, AI Test Factory |
| **Consumer Service Engineer** | Early warning when upstream APIs change, Pact contract verification | Dependency Intelligence, Compatibility Reports, AI Test Factory |
| **Release Manager / SRE** | Quantified release risk, blast-radius assessment, audit-ready approval gates | Release Risk Intelligence, Approval Workflows |
| **AppSec / Governance Lead** | Auth/schema policy enforcement, audit trails, tenant/RBAC/ABAC controls | Security/OPA Policies, Audit Logs, Registry |

---

## 5. Logical Product Modules Overview

TERRA PRIME organizes capabilities into **8 logical product modules** (implemented across consolidated domain services rather than 1:1 microservices—see [04-system-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/04-system-architecture.md)):

1. **Module 1 — API Registry:** Centralized inventory, ownership, lifecycle (`draft`, `active`, `deprecated`, `retired`), metadata, versioning, OpenAPI 3.1 storage, and health status.
2. **Module 2 — API Discovery:** GitHub App integration, incremental & full repository scanning, language/framework detection, AST-based API extraction, and inventory sync.
3. **Module 3 — Contract Intelligence:** OpenAPI 3.1 normalization, structural & schema comparison, request/response/parameter diffs, deprecation tracking, and contract version lineage.
4. **Module 4 — Dependency Intelligence:** Static producer-consumer discovery, runtime dependency ingestion, Neo4j graph modeling, and downstream blast-radius visualization.
5. **Module 5 — Compatibility Engine:** Deterministic breaking-change rules (backward & forward), semantic incompatibility detection with evidence/confidence, and risk classification.
6. **Module 6 — AI Test Factory:** Automated contract & regression test generation, Pact integration, blast-radius test prioritization, and human review/execution tracking.
7. **Module 7 — Release Risk Intelligence:** Multi-signal release risk scoring, historical failure correlation, release risk reports, and OPA-governed human approval workflows.
8. **Module 8 — AI Engineering Command Center:** Natural-language engineering investigation, multi-agent orchestration (Google ADK), impact/migration explanations, and executive engineering summaries.

---

## 6. Cross-References

- Product Scope & Requirements: [01-product-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/01-product-requirements.md)
- Functional Specifications: [02-functional-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/02-functional-requirements.md)
- Competitive Positioning: [14-competitive-differentiation.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/14-competitive-differentiation.md)
- Implementation Roadmap: [16-implementation-roadmap.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/16-implementation-roadmap.md)
