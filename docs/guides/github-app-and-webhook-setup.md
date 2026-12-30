# TERRA PRIME — GitHub App & Webhook Setup Guide (Stage 4)

> **Scope:** Stage 4 establishes GitHub App integration, `SourceControlConnector` SPI, HMAC-SHA256 webhook verification, repository discovery/synchronization, and scan job orchestration. AST parsing and API extraction execute in **Stage 5**.

---

## 1. Supported GitHub Environments

- **GitHub.com** (`apiBaseUrl = https://api.github.com`, `webBaseUrl = https://github.com`)
- **GitHub Enterprise Cloud (GHEC)** (organization/enterprise-scoped endpoints)
- **Cloud-reachable GitHub Enterprise Server (GHES)** over HTTPS (configurable per installation via `apiBaseUrl` and `webBaseUrl`)

---

## 2. Creating the GitHub App

Create a GitHub App under **Settings → Developer settings → GitHub Apps → New GitHub App**.

### 2.1 General Settings & Callback URLs
- **GitHub App name:** e.g. `terra-prime-local` (or org-specific name matching `GITHUB_APP_SLUG`)
- **Homepage URL:** `http://localhost:5173` (or your deployed TERRA PRIME URL)
- **Callback URL:**
  - Local SPA direct callback: `http://localhost:5173/source-control/github/callback`
  - Or via `api-gateway` redirector: `http://localhost:8080/api/v1/repositories/connections/github/callback` (forwards to `GITHUB_CALLBACK_URL`)
- **Setup URL (optional):** Same as Callback URL; check **Redirect on update** so installation permission changes return cleanly.
- **Request user authorization (OAuth) during installation:** Unchecked (TERRA PRIME authenticates users via Keycloak OIDC/PKCE BFF and binds the installation via a signed, single-use `state` nonce).

### 2.2 Least-Privilege Permissions
Configure **only** the following permissions:

| Category | Permission | Access Level | Purpose |
| :--- | :--- | :--- | :--- |
| Repository | **Contents** | `Read-only` | Fetch repository metadata, branches, and commit history |
| Repository | **Metadata** | `Read-only` | List accessible installation repositories |
| Repository | **Pull requests** | `Read & write` | Retrieve PR head/base metadata (and future advisory comments) |
| Repository | **Checks** | `Read & write` | Publish advisory PR status checks |

Do **not** grant write access to repository contents, administration, workflows, or deployment environments.

### 2.3 Webhook Configuration
- **Active:** Checked
- **Webhook URL:**
  - Production / tunneled local: `https://<your-gateway-host>/webhooks/github`
  - Local Docker / direct service test: `http://localhost:8080/webhooks/github` (or `http://localhost:8083/webhooks/github`)
- **Webhook secret:** High-entropy secret matching `GITHUB_WEBHOOK_SECRET` (or `GITHUB_WEBHOOK_SECRET_REF` in Google Secret Manager)
- **SSL verification:** Enabled in production
- **Subscribe to events:**
  - `Installation` (`installation`)
  - `Installation repositories` (`installation_repositories`)
  - `Repository` (`repository`)
  - `Push` (`push`)
  - `Pull request` (`pull_request`)

---

## 3. Private Key & Secret Management

Never commit private keys (`.pem`) or webhook secrets to Git.

### Production (Google Secret Manager)
Store the GitHub App private key and webhook secret in Google Secret Manager and configure references:
```bash
GITHUB_APP_ID=123456
GITHUB_APP_SLUG=terra-prime-prod
GITHUB_APP_PRIVATE_KEY_SECRET_REF=sm://projects/<gcp-project>/secrets/github-app-private-key/versions/latest
GITHUB_WEBHOOK_SECRET_REF=sm://projects/<gcp-project>/secrets/github-webhook-secret/versions/latest
```

### Local Development
Inject secrets via `.env` (git-ignored) or omit the GitHub private key and use the built-in `SampleRepositoryConnector`:
```bash
SAMPLE_CONNECTOR_ENABLED=true
PUBSUB_ENABLED=true
PUBSUB_EMULATOR_HOST=localhost:8085
GCP_PROJECT_ID=terra-prime-local
```

`GitHubAppAuthenticator` mints RS256 App JWTs (valid 9 minutes) and exchanges them for short-lived installation access tokens cached in memory only until `expires_at - 60s`. Tokens are immediately invalidated on `installation.deleted`, `installation.suspend`, or HTTP `401`/`403` responses, and are never logged or returned to the frontend.

---

## 4. Webhook Security & Replay Protection

`POST /webhooks/github` enforces:
1. Bounded raw stream read (`max-webhook-body-bytes`, default 5 MiB → `413 Payload Too Large`).
2. Constant-time HMAC-SHA256 verification of `X-Hub-Signature-256` against the raw request bytes (`401 Unauthorized` if missing/invalid/tampered).
3. Required `X-GitHub-Event` and `X-GitHub-Delivery` headers (`400 Bad Request` if missing/malformed).
4. Durable deduplication in `code_intel.webhook_deliveries` (`ON CONFLICT (delivery_id) DO NOTHING`); duplicate/replayed deliveries return `200 OK (DUPLICATE_IGNORED)` without creating duplicate scan jobs.
5. Tenant resolution strictly from persisted `code_intel.github_installations` mappings (`code_intel.resolve_installation_routing`) — payload `tenant_id` fields are never trusted.
6. Atomic persistence of domain updates, scan jobs, and `code_intel.outbox_events` before returning `202 Accepted`.

---

## 5. Local Sample Repository Connector

For offline local development and deterministic CI without GitHub credentials:
1. Ensure `SAMPLE_CONNECTOR_ENABLED=true`.
2. Sign in as `org-admin` (`admin@acme.local`), navigate to **Source Control → Connect**, and click **Connect Sample Repository Connector**.
3. `SampleRepositoryConnector` loads committed fixtures from `classpath:fixtures/sample-scm/sample-repositories.json` (`acme-payments-service`, `acme-billing-python`, `acme-checkout-web-ts`).
4. Sample installations and repositories are explicitly badged `SAMPLE DATA` in both API responses (`"sample": true`) and the UI, and are never used as a silent fallback when a real `GITHUB` connection fails.
