import { useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useCustomerAuth } from '../auth/customerAuth';
import { useBackendHealth } from '../lib/useBackendHealth';
import {
  CloseIcon,
  InvoiceIcon,
  LogoutIcon,
  MenuIcon,
  MetricIcon,
  OverviewIcon,
  WalletIcon,
} from '../components/ui/Icons';

const PORTAL_NAV = [
  { to: '/portal/overview', label: 'Plan & Overview', icon: OverviewIcon },
  { to: '/portal/usage', label: 'Usage & Quotas', icon: MetricIcon },
  { to: '/portal/wallet', label: 'Credit Wallet', icon: WalletIcon },
  { to: '/portal/invoices', label: 'Invoices & Payments', icon: InvoiceIcon },
];

export function CustomerLayout() {
  const { customer, applicationSlug, logout } = useCustomerAuth();
  const health = useBackendHealth();
  const [mobileOpen, setMobileOpen] = useState(false);
  const navigate = useNavigate();

  const handleLogout = () => {
    logout();
    navigate('/portal/login', { replace: true });
  };

  const navContent = (
    <div className="flex flex-col h-full">
      <div className="px-5 h-16 flex items-center justify-between border-b border-teal-800/60">
        <Link to="/portal/overview" className="flex items-center gap-2.5 text-white font-semibold tracking-tight">
          <span className="w-7 h-7 rounded-lg bg-emerald-500 flex items-center justify-center text-xs font-bold text-slate-950">
            CP
          </span>
          <span className="text-sm">Customer Portal</span>
        </Link>
        <button
          type="button"
          onClick={() => setMobileOpen(false)}
          className="lg:hidden text-teal-200 hover:text-white p-1"
          aria-label="Close navigation"
        >
          <CloseIcon className="w-5 h-5" />
        </button>
      </div>

      {applicationSlug && (
        <div className="px-5 py-3 border-b border-teal-800/60">
          <div className="text-[10px] font-semibold uppercase tracking-widest text-teal-300">Application</div>
          <div className="text-xs font-mono text-white mt-0.5 truncate">{applicationSlug}</div>
        </div>
      )}

      <nav className="flex-1 overflow-y-auto px-3 py-4 space-y-1">
        {PORTAL_NAV.map(({ to, label, icon: Icon }) => (
          <NavLink
            key={to}
            to={to}
            onClick={() => setMobileOpen(false)}
            className={({ isActive }) =>
              `flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors ${
                isActive
                  ? 'bg-emerald-500 text-slate-950 shadow-xs'
                  : 'text-teal-100 hover:bg-teal-900/70 hover:text-white'
              }`
            }
          >
            <Icon className="w-4 h-4 shrink-0" />
            <span>{label}</span>
          </NavLink>
        ))}
      </nav>

      <div className="p-4 border-t border-teal-800/60 space-y-3">
        <Link to="/developer/login" className="block text-xs text-teal-300 hover:text-white transition-colors">
          Developer Console &rarr;
        </Link>
        <div className="flex items-center justify-between gap-2">
          <div className="min-w-0">
            <div className="text-xs font-medium text-white truncate">{customer?.name}</div>
            <div className="text-[11px] text-teal-300 truncate">{customer?.email}</div>
          </div>
          <button
            type="button"
            onClick={handleLogout}
            title="Sign out"
            className="p-2 rounded-lg text-teal-200 hover:text-white hover:bg-teal-900/70 transition-colors"
          >
            <LogoutIcon className="w-4 h-4" />
          </button>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-slate-50 flex">
      <aside className="hidden lg:block w-64 bg-teal-950 shrink-0">{navContent}</aside>

      {mobileOpen && (
        <div className="fixed inset-0 z-40 lg:hidden flex">
          <div className="fixed inset-0 bg-slate-900/60" onClick={() => setMobileOpen(false)} />
          <aside className="relative w-64 max-w-full bg-teal-950 z-50">{navContent}</aside>
        </div>
      )}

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
            <div className="text-sm text-slate-600 truncate">
              Signed in as <span className="font-semibold text-slate-900">{customer?.name}</span>{' '}
              <span className="font-mono text-xs text-slate-400">({customer?.externalCustomerId})</span>
            </div>
          </div>

          <span
            className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium border ${
              health === 'UP'
                ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                : 'bg-amber-50 text-amber-700 border-amber-200'
            }`}
          >
            <span className={`w-1.5 h-1.5 rounded-full ${health === 'UP' ? 'bg-emerald-500' : 'bg-amber-500'}`} />
            API: {health}
          </span>
        </header>

        <main className="flex-1 p-4 sm:p-6 lg:p-8 max-w-6xl w-full mx-auto space-y-6">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
