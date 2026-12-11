import fs from 'node:fs';
import path from 'node:path';

export interface AiConnectConfig {
  port: number;
  webOrigin: string;
  billingEngineUrl: string;
  apiKey: string;
  appSlug: string;
  metricCode: string;
  billingPortalUrl: string;
  storePath: string;
}

/**
 * Loads `.env` lines from `demos/aiconnect/.env` if present without overriding real process env vars.
 */
export function loadDotEnv(envFilePath: string): void {
  if (!fs.existsSync(envFilePath)) return;
  const lines = fs.readFileSync(envFilePath, 'utf8').split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    let val = trimmed.slice(eq + 1).trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    if (process.env[key] === undefined) {
      process.env[key] = val;
    }
  }
}

export function loadConfig(): AiConnectConfig {
  const envFile = path.resolve(process.cwd(), '..', '.env');
  loadDotEnv(envFile);

  const apiKey = (process.env.AICONNECT_API_KEY ?? '').trim();
  if (!apiKey || apiKey === 'replace_with_api_key_from_developer_dashboard') {
    throw new Error(
      'AICONNECT_API_KEY is missing. Register an application in Billing Engine Developer Dashboard, generate an API key, and set AICONNECT_API_KEY in demos/aiconnect/.env.'
    );
  }

  return {
    port: Number(process.env.PORT ?? 4000),
    webOrigin: process.env.AICONNECT_WEB_ORIGIN ?? 'http://localhost:5174',
    billingEngineUrl: (process.env.BILLING_ENGINE_URL ?? 'http://localhost:8080').replace(/\/+$/, ''),
    apiKey,
    appSlug: process.env.AICONNECT_APP_SLUG ?? 'aiconnect',
    metricCode: process.env.AICONNECT_METRIC_CODE ?? 'api_requests',
    billingPortalUrl: process.env.AICONNECT_BILLING_PORTAL_URL ?? 'http://localhost:5173/portal/login',
    storePath: path.resolve(
      process.env.AICONNECT_STORE_PATH ?? path.resolve(process.cwd(), 'data', 'aiconnect-store.json')
    ),
  };
}
