# TERRA PRIME — GCP Production Deployment Architecture

> **Purpose:** Cloud deployment blueprint on Google Cloud Platform (GCP) defaulting to primary region `europe-west4` (configurable via Terraform), clearly separating local development infrastructure from production managed services, with cost and operational trade-offs.
> **Cross-References:** [03-non-functional-requirements.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/03-non-functional-requirements.md) | [13-local-development-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/13-local-development-architecture.md)

---

## 1. GCP Production Deployment Diagram

```mermaid
flowchart TB
    Internet["Enterprise Users & GitHub Webhooks"] --> CloudArmor["Cloud Load Balancing + Cloud Armor WAF"]
    CloudArmor --> CDN["Cloud Storage + Cloud CDN (React SPA)"]
    CloudArmor --> GKE

    subgraph GCP["Google Cloud Platform (VPC - Private Services Access)"]
        subgraph GKE["Google Kubernetes Engine (GKE Standard / Autopilot)"]
            GW["api-gateway"]
            JavaSvcs["Spring Boot Services (platform, registry, code-intel, dep-graph, release-gov)"]
            AISvc["ai-orchestrator-service (Python FastAPI + ADK)"]
            ParserPool["polyglot-parser-worker Pool (Zero-Egress NetworkPolicy)"]
            KC["Keycloak HA"]
            OPA["OPA Sidecars"]
        end

        CloudSQL[("Cloud SQL for PostgreSQL 16 + pgvector (Private IP)")]
        Redis[("Memorystore for Redis (Private IP)")]
        GCS[("Cloud Storage (Encrypted Repo Snapshot Cache & Archives)")]
        PubSub["Cloud Pub/Sub + Schemas + DLQ"]
        Workflows["Cloud Workflows (Approval Orchestration)"]
        Vertex["Vertex AI (Gemini + Embeddings via Private Endpoint)"]
        SecretMgr["Secret Manager + Cloud KMS (CMEK)"]
        AR["Artifact Registry"]
        Obs["Cloud Logging / Monitoring / Trace + Sentry"]
        BQ[("BigQuery + Looker Studio")]
    end

    AuraDB[("Neo4j AuraDB (VPC Peering / PrivateLink)")]

    GW --> JavaSvcs
    GW --> AISvc
    JavaSvcs --> CloudSQL
    JavaSvcs --> Redis
    JavaSvcs --> PubSub
    JavaSvcs --> Workflows
    JavaSvcs --> AuraDB
    JavaSvcs --> GCS
    AISvc --> CloudSQL
    AISvc --> Redis
    AISvc --> Vertex
    PubSub --> BQ
    GKE -.-> SecretMgr
    GKE -.-> Obs
```

---

## 2. GCP Services Evaluation Matrix

| GCP / Cloud Service | Why Needed | Using Component(s) | Phase | Operational & Cost Notes | Alternatives |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **GKE (Standard w/ Node Auto-Provisioning or Autopilot)** | Runs Spring Boot microservices, FastAPI ADK, Keycloak, OPA sidecars, and isolated parser worker pods with strict `NetworkPolicy` | All runtime services + `polyglot-parser-worker` | MVP | Standard preferred if fine-grained `gVisor`/sandboxed node pools needed for `polyglot-parser-worker`; Autopilot lowers ops overhead | Cloud Run (weak fit for long-lived parser sandboxes, Keycloak, & sidecars) |
| **Cloud SQL for PostgreSQL 16 (`pgvector`)** | Managed ACID relational DB + PITR backups + `pgvector` extension | All services (`platform`, `registry`, `code_intel`, `dependency`, `release`, `ai_orchestration`) | MVP | MVP: Zonal SSD (`db-custom-2-8192`); Mature: Regional HA + read replica | Self-managed Postgres on GKE (higher operational risk) |
| **Neo4j AuraDB** | Managed Neo4j 5 graph DB with automated backups & Cypher engine | `dependency-graph-service` | MVP | MVP: AuraDB Professional (`europe-west4` / closest GCP EU region, subject to region, private peering, and cost validation); Mature: AuraDB Enterprise w/ Private Service Connect | Self-hosted Neo4j Helm on GKE (cheaper in dev/MVP, more ops burden) |
| **Memorystore for Redis** | Low-latency rate-limiting & spec/graph caching | `api-gateway`, `api-registry`, `dependency-graph`, `ai-orchestrator` | MVP | MVP: Basic Tier 1 GB; Mature: Standard HA Tier | In-pod Caffeine cache (breaks distributed rate-limiting) |
| **Cloud Pub/Sub** | Durable event bus, schema validation, ordering keys, DLQs | All domain services & `analytics-sink` | MVP | Pay-per-GB; near-zero idle cost in MVP | Confluent/Kafka on GKE (overkill for MVP event volume) |
| **Cloud Workflows** | Durable stateful human approval orchestration, timeouts, escalations | `release-governance-service`, `platform-core-service` | MVP (Core Approval) | Serverless pay-per-step; negligible MVP cost | Temporal.io on GKE (more powerful, higher ops footprint) |
| **Vertex AI (Gemini + Embeddings)** | Enterprise-compliant LLM & embedding APIs without training on customer data | `ai-orchestrator-service` | Post-MVP | Pay-per-token; strict quota & Flash/Pro tiering required | Direct Gemini API (lacks GCP IAM/VPC Service Controls) |
| **BigQuery + Looker Studio** | Analytical warehouse for DORA/API drift/risk trends (strictly decoupled async sink—outages never impact core compatibility/release flows) | `analytics-sink` | Post-MVP | Serverless storage/query; partition by `tenant_id` & `date` | Postgres read views (hits OLTP limits at scale) |
| **Secret Manager + Cloud KMS** | Stores GitHub App keys, DB passwords, webhook secrets; CMEK encryption | All services | MVP (Secret Mgr) / Enterprise (CMEK) | Workload Identity avoids static GCP JSON keys | HashiCorp Vault (extra infra to operate) |
| **Artifact Registry** | Private Docker, Maven, and Python/Helm artifact storage | CI/CD → GKE | MVP | Vulnerability scanning enabled (Container Analysis) | GitHub Container Registry |
| **Cloud Logging, Monitoring & Trace** | Centralized OTel logs/metrics/traces + DLQ/SLO alerts | All services | MVP | Log exclusion filters for noisy health checks to control ingestion cost | Grafana/Tempo/Loki stack |
| **Terraform** | Reproducible VPC, GKE, Cloud SQL, Pub/Sub, IAM, Workflows IaC | DevSecOps | MVP | Remote state in encrypted GCS bucket w/ state locking | Pulumi |

---

## 3. Local vs. Cloud Parity Boundary

Developers **DO NOT** require Cloud SQL, AuraDB, Memorystore, Vertex AI, or Cloud Workflows accounts to develop and test locally:
- **Cloud SQL (`pgvector`)** → Local Docker `pgvector/pgvector:pg16`
- **Neo4j AuraDB** → Local Docker `neo4j:5-community`
- **Memorystore** → Local Docker `redis:7-alpine`
- **Cloud Pub/Sub** → Local GCP Pub/Sub Emulator (`gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators`)
- **Cloud Workflows** → Lightweight local workflow stub/runner profile in `release-governance-service` (direct callback mode)
- **Vertex AI** → Deterministic mock LLM adapter (`AI_PROVIDER=mock`) for offline CI/local tests, or optional developer GCP ADC when testing real Gemini prompts
