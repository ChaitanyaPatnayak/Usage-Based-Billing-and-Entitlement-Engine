# Live Demonstration Script (5–7 Minutes)

This walkthrough demonstrates the complete **Usage-Based Billing & Entitlement Engine** running live across PostgreSQL 16, Spring Boot (`:8080`), Developer Console / Customer Portal (`:5173`), TypeScript SDK, and **AIConnect** (`:4000` + `:5174`).

---

## Step 0: Start the Base Platform (0:00 – 0:45)

Run from the repository root in PowerShell:

```powershell
# First-time only (initializes WSL2 PostgreSQL 16 + billing_engine databases)
.\scripts\pg-local.ps1 -Action init

# Start PostgreSQL 16 + Billing Engine Backend (:8080) + Main Frontend (:5173)
.\scripts\start-all.ps1 -SkipAiConnect
```

Verify health:

```powershell
.\scripts\status.ps1
```

---

## Step 1: Register SaaS Application, Key, Metric & Pricing Plans (0:45 – 2:00)

1. Open **Developer Console** at `http://localhost:5173/developer/register`.
2. Register a developer account -> automatically lands on `/developer/overview`.
3. Go to **Applications** -> create **AIConnect** with slug `aiconnect` and currency `INR`.
4. Go to **API Keys** -> generate a key (e.g. `aiconnect-demo-key`) -> copy the one-time `be_live_...` raw key.
5. Configure AIConnect backend (`demos/aiconnect/.env`) with that key (`AICONNECT_API_KEY=...`, `AICONNECT_APP_SLUG=aiconnect`), then restart stack cleanly so AIConnect boots:
   ```powershell
   .\scripts\stop-all.ps1
   .\scripts\start-all.ps1
   ```
6. Go to **Billable Metrics** -> define `api_requests` (`SUM`, unit `requests`).
7. Go to **Pricing Plans** and create two distinct billing modes without writing any AIConnect code:
   - **`free-quota` (`POSTPAID`)**: Base `₹10.00`, features `basic_ai: Allowed` and `advanced_ai: Restricted`, metric rule `api_requests` (`INCLUDED_WITH_OVERAGE`, Included `2`, Overage `₹0`, Hard Limit `2`).
   - **`pro-prepaid` (`PREPAID`)**: Base `₹0.00`, features `basic_ai: Allowed` and `advanced_ai: Allowed`, metric rule `api_requests` (`PER_UNIT`, Unit Price `₹2.00`, Hard Limit blank).

---

## Step 2: Independent AIConnect Onboarding & Real Metering (2:00 – 3:30)

1. Open **AIConnect** at `http://localhost:5174`.
2. Click **Register**, enter name/email/password (`>= 8` chars), and submit.
   - Behind the scenes, AIConnect Express BFF generates a server-owned `aic_*` external customer ID and calls `billingClient.upsertCustomer(...)` via `@billing-engine/sdk` using the server-side `AICONNECT_API_KEY`.
   - Note that the browser never sees `AICONNECT_API_KEY`.
3. In **Developer Console -> Subscriptions**, assign **`Free Quota (POSTPAID)`** to the new `aic_*` customer.
4. Return to **AIConnect** and click **Refresh** in **Live Billing Telemetry**:
   - Plan shows `Free Quota (POSTPAID)`, Quota shows `0 / 2`, Features show `basic_ai ALLOWED` and `advanced_ai RESTRICTED`.
5. Send a message with **Basic AI**:
   - Request succeeds, response renders a billing receipt (`evt:...`, `res:...`, `qty:1`, `quota_left:1`), and telemetry updates to `1 / 2`.

---

## Step 3: Entitlement Gate, Reservation Release & Hard Quota (3:30 – 4:45)

1. Switch AIConnect model button to **Advanced AI (`advanced_ai`)** and send a prompt:
   - Rejected immediately with `FEATURE_NOT_ENTITLED`; quota stays `1 / 2`.
2. Switch back to **Basic AI**, check **Simulate AI failure (test reservation release)**, and send a prompt:
   - Fails cleanly with `AI_PROCESSING_FAILED`; AIConnect calls `billingClient.releaseReservation(...)`; quota stays `1 / 2`.
3. Uncheck **Simulate AI failure**, send Prompt #2 (`2 / 2`), then send Prompt #3:
   - Rejected atomically by PostgreSQL with `QUOTA_EXCEEDED` (`HTTP 402`).
4. Open **Developer Console -> Overview / Usage & Periods** to show real aggregated events and Recharts trend charts updating live.

---

## Step 4: Prepaid Wallet & Customer Self-Service Checkout (4:45 – 6:15)

1. In **Developer Console -> Subscriptions**, switch the customer from `Free Quota` to **`Pro Prepaid (PREPAID)`**.
2. Open the **Customer Billing Portal** (`http://localhost:5173/portal/login?app=aiconnect`) and sign in with the customer's email and password.
3. Visit **Plan & Overview** (`advanced_ai` now `ALLOWED`) -> go to **Credit Wallet**:
   - Select `₹50.00` -> click **Proceed to Checkout**.
   - In **Self-Service Checkout**, click **Simulate Failed Attempt** first (`ATTEMPTED`, balance remains `₹0.00`), then click **Complete Payment (Simulated)** (`SUCCEEDED`, ledger records `PAYMENT_TOPUP +₹50.00`).
4. Switch back to **AIConnect**, click **Refresh** (`INR 50.00`, `advanced_ai ALLOWED`), and send an **Advanced AI** prompt:
   - Request succeeds and real-time prepaid wallet balance drops from `₹50.00` to `₹48.00`.

---

## Step 5: Postpaid Invoice Snapshot & Shutdown (6:15 – 7:00)

1. In **Developer Console -> Invoices**, generate and finalize an invoice for any postpaid customer -> verify immutable line items and pricing snapshot (`INV-...`, `FINALIZED`).
2. Settle the invoice from **Customer Portal -> Invoices & Payments** -> verify status becomes `PAID`.
3. Shut down all local processes cleanly:
   ```powershell
   .\scripts\stop-all.ps1
   ```
