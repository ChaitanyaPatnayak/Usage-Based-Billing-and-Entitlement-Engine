# Usage-Based Billing and Entitlement Engine

A production-quality MVP of a reusable B2B monetization infrastructure platform built with a **Modular Monolith** architecture (**Java 17, Spring Boot 3.4.3, PostgreSQL 16, React 19, TypeScript, Tailwind CSS v4**), complemented by a **TypeScript Developer SDK (`@billing-engine/sdk`)** and an independent SaaS demonstration application (**AIConnect**).

---

## Architecture Overview

```text
+-------------------------------+        +----------------------------------+
|  Main SaaS UI (:5173)         |        |  AIConnect Demo Web (:5174)      |
|  - Developer Console          |        |  - Independent React Chat UI     |
|  - Customer Billing Portal    |        |  (Zero Billing Engine API Keys)  |
+---------------+---------------+        +----------------+-----------------+
                | Bearer JWT                              | AIConnect Session
                v                                         v
                |                        +----------------------------------+
                |                        |  AIConnect Express BFF (:4000)   |
                |                        |  - Holds AICONNECT_API_KEY       |
                |                        |  - Uses @billing-engine/sdk      |
                |                        |  - Local JSON chat store ONLY    |
                |                        +----------------+-----------------+
                |                                         | X-API-Key
                +--------------------+--------------------+
                                     |
                                     v
+---------------------------------------------------------------------------+
|               Billing Engine Backend (Spring Boot Modular Monolith :8080) |
|  Modules: auth · application · customer · metering · event · pricing ·    |
|           subscription · entitlement · quota · wallet · billing ·         |
|           payment · analytics · audit                                     |
+------------------------------------+--------------------------------------+
                                     | JDBC / Flyway (V1-V5) + Razorpay
                                     v
                 PostgreSQL 16 (billing_engine / billing_engine_test)
```

Detailed system design & ER diagrams: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [Architecture_and_Technical_Design.docx](Architecture_and_Technical_Design.docx).

---

## Technology Stack

- **Backend**: Java 17, Spring Boot 3.4.3, Spring Security (JWT + SHA-256 hashed API Keys), Spring Data JPA / Hibernate, Flyway, Springdoc OpenAPI (`/swagger-ui.html`).
- **Database**: PostgreSQL 16 (running cleanly inside WSL2 Ubuntu via `scripts/pg-local.ps1`, zero Docker/Redis/Kafka required).
- **Monetary Precision & Concurrency**: `BigDecimal` / PostgreSQL `NUMERIC(19,4)` & `NUMERIC(19,2)`, pessimistic row locks (`FOR UPDATE`, `SKIP LOCKED`) in canonical lock order, idempotent `INSERT ... ON CONFLICT DO NOTHING`.
- **Frontend**: React 19, TypeScript 5.7, Vite 6, Tailwind CSS v4, React Router, Recharts.
- **Developer SDK & Demo App**: Node.js 22, TypeScript `@billing-engine/sdk`, Express 4 + React/Vite (`demos/aiconnect/`).

---

## Repository Structure & Module Responsibilities

### `backend/` — Modular Monolith (`com.billingengine.*`)
| Module | Responsibility |
|---|---|
| `auth` | Developer & customer JWT auth (`HS384`), API key SHA-256 verification, strict `ROLE_DEVELOPER` / `ROLE_CUSTOMER` / `ROLE_SDK_APP` RBAC |
| `application` | Multi-tenant application CRUD, API key issuance & revocation, late-event policy config |
| `customer` | Tenant-isolated customers, SDK `upsertCustomer`, self-service Customer Portal read endpoints |
| `metering` | Configurable billable metrics (`SUM`, `COUNT`, `MAX`) |
| `event` | Idempotent usage event ingestion, UTC billing-period resolution & late-event attribution |
| `pricing` | Plans, immutable plan versions, feature permissions, `PER_UNIT` / `INCLUDED_WITH_OVERAGE` / `GRADUATED` tier calculations (`PricingCalculatorService`) |
| `subscription` | Customer plan assignments, switches, renewals, cancellations, and transition history |
| `entitlement` | Feature gate evaluation & live remaining-quota status |
| `quota` | Atomic `authorize-and-consume` + `reserve -> commit / release` workflows + expiration sweeper |
| `wallet` | Prepaid credit wallets with immutable `wallet_transactions` ledger (`CREDIT_PURCHASE`, `CREDIT_GRANT`, `USAGE_DEBIT`, `REFUND`, `ADJUSTMENT`) |
| `billing` | Invoice generation, immutable line-item snapshots, finalization/voiding, read-only `EstimatedChargeService` |
| `payment` | Checkout creation without holding DB locks, Razorpay Test Mode + local HMAC simulator, multi-attempt tracking, webhook deduplication, idempotent refunds (`payment_refunds`) |
| `analytics` | Real PostgreSQL-backed KPI counts and daily/metric Recharts projections |
| `audit` | Tenant-scoped immutable audit log trail |

### `sdk/` — `@billing-engine/sdk`
Server-side TypeScript SDK exposing `BillingEngineClient` with browser-exposure protection (`allowUnsafeBrowser: false`), bounded idempotent retries, and typed `BillingEngineError` classes. See [sdk/README.md](sdk/README.md).

### `frontend/` — Developer Console & Customer Portal
- `/developer/*`: Overview & Recharts analytics, Applications, API Keys, Metrics, Plans, Customers (360 view), Subscriptions, Usage & Periods, Invoices, Payments & Refunds, Audit Logs.
- `/portal/*`: Customer Overview (plan, features, estimated charges), Usage & Quotas, Prepaid Wallet & Credit Top-Ups, Invoices & Self-Service Checkout.

### `demos/aiconnect/` — Independent SaaS Demo App
Standalone Express BFF (`server/`, port `4000`) + React chat studio (`web/`, port `5174`) using `@billing-engine/sdk` server-side only. See [demos/aiconnect/README.md](demos/aiconnect/README.md).

---

## Database & Migrations

Flyway (`backend/src/main/resources/db/migration/`) manages schema evolution automatically at backend startup:
- `V1__phase1_foundation.sql`: Developers, applications, API keys, customers, audit logs
- `V2__phase2_usage_metering.sql`: Billable metrics, billing periods, usage events, usage aggregates
- `V3__phase3_pricing_subscriptions_quotas.sql`: Pricing plans, versions, features, tiers, subscriptions, reservations
- `V4__phase4_wallets_and_invoices.sql`: Credit wallets, immutable ledger transactions, invoices, line items
- `V5__phase5_payments_and_webhooks.sql`: Payments, payment attempts, gateway refunds, webhook deduplication

---

## Environment Configuration

1. Copy root `.env.example` to `.env` if customizing defaults (`DB_URL`, `JWT_SECRET`, `RAZORPAY_MODE=simulator` or `live`).
2. After creating an application + API key in Developer Console, copy `demos/aiconnect/.env.example` to `demos/aiconnect/.env` and set `AICONNECT_API_KEY=<raw_key>`.

> **Security**: Never commit `.env` files, never place `AICONNECT_API_KEY` in browser code, and leave `RAZORPAY_MODE=simulator` unless testing with your own Razorpay Test Mode credentials.

---

## Local Startup, Health & Shutdown (Windows 11)

**Prerequisites**: Java 17+, Node.js 22+, WSL2 Ubuntu with PostgreSQL 16 initialized (`.\scripts\pg-local.ps1 -Action init`), and `npm install` completed in `sdk/`, `frontend/`, `demos/aiconnect/server/`, and `demos/aiconnect/web/`.

**Ports**: PostgreSQL `5432` · Billing Engine Backend `8080` · Main Frontend `5173` · AIConnect BFF `4000` · AIConnect Web `5174`.

```powershell
# Start PostgreSQL 16, Spring Boot backend, Main Frontend, and AIConnect (if .env is configured)
.\scripts\start-all.ps1

# Check health of all 5 services
.\scripts\status.ps1

# Cleanly stop only tracked stack processes and PostgreSQL 16
.\scripts\stop-all.ps1
```

*Note*: If starting the stack before registering AIConnect's API key, run `.\scripts\start-all.ps1 -SkipAiConnect`, generate your key at `http://localhost:5173/developer/register`, update `demos/aiconnect/.env`, then restart via `stop-all.ps1` + `start-all.ps1`.

---

## Testing & Verification

```powershell
# 1. Backend full regression + concurrency suites (requires PostgreSQL 16 running)
.\scripts\pg-local.ps1 -Action start
cd backend; .\mvnw.cmd test

# 2. SDK build & unit tests
cd ..\sdk; npm run build; npm test

# 3. Main Frontend build & tests
cd ..\frontend; npm run build; npm test

# 4. AIConnect server build/tests & web build
cd ..\demos\aiconnect\server; npm run build; npm test
cd ..\web; npm run build

# 5. Live multi-service 15-scenario E2E suite (PostgreSQL 16 + Spring Boot + SDK + AIConnect + Frontends)
cd ..\..\..
.\mvnw.cmd -f backend\pom.xml package -DskipTests
node scripts\e2e-live.mjs
```

---

## End-to-End Demo Walkthrough

1. Open `http://localhost:5173/developer/register`, create a Developer account, and register an application with slug `aiconnect` (`INR`).
2. Under **API Keys**, create a server key and paste it into `demos/aiconnect/.env` (`AICONNECT_API_KEY`).
3. Under **Billable Metrics**, define `api_requests` (`SUM`, unit `requests`).
4. Under **Pricing Plans**, create:
   - `free-tier` (`POSTPAID`, ₹0, `basic_ai: true`, `advanced_ai: false`, included `5`, hardLimit `5`).
   - `pro-prepaid` (`PREPAID`, ₹0, `basic_ai: true`, `advanced_ai: true`, `PER_UNIT` ₹2.00).
5. Open AIConnect (`http://localhost:5174`), register a customer, then assign `free-tier` in Developer Console.
6. Verify live demos:
   - **Usage tracking & dashboard updates**: Send messages in AIConnect and inspect live aggregates & Recharts graphs in Developer Console and Customer Portal (`http://localhost:5173/portal/login`).
   - **Entitlement & quota enforcement**: Select `Advanced AI` (`FEATURE_NOT_ENTITLED`) or send a 6th request (`QUOTA_EXCEEDED`).
   - **Reservation release**: Toggle **Simulate AI failure** in AIConnect and confirm consumed quota remains unchanged.
   - **Prepaid wallet & checkout**: Switch customer to `pro-prepaid`, purchase credits in Customer Portal Simulator Checkout, consume messages (`₹2.00` each), and verify overdraft rejection (`INSUFFICIENT_CREDITS`) at `₹0.00`.
   - **Postpaid invoicing & payment settlement**: Generate + finalize an invoice in Developer Console and pay it via Customer Portal self-service checkout.

---

## Known Limitations

- Simulated AI text responses are deterministic stubs (no external LLM dependency required for MVP).
- Recharts increases the single `frontend` JS bundle chunk size (~902 kB minified / ~255 kB gzipped); dynamic route splitting is optional post-MVP.
- `scripts/start-all.ps1` uses `npm run dev` for local hot-reload; production deployments should serve built `dist/` bundles behind a reverse proxy.
- Single-currency per application (`INR` default; multi-currency FX conversion and tax calculation are intentionally outside MVP scope).
