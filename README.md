# TERRA PRIME

> **Intelligence Beyond APIs.**
> Enterprise API Intelligence, Compatibility & Evolution Platform.

## Current Status: Stage 3 — API Registry (Centralized Inventory, OpenAPI 3.1 IR & Version History)

Stage 0 architecture blueprints live in [`docs/architecture/`](docs/architecture/). Stage 1 established the monorepo build, local Docker stack, and CI pipelines. Stage 2 delivered Keycloak OIDC + PKCE BFF authentication, multi-tenant lifecycle management, OPA RBAC/ABAC authorization, PostgreSQL RLS, and immutable audit logging. **Stage 3** implements the tenant-isolated API Registry (`api-registry-service` + React Registry UI): Service/API CRUD & lifecycle state machines, OpenAPI 3.0.x/3.1.x YAML & JSON ingestion with Canonical 3.1 IR normalization, SHA-256 deterministic hashing, immutable specification version history, endpoint extraction, transactional outbox events, tenant-safe Redis caching, and Stage 2 audit integration.

## Prerequisites (Local Development)

- Java 21 (JDK 21) & Maven 3.9+
- Python 3.12+
- Node.js 20+ & npm
- Docker & Docker Compose v2

## Quick Start — Local Infrastructure

1. Copy the environment template (contains safe local placeholders only—never commit real secrets):
   ```bash
   cp .env.example .env
   ```
2. Start local backing infrastructure (PostgreSQL+pgvector, Neo4j, Redis, Keycloak, OPA, Pub/Sub Emulator):
   ```bash
   docker compose -f infra/docker/docker-compose.yml up -d
   ```

## Local Authentication (Keycloak BFF OIDC + PKCE)

`api-gateway` acts as the Backend-for-Frontend (BFF) using Spring Security OAuth2 Client (`Authorization Code + PKCE S256`), Redis server-side sessions, `HttpOnly` `SameSite=Lax` cookies, and `XSRF-TOKEN` / `X-XSRF-TOKEN` CSRF protection. No tokens are ever stored in browser `localStorage` or `sessionStorage`.

Pre-seeded local test users in realm `terra-prime-local` (`http://localhost:8180`):

| Username | Email | Password (Local Dev Only) | Realm Roles |
| :--- | :--- | :--- | :--- |
| `org-admin` | `admin@acme.local` | `local-dev-admin-password` | `ORG_ADMIN`, `ENGINEER`, `VIEWER` |
| `dev-engineer` | `dev@terraprime.local` | `local-dev-user-password` | `ENGINEER`, `VIEWER` |
| `viewer-user` | `viewer@acme.local` | `local-dev-viewer-password` | `VIEWER` |
| `globex-admin` | `bob@globex.local` | `local-dev-globex-password` | `ORG_ADMIN` |

## Local Startup Commands (Per Service)

| Component | Port | Command | Health / Docs |
| :--- | :--- | :--- | :--- |
| `api-gateway` | `8080` | `mvn -pl services/api-gateway spring-boot:run` | `http://localhost:8080/actuator/health` |
| `platform-core-service` | `8081` | `mvn -pl services/platform-core-service spring-boot:run` | `http://localhost:8081/actuator/health`, `/swagger-ui.html` |
| `api-registry-service` | `8082` | `mvn -pl services/api-registry-service spring-boot:run` | `http://localhost:8082/actuator/health`, `/swagger-ui.html` |
| `code-intelligence-service` | `8083` | `mvn -pl services/code-intelligence-service spring-boot:run` | `http://localhost:8083/actuator/health` |
| `dependency-graph-service` | `8084` | `mvn -pl services/dependency-graph-service spring-boot:run` | `http://localhost:8084/actuator/health` |
| `release-governance-service` | `8086` | `mvn -pl services/release-governance-service spring-boot:run` | `http://localhost:8086/actuator/health` |
| `ai-orchestrator-service` | `8000` | `cd ai/ai-orchestrator-service && uvicorn app.main:app --reload --port 8000` | `http://localhost:8000/health` |
| `apps/web` (Frontend) | `5173` | `cd apps/web && npm run dev` | `http://localhost:5173` |

## Database & Row-Level Security (RLS)

- `terra_prime_dev` executes Flyway migrations (`V1` foundation + Stage 2 `platform/V2__stage2_identity_tenant_audit.sql` + Stage 3 `registry/V2__stage3_api_registry.sql`).
- Runtime application queries use least-privilege non-superuser roles (`terra_platform_app` on `platform` and `terra_registry_app` on `registry`/`compatibility`, both `NOSUPERUSER NOBYPASSRLS`) with `FORCE ROW LEVEL SECURITY` enabled on all tenant-owned tables.
- Transaction-scoped `set_config('app.current_tenant_id', ..., true)` and `set_config('app.current_user_id', ..., true)` prevent cross-tenant leakage across HikariCP pooled connections (`connection-init-sql: "RESET app.current_tenant_id; RESET app.current_user_id"`).
- `platform.audit_logs` and `registry.api_versions` enforce database immutability triggers blocking `UPDATE` and `DELETE` mutations.

## Running Tests

- **Java (All Modules + Unit/MockMvc/Pact Tests):** `mvn -B test`
- **Live PostgreSQL RLS + OPA + REST Assured Integration Tests (with Docker Compose infra up):**
  `mvn -B -pl services/platform-core-service test -Dtest=LiveInfraRlsAndOpaIntegrationTest -Dterra.liveInfra=true`
  `mvn -B -pl services/api-registry-service test -Dtest=RegistryLiveInfraRlsAndOpaIntegrationTest -Dterra.liveInfra=true`
- **OPA Rego Policy Tests:** `docker run --rm -v "${PWD}/contracts/opa/policies:/policies:ro" openpolicyagent/opa:latest test /policies -v`
- **Python AI Service:** `cd ai/ai-orchestrator-service && ruff check . && pytest -v`
- **Frontend (Lint, Typecheck, Vitest, Build):** `cd apps/web && npm run lint && npm run typecheck && npm test && npm run build`
- **Playwright E2E:** `cd apps/web && npm run test:e2e`

## Services Not Fully Emulated Locally

- **Google Cloud Workflows:** Replaced in local profile until Stage 10.
- **Vertex AI (Gemini & Embeddings):** Runs in deterministic `AI_PROVIDER=mock` mode locally with zero GCP credentials required.
- **BigQuery & Looker Studio:** Async analytics sink is excluded from local Docker Compose.
- **GitHub App External Webhooks:** Deferred to Stage 4.
