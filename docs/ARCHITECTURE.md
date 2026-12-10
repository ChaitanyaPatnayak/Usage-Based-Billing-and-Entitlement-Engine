# Usage-Based Billing and Entitlement Engine — Technical Architecture & Design

> **Architecture Style:** Modular Monolith (Spring Boot 3.4.3 + Java 17 + PostgreSQL 16)  
> **Companion Documents:** [SECURITY.md](SECURITY.md) · [ENGINEERING_DECISIONS.md](ENGINEERING_DECISIONS.md) · [DEMO_SCRIPT.md](DEMO_SCRIPT.md)

---

## 1. Project Understanding

This platform provides reusable **B2B monetization infrastructure** that independent software applications integrate with via authenticated REST APIs and a server-side TypeScript SDK (`@billing-engine/sdk`) to handle:

1. **Usage Metering & Event Consistency**: Reliable ingestion, validation, deduplication, late-event attribution, and aggregation of billable metrics (`api_requests`, `ai_tokens`, `storage_gb`, etc.).
2. **Entitlements & Atomic Reservation/Quota Enforcement**: Feature permission evaluation and atomic `reserve -> commit -> release` as well as single-step `authorize-and-consume` workflows.
3. **Configurable Pricing & Subscriptions**: Recurring subscriptions, included quotas, per-unit pricing, overages, and graduated pricing tiers managed without modifying integrated application source code.
4. **Prepaid Wallets & Postpaid Invoicing**: Immutable `BigDecimal` transaction ledger for prepaid credits, immutable finalized postpaid invoices with pricing snapshots, and idempotent payment sandbox integration.
5. **Real-Time Dashboards & External Proof**: Developer Console (`/developer/*`), Customer Billing Portal (`/portal/*`), and the independent **AIConnect** demonstration app (`demos/aiconnect/`) integrated strictly via `@billing-engine/sdk`.

---

## 2. Overall System Architecture

```mermaid
flowchart TB
    subgraph Clients["Client & External Applications"]
        DEV["Developer Console\n(React + TS :5173/developer/*)"]
        CUST["Customer Billing Portal\n(React + TS :5173/portal/*)"]
        AIWEB["AIConnect Web UI\n(React + TS :5174)"]
        AIBFF["AIConnect Express BFF\n(Node.js :4000)\nHolds AICONNECT_API_KEY + @billing-engine/sdk"]
        AIWEB -->|"Session Bearer Token"| AIBFF
    end

    subgraph Backend["Billing Engine Modular Monolith (Spring Boot 3.4.3 :8080)"]
        SEC["Security Filter Chain\nJwtAuthFilter (ROLE_DEVELOPER / ROLE_CUSTOMER)\nApiKeyAuthFilter (ROLE_SDK_APP + TenantContext)"]
        MODS["14 Domain Modules\nauth · application · customer · metering · event\npricing · subscription · entitlement · quota\nwallet · billing · payment · analytics · audit"]
        SWEEP["@Scheduled Sweepers\nReservation TTL Expiration (30s)\nCheckout Order Expiration (60s)"]
        SEC --> MODS
    end

    DEV -->|"Developer JWT"| SEC
    CUST -->|"Customer JWT"| SEC
    AIBFF -->|"X-API-Key (/api/v1/sdk/*)"| SEC

    subgraph Infra["Persistence & External Sandbox"]
        PG[("PostgreSQL 16\nFlyway V1-V5\nComposite Tenant FKs\nNUMERIC(19,4)")]
        RZP["Payment Gateway Client\nSimulator / Razorpay Test Mode\nHMAC-SHA256 Webhooks"]
    end

    MODS -->|"ACID + FOR UPDATE"| PG
    SWEEP -->|"FOR UPDATE SKIP LOCKED"| PG
    MODS <-->|"Outside DB Tx"| RZP
```

### SDK Security Boundary
- **Application API keys (`be_live_...`) are strictly server-side secrets.**
- Only the **AIConnect Express BFF backend** imports and configures `@billing-engine/sdk` using environment variables (`AICONNECT_API_KEY`).
- Browser-side React code (AIConnect UI) communicates only with the AIConnect backend via user session tokens and **never** receives, bundles, or sends application API keys.
- Customer Portal browser sessions authenticate against `/api/v1/auth/customers/login` and use scoped Customer JWTs (`ROLE_CUSTOMER`), never API keys.

---

## 3. Module Breakdown

1. **Authentication & Authorization (`auth`)**: Developer & Customer JWT issuance/validation, BCrypt password hashing, API key SHA-256 verification filter, `TenantContext`, strict `ROLE_DEVELOPER` / `ROLE_CUSTOMER` / `ROLE_SDK_APP` enforcement.
2. **Application Management (`application`)**: Multi-tenant application registry, one-time API key lifecycle (create/revoke), per-app currency (`INR`) and late-event policies.
3. **Customer Management (`customer`)**: App-scoped customer registry (`externalCustomerId`), customer portal credentials, SDK upsert with email uniqueness guards, unified Customer 360 & Portal APIs.
4. **Usage Metering (`metering`)**: Billable metric definitions (`SUM`, `COUNT`, `MAX`), payload validation.
5. **Event Processing (`event`)**: Event idempotency (`UNIQUE(application_id, idempotency_key)`), UTC billing-period attribution, late-event rollover policy, `usage_aggregates` updates.
6. **Pricing Engine (`pricing`)**: Immutable `pricing_plan_versions`, per-unit, included+overage, and graduated tier rules via `PricingCalculatorService` (`BigDecimal`).
7. **Subscription Management (`subscription`)**: Plan assignment, active-subscription uniqueness per customer, billing cycles, upgrades/downgrades, renewals, cancellation, `subscription_history`.
8. **Entitlement Management (`entitlement`)**: Plan feature permissions (`basic_ai`, `advanced_ai`, etc.) and live remaining-quota status.
9. **Quota & Reservation Enforcement (`quota`)**: Atomic `reserve -> commit -> release` lifecycle, 30s expiration sweeper (`FOR UPDATE SKIP LOCKED`), and single-step `authorize-and-consume` using PostgreSQL `FOR UPDATE`.
10. **Prepaid Credit Wallet (`wallet`)**: Customer wallets with `balance` and `reserved_balance`, immutable `wallet_transactions` ledger, overdraft-proof locking.
11. **Billing & Invoice Management (`billing`)**: Postpaid invoice generation, `DRAFT -> FINALIZED -> PAID/VOID`, immutable `invoice_line_items` snapshots, `PREPAID_SETTLED` statements, read-only `EstimatedChargeService`.
12. **Payment Integration (`payment`)**: Checkout orders without holding DB locks, multi-attempt handling, local HMAC simulator & Razorpay Test Mode client, HMAC webhook verification, `INSERT ... ON CONFLICT DO NOTHING` webhook deduplication, automated/manual refunds (`payment_refunds`).
13. **Analytics (`analytics`)**: Live PostgreSQL KPIs and daily/metric Recharts aggregations.
14. **Audit Logging (`audit`)**: Tenant-scoped append-only `audit_logs` capturing actor, action, resource, and JSONB metadata.

---

## 4. Database Design & Tenant Isolation

### Application-Scoped Composite Constraints
To prevent cross-tenant data association **at the PostgreSQL level** (not only in Java services):
- Tenant-owned parent tables (`customers`, `billable_metrics`, `pricing_plans`, `pricing_plan_versions`, `subscriptions`, `credit_wallets`, `invoices`, `payments`) declare `UNIQUE (application_id, id)`.
- Child tables carry `application_id` and declare **composite foreign keys** referencing `(application_id, parent_id)`:
  - `subscriptions`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)` and `FOREIGN KEY (application_id, plan_version_id) REFERENCES pricing_plan_versions(application_id, id)`
  - `usage_events`, `usage_aggregates`, `usage_reservations`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)` and `FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics(application_id, id)`
  - `wallet_transactions`: `FOREIGN KEY (application_id, wallet_id) REFERENCES credit_wallets(application_id, id)`
  - `invoice_line_items`: `FOREIGN KEY (application_id, invoice_id) REFERENCES invoices(application_id, id)`
  - `payments`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)`
  - `payment_attempts`, `payment_refunds`: `FOREIGN KEY (application_id, payment_id) REFERENCES payments(application_id, id)`

---

## 5. Reservation & AIConnect Integration Lifecycle

For operations whose final usage is unknown upfront or that must hold quota/credits across external processing (such as an AI prompt):

```mermaid
sequenceDiagram
    autonumber
    participant UI as AIConnect Web UI
    participant BFF as AIConnect Express BFF (@billing-engine/sdk)
    participant API as Billing Engine Backend
    participant DB as PostgreSQL 16 (ACID)

    UI->>BFF: POST /aiconnect/api/chat (prompt, mode, requestId)
    BFF->>API: GET /sdk/customers/{extId}/entitlements
    API-->>BFF: Feature access + active subscription check
    alt Feature Restricted or Missing Subscription
        BFF-->>UI: 403 FEATURE_NOT_ENTITLED / NO_ACTIVE_SUBSCRIPTION
    else Entitled
        BFF->>API: POST /sdk/usage/reservations (idempotencyKey = res-{requestId})
        API->>DB: Lock usage_aggregates & credit_wallets (FOR UPDATE)
        API->>DB: Verify available quota & wallet balance; insert RESERVED row
        API-->>BFF: 200 { reservationId, expiresAt }
        alt AI Processing Succeeds
            BFF->>API: POST /sdk/usage/reservations/{id}/commit (actualQty)
            API->>DB: Lock reservation + aggregate + wallet; COMMITTED + usage_events + wallet_transactions
            API-->>BFF: 200 UsageEventResponse + remaining quota / wallet balance
            BFF-->>UI: 200 Assistant Reply + Billing Receipt
        else AI Processing Fails
            BFF->>API: POST /sdk/usage/reservations/{id}/release
            API->>DB: Transition RELEASED; release reserved_quantity / reserved_balance
            BFF-->>UI: 500 AI_PROCESSING_FAILED (no false charge)
        end
    end
```

### Key Guarantees
- **Available Quota**: `hard_limit - (total_quantity + reserved_quantity) >= estimated_quantity`.
- **Available Credits**: `wallet.balance - wallet.reserved_balance >= estimated_cost`.
- **Commit Reconciliation**:
  - If `actual <= estimated`: commits `actual`, releases entire `reserved_*`, debits/records `actual`.
  - If `actual > estimated`: checks remaining available quota/balance for the delta `(actual - estimated)` while holding row locks.
- **Timeout Sweeper**: `@Scheduled` job runs every 30s, queries `RESERVED` rows with `expires_at < now()` using `FOR UPDATE SKIP LOCKED`, transitions them to `EXPIRED`, and releases `reserved_quantity` / `reserved_balance`.
- **Idempotency**: Duplicate `reserve` with the same `idempotencyKey` returns the existing reservation; duplicate `commit` or `release` returns the settled result cleanly.

---

## 6. Pricing Rules & Rounding Specification

1. **Graduated Tier Boundaries**:
   - Tiers are contiguous from `0`, ordered by `tier_order`, with strictly increasing `up_to_quantity` (`U_1 < U_2 < ...`, final tier `NULL` representing `+∞`), using lower-exclusive / upper-inclusive intervals `(prev_U, U_k]`.
   - Example: Tier 1 `(0, 100]` at ₹1.00, Tier 2 `(100, 500]` at ₹0.80. For `Q = 250`: `100 * 1.00 + 150 * 0.80 = ₹220.00`.
2. **Fractional Usage Handling**:
   - Usage quantities use `NUMERIC(19, 4)` (`BigDecimal`, scale 4) with `quantity >= 0.0001`.
   - Tier slice widths operate directly on `BigDecimal` at scale 4 without integer truncation.
3. **Consistent Monetary Rounding**:
   - Intermediate pricing keeps `scale = 4`, `RoundingMode.HALF_UP`.
   - Each `invoice_line_items.amount` rounds to `scale = 2`, `RoundingMode.HALF_UP` (nearest paisa).
   - `invoice.subtotal` and `invoice.total_due` equal the exact sum of rounded line item amounts.

---

## 7. Failure Recovery & Resilience

| Failure Scenario | Recovery & Consistency Strategy |
|---|---|
| **Client / Network Timeouts** | SDK retries only `GET` and `POST` calls carrying a caller-supplied `idempotencyKey` using exponential backoff + jitter. Abandoned reservations auto-expire via the TTL sweeper. |
| **Database Lock Contention** | Canonical lock order (`usage_reservations -> usage_aggregates -> credit_wallets`) plus bounded retries on `PessimisticLockingFailureException` / `CannotAcquireLockException`. |
| **Delayed Payment Webhooks** | `payment_webhook_events` deduplicates via `INSERT ... ON CONFLICT (provider, provider_event_id) DO NOTHING`. Late captures on an already-paid invoice create a tracked `payment_refunds` refund instead of double-charging or crediting unbacked balances. |
| **Interrupted Invoice Generation** | Partial unique index `(application_id, subscription_id, period_start, period_end) WHERE status <> 'VOID'`. Re-running generation idempotently returns the existing invoice. |

---

## 8. Payment & Refund State Lifecycle (`V5`)

External gateway calls run **outside** PostgreSQL transactions so HikariCP connections are never held across network I/O, while supporting retries across multiple failed attempts (`payment.failed` moves `PENDING -> ATTEMPTED`, not terminal failure):

```mermaid
stateDiagram-v2
    [*] --> INITIATING: Create checkout order (outside gateway HTTP)
    INITIATING --> PENDING: Provider order created
    INITIATING --> FAILED_INIT: Gateway init failed / reconciled failure
    PENDING --> ATTEMPTED: Payment attempt FAILED (retry permitted)
    ATTEMPTED --> ATTEMPTED: Subsequent attempt FAILED
    PENDING --> SUCCEEDED: Verified capture or webhook settles wallet / invoice
    ATTEMPTED --> SUCCEEDED: Retry attempt verified & settled
    PENDING --> CANCELLED: Explicit cancellation
    ATTEMPTED --> CANCELLED: Explicit cancellation
    PENDING --> EXPIRED: Checkout TTL elapsed (60s sweeper)
    ATTEMPTED --> EXPIRED: Checkout TTL elapsed (60s sweeper)
    SUCCEEDED --> REFUND_PENDING: Manual refund or duplicate-invoice late capture
    REFUND_PENDING --> REFUNDED: PaymentRefundService PROCESSED
```
