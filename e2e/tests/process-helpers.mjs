import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const ROOT_DIR = path.resolve(__dirname, '..', '..');

export function spawnBackground(cmd, args, cwd, env = {}) {
  const isWin = process.platform === 'win32';
  const mergedEnv = { ...process.env, ...env };
  const child = isWin
    ? spawn('cmd.exe', ['/c', cmd, ...args], {
        cwd,
        env: mergedEnv,
        stdio: ['ignore', 'pipe', 'pipe'],
        windowsHide: true,
      })
    : spawn(cmd, args, {
        cwd,
        env: mergedEnv,
        detached: true,
        stdio: ['ignore', 'pipe', 'pipe'],
      });

  const logs = [];
  child.stdout?.on('data', (d) => {
    if (logs.length < 200) logs.push(d.toString());
  });
  child.stderr?.on('data', (d) => {
    if (logs.length < 200) logs.push(d.toString());
  });
  child._capturedLogs = logs;
  return child;
}

export async function waitHttpOk(url, timeoutMs = 90_000, child = null) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url);
      if (res.status >= 200 && res.status < 400) return;
    } catch {
      // retry until deadline
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  const tail = child?._capturedLogs?.slice(-20)?.join('') ?? '';
  throw new Error(`Timed out waiting for ${url}\n${tail}`);
}

export async function killTree(child) {
  if (!child || !child.pid) return;
  try {
    if (process.platform === 'win32') {
      execFileSync('cmd.exe', ['/c', `taskkill /PID ${child.pid} /T /F >nul 2>&1`], {
        stdio: 'ignore',
      });
    } else {
      try {
        process.kill(-child.pid, 'SIGTERM');
      } catch {
        child.kill('SIGTERM');
      }
    }
  } catch {
    // already exited
  }
}

export function createTempStoreFile(suffix) {
  const dir = path.join(os.tmpdir(), 'billing-e2e-' + suffix);
  fs.mkdirSync(dir, { recursive: true });
  return {
    dir,
    storePath: path.join(dir, 'aiconnect-store.json'),
    cleanup() {
      fs.rmSync(dir, { recursive: true, force: true });
    },
  };
}
