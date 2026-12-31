-- Stage 5 Migration: Incremental file hash cache, extracted API/DTO/call-site symbols, PARTIAL_FAILURE status, RLS, and least-privilege grants

-- ==============================================================================
-- 1. Allow PARTIAL_FAILURE scan job status when malformed files fail alongside valid extraction
-- ==============================================================================
ALTER TABLE code_intel.repository_scan_jobs
    DROP CONSTRAINT IF EXISTS repository_scan_jobs_status_check;

ALTER TABLE code_intel.repository_scan_jobs
    ADD CONSTRAINT repository_scan_jobs_status_check
        CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'PARTIAL_FAILURE', 'FAILED', 'CANCELLED'));

-- ==============================================================================
-- 2. Incremental File Content Hash Cache
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.scan_file_hashes (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    file_path VARCHAR(1000) NOT NULL,
    language VARCHAR(32) NOT NULL
        CHECK (language IN ('JAVA', 'PYTHON', 'TYPESCRIPT', 'JAVASCRIPT', 'OPENAPI', 'UNKNOWN')),
    content_sha256 CHAR(64) NOT NULL,
    blob_sha VARCHAR(128) NULL,
    last_commit_sha VARCHAR(64) NOT NULL,
    last_scan_job_id UUID NULL,
    parse_status VARCHAR(32) NOT NULL
        CHECK (parse_status IN ('PARSED', 'UNSUPPORTED', 'FAILED')),
    extracted_summary_hash CHAR(64) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_code_intel_file_hashes_repo_same_tenant
        FOREIGN KEY (tenant_id, repository_id)
        REFERENCES code_intel.repositories (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT uq_code_intel_file_hashes_repo_path
        UNIQUE (tenant_id, repository_id, file_path)
);

CREATE INDEX IF NOT EXISTS idx_code_intel_file_hashes_tenant_repo
    ON code_intel.scan_file_hashes (tenant_id, repository_id, parse_status);

-- ==============================================================================
-- 3. Normalized Extracted Symbols (Endpoints, DTO Schemas, Consumer Call Sites, Warnings)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS code_intel.extracted_symbols (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    scan_job_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    file_path VARCHAR(1000) NOT NULL,
    language VARCHAR(32) NOT NULL
        CHECK (language IN ('JAVA', 'PYTHON', 'TYPESCRIPT', 'JAVASCRIPT', 'OPENAPI', 'UNKNOWN')),
    symbol_kind VARCHAR(32) NOT NULL
        CHECK (symbol_kind IN ('ENDPOINT', 'DTO_SCHEMA', 'CONSUMER_CALL_SITE', 'WARNING')),
    symbol_name VARCHAR(300) NOT NULL,
    http_method VARCHAR(16) NULL,
    route_template VARCHAR(512) NULL,
    controller_or_router VARCHAR(300) NULL,
    line_number INT NOT NULL DEFAULT 1,
    confidence VARCHAR(16) NOT NULL
        CHECK (confidence IN ('HIGH', 'MEDIUM', 'LOW')),
    confidence_score NUMERIC(3,2) NOT NULL DEFAULT 0.85,
    parser_name VARCHAR(80) NOT NULL,
    parser_version VARCHAR(40) NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    symbol_fingerprint CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_code_intel_symbols_repo_same_tenant
        FOREIGN KEY (tenant_id, repository_id)
        REFERENCES code_intel.repositories (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT uq_code_intel_symbols_repo_file_fp
        UNIQUE (tenant_id, repository_id, file_path, symbol_fingerprint)
);

CREATE INDEX IF NOT EXISTS idx_code_intel_symbols_tenant_repo_kind
    ON code_intel.extracted_symbols (tenant_id, repository_id, symbol_kind, file_path);

CREATE INDEX IF NOT EXISTS idx_code_intel_symbols_tenant_scan
    ON code_intel.extracted_symbols (tenant_id, scan_job_id, symbol_kind);

-- ==============================================================================
-- 4. Enable and Force Row-Level Security (RLS)
-- ==============================================================================
ALTER TABLE code_intel.scan_file_hashes ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.scan_file_hashes FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_file_hashes ON code_intel.scan_file_hashes;
CREATE POLICY tenant_isolation_code_intel_file_hashes ON code_intel.scan_file_hashes
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

ALTER TABLE code_intel.extracted_symbols ENABLE ROW LEVEL SECURITY;
ALTER TABLE code_intel.extracted_symbols FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_isolation_code_intel_extracted_symbols ON code_intel.extracted_symbols;
CREATE POLICY tenant_isolation_code_intel_extracted_symbols ON code_intel.extracted_symbols
    USING (tenant_id = code_intel.current_tenant_uuid())
    WITH CHECK (tenant_id = code_intel.current_tenant_uuid());

-- ==============================================================================
-- 5. Least-Privilege Permissions for Runtime Role terra_code_intel_app
-- ==============================================================================
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_code_intel_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON code_intel.scan_file_hashes TO terra_code_intel_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON code_intel.extracted_symbols TO terra_code_intel_app;
    END IF;
END $$;
