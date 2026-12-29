-- Stage 2 Migration: Multi-tenant identity, teams, memberships, RLS, and immutable audit logging

CREATE TABLE IF NOT EXISTS platform.tenants (
    id UUID PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(200) NOT NULL,
    status VARCHAR(24) NOT NULL CHECK (status IN ('PROVISIONING', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED')),
    plan_tier VARCHAR(32) NOT NULL DEFAULT 'MVP_PRO',
    config JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_by VARCHAR(120) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS platform.tenant_members (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES platform.tenants(id) ON DELETE CASCADE,
    user_id VARCHAR(120) NOT NULL,
    email VARCHAR(255) NOT NULL,
    display_name VARCHAR(200),
    role VARCHAR(32) NOT NULL CHECK (role IN ('ORG_ADMIN', 'ENGINEER', 'VIEWER')),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REMOVED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_tenant_member UNIQUE (tenant_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_tenant_members_tenant ON platform.tenant_members(tenant_id, status);
CREATE INDEX IF NOT EXISTS idx_tenant_members_user ON platform.tenant_members(user_id, status);

CREATE TABLE IF NOT EXISTS platform.teams (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES platform.tenants(id) ON DELETE CASCADE,
    slug VARCHAR(80) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description TEXT,
    owner_user_id VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_team_tenant_slug UNIQUE (tenant_id, slug)
);

CREATE INDEX IF NOT EXISTS idx_teams_tenant ON platform.teams(tenant_id);

CREATE TABLE IF NOT EXISTS platform.team_members (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES platform.tenants(id) ON DELETE CASCADE,
    team_id UUID NOT NULL REFERENCES platform.teams(id) ON DELETE CASCADE,
    user_id VARCHAR(120) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'MEMBER',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_team_member UNIQUE (team_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_team_members_tenant ON platform.team_members(tenant_id, team_id);

CREATE TABLE IF NOT EXISTS platform.audit_logs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    actor_id VARCHAR(120) NOT NULL,
    actor_type VARCHAR(24) NOT NULL CHECK (actor_type IN ('HUMAN', 'SERVICE', 'AGENT')),
    action VARCHAR(120) NOT NULL,
    resource_type VARCHAR(80) NOT NULL,
    resource_id VARCHAR(120) NOT NULL,
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILURE')),
    correlation_id VARCHAR(120) NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_time ON platform.audit_logs(tenant_id, recorded_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_logs_actor ON platform.audit_logs(tenant_id, actor_id);

-- Enforce immutability of historical audit records even against table owners
CREATE OR REPLACE FUNCTION platform.prevent_audit_log_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Audit logs are immutable and cannot be updated or deleted';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_audit_logs_immutable ON platform.audit_logs;
CREATE TRIGGER trg_audit_logs_immutable
    BEFORE UPDATE OR DELETE ON platform.audit_logs
    FOR EACH ROW
    EXECUTE FUNCTION platform.prevent_audit_log_mutation();

-- Helper function reading transaction-local tenant UUID safely (returns NULL if unset/blank)
CREATE OR REPLACE FUNCTION platform.current_tenant_uuid()
RETURNS UUID AS $$
    SELECT NULLIF(current_setting('app.current_tenant_id', true), '')::uuid;
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION platform.current_user_text()
RETURNS TEXT AS $$
    SELECT NULLIF(current_setting('app.current_user_id', true), '');
$$ LANGUAGE sql STABLE;

-- Enable & force PostgreSQL Row-Level Security on all platform tables
ALTER TABLE platform.tenants ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.tenants FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_tenants ON platform.tenants;
CREATE POLICY tenant_isolation_tenants ON platform.tenants
    USING (
        id = platform.current_tenant_uuid()
        OR (
            platform.current_user_text() IS NOT NULL
            AND EXISTS (
                SELECT 1
                FROM platform.tenant_members m
                WHERE m.tenant_id = tenants.id
                  AND m.user_id = platform.current_user_text()
                  AND m.status = 'ACTIVE'
            )
        )
    )
    WITH CHECK (id = platform.current_tenant_uuid());

ALTER TABLE platform.tenant_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.tenant_members FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_tenant_members ON platform.tenant_members;
CREATE POLICY tenant_isolation_tenant_members ON platform.tenant_members
    USING (
        tenant_id = platform.current_tenant_uuid()
        OR (
            platform.current_user_text() IS NOT NULL
            AND user_id = platform.current_user_text()
            AND status = 'ACTIVE'
        )
    )
    WITH CHECK (tenant_id = platform.current_tenant_uuid());

ALTER TABLE platform.teams ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.teams FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_teams ON platform.teams;
CREATE POLICY tenant_isolation_teams ON platform.teams
    USING (tenant_id = platform.current_tenant_uuid())
    WITH CHECK (tenant_id = platform.current_tenant_uuid());

ALTER TABLE platform.team_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.team_members FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_team_members ON platform.team_members;
CREATE POLICY tenant_isolation_team_members ON platform.team_members
    USING (tenant_id = platform.current_tenant_uuid())
    WITH CHECK (tenant_id = platform.current_tenant_uuid());

ALTER TABLE platform.audit_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.audit_logs FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_audit_logs ON platform.audit_logs;
CREATE POLICY tenant_isolation_audit_logs ON platform.audit_logs
    USING (tenant_id = platform.current_tenant_uuid())
    WITH CHECK (tenant_id = platform.current_tenant_uuid());

ALTER TABLE platform.outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.outbox_events FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_outbox_events ON platform.outbox_events;
CREATE POLICY tenant_isolation_outbox_events ON platform.outbox_events
    USING (tenant_id = platform.current_tenant_uuid())
    WITH CHECK (tenant_id = platform.current_tenant_uuid());

-- Least-privilege permissions for application role (when present)
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_platform_app') THEN
        GRANT USAGE ON SCHEMA platform TO terra_platform_app;
        GRANT SELECT, INSERT, UPDATE ON platform.tenants TO terra_platform_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON platform.tenant_members TO terra_platform_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON platform.teams TO terra_platform_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON platform.team_members TO terra_platform_app;
        GRANT SELECT, INSERT ON platform.audit_logs TO terra_platform_app;
        GRANT SELECT, INSERT, UPDATE ON platform.outbox_events TO terra_platform_app;
        GRANT SELECT, INSERT ON platform.processed_events TO terra_platform_app;
        GRANT EXECUTE ON FUNCTION platform.current_tenant_uuid() TO terra_platform_app;
        GRANT EXECUTE ON FUNCTION platform.current_user_text() TO terra_platform_app;
    END IF;
END $$;
