-- Stage 5 Migration: Source-code provenance, discovery source metadata, and duplicate endpoint candidate indexing

ALTER TABLE registry.services
    ADD COLUMN IF NOT EXISTS repository_id UUID NULL,
    ADD COLUMN IF NOT EXISTS primary_language VARCHAR(32) NULL,
    ADD COLUMN IF NOT EXISTS discovery_source VARCHAR(32) NOT NULL DEFAULT 'MANUAL'
        CHECK (discovery_source IN ('MANUAL', 'CODE_INTELLIGENCE'));

CREATE INDEX IF NOT EXISTS idx_registry_services_tenant_repo
    ON registry.services (tenant_id, repository_id)
    WHERE repository_id IS NOT NULL;

ALTER TABLE registry.apis
    ADD COLUMN IF NOT EXISTS discovery_source VARCHAR(32) NOT NULL DEFAULT 'MANUAL'
        CHECK (discovery_source IN ('MANUAL', 'CODE_INTELLIGENCE')),
    ADD COLUMN IF NOT EXISTS source_repository_id UUID NULL;

ALTER TABLE registry.api_versions
    ADD COLUMN IF NOT EXISTS git_commit_sha VARCHAR(64) NULL,
    ADD COLUMN IF NOT EXISTS git_branch VARCHAR(255) NULL,
    ADD COLUMN IF NOT EXISTS spec_source VARCHAR(32) NOT NULL DEFAULT 'MANUAL_UPLOAD'
        CHECK (spec_source IN ('MANUAL_UPLOAD', 'EXTRACTED_AST', 'REPO_OPENAPI')),
    ADD COLUMN IF NOT EXISTS source_evidence JSONB NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE registry.api_endpoints
    ADD COLUMN IF NOT EXISTS source_file VARCHAR(1000) NULL,
    ADD COLUMN IF NOT EXISTS source_line INT NULL,
    ADD COLUMN IF NOT EXISTS extraction_confidence VARCHAR(16) NULL;

CREATE INDEX IF NOT EXISTS idx_registry_endpoints_tenant_route
    ON registry.api_endpoints (tenant_id, http_method, path);
