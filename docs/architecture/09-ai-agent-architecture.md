# TERRA PRIME — AI Multi-Agent & Compatibility Intelligence Architecture

> **Purpose:** Google ADK + Vertex AI Gemini multi-agent design, deterministic-vs-AI boundaries, semantic compatibility intelligence, and agent governance.
> **Cross-References:** [05-microservices-design.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/05-microservices-design.md) | [10-security-architecture.md](file:///c:/Users/admin/Desktop/Projects/Terra-Prime/docs/architecture/10-security-architecture.md)

---

## 1. Core Principle: Deterministic First, AI Where Semantic

**TERRA PRIME never delegates deterministic engineering calculations to an LLM.**

| Task | Deterministic Engine (Java) | AI Agent (Python / Google ADK + Gemini) |
| :--- | :--- | :--- |
| **OpenAPI 3.1 Parsing & Structural Diff** | `api-registry-service` (JSON Pointer diff) | Never |
| **Structural Compatibility Rules** | `api-registry-service` (50+ versioned rules) | Never |
| **Graph Blast Radius Traversal** | `dependency-graph-service` (Neo4j Cypher) | Never |
| **Release Risk Score Formula** | `release-governance-service` (weighted arithmetic) | Never |
| **Semantic Compatibility Interpretation** | Feeds AST diff + docstring diff + spec diff | `SemanticCompatibilityAgent` (flags unit/rule/meaning shifts w/ evidence & confidence) |
| **Test Case Synthesis** | `release-governance-service` stores & runs | `TestGenerationAgent` (drafts Pact / REST Assured / Vitest tests for human review) |
| **Migration Strategy & OpenRewrite Guidance** | OpenRewrite executes verified recipes | `MigrationAdvisorAgent` (recommends phased migration & recipe hints) |
| **Natural-Language Investigation** | Deterministic tool backends | `EngineeringAssistantAgent` (orchestrates tools + synthesizes grounded answers) |

---

## 2. Semantic Compatibility Intelligence (Beyond OpenAPI Diffs)

### 2.1 Why Structural Diffs Miss Business Breakages
An OpenAPI 3.1 diff reports `NON_BREAKING` whenever field names, JSON types, and requiredness stay intact. Examples that still break downstream services in production:
1. **Unit / Scale Change:** `payment.amount` stays `"type": "number"`, but code changes from `dollars` (`19.99`) to `cents` (`1999`), or currency rounding changes from `HALF_UP` to `FLOOR`.
2. **State Machine / Semantic Enum Shift:** `order.status` remains `"string"`, or `"PENDING"` now includes unverified fraud-held orders that downstream fulfillment previously assumed were cleared.
3. **Pagination / Sort Default Change:** `GET /v1/transactions` changes default sort order from `DESC` to `ASC` or changes max page size clamping from `100` to `25`.
4. **Timezone / Format Semantics:** `createdAt` remains `string (date-time)`, but backend switches from UTC `Z` to local server offset or truncates milliseconds.
5. **Idempotency / Error Behavior Shift:** `POST /v1/payments` keeps HTTP `200` / `409` codes in spec, but throws `409` on duplicate client keys where it previously returned `200` cached receipt.

### 2.2 How TERRA PRIME Detects Semantic Risks Safely
1. **Context Bundle Assembly (Deterministic):** `api-registry-service` + `code-intelligence-service` collect the exact AST method/DTO diff, Javadoc/docstring/comment changes, validation annotation changes, and recent commit summaries—**only for endpoints that actually changed**.
2. **Semantic Evaluation (`SemanticCompatibilityAgent`):** Evaluates the bundle against a structured rubric (units, currency, timezone, pagination, idempotency, state transitions, null semantics).
3. **Mandatory Evidence & Confidence Contract (Pydantic + Server-Side Validation):**
   ```json
   {
     "semanticRiskDetected": true,
     "category": "UNIT_OR_SCALE_CHANGE",
     "summary": "Field 'amount' changed calculation from BigDecimal dollars to integer minor units (cents).",
     "confidenceScore": 0.86,
     "confidenceBand": "HIGH",
     "evidenceRefs": [
       {"file": "src/main/java/com/acme/pay/PaymentMapper.java", "lines": "42-49", "quote": "dto.setAmount(entity.getAmountCents())"}
     ],
     "verificationStatus": "REQUIRES_HUMAN_VERIFICATION"
   }
   ```
   **Deterministic Post-LLM Validation Guardrails:**
   - Every finding MUST pass Pydantic schema validation (`0.0 <= confidenceScore <= 1.0`, `evidenceRefs` non-empty for `semanticRiskDetected = true`).
   - Deterministic verifier checks that every `evidenceRefs[].file` and line range actually exists in the current scan's changed/inspected artifact manifest; findings with fabricated/unmatched citations are **rejected and dropped** (`hallucinated_citation_dropped` metric + alert).
   - Findings with `confidenceScore < 0.50` are suppressed from primary risk scoring and surfaced only as `LOW_CONFIDENCE_HINT`—**never presented as proven facts**.

---

## 3. Multi-Agent Architecture (Google ADK + Vertex AI)

```mermaid
flowchart TB
    User["Engineer / Release Manager (Command Center)"] -->|"SSE Query"| Orch["ai-orchestrator-service (FastAPI + Google ADK)"]
    PS["Pub/Sub Events (CompatCompleted, TestGenRequested)"] --> Orch

    subgraph Agents["Google ADK Agent Mesh (Read-Only Bounded Tools)"]
        Sup["EngineeringAssistantAgent (Supervisor / Router)"]
        Sem["SemanticCompatibilityAgent"]
        Tst["TestGenerationAgent"]
        Mig["MigrationAdvisorAgent"]
        Rsk["RiskNarrativeAgent"]
    end

    Orch --> Sup
    Orch --> Sem
    Orch --> Tst

    Sup --> Mig
    Sup --> Rsk
    Sup --> Sem

    subgraph Tools["OPA-Authorized Read-Only Tool Layer"]
        T_Reg["Registry & Contract Diff Tool"]
        T_Dep["Neo4j Blast Radius Tool"]
        T_Vec["pgvector Semantic Search Tool"]
        T_Code["Code AST Summary Tool (Sanitized)"]
        T_Risk["Release Risk & History Tool"]
    end

    Agents --> Tools
    Agents -->|"Structured Output"| VAI["Vertex AI (Gemini Flash / Pro)"]
```

### 3.1 Evaluation of Candidate Agents (7 Proposed → 5 Clean ADK Agents)
Note: Candidate agents for *Repository Analysis* and *API Contract Analysis* should **not** be AI agents in the critical path—AST parsing and OpenAPI diffing are handled deterministically by `code-intelligence-service` and `api-registry-service`. Thus our ADK runtime hosts **5 focused agents**:

1. **`SemanticCompatibilityAgent`**
   - **Purpose:** Identify non-structural behavioral/semantic incompatibilities from code & doc diffs.
   - **Inputs:** Sanitized AST diff, OpenAPI diff manifest, endpoint docstrings, historical compat notes.
   - **Outputs:** `SemanticAssessmentResult` (list of findings w/ `evidenceRefs`, `confidenceScore`, `verificationStatus`).
   - **Tools:** `get_contract_diff`, `get_sanitized_code_diff`, `search_similar_findings` (`pgvector`).
   - **Dependencies / Permissions:** Read-only within `tenant_id`; cannot write to repos or approvals.
   - **Model:** Gemini Pro (higher reasoning accuracy) with strict JSON schema output.
   - **Failure / Approval:** On timeout/invalid JSON, mark `semantic_status = FAILED` and let deterministic pipeline continue; findings always require human review.

2. **`TestGenerationAgent`**
   - **Purpose:** Synthesize prioritized Pact consumer-driven contracts and regression tests (JUnit 5/REST Assured, Pytest, Vitest).
   - **Inputs:** Contract diff, affected consumer `CodeReference` patterns, existing Pact/schema fixtures.
   - **Outputs:** `GeneratedTestSuite` (ranked test code drafts + assertions + target framework).
   - **Tools:** `get_contract_diff`, `get_consumer_call_sites`, `get_existing_api_examples`.
   - **Permissions:** Outputs stored in `release.generated_tests` with `review_status = GENERATED`; **never committed directly to customer repos without human approval**.
   - **Model:** Gemini Pro.

3. **`MigrationAdvisorAgent`**
   - **Purpose:** Produce phased API evolution plans (expand-and-contract steps, deprecation timelines, consumer code migration snippets, OpenRewrite Java recipe suggestions).
   - **Inputs:** Breaking/semantic findings, Neo4j consumer inventory (languages/frameworks), service tiers.
   - **Outputs:** `MigrationPlaybook` (producer steps, per-consumer steps, estimated effort).
   - **Tools:** `get_blast_radius`, `get_consumer_tech_stack`, `search_migration_patterns` (`pgvector`).
   - **Model:** Gemini Pro.

4. **`RiskNarrativeAgent`**
   - **Purpose:** Translate deterministic risk scores, blast radius graphs, and semantic findings into concise executive & PR-ready engineering summaries.
   - **Inputs:** `ReleaseAssessment` JSON, deterministic `risk_factors`, semantic findings.
   - **Outputs:** `RiskExplanationSummary` (markdown summary + top 3 action items).
   - **Tools:** Read-only `get_release_assessment`.
   - **Model:** Gemini Flash (fast, cost-effective summarization).

5. **`EngineeringAssistantAgent` (Command Center Supervisor)**
   - **Purpose:** Interactive multi-turn engineering investigation across the entire tenant API ecosystem.
   - **Inputs:** Natural-language query, caller's JWT/ABAC context, conversation history.
   - **Outputs:** Streaming SSE response with inline citations (`[payment-core /v1/payments]`) and optional delegation to `MigrationAdvisorAgent` or `SemanticCompatibilityAgent`.
   - **Tools:** `search_apis` (`pgvector` + Registry), `query_blast_radius` (Neo4j), `get_compatibility_report`, `get_release_status`.
   - **Permissions:** Every tool call propagates caller `actor_id` + `tenant_id` through OPA; restricted repositories are excluded before context reaches Gemini.
   - **Model:** Gemini Flash for routing/simple lookups; Gemini Pro for complex multi-hop reasoning.

---

## 4. Orchestration, Context, Cost & Evaluation Controls

- **Shared Context & Structured Outputs:** ADK session state passes typed Pydantic v2 models between supervisor and sub-agents (`RunContext(tenant_id, actor_id, correlation_id, budget_remaining)`). All agent-to-service outputs use Gemini `response_schema` structured JSON validation.
- **Retry & Timeout Strategy:** Per-LLM-call timeout `20s`, max 2 retries on transient Vertex AI `429/503`, circuit breaker opens after 5 consecutive failures so deterministic releases are never blocked by Vertex AI outages.
- **Token & Cost Management:**
  - Hard per-run cap (`max_input_tokens = 32,000`, `max_output_tokens = 4,096`).
  - Daily per-tenant token quota tracked in Redis + Postgres `agent_runs`.
  - Context pruning: strip boilerplate imports/getters before passing AST diffs to Gemini.
- **Evaluation & Auditability:**
  - Offline CI golden suite (50+ labeled breaking/semantic/benign API change fixtures) measuring precision, recall, hallucinated citation rate (`must be 0%`), and schema adherence.
  - Every `agent_runs` and `agent_tool_calls` record persists model ID, token counts, OPA decision, and output hash for compliance audits.
