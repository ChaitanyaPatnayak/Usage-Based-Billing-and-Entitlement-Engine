import { Link } from 'react-router-dom';
import { EmptyState } from '../ui/EmptyState';

export function NoAppSelected() {
  return (
    <EmptyState
      title="No Application Selected"
      description="Create or select an external application first to manage its metrics, pricing plans, customers, usage, invoices, and audit logs."
      action={
        <Link
          to="/developer/apps"
          className="inline-flex px-4 py-2 rounded-lg bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700"
        >
          Go to Applications
        </Link>
      }
    />
  );
}
