-- Phase 5: Payments, Payment Attempts, Refunds & Idempotent Webhook Events

CREATE TABLE payments (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    purpose VARCHAR(30) NOT NULL,
    invoice_id UUID,
    provider VARCHAR(30) NOT NULL DEFAULT 'RAZORPAY',
    provider_order_id VARCHAR(128),
    successful_provider_payment_id VARCHAR(128),
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(24) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    last_failure_reason VARCHAR(255),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_payments_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_payments_invoice FOREIGN KEY (application_id, invoice_id) REFERENCES invoices (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_payments_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_payments_app_idemp UNIQUE (application_id, idempotency_key),
    CONSTRAINT chk_payments_purpose CHECK (purpose IN ('CREDIT_TOPUP', 'INVOICE_SETTLEMENT')),
    CONSTRAINT chk_payments_status CHECK (status IN (
        'INITIATING', 'PENDING', 'ATTEMPTED', 'SUCCEEDED',
        'REFUND_PENDING', 'REFUNDED', 'CANCELLED', 'EXPIRED', 'FAILED_INIT'
    )),
    CONSTRAINT chk_payments_amount CHECK (amount >= 1.0000),
    CONSTRAINT chk_payments_invoice_purpose CHECK (
        (purpose = 'INVOICE_SETTLEMENT' AND invoice_id IS NOT NULL)
        OR (purpose = 'CREDIT_TOPUP' AND invoice_id IS NULL)
    )
);

CREATE UNIQUE INDEX uq_payments_provider_order_id
    ON payments (provider, provider_order_id)
    WHERE provider_order_id IS NOT NULL;

CREATE UNIQUE INDEX uq_payments_success_provider_pay_id
    ON payments (provider, successful_provider_payment_id)
    WHERE successful_provider_payment_id IS NOT NULL;

CREATE UNIQUE INDEX uq_payments_active_invoice
    ON payments (application_id, invoice_id)
    WHERE invoice_id IS NOT NULL AND status IN ('INITIATING', 'PENDING', 'ATTEMPTED');

CREATE INDEX idx_payments_app_cust ON payments (application_id, customer_id, created_at DESC);
CREATE INDEX idx_payments_expires ON payments (status, expires_at) WHERE status IN ('INITIATING', 'PENDING', 'ATTEMPTED');

CREATE TABLE payment_attempts (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    provider VARCHAR(30) NOT NULL DEFAULT 'RAZORPAY',
    provider_payment_id VARCHAR(128) NOT NULL,
    status VARCHAR(24) NOT NULL,
    failure_code VARCHAR(64),
    failure_reason VARCHAR(255),
    raw_event_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_attempts_payment FOREIGN KEY (application_id, payment_id) REFERENCES payments (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_attempts_provider_pay_id UNIQUE (provider, provider_payment_id),
    CONSTRAINT chk_attempts_status CHECK (status IN ('FAILED', 'SUCCEEDED'))
);

CREATE INDEX idx_attempts_payment ON payment_attempts (payment_id, created_at DESC);

CREATE TABLE payment_refunds (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    provider VARCHAR(30) NOT NULL DEFAULT 'RAZORPAY',
    provider_payment_id VARCHAR(128) NOT NULL,
    provider_refund_id VARCHAR(128),
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(24) NOT NULL,
    reason VARCHAR(255),
    idempotency_key VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_refunds_payment FOREIGN KEY (application_id, payment_id) REFERENCES payments (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_refunds_app_idemp UNIQUE (application_id, idempotency_key),
    CONSTRAINT uq_refunds_app_provider_pay UNIQUE (application_id, provider_payment_id),
    CONSTRAINT chk_refunds_amount CHECK (amount > 0),
    CONSTRAINT chk_refunds_status CHECK (status IN ('INITIATING', 'PENDING', 'PROCESSED', 'FAILED'))
);

CREATE UNIQUE INDEX uq_refunds_provider_refund_id
    ON payment_refunds (provider, provider_refund_id)
    WHERE provider_refund_id IS NOT NULL;

CREATE TABLE payment_webhook_events (
    id UUID PRIMARY KEY,
    provider VARCHAR(30) NOT NULL,
    provider_event_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(60) NOT NULL,
    provider_order_id VARCHAR(128),
    signature_valid BOOLEAN NOT NULL,
    processing_status VARCHAR(30) NOT NULL,
    payload JSONB NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_webhook_provider_event UNIQUE (provider, provider_event_id)
);
