# TERRA PRIME — Code Intelligence Architecture

> **Purpose:** End-to-end repository ingestion, AST parsing, contract extraction, static dependency discovery, and untrusted-code isolation.
> **Cross-References:** [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [10-security-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/10-security-architecture.md)

---

## 1. Pipeline Overview

```mermaid
flowchart LR
    GH["GitHub App / Webhook"] -->|"1. HMAC-SHA256 Verify"| WH["Webhook Receiver (code-intelligence-service)"]
    WH -->|"2. Publish Scan Job"| PS["Pub/Sub: RepositoryScanRequested"]
    PS --> Orch["Scan Orchestrator"]
    Orch -->|"3. Mint Short-Lived Token & Shallow Clone"| Snap["Ephemeral Snapshot Dir (Read-Only Mount)"]
    Snap --> Lang["Language & Framework Detector"]
    Lang -->|Java| JavaEng["JavaParser + OpenRewrite + Tree-sitter"]
    Lang -->|Python / TS / Semgrep| Worker["polyglot-parser-worker (Zero-Egress Sandbox)"]
    JavaEng --> Norm["Contract & Call-Site Normalizer"]
    Worker --> Norm
    Norm -->|"4. Emit RepositoryScanCompleted"| Out["Pub/Sub"]
    Out --> Reg["api-registry-service (OpenAPI 3.1 IR + Diff)"]
    Out --> Dep["dependency-graph-service (Neo4j STATIC_INFERRED)"]
```

---

## 2. GitHub App Integration, Verification & Scope

- **Supported GitHub Deployments (MVP):** GitHub.com, GitHub Enterprise Cloud (GHEC), and cloud-reachable GitHub Enterprise Server (GHES) over HTTPS. Private-network firewalled GHES scanner relays are deferred to Post-MVP / Enterprise.
- **PR Check Policy:** Posts **advisory** GitHub PR check runs (`neutral`/`success` with risk report link) by default; repository administrators explicitly enable branch-protection blocking per repository.
- **Installation & Least-Privilege Permissions:**
  - Repository Permissions: `Contents: Read-only`, `Metadata: Read-only`, `Pull requests: Read & Write` (strictly for PR summary comments), `Checks: Read & Write` (for compatibility/approval status checks).
  - Organization Permissions: `Members: Read-only` (optional team mapping).
  - **No write access to code, branches, releases, or deployment environments.**
- **Webhook Signature Verification, Idempotency & Replay Protection:**
  - Raw request body verified against `X-Hub-Signature-256` using constant-time HMAC-SHA256 (`MessageDigest.isEqual`) with webhook secret resolved via `SecretResolver` (Google Secret Manager `sm://` in production or environment injection locally).
  - **Replay Protection & Idempotency:** Every request requires `X-GitHub-Delivery`; deliveries are atomically recorded in `code_intel.webhook_deliveries` (`ON CONFLICT (delivery_id) DO NOTHING`) so duplicate or replayed webhook deliveries return `200 OK` (`DUPLICATE_IGNORED`) without re-triggering scans.
  - Requests exceeding payload bounds (`> 5 MB` configurable) or missing required GitHub headers are rejected immediately with `400`/`401`/`413` before JSON deserialization.
- **Extensible Source Control Connectors:** `SourceControlConnector` Java SPI defines `authenticateInstallation()`, `invalidateAuthentication()`, `getInstallationMetadata()`, `listAccessibleRepositories()`, `getRepositoryMetadata()`, `listBranches()`, `listCommits()`, `getCommitMetadata()`, `getPullRequestMetadata()`, `listChangedFiles()`, and `validateRepositoryAccess()`. Implemented in Stage 4 by `GitHubSourceControlConnector` and deterministic `SampleRepositoryConnector` (local/CI fixtures) so GitLab and Bitbucket plug in post-MVP without rewriting scan orchestration.

---

## 3. Scanning Modes & Large Repository Handling

| Mode | Trigger | Git Strategy | Scope |
| :--- | :--- | :--- | :--- |
| **Full Scan** | Initial repo connection or manual full resync | `git clone --depth=1 --single-branch` | All source files matching supported extensions + `openapi.{yaml,yml,json}` |
| **Incremental Push Scan** | `push` to tracked branches | Fetch `before..after` diff; shallow checkout `after` | Changed files + cached symbol reverse-dependencies (`scan_file_hashes`) |
| **Incremental PR Scan** | `pull_request` (`opened`, `synchronize`, `reopened`) | Fetch base & head commits (`--depth=2` or blob fetch via GitHub API for small PRs) | Extracts both **base** and **head** contracts for changed controllers/DTOs to guarantee clean PR-level diff |

### Large Repository Guardrails
- **Ignore Filters:** Respects `.terraignore` plus built-in exclusions (`node_modules/`, `target/`, `build/`, `.venv/`, `dist/`, `*.min.js`, binaries).
- **Size & Time Caps:** Max repo snapshot size (`1 GB` configurable per tenant), max single file size (`2 MB`), max scan duration (`10 min` full / `3 min` PR).
- **Partial Failure Resilience:** If 1 of 400 files fails AST parsing (e.g., syntax error in WIP commit), the file is logged in `scan_jobs.error_summary` and valid endpoints continue processing (`PARTIAL_FAILURE` status rather than total crash).

---

## 4. Multi-Language Parsing & API Extraction Architecture

| Language | Supported Frameworks (MVP) | Primary Parsers | Extracted Producer Artifacts | Extracted Consumer Call Sites |
| :--- | :--- | :--- | :--- | :--- |
| **Java 17/21** | Spring MVC, Spring WebFlux, JAX-RS | **JavaParser** (type-resolved DTOs/annotations) + **Tree-sitter** (fast structural fallback) + **OpenRewrite** (recipe/refactoring analysis) | `@RestController`, `@RequestMapping`/`@GetMapping`, `@RequestBody`, `@ResponseBody`, Bean Validation (`@NotNull`, `@Size`), Jackson annotations, Springdoc `@Operation` | `RestClient`, `RestTemplate`, `WebClient`, OpenFeign `@FeignClient`, Retrofit interfaces |
| **Python 3.10+** | FastAPI, Flask, Django REST Framework | **Python `ast` + LibCST** (type hints & decorators) + **Tree-sitter** | `@router.get/post`, Pydantic `BaseModel` fields/validators, `Query`/`Path`/`Header` params, response models | `httpx`, `requests`, `aiohttp` calls with URL literals/f-strings/constants |
| **TypeScript 5+** | NestJS, Express, Fastify | **TypeScript Compiler API** (symbol & interface resolution) + **Tree-sitter** | `@Controller`, `@Get`/`@Post`, `router.get()`, Zod/class-validator DTOs, TS response interfaces | `fetch`, `axios`, generated OpenAPI/Orval/tRPC typed clients |
| **Cross-Language** | Any | **Semgrep** (custom YAML rulesets) + Spec Finder | Security anti-patterns (removed auth middleware), deprecated route annotations, committed `openapi.yaml/json` files | Hardcoded service URL patterns, gateway route configs |

### Why Both Tree-sitter and Language-Specific Parsers?
- **Tree-sitter** provides ultra-fast syntax scanning to filter relevant files (e.g., skipping utility classes with zero HTTP/client annotations) and tolerates incomplete/broken syntax.
- **JavaParser / LibCST / TypeScript Compiler API** provide **type resolution** across imports and DTO inheritance hierarchies (e.g., resolving `ResponseEntity<PagedResult<PaymentDto>>` into concrete JSON fields), which Tree-sitter alone cannot resolve accurately.

---

## 5. Static vs. Runtime Dependency Integrity

> **Core Invariant:** Static code analysis **cannot prove** runtime dependencies (e.g., dead code paths, dynamic feature flags, environment-injected base URLs, or proxy rewrites).

1. **Static Confidence Scoring:**
   - `HIGH (0.85)`: Typed Feign/OpenAPI generated client or exact URL path + base service host constant resolved via AST.
   - `MEDIUM (0.60)`: Literal path template match (e.g., `"/api/v1/payments/{id}"`) where target host is resolved from config/env key name.
   - `LOW (0.35)`: Dynamic string concatenation or partial path match.
2. **Explicit Provenance:** Every edge written to Neo4j by Code Intelligence carries `discovery_source: "STATIC_CODE"`, `static_confidence`, and `CodeReference` file/line evidence—visually distinct in the UI from `RUNTIME_OBSERVED` edges confirmed by OpenTelemetry/gateway telemetry.

---

## 6. Error Handling, Retries & Strict Worker Isolation

- **Strict Isolation Between Parser Workers and Application Services:**
  - `polyglot-parser-worker` runs as a **separate container image and isolated Kubernetes Pod/Job pool**—never co-located in the `code-intelligence-service` JVM process or sharing credentials with application services.
  - Workers have **zero access** to PostgreSQL, Neo4j, Redis, Secret Manager, GitHub tokens, or Kubernetes APIs. `code-intelligence-service` fetches the snapshot, strips `.git` credentials, mounts/streams only sanitized source files, and receives structured AST JSON back over a size-bounded schema-validated channel.
- **Never Execute Target Code:** TERRA PRIME **never** runs `mvn test`, `gradle`, `pip install`, or `npm install` on customer repositories. Only static AST and Semgrep analysis run.
- **Parser Worker Resource, Time & File Extraction Limits:**
  - **CPU & Memory Cgroups:** `1 vCPU` limit, `1 GiB` RAM hard limit (`OOMKilled` cleanly marks file/job failed without affecting core services).
  - **Time Limits:** Per-file AST parse timeout `10 s`; overall worker job wall-clock `SIGKILL` timeout `180 s` (PR) / `600 s` (Full).
  - **File & Archive Extraction Limits:** Max snapshot unpacked size `1 GiB`, max extracted file count `25,000`, max single file size `2 MiB`, compression ratio guard (`<= 20:1` zip-bomb protection), and strict `realpath` symlink check rejecting any path escaping the snapshot root.
  - **OS/Network Hardening:** Non-root UID `10001`, `--cap-drop=ALL`, read-only rootfs, `/tmp` `emptyDir` capped at `256 MiB`, and Kubernetes `NetworkPolicy` blocking all egress traffic.
- **Retries:** Transient GitHub API `429`/`5xx` errors trigger exponential backoff with jitter (`Retry-After` respected). Non-retryable `401`/`404` installation revoked errors immediately mark the connection `SUSPENDED` and notify tenant admins.
