# Usage-Based Billing and Entitlement Engine

An independent, multi-tenant **B2B monetization infrastructure platform** for SaaS, AI, and API products—handling **usage metering**, **configurable pricing**, **feature entitlements**, **concurrency-safe quota enforcement**, **prepaid credit wallets**, **postpaid invoicing**, **payment sandbox reconciliation**, and a **server-side TypeScript SDK (`@billing-engine/sdk`)** proven through a live external SaaS demo (**AIConnect**).

Built as a **Spring Boot 3 + Java 17 Modular Monolith** backed by **PostgreSQL 16**, with **React 19 + TypeScript + Tailwind CSS v4** Developer & Customer dashboards.

> **Deep Dives:** [System Architecture & Diagrams](docs/ARCHITECTURE.md) · [Security Model & Hardening](docs/SECURITY.md) · [Engineering Decisions (ADRs)](docs/ENGINEERING_DECISIONS.md) · [5–7 Min Demo Script](docs/DEMO_SCRIPT.md)

---

## Problem Statement

Modern software platforms need reliable monetization primitives beyond basic checkout forms:
- Duplicate or retried usage events cannot inflate bills.
- Concurrent requests cannot race past hard usage quotas or overdraft prepaid wallets.
- Updating pricing plans must never retroactively mutate historical finalized invoices.
- External applications must enforce entitlements and meter usage through server-side APIs/SDKs without exposing billing secrets to browser clients or accessing the billing database directly.

---

## Architecture Overview

```mermaid
flowchart TB
    subgraph Clients["Client & External Applications"]
        DEV["Developer Console (:5173/developer/*)"]
        CUST["Customer Billing Portal (:5173/portal/*)"]
        AIWEB["AIConnect Web UI (:5174)"]
        AIBFF["AIConnect Express BFF (:4000)\n@billing-engine/sdk + AICONNECT_API_KEY"]
        AIWEB -->|"User Session Token"| AIBFF
    end

    subgraph Engine["Billing Engine Modular Monolith (Spring Boot 3.4.3 :8080)"]
        SEC["Security Filters (HS384 JWT + SHA-256 X-API-Key + TenantContext)"]
        MODS["auth · application · customer · metering · event\npricing · subscription · entitlement · quota\nwallet · billing · payment · analytics · audit"]
        SEC --> MODS
    end

    DEV -->|"Developer JWT"| SEC
    CUST -->|"Customer JWT"| SEC
    AIBFF -->|"Server-Side X-API-Key"| SEC

    subgraph Persistence["Storage & Payment Sandbox"]
        PG[("PostgreSQL 16 (Flyway V1-V5)\nComposite Tenant FKs & NUMERIC(19,4)")]
        RZP["Simulator / Razorpay Test Mode\nHMAC-SHA256 Webhooks"]
    end

    MODS -->|"ACID + FOR UPDATE"| PG
    MODS <-->|"Outside DB Transactions"| RZP
```

### Usage Reservation Lifecycle (`reserve -> commit / release`)

```mermaid
sequenceDiagram
    participant UI as AIConnect UI
    participant BFF as AIConnect BFF (SDK)
    participant API as Billing Engine (:8080)
    participant DB as PostgreSQL 16

    UI->>BFF: Send AI Prompt (requestId)
    BFF->>API: Check Feature Entitlements
    BFF->>API: Reserve Estimated Quota / Credits (idempotencyKey)
    API->>DB: FOR UPDATE lock aggregate + wallet, insert RESERVED row
    alt Processing Succeeds
        BFF->>API: Commit Actual Usage (idempotencyKey)
        API->>DB: COMMITTED + usage_events + wallet_transactions
        BFF-->>UI: Assistant Reply + Billing Receipt
    else Processing Fails
        BFF->>API: Release Reservation
        API->>DB: RELEASED (capacity/credits restored)
        BFF-->>UI: Clean Failure (no charge)
    end
```

---

## Key Capabilities & Hard Engineering Problems Solved

1. **Concurrency-Safe Quota & Wallet Enforcement**
   - Atomic `authorize-and-consume` and two-phase `reserve -> commit / release` workflows using PostgreSQL `FOR UPDATE` locks in canonical lock order (`usage_reservations -> usage_aggregates -> credit_wallets`).
   - Verified under multi-threaded contention: when 1 request or ₹2 balance remains, concurrent callers never breach quotas or cause wallet overdrafts (`QuotaConcurrencyTest`, `WalletConcurrencyTest`).
   - Background `@Scheduled` sweeper uses `FOR UPDATE SKIP LOCKED` to expire abandoned reservations cleanly.
2. **Event & Webhook Idempotency**
   - Duplicate usage events (`UNIQUE(application_id, idempotency_key)`) and duplicate payment webhooks (`INSERT ... ON CONFLICT DO NOTHING` on `payment_webhook_events`) never create duplicate consumption, wallet credits, or charges.
   - Explicit late-event policy (`ROLL_TO_CURRENT_PERIOD` or `REJECT_AFTER_FINALIZATION`) per application.
3. **Configurable Pricing & Financial Accuracy**
   - Supports `POSTPAID` and `PREPAID` plans, base recurring prices, `PER_UNIT`, `INCLUDED_WITH_OVERAGE`, and `GRADUATED` tiers `(prev_U, U_k]`.
   - Zero `float`/`double` usage: pure Java `BigDecimal` + PostgreSQL `NUMERIC(19,4)` & `NUMERIC(19,2)` (`RoundingMode.HALF_UP`).
   - Plan edits publish immutable new versions (`v1 -> v2`) while finalized invoices freeze `invoice_line_items` snapshots permanently.
4. **Payment Transaction Safety & Double-Payment Recovery**
   - External gateway calls execute outside DB transactions (`INITIATING -> PENDING -> ATTEMPTED -> SUCCEEDED`) with multi-attempt failure tolerance (`payment.failed` does not kill retryable orders) and `payment_refunds` tracking for late duplicate captures.
5. **Multi-Tenant Isolation (Service + Database)**
   - Role isolation (`ROLE_DEVELOPER`, `ROLE_CUSTOMER`, `ROLE_SDK_APP`) enforced in Spring Security plus PostgreSQL composite foreign keys `(application_id, parent_id)` preventing cross-tenant references at the SQL layer.
   - AIConnect enforces server-owned `aic_*` customer registration (`403 CLIENT_EXTERNAL_ID_FORBIDDEN` on client-supplied IDs) and keeps `AICONNECT_API_KEY` strictly server-side.

---

## Technology Stack & Repository Structure

- **Backend (`backend/`)**: Java 17, Spring Boot 3.4.3, Spring Security, Spring Data JPA, Hibernate, Flyway (`V1`–`V5`), PostgreSQL 16, Springdoc OpenAPI (`/swagger-ui.html`).
- **SDK (`sdk/`)**: `@billing-engine/sdk` TypeScript client with browser-guard enforcement and bounded idempotent retries ([sdk/README.md](sdk/README.md)).
- **Frontend (`frontend/`)**: React 19, TypeScript, Vite 6, Tailwind CSS v4, Recharts (`/developer/*` Developer Console & `/portal/*` Customer Portal).
- **Demo SaaS App (`demos/aiconnect/`)**: Independent Node/Express BFF (`:4000`) + React chat client (`:5174`) proving live SDK monetization ([demos/aiconnect/README.md](demos/aiconnect/README.md)).
- **Browser E2E (`e2e/`)**: Playwright full-stack Chromium/Edge browser suite covering Developer Console, Customer Portal, and AIConnect journeys.
- **CI (`/.github/workflows/ci.yml`)**: GitHub Actions pipeline executing Backend + PostgreSQL 16, SDK, Main Frontend, AIConnect, and Playwright E2E checks.

---

## Local Setup, Startup & Shutdown (Windows 11)

**Prerequisites**: Java 17+, Node.js 22+, WSL2 Ubuntu with PostgreSQL 16 initialized (`.\scripts\pg-local.ps1 -Action init`), and `npm install` run in `sdk/`, `frontend/`, `demos/aiconnect/server/`, `demos/aiconnect/web/`, and `e2e/`.

1. Optionally copy `.env.example` to `.env` (defaults use `RAZORPAY_MODE=simulator` and local WSL2 PostgreSQL `billing_engine`).
2. Start PostgreSQL 16, Spring Boot Backend (`:8080`), and Main Frontend (`:5173`):
   ```powershell
   .\scripts\start-all.ps1 -SkipAiConnect
   ```
3. Register an application + API key at `http://localhost:5173/developer/register`, copy `demos/aiconnect/.env.example` to `demos/aiconnect/.env`, set `AICONNECT_API_KEY=<raw_key>`, and restart cleanly:
   ```powershell
   .\scripts\stop-all.ps1
   .\scripts\start-all.ps1
   ```
4. Inspect service health (`:5432`, `:8080`, `:5173`, `:4000`, `:5174`) or shut down tracked processes cleanly:
   ```powershell
   .\scripts\status.ps1
   .\scripts\stop-all.ps1
   ```

---

## Testing & Verification

```powershell
# 1. Start PostgreSQL 16 for integration & concurrency tests
.\scripts\pg-local.ps1 -Action start

# 2. Backend Maven unit, integration, concurrency & security suite (16 tests)
cd backend; .\mvnw.cmd package

# 3. TypeScript SDK build & unit tests
cd ..\sdk; npm run build; npm test

# 4. Main Frontend build & utility/auth tests
cd ..\frontend; npm run build; npm test

# 5. AIConnect server build/integration tests & web production build
cd ..\demos\aiconnect\server; npm run build; npm test
cd ..\web; npm run build

# 6. Playwright real-browser E2E suite across Developer Console, Customer Portal & AIConnect (3 journeys)
cd ..\..\..\e2e; npm test

# 7. Headless multi-service 15-scenario API E2E verification
cd ..; node scripts\e2e-live.mjs
```

See [docs/DEMO_SCRIPT.md](docs/DEMO_SCRIPT.md) for a guided 5–7 minute walkthrough.

---

## Known Limitations

- **Simulated AI responses:** AIConnect uses deterministic simulated responses rather than a paid external LLM API (can be swapped behind `simulateAiResponse` without changing billing logic).
- **Local JWT persistence:** Main dashboard SPAs store JWTs in browser `localStorage` for local simplicity; production deployments behind HTTPS should use `HttpOnly; Secure; SameSite=Strict` cookies and gateway rate limiting.
- **Bundle chunking:** Recharts produces a ~902 kB minified JS chunk in `frontend/dist/`; route-based code splitting is an optional post-MVP optimization.
- **Single-currency & tax-exempt MVP:** Each application uses a single currency (`INR` default); multi-currency FX conversion and regional tax calculation are intentionally out of scope.
