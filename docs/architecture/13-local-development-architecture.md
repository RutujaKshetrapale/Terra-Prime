# TERRA PRIME — Local Development Architecture

> **Purpose:** Reproducible Docker Compose local environment allowing engineers to run the full stack with zero production credentials.
> **Cross-References:** [12-gcp-deployment-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/12-gcp-deployment-architecture.md) | [15-project-structure.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/15-project-structure.md)

---

## 1. Design Goals

1. **Zero Cloud Credentials Required:** All core MVP workflows (login, registry, repo scan of local/sample repos, OpenAPI diff, Neo4j blast radius, deterministic compatibility, approval UI) run 100% offline on a developer laptop.
2. **Profile Parity:** Spring Boot (`spring.profiles.active=local`) and Python FastAPI (`APP_ENV=local`) swap GCP managed adapters (Pub/Sub endpoint, Secret Manager, Workflows, Vertex AI) cleanly via Spring/DI interfaces.
3. **Resource-Friendly Profiles:** Compose profiles allow running only `infra` (DBs + Keycloak + Pub/Sub emulator) while running the specific service under active development in an IDE with hot reload.

---

## 2. Docker Compose Topology

```mermaid
flowchart LR
    Dev["Developer Browser (localhost:5173)"] --> Web["web (Vite React Dev Server)"]
    Web --> GW["api-gateway (localhost:8080)"]
    GW --> KC["keycloak (localhost:8180 - Pre-seeded dev realm)"]
    GW --> Svcs["Spring Boot Services + ai-orchestrator (localhost:8000)"]
    Svcs --> PG[("postgres-pgvector (localhost:5432)")]
    Svcs --> Neo[("neo4j (localhost:7474 / 7687)")]
    Svcs --> Redis[("redis (localhost:6379)")]
    Svcs --> PS["pubsub-emulator (localhost:8085)"]
    Svcs --> OPA["opa (localhost:8181)"]
    CodeIntel["code-intelligence-service"] --> Worker["polyglot-parser-worker"]
```

---

## 3. Compose Services & Resource Footprint

| Container | Image / Build | Port(s) | Compose Profile | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `postgres` | `pgvector/pgvector:pg16` | `5432` | `infra` (default) | Init script creates schemas (`platform`, `registry`, `compatibility`, `code_intel`, `dependency`, `release`, `ai_orchestration`) + `vector` extension |
| `neo4j` | `neo4j:5-community` | `7474`, `7687` | `infra` (default) | Local dev auth `neo4j/local-dev-only` |
| `redis` | `redis:7-alpine` | `6379` | `infra` (default) | Ephemeral cache & rate limit state |
| `keycloak` | `quay.io/keycloak/keycloak:26.0` | `8180` | `infra` (default) | Imports `infra/local/keycloak/terra-prime-realm.json` with pre-seeded demo users (`admin@acme.local`, `eng@acme.local`, `approver@acme.local`) |
| `opa` | `openpolicyagent/opa:latest` | `8181` | `infra` (default) | Mounts `infra/opa/policies/` directly for instant policy iteration |
| `pubsub-emulator` | `google/cloud-sdk:emulators` | `8085` | `infra` (default) | Init container auto-creates topics & subscriptions |
| `mailpit` | `axllent/mailpit` | `8025`, `1025` | `tools` | Captures approval notification emails locally |
| `api-gateway` | `services/api-gateway` | `8080` | `backend` | Routes `/api/v1/**` |
| `platform-core-service` | `services/platform-core-service` | `8081` | `backend` | Local stub handles approval transitions synchronously without Cloud Workflows |
| `api-registry-service` | `services/api-registry-service` | `8082` | `backend` | Exposes `/v3/api-docs` |
| `code-intelligence-service` | `services/code-intelligence-service` | `8083` | `backend` | Includes local filesystem sample-repo connector (`LOCAL_FS`) for scanning test fixtures without GitHub webhooks |
| `dependency-graph-service` | `services/dependency-graph-service` | `8084` | `backend` | Connects to local Neo4j |
| `release-governance-service` | `services/release-governance-service` | `8086` | `backend` | Deterministic risk + local approval stub |
| `polyglot-parser-worker` | `workers/polyglot-parser-worker` | internal | `backend` | Invoked via Docker socket-free HTTP/stdio local bridge or worker pool |
| `ai-orchestrator-service` | `services/ai-orchestrator-service` | `8000` | `ai` | Defaults to `AI_PROVIDER=mock`; set `AI_PROVIDER=vertex` + ADC only when testing live Gemini |
| `web` | `apps/web` (Vite) | `5173` | `frontend` | Proxies `/api/v1` to `localhost:8080` |

---

## 4. Credential Safety & Developer Onboarding

- **`.env.example` Only:** Repository commits `.env.example` containing safe non-production placeholders (`LOCAL_DEV_JWT_SECRET`, `KEYCLOAK_LOCAL_CLIENT_SECRET=local-dev-secret`, `PUBSUB_EMULATOR_HOST=pubsub-emulator:8085`). Real `.env` files are `.gitignore`d.
- **Sample Seed Fixtures:** `scripts/seed-local-data.sh` (Stage 1) will seed a realistic 6-service mock payment ecosystem (`payment-core`, `billing-worker`, `checkout-bff`, etc.) so engineers can test Neo4j blast radius and OpenAPI diffs within 2 minutes of `docker compose up`.
- **GitHub Webhook Testing Offline:** `smee.io` or a local signed webhook generator script (`scripts/send-mock-webhook.py`) allows testing HMAC-verified PR scans against local sample git repos without exposing a developer laptop to the internet.
