import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { createAiConnectApp } from '../src/app.js';
import { createSdkBillingClient } from '../src/billingService.js';
import { JsonDemoStore } from '../src/store.js';

interface SimCustomerState {
  id: string;
  externalCustomerId: string;
  name: string;
  email: string;
  planCode: string;
  planName: string;
  billingMode: 'POSTPAID' | 'PREPAID';
  features: Record<string, boolean>;
  hardLimit: number | null;
  used: number;
  reserved: number;
  walletBalance: number;
}

function createFakeBillingEngineServer(expectedApiKey: string) {
  const customers = new Map<string, SimCustomerState>();
  const reservations = new Map<
    string,
    {
      reservationId: string;
      externalCustomerId: string;
      metricCode: string;
      idempotencyKey: string;
      status: 'RESERVED' | 'COMMITTED' | 'RELEASED';
      reservedQty: number;
      committedQty: number | null;
      eventId: string | null;
    }
  >();
  const resByIdemp = new Map<string, string>();
  let failCommitCount = 0;
  let seq = 1;

  const server = http.createServer((req, res) => {
    const apiKey = req.headers['x-api-key'];
    if (apiKey !== expectedApiKey) {
      res.writeHead(401, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ success: false, error: { code: 'INVALID_API_KEY', message: 'Unauthorized' } }));
      return;
    }

    const chunks: Buffer[] = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const rawBody = Buffer.concat(chunks).toString('utf8');
      const body = rawBody ? JSON.parse(rawBody) : {};
      const url = new URL(req.url ?? '/', 'http://127.0.0.1');

      const send = (status: number, payload: unknown) => {
        res.writeHead(status, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ success: status >= 200 && status < 300, ...(status < 300 ? { data: payload } : { error: payload }), timestamp: new Date().toISOString() }));
      };

      // Upsert customer
      if (req.method === 'POST' && url.pathname === '/api/v1/sdk/customers') {
        const ext = body.externalCustomerId;
        const existing = customers.get(ext);
        if (existing) {
          existing.name = body.name;
          existing.email = body.email ?? existing.email;
          return send(200, { id: existing.id, applicationId: 'app_1', externalCustomerId: ext, name: existing.name, email: existing.email, status: 'ACTIVE', createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() });
        }
        const created: SimCustomerState = {
          id: `cust_${seq++}`,
          externalCustomerId: ext,
          name: body.name,
          email: body.email ?? '',
          planCode: 'free-tier',
          planName: 'Free Tier',
          billingMode: 'POSTPAID',
          features: { basic_ai: true, advanced_ai: false },
          hardLimit: 2,
          used: 0,
          reserved: 0,
          walletBalance: 0,
        };
        customers.set(ext, created);
        return send(201, { id: created.id, applicationId: 'app_1', externalCustomerId: ext, name: created.name, email: created.email, status: 'ACTIVE', createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() });
      }

      // Check entitlements
      if (req.method === 'GET' && url.pathname.startsWith('/api/v1/sdk/entitlements/')) {
        const ext = decodeURIComponent(url.pathname.split('/').pop()!);
        const cust = customers.get(ext);
        if (!cust) return send(404, { code: 'CUSTOMER_NOT_FOUND', message: 'Customer not found' });
        const feat = url.searchParams.get('featureCode');
        const allowed = !feat || Boolean(cust.features[feat]);
        return send(200, {
          customerId: cust.id,
          externalCustomerId: ext,
          hasActiveSubscription: true,
          planCode: cust.planCode,
          planName: cust.planName,
          billingMode: cust.billingMode,
          periodStart: '2026-12-01T00:00:00Z',
          periodEnd: '2027-01-01T00:00:00Z',
          allowed,
          denialReason: allowed ? null : 'FEATURE_NOT_ENTITLED',
          features: cust.features,
          quotas: [
            {
              metricCode: 'api_requests',
              usedQuantity: cust.used,
              reservedQuantity: cust.reserved,
              includedQuantity: cust.hardLimit ?? 0,
              hardLimit: cust.hardLimit,
              remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
            },
          ],
        });
      }

      // Reserve usage
      if (req.method === 'POST' && url.pathname === '/api/v1/sdk/usage/reservations') {
        const cust = customers.get(body.externalCustomerId);
        if (!cust) return send(404, { code: 'CUSTOMER_NOT_FOUND', message: 'Customer not found' });

        if (body.idempotencyKey && resByIdemp.has(body.idempotencyKey)) {
          const prev = reservations.get(resByIdemp.get(body.idempotencyKey)!)!;
          return send(200, {
            reservationId: prev.reservationId,
            customerId: cust.id,
            externalCustomerId: cust.externalCustomerId,
            metricCode: prev.metricCode,
            status: prev.status,
            reservedQuantity: prev.reservedQty,
            committedQuantity: prev.committedQty,
            reservedAmount: 0,
            committedAmount: 0,
            remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
            walletBalance: cust.walletBalance,
            eventId: prev.eventId,
            expiresAt: new Date(Date.now() + 300_000).toISOString(),
            resolvedAt: null,
            duplicate: true,
          });
        }

        if (body.featureCode && !cust.features[body.featureCode]) {
          return send(403, { code: 'FEATURE_NOT_ENTITLED', message: `Feature ${body.featureCode} not enabled` });
        }

        const qty = Number(body.estimatedQuantity);
        if (cust.billingMode === 'PREPAID' && cust.walletBalance < qty * 2) {
          return send(402, { code: 'INSUFFICIENT_CREDITS', message: 'Insufficient prepaid credits' });
        }
        if (cust.hardLimit != null && cust.used + cust.reserved + qty > cust.hardLimit) {
          return send(429, { code: 'QUOTA_EXCEEDED', message: 'Hard quota limit reached' });
        }

        cust.reserved += qty;
        const reservationId = `res_${seq++}`;
        const rec = {
          reservationId,
          externalCustomerId: cust.externalCustomerId,
          metricCode: body.metricCode,
          idempotencyKey: body.idempotencyKey ?? reservationId,
          status: 'RESERVED' as const,
          reservedQty: qty,
          committedQty: null,
          eventId: null,
        };
        reservations.set(reservationId, rec);
        if (body.idempotencyKey) resByIdemp.set(body.idempotencyKey, reservationId);
        return send(200, {
          reservationId,
          customerId: cust.id,
          externalCustomerId: cust.externalCustomerId,
          metricCode: rec.metricCode,
          status: 'RESERVED',
          reservedQuantity: qty,
          committedQuantity: null,
          reservedAmount: 0,
          committedAmount: null,
          remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
          walletBalance: cust.walletBalance,
          eventId: null,
          expiresAt: new Date(Date.now() + 300_000).toISOString(),
          resolvedAt: null,
          duplicate: false,
        });
      }

      // Commit or Release reservation
      const match = url.pathname.match(/^\/api\/v1\/sdk\/usage\/reservations\/([^/]+)\/(commit|release)$/);
      if (req.method === 'POST' && match) {
        const [, resId, action] = match;
        const rec = reservations.get(resId);
        if (!rec) return send(404, { code: 'RESERVATION_NOT_FOUND', message: 'Reservation not found' });
        const cust = customers.get(rec.externalCustomerId)!;

        if (action === 'commit') {
          if (failCommitCount > 0) {
            failCommitCount--;
            return send(503, { code: 'TEMPORARY_UNAVAILABLE', message: 'Simulated transient 503 on commit' });
          }
          if (rec.status === 'COMMITTED') {
            return send(200, {
              reservationId: rec.reservationId,
              customerId: cust.id,
              externalCustomerId: cust.externalCustomerId,
              metricCode: rec.metricCode,
              status: 'COMMITTED',
              reservedQuantity: rec.reservedQty,
              committedQuantity: rec.committedQty,
              reservedAmount: 0,
              committedAmount: 0,
              remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
              walletBalance: cust.walletBalance,
              eventId: rec.eventId,
              expiresAt: new Date().toISOString(),
              resolvedAt: new Date().toISOString(),
              duplicate: true,
            });
          }
          const actual = Number(body.actualQuantity);
          cust.reserved = Math.max(0, cust.reserved - rec.reservedQty);
          cust.used += actual;
          rec.status = 'COMMITTED';
          rec.committedQty = actual;
          rec.eventId = `evt_${seq++}`;
          return send(200, {
            reservationId: rec.reservationId,
            customerId: cust.id,
            externalCustomerId: cust.externalCustomerId,
            metricCode: rec.metricCode,
            status: 'COMMITTED',
            reservedQuantity: rec.reservedQty,
            committedQuantity: actual,
            reservedAmount: 0,
            committedAmount: 0,
            remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
            walletBalance: cust.walletBalance,
            eventId: rec.eventId,
            expiresAt: new Date().toISOString(),
            resolvedAt: new Date().toISOString(),
            duplicate: false,
          });
        }

        if (rec.status === 'RESERVED') {
          cust.reserved = Math.max(0, cust.reserved - rec.reservedQty);
          rec.status = 'RELEASED';
        }
        return send(200, {
          reservationId: rec.reservationId,
          customerId: cust.id,
          externalCustomerId: cust.externalCustomerId,
          metricCode: rec.metricCode,
          status: 'RELEASED',
          reservedQuantity: rec.reservedQty,
          committedQuantity: null,
          reservedAmount: 0,
          committedAmount: null,
          remainingQuota: cust.hardLimit != null ? Math.max(0, cust.hardLimit - cust.used - cust.reserved) : null,
          walletBalance: cust.walletBalance,
          eventId: null,
          expiresAt: new Date().toISOString(),
          resolvedAt: new Date().toISOString(),
          duplicate: false,
        });
      }

      // Usage aggregates
      if (req.method === 'GET' && url.pathname.startsWith('/api/v1/sdk/usage/customers/')) {
        const ext = decodeURIComponent(url.pathname.split('/').pop()!);
        const cust = customers.get(ext);
        if (!cust) return send(404, { code: 'CUSTOMER_NOT_FOUND', message: 'Customer not found' });
        return send(200, [
          {
            id: `agg_${cust.id}`,
            customerId: cust.id,
            externalCustomerId: ext,
            metricCode: 'api_requests',
            metricName: 'API Requests',
            unitLabel: 'requests',
            periodStart: '2026-12-01T00:00:00Z',
            periodEnd: '2027-01-01T00:00:00Z',
            totalQuantity: cust.used,
            reservedQuantity: cust.reserved,
            eventCount: cust.used,
            updatedAt: new Date().toISOString(),
          },
        ]);
      }

      // Wallet summary
      if (req.method === 'GET' && url.pathname.match(/^\/api\/v1\/sdk\/customers\/[^/]+\/wallet$/)) {
        const ext = decodeURIComponent(url.pathname.split('/')[5]);
        const cust = customers.get(ext);
        if (!cust) return send(404, { code: 'CUSTOMER_NOT_FOUND', message: 'Customer not found' });
        return send(200, {
          walletId: null,
          customerId: cust.id,
          currency: 'INR',
          balance: cust.walletBalance,
          reservedBalance: 0,
          availableBalance: cust.walletBalance,
          recentTransactions: [],
          page: 0,
          size: 15,
          totalTransactions: 0,
        });
      }

      send(404, { code: 'NOT_FOUND', message: 'Unknown route' });
    });
  });

  return {
    server,
    customers,
    reservations,
    triggerFailCommits: (count: number) => {
      failCommitCount = count;
    },
  };
}

test('AIConnect full lifecycle: chat metering, entitlement/quota rejection, failure release, idempotent retry, isolation, API key secrecy & downtime', async (t) => {
  const secretApiKey = 'sk_live_super_secret_demo_key_999999';
  const fakeBilling = createFakeBillingEngineServer(secretApiKey);
  await new Promise<void>((resolve) => fakeBilling.server.listen(0, '127.0.0.1', resolve));
  const billingPort = (fakeBilling.server.address() as { port: number }).port;
  const billingUrl = `http://127.0.0.1:${billingPort}`;

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'aiconnect-test-'));
  const storePath = path.join(tmpDir, 'store.json');
  const store = new JsonDemoStore(storePath);
  const sdkClient = createSdkBillingClient(billingUrl, secretApiKey);

  const expressApp = createAiConnectApp({
    billingClient: sdkClient,
    store,
    webOrigin: 'http://localhost:5174',
    appSlug: 'aiconnect',
    metricCode: 'api_requests',
    billingPortalUrl: 'http://localhost:5173/portal/login',
  });

  const aiServer = http.createServer(expressApp);
  await new Promise<void>((resolve) => aiServer.listen(0, '127.0.0.1', resolve));
  const aiPort = (aiServer.address() as { port: number }).port;
  const aiBase = `http://127.0.0.1:${aiPort}`;

  t.after(() => {
    aiServer.close();
    fakeBilling.server.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });

  async function callApi(p: string, method = 'GET', body?: unknown, token?: string) {
    const res = await fetch(`${aiBase}${p}`, {
      method,
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    const text = await res.text();
    assert.equal(text.includes(secretApiKey), false, 'API key MUST NEVER appear in any AIConnect HTTP response');
    return { status: res.status, json: JSON.parse(text) };
  }

  // 0. Reject client-supplied externalCustomerId hijacking attempt during public registration
  const spoofReg = await callApi('/aiconnect/api/auth/register', 'POST', {
    name: 'Attacker',
    email: 'attacker@example.com',
    password: 'Password123!',
    externalCustomerId: 'victim_billing_id',
  });
  assert.equal(spoofReg.status, 403);
  assert.equal(spoofReg.json.error.code, 'CLIENT_EXTERNAL_ID_FORBIDDEN');

  // 1. Register Alice & Bob (server assigns isolated externalCustomerIds; hardLimit = 2 on fake Free tier)
  const regAlice = await callApi('/aiconnect/api/auth/register', 'POST', {
    name: 'Alice',
    email: 'alice@example.com',
    password: 'Password123!',
  });
  assert.equal(regAlice.status, 201);
  const aliceToken = regAlice.json.data.accessToken as string;
  const aliceExtId = regAlice.json.data.user.externalCustomerId as string;
  assert.ok(aliceExtId.startsWith('aic_'));

  const regBob = await callApi('/aiconnect/api/auth/register', 'POST', {
    name: 'Bob',
    email: 'bob@example.com',
    password: 'Password123!',
  });
  assert.equal(regBob.status, 201);
  const bobToken = regBob.json.data.accessToken as string;
  const bobExtId = regBob.json.data.user.externalCustomerId as string;
  assert.notEqual(aliceExtId, bobExtId);

  // 2. Restricted entitlement rejected cleanly (`advanced_ai` disabled on free-tier)
  const deniedFeat = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Deep reasoning query', mode: 'advanced', requestId: 'req-adv-1' },
    aliceToken
  );
  assert.equal(deniedFeat.status, 403);
  assert.equal(deniedFeat.json.error.code, 'FEATURE_NOT_ENTITLED');
  assert.equal(fakeBilling.customers.get(aliceExtId)!.used, 0);

  // 3. Reservation release on simulated AI failure (usage must stay 0 & reserved must return to 0)
  const simFail = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Will fail during AI generation', mode: 'basic', requestId: 'req-fail-1', simulateFailure: true },
    aliceToken
  );
  assert.equal(simFail.status, 500);
  assert.equal(simFail.json.error.code, 'AI_PROCESSING_FAILED');
  assert.equal(simFail.json.data.reservationReleased, true);
  assert.equal(fakeBilling.customers.get(aliceExtId)!.used, 0);
  assert.equal(fakeBilling.customers.get(aliceExtId)!.reserved, 0);

  // 4. Successful chat request + idempotent retry (billed only once!)
  const okChat1 = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Hello AIConnect!', mode: 'basic', requestId: 'req-ok-1' },
    aliceToken
  );
  assert.equal(okChat1.status, 200);
  assert.equal(okChat1.json.data.assistantMessage.billingReceipt.consumedQuantity, 1);
  assert.equal(fakeBilling.customers.get(aliceExtId)!.used, 1);

  const okRetry1 = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Hello AIConnect!', mode: 'basic', requestId: 'req-ok-1' },
    aliceToken
  );
  assert.equal(okRetry1.status, 200);
  assert.equal(okRetry1.json.data.duplicate, true);
  assert.equal(fakeBilling.customers.get(aliceExtId)!.used, 1);

  // 5. Consume 2nd (and final) unit of Alice's quota with spoofed externalCustomerId, verify 3rd is blocked by QUOTA_EXCEEDED!
  const okChat2 = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Second request', mode: 'basic', requestId: 'req-ok-2', externalCustomerId: bobExtId },
    aliceToken
  );
  assert.equal(okChat2.status, 200);
  assert.equal(fakeBilling.customers.get(aliceExtId)!.used, 2);
  assert.equal(fakeBilling.customers.get(bobExtId)!.used, 0, 'Spoofed externalCustomerId MUST NOT charge Bob');

  const quotaHit = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Third request exceeds quota', mode: 'basic', requestId: 'req-ok-3' },
    aliceToken
  );
  assert.equal(quotaHit.status, 429);
  assert.equal(quotaHit.json.error.code, 'QUOTA_EXCEEDED');

  // 6. Customer isolation: Bob sees zero conversations and zero usage
  const bobConvs = await callApi('/aiconnect/api/conversations', 'GET', undefined, bobToken);
  assert.equal(bobConvs.status, 200);
  assert.equal(bobConvs.json.data.length, 0);

  // 8. Prepaid insufficient credits (402) and uncertain commit -> safe retry recovery
  const bobState = fakeBilling.customers.get(bobExtId)!;
  bobState.billingMode = 'PREPAID';
  bobState.hardLimit = null;
  bobState.walletBalance = 0;

  const noCredits = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Needs credits', mode: 'basic', requestId: 'req-prepaid-0' },
    bobToken
  );
  assert.equal(noCredits.status, 402);
  assert.equal(noCredits.json.error.code, 'INSUFFICIENT_CREDITS');

  bobState.walletBalance = 10;
  fakeBilling.triggerFailCommits(5); // exhausts all 3 SDK attempts -> AIConnect returns BILLING_COMMIT_UNCERTAIN
  const uncertainRes = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Commit interrupted', mode: 'basic', requestId: 'req-uncertain-1' },
    bobToken
  );
  assert.equal(uncertainRes.status, 503);
  assert.equal(uncertainRes.json.error.code, 'BILLING_COMMIT_UNCERTAIN');

  // Verify failed uncertain commit did NOT persist into visible conversation yet
  const bobBeforeRetry = await callApi('/aiconnect/api/conversations', 'GET', undefined, bobToken);
  assert.equal(bobBeforeRetry.json.data.length, 0);

  // Client retries safely with the SAME requestId once Billing Engine recovers
  const recovered = await callApi(
    '/aiconnect/api/chat',
    'POST',
    { prompt: 'Commit interrupted', mode: 'basic', requestId: 'req-uncertain-1' },
    bobToken
  );
  assert.equal(recovered.status, 200);
  assert.equal(bobState.used, 1);

  // 9. Store JSON never persists the API key
  const storeContents = fs.readFileSync(storePath, 'utf8');
  assert.equal(storeContents.includes(secretApiKey), false);

  // 10. Billing Engine unavailable returns 503 cleanly without creating orphaned user
  await new Promise<void>((resolve) => fakeBilling.server.close(() => resolve()));
  const offlineReg = await callApi('/aiconnect/api/auth/register', 'POST', {
    name: 'Offline User',
    email: 'offline@example.com',
    password: 'Password123!',
  });
  assert.equal(offlineReg.status, 503);
  assert.equal(offlineReg.json.error.code, 'BILLING_ENGINE_UNAVAILABLE');
  assert.equal(store.findUserByEmail('offline@example.com'), undefined);
});
