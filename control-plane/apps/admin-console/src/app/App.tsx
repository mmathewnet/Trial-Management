import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter, Navigate, Route, Routes } from "react-router";

import { JobDetailPage } from "../pages/jobs/JobDetailPage";
import { JobListPage } from "../pages/jobs/JobListPage";
import { MigrationStatusPage } from "../pages/migrations/MigrationStatusPage";
import { WaveDetailPage } from "../pages/migrations/WaveDetailPage";
import { NotFoundPage } from "../pages/NotFoundPage";
import { OperatorPage } from "../pages/OperatorPage";
import { SignedOutPage } from "../pages/SignedOutPage";
import { CreateTenantPage } from "../pages/tenants/CreateTenantPage";
import { TenantDetailPage } from "../pages/tenants/TenantDetailPage";
import { TenantListPage } from "../pages/tenants/TenantListPage";
import { Layout } from "./Layout";

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: (count, error) => count < 2 && !(error instanceof Error && error.name === "ApiError"), refetchOnWindowFocus: false },
    },
  });
}

export function AppRoutes() {
  return (
    <Routes>
      {/* Outside the signed-in frame: asking /me here would send the browser straight back to sign-in. */}
      <Route path="/signed-out" element={<SignedOutPage />} />
      <Route element={<Layout />}>
        <Route index element={<Navigate to="/tenants" replace />} />
        <Route path="/tenants" element={<TenantListPage />} />
        <Route path="/tenants/new" element={<CreateTenantPage />} />
        <Route path="/tenants/:id" element={<TenantDetailPage />} />
        <Route path="/jobs" element={<JobListPage />} />
        <Route path="/jobs/:id" element={<JobDetailPage />} />
        <Route path="/migrations" element={<MigrationStatusPage />} />
        <Route path="/migrations/waves/:id" element={<WaveDetailPage />} />
        <Route path="/operator" element={<OperatorPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}

export function App({ queryClient = createQueryClient() }: { queryClient?: QueryClient }) {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AppRoutes />
      </BrowserRouter>
    </QueryClientProvider>
  );
}
