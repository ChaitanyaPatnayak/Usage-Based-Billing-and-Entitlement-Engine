import fs from 'node:fs';
import { defineConfig } from '@playwright/test';

const windowsEdgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
const resolvedExecutable =
  process.env.PLAYWRIGHT_EXECUTABLE_PATH ||
  (process.platform === 'win32' && fs.existsSync(windowsEdgePath) ? windowsEdgePath : undefined);

export default defineConfig({
  testDir: './tests',
  timeout: 90_000,
  expect: {
    timeout: 15_000,
  },
  workers: 1,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: 'http://localhost:5173',
    headless: true,
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
    ...(resolvedExecutable ? { launchOptions: { executablePath: resolvedExecutable } } : {}),
  },
});
