import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { authApi, createCustomerPortalApi } from '../api/billingApi';
import { isJwtValidForRole } from '../lib/jwt';
import type { CustomerProfile } from '../types/api';

const SESSION_KEY = 'be_cust_session';

interface StoredCustomerSession {
  token: string;
  customer: CustomerProfile;
  applicationSlug: string;
}

interface CustomerAuthContextValue {
  isAuthenticated: boolean;
  token: string | null;
  customer: CustomerProfile | null;
  applicationSlug: string | null;
  login: (applicationSlug: string, email: string, password: string) => Promise<void>;
  logout: () => void;
  api: ReturnType<typeof createCustomerPortalApi> | null;
}

const CustomerAuthContext = createContext<CustomerAuthContextValue | null>(null);

function loadStoredSession(): StoredCustomerSession | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredCustomerSession;
    if (!parsed?.token || !parsed?.customer?.id || !isJwtValidForRole(parsed.token, 'CUSTOMER')) {
      localStorage.removeItem(SESSION_KEY);
      return null;
    }
    return parsed;
  } catch {
    localStorage.removeItem(SESSION_KEY);
    return null;
  }
}

export function CustomerAuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<StoredCustomerSession | null>(() => loadStoredSession());

  const logout = useCallback(() => {
    localStorage.removeItem(SESSION_KEY);
    setSession(null);
  }, []);

  const login = useCallback(async (applicationSlug: string, email: string, password: string) => {
    const slug = applicationSlug.trim().toLowerCase();
    const res = await authApi.loginCustomer({ applicationSlug: slug, email, password });
    const next: StoredCustomerSession = {
      token: res.accessToken,
      customer: res.customer,
      applicationSlug: slug,
    };
    localStorage.setItem(SESSION_KEY, JSON.stringify(next));
    setSession(next);
  }, []);

  const api = useMemo(
    () => (session?.token ? createCustomerPortalApi(session.token, logout) : null),
    [session?.token, logout]
  );

  const value: CustomerAuthContextValue = {
    isAuthenticated: Boolean(session?.token && isJwtValidForRole(session.token, 'CUSTOMER')),
    token: session?.token ?? null,
    customer: session?.customer ?? null,
    applicationSlug: session?.applicationSlug ?? null,
    login,
    logout,
    api,
  };

  return <CustomerAuthContext.Provider value={value}>{children}</CustomerAuthContext.Provider>;
}

export function useCustomerAuth(): CustomerAuthContextValue {
  const ctx = useContext(CustomerAuthContext);
  if (!ctx) {
    throw new Error('useCustomerAuth must be used inside CustomerAuthProvider');
  }
  return ctx;
}
