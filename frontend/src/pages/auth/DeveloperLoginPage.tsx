import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useDeveloperAuth } from '../../auth/developerAuth';
import { ErrorBanner } from '../../components/ui/ErrorBanner';

export function DeveloperLoginPage() {
  const { login } = useDeveloperAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as { from?: { pathname?: string } } | null)?.from?.pathname || '/developer/overview';

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      await login(email.trim(), password);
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
          <Link to="/" className="text-xs font-medium text-indigo-600 hover:underline">
            &larr; Back to Portal Home
          </Link>
          <h1 className="text-2xl font-bold text-slate-900">Developer Sign In</h1>
          <p className="text-sm text-slate-500">Sign in to manage your billing applications and plans.</p>
        </div>

        <ErrorBanner error={error} />

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label htmlFor="dev-email" className="block text-xs font-medium text-slate-700 mb-1">
              Work Email
            </label>
            <input
              id="dev-email"
              type="email"
              required
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="founder@company.com"
              className="w-full px-3.5 py-2.5 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>

          <div>
            <label htmlFor="dev-password" className="block text-xs font-medium text-slate-700 mb-1">
              Password
            </label>
            <input
              id="dev-password"
              type="password"
              required
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="w-full px-3.5 py-2.5 rounded-lg border border-slate-300 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500"
            />
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full py-2.5 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50 transition-colors"
          >
            {submitting ? 'Signing in...' : 'Sign In'}
          </button>
        </form>

        <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-xs text-slate-500">
          <span>
            New developer?{' '}
            <Link to="/developer/register" className="text-indigo-600 font-medium hover:underline">
              Create account
            </Link>
          </span>
          <Link to="/portal/login" className="text-slate-600 hover:underline">
            Customer Portal &rarr;
          </Link>
        </div>
      </div>
    </div>
  );
}
