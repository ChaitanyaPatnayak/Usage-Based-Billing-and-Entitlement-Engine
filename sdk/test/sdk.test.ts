import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { BillingEngineClient, BillingEngineError } from '../src/index.js';

describe('BillingEngineClient', () => {
  it('blocks browser instantiation unless explicitly overridden', () => {
    const originalWindow = (globalThis as { window?: unknown }).window;
    (globalThis as { window?: unknown }).window = {};
    try {
      assert.throws(
        () => new BillingEngineClient({ baseUrl: 'http://localhost:8080', apiKey: 'be_live_test' }),
        /server-side code/
      );
    } finally {
      if (originalWindow === undefined) {
        delete (globalThis as { window?: unknown }).window;
      } else {
        (globalThis as { window?: unknown }).window = originalWindow;
      }
    }
  });

  it('attaches X-API-Key, retries transient 503 with same idempotencyKey, and does not retry 402/403', async () => {
    let authAttempts = 0;
    const seenKeys: string[] = [];
    let quotaRejectCount = 0;

    const server = http.createServer(async (req, res) => {
      assert.equal(req.headers['x-api-key'], 'be_live_abc_123');
      const chunks: Buffer[] = [];
      for await (const c of req) chunks.push(c as Buffer);
      const bodyStr = Buffer.concat(chunks).toString('utf8');
      const body = bodyStr ? JSON.parse(bodyStr) : {};

      if (req.url === '/api/v1/sdk/usage/authorize-and-consume') {
        if (body.externalCustomerId === 'retry-user') {
          authAttempts++;
          seenKeys.push(body.idempotencyKey);
          if (authAttempts === 1) {
            res.writeHead(503, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ success: false, error: { code: 'TEMP_DOWN', message: 'Busy' }, timestamp: new Date().toISOString() }));
            return;
          }
          res.writeHead(200, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({
            success: true,
            data: { authorized: true, eventId: 'evt-1', customerId: 'c1', metricCode: 'ai_requests', consumedQuantity: 1, totalUsed: 1, hardLimit: 5, remainingQuota: 4, walletBalance: null, duplicate: false },
            timestamp: new Date().toISOString(),
          }));
          return;
        }

        quotaRejectCount++;
        res.writeHead(402, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({
          success: false,
          error: { code: 'INSUFFICIENT_CREDITS', message: 'Wallet empty' },
          timestamp: new Date().toISOString(),
        }));
        return;
      }

      if (req.url?.startsWith('/api/v1/sdk/entitlements/')) {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({
          success: true,
          data: {
            customerId: 'c1',
            externalCustomerId: 'retry-user',
            hasActiveSubscription: true,
            planCode: 'pro',
            planName: 'Pro',
            billingMode: 'POSTPAID',
            periodStart: null,
            periodEnd: null,
            allowed: true,
            denialReason: null,
            features: { advanced_ai: true },
            quotas: [],
          },
          timestamp: new Date().toISOString(),
        }));
        return;
      }

      res.writeHead(404);
      res.end();
    });

    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    const addr = server.address();
    assert.ok(addr && typeof addr === 'object');
    const client = new BillingEngineClient({
      baseUrl: `http://127.0.0.1:${addr.port}`,
      apiKey: 'be_live_abc_123',
      maxRetries: 3,
    });

    try {
      const ent = await client.checkEntitlements('retry-user', 'advanced_ai');
      assert.equal(ent.allowed, true);
      assert.equal(ent.features.advanced_ai, true);

      const authRes = await client.authorizeAndConsume({
        externalCustomerId: 'retry-user',
        metricCode: 'ai_requests',
        quantity: 1,
      });
      assert.equal(authRes.authorized, true);
      assert.equal(authAttempts, 2);
      assert.equal(seenKeys.length, 2);
      assert.equal(seenKeys[0], seenKeys[1]);

      await assert.rejects(
        () => client.authorizeAndConsume({ externalCustomerId: 'empty-user', metricCode: 'ai_requests', quantity: 1 }),
        (err: unknown) => {
          assert.ok(err instanceof BillingEngineError);
          assert.equal(err.httpStatus, 402);
          assert.equal(err.isInsufficientCredits, true);
          assert.equal(err.isRetryable, false);
          return true;
        }
      );
      assert.equal(quotaRejectCount, 1);
    } finally {
      server.close();
    }
  });
});
