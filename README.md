# TERRA PRIME

> **Intelligence Beyond APIs.**
> Enterprise API Intelligence, Compatibility & Evolution Platform.

## Current Status: Stage 1 — Repository Foundation

Stage 0 architecture blueprints live in [`docs/architecture/`](docs/architecture/). Stage 1 establishes the monorepo build, shared conventions, health/OpenAPI baselines, local Docker Compose infrastructure, and CI pipelines—without business features yet.

## Prerequisites (Local Development)

- Java 21 (JDK 21) & Maven 3.9+
- Python 3.12+
- Node.js 20+ & npm
- Docker & Docker Compose v2

## Quick Start — Local Infrastructure

1. Copy environment template (contains safe local placeholders only):
   ```bash
   cp .env.example .env
   ```
2. Start local backing infrastructure (PostgreSQL+pgvector, Neo4j, Redis, Keycloak, OPA, Pub/Sub Emulator):
   ```bash
   docker compose -f infra/docker/docker-compose.yml up -d
   ```

## Local Startup Commands (Per Service)

| Component | Port | Command | Health / Docs |
| :--- | :--- | :--- | :--- |
| `api-gateway` | `8080` | `mvn -pl services/api-gateway spring-boot:run` | `http://localhost:8080/actuator/health` |
| `platform-core-service` | `8081` | `mvn -pl services/platform-core-service spring-boot:run` | `http://localhost:8081/actuator/health` |
| `api-registry-service` | `8082` | `mvn -pl services/api-registry-service spring-boot:run` | `http://localhost:8082/actuator/health` |
| `code-intelligence-service` | `8083` | `mvn -pl services/code-intelligence-service spring-boot:run` | `http://localhost:8083/actuator/health` |
| `dependency-graph-service` | `8084` | `mvn -pl services/dependency-graph-service spring-boot:run` | `http://localhost:8084/actuator/health` |
| `release-governance-service` | `8086` | `mvn -pl services/release-governance-service spring-boot:run` | `http://localhost:8086/actuator/health` |
| `ai-orchestrator-service` | `8000` | `cd ai/ai-orchestrator-service && uvicorn app.main:app --reload --port 8000` | `http://localhost:8000/health` |
| `apps/web` (Frontend) | `5173` | `cd apps/web && npm run dev` | `http://localhost:5173` |

## Running Tests

- **Java (All Modules):** `mvn test`
- **Python AI Service:** `cd ai/ai-orchestrator-service && pytest -v`
- **Frontend (Lint, Typecheck, Tests, Build):** `cd apps/web && npm run lint && npm run typecheck && npm test && npm run build`

## Services Not Fully Emulated Locally

- **Google Cloud Workflows:** Replaced in local profile by synchronous approval callbacks in Stage 10.
- **Vertex AI (Gemini & Embeddings):** Runs in deterministic `AI_PROVIDER=mock` mode locally with zero GCP credentials required.
- **BigQuery & Looker Studio:** Async analytics sink is excluded from local Docker Compose.
- **GitHub App External Webhooks:** Require a tunnel (`smee.io`) or local signed webhook test scripts (added in Stage 4).
