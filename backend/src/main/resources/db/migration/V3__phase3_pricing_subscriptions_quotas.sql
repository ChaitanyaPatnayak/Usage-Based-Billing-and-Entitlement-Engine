-- Phase 3: Pricing Plans, Versions, Features, Graduated Tiers, Subscriptions, Entitlements & Atomic Reservations

CREATE TABLE pricing_plans (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    code VARCHAR(80) NOT NULL,
    name VARCHAR(120) NOT NULL,
    billing_mode VARCHAR(20) NOT NULL,
    billing_interval VARCHAR(20) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_plans_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE RESTRICT,
    CONSTRAINT uq_plans_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_plans_app_code UNIQUE (application_id, code),
    CONSTRAINT chk_plans_billing_mode CHECK (billing_mode IN ('POSTPAID', 'PREPAID')),
    CONSTRAINT chk_plans_billing_interval CHECK (billing_interval IN ('MONTHLY', 'YEARLY'))
);

CREATE INDEX idx_plans_app ON pricing_plans (application_id);

CREATE TABLE pricing_plan_versions (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    plan_id UUID NOT NULL,
    version_number INT NOT NULL,
    base_price NUMERIC(19, 4) NOT NULL DEFAULT 0,
    is_published BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_plan_versions_plan FOREIGN KEY (application_id, plan_id) REFERENCES pricing_plans (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_plan_versions_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_plan_versions_num UNIQUE (plan_id, version_number),
    CONSTRAINT chk_plan_versions_base_price CHECK (base_price >= 0)
);

CREATE TABLE plan_features (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    plan_version_id UUID NOT NULL,
    feature_code VARCHAR(80) NOT NULL,
    feature_name VARCHAR(120) NOT NULL,
    is_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_plan_features_version FOREIGN KEY (application_id, plan_version_id) REFERENCES pricing_plan_versions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_plan_features_ver_code UNIQUE (plan_version_id, feature_code)
);

CREATE TABLE plan_metric_pricings (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    plan_version_id UUID NOT NULL,
    metric_id UUID NOT NULL,
    pricing_model VARCHAR(30) NOT NULL,
    included_quantity NUMERIC(19, 4) NOT NULL DEFAULT 0,
    hard_limit NUMERIC(19, 4),
    unit_price NUMERIC(19, 4) NOT NULL DEFAULT 0,
    CONSTRAINT fk_pmp_version FOREIGN KEY (application_id, plan_version_id) REFERENCES pricing_plan_versions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_pmp_metric FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_pmp_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_pmp_ver_metric UNIQUE (plan_version_id, metric_id),
    CONSTRAINT chk_pmp_model CHECK (pricing_model IN ('PER_UNIT', 'INCLUDED_WITH_OVERAGE', 'GRADUATED')),
    CONSTRAINT chk_pmp_included CHECK (included_quantity >= 0),
    CONSTRAINT chk_pmp_hard_limit CHECK (hard_limit IS NULL OR hard_limit >= 0),
    CONSTRAINT chk_pmp_unit_price CHECK (unit_price >= 0)
);

CREATE TABLE pricing_tiers (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    plan_metric_pricing_id UUID NOT NULL,
    tier_order INT NOT NULL,
    up_to_quantity NUMERIC(19, 4),
    unit_price NUMERIC(19, 4) NOT NULL,
    CONSTRAINT fk_tiers_pmp FOREIGN KEY (application_id, plan_metric_pricing_id) REFERENCES plan_metric_pricings (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_tiers_pmp_order UNIQUE (plan_metric_pricing_id, tier_order),
    CONSTRAINT chk_tiers_up_to CHECK (up_to_quantity IS NULL OR up_to_quantity > 0),
    CONSTRAINT chk_tiers_unit_price CHECK (unit_price >= 0)
);

CREATE TABLE subscriptions (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    plan_version_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    current_period_start TIMESTAMPTZ NOT NULL,
    current_period_end TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_subs_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_subs_plan_version FOREIGN KEY (application_id, plan_version_id) REFERENCES pricing_plan_versions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_subs_app_id UNIQUE (application_id, id),
    CONSTRAINT chk_subs_status CHECK (status IN ('ACTIVE', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT chk_subs_period CHECK (current_period_end > current_period_start)
);

CREATE UNIQUE INDEX uq_subscriptions_active_app_cust
    ON subscriptions (application_id, customer_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_subs_app_cust ON subscriptions (application_id, customer_id);

CREATE TABLE subscription_history (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    subscription_id UUID NOT NULL,
    from_plan_version_id UUID,
    to_plan_version_id UUID NOT NULL,
    action VARCHAR(30) NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_sub_hist_sub FOREIGN KEY (application_id, subscription_id) REFERENCES subscriptions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_sub_hist_to_ver FOREIGN KEY (application_id, to_plan_version_id) REFERENCES pricing_plan_versions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT chk_sub_hist_action CHECK (action IN ('CREATED', 'PLAN_CHANGED', 'RENEWED', 'CANCELLED'))
);

CREATE INDEX idx_sub_hist_sub ON subscription_history (subscription_id, changed_at DESC);

CREATE TABLE usage_reservations (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    subscription_id UUID NOT NULL,
    metric_id UUID NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    resolution_idempotency_key VARCHAR(128),
    reserved_quantity NUMERIC(19, 4) NOT NULL,
    committed_quantity NUMERIC(19, 4),
    reserved_amount NUMERIC(19, 4) NOT NULL DEFAULT 0,
    committed_amount NUMERIC(19, 4),
    status VARCHAR(20) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at TIMESTAMPTZ,
    CONSTRAINT fk_res_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_res_sub FOREIGN KEY (application_id, subscription_id) REFERENCES subscriptions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_res_metric FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_res_app_idemp UNIQUE (application_id, idempotency_key),
    CONSTRAINT chk_res_qty CHECK (reserved_quantity >= 0.0001),
    CONSTRAINT chk_res_committed_qty CHECK (committed_quantity IS NULL OR committed_quantity >= 0.0001),
    CONSTRAINT chk_res_status CHECK (status IN ('RESERVED', 'COMMITTED', 'RELEASED', 'EXPIRED'))
);

CREATE INDEX idx_res_status_expires ON usage_reservations (status, expires_at) WHERE status = 'RESERVED';
CREATE INDEX idx_res_app_cust ON usage_reservations (application_id, customer_id, created_at DESC);

ALTER TABLE usage_events
    ADD COLUMN subscription_id UUID,
    ADD COLUMN reservation_id UUID;

ALTER TABLE usage_events
    ADD CONSTRAINT fk_usage_events_sub FOREIGN KEY (application_id, subscription_id) REFERENCES subscriptions (application_id, id) ON DELETE RESTRICT;

CREATE UNIQUE INDEX uq_usage_events_app_res
    ON usage_events (application_id, reservation_id)
    WHERE reservation_id IS NOT NULL;
