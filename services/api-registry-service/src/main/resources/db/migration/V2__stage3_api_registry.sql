-- Stage 3 Migration: API Registry domain tables, immutable versions, endpoints, RLS, and least-privilege grants

CREATE TABLE IF NOT EXISTS registry.services (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    description TEXT,
    owner_team_id UUID,
    owner_user_id VARCHAR(120) NOT NULL,
    owner_contact VARCHAR(255),
    criticality_tier VARCHAR(16) NOT NULL DEFAULT 'TIER_2'
        CHECK (criticality_tier IN ('TIER_1', 'TIER_2', 'TIER_3')),
    lifecycle_status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE'
        CHECK (lifecycle_status IN ('PROVISIONING', 'ACTIVE', 'DEPRECATED', 'RETIRED')),
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_registry_services_tenant_slug UNIQUE (tenant_id, slug),
    CONSTRAINT uq_registry_services_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_registry_services_tenant_status
    ON registry.services (tenant_id, lifecycle_status, updated_at DESC);

CREATE TABLE IF NOT EXISTS registry.apis (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    service_id UUID NOT NULL,
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    description TEXT,
    api_type VARCHAR(24) NOT NULL DEFAULT 'REST'
        CHECK (api_type IN ('REST')),
    lifecycle_status VARCHAR(24) NOT NULL DEFAULT 'DRAFT'
        CHECK (lifecycle_status IN ('DRAFT', 'ACTIVE', 'DEPRECATED', 'SUNSET', 'RETIRED')),
    owner_team_id UUID,
    owner_user_id VARCHAR(120) NOT NULL,
    owner_contact VARCHAR(255),
    latest_version_id UUID,
    latest_version_label VARCHAR(80),
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_registry_apis_service_same_tenant
        FOREIGN KEY (tenant_id, service_id) REFERENCES registry.services (tenant_id, id),
    CONSTRAINT uq_registry_apis_tenant_slug UNIQUE (tenant_id, slug),
    CONSTRAINT uq_registry_apis_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_registry_apis_tenant_service
    ON registry.apis (tenant_id, service_id, lifecycle_status, updated_at DESC);

CREATE TABLE IF NOT EXISTS registry.api_versions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    api_id UUID NOT NULL,
    version_label VARCHAR(80) NOT NULL,
    source_openapi_version VARCHAR(32) NOT NULL,
    canonical_openapi_version VARCHAR(32) NOT NULL,
    source_format VARCHAR(16) NOT NULL CHECK (source_format IN ('JSON', 'YAML')),
    source_spec TEXT NOT NULL,
    normalized_spec JSONB NOT NULL,
    content_hash CHAR(64) NOT NULL,
    validation_status VARCHAR(32) NOT NULL
        CHECK (validation_status IN ('VALID', 'VALID_WITH_WARNINGS')),
    validation_warnings JSONB NOT NULL DEFAULT '[]'::jsonb,
    endpoint_count INT NOT NULL DEFAULT 0,
    created_by VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_registry_versions_api_same_tenant
        FOREIGN KEY (tenant_id, api_id) REFERENCES registry.apis (tenant_id, id),
    CONSTRAINT uq_registry_versions_api_label UNIQUE (tenant_id, api_id, version_label),
    CONSTRAINT uq_registry_versions_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX IF NOT EXISTS idx_registry_versions_tenant_api_time
    ON registry.api_versions (tenant_id, api_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_registry_versions_hash
    ON registry.api_versions (tenant_id, api_id, content_hash);

-- Enforce immutability of committed API version specifications
CREATE OR REPLACE FUNCTION registry.prevent_api_version_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'API version specifications are immutable and cannot be updated or deleted';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_api_versions_immutable ON registry.api_versions;
CREATE TRIGGER trg_api_versions_immutable
    BEFORE UPDATE OR DELETE ON registry.api_versions
    FOR EACH ROW
    EXECUTE FUNCTION registry.prevent_api_version_mutation();

CREATE TABLE IF NOT EXISTS registry.api_endpoints (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    api_id UUID NOT NULL,
    api_version_id UUID NOT NULL,
    path VARCHAR(512) NOT NULL,
    http_method VARCHAR(16) NOT NULL,
    operation_id VARCHAR(200),
    summary VARCHAR(500),
    description TEXT,
    tags JSONB NOT NULL DEFAULT '[]'::jsonb,
    deprecated BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_registry_endpoints_version_same_tenant
        FOREIGN KEY (tenant_id, api_version_id) REFERENCES registry.api_versions (tenant_id, id),
    CONSTRAINT fk_registry_endpoints_api_same_tenant
        FOREIGN KEY (tenant_id, api_id) REFERENCES registry.apis (tenant_id, id),
    CONSTRAINT uq_registry_endpoints_op UNIQUE (tenant_id, api_version_id, path, http_method)
);

CREATE INDEX IF NOT EXISTS idx_registry_endpoints_version
    ON registry.api_endpoints (tenant_id, api_version_id, path, http_method);

CREATE INDEX IF NOT EXISTS idx_registry_outbox_unpublished
    ON registry.outbox_events (published_at, created_at)
    WHERE published_at IS NULL;

-- Helper functions reading transaction-local tenant/user GUCs safely
CREATE OR REPLACE FUNCTION registry.current_tenant_uuid()
RETURNS UUID AS $$
    SELECT NULLIF(current_setting('app.current_tenant_id', true), '')::uuid;
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION registry.current_user_text()
RETURNS TEXT AS $$
    SELECT NULLIF(current_setting('app.current_user_id', true), '');
$$ LANGUAGE sql STABLE;

-- Enable and force PostgreSQL Row-Level Security across all registry tables
ALTER TABLE registry.services ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.services FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_registry_services ON registry.services;
CREATE POLICY tenant_isolation_registry_services ON registry.services
    USING (tenant_id = registry.current_tenant_uuid())
    WITH CHECK (tenant_id = registry.current_tenant_uuid());

ALTER TABLE registry.apis ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.apis FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_registry_apis ON registry.apis;
CREATE POLICY tenant_isolation_registry_apis ON registry.apis
    USING (tenant_id = registry.current_tenant_uuid())
    WITH CHECK (tenant_id = registry.current_tenant_uuid());

ALTER TABLE registry.api_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.api_versions FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_registry_api_versions ON registry.api_versions;
CREATE POLICY tenant_isolation_registry_api_versions ON registry.api_versions
    USING (tenant_id = registry.current_tenant_uuid())
    WITH CHECK (tenant_id = registry.current_tenant_uuid());

ALTER TABLE registry.api_endpoints ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.api_endpoints FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_registry_api_endpoints ON registry.api_endpoints;
CREATE POLICY tenant_isolation_registry_api_endpoints ON registry.api_endpoints
    USING (tenant_id = registry.current_tenant_uuid())
    WITH CHECK (tenant_id = registry.current_tenant_uuid());

ALTER TABLE registry.outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE registry.outbox_events FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_registry_outbox_events ON registry.outbox_events;
CREATE POLICY tenant_isolation_registry_outbox_events ON registry.outbox_events
    USING (tenant_id = registry.current_tenant_uuid())
    WITH CHECK (tenant_id = registry.current_tenant_uuid());

-- Least-privilege permissions for runtime role terra_registry_app
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_registry_app') THEN
        GRANT USAGE ON SCHEMA registry TO terra_registry_app;
        GRANT USAGE ON SCHEMA compatibility TO terra_registry_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON registry.services TO terra_registry_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON registry.apis TO terra_registry_app;
        GRANT SELECT, INSERT ON registry.api_versions TO terra_registry_app;
        GRANT SELECT, INSERT ON registry.api_endpoints TO terra_registry_app;
        GRANT SELECT, INSERT, UPDATE ON registry.outbox_events TO terra_registry_app;
        GRANT SELECT, INSERT ON registry.processed_events TO terra_registry_app;
        GRANT EXECUTE ON FUNCTION registry.current_tenant_uuid() TO terra_registry_app;
        GRANT EXECUTE ON FUNCTION registry.current_user_text() TO terra_registry_app;
    END IF;
END $$;
