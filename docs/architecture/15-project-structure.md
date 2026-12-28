# TERRA PRIME — Project Repository Structure

> **Purpose:** Monorepo directory blueprint accommodating React, Java 21 Spring Boot microservices, Python AI services, shared contracts, IaC, and tests.
> **Note:** Per Stage 0 rules, only `docs/architecture/` is populated now; source directories below define the Stage 1 target layout.

---

## 1. Monorepo Directory Blueprint

```text
terra-prime/
├── .github/
│   └── workflows/                  # CI pipelines (Java Maven, Python Ruff/Pytest, Web Vitest/Playwright, Terraform plan, Security scan)
├── apps/
│   └── web/                        # React + TypeScript + Vite + Tailwind + shadcn/ui + Cytoscape + React Flow
├── services/
│   ├── api-gateway/                # Java 21 / Spring Cloud Gateway
│   ├── platform-core-service/      # Java 21 / Spring Boot (Tenants, Approvals, Notifications, Audit)
│   ├── api-registry-service/       # Java 21 / Spring Boot (Registry, OpenAPI 3.1 Diff, Deterministic Compat)
│   ├── code-intelligence-service/  # Java 21 / Spring Boot (GitHub App, Webhooks, JavaParser/OpenRewrite)
│   ├── dependency-graph-service/   # Java 21 / Spring Boot (Neo4j Graph & Blast Radius)
│   └── release-governance-service/ # Java 21 / Spring Boot (Risk Engine, Test Registry, Pact, Workflows)
├── ai/
│   └── ai-orchestrator-service/    # Python 3.12+ / FastAPI / Google ADK / Vertex AI / pgvector
├── workers/
│   └── polyglot-parser-worker/     # Sandboxed Tree-sitter, Python LibCST, TypeScript Compiler API, Semgrep container
├── libs/
│   ├── java-common/                # Shared Java starters (Tenant RLS filter, Outbox lib, OTel, ProblemDetail, OPA client)
│   └── python-common/              # Shared Python logging, OTel, Pydantic event envelope, OPA client
├── contracts/
│   ├── openapi/                    # Authoritative OpenAPI 3.1 specs for TERRA PRIME's own /api/v1/* endpoints
│   ├── asyncapi/                   # AsyncAPI 3.0 event specifications & Pub/Sub JSON/Avro schemas
│   └── opa/                        # Shared Rego RBAC/ABAC policies + Rego unit tests
├── infra/
│   ├── docker/                     # docker-compose.yml, docker-compose.override.yml, local init SQL/Keycloak/PubSub scripts
│   ├── k8s/                        # Helm charts / Kustomize overlays (base, staging, prod) + NetworkPolicies
│   └── terraform/                  # GCP modules (VPC, GKE, Cloud SQL, Memorystore, Pub/Sub, Workflows, Vertex, IAM, BQ)
├── tests/
│   ├── e2e/                        # Playwright end-to-end suites & Pact broker verification harnesses
│   ├── ai-evals/                   # Golden evaluation datasets for SemanticCompatibility & TestGeneration agents
│   └── fixtures/                   # Sample polyglot target microservices (Java/Python/TS) for integration scan tests
├── scripts/                        # Developer bootstrap, seed scripts, local mock webhook emitter
├── docs/
│   └── architecture/               # Stage 0 Architecture Blueprint (this documentation package)
├── pom.xml                         # Parent Maven BOM / multi-module build for services/ & libs/java-common
├── pyproject.toml                  # Workspace uv/poetry/ruff config for Python services
├── package.json                    # pnpm/npm workspace root for apps/web & TS worker packages
└── .env.example                    # Safe local defaults (zero production credentials)
```

---

## 2. Directory Governance & Ownership Rules

- **Contract-First Generation:** `contracts/openapi/` feeds TypeScript client generation in `apps/web` and cross-service DTO validation. `contracts/asyncapi/` is the single source of truth for Pub/Sub schemas deployed by `infra/terraform/`.
- **Shared Libraries (`libs/`):** Strictly limited to cross-cutting technical plumbing (Outbox, RLS context propagation, RFC 9457 error formatting, OTel headers). **No shared domain models or shared database entity JARs** across microservices—preserving independent deployability.
- **Sample Fixtures (`tests/fixtures/`):** Contains realistic dummy microservices with deliberate breaking & semantic changes (e.g., `payment-service` dollars → cents) to run automated end-to-end verification in CI.
