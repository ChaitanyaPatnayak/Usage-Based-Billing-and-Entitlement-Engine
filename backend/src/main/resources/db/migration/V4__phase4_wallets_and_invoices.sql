-- Phase 4: Prepaid Credit Wallets, Immutable Financial Ledger, Invoices & Line Item Snapshots

CREATE TABLE credit_wallets (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    balance NUMERIC(19, 4) NOT NULL DEFAULT 0,
    reserved_balance NUMERIC(19, 4) NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_wallets_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_wallets_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_wallets_app_cust UNIQUE (application_id, customer_id),
    CONSTRAINT chk_wallets_balances CHECK (balance >= 0 AND reserved_balance >= 0 AND balance >= reserved_balance)
);

CREATE TABLE wallet_transactions (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    wallet_id UUID NOT NULL,
    tx_type VARCHAR(30) NOT NULL,
    direction VARCHAR(10) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    balance_after NUMERIC(19, 4) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    reference_type VARCHAR(40) NOT NULL,
    reference_id UUID,
    description VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_wtx_wallet FOREIGN KEY (application_id, wallet_id) REFERENCES credit_wallets (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_wallet_tx_app_idemp UNIQUE (application_id, idempotency_key),
    CONSTRAINT chk_wtx_amount CHECK (amount > 0),
    CONSTRAINT chk_wtx_balance_after CHECK (balance_after >= 0),
    CONSTRAINT chk_wtx_type CHECK (tx_type IN ('CREDIT_GRANT', 'CREDIT_PURCHASE', 'USAGE_DEBIT', 'REFUND', 'ADJUSTMENT')),
    CONSTRAINT chk_wtx_direction CHECK (
        (tx_type IN ('CREDIT_GRANT', 'CREDIT_PURCHASE', 'REFUND') AND direction = 'CREDIT')
        OR (tx_type = 'USAGE_DEBIT' AND direction = 'DEBIT')
        OR (tx_type = 'ADJUSTMENT' AND direction IN ('CREDIT', 'DEBIT'))
    )
);

CREATE INDEX idx_wtx_wallet_created ON wallet_transactions (wallet_id, created_at DESC);

CREATE TABLE invoices (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    subscription_id UUID NOT NULL,
    invoice_number VARCHAR(50) NOT NULL,
    billing_mode VARCHAR(20) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    subtotal NUMERIC(19, 4) NOT NULL,
    prepaid_applied NUMERIC(19, 4) NOT NULL DEFAULT 0,
    total_due NUMERIC(19, 4) NOT NULL,
    status VARCHAR(20) NOT NULL,
    payment_status VARCHAR(20) NOT NULL,
    finalized_at TIMESTAMPTZ,
    paid_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_invoices_customer FOREIGN KEY (application_id, customer_id) REFERENCES customers (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_invoices_sub FOREIGN KEY (application_id, subscription_id) REFERENCES subscriptions (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_invoices_app_id UNIQUE (application_id, id),
    CONSTRAINT uq_invoices_number UNIQUE (invoice_number),
    CONSTRAINT chk_invoices_status CHECK (status IN ('DRAFT', 'FINALIZED', 'VOID')),
    CONSTRAINT chk_invoices_pay_status CHECK (payment_status IN ('UNPAID', 'PENDING', 'PAID', 'NOT_REQUIRED')),
    CONSTRAINT chk_invoices_totals CHECK (subtotal >= 0 AND prepaid_applied >= 0 AND total_due >= 0)
);

CREATE UNIQUE INDEX uq_invoices_sub_period
    ON invoices (application_id, subscription_id, period_start, period_end)
    WHERE status <> 'VOID';

CREATE INDEX idx_invoices_app_cust ON invoices (application_id, customer_id, created_at DESC);

CREATE TABLE invoice_line_items (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL,
    invoice_id UUID NOT NULL,
    line_type VARCHAR(30) NOT NULL,
    metric_code VARCHAR(80),
    description VARCHAR(255) NOT NULL,
    quantity NUMERIC(19, 4) NOT NULL,
    unit_price_snapshot NUMERIC(19, 4) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    pricing_snapshot_json JSONB,
    CONSTRAINT fk_ili_invoice FOREIGN KEY (application_id, invoice_id) REFERENCES invoices (application_id, id) ON DELETE RESTRICT,
    CONSTRAINT chk_ili_type CHECK (line_type IN ('SUBSCRIPTION_BASE', 'USAGE_INCLUDED', 'USAGE_CHARGE', 'PREPAID_SETTLED')),
    CONSTRAINT chk_ili_nonneg CHECK (quantity >= 0 AND unit_price_snapshot >= 0 AND amount >= 0)
);

CREATE INDEX idx_ili_invoice ON invoice_line_items (invoice_id);

ALTER TABLE usage_reservations
    ADD COLUMN wallet_id UUID;

ALTER TABLE usage_reservations
    ADD CONSTRAINT fk_res_wallet FOREIGN KEY (application_id, wallet_id) REFERENCES credit_wallets (application_id, id) ON DELETE RESTRICT;
