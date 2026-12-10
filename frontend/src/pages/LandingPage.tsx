import { Link } from 'react-router-dom';
import { useBackendHealth } from '../lib/useBackendHealth';
import { AppsIcon, WalletIcon } from '../components/ui/Icons';

export function LandingPage() {
  const health = useBackendHealth();

  return (
    <div className="min-h-screen bg-slate-50 flex flex-col justify-center py-12 px-4 sm:px-6 lg:px-8">
      <div className="max-w-4xl w-full mx-auto space-y-8">
        <div className="text-center space-y-3">
          <div className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-white border border-slate-200 text-xs font-medium text-slate-600 shadow-xs">
            <span className={`w-2 h-2 rounded-full ${health === 'UP' ? 'bg-emerald-500' : 'bg-amber-500'}`} />
            Billing Engine API: {health}
          </div>
          <h1 className="text-3xl sm:text-4xl font-bold tracking-tight text-slate-900">
            Usage-Based Billing &amp; Entitlement Engine
          </h1>
          <p className="text-base text-slate-600 max-w-2xl mx-auto">
            Multi-tenant metering, tiered pricing, concurrent quota enforcement, prepaid credit wallets, and automated invoicing infrastructure.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
          <div className="bg-white border border-slate-200 rounded-2xl p-6 shadow-xs flex flex-col justify-between space-y-6">
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-xl bg-indigo-50 text-indigo-600 flex items-center justify-center">
                <AppsIcon className="w-5 h-5" />
              </div>
              <h2 className="text-xl font-semibold text-slate-900">Developer Console</h2>
              <p className="text-sm text-slate-600">
                Register external applications, manage API credentials, configure billable metrics and pricing plans, monitor usage analytics, and manage invoices and refunds.
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-3">
              <Link
                to="/developer/login"
                className="px-4 py-2.5 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 transition-colors"
              >
                Developer Sign In
              </Link>
              <Link
                to="/developer/register"
                className="px-4 py-2.5 rounded-lg border border-slate-300 text-slate-700 text-sm font-medium hover:bg-slate-50 transition-colors"
              >
                Create Account
              </Link>
            </div>
          </div>

          <div className="bg-white border border-slate-200 rounded-2xl p-6 shadow-xs flex flex-col justify-between space-y-6">
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-xl bg-emerald-50 text-emerald-600 flex items-center justify-center">
                <WalletIcon className="w-5 h-5" />
              </div>
              <h2 className="text-xl font-semibold text-slate-900">Customer Billing Portal</h2>
              <p className="text-sm text-slate-600">
                View your active subscription plan, allowed features, remaining quotas, prepaid credit ledger, estimated charges, and settle invoices cleanly.
              </p>
            </div>
            <div>
              <Link
                to="/portal/login"
                className="inline-flex px-4 py-2.5 rounded-lg bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 transition-colors"
              >
                Customer Sign In
              </Link>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
