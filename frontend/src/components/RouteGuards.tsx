import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useCustomerAuth } from '../auth/customerAuth';
import { useDeveloperAuth } from '../auth/developerAuth';

export function RequireDeveloperAuth() {
  const { isAuthenticated } = useDeveloperAuth();
  const location = useLocation();
  if (!isAuthenticated) {
    return <Navigate to="/developer/login" state={{ from: location }} replace />;
  }
  return <Outlet />;
}

export function GuestOnlyDeveloper() {
  const { isAuthenticated } = useDeveloperAuth();
  if (isAuthenticated) {
    return <Navigate to="/developer/overview" replace />;
  }
  return <Outlet />;
}

export function RequireCustomerAuth() {
  const { isAuthenticated } = useCustomerAuth();
  const location = useLocation();
  if (!isAuthenticated) {
    return <Navigate to="/portal/login" state={{ from: location }} replace />;
  }
  return <Outlet />;
}

export function GuestOnlyCustomer() {
  const { isAuthenticated } = useCustomerAuth();
  if (isAuthenticated) {
    return <Navigate to="/portal/overview" replace />;
  }
  return <Outlet />;
}
