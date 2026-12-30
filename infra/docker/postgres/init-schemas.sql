-- Local PostgreSQL initialization for TERRA PRIME Stage 2
CREATE EXTENSION IF NOT EXISTS vector;

CREATE SCHEMA IF NOT EXISTS platform;
CREATE SCHEMA IF NOT EXISTS registry;
CREATE SCHEMA IF NOT EXISTS compatibility;
CREATE SCHEMA IF NOT EXISTS code_intel;
CREATE SCHEMA IF NOT EXISTS dependency;
CREATE SCHEMA IF NOT EXISTS release;
CREATE SCHEMA IF NOT EXISTS ai_orchestration;

-- Least-privilege runtime role for platform-core-service (no superuser, no BYPASSRLS)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_platform_app') THEN
        CREATE ROLE terra_platform_app LOGIN PASSWORD 'local-dev-platform-app-password-change-me'
            NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
    END IF;
END $$;

GRANT USAGE ON SCHEMA platform TO terra_platform_app;

-- Least-privilege runtime role for api-registry-service (no superuser, no BYPASSRLS)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_registry_app') THEN
        CREATE ROLE terra_registry_app LOGIN PASSWORD 'local-dev-registry-app-password-change-me'
            NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
    END IF;
END $$;

GRANT USAGE ON SCHEMA registry TO terra_registry_app;
GRANT USAGE ON SCHEMA compatibility TO terra_registry_app;

-- Least-privilege runtime role for code-intelligence-service (no superuser, no BYPASSRLS)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'terra_code_intel_app') THEN
        CREATE ROLE terra_code_intel_app LOGIN PASSWORD 'local-dev-code-intel-app-password-change-me'
            NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
    END IF;
END $$;

GRANT USAGE ON SCHEMA code_intel TO terra_code_intel_app;
