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

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth />}>
        <Route element={<AppShell />}>
          <Route path="/" element={<OverviewPage />} />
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
