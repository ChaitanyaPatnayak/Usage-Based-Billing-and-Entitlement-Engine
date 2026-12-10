import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { CustomerAuthProvider } from './auth/customerAuth';
import { DeveloperAuthProvider } from './auth/developerAuth';
import {
  GuestOnlyCustomer,
  GuestOnlyDeveloper,
  RequireCustomerAuth,
  RequireDeveloperAuth,
} from './components/RouteGuards';
import { CustomerLayout } from './layouts/CustomerLayout';
import { DeveloperLayout } from './layouts/DeveloperLayout';
import { LandingPage } from './pages/LandingPage';
import { CustomerLoginPage } from './pages/auth/CustomerLoginPage';
import { DeveloperLoginPage } from './pages/auth/DeveloperLoginPage';
import { DeveloperRegisterPage } from './pages/auth/DeveloperRegisterPage';
import { ApiKeysPage } from './pages/developer/ApiKeysPage';
import { ApplicationsPage } from './pages/developer/ApplicationsPage';
import { AuditLogsPage } from './pages/developer/AuditLogsPage';
import { CustomersPage } from './pages/developer/CustomersPage';
import { InvoicesPage } from './pages/developer/InvoicesPage';
import { MetricsPage } from './pages/developer/MetricsPage';
import { OverviewPage } from './pages/developer/OverviewPage';
import { PaymentsPage } from './pages/developer/PaymentsPage';
import { PlansPage } from './pages/developer/PlansPage';
import { SubscriptionsPage } from './pages/developer/SubscriptionsPage';
import { UsagePage } from './pages/developer/UsagePage';
import { PortalInvoicesPage } from './pages/portal/PortalInvoicesPage';
import { PortalOverviewPage } from './pages/portal/PortalOverviewPage';
import { PortalUsagePage } from './pages/portal/PortalUsagePage';
import { PortalWalletPage } from './pages/portal/PortalWalletPage';

export default function App() {
  return (
    <BrowserRouter>
      <DeveloperAuthProvider>
        <CustomerAuthProvider>
          <Routes>
            <Route path="/" element={<LandingPage />} />

            {/* Developer Auth (Guest only) */}
            <Route element={<GuestOnlyDeveloper />}>
              <Route path="/developer/login" element={<DeveloperLoginPage />} />
              <Route path="/developer/register" element={<DeveloperRegisterPage />} />
            </Route>

            {/* Protected Developer Console */}
            <Route path="/developer" element={<RequireDeveloperAuth />}>
              <Route element={<DeveloperLayout />}>
                <Route index element={<Navigate to="overview" replace />} />
                <Route path="overview" element={<OverviewPage />} />
                <Route path="apps" element={<ApplicationsPage />} />
                <Route path="api-keys" element={<ApiKeysPage />} />
                <Route path="metrics" element={<MetricsPage />} />
                <Route path="plans" element={<PlansPage />} />
                <Route path="customers" element={<CustomersPage />} />
                <Route path="subscriptions" element={<SubscriptionsPage />} />
                <Route path="usage" element={<UsagePage />} />
                <Route path="invoices" element={<InvoicesPage />} />
                <Route path="payments" element={<PaymentsPage />} />
                <Route path="audit-logs" element={<AuditLogsPage />} />
              </Route>
            </Route>

            {/* Customer Auth (Guest only) */}
            <Route element={<GuestOnlyCustomer />}>
              <Route path="/portal/login" element={<CustomerLoginPage />} />
            </Route>

            {/* Protected Customer Billing Portal */}
            <Route path="/portal" element={<RequireCustomerAuth />}>
              <Route element={<CustomerLayout />}>
                <Route index element={<Navigate to="overview" replace />} />
                <Route path="overview" element={<PortalOverviewPage />} />
                <Route path="usage" element={<PortalUsagePage />} />
                <Route path="wallet" element={<PortalWalletPage />} />
                <Route path="invoices" element={<PortalInvoicesPage />} />
              </Route>
            </Route>

            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </CustomerAuthProvider>
      </DeveloperAuthProvider>
    </BrowserRouter>
  );
}
