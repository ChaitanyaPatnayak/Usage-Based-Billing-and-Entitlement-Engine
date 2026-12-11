import { expect, test, type Page } from '@playwright/test';
import path from 'node:path';
import { createTempStoreFile, killTree, ROOT_DIR, spawnBackground, waitHttpOk } from './process-helpers.mjs';

test.describe.serial('Usage-Based Billing & Entitlement Engine Full Browser E2E', () => {
  const sfx = Date.now().toString().slice(-6);
  const devEmail = `e2e-dev-${sfx}@example.com`;
  const devPassword = 'StrongDevPass123!';
  const appName = `AIConnect E2E ${sfx}`;
  const appSlug = `aiconnect-e2e-${sfx}`;

  const aliceEmail = `alice-${sfx}@example.com`;
  const bobEmail = `bob-${sfx}@example.com`;
  const custPassword = 'StrongCustPass123!';

  const freeAiEmail = `free-ai-${sfx}@example.com`;
  const prepaidAiEmail = `prepaid-ai-${sfx}@example.com`;

  let backendProc = null;
  let mainWebProc = null;
  let aiServerProc = null;
  let aiWebProc = null;
  let tempStore = null;

  let rawApiKey = '';

  test.beforeAll(async () => {
    const jarPath = path.join(ROOT_DIR, 'backend', 'target', 'billing-engine-backend-0.1.0-SNAPSHOT.jar');
    backendProc = spawnBackground(
      'java',
      ['-jar', jarPath],
      path.join(ROOT_DIR, 'backend'),
      {
        DB_URL: process.env.TEST_DB_URL ?? 'jdbc:postgresql://127.0.0.1:5432/billing_engine_test',
        DB_USERNAME: process.env.DB_USERNAME ?? 'postgres',
        DB_PASSWORD: process.env.DB_PASSWORD ?? 'postgres',
        RAZORPAY_MODE: 'simulator',
      }
    );

    mainWebProc = spawnBackground(
      'npm',
      ['run', 'dev', '--', '--port', '5173', '--strictPort'],
      path.join(ROOT_DIR, 'frontend')
    );

    await waitHttpOk('http://127.0.0.1:8080/api/v1/health', 90_000, backendProc);
    await waitHttpOk('http://localhost:5173', 45_000, mainWebProc);
  });

  test.afterAll(async () => {
    await killTree(aiWebProc);
    await killTree(aiServerProc);
    await killTree(mainWebProc);
    await killTree(backendProc);
    tempStore?.cleanup();
  });

  async function navLink(page: Page, name: string) {
    await page.locator('aside:visible nav').getByRole('link', { name, exact: true }).click();
  }

  async function ensureDeveloperSession(page: Page) {
    await page.goto('/developer/overview');
    const loginEmail = page.locator('#dev-email');
    const devNav = page.locator('aside:visible nav');
    await expect(loginEmail.or(devNav)).toBeVisible();
    if (await loginEmail.isVisible()) {
      await loginEmail.fill(devEmail);
      await page.locator('#dev-password').fill(devPassword);
      await page.getByRole('button', { name: 'Sign In' }).click();
      await expect(page).toHaveURL(/\/developer\/overview/);
      await expect(devNav).toBeVisible();
    }
  }

  test('1. Developer Dashboard: register, login, app, API key, metrics, plans, customers, subscriptions, invoice & analytics', async ({
    page,
  }) => {
    // Register developer
    await page.goto('/developer/register');
    await page.locator('#reg-name').fill('E2E Architect');
    await page.locator('#reg-email').fill(devEmail);
    await page.locator('#reg-password').fill(devPassword);
    await page.getByRole('button', { name: /Create/i }).click();
    await expect(page).toHaveURL(/\/developer\/overview/);

    // Logout & sign back in
    await page.getByTitle('Sign out').click();
    await expect(page).toHaveURL(/\/developer\/login/);
    await page.locator('#dev-email').fill(devEmail);
    await page.locator('#dev-password').fill(devPassword);
    await page.getByRole('button', { name: 'Sign In' }).click();
    await expect(page).toHaveURL(/\/developer\/overview/);

    // Create Application
    await navLink(page, 'Applications');
    await page.getByPlaceholder('AIConnect', { exact: true }).fill(appName);
    await page.getByPlaceholder('aiconnect', { exact: true }).fill(appSlug);
    await page.getByRole('button', { name: 'Create Application' }).click();
    await expect(page.getByRole('heading', { name: appName })).toBeVisible();
    await expect(page.getByText('Selected', { exact: true })).toBeVisible();

    // Generate API Key and capture revealed one-time rawKey from UI
    await navLink(page, 'API Keys');
    await page.getByPlaceholder('aiconnect-server-prod', { exact: true }).fill('e2e-bff-key');
    await page.getByRole('button', { name: /Generate API Key/i }).click();
    const keyBanner = page.locator('code', { hasText: /^be_live_|^be_/ }).first();
    await expect(keyBanner).toBeVisible();
    rawApiKey = (await keyBanner.innerText()).trim();
    expect(rawApiKey.length).toBeGreaterThan(20);

    // Define Billable Metric
    await navLink(page, 'Billable Metrics');
    await page.getByPlaceholder('api_requests', { exact: true }).fill('api_requests');
    await page.getByPlaceholder('API Requests', { exact: true }).fill('API Requests');
    await page.getByRole('button', { name: 'Create Metric' }).click();
    await expect(page.getByText('Defined billable metric "api_requests"')).toBeVisible();

    // Create Free Quota (POSTPAID, ₹10.00 base, hard limit 2, basic_ai allowed only — default pre-filled)
    await navLink(page, 'Pricing Plans');
    await page.getByPlaceholder('pro-monthly', { exact: true }).fill('free-quota');
    await page.getByPlaceholder('Pro Plan', { exact: true }).fill('Free Quota');
    const planForm = page.locator('form');
    await planForm.locator('input[type="number"]').first().fill('10.00');

    await page.getByRole('button', { name: '+ Add Metric Rule' }).click();
    const freeRuleCard = planForm.locator('div.bg-slate-50').first();
    await freeRuleCard.locator('select').nth(1).selectOption('INCLUDED_WITH_OVERAGE');
    await freeRuleCard.locator('input[type="number"]').nth(0).fill('2');
    await freeRuleCard.locator('input[type="number"]').nth(1).fill('0');
    await freeRuleCard.locator('input[type="number"]').nth(2).fill('2');

    await page.getByRole('button', { name: 'Create Pricing Plan' }).click();
    await expect(page.getByText('Created pricing plan "Free Quota"')).toBeVisible();

    // Create Pro Prepaid (PREPAID, ₹0 base, basic_ai + advanced_ai allowed, ₹2/request)
    await page.getByPlaceholder('pro-monthly', { exact: true }).fill('pro-prepaid');
    await page.getByPlaceholder('Pro Plan', { exact: true }).fill('Pro Prepaid');
    await planForm.locator('select').nth(0).selectOption('PREPAID');
    await planForm.locator('input[type="number"]').first().fill('0');
    await planForm.locator('input[type="checkbox"]').nth(1).check();

    await page.getByRole('button', { name: '+ Add Metric Rule' }).click();
    const prepaidRuleCard = planForm.locator('div.bg-slate-50').first();
    await prepaidRuleCard.locator('input[type="number"]').nth(0).fill('2.00');

    await page.getByRole('button', { name: 'Create Pricing Plan' }).click();
    await expect(page.getByText('Created pricing plan "Pro Prepaid"')).toBeVisible();

    // Register Customers Alice & Bob
    await navLink(page, 'Customers');
    await page.getByPlaceholder('cust_alice_01', { exact: true }).fill(`cust_alice_${sfx}`);
    await page.getByPlaceholder('Alice Sharma', { exact: true }).fill('Alice E2E');
    await page.getByPlaceholder('alice@example.com', { exact: true }).fill(aliceEmail);
    await page.getByPlaceholder('Enables customer login', { exact: true }).fill(custPassword);
    await page.getByRole('button', { name: 'Create Customer' }).click();
    await expect(page.getByText(`cust_alice_${sfx}`, { exact: true })).toBeVisible();

    await page.getByPlaceholder('cust_alice_01', { exact: true }).fill(`cust_bob_${sfx}`);
    await page.getByPlaceholder('Alice Sharma', { exact: true }).fill('Bob E2E');
    await page.getByPlaceholder('alice@example.com', { exact: true }).fill(bobEmail);
    await page.getByPlaceholder('Enables customer login', { exact: true }).fill(custPassword);
    await page.getByRole('button', { name: 'Create Customer' }).click();
    await expect(page.getByText(`cust_bob_${sfx}`, { exact: true })).toBeVisible();

    // Assign Subscriptions: Alice -> Free Quota, Bob -> Pro Prepaid
    await navLink(page, 'Subscriptions');
    const subForm = page.locator('form');
    await expect(subForm.locator('select').nth(0)).not.toHaveValue('');
    await subForm.locator('select').nth(0).selectOption({ label: `Alice E2E (cust_alice_${sfx})` });
    await subForm.locator('select').nth(1).selectOption({ label: 'Free Quota (free-quota · POSTPAID)' });
    await page.getByRole('button', { name: 'Assign / Switch Plan' }).click();
    await expect(page.getByText('Subscription plan assigned/updated successfully.')).toBeVisible();
    await expect(page.locator('table')).toContainText(`cust_alice_${sfx}`);

    await subForm.locator('select').nth(0).selectOption({ label: `Bob E2E (cust_bob_${sfx})` });
    await subForm.locator('select').nth(1).selectOption({ label: 'Pro Prepaid (pro-prepaid · PREPAID)' });
    await page.getByRole('button', { name: 'Assign / Switch Plan' }).click();
    await expect(page.locator('table')).toContainText(`cust_bob_${sfx}`);

    // Generate & Finalize Postpaid Invoice for Alice (₹10.00 base price)
    await navLink(page, 'Invoices');
    await expect(page).toHaveURL(/\/developer\/invoices/);
    const invForm = page.locator('form', {
      has: page.getByRole('heading', { name: 'Generate Billing-Period Invoice' }),
    });
    await invForm.locator('select').selectOption({ label: `Alice E2E (cust_alice_${sfx})` });
    await invForm.locator('input[type="checkbox"]').check();
    await page.getByRole('button', { name: 'Generate Invoice' }).click();
    await expect(page.getByText(/Generated invoice INV-/).first()).toBeVisible();

    // Check Overview (live KPIs), Payments, and Audit Logs
    await navLink(page, 'Overview');
    await expect(page.getByText('1 Prepaid · 1 Postpaid')).toBeVisible();
    await expect(page.getByText('1 finalized (0 paid · 1 unpaid)').first()).toBeVisible();
    await navLink(page, 'Payments & Refunds');
    await expect(page.getByRole('heading', { name: /Payments/i })).toBeVisible();
    await navLink(page, 'Audit Logs');
    await expect(page.getByText('PLAN_CREATED').first()).toBeVisible();
  });

  test('2. Customer Portal: login, overview, usage, wallet top-up with failure+retry, and invoice settlement', async ({
    browser,
  }) => {
    // 2a. Prepaid Customer Bob: Overview, Usage, Wallet top-up (Simulated FAILED -> retry SUCCESS)
    const bobCtx = await browser.newContext();
    const bobPage = await bobCtx.newPage();
    try {
      await bobPage.goto('/portal/login');
      await bobPage.locator('#cust-app-slug').fill(appSlug);
      await bobPage.locator('#cust-email').fill(bobEmail);
      await bobPage.locator('#cust-password').fill(custPassword);
      await bobPage.getByRole('button', { name: /Sign In/i }).click();
      await expect(bobPage).toHaveURL(/\/portal\/overview/);
      await expect(bobPage.getByText('Pro Prepaid').first()).toBeVisible();
      await expect(bobPage.getByText('advanced_ai').first()).toBeVisible();

      await bobPage.locator('aside:visible nav').getByRole('link', { name: /Usage/i }).click();
      await expect(bobPage).toHaveURL(/\/portal\/usage/);

      await bobPage.locator('aside:visible nav').getByRole('link', { name: /Wallet/i }).click();
      await expect(bobPage).toHaveURL(/\/portal\/wallet/);
      await bobPage.getByRole('button', { name: '₹50.00' }).click();
      await bobPage.getByRole('button', { name: 'Proceed to Checkout' }).click();

      await expect(bobPage.getByText('Self-Service Checkout')).toBeVisible();
      await bobPage.getByRole('button', { name: 'Simulate Failed Attempt' }).click();
      await expect(bobPage.getByText(/Simulated failed payment attempt recorded/i)).toBeVisible();

      await bobPage.getByRole('button', { name: 'Complete Payment (Simulated)' }).click();
      await expect(bobPage.getByText(/Payment verified & settled/i)).toBeVisible();
      await bobPage.getByRole('button', { name: 'Close' }).click();
      await expect(bobPage.getByText(/₹50\.00/).first()).toBeVisible();
    } finally {
      await bobCtx.close();
    }

    // 2b. Postpaid Customer Alice: Finalized Invoice Payment Settlement
    const aliceCtx = await browser.newContext();
    const alicePage = await aliceCtx.newPage();
    try {
      await alicePage.goto('/portal/login');
      await alicePage.locator('#cust-app-slug').fill(appSlug);
      await alicePage.locator('#cust-email').fill(aliceEmail);
      await alicePage.locator('#cust-password').fill(custPassword);
      await alicePage.getByRole('button', { name: /Sign In/i }).click();
      await expect(alicePage).toHaveURL(/\/portal\/overview/);

      await alicePage.locator('aside:visible nav').getByRole('link', { name: /Invoices/i }).click();
      await expect(alicePage).toHaveURL(/\/portal\/invoices/);
      await alicePage.getByRole('button', { name: 'Pay Invoice' }).click();
      await expect(alicePage.getByText('Self-Service Checkout')).toBeVisible();
      await alicePage.getByRole('button', { name: 'Complete Payment (Simulated)' }).click();
      await expect(alicePage.getByText(/Payment verified & settled/i)).toBeVisible();
      await alicePage.getByRole('button', { name: 'Close' }).click();
      await expect(alicePage.getByText('PAID').first()).toBeVisible();
    } finally {
      await aliceCtx.close();
    }
  });

  async function bootstrapIfStandalone() {
    if (rawApiKey) return;
    const base = 'http://127.0.0.1:8080/api/v1';
    const postJson = async (url, body, token = null) => {
      const res = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...(token ? { Authorization: `Bearer ${token}` } : {}),
        },
        body: JSON.stringify(body),
      });
      if (!res.ok) throw new Error(`Bootstrap ${url} failed: ${res.status} ${await res.text()}`);
      return (await res.json()).data;
    };

    const dev = await postJson(`${base}/auth/developers/register`, {
      email: devEmail,
      password: devPassword,
      fullName: 'E2E Architect',
    });
    const devToken = dev.accessToken;
    const app = await postJson(`${base}/apps`, { name: appName, slug: appSlug, currency: 'INR' }, devToken);
    const keyRes = await postJson(`${base}/apps/${app.id}/api-keys`, { name: 'e2e-bff-key' }, devToken);
    rawApiKey = keyRes.rawKey;

    await postJson(
      `${base}/apps/${app.id}/metrics`,
      { code: 'api_requests', name: 'API Requests', aggregationType: 'SUM', unitLabel: 'requests' },
      devToken
    );

    await postJson(
      `${base}/apps/${app.id}/plans`,
      {
        code: 'free-quota',
        name: 'Free Quota',
        billingMode: 'POSTPAID',
        billingInterval: 'MONTHLY',
        basePrice: 10.0,
        features: [
          { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
          { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: false },
        ],
        metricPricings: [
          {
            metricCode: 'api_requests',
            pricingModel: 'INCLUDED_WITH_OVERAGE',
            includedQuantity: 2,
            overageRate: 0,
            unitPrice: 0,
            hardLimit: 2,
            tiers: [],
          },
        ],
      },
      devToken
    );

    await postJson(
      `${base}/apps/${app.id}/plans`,
      {
        code: 'pro-prepaid',
        name: 'Pro Prepaid',
        billingMode: 'PREPAID',
        billingInterval: 'MONTHLY',
        basePrice: 0,
        features: [
          { featureCode: 'basic_ai', featureName: 'Basic AI', enabled: true },
          { featureCode: 'advanced_ai', featureName: 'Advanced AI', enabled: true },
        ],
        metricPricings: [
          {
            metricCode: 'api_requests',
            pricingModel: 'PER_UNIT',
            includedQuantity: 0,
            unitPrice: 2.0,
            hardLimit: null,
            tiers: [],
          },
        ],
      },
      devToken
    );
  }

  test('3. AIConnect UI: register/login, metered chat, entitlement/failure release, idempotent retry, quota/credits exhaustion, and backend downtime', async ({
    browser,
    page,
  }) => {
    await bootstrapIfStandalone();
    expect(rawApiKey).toBeTruthy();
    tempStore = createTempStoreFile(sfx);

    aiServerProc = spawnBackground(
      'node',
      ['dist/src/index.js'],
      path.join(ROOT_DIR, 'demos', 'aiconnect', 'server'),
      {
        PORT: '4000',
        AICONNECT_WEB_ORIGIN: 'http://localhost:5174',
        BILLING_ENGINE_URL: 'http://127.0.0.1:8080',
        AICONNECT_API_KEY: rawApiKey,
        AICONNECT_APP_SLUG: appSlug,
        AICONNECT_METRIC_CODE: 'api_requests',
        AICONNECT_STORE_PATH: tempStore.storePath,
      }
    );

    aiWebProc = spawnBackground(
      'npm',
      ['run', 'dev', '--', '--port', '5174', '--strictPort'],
      path.join(ROOT_DIR, 'demos', 'aiconnect', 'web')
    );

    await waitHttpOk('http://127.0.0.1:4000/aiconnect/api/health', 30_000, aiServerProc);
    await waitHttpOk('http://localhost:5174', 30_000, aiWebProc);

    // Log Developer back in on main page for assigning plans/credits cleanly
    await ensureDeveloperSession(page);

    // 3a. Free Quota User journey in AIConnect
    const aiCtx = await browser.newContext();
    const aiPage = await aiCtx.newPage();
    let freeExtId = '';
    try {
      await aiPage.goto('http://localhost:5174');
      await aiPage.getByRole('button', { name: 'Register' }).click();
      await aiPage.getByPlaceholder('Alice Sharma').fill('AIConnect Free');
      await aiPage.getByPlaceholder('alice@example.com').fill(freeAiEmail);
      await aiPage.locator('input[type="password"]').fill(custPassword);
      await aiPage.getByRole('button', { name: 'Create AIConnect Account' }).click();

      await expect(aiPage.getByText('Live Billing Telemetry')).toBeVisible();
      // Confirm no raw API key leaked into page HTML or localStorage
      const pageContent = await aiPage.content();
      const storageDump = await aiPage.evaluate(() => JSON.stringify(window.localStorage));
      expect(pageContent).not.toContain(rawApiKey);
      expect(storageDump).not.toContain(rawApiKey);

      freeExtId = (await aiPage.locator('aside >> text=/^aic_/').first().innerText()).trim();

      // Test Sign out + Sign in
      await aiPage.getByRole('button', { name: 'Sign out' }).click();
      const signInTabBtn = aiPage.getByRole('button', { name: 'Sign In', exact: true }).first();
      await expect(signInTabBtn).toBeVisible();
      await signInTabBtn.click();
      await aiPage.getByPlaceholder('alice@example.com').fill(freeAiEmail);
      await aiPage.locator('input[type="password"]').fill(custPassword);
      await aiPage.locator('form button[type="submit"]').click();
      await expect(aiPage.getByText('Live Billing Telemetry')).toBeVisible();

      // Developer assigns Free Quota plan to Free User via UI
      await navLink(page, 'Subscriptions');
      const subForm = page.locator('form');
      await subForm.locator('select').nth(0).selectOption({ label: `AIConnect Free (${freeExtId})` });
      await subForm.locator('select').nth(1).selectOption({ label: 'Free Quota (free-quota · POSTPAID)' });
      await page.getByRole('button', { name: 'Assign / Switch Plan' }).click();
      await expect(page.getByText('Subscription plan assigned/updated successfully.')).toBeVisible();

      // Refresh AIConnect telemetry
      await aiPage.getByRole('button', { name: 'Refresh' }).click();
      await expect(aiPage.getByText('Free Quota').first()).toBeVisible();
      await expect(aiPage.getByText('0 / 2')).toBeVisible();

      // Chat #1 succeeds (Basic AI) -> 1 / 2
      const promptInput = aiPage.getByPlaceholder(/Ask AIConnect/);
      await promptInput.fill('Hello first AI prompt');
      await aiPage.getByRole('button', { name: 'Send' }).click();
      await expect(aiPage.getByText('1 / 2')).toBeVisible();

      // Restricted feature check (Advanced AI blocked)
      await aiPage.getByRole('button', { name: /Advanced AI/i }).click();
      await promptInput.fill('Try restricted model');
      await aiPage.getByRole('button', { name: 'Send' }).click();
      await expect(aiPage.getByText('FEATURE_NOT_ENTITLED')).toBeVisible();
      await expect(aiPage.getByText('1 / 2')).toBeVisible();

      // Simulated processing failure -> reservation released cleanly, quota stays 1 / 2
      await aiPage.getByRole('button', { name: /Basic AI/i }).click();
      await aiPage.getByLabel(/Simulate AI failure/i).check();
      await promptInput.fill('Prompt that fails mid-flight');
      await aiPage.getByRole('button', { name: 'Send' }).click();
      await expect(aiPage.getByText('AI_PROCESSING_FAILED')).toBeVisible();
      await expect(aiPage.getByText('1 / 2')).toBeVisible();
      await aiPage.getByLabel(/Simulate AI failure/i).uncheck();

      // Idempotent duplicate handling: let Chat #2 execute on real server via route.fetch(), return synthetic 503 to browser once,
      // then click "Retry Safely (Same requestId)" and assert [IDEMPOTENT_REPLAY] renders & quota stops at 2 / 2!
      let interceptedOnce = false;
      await aiPage.route('**/aiconnect/api/chat', async (route) => {
        if (!interceptedOnce) {
          interceptedOnce = true;
          await route.fetch();
          await route.fulfill({
            status: 503,
            contentType: 'application/json',
            body: JSON.stringify({
              success: false,
              error: {
                code: 'BILLING_COMMIT_UNCERTAIN',
                message: 'Transient gateway timeout after commit; safe to retry',
              },
            }),
          });
          return;
        }
        await route.continue();
      });

      await promptInput.fill('Second idempotent prompt');
      await aiPage.getByRole('button', { name: 'Send' }).click();
      await expect(aiPage.getByRole('button', { name: /Retry Safely/i })).toBeVisible();
      const retryRespPromise = aiPage.waitForResponse(
        (res) => res.url().includes('/aiconnect/api/chat') && res.status() === 200
      );
      await aiPage.getByRole('button', { name: /Retry Safely/i }).click();
      const retryResp = await retryRespPromise;
      const retryJson = await retryResp.json();
      expect(retryJson.data?.assistantMessage?.billingReceipt?.duplicate).toBe(true);
      await expect(aiPage.getByText('2 / 2').first()).toBeVisible();

      // Chat #3 -> Quota Exceeded
      await promptInput.fill('Third prompt exceeds quota');
      await aiPage.getByRole('button', { name: 'Send' }).click();
      await expect(aiPage.getByText('QUOTA_EXCEEDED')).toBeVisible();
    } finally {
      await aiCtx.close();
    }

    // 3b. Prepaid Customer insufficient credits + Billing Engine unavailable
    const preCtx = await browser.newContext();
    const prePage = await preCtx.newPage();
    try {
      await prePage.goto('http://localhost:5174');
      await prePage.getByRole('button', { name: 'Register' }).click();
      await prePage.getByPlaceholder('Alice Sharma').fill('AIConnect Prepaid');
      await prePage.getByPlaceholder('alice@example.com').fill(prepaidAiEmail);
      await prePage.locator('input[type="password"]').fill(custPassword);
      await prePage.getByRole('button', { name: 'Create AIConnect Account' }).click();
      await expect(prePage.getByText('Live Billing Telemetry')).toBeVisible();

      const preExtId = (await prePage.locator('aside >> text=/^aic_/').first().innerText()).trim();

      // Developer grants ₹2.00 & assigns Pro Prepaid via Customers 360 UI
      await navLink(page, 'Customers');
      await page.getByText(preExtId).first().click();
      const subCard = page.locator('div.border-slate-200', { hasText: 'Active Subscription' });
      await expect(subCard).toBeVisible();
      await subCard.locator('select').first().selectOption({ label: 'Pro Prepaid (PREPAID)' });
      await subCard.getByRole('button', { name: 'Assign' }).click();
      await expect(page.getByText(`Assigned plan to ${preExtId}.`)).toBeVisible();

      const walletCard = page.locator('div.border-slate-200', { hasText: 'Prepaid Credit Wallet' });
      await walletCard.locator('input[type="number"]').fill('2.00');
      await walletCard.getByRole('button', { name: 'Apply' }).click();
      await expect(page.getByText(`Updated wallet ledger for ${preExtId}.`)).toBeVisible();

      // Prepaid User refreshes telemetry, sends 1 message (balance drops ₹2.00 -> ₹0.00), then 2nd rejected
      await prePage.getByRole('button', { name: 'Refresh' }).click();
      await expect(prePage.getByText('INR 2.00').first()).toBeVisible();

      const prePrompt = prePage.getByPlaceholder(/Ask AIConnect/);
      await prePrompt.fill('First prepaid chat uses INR 2');
      await prePage.getByRole('button', { name: 'Send' }).click();
      await expect(prePage.getByText('INR 0.00').first()).toBeVisible();

      await prePrompt.fill('Second prepaid chat fails insufficient credits');
      await prePage.getByRole('button', { name: 'Send' }).click();
      await expect(prePage.getByText('INSUFFICIENT_CREDITS').first()).toBeVisible();

      // Verify Developer Overview & Usage reflect real AIConnect consumption
      await navLink(page, 'Overview');
      await expect(page.locator('.recharts-responsive-container').first()).toBeVisible();
      await navLink(page, 'Usage & Periods');
      await expect(page.getByText('api_requests').first()).toBeVisible();

      // Billing Engine Unavailable test: stop Spring Boot backend process and trigger chat
      await killTree(backendProc);
      backendProc = null;
      await prePrompt.fill('Chat while billing engine is down');
      await prePage.getByRole('button', { name: 'Send' }).click();
      await expect(prePage.getByText('BILLING_ENGINE_UNAVAILABLE').first()).toBeVisible();
    } finally {
      await preCtx.close();
    }
  });
});
