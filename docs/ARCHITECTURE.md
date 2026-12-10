# Usage-Based Billing and Entitlement Engine — Technical Architecture & Design

> **Status:** Approved with Phase 0 Refinements Incorporated  
> **Architecture Style:** Modular Monolith (Spring Boot 3 + Java 17 + PostgreSQL)  
> **Target Environment:** Windows 11 (8 GB RAM, lightweight local setup without Redis/Docker/Kafka)

---

## 1. Project Understanding

We are building an independent, multi-tenant **B2B monetization infrastructure service** that external software applications integrate with via authenticated REST APIs and a server-side TypeScript/JavaScript SDK to handle:

1. **Usage Metering & Event Consistency**: Reliable ingestion, validation, deduplication, late-event attribution, and aggregation of billable metrics (`api_requests`, `ai_tokens`, `storage_gb`, etc.).
2. **Entitlements & Atomic Reservation/Quota Enforcement**: Answering feature permission checks and executing `reserve → commit → release` as well as single-step `authorize-and-consume` flows atomically.
3. **Configurable Pricing & Subscriptions**: Recurring subscriptions, included quotas, per-unit pricing, overages, and graduated pricing tiers managed without editing external application source code.
4. **Prepaid Wallets & Postpaid Invoicing**: Immutable decimal ledger for prepaid credits, immutable finalized postpaid invoices with pricing snapshots, and idempotent payment sandbox integration.
5. **Real-Time Dashboards & External Proof**: Developer Dashboard, Customer Dashboard, and an independent **AIConnect** application integrated strictly through the SDK.

---

## 2. Overall System Architecture

```text
+-----------------------------------------------------------------------------------+
|                                CLIENT / EXTERNAL LAYER                            |
|                                                                                   |
|  +-------------------------+  +-------------------------+  +-------------------+  |
|  |   Developer Dashboard   |  |   Customer Dashboard    |  |  AIConnect UI     |  |
|  | (React + TS + Tailwind) |  | (React + TS + Tailwind) |  | (Browser Client)  |  |
|  +------------+------------+  +------------+------------+  +---------+---------+  |
|               |                             |                        | User JWT   |
|               | JWT (Developer)             | JWT (Customer)         v            |
|               |                             |               +------------------+  |
|               |                             |               | AIConnect Backend|  |
|               |                             |               | (Node/Express)   |  |
|               |                             |               | Uses TS SDK      |  |
|               |                             |               | (Holds API Key)  |  |
+---------------|-----------------------------|---------------|--------+---------+--+
                |                             |                        |
                | HTTPS / REST                | HTTPS / REST           | X-API-Key
                v                             v                        v
+-----------------------------------------------------------------------------------+
|                       SPRING BOOT MODULAR MONOLITH BACKEND                        |
|                                                                                   |
|  +-----------------------------------------------------------------------------+  |
|  |         API Gateway / Security Filter Chain (JWT + App API Key Auth)        |  |
|  +-----------------------------------------------------------------------------+  |
|                                                                                   |
|  1. Auth & RBAC       | 2. Application Mgmt  | 3. Customer Mgmt                   |
|  4. Usage Metering    | 5. Event Processing  | 6. Pricing Engine                  |
|  7. Subscription Mgmt | 8. Entitlement Mgmt  | 9. Quota & Reservation Enforcement |
| 10. Prepaid Wallet    | 11. Billing/Invoices | 12. Payment Integration            |
| 13. Developer SDK API | 14. Audit Logging                                         |
+-------------------------------------------------------|---------------------------+
                                                        |
            +-----------------------+                   | Webhooks (HMAC)
            |      PostgreSQL       |       +-----------+------------+
            |  (ACID, Row Locks,    |       | External Payment       |
            |   Composite FKs,      |       | Sandbox (Razorpay /    |
            |   NUMERIC(19,4))      |       | Stripe Test Mode)      |
            +-----------------------+       +------------------------+
```

### SDK Security Boundary (Refinement #4)
- **Application API keys (`be_live_...`) are strictly server-side secrets.**
- Only the **AIConnect backend** imports and configures `@billing-engine/sdk` using an environment variable (`BILLING_API_KEY`).
- Browser-side React code (AIConnect UI) communicates only with the AIConnect backend via user session/JWT and **never** receives, bundles, or sends application API keys.
- Customer Portal browser sessions authenticate against `/api/v1/auth/customers/login` and use scoped Customer JWTs (`ROLE_CUSTOMER`), never API keys.

---

## 3. Module Breakdown

1. **Authentication & Authorization (`auth`)**: Developer & Customer JWT issuance/validation, BCrypt password hashing, API key SHA-256 verification filter, `TenantContext`.
2. **Application Management (`application`)**: Multi-tenant application registry, API key lifecycle (create/rotate/revoke), per-app currency (`INR`) and late-event policies.
3. **Customer Management (`customer`)**: App-scoped customer registry (`externalCustomerId`), customer portal credentials, unified customer summaries.
4. **Usage Metering (`metering`)**: Billable metric definitions (`SUM`, `COUNT`, `MAX`), payload validation.
5. **Event Processing (`event`)**: Event idempotency (`UNIQUE(application_id, idempotency_key)`), billing-period attribution, late-event rollover policy, `usage_aggregates` updates.
6. **Pricing Engine (`pricing`)**: Immutable `pricing_plan_versions`, per-unit, included+overage, and graduated tier rules with strict `BigDecimal` arithmetic.
7. **Subscription Management (`subscription`)**: Plan assignment, billing cycles, upgrades/downgrades, cancellation, `subscription_history`.
8. **Entitlement Management (`entitlement`)**: Plan feature permissions (`basic_ai`, `advanced_ai`, `priority_support`) and evaluation APIs.
9. **Quota & Reservation Enforcement (`quota`)**: Atomic `reserve → commit → release` lifecycle, expiration sweeper, and single-step `authorize-and-consume` using PostgreSQL `FOR UPDATE`.
10. **Prepaid Credit Wallet (`wallet`)**: Customer wallets with `balance` and `reserved_balance`, immutable `wallet_transactions` ledger, overdraft-proof locking.
11. **Billing & Invoice Management (`billing`)**: Postpaid invoice generation, `DRAFT → FINALIZED → PAID/VOID`, immutable `invoice_line_items` snapshots, `PREPAID_SETTLED` statements.
12. **Payment Integration (`payment`)**: Sandbox checkout orders, HMAC webhook verification, webhook idempotency (`payment_webhook_events`).
13. **Developer SDK & API Integration (`sdk`)**: `/api/v1/sdk/*` contracts, OpenAPI docs, server-side `@billing-engine/sdk` TypeScript package.
14. **Audit Logging (`audit`)**: Append-only `audit_logs` capturing actor, action, resource, and JSONB details.

---

## 4. Database Design & Tenant Isolation (Refinement #2)

### Application-Scoped Composite Constraints
To prevent cross-tenant data association **at the PostgreSQL level** (not just in Java code):
- Every tenant-owned parent table (`customers`, `billable_metrics`, `pricing_plans`, `pricing_plan_versions`, `subscriptions`, `credit_wallets`, `invoices`) defines `UNIQUE (application_id, id)`.
- Child tables carry `application_id` and declare **composite foreign keys** referencing `(application_id, parent_id)`:
  - `subscriptions`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)` and `FOREIGN KEY (application_id, plan_version_id) REFERENCES pricing_plan_versions(application_id, id)`
  - `usage_events`, `usage_aggregates`, `usage_reservations`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)` and `FOREIGN KEY (application_id, metric_id) REFERENCES billable_metrics(application_id, id)`
  - `wallet_transactions`: `FOREIGN KEY (application_id, wallet_id) REFERENCES credit_wallets(application_id, id)`
  - `invoice_line_items`: `FOREIGN KEY (application_id, invoice_id) REFERENCES invoices(application_id, id)`
  - `payments`: `FOREIGN KEY (application_id, customer_id) REFERENCES customers(application_id, id)`

This guarantees that PostgreSQL rejects any accidental attempt to link Application A's customer to Application B's plan, metric, wallet, or invoice.

### Reservation Table (`usage_reservations`)
- `id` (`UUID` PK), `application_id` (`UUID`), `customer_id` (`UUID`), `subscription_id` (`UUID`), `metric_id` (`UUID`), `wallet_id` (`UUID` NULLABLE)
- `idempotency_key` (`VARCHAR(128)`), `commit_idempotency_key` (`VARCHAR(128)` NULLABLE)
- `reserved_quantity` (`NUMERIC(19,4)`), `committed_quantity` (`NUMERIC(19,4)` NULLABLE)
- `reserved_amount` (`NUMERIC(19,4)` DEFAULT `0`), `committed_amount` (`NUMERIC(19,4)` NULLABLE)
- `status` (`RESERVED`, `COMMITTED`, `RELEASED`, `EXPIRED`)
- `expires_at` (`TIMESTAMPTZ` NOT NULL), `created_at`, `resolved_at`
- Constraints: `UNIQUE (application_id, idempotency_key)`, composite FKs to `customers`, `subscriptions`, `billable_metrics`.
- `usage_aggregates` adds `reserved_quantity NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (reserved_quantity >= 0)`.
- `credit_wallets` adds `reserved_balance NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (reserved_balance >= 0)` and `CHECK (balance >= reserved_balance)`.

---

## 5. Reservation Lifecycle (Refinement #1)

For operations whose final usage is unknown upfront (or that must hold quota/credits across external processing like an AI call):

```text
  [AIConnect Backend]               [Billing Engine (ACID)]
          |                                   |
          |-- 1. POST /sdk/usage/reservations | (idempotencyKey, estimatedQty)
          |---------------------------------->| Lock aggregate/wallet (FOR UPDATE)
          |                                   | Check available >= estimatedQty/cost
          |                                   | Create usage_reservations (RESERVED, expires_at)
          |<-- 200 { reservationId } ---------| Increment reserved_quantity / reserved_balance
          |                                   |
   [Process AI Request]                       |
          |                                   |
     +----+----+                              |
     |         |                              |
  Success    Failure / Abort                  |
     |         |                              |
     |         +-- POST .../release --------->| Lock reservation + aggregate/wallet
     |             (idempotent)               | Status -> RELEASED, decrement reserved_*
     |                                        |
     +------------ POST .../commit ---------->| Lock reservation + aggregate/wallet
                   (actualQty, commitKey)     | Status -> COMMITTED, decrement reserved_*
                                              | Add actualQty to total_quantity / debit actual cost
                                              | Insert usage_events + wallet_transactions
```

### Key Guarantees
- **Available Quota**: `hard_limit - (total_quantity + reserved_quantity) >= estimated_quantity`.
- **Available Credits**: `wallet.balance - wallet.reserved_balance >= estimated_cost`.
- **Commit Reconciliation**:
  - If `actual <= estimated`: commits `actual`, releases entire `reserved_*`, debits/records `actual`.
  - If `actual > estimated`: checks remaining available quota/balance for the delta `(actual - estimated)` while holding row locks.
- **Timeout Sweeper**: Background `@Scheduled` job runs every 30s, queries `RESERVED` rows with `expires_at < now()` using `FOR UPDATE SKIP LOCKED` (batch size 50), transitions them to `EXPIRED`, and releases `reserved_quantity` / `reserved_balance`.
- **Idempotency**: Duplicate `reserve` with same `idempotencyKey` returns the existing reservation; duplicate `commit` or `release` returns the already-settled result without double-decrementing or double-charging.

---

## 6. Pricing Rules & Rounding Specification (Refinement #3)

1. **Graduated Tier Boundaries**:
   - Tiers are contiguous from `0`, ordered by `tier_order`, with strictly increasing `up_to_quantity` (`U_1 < U_2 < ...`, final tier `up_to_quantity = NULL` representing `+∞`).
   - Boundary convention: **lower-exclusive, upper-inclusive `(prev_U, U_k]`** (starting at `0` for Tier 1, so `[0, U_1]` covers the first `U_1` units).
   - Example: Tier 1 `(0, 100]` at ₹1.00, Tier 2 `(100, 500]` at ₹0.80, Tier 3 `(500, ∞)` at ₹0.50. For `Q = 250`: `100 * 1.00 + 150 * 0.80 = ₹220.00`.
2. **Fractional Usage Handling**:
   - Usage quantities are stored as `NUMERIC(19, 4)` (`BigDecimal`, scale 4) with `quantity >= 0.0001`.
   - Tier slice widths (`max(0, min(Q, U_k) - prev_U)`) operate directly on `BigDecimal` at scale 4—no integer truncation occurs before pricing.
3. **Consistent Monetary Rounding**:
   - All intermediate price calculations retain `scale = 4`, `RoundingMode.HALF_UP`.
   - Each `invoice_line_items.amount` is rounded to `scale = 2`, `RoundingMode.HALF_UP` (nearest paisa).
   - `invoice.subtotal` and `invoice.total_due` are computed as the **exact sum of rounded `scale = 2` line item amounts**, ensuring printed line items always sum cleanly to the invoice total.
   - Prepaid wallet marginal debits round to `scale = 4` (or `scale = 2` per configured wallet precision, fixed consistently at `scale = 2` for `INR` currency debits so wallet balances stay clean in ₹/paise).

---

## 7. Failure Recovery & Resilience (Refinement #5)

| Failure Scenario | Recovery & Consistency Strategy |
|---|---|
| **Client / Network Timeouts** | SDK retries only `GET` and `POST` calls carrying a caller-supplied `idempotencyKey` using exponential backoff + jitter (max 3 attempts). Abandoned reservations auto-expire via the TTL sweeper. |
| **Database Lock / Transient Failures** | Bounded retry (up to 3 attempts, 25–100ms jitter) on `PessimisticLockingFailureException` / `CannotAcquireLockException`. Non-transient errors roll back the `@Transactional` unit cleanly with zero partial writes. |
| **Duplicate In-Progress Requests** | `idempotency_records` (or `UNIQUE(application_id, idempotency_key)` + short advisory/row coordination): if request A is still committing and request B arrives with the same key, B receives `409 REQUEST_IN_PROGRESS` (`Retry-After: 1`) or awaits completion cleanly without executing business logic twice. |
| **Delayed Payment Webhooks** | `payment_webhook_events` deduplicates via `INSERT ... ON CONFLICT (provider, provider_event_id) DO NOTHING`. Late webhooks for `UNPAID`/`PENDING` invoices still settle (`PAID`); if a late payment captures on an expired order after the invoice was already paid by another order, a tracked `payment_refunds` workflow initiates a real gateway refund (`REFUND_PENDING -> REFUNDED`) instead of faking a wallet credit. |
| **Interrupted Invoice Generation** | Guarded by partial unique index `(subscription_id, period_start, period_end) WHERE status <> 'VOID'`. Generation executes atomically in one transaction (`DRAFT` -> `FINALIZED`). A crash rolls back uncommitted state cleanly; re-running generation produces the exact same invoice with zero duplicate charges. |
