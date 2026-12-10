-- Phase 1: Foundation, Tenant Isolation, Auth, Applications, API Keys, Customers & Audit Logs

CREATE TABLE developers (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_developers_email UNIQUE (email)
);

CREATE TABLE applications (
    id UUID PRIMARY KEY,
    developer_id UUID NOT NULL,
    name VARCHAR(120) NOT NULL,
    slug VARCHAR(120) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    late_event_policy VARCHAR(40) NOT NULL DEFAULT 'ROLL_TO_CURRENT_PERIOD',
    late_event_max_days INT NOT NULL DEFAULT 30,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_applications_developer FOREIGN KEY (developer_id) REFERENCES developers (id) ON DELETE RESTRICT,
    CONSTRAINT uq_applications_slug UNIQUE (slug),
    CONSTRAINT chk_applications_late_days CHECK (late_event_max_days >= 0)
);

CREATE INDEX idx_applications_developer ON applications (developer_id);

CREATE TABLE api_keys (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    name VARCHAR(100) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL,
    scopes VARCHAR(255) NOT NULL DEFAULT 'SDK_READ,SDK_WRITE',
    revoked_at TIMESTAMPTZ,
    last_used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_api_keys_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE RESTRICT,
    CONSTRAINT uq_api_keys_hash UNIQUE (key_hash),
    CONSTRAINT uq_api_keys_app_id UNIQUE (application_id, id)
);

CREATE INDEX idx_api_keys_app ON api_keys (application_id);

CREATE TABLE customers (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    external_customer_id VARCHAR(120) NOT NULL,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(255),
    portal_password_hash VARCHAR(255),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_customers_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE RESTRICT,
    CONSTRAINT uq_customers_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_customers_app_ext UNIQUE (application_id, external_customer_id)
);

CREATE UNIQUE INDEX uq_customers_app_email
    ON customers (application_id, lower(email))
    WHERE email IS NOT NULL;

CREATE INDEX idx_customers_app_created ON customers (application_id, created_at DESC);

CREATE TABLE audit_logs (
    id UUID PRIMARY KEY,
    application_id UUID,
    actor_type VARCHAR(30) NOT NULL,
    actor_id VARCHAR(120) NOT NULL,
    action VARCHAR(80) NOT NULL,
    resource_type VARCHAR(60) NOT NULL,
    resource_id VARCHAR(80) NOT NULL,
    details JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_audit_logs_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE RESTRICT
);

CREATE INDEX idx_audit_logs_app_created ON audit_logs (application_id, created_at DESC);
CREATE INDEX idx_audit_logs_actor ON audit_logs (actor_type, actor_id);
