# Key Engineering Decisions (ADRs)

This document captures the primary architectural trade-offs and implementation decisions behind the **Usage-Based Billing and Entitlement Engine**.

---

## ADR-1: Modular Monolith over Microservices

- **Decision:** Build one cohesive Spring Boot 3.4.3 backend structured into 14 domain packages (`auth`, `application`, `customer`, `metering`, `event`, `pricing`, `subscription`, `entitlement`, `quota`, `wallet`, `billing`, `payment`, `analytics`, `audit`) backed by a single PostgreSQL 16 database without Redis, Kafka, or Docker dependencies for local execution.
- **Why:**
  - Billing operations cross multiple domains that demand **strict ACID atomicity**—for example, authorizing usage consumption must simultaneously check entitlements, lock `usage_aggregates`, lock `credit_wallets`, insert a `usage_events` row, and write an immutable `wallet_transactions` debit inside a single database transaction.
  - Avoiding distributed sagas, message brokers, and service meshes eliminates operational failure modes and lets the full multi-service stack (PostgreSQL + Spring Boot + Developer Dashboard + Customer Portal + AIConnect BFF + AIConnect Web) run smoothly on an 8 GB RAM Windows 11 laptop.
- **Boundary Discipline:** Cross-module coordination flows through explicit service APIs rather than cross-package repository leaks, preserving clean extraction boundaries if throughput ever justifies separate services.

---

## ADR-2: `BigDecimal` & PostgreSQL `NUMERIC` Arithmetic with Consistent Rounding

- **Decision:** Prohibit `float`/`double` everywhere in financial or metered-quantity logic; store quantities as `NUMERIC(19,4)` and money as `NUMERIC(19,4)`/`NUMERIC(19,2)` using Java `BigDecimal`.
- **Why:**
  - IEEE-754 floating-point binary rounding introduces silent penny/paisa drift across graduated tiers and high-volume API metering.
  - `PricingCalculatorService` computes intermediate tier slices (`(prev_U, U_k]`) at scale `4` (`RoundingMode.HALF_UP`), rounds each invoice line item to scale `2`, and derives `invoice.subtotal` / `invoice.total_due` as the exact sum of rounded line items so PDF/UI breakdowns always reconcile to the paisa.

---

## ADR-3: Two-Phase `reserve -> commit / release` Alongside Atomic `authorize-and-consume`

- **Decision:** Support both:
  1. **Single-step `POST /api/v1/sdk/usage/authorize-and-consume`** for known fixed-cost operations.
  2. **Two-phase `reserve -> commit / release`** (`/api/v1/sdk/usage/reservations/**`) for variable-latency or fail-prone downstream work such as LLM inference in AIConnect.
- **Why:**
  - Reserving quota (`usage_aggregates.reserved_quantity`) and estimated prepaid funds (`credit_wallets.reserved_balance`) *before* executing an expensive external call prevents concurrent requests from racing past hard limits or wallet balances.
  - If downstream AI processing fails (`AI_PROCESSING_FAILED`), releasing the reservation returns capacity cleanly without false billing.
  - If a caller crashes before resolving a reservation, a `@Scheduled` expiration sweeper locks expired rows with PostgreSQL `FOR UPDATE SKIP LOCKED` and transitions `RESERVED -> EXPIRED` automatically.

---

## ADR-4: Canonical Lock Ordering & Bounded Pessimistic Retries

- **Decision:** Acquire PostgreSQL `FOR UPDATE` row locks in a consistent canonical order across transactions:
  1. `usage_reservations` (when committing/releasing/expiring)
  2. `usage_aggregates`
  3. `credit_wallets`
  Retry transient lock-contention exceptions up to 3 attempts with short jitter.
- **Why:** Prevents deadlocks when simultaneous `commit`, `release`, TTL sweeper, and `authorize-and-consume` transactions touch the same customer wallet and usage aggregate concurrently (`QuotaConcurrencyTest`, `WalletConcurrencyTest`).

---

## ADR-5: PostgreSQL Constraint-Backed Idempotency (`INSERT ... ON CONFLICT DO NOTHING`)

- **Decision:** Enforce idempotency at the schema level (`UNIQUE (application_id, idempotency_key)` on usage events, reservations, wallet transactions, and payments; partial unique index on active non-void invoices; `UNIQUE (provider, provider_event_id)` on `payment_webhook_events`) instead of in-memory caches.
- **Why:**
  - Network retries and webhook replays must remain safe across server restarts and concurrent workers.
  - For webhooks, `INSERT ... ON CONFLICT DO NOTHING` avoids triggering a `23505` SQL exception inside an active Hibernate transaction (which would otherwise mark the PostgreSQL transaction aborted).

---

## ADR-6: External Payment Gateway Calls Outside Database Transactions

- **Decision:** Never hold open JDBC connections or PostgreSQL row locks while calling Razorpay (`PaymentCheckoutService`, `PaymentRefundService`).
- **Why:**
  - External HTTPS requests can stall for seconds. Creating a `Payment` row in state `INITIATING` before the HTTP call, then transitioning to `PENDING` afterward (with `/payments/{id}/reconcile` recovery if the post-call DB update fails), guarantees HikariCP pools never exhaust under gateway latency while keeping order creation idempotent.
  - Furthermore, `payment.failed` webhooks record a `payment_attempts` row (`FAILED`) while leaving the order `ATTEMPTED` so a user can retry and succeed cleanly against the same checkout order.

---

## ADR-7: Immutable Plan Versions & Finalized Invoice Snapshots

- **Decision:** Editing a pricing plan creates a new `pricing_plan_versions` row (`v1 -> v2 -> ...`) rather than mutating historical versions in place, and finalizing an invoice freezes its itemized `invoice_line_items` snapshots.
- **Why:** Updating a price from ₹0.10 to ₹0.20 must never retroactively alter previously finalized invoices or historical subscription terms (`Phase4IntegrationTest`).
