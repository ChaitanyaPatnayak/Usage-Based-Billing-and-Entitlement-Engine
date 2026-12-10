import { createAiConnectApp } from './app.js';
import { createSdkBillingClient } from './billingService.js';
import { loadConfig } from './config.js';
import { JsonDemoStore } from './store.js';

const config = loadConfig();
const billingClient = createSdkBillingClient(config.billingEngineUrl, config.apiKey);
const store = new JsonDemoStore(config.storePath);

const app = createAiConnectApp({
  billingClient,
  store,
  webOrigin: config.webOrigin,
  appSlug: config.appSlug,
  metricCode: config.metricCode,
  billingPortalUrl: config.billingPortalUrl,
});

app.listen(config.port, () => {
  console.log(`AIConnect BFF listening on http://localhost:${config.port}`);
  console.log(`Connected to Billing Engine at ${config.billingEngineUrl} (app slug: ${config.appSlug})`);
});
