import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { AuthProvider } from "@/features/auth/AuthContext";
import { LoginPage } from "@/features/auth/LoginPage";
import { AccessDeniedPage } from "@/features/auth/AccessDeniedPage";
import { RequireAuth, RequireRole } from "@/features/auth/ProtectedRoute";
import { AppShell } from "@/components/layout/AppShell";
import { OverviewPage } from "@/features/overview/OverviewPage";
import { TenantsPage } from "@/features/tenants/TenantsPage";
import { TeamsPage } from "@/features/teams/TeamsPage";
import { MembersPage } from "@/features/members/MembersPage";
import { AuditLogsPage } from "@/features/audit/AuditLogsPage";
import { RegistryOverviewPage } from "@/features/registry/RegistryOverviewPage";
import { ServicesPage } from "@/features/registry/ServicesPage";
import { ServiceDetailPage } from "@/features/registry/ServiceDetailPage";
import { ApisPage } from "@/features/registry/ApisPage";
import { ApiDetailPage } from "@/features/registry/ApiDetailPage";
import { ApiVersionDetailPage } from "@/features/registry/ApiVersionDetailPage";
import { SourceControlOverviewPage } from "@/features/sourceControl/SourceControlOverviewPage";
import { ConnectGitHubPage } from "@/features/sourceControl/ConnectGitHubPage";
import { InstallationsPage } from "@/features/sourceControl/InstallationsPage";
import { RepositoriesPage } from "@/features/sourceControl/RepositoriesPage";
import { RepositoryDetailPage } from "@/features/sourceControl/RepositoryDetailPage";
import { ScanJobsPage } from "@/features/sourceControl/ScanJobsPage";

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth />}>
        <Route element={<AppShell />}>
          <Route path="/" element={<OverviewPage />} />
          <Route path="/registry" element={<RegistryOverviewPage />} />
          <Route path="/services" element={<ServicesPage />} />
          <Route path="/services/:serviceId" element={<ServiceDetailPage />} />
          <Route path="/apis" element={<ApisPage />} />
          <Route path="/apis/:apiId" element={<ApiDetailPage />} />
          <Route path="/apis/:apiId/versions/:versionId" element={<ApiVersionDetailPage />} />
          <Route path="/source-control" element={<SourceControlOverviewPage />} />
          <Route path="/source-control/connect" element={<ConnectGitHubPage />} />
          <Route path="/source-control/github/callback" element={<ConnectGitHubPage />} />
          <Route path="/source-control/installations" element={<InstallationsPage />} />
          <Route path="/repositories" element={<RepositoriesPage />} />
          <Route path="/repositories/:repositoryId" element={<RepositoryDetailPage />} />
          <Route path="/scans" element={<ScanJobsPage />} />
          <Route path="/tenants" element={<TenantsPage />} />
          <Route path="/teams" element={<TeamsPage />} />
          <Route path="/members" element={<MembersPage />} />
          <Route path="/access-denied" element={<AccessDeniedPage />} />
          <Route element={<RequireRole allowedRoles={["ORG_ADMIN"]} />}>
            <Route path="/audit-logs" element={<AuditLogsPage />} />
          </Route>
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

export function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </BrowserRouter>
  );
}

export default App;
