export interface JwtClaims {
  sub?: string;
  role?: string;
  principalType?: string;
  appId?: string;
  email?: string;
  exp?: number;
}

/**
 * Decodes JWT payload purely for UI session hints (expiry & display role).
 * Authorization is ALWAYS enforced by the Spring Boot backend.
 */
export function parseJwtClaims(token: string | null | undefined): JwtClaims | null {
  if (!token) return null;
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4);
    const decoded = atob(padded);
    return JSON.parse(decoded) as JwtClaims;
  } catch {
    return null;
  }
}

export function isJwtValidForRole(
  token: string | null | undefined,
  expectedPrincipalType: 'DEVELOPER' | 'CUSTOMER'
): boolean {
  const claims = parseJwtClaims(token);
  if (!claims) return false;
  if (claims.principalType && claims.principalType !== expectedPrincipalType) {
    return false;
  }
  if (typeof claims.exp === 'number' && claims.exp * 1000 <= Date.now()) {
    return false;
  }
  return true;
}
