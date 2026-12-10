import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { authApi, createDeveloperApi } from '../api/billingApi';
import { isJwtValidForRole } from '../lib/jwt';
import type { ApplicationResponse, DeveloperProfile } from '../types/api';

const SESSION_KEY = 'be_dev_session';
const SELECTED_APP_KEY = 'be_dev_selected_app';

interface StoredDeveloperSession {
  token: string;
  developer: DeveloperProfile;
}

interface DeveloperAuthContextValue {
  isAuthenticated: boolean;
  token: string | null;
  developer: DeveloperProfile | null;
  apps: ApplicationResponse[];
  appsLoading: boolean;
  appsError: unknown;
  selectedAppId: string | null;
  selectedApp: ApplicationResponse | null;
  setSelectedAppId: (appId: string | null) => void;
  refreshApps: () => Promise<void>;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, fullName: string) => Promise<void>;
  logout: () => void;
  api: ReturnType<typeof createDeveloperApi> | null;
}

const DeveloperAuthContext = createContext<DeveloperAuthContextValue | null>(null);

function loadStoredSession(): StoredDeveloperSession | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredDeveloperSession;
    if (!parsed?.token || !parsed?.developer?.id || !isJwtValidForRole(parsed.token, 'DEVELOPER')) {
      localStorage.removeItem(SESSION_KEY);
      return null;
    }
    return parsed;
  } catch {
    localStorage.removeItem(SESSION_KEY);
    return null;
  }
}

export function DeveloperAuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<StoredDeveloperSession | null>(() => loadStoredSession());
  const [apps, setApps] = useState<ApplicationResponse[]>([]);
  const [appsLoading, setAppsLoading] = useState(false);
  const [appsError, setAppsError] = useState<unknown>(null);
  const [selectedAppId, setSelectedAppIdState] = useState<string | null>(
    () => localStorage.getItem(SELECTED_APP_KEY)
  );
  const selectedAppIdRef = useRef<string | null>(selectedAppId);
  selectedAppIdRef.current = selectedAppId;

  const logout = useCallback(() => {
    localStorage.removeItem(SESSION_KEY);
    setSession(null);
    setApps([]);
    setAppsError(null);
  }, []);

  const setSelectedAppId = useCallback((appId: string | null) => {
    setSelectedAppIdState(appId);
    if (appId) {
      localStorage.setItem(SELECTED_APP_KEY, appId);
    } else {
      localStorage.removeItem(SELECTED_APP_KEY);
    }
  }, []);

  const api = useMemo(
    () => (session?.token ? createDeveloperApi(session.token, logout) : null),
    [session?.token, logout]
  );

  const refreshApps = useCallback(async () => {
    if (!api) {
      setApps([]);
      return;
    }
    setAppsLoading(true);
    setAppsError(null);
    try {
      const list = await api.listApps();
      setApps(list);
      if (list.length > 0) {
        const currentSelected = selectedAppIdRef.current;
        const stillValid = currentSelected && list.some((a) => a.id === currentSelected);
        if (!stillValid) {
          setSelectedAppId(list[0].id);
        }
      } else {
        setSelectedAppId(null);
      }
    } catch (err) {
      setAppsError(err);
    } finally {
      setAppsLoading(false);
    }
  }, [api, setSelectedAppId]);

  useEffect(() => {
    if (session?.token) {
      void refreshApps();
    }
  }, [session?.token, refreshApps]);

  const persistSession = useCallback((token: string, developer: DeveloperProfile) => {
    const next: StoredDeveloperSession = { token, developer };
    localStorage.setItem(SESSION_KEY, JSON.stringify(next));
    setSession(next);
  }, []);

  const login = useCallback(
    async (email: string, password: string) => {
      const res = await authApi.loginDeveloper({ email, password });
      persistSession(res.accessToken, res.developer);
    },
    [persistSession]
  );

  const register = useCallback(
    async (email: string, password: string, fullName: string) => {
      const res = await authApi.registerDeveloper({ email, password, fullName });
      persistSession(res.accessToken, res.developer);
    },
    [persistSession]
  );

  const selectedApp = useMemo(
    () => apps.find((a) => a.id === selectedAppId) ?? null,
    [apps, selectedAppId]
  );

  const value: DeveloperAuthContextValue = {
    isAuthenticated: Boolean(session?.token && isJwtValidForRole(session.token, 'DEVELOPER')),
    token: session?.token ?? null,
    developer: session?.developer ?? null,
    apps,
    appsLoading,
    appsError,
    selectedAppId,
    selectedApp,
    setSelectedAppId,
    refreshApps,
    login,
    register,
    logout,
    api,
  };

  return <DeveloperAuthContext.Provider value={value}>{children}</DeveloperAuthContext.Provider>;
}

export function useDeveloperAuth(): DeveloperAuthContextValue {
  const ctx = useContext(DeveloperAuthContext);
  if (!ctx) {
    throw new Error('useDeveloperAuth must be used inside DeveloperAuthProvider');
  }
  return ctx;
}
