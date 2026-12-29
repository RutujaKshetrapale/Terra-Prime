import { Navigate, Outlet } from "react-router-dom";
import { useAuth } from "./AuthContext";

export function RequireAuth() {
  const { user, loading } = useAuth();

  if (loading) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-background text-sm text-muted-foreground">
        Verifying BFF session...
      </div>
    );
  }

  if (!user?.authenticated) {
    return <Navigate to="/login" replace />;
  }

  return <Outlet />;
}

export function RequireRole({ allowedRoles }: { allowedRoles: string[] }) {
  const { user } = useAuth();
  const hasRole = user?.roles.some((r) => allowedRoles.includes(r)) ?? false;

  if (!hasRole) {
    return <Navigate to="/access-denied" replace />;
  }

  return <Outlet />;
}
