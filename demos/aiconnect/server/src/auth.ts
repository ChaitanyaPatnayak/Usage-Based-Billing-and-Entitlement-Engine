import { randomBytes, scryptSync, timingSafeEqual } from 'node:crypto';
import type { NextFunction, Request, Response } from 'express';
import type { JsonDemoStore, LocalUser } from './store.js';

export function hashPassword(password: string): string {
  const salt = randomBytes(16).toString('hex');
  const derived = scryptSync(password, salt, 64).toString('hex');
  return `${salt}:${derived}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const [salt, expectedHex] = stored.split(':');
  if (!salt || !expectedHex) return false;
  const derived = scryptSync(password, salt, 64);
  const expected = Buffer.from(expectedHex, 'hex');
  return derived.length === expected.length && timingSafeEqual(derived, expected);
}

export interface AuthenticatedRequest extends Request {
  user?: LocalUser;
  sessionToken?: string;
}

export function requireAuth(store: JsonDemoStore) {
  return (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
    const authHeader = req.headers.authorization;
    const token = authHeader?.startsWith('Bearer ') ? authHeader.slice(7).trim() : '';
    if (!token) {
      res.status(401).json({
        success: false,
        error: { code: 'UNAUTHORIZED', message: 'AIConnect authentication required' },
      });
      return;
    }
    const found = store.findValidSession(token);
    if (!found) {
      res.status(401).json({
        success: false,
        error: { code: 'SESSION_EXPIRED', message: 'Invalid or expired AIConnect session' },
      });
      return;
    }
    req.user = found.user;
    req.sessionToken = token;
    next();
  };
}
