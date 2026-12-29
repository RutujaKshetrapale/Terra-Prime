import { useState } from "react";
import { Building2, Plus, PauseCircle, PlayCircle } from "lucide-react";
import { apiFetch, ApiError } from "@/lib/api";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { Tenant } from "@/types/platform";

export function TenantsPage() {
  const { user, tenants, refreshTenants, setActiveTenantId } = useAuth();
  const [slug, setSlug] = useState("");
  const [name, setName] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const isGlobalOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;

  async function handleCreateTenant(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const created = await apiFetch<Tenant>("/api/v1/tenants", {
        method: "POST",
        body: JSON.stringify({ slug, name, planTier: "MVP_PRO" }),
      });
      setSlug("");
      setName("");
      await refreshTenants();
      setActiveTenantId(created.id);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to create tenant");
    } finally {
      setSubmitting(false);
    }
  }

  async function handleLifecycle(tenantId: string, action: "suspend" | "activate") {
    setError(null);
    try {
      await apiFetch<Tenant>(`/api/v1/tenants/${tenantId}/${action}`, { method: "POST" });
      await refreshTenants();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : `Failed to ${action} tenant`);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">Tenant Administration</h2>
        <p className="text-sm text-muted-foreground">
          Provision isolated organizations, inspect lifecycle states, and manage governance status.
        </p>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {isGlobalOrgAdmin && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Plus className="h-4 w-4 text-primary" />
              Create Tenant
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleCreateTenant} className="flex flex-wrap items-end gap-3">
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Slug</label>
                <input
                  value={slug}
                  onChange={(e) => setSlug(e.target.value)}
                  placeholder="acme-payments"
                  required
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div className="flex-1 min-w-[200px]">
                <label className="mb-1 block text-xs text-muted-foreground">Organization Name</label>
                <input
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Acme Payments Inc."
                  required
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <Button type="submit" disabled={submitting}>
                {submitting ? "Provisioning..." : "Create Tenant"}
              </Button>
            </form>
          </CardContent>
        </Card>
      )}

      <div className="grid gap-4 md:grid-cols-2">
        {tenants.map((tenant) => (
          <Card key={tenant.id}>
            <CardHeader className="flex flex-row items-center justify-between space-y-0">
              <CardTitle className="flex items-center gap-2">
                <Building2 className="h-4 w-4 text-primary" />
                {tenant.name}
              </CardTitle>
              <Badge>{tenant.status}</Badge>
            </CardHeader>
            <CardContent className="space-y-3">
              <div className="text-xs">
                <p>Slug: <code className="text-foreground">{tenant.slug}</code></p>
                <p>Plan: <span className="text-foreground">{tenant.planTier}</span></p>
              </div>
              <div className="flex gap-2">
                <Button size="sm" variant="secondary" onClick={() => setActiveTenantId(tenant.id)}>
                  Select
                </Button>
                {tenant.status === "ACTIVE" && isGlobalOrgAdmin && (
                  <Button
                    size="sm"
                    variant="outline"
                    onClick={() => void handleLifecycle(tenant.id, "suspend")}
                  >
                    <PauseCircle className="mr-1 h-3.5 w-3.5" />
                    Suspend
                  </Button>
                )}
                {(tenant.status === "SUSPENDED" || tenant.status === "PROVISIONING") && isGlobalOrgAdmin && (
                  <Button
                    size="sm"
                    variant="outline"
                    onClick={() => void handleLifecycle(tenant.id, "activate")}
                  >
                    <PlayCircle className="mr-1 h-3.5 w-3.5" />
                    Activate
                  </Button>
                )}
              </div>
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}
