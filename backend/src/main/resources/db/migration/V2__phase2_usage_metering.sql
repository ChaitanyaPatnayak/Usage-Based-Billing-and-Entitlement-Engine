-- Phase 2: Usage Metering, Billable Metrics, Billing Periods, Usage Events & Aggregates

CREATE TABLE billable_metrics (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    code VARCHAR(80) NOT NULL,
    name VARCHAR(120) NOT NULL,
    aggregation_type VARCHAR(20) NOT NULL,
    unit_label VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_metrics_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE RESTRICT,
    CONSTRAINT uq_metrics_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_metrics_app_code UNIQUE (application_id, code),
    CONSTRAINT chk_metrics_agg_type CHECK (aggregation_type IN ('SUM', 'COUNT', 'MAX'))
);

CREATE INDEX idx_metrics_app ON billable_metrics (application_id);

CREATE TABLE customer_billing_periods (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    finalized_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_cbp_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_cbp_app_cust_period UNIQUE (application_id, customer_id, period_start),
    CONSTRAINT chk_cbp_status CHECK (status IN ('OPEN', 'FINALIZED')),
    CONSTRAINT chk_cbp_bounds CHECK (period_end > period_start)
);

CREATE TABLE usage_events (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    metric_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    quantity NUMERIC(19, 4) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    attributed_period_start TIMESTAMPTZ NOT NULL,
    attributed_period_end TIMESTAMPTZ NOT NULL,
    attribution_status VARCHAR(32) NOT NULL,
    auth_status VARCHAR(20) NOT NULL DEFAULT 'RECORDED',
    metadata JSONB,
    CONSTRAINT fk_usage_events_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_usage_events_metric FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_usage_events_app_idemp UNIQUE (application_id, idempotency_key),
    CONSTRAINT chk_usage_events_qty CHECK (quantity >= 0.0001),
    CONSTRAINT chk_usage_events_attr_status CHECK (attribution_status IN ('ON_TIME', 'DELAYED_OPEN_PERIOD', 'LATE_ROLLED_OVER'))
);

CREATE INDEX idx_usage_events_app_cust_period ON usage_events (application_id, customer_id, attributed_period_start DESC);
CREATE INDEX idx_usage_events_app_metric_occurred ON usage_events (application_id, metric_id, occurred_at DESC);

CREATE TABLE usage_aggregates (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    metric_id UUID NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    total_quantity NUMERIC(19, 4) NOT NULL DEFAULT 0,
    reserved_quantity NUMERIC(19, 4) NOT NULL DEFAULT 0,
    event_count BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_usage_agg_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_usage_agg_metric FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_usage_agg_key UNIQUE (application_id, customer_id, metric_id, period_start),
    CONSTRAINT chk_usage_agg_reserved CHECK (reserved_quantity >= 0),
    CONSTRAINT chk_usage_agg_total CHECK (total_quantity >= 0)
);

CREATE INDEX idx_usage_agg_app_cust_period ON usage_aggregates (application_id, customer_id, period_start DESC);
