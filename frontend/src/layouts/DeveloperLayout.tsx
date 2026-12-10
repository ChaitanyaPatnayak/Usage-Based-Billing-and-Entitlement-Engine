import { useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useDeveloperAuth } from '../auth/developerAuth';
import { useBackendHealth } from '../lib/useBackendHealth';
import { ErrorBanner } from '../components/ui/ErrorBanner';
import {
  AppsIcon,
  AuditIcon,
  CloseIcon,
  InvoiceIcon,
  KeyIcon,
  LogoutIcon,
  MenuIcon,
  MetricIcon,
  OverviewIcon,
  PlanIcon,
  SubscriptionIcon,
  UsersIcon,
  WalletIcon,
} from '../components/ui/Icons';

const NAV_ITEMS = [
  { to: '/developer/overview', label: 'Overview', icon: OverviewIcon },
  { to: '/developer/apps', label: 'Applications', icon: AppsIcon },
  { to: '/developer/api-keys', label: 'API Keys', icon: KeyIcon },
  { to: '/developer/metrics', label: 'Billable Metrics', icon: MetricIcon },
  { to: '/developer/plans', label: 'Pricing Plans', icon: PlanIcon },
  { to: '/developer/customers', label: 'Customers', icon: UsersIcon },
  { to: '/developer/subscriptions', label: 'Subscriptions', icon: SubscriptionIcon },
  { to: '/developer/usage', label: 'Usage & Periods', icon: MetricIcon },
  { to: '/developer/invoices', label: 'Invoices', icon: InvoiceIcon },
  { to: '/developer/payments', label: 'Payments & Refunds', icon: WalletIcon },
  { to: '/developer/audit-logs', label: 'Audit Logs', icon: AuditIcon },
];

export function DeveloperLayout() {
  const { developer, apps, appsLoading, appsError, selectedAppId, setSelectedAppId, refreshApps, logout } =
    useDeveloperAuth();
  const health = useBackendHealth();
  const [mobileOpen, setMobileOpen] = useState(false);
  const navigate = useNavigate();

  const handleLogout = () => {
    logout();
    navigate('/developer/login', { replace: true });
  };

  const navContent = (
    <div className="flex flex-col h-full">
      <div className="px-5 h-16 flex items-center justify-between border-b border-slate-800">
        <Link to="/developer/overview" className="flex items-center gap-2.5 text-white font-semibold tracking-tight">
          <span className="w-7 h-7 rounded-lg bg-indigo-500 flex items-center justify-center text-xs font-bold">
            BE
          </span>
          <span className="text-sm">Billing Engine</span>
        </Link>
        <button
          type="button"
          onClick={() => setMobileOpen(false)}
          className="lg:hidden text-slate-400 hover:text-white p-1"
          aria-label="Close navigation"
        >
          <CloseIcon className="w-5 h-5" />
        </button>
      </div>

      <div className="px-3 py-3 border-b border-slate-800">
        <span className="px-2 text-[10px] font-semibold uppercase tracking-widest text-slate-400">
          Developer Console
        </span>
      </div>

      <nav className="flex-1 overflow-y-auto px-3 py-4 space-y-1">
        {NAV_ITEMS.map(({ to, label, icon: Icon }) => (
          <NavLink
            key={to}
            to={to}
            onClick={() => setMobileOpen(false)}
            className={({ isActive }) =>
              `flex items-center gap-3 px-3 py-2 rounded-lg text-sm font-medium transition-colors ${
                isActive
                  ? 'bg-indigo-600 text-white shadow-xs'
                  : 'text-slate-300 hover:bg-slate-800 hover:text-white'
              }`
            }
          >
            <Icon className="w-4 h-4 shrink-0" />
            <span>{label}</span>
          </NavLink>
        ))}
      </nav>

      <div className="p-4 border-t border-slate-800 space-y-3">
        <Link
          to="/portal/login"
          className="block text-xs text-slate-400 hover:text-indigo-300 transition-colors"
        >
          Switch to Customer Portal &rarr;
        </Link>
        <div className="flex items-center justify-between gap-2">
          <div className="min-w-0">
            <div className="text-xs font-medium text-white truncate">{developer?.fullName}</div>
            <div className="text-[11px] text-slate-400 truncate">{developer?.email}</div>
          </div>
          <button
            type="button"
            onClick={handleLogout}
            title="Sign out"
            className="p-2 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors"
          >
            <LogoutIcon className="w-4 h-4" />
          </button>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-slate-50 flex">
      {/* Desktop sidebar */}
      <aside className="hidden lg:block w-64 bg-slate-900 shrink-0">{navContent}</aside>

      {/* Mobile drawer */}
      {mobileOpen && (
        <div className="fixed inset-0 z-40 lg:hidden flex">
          <div className="fixed inset-0 bg-slate-900/60" onClick={() => setMobileOpen(false)} />
          <aside className="relative w-64 max-w-full bg-slate-900 z-50">{navContent}</aside>
        </div>
      )}

      {/* Main content area */}
      <div className="flex-1 flex flex-col min-w-0">
        <header className="h-16 bg-white border-b border-slate-200 px-4 sm:px-6 flex items-center justify-between gap-4 sticky top-0 z-20">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => setMobileOpen(true)}
              className="lg:hidden p-2 rounded-lg text-slate-600 hover:bg-slate-100"
              aria-label="Open menu"
            >
              <MenuIcon className="w-5 h-5" />
            </button>

            <div className="flex items-center gap-2">
              <label htmlFor="active-app-select" className="text-xs font-medium text-slate-500 hidden sm:inline">
                Application:
              </label>
              {appsLoading ? (
                <span className="text-xs text-slate-400">Loading apps...</span>
              ) : apps.length > 0 ? (
                <select
                  id="active-app-select"
                  value={selectedAppId ?? ''}
                  onChange={(e) => setSelectedAppId(e.target.value || null)}
                  className="text-sm font-medium text-slate-900 bg-slate-50 border border-slate-300 rounded-lg px-3 py-1.5 focus:outline-none focus:ring-2 focus:ring-indigo-500 max-w-[220px]"
                >
                  {apps.map((app) => (
                    <option key={app.id} value={app.id}>
                      {app.name} ({app.slug})
                    </option>
                  ))}
                </select>
              ) : (
                <Link
                  to="/developer/apps"
                  className="text-xs font-medium px-3 py-1.5 rounded-lg bg-indigo-50 text-indigo-700 border border-indigo-200 hover:bg-indigo-100"
                >
                  + Create First App
                </Link>
              )}
            </div>
          </div>

          <div className="flex items-center gap-3">
            <span
              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium border ${
                health === 'UP'
                  ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                  : 'bg-amber-50 text-amber-700 border-amber-200'
              }`}
            >
              <span
                className={`w-1.5 h-1.5 rounded-full ${health === 'UP' ? 'bg-emerald-500' : 'bg-amber-500'}`}
              />
              API: {health}
            </span>
          </div>
        </header>

        <main className="flex-1 p-4 sm:p-6 lg:p-8 max-w-7xl w-full mx-auto space-y-6">
          {Boolean(appsError) && <ErrorBanner error={appsError} onRetry={() => void refreshApps()} />}
          <Outlet key={selectedAppId ?? 'no-app'} />
        </main>
      </div>
    </div>
  );
}
