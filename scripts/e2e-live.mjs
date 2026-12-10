import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT = path.resolve(__dirname, '..');

const BACKEND_PORT = 18080;
const PROXY_PORT = 18081;
const AICONNECT_PORT = 14000;
const MAIN_WEB_PORT = 15173;
const AI_WEB_PORT = 15174;
const BACKEND_BASE = `http://127.0.0.1:${BACKEND_PORT}`;
const AICONNECT_BASE = `http://127.0.0.1:${AICONNECT_PORT}`;

function psqlScalar(sql) {
  const out = execFileSync(
    'wsl.exe',
    ['-u', 'postgres', '-e', 'psql', '-d', 'billing_engine_test', '-t', '-A', '-c', sql],
    { encoding: 'utf8' }
  );
  return out.trim();
}

async function waitForHttp(url, timeoutMs = 60000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url);
      if (res.status >= 200 && res.status < 500) return;
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`Timed out waiting for ${url}`);
}

async function httpJson(url, { method = 'GET', body, headers = {} } = {}) {
  const res = await fetch(url, {
    method,
    headers: {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...headers,
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  return { status: res.status, text, json: text ? JSON.parse(text) : null };
}

function killTree(pid) {
  if (!pid) return;
  try {
    execFileSync('cmd.exe', ['/c', `taskkill /PID ${pid} /T /F >nul 2>&1`], { stdio: 'ignore' });
  } catch {
    // ignore already exited
  }
}

async function run() {
  const jarPath = path.join(ROOT, 'backend', 'target', 'billing-engine-backend-0.1.0-SNAPSHOT.jar');
  if (!fs.existsSync(jarPath)) {
    throw new Error(`Missing packaged JAR at ${jarPath}. Run mvnw package -DskipTests first.`);
  }
  const aiServerEntry = path.join(ROOT, 'demos', 'aiconnect', 'server', 'dist', 'src', 'index.js');
  if (!fs.existsSync(aiServerEntry)) {
    throw new Error(`Missing AIConnect build at ${aiServerEntry}`);
  }

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'billing-e2e-'));
  const spawnedPids = [];

  // Thin passthrough proxy to Spring Boot ONLY to allow deterministic commit 503 test in Scenario 15
  let failCommit503Remaining = 0;
  const proxyServer = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', async () => {
      const bodyBuf = Buffer.concat(chunks);
      if (req.method === 'POST' && req.url?.includes('/commit') && failCommit503Remaining > 0) {
        failCommit503Remaining--;
        res.writeHead(503, { 'Content-Type': 'application/json' });
        res.end(
          JSON.stringify({
            success: false,
            error: { code: 'TEMPORARY_UNAVAILABLE', message: 'Simulated transient network 503 on commit' },
            timestamp: new Date().toISOString(),
          })
        );
        return;
      }

      const fwdHeaders = { ...req.headers };
      delete fwdHeaders.host;
      delete fwdHeaders['content-length'];
      const upstream = await fetch(`${BACKEND_BASE}${req.url}`, {
        method: req.method,
        headers: fwdHeaders,
        body: req.method !== 'GET' && req.method !== 'HEAD' ? bodyBuf : undefined,
      });
      const respBuf = Buffer.from(await upstream.arrayBuffer());
      const outHeaders = {};
      upstream.headers.forEach((v, k) => {
        if (k !== 'transfer-encoding' && k !== 'content-encoding' && k !== 'content-length') outHeaders[k] = v;
      });
      res.writeHead(upstream.status, outHeaders);
      res.end(respBuf);
    });
  });

  try {
    // 0. Start Spring Boot Backend & Frontend Preview servers + passthrough proxy
    await new Promise((resolve) => proxyServer.listen(PROXY_PORT, '127.0.0.1', resolve));

    const backendProc = spawn(
      'java',
      ['-Duser.timezone=UTC', '-jar', jarPath],
      {
        cwd: path.join(ROOT, 'backend'),
        env: {
          ...process.env,
          SERVER_PORT: String(BACKEND_PORT),
          DB_URL: 'jdbc:postgresql://127.0.0.1:5432/billing_engine_test',
          DB_USERNAME: 'postgres',
          DB_PASSWORD: 'postgres',
          RAZORPAY_MODE: 'simulator',
          CORS_ALLOWED_ORIGINS: `http://127.0.0.1:${MAIN_WEB_PORT},http://127.0.0.1:${AI_WEB_PORT}`,
        },
        stdio: 'ignore',
      }
    );
    spawnedPids.push(backendProc.pid);

    const mainWebProc = spawn(
      'cmd.exe',
      ['/c', `npx vite preview --host 127.0.0.1 --port ${MAIN_WEB_PORT}`],
      { cwd: path.join(ROOT, 'frontend'), stdio: 'ignore' }
    );
    spawnedPids.push(mainWebProc.pid);

    const aiWebProc = spawn(
      'cmd.exe',
      ['/c', `npx vite preview --host 127.0.0.1 --port ${AI_WEB_PORT}`],
      { cwd: path.join(ROOT, 'demos', 'aiconnect', 'web'), stdio: 'ignore' }
    );
    spawnedPids.push(aiWebProc.pid);

    await waitForHttp(`${BACKEND_BASE}/api/v1/health`, 90000);
    await waitForHttp(`http://127.0.0.1:${MAIN_WEB_PORT}`, 30000);
    await waitForHttp(`http://127.0.0.1:${AI_WEB_PORT}`, 30000);
    console.log('✓ Spring Boot (:18080), Main Frontend (:15173), and AIConnect Web (:15174) are UP');

    const sfx = randomUUID().slice(0, 8);
    const appSlug = `e2e-ai-${sfx}`;

    // 1. Developer registration & application creation
    const devReg = await httpJson(`${BACKEND_BASE}/api/v1/auth/developers/register`, {
      method: 'POST',
      body: { email: `dev1-${sfx}@example.com`, password: 'StrongPassword123!', fullName: 'E2E Developer 1' },
    });
    assert.equal(devReg.status, 201);
    const devToken = devReg.json.data.accessToken;
    const devId = devReg.json.data.developer.id;

    const dev2Reg = await httpJson(`${BACKEND_BASE}/api/v1/auth/developers/register`, {
      method: 'POST',
      body: { email: `dev2-${sfx}@example.com`, password: 'StrongPassword123!', fullName: 'E2E Developer 2' },
    });
    assert.equal(dev2Reg.status, 201);
    const dev2Token = dev2Reg.json.data.accessToken;

    const appRes = await httpJson(`${BACKEND_BASE}/api/v1/apps`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { name: `E2E AIConnect ${sfx}`, slug: appSlug, currency: 'INR', lateEventPolicy: 'ROLL_TO_CURRENT_PERIOD', lateEventMaxDays: 30 },
    });
    assert.equal(appRes.status, 201);
    const appId = appRes.json.data.id;
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM developers WHERE id='${devId}'`), '1');
    assert.equal(psqlScalar(`SELECT slug FROM applications WHERE id='${appId}'`), appSlug);
    console.log('✓ Scenario 1 verified: Developer & Application persisted in PostgreSQL 16');

    // 2. API Key creation (and verify raw key is hashed in DB)
    const keyRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/api-keys`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { name: 'aiconnect-e2e-key', scopes: 'sdk:all' },
    });
    assert.equal(keyRes.status, 201);
    const rawApiKey = keyRes.json.data.rawKey;
    const apiKeyId = keyRes.json.data.id;
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM api_keys WHERE id='${apiKeyId}' AND key_hash <> '${rawApiKey}'`), '1');
    console.log('✓ Scenario 2 verified: API key generated and stored hashed only');

    // Start REAL AIConnect Express server configured with real rawApiKey pointing at real Spring Boot (via passthrough proxy)
    const aiDataDir = path.join(ROOT, 'demos', 'aiconnect', 'server', 'data');
    const aiStoreBackup = path.join(aiDataDir, 'aiconnect-store.json');
    const hadExistingStore = fs.existsSync(aiStoreBackup);
    const prevStoreBytes = hadExistingStore ? fs.readFileSync(aiStoreBackup) : null;
    if (hadExistingStore) fs.unlinkSync(aiStoreBackup);

    const aiServerProc = spawn('node', [aiServerEntry], {
      cwd: path.join(ROOT, 'demos', 'aiconnect', 'server'),
      env: {
        ...process.env,
        PORT: String(AICONNECT_PORT),
        AICONNECT_WEB_ORIGIN: `http://127.0.0.1:${AI_WEB_PORT}`,
        BILLING_ENGINE_URL: `http://127.0.0.1:${PROXY_PORT}`,
        AICONNECT_API_KEY: rawApiKey,
        AICONNECT_APP_SLUG: appSlug,
        AICONNECT_METRIC_CODE: 'api_requests',
      },
      stdio: 'ignore',
    });
    spawnedPids.push(aiServerProc.pid);
    await waitForHttp(`${AICONNECT_BASE}/aiconnect/api/health`, 25000);
    console.log('✓ Real AIConnect Express BFF (:14000) booted using issued API key');

    // 3. Metric & pricing plan configuration
    const metricRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/metrics`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { code: 'api_requests', name: 'API Requests', aggregationType: 'SUM', unitLabel: 'requests' },
    });
    assert.equal(metricRes.status, 201);

    const freePlanRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/plans`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: {
        code: 'free-tier',
        name: 'Free Tier',
        billingMode: 'POSTPAID',
        billingInterval: 'MONTHLY',
        basePrice: 0,
        features: [
          { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
          { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: false },
        ],
        metricPricings: [
          { metricCode: 'api_requests', pricingModel: 'INCLUDED_WITH_OVERAGE', includedQuantity: 5, hardLimit: 5, unitPrice: 0 },
        ],
      },
    });
    assert.equal(freePlanRes.status, 201);
    const freePlanId = freePlanRes.json.data.id;

    const prepaidPlanRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/plans`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: {
        code: 'pro-prepaid',
        name: 'Pro Prepaid',
        billingMode: 'PREPAID',
        billingInterval: 'MONTHLY',
        basePrice: 0,
        features: [
          { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
          { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: true },
        ],
        metricPricings: [{ metricCode: 'api_requests', pricingModel: 'PER_UNIT', unitPrice: 2.0 }],
      },
    });
    assert.equal(prepaidPlanRes.status, 201);
    const prepaidPlanId = prepaidPlanRes.json.data.id;

    const postpaidPaidPlanRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/plans`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: {
        code: 'postpaid-pro',
        name: 'Postpaid Pro',
        billingMode: 'POSTPAID',
        billingInterval: 'MONTHLY',
        basePrice: 100.0,
        features: [{ featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true }],
        metricPricings: [{ metricCode: 'api_requests', pricingModel: 'PER_UNIT', unitPrice: 10.0 }],
      },
    });
    assert.equal(postpaidPaidPlanRes.status, 201);
    const postpaidPlanId = postpaidPaidPlanRes.json.data.id;
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM pricing_plans WHERE application_id='${appId}'`), '3');
    console.log('✓ Scenario 3 verified: Metrics & 3 pricing plans persisted');

    // 4. Customer registration through AIConnect (triggers real SDK upsertCustomer)
    const cust1Email = `cust1-${sfx}@example.com`;
    const cust2Email = `cust2-${sfx}@example.com`;
    const cust3Email = `cust3-${sfx}@example.com`;

    const aiReg1 = await httpJson(`${AICONNECT_BASE}/aiconnect/api/auth/register`, {
      method: 'POST',
      body: { name: 'Alice Free', email: cust1Email, password: 'Password123!' },
    });
    assert.equal(aiReg1.status, 201);
    const aiToken1 = aiReg1.json.data.accessToken;
    const extId1 = aiReg1.json.data.user.externalCustomerId;

    const aiReg2 = await httpJson(`${AICONNECT_BASE}/aiconnect/api/auth/register`, {
      method: 'POST',
      body: { name: 'Bob Prepaid', email: cust2Email, password: 'Password123!' },
    });
    assert.equal(aiReg2.status, 201);
    const aiToken2 = aiReg2.json.data.accessToken;
    const extId2 = aiReg2.json.data.user.externalCustomerId;

    const aiReg3 = await httpJson(`${AICONNECT_BASE}/aiconnect/api/auth/register`, {
      method: 'POST',
      body: { name: 'Carol Postpaid', email: cust3Email, password: 'Password123!' },
    });
    assert.equal(aiReg3.status, 201);
    const aiToken3 = aiReg3.json.data.accessToken;
    const extId3 = aiReg3.json.data.user.externalCustomerId;

    const cust1Id = psqlScalar(`SELECT id FROM customers WHERE application_id='${appId}' AND external_customer_id='${extId1}'`);
    const cust2Id = psqlScalar(`SELECT id FROM customers WHERE application_id='${appId}' AND external_customer_id='${extId2}'`);
    const cust3Id = psqlScalar(`SELECT id FROM customers WHERE application_id='${appId}' AND external_customer_id='${extId3}'`);
    assert.ok(cust1Id && cust2Id && cust3Id);
    console.log('✓ Scenario 4 verified: AIConnect registrations created real Billing Engine customers');

    // 5. Subscription & entitlement assignment
    const sub1 = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/customers/${cust1Id}/subscriptions`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { planId: freePlanId, resetPeriodOnChange: false },
    });
    assert.equal(sub1.status, 201);
    const sub2 = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/customers/${cust2Id}/subscriptions`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { planId: prepaidPlanId, resetPeriodOnChange: false },
    });
    assert.equal(sub2.status, 201);
    const sub3 = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/customers/${cust3Id}/subscriptions`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { planId: postpaidPlanId, resetPeriodOnChange: false },
    });
    assert.equal(sub3.status, 201);

    const cust1Login = await httpJson(`${BACKEND_BASE}/api/v1/auth/customers/login`, {
      method: 'POST',
      body: { applicationSlug: appSlug, email: cust1Email, password: 'Password123!' },
    });
    assert.equal(cust1Login.status, 200);
    const portalToken1 = cust1Login.json.data.accessToken;

    const cust3Login = await httpJson(`${BACKEND_BASE}/api/v1/auth/customers/login`, {
      method: 'POST',
      body: { applicationSlug: appSlug, email: cust3Email, password: 'Password123!' },
    });
    assert.equal(cust3Login.status, 200);
    const portalToken3 = cust3Login.json.data.accessToken;

    const portalEnt1 = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/entitlements`, {
      headers: { Authorization: `Bearer ${portalToken1}` },
    });
    assert.equal(portalEnt1.status, 200);
    assert.equal(portalEnt1.json.data.features.basic_ai, true);
    assert.equal(portalEnt1.json.data.features.advanced_ai, false);
    console.log('✓ Scenario 5 verified: Subscriptions & entitlements active in PostgreSQL & Portal');

    // 6 & 7 & 8. Successful AIConnect chat -> reserve & commit -> PostgreSQL & Dashboards reflect usage
    const chatReq1 = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken1}` },
      body: { prompt: 'Hello from live E2E!', mode: 'basic', requestId: 'live-req-1' },
    });
    assert.equal(chatReq1.status, 200);
    assert.equal(psqlScalar(`SELECT status FROM usage_reservations WHERE customer_id='${cust1Id}'`), 'COMMITTED');
    assert.equal(psqlScalar(`SELECT total_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '1');
    assert.equal(psqlScalar(`SELECT reserved_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '0');

    const overviewRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/analytics/overview?days=14`, {
      headers: { Authorization: `Bearer ${devToken}` },
    });
    assert.equal(overviewRes.status, 200);
    assert.equal(overviewRes.json.data.totalUsageEvents, 1);

    const portalUsage1 = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/usage`, {
      headers: { Authorization: `Bearer ${portalToken1}` },
    });
    assert.equal(portalUsage1.status, 200);
    assert.equal(portalUsage1.json.data[0].totalQuantity, 1);
    console.log('✓ Scenarios 6, 7 & 8 verified: Reserve->Commit, PostgreSQL aggregates, Developer & Customer dashboards synced');

    // 9. Duplicate request & idempotency behavior
    const dupChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken1}` },
      body: { prompt: 'Hello from live E2E!', mode: 'basic', requestId: 'live-req-1' },
    });
    assert.equal(dupChat.status, 200);
    assert.equal(dupChat.json.data.duplicate, true);
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM usage_events WHERE customer_id='${cust1Id}'`), '1');
    console.log('✓ Scenario 9 verified: Duplicate requestId did not create duplicate usage events');

    // 11. Reservation release after processing failure (test BEFORE exhausting quota!)
    const failChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken1}` },
      body: { prompt: 'Simulate processing failure', mode: 'basic', requestId: 'live-req-fail', simulateFailure: true },
    });
    assert.equal(failChat.status, 500);
    assert.equal(failChat.json.error.code, 'AI_PROCESSING_FAILED');
    assert.equal(failChat.json.data.reservationReleased, true);
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM usage_reservations WHERE customer_id='${cust1Id}' AND status='RELEASED'`), '1');
    assert.equal(psqlScalar(`SELECT reserved_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '0');
    assert.equal(psqlScalar(`SELECT total_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '1');
    console.log('✓ Scenario 11 verified: Simulated failure released reservation cleanly in PostgreSQL');

    // 10. Feature restriction & hard quota enforcement
    const advDenied = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken1}` },
      body: { prompt: 'Try Advanced AI', mode: 'advanced', requestId: 'live-adv-denied' },
    });
    assert.equal(advDenied.status, 403);
    assert.equal(advDenied.json.error.code, 'FEATURE_NOT_ENTITLED');

    for (let i = 2; i <= 5; i++) {
      const ok = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${aiToken1}` },
        body: { prompt: `Req ${i}`, mode: 'basic', requestId: `live-req-${i}` },
      });
      assert.equal(ok.status, 200);
    }
    const sixth = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken1}` },
      body: { prompt: 'Req 6 should fail', mode: 'basic', requestId: 'live-req-6' },
    });
    assert.equal(sixth.status, 429);
    assert.equal(sixth.json.error.code, 'QUOTA_EXCEEDED');
    assert.equal(psqlScalar(`SELECT total_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '5');
    console.log('✓ Scenario 10 verified: Feature gating & hard quota limit (5 max -> 6th rejected)');

    // 12. Prepaid wallet deduction & insufficient-credit rejection
    const grantRes = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/customers/${cust2Id}/wallet/credits`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { amount: 4.0, txType: 'CREDIT_GRANT', idempotencyKey: `grant-${sfx}`, description: 'E2E grant' },
    });
    assert.equal(grantRes.status, 201);

    for (let i = 1; i <= 2; i++) {
      const pChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${aiToken2}` },
        body: { prompt: `Prepaid msg ${i}`, mode: 'advanced', requestId: `prepaid-req-${i}` },
      });
      assert.equal(pChat.status, 200);
    }
    assert.equal(psqlScalar(`SELECT balance::numeric(10,2) FROM credit_wallets WHERE customer_id='${cust2Id}'`), '0.00');

    const overdraftChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken2}` },
      body: { prompt: 'Overdraft msg 3', mode: 'advanced', requestId: 'prepaid-req-3' },
    });
    assert.equal(overdraftChat.status, 402);
    assert.equal(overdraftChat.json.error.code, 'INSUFFICIENT_CREDITS');
    assert.equal(psqlScalar(`SELECT balance::numeric(10,2) FROM credit_wallets WHERE customer_id='${cust2Id}'`), '0.00');
    console.log('✓ Scenario 12 verified: Prepaid wallet deducted ₹4->₹0 & overdraft rejected cleanly');

    // 13. Invoice generation & self-service payment settlement (Carol Postpaid)
    const carolChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken3}` },
      body: { prompt: 'Postpaid message', mode: 'basic', requestId: 'carol-req-1' },
    });
    assert.equal(carolChat.status, 200);

    const invGen = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/customers/${cust3Id}/invoices/generate`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${devToken}` },
      body: { finalize: true },
    });
    assert.equal(invGen.status, 201);
    const invoiceId = invGen.json.data.id;
    assert.equal(invGen.json.data.totalDue, 110);

    const chkOut = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/payments/checkout`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${portalToken3}` },
      body: { purpose: 'INVOICE_SETTLEMENT', invoiceId, idempotencyKey: `chk-carol-${sfx}` },
    });
    assert.equal(chkOut.status, 201);
    const paymentId = chkOut.json.data.id;

    const simFailPay = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/payments/${paymentId}/simulate`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${portalToken3}` },
      body: { outcome: 'FAILED' },
    });
    assert.equal(simFailPay.status, 200);
    assert.equal(simFailPay.json.data.status, 'ATTEMPTED');

    const simOkPay = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/payments/${paymentId}/simulate`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${portalToken3}` },
      body: { outcome: 'SUCCESS' },
    });
    assert.equal(simOkPay.status, 200);
    assert.equal(simOkPay.json.data.status, 'SUCCEEDED');
    assert.equal(psqlScalar(`SELECT payment_status FROM invoices WHERE id='${invoiceId}'`), 'PAID');
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM payment_attempts WHERE payment_id='${paymentId}'`), '2');
    console.log('✓ Scenario 13 verified: Invoice generated (₹110), failed attempt retried, settled PAID in DB');

    // 14. Customer & Developer Data Isolation
    const spoofChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken3}` },
      body: { prompt: 'Spoof extId test', mode: 'basic', requestId: 'spoof-test-1', externalCustomerId: extId1 },
    });
    assert.equal(spoofChat.status, 200);
    assert.equal(psqlScalar(`SELECT total_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust1Id}'`), '5');
    assert.equal(psqlScalar(`SELECT total_quantity::numeric(10,0) FROM usage_aggregates WHERE customer_id='${cust3Id}'`), '2');

    const crossPortalInv = await httpJson(`${BACKEND_BASE}/api/v1/customer-portal/me/invoices/${invoiceId}`, {
      headers: { Authorization: `Bearer ${portalToken1}` },
    });
    assert.equal(crossPortalInv.status, 404);

    const crossDevOverview = await httpJson(`${BACKEND_BASE}/api/v1/apps/${appId}/analytics/overview`, {
      headers: { Authorization: `Bearer ${dev2Token}` },
    });
    assert.equal(crossDevOverview.status, 404);
    console.log('✓ Scenario 14 verified: Customer & Developer isolation enforced across AIConnect & Billing Engine');

    // 15. Uncertain commit recovery & safe retry against REAL PostgreSQL + Spring Boot
    failCommit503Remaining = 4; // exhausts 3 SDK retry attempts
    const uncertainChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken3}` },
      body: { prompt: 'Uncertain commit test', mode: 'basic', requestId: 'carol-uncertain-1' },
    });
    assert.equal(uncertainChat.status, 503);
    assert.equal(uncertainChat.json.error.code, 'BILLING_COMMIT_UNCERTAIN');
    assert.equal(psqlScalar(`SELECT status FROM usage_reservations WHERE customer_id='${cust3Id}' ORDER BY created_at DESC LIMIT 1`), 'RESERVED');
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM usage_events WHERE customer_id='${cust3Id}'`), '2');

    const recoveredChat = await httpJson(`${AICONNECT_BASE}/aiconnect/api/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${aiToken3}` },
      body: { prompt: 'Uncertain commit test', mode: 'basic', requestId: 'carol-uncertain-1' },
    });
    assert.equal(recoveredChat.status, 200);
    assert.equal(recoveredChat.json.data.duplicate, true);
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM usage_events WHERE customer_id='${cust3Id}'`), '3');
    assert.equal(psqlScalar(`SELECT COUNT(*) FROM usage_reservations WHERE customer_id='${cust3Id}' AND status='RESERVED'`), '0');
    console.log('✓ Scenario 15 verified: Transient 503 -> BILLING_COMMIT_UNCERTAIN -> safe retry committed once cleanly in PostgreSQL');

    // Security check on served web assets & AIConnect responses
    const mainHtml = await (await fetch(`http://127.0.0.1:${MAIN_WEB_PORT}`)).text();
    const aiHtml = await (await fetch(`http://127.0.0.1:${AI_WEB_PORT}`)).text();
    assert.ok(mainHtml.includes('Billing'));
    assert.ok(aiHtml.includes('AIConnect'));
    assert.equal(mainHtml.includes(rawApiKey), false);
    assert.equal(aiHtml.includes(rawApiKey), false);
    if (fs.existsSync(aiStoreBackup)) {
      assert.equal(fs.readFileSync(aiStoreBackup, 'utf8').includes(rawApiKey), false);
      fs.unlinkSync(aiStoreBackup);
    }
    if (hadExistingStore && prevStoreBytes) {
      fs.writeFileSync(aiStoreBackup, prevStoreBytes);
    }

    console.log('\nALL 15 LIVE MULTI-SERVICE E2E SCENARIOS PASSED AGAINST POSTGRESQL 16!');
  } finally {
    proxyServer.close();
    for (const pid of spawnedPids) {
      killTree(pid);
    }
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
