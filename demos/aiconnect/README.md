# AIConnect — Independent SaaS Demo Application

**AIConnect** is a standalone AI workspace demonstrating genuine server-to-server integration with the **Usage-Based Billing and Entitlement Engine** via `@billing-engine/sdk`.

## Architecture & Security

- **Browser UI (`demos/aiconnect/web`, port `5174`)**: React + TypeScript + Vite. Communicates **only** with AIConnect's own Express backend (`/aiconnect/api/*`). Zero Billing Engine API keys or `/api/v1/sdk/*` calls exist in browser code.
- **Express BFF (`demos/aiconnect/server`, port `4000`)**: Holds `AICONNECT_API_KEY` exclusively in Node server environment variables (`demos/aiconnect/.env`) and executes all billing actions through `BillingEngineClient` (`@billing-engine/sdk`).
- **Local Store (`demos/aiconnect/server/data/aiconnect-store.json`)**: Persists only AIConnect demo users, sessions, and chat transcripts. All billing plans, entitlements, quotas, usage aggregates, credit wallets, and invoices live authoritatively inside the Billing Engine.

## Billing Lifecycle Per Request (`POST /aiconnect/api/chat`)

1. Authenticate AIConnect session (`req.user.externalCustomerId`). Arbitrary customer IDs in request bodies are ignored.
2. Check idempotent logical `requestId` cache (returns cached reply cleanly without double-billing on completed retries, or reconciles interrupted commits).
3. Call `checkEntitlements(externalCustomerId, featureCode)` (`basic_ai` or `advanced_ai`).
4. Call `reserveUsage({ externalCustomerId, metricCode, estimatedQuantity: 1, featureCode, idempotencyKey })`.
5. Run simulated AI response (or simulated failure).
6. If AI succeeds, call `commitReservation(...)`; if AI fails, call `releaseReservation(...)` so quota/credits are returned immediately.

## Complete Setup Guide (Prerequisites Before Starting AIConnect)

1. **Start Billing Engine Backend & Main Frontend**:
   - Ensure PostgreSQL 16 (`billing_engine`) and Spring Boot backend (`http://localhost:8080`) are running, plus the Billing Engine dashboard (`http://localhost:5173`).
2. **Register AIConnect & Generate API Key**:
   - Open Developer Console (`http://localhost:5173/developer/register`), register/sign in, go to **Applications**, and create an app with slug `aiconnect` (currency `INR`).
   - Go to **API Keys**, create a key (e.g., `aiconnect-server`), and copy the one-time raw key (`sk_...`).
3. **Configure Billable Metric & Pricing Plans**:
   - In **Billable Metrics**, create metric `api_requests` (`SUM`, `requests`).
   - In **Pricing Plans**, create:
     - `free-tier` (`POSTPAID`, `MONTHLY`, base `0.00`, features: `basic_ai: true`, `advanced_ai: false`; `api_requests`: `INCLUDED_WITH_OVERAGE`, included `5`, hardLimit `5`, unitPrice `0.00`).
     - `pro-prepaid` (`PREPAID`, `MONTHLY`, base `0.00`, features: `basic_ai: true`, `advanced_ai: true`; `api_requests`: `PER_UNIT`, unitPrice `2.00`).
4. **Configure `demos/aiconnect/.env`**:
   - Copy `demos/aiconnect/.env.example` to `demos/aiconnect/.env` and set `AICONNECT_API_KEY=<your copied raw key>`.
5. **Install & Build SDK + AIConnect**:
   ```powershell
   cd sdk; npm install; npm run build
   cd ..\demos\aiconnect\server; npm install; npm run build
   cd ..\web; npm install; npm run build
   ```
6. **Start AIConnect**:
   - Terminal 1 (`demos/aiconnect/server`): `npm start` (listening on `http://localhost:4000`)
   - Terminal 2 (`demos/aiconnect/web`): `npm run dev` (listening on `http://localhost:5174`)
7. **Onboard a Demo Customer**:
   - Register a user at `http://localhost:5174` (which calls `billingClient.upsertCustomer(...)`).
   - In the Billing Engine Developer Console -> **Customers** / **Subscriptions**, assign the customer a plan (e.g. `free-tier` or `pro-prepaid` + credit grant `₹100.00`).
   - Refresh AIConnect and send messages to observe live quota deductions, wallet debits, feature blocks, and reservation releases.
