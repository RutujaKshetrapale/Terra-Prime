import { useState } from "react";
import { Activity, ShieldCheck, Lock, Database } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { useAuth } from "@/features/auth/AuthContext";

export function OverviewPage() {
  const { user, activeTenant } = useAuth();
  const [gatewayHealth, setGatewayHealth] = useState("Not probed");
  const [platformHealth, setPlatformHealth] = useState("Not probed");

  async function probeServices() {
    const [gw, plt] = await Promise.allSettled([
      fetch("/api/v1/gateway/status", { credentials: "include" }),
      fetch("/api/v1/platform/status", { credentials: "include" }),
    ]);
    setGatewayHealth(gw.status === "fulfilled" && gw.value.ok ? "UP (BFF Active)" : "Offline");
    setPlatformHealth(plt.status === "fulfilled" && plt.value.ok ? "UP (JWT + RLS)" : "Offline / 401");
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Enterprise Control Plane</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            Signed in as <span className="text-foreground">{user?.email}</span>
            {activeTenant ? ` · Workspace: ${activeTenant.name} (${activeTenant.status})` : ""}
          </p>
        </div>
        <Button onClick={() => void probeServices()}>
          <Activity className="mr-2 h-4 w-4" />
          Probe Services
        </Button>
      </div>

      <div className="grid gap-4 md:grid-cols-3">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Lock className="h-4 w-4 text-primary" />
              BFF OIDC + PKCE
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-1">
            <p>HTTP-only Redis session + CSRF cookie</p>
            <p className="text-xs text-foreground">Gateway: {gatewayHealth}</p>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <ShieldCheck className="h-4 w-4 text-primary" />
              OPA RBAC + ABAC
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-1">
            <p>Fail-closed tenant & ownership policy checks</p>
            <p className="text-xs text-foreground">Platform Core: {platformHealth}</p>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Database className="h-4 w-4 text-primary" />
              PostgreSQL RLS + Audit
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-1">
            <p>FORCE ROW LEVEL SECURITY + immutable audit trigger</p>
            <p className="text-xs text-foreground">Least-privilege DB role enabled</p>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
