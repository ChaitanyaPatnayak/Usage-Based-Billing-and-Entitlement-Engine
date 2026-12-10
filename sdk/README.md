# `@billing-engine/sdk`

Server-side TypeScript/JavaScript SDK for integrating external applications (such as AIConnect) with the Usage-Based Billing and Entitlement Engine.

## Security Requirement
Always instantiate `BillingEngineClient` strictly inside your backend server (`process.env.BILLING_API_KEY`). Never expose application API keys to browser-side code.

## Usage Example
```ts
import { BillingEngineClient, BillingEngineError } from '@billing-engine/sdk';

const billing = new BillingEngineClient({
  baseUrl: process.env.BILLING_ENGINE_URL!,
  apiKey: process.env.BILLING_API_KEY!,
});

// 1. Check feature access
const ent = await billing.checkEntitlements('user_123', 'advanced_ai');
if (!ent.allowed) throw new Error(ent.denialReason ?? 'Not entitled');

// 2. Reserve -> Process -> Commit or Release
const reservation = await billing.reserveUsage({
  externalCustomerId: 'user_123',
  metricCode: 'ai_tokens',
  estimatedQuantity: 500,
  featureCode: 'advanced_ai',
});

try {
  const actualTokens = 320;
  await billing.commitReservation(reservation.reservationId, {
    actualQuantity: actualTokens,
  });
} catch (err) {
  await billing.releaseReservation(reservation.reservationId, { reason: 'processing_failed' });
  throw err;
}
```
