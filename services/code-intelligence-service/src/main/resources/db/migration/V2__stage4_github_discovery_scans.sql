-- Stage 4 Migration: GitHub App installations, repository discovery, scan jobs, webhook deduplication, RLS, and least-privilege grants

-- ==============================================================================
-- 1. GitHub App / SCM Installations
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.github_installations (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    provider VARCHAR(32) NOT NULL
        CHECK (provider IN ('GITHUB', 'SAMPLE', 'GITLAB', 'BITBUCKET')),
    external_installation_id BIGINT NOT NULL,
    account_login VARCHAR(200) NOT NULL,
    account_type VARCHAR(32) NOT NULL
        CHECK (account_type IN ('ORGANIZATION', 'USER', 'SAMPLE_ORG')),
    api_base_url VARCHAR(500) NOT NULL,
    repository_selection VARCHAR(32) NOT NULL DEFAULT 'SELECTED'
        CHECK (repository_selection IN ('ALL', 'SELECTED')),
    permissions JSONB NOT NULL DEFAULT '{}'::jsonb,
    installation_status VARCHAR(32) NOT NULL
        CHECK (installation_status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'REVOKED', 'DELETED')),
    created_by VARCHAR(120) NOT NULL,
    suspended_at TIMESTAMPTZ NULL,
    last_synced_at TIMESTAMPTZ NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_code_intel_installations_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_code_intel_installations_tenant_ext UNIQUE (tenant_id, provider, external_installation_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_code_intel_active_external_install
    ON code_intel.github_installations (provider, external_installation_id)
    WHERE installation_status <> 'DELETED';

CREATE INDEX IF NOT EXISTS idx_code_intel_installations_tenant_status
    ON code_intel.github_installations (tenant_id, installation_status, updated_at DESC);

-- ==============================================================================
-- 2. GitHub App Installation OAuth/Setup State Nonces (CSRF & Tenant Binding)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.github_install_states (
    state_nonce VARCHAR(128) PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id VARCHAR(120) NOT NULL,
    provider VARCHAR(32) NOT NULL
        CHECK (provider IN ('GITHUB', 'SAMPLE', 'GITLAB', 'BITBUCKET')),
    api_base_url VARCHAR(500) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_code_intel_install_states_tenant
    ON code_intel.github_install_states (tenant_id, expires_at DESC);

-- ==============================================================================
-- 3. Connected Repositories & Branches
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.repositories (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    installation_id UUID NOT NULL,
    provider VARCHAR(32) NOT NULL
        CHECK (provider IN ('GITHUB', 'SAMPLE', 'GITLAB', 'BITBUCKET')),
    external_repository_id BIGINT NOT NULL,
    owner VARCHAR(200) NOT NULL,
    name VARCHAR(200) NOT NULL,
    full_name VARCHAR(400) NOT NULL,
    description TEXT,
    default_branch VARCHAR(200) NOT NULL,
    visibility VARCHAR(32) NOT NULL
        CHECK (visibility IN ('PUBLIC', 'PRIVATE', 'INTERNAL', 'RESTRICTED')),
    archived BOOLEAN NOT NULL DEFAULT false,
    html_url VARCHAR(1000) NOT NULL,
    is_sample BOOLEAN NOT NULL DEFAULT false,
    last_synced_at TIMESTAMPTZ NULL,
    connection_status VARCHAR(32) NOT NULL
        CHECK (connection_status IN ('PENDING', 'CONNECTED', 'SYNCING', 'DISCONNECTED', 'ACCESS_REVOKED', 'ERROR')),
    last_error TEXT,
    owner_user_id VARCHAR(120) NOT NULL,
    owner_team_id UUID NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_code_intel_repos_installation_same_tenant
        FOREIGN KEY (tenant_id, installation_id)
        REFERENCES code_intel.github_installations (tenant_id, id),
    CONSTRAINT uq_code_intel_repos_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_code_intel_repos_tenant_ext UNIQUE (tenant_id, provider, external_repository_id),
    CONSTRAINT uq_code_intel_repos_tenant_fullname UNIQUE (tenant_id, provider, full_name)
);

CREATE INDEX IF NOT EXISTS idx_code_intel_repositories_tenant_status
    ON code_intel.repositories (tenant_id, connection_status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_code_intel_repositories_tenant_install
    ON code_intel.repositories (tenant_id, installation_id);

CREATE TABLE IF NOT EXISTS code_intel.repository_branches (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    name VARCHAR(255) NOT NULL,
    latest_commit_sha VARCHAR(64) NOT NULL,
    is_default BOOLEAN NOT NULL DEFAULT false,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_code_intel_branches_repo_same_tenant
        FOREIGN KEY (tenant_id, repository_id)
        REFERENCES code_intel.repositories (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT uq_code_intel_branches_repo_name UNIQUE (tenant_id, repository_id, name)
);

CREATE INDEX IF NOT EXISTS idx_code_intel_branches_repo
    ON code_intel.repository_branches (tenant_id, repository_id, is_default DESC, name ASC);

-- ==============================================================================
-- 4. Scan Jobs (Orchestration Foundation — AST Extraction belongs to Stage 5)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.repository_scan_jobs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    scan_type VARCHAR(24) NOT NULL
        CHECK (scan_type IN ('FULL', 'INCREMENTAL')),
    requested_by VARCHAR(120) NOT NULL,
    requested_commit_sha VARCHAR(64) NOT NULL,
    base_commit_sha VARCHAR(64) NULL,
    branch VARCHAR(255) NOT NULL,
    pr_number INT NULL,
    changed_files JSONB NOT NULL DEFAULT '[]'::jsonb,
    idempotency_key VARCHAR(160) NULL,
    delivery_id VARCHAR(128) NULL,
    status VARCHAR(24) NOT NULL
        CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    priority INT NOT NULL DEFAULT 5 CHECK (priority BETWEEN 1 AND 10),
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 3,
    correlation_id VARCHAR(120) NOT NULL,
    preparation_summary JSONB NOT NULL DEFAULT '{}'::jsonb,
    failure_reason TEXT,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at TIMESTAMPTZ NULL,
    completed_at TIMESTAMPTZ NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_code_intel_scans_repo_same_tenant
        FOREIGN KEY (tenant_id, repository_id)
        REFERENCES code_intel.repositories (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_code_intel_scan_jobs_tenant_repo_time
    ON code_intel.repository_scan_jobs (tenant_id, repository_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_code_intel_scan_jobs_tenant_status_time
    ON code_intel.repository_scan_jobs (tenant_id, status, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_code_intel_active_scan_dedup
    ON code_intel.repository_scan_jobs (
        tenant_id,
        repository_id,
        scan_type,
        requested_commit_sha,
        COALESCE(base_commit_sha, '')
    )
    WHERE status IN ('QUEUED', 'RUNNING');

CREATE UNIQUE INDEX IF NOT EXISTS uq_code_intel_scan_idempotency
    ON code_intel.repository_scan_jobs (tenant_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- ==============================================================================
-- 5. Durable Webhook Delivery Deduplication
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.webhook_deliveries (
    delivery_id VARCHAR(128) PRIMARY KEY,
    tenant_id UUID NULL,
    provider VARCHAR(32) NOT NULL DEFAULT 'GITHUB',
    event_type VARCHAR(80) NOT NULL,
    action VARCHAR(80) NULL,
    external_installation_id BIGINT NULL,
    payload_sha256 CHAR(64) NOT NULL,
    processing_status VARCHAR(32) NOT NULL
        CHECK (processing_status IN (
            'RECEIVED',
            'PROCESSED',
            'IGNORED_UNSUPPORTED',
            'IGNORED_UNKNOWN_INSTALLATION',
            'FAILED'
        )),
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ NULL,
    failure_reason TEXT
);

CREATE INDEX IF NOT EXISTS idx_code_intel_webhook_deliveries_tenant_time
    ON code_intel.webhook_deliveries (tenant_id, received_at DESC);

CREATE INDEX IF NOT EXISTS idx_code_intel_outbox_unpublished
    ON code_intel.outbox_events (published_at, created_at)
    WHERE published_at IS NULL;

-- ==============================================================================
-- 6. Helper Functions & Security Definer Routing (No Cross-Tenant Leakage)
-- ==============================================================================
CREATE OR REPLACE FUNCTION code_intel.current_tenant_uuid()
RETURNS UUID AS $$
    SELECT NULLIF(current_setting('app.current_tenant_id', true), '')::uuid;
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION code_intel.current_user_text()
RETURNS TEXT AS $$
    SELECT NULLIF(current_setting('app.current_user_id', true), '');
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION code_intel.is_webhook_ingestion()
RETURNS BOOLEAN AS $$
    SELECT current_setting('app.webhook_ingestion', true) = 'true';
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION code_intel.resolve_installation_routing(
    p_provider VARCHAR,
    p_external_installation_id BIGINT
)
RETURNS TABLE (
    installation_id UUID,
    tenant_id UUID,
    installation_status VARCHAR,
    api_base_url VARCHAR
)
SECURITY DEFINER
SET search_path = code_intel, pg_temp
AS $$
BEGIN
    RETURN QUERY
    SELECT i.id, i.tenant_id, i.installation_status, i.api_base_url
    FROM code_intel.github_installations i
    WHERE i.provider = p_provider
      AND i.external_installation_id = p_external_installation_id
      AND i.installation_status <> 'DELETED'
    ORDER BY i.updated_at DESC
    LIMIT 1;
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE FUNCTION code_intel.installation_claimed_by_other_tenant(
    p_provider VARCHAR,
    p_external_installation_id BIGINT,
    p_tenant_id UUID
)
RETURNS BOOLEAN
SECURITY DEFINER
SET search_path = code_intel, pg_temp
AS $$
BEGIN
    RETURN EXISTS (
        SELECT 1
        FROM code_intel.github_installations i
        WHERE i.provider = p_provider
          AND i.external_installation_id = p_external_installation_id
          AND i.installation_status <> 'DELETED'
          AND i.tenant_id <> p_tenant_id
    );
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE FUNCTION code_intel.fetch_unpublished_outbox_events(p_limit INT)
RETURNS TABLE (
    id UUID,
    tenant_id UUID,
    aggregate_type VARCHAR,
    aggregate_id UUID,
    event_type VARCHAR,
    payload JSONB,
    correlation_id VARCHAR,
    retry_count INT
)
SECURITY DEFINER
SET search_path = code_intel, pg_temp
AS $$
BEGIN
    RETURN QUERY
    SELECT o.id, o.tenant_id, o.aggregate_type, o.aggregate_id, o.event_type, o.payload, o.correlation_id, o.retry_count
    FROM code_intel.outbox_events o
    WHERE o.published_at IS NULL
      AND o.retry_count < 10
    ORDER BY o.created_at ASC
    LIMIT GREATEST(p_limit, 1);
END;
$$ LANGUAGE plpgsql STABLE;

-- ==============================================================================
-- 7. Enable and Force Row-Level Security (RLS) Across All Tenant Tables
-- ==============================================================================
ALTER TABLE code_intel.github_installations ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.github_installations FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_installations ON code_intel.github_installations;
CREATE POLICY tenant_isolation_code_intel_installations ON code_intel.github_installations
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.github_install_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.github_install_states FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_install_states ON code_intel.github_install_states;
CREATE POLICY tenant_isolation_code_intel_install_states ON code_intel.github_install_states
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.repositories ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.repositories FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_repositories ON code_intel.repositories;
CREATE POLICY tenant_isolation_code_intel_repositories ON code_intel.repositories
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.repository_branches ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.repository_branches FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_branches ON code_intel.repository_branches;
CREATE POLICY tenant_isolation_code_intel_branches ON code_intel.repository_branches
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.repository_scan_jobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.repository_scan_jobs FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_scan_jobs ON code_intel.repository_scan_jobs;
CREATE POLICY tenant_isolation_code_intel_scan_jobs ON code_intel.repository_scan_jobs
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.webhook_deliveries ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.webhook_deliveries FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_webhook_deliveries ON code_intel.webhook_deliveries;
CREATE POLICY tenant_isolation_code_intel_webhook_deliveries ON code_intel.webhook_deliveries
    USING (
        code_intel.is_webhook_ingestion()
        OR (tenant_id IS NOT NULL AND tenant_id = code_intel.current_tenant_uuid())
    )
    WITH CHECK (
        code_intel.is_webhook_ingestion()
        OR (tenant_id IS NOT NULL AND tenant_id = code_intel.current_tenant_uuid())
    );

ALTER TABLE code_intel.outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.outbox_events FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_outbox_events ON code_intel.outbox_events;
CREATE POLICY tenant_isolation_code_intel_outbox_events ON code_intel.outbox_events
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

-- ==============================================================================
-- 8. Least-Privilege Permissions for Runtime Role terra_code_intel_app
-- ==============================================================================
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_code_intel_app') THEN
        GRANT USAGE ON SCHEMA code_intel TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.github_installations TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.github_install_states TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.repositories TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON code_intel.repository_branches TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.repository_scan_jobs TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.webhook_deliveries TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE ON code_intel.outbox_events TO terra_code_intel_app;
        GRANT SELECT, INSERT ON code_intel.processed_events TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.current_tenant_uuid() TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.current_user_text() TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.is_webhook_ingestion() TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.resolve_installation_routing(VARCHAR, BIGINT) TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.installation_claimed_by_other_tenant(VARCHAR, BIGINT, UUID) TO terra_code_intel_app;
        GRANT EXECUTE ON FUNCTION code_intel.fetch_unpublished_outbox_events(INT) TO terra_code_intel_app;
    END IF;
END $$;