import React, { createContext, useCallback, useContext, useEffect, useState } from "react";
import { apiFetch, registerSessionExpiredHandler } from "@/lib/api";
import type { AuthUser, PagedResponse, Tenant } from "@/types/platform";

interface AuthContextValue {
  user: AuthUser | null;
  loading: boolean;
  sessionExpired: boolean;
  tenants: Tenant[];
  activeTenant: Tenant | null;
  setActiveTenantId: (tenantId: string) => void;
  refreshSession: () => Promise<void>;
  refreshTenants: () => Promise<void>;
  login: () => void;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<AuthUser | null>(null);
  const [loading, setLoading] = useState(true);
  const [sessionExpired, setSessionExpired] = useState(false);
  const [tenants, setTenants] = useState<Tenant[]>([]);
  const [activeTenantId, setActiveTenantId] = useState<string | null>(null);

  const refreshTenants = useCallback(async () => {
    try {
      const page = await apiFetch<PagedResponse<Tenant>>("/api/v1/tenants?size=50");
      setTenants(page.items);
      setActiveTenantId((prev) => {
        if (prev && page.items.some((t) => t.id === prev)) {
          return prev;
        }
        return page.items[0]?.id ?? null;
      });
    } catch {
      setTenants([]);
    }
  }, []);

  const refreshSession = useCallback(async () => {
    setLoading(true);
    try {
      const me = await apiFetch<AuthUser>("/api/v1/auth/me", {
        skipUnauthorizedHandler: true,
      });
      setUser(me);
      setSessionExpired(false);
      await refreshTenants();
    } catch {
      setUser(null);
      setTenants([]);
    } finally {
      setLoading(false);
    }
  }, [refreshTenants]);

  useEffect(() => {
    registerSessionExpiredHandler(() => {
      setSessionExpired(true);
      setUser(null);
    });
    void refreshSession();
    return () => registerSessionExpiredHandler(null);
  }, [refreshSession]);

  const login = useCallback(() => {
    window.location.assign("/oauth2/authorization/keycloak");
  }, []);

  const logout = useCallback(async () => {
    try {
      const res = await apiFetch<{ loggedOut: boolean; keycloakLogoutUrl?: string }>(
        "/api/v1/auth/logout",
        { method: "POST", skipUnauthorizedHandler: true }
      );
      setUser(null);
      setTenants([]);
      setActiveTenantId(null);
      if (res.keycloakLogoutUrl) {
        window.location.assign(res.keycloakLogoutUrl);
      }
    } catch {
      setUser(null);
    }
  }, []);

  const activeTenant = tenants.find((t) => t.id === activeTenantId) ?? null;

  return (
    <AuthContext.Provider
      value={{
        user,
        loading,
        sessionExpired,
        tenants,
        activeTenant,
        setActiveTenantId,
        refreshSession,
        refreshTenants,
        login,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}
