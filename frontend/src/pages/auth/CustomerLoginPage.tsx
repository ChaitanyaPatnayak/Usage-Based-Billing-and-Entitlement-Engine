import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { useCustomerAuth } from '../../auth/customerAuth';
import { ErrorBanner } from '../../components/ui/ErrorBanner';

export function CustomerLoginPage() {
  const { login } = useCustomerAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams] = useSearchParams();

  const from = (location.state as { from?: { pathname?: string } } | null)?.from?.pathname || '/portal/overview';

  const [applicationSlug, setApplicationSlug] = useState(searchParams.get('app') ?? '');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      await login(applicationSlug, email.trim(), password);
      navigate(from, { replace: true });
    } catch (err) {
      setError(err);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-slate-50 flex items-center justify-center px-4 py-12">
      <div className="max-w-md w-full bg-white border border-slate-200 rounded-2xl shadow-xs p-8 space-y-6">
        <div className="space-y-1">
          <Link to="/" className="text-xs font-medium text-emerald-700 hover:underline">
            &larr; Back to Portal Home
          </Link>
          <h1 className="text-2xl font-bold text-slate-900">Customer Billing Portal</h1>
          <p className="text-sm text-slate-500">
            Sign in with your application slug and customer portal credentials.
          </p>
        </div>

        <ErrorBanner error={error} />

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label htmlFor="cust-app-slug" className="block text-xs font-medium text-slate-700 mb-1">
              Application Slug
            </label>
            <input
              id="cust-app-slug"
              type="text"
              required
              value={applicationSlug}
              onChange={(e) => setApplicationSlug(e.target.value)}
              placeholder="aiconnect"
              className="w-full px-3.5 py-2.5 rounded-lg border border-slate-300 font-mono text-sm focus:outline-none focus:ring-2 focus:ring-emerald-500"
            />
          </div>

          <div>
            <label htmlFor="cust-email" className="block text-xs font-medium text-slate-700 mb-1">
              Email Address
            </label>
            <input
              id="cust-email"
              type="email"
              required
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="customer@example.com"
              className="w-full px-3.5 py-2.5 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-emerald-500"
            />
          </div>

          <div>
            <label htmlFor="cust-password" className="block text-xs font-medium text-slate-700 mb-1">
              Portal Password
            </label>
            <input
              id="cust-password"
              type="password"
              required
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="w-full px-3.5 py-2.5 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-emerald-500"
            />
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full py-2.5 rounded-lg bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 disabled:opacity-50 transition-colors"
          >
            {submitting ? 'Signing in...' : 'Sign In to Portal'}
          </button>
        </form>

        <div className="pt-2 border-t border-slate-100 text-xs text-slate-500 flex justify-end">
          <Link to="/developer/login" className="text-slate-600 hover:underline">
            Developer Console &rarr;
          </Link>
        </div>
      </div>
    </div>
  );
}
