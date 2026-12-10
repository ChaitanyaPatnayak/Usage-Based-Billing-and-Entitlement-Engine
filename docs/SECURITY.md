# Security Architecture & Hardening Review

This document describes the authentication, authorization, tenant isolation, payment verification, and SDK security controls implemented across the **Usage-Based Billing and Entitlement Engine** and the **AIConnect** demonstration application.

---

## 1. Authentication Model

| Actor / Surface | Endpoint Prefix | Credential Mechanism | Identity & Claims |
|---|---|---|---|
| **Developer** (SaaS tenant owner) | `/api/v1/apps/**` | Bearer JWT (`Authorization: Bearer ...`) | Signed with HMAC (`JWT_SECRET`); carries `sub` (developer UUID), `principalType=DEVELOPER`, `role=ROLE_DEVELOPER` |
| **Customer** (Self-Service Billing Portal) | `/api/v1/customer-portal/**` | Bearer JWT (`Authorization: Bearer ...`) | Scoped to `(email, applicationSlug)`; carries `sub` (customer UUID), `principalType=CUSTOMER`, `role=ROLE_CUSTOMER`, and required `appId` |
| **External Application** (`@billing-engine/sdk`) | `/api/v1/sdk/**` | Server API Key (`X-API-Key: be_live_...`) | SHA-256 hashed in `application_api_keys`; resolves non-revoked key to owning `applicationId` and `ROLE_SDK_APP` |
| **Payment Gateway Webhooks** | `/api/v1/webhooks/payments/razorpay` | HMAC-SHA256 Signature (`X-Razorpay-Signature`) | Public route permitted by Spring Security, verified cryptographically by `WebhookService` before touching any database state |
| **AIConnect Web Client** | `/aiconnect/api/**` | Express BFF session token (`Authorization: Bearer ...`) | Authenticated locally in Express BFF; maps logged-in user to server-stored `externalCustomerId` without ever exposing Billing Engine credentials |

### Credential Validation Rules (`JwtService` & Filters)
- `JwtAuthFilter` parses JWT signature and expiration (`exp`) using `JwtService.parseToken(...)`, validates that `principalType` strictly matches `role` (`DEVELOPER` ↔ `ROLE_DEVELOPER`, `CUSTOMER` ↔ `ROLE_CUSTOMER`), and rejects any `CUSTOMER` token missing `appId` with `401`.
- `ApiKeyAuthFilter` hashes incoming `X-API-Key` values with SHA-256 (`ApiKeyHasher`) and queries only non-revoked rows (`findByKeyHashAndRevokedAtIsNull`). Raw keys are displayed **once** upon creation in `/developer/api-keys` and are never stored in plaintext.
- `TenantContext` (`ThreadLocal`) binds the active `applicationId` for the request duration and is cleared deterministically inside `finally` blocks on both filters.

---

## 2. Authorization & Role Separation

Spring Security (`SecurityConfig`) enforces strict endpoint isolation:
- `/api/v1/sdk/**` requires `hasRole("SDK_APP")` — Developer and Customer JWTs are rejected (`403 FORBIDDEN`).
- `/api/v1/apps/**` requires `hasRole("DEVELOPER")` — Customer JWTs and `X-API-Key` credentials are rejected (`403 FORBIDDEN`).
- `/api/v1/customer-portal/**` requires `hasRole("CUSTOMER")` — Developer JWTs and `X-API-Key` credentials are rejected (`403 FORBIDDEN`).

Additionally:
- Every Developer controller resolves resources through `ApplicationService.getOwnedApplication(principal.id(), appId)` so Developer B cannot read or mutate Developer A's applications, customers, plans, usage, invoices, payments, or audit logs.
- Every Customer Portal endpoint scopes queries strictly to `(principal.id(), TenantContext.getApplicationId())` taken from the verified JWT—never trusting client-submitted customer IDs.

---

## 3. Database-Enforced Tenant Isolation

Application-layer ownership checks are reinforced by **PostgreSQL schema constraints** across migrations `V1`–`V5`:
- Tenant-owned parent tables (`customers`, `billable_metrics`, `pricing_plans`, `pricing_plan_versions`, `subscriptions`, `credit_wallets`, `invoices`, `payments`) declare `UNIQUE (application_id, id)`.
- Child tables (`subscriptions`, `usage_events`, `usage_aggregates`, `usage_reservations`, `wallet_transactions`, `invoice_line_items`, `payment_attempts`, `payment_refunds`) carry `application_id` and reference parents via **composite foreign keys** `(application_id, parent_id)`.
- Cross-tenant joins or accidental mismatched foreign keys are rejected by PostgreSQL itself, not only by application code.

---

## 4. Application API Key & AIConnect Integration Boundary

- `@billing-engine/sdk` (`BillingEngineClient`) throws at construction time if instantiated inside a browser context (`typeof window !== 'undefined'`) unless `allowUnsafeBrowser` is explicitly set.
- `demos/aiconnect/server` reads `AICONNECT_API_KEY` from backend environment variables (`demos/aiconnect/.env`) and never exposes `/api/v1/sdk/**` keys or credentials in API responses, Express endpoints, Vite variables (`VITE_*`), React code, or `demos/aiconnect/server/data/aiconnect-store.json`.
- **Identity Binding (`POST /aiconnect/api/auth/register`):** AIConnect explicitly rejects any client-supplied `externalCustomerId` (`403 CLIENT_EXTERNAL_ID_FORBIDDEN`) and always generates a server-owned UUID-backed `aic_<hex>` identifier. This prevents an attacker from linking a new account to an existing paying customer's billing identity.

---

## 5. Payment & Webhook Security

1. **Webhook Signature Verification:** `PaymentWebhookController` delegates raw request bytes to `WebhookService`, which verifies `X-Razorpay-Signature` before parsing JSON or querying orders (`401 INVALID_WEBHOOK_SIGNATURE` on missing/invalid signatures).
2. **Idempotent Webhook Deduplication:** `payment_webhook_events` records `(provider, provider_event_id)` using PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` to prevent replay webhooks from double-crediting wallets or double-settling invoices without corrupting the active SQL transaction.
3. **Provider-Side Verification:** Both synchronous payment verification and webhook settlement validate that the provider payment matches the expected `providerOrderId`, currency (`INR`), exact integer paise amount, and captured status.
4. **Simulator Isolation:** `PaymentSimulatorService` is gated by `app.payments.razorpay.mode=simulator`. In `live` mode, simulator calls fail immediately with `403 SIMULATOR_DISABLED`. Even in simulator mode, simulator endpoints enforce developer ownership or authenticated customer ownership (`403` on cross-customer attempts).
5. **Double-Payment Recovery:** If a late payment capture arrives on an expired order after an invoice has already been settled by another order, `WebhookService` + `PaymentRefundService` records and executes a tracked gateway refund (`payment_refunds`) rather than silently ignoring the capture or issuing unbacked wallet credits.

---

## 6. M7.3 Hardening Fixes Verified

During the M7 security review, the following concrete gaps were identified, fixed, and covered by automated regression tests (`Phase7SecurityHardeningTest.java` and `aiconnect.test.ts`):

1. **AIConnect self-registration identity hijacking:** Public `/aiconnect/api/auth/register` previously allowed optional client-supplied `externalCustomerId`. Fixed to return `403 CLIENT_EXTERNAL_ID_FORBIDDEN` (`demos/aiconnect/server/src/app.ts`) and removed the optional input from `demos/aiconnect/web/src/App.tsx`.
2. **SDK duplicate-email upsert error leak:** `CustomerService.upsertFromSdk` previously relied solely on a PostgreSQL unique constraint when a different `externalCustomerId` reused an existing customer email, risking raw `500` errors. Fixed to throw `409 CUSTOMER_EMAIL_EXISTS`.
3. **JWT claim-consistency hardening:** Added explicit verification in `JwtService.parseToken` confirming `role` matches `principalType` and `CUSTOMER` tokens include `appId`.
4. **HTTP error hygiene:** Added explicit `GlobalExceptionHandler` mappings for malformed JSON / bad UUID params (`400 INVALID_REQUEST`), unsupported HTTP methods (`405 METHOD_NOT_ALLOWED`), and unmatched routes (`404 NOT_FOUND`), ensuring non-sensitive responses without stack traces.
5. **Negative pagination clamping:** Clamped `page` with `Math.max(page, 0)` across usage event queries, audit log queries, and wallet transaction queries to eliminate `IllegalArgumentException` `500` responses on `page < 0`.

---

## 7. Security Assumptions & Known Limitations

- **Frontend JWT storage:** For local SPA simplicity without HTTPS termination, the main frontend stores Developer and Customer JWTs in `localStorage` (`billing_dev_token`, `billing_cust_token`). A production deployment over HTTPS should migrate session tokens to `HttpOnly; Secure; SameSite=Strict` cookies and enforce a strict Content Security Policy (CSP).
- **Rate limiting & brute-force protection:** Spring Boot and Express do not yet include distributed API rate limiting or account lockout after repeated failed logins; in production, enforce rate limiting at the API gateway / reverse proxy layer.
- **CORS configuration:** `app.cors.allowed-origins` defaults to `http://localhost:5173,http://localhost:5174` for local development and must be restricted via environment variables (`CORS_ALLOWED_ORIGINS`) before staging or production deployment.
- **Razorpay Live Credentials:** Production/test Razorpay credentials are never stored in Git; local development defaults to `RAZORPAY_MODE=simulator`.
