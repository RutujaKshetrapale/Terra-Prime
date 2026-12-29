import { useCallback, useEffect, useState } from "react";
import { UserPlus, Trash2, Shield } from "lucide-react";
import { apiFetch, ApiError } from "@/lib/api";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { PagedResponse, PlatformRole, TenantMember } from "@/types/platform";

const ROLE_MATRIX: Array<{ role: PlatformRole; summary: string }> = [
  {
    role: "ORG_ADMIN",
    summary: "Manage tenant lifecycle, teams, members, role assignments, and view immutable audit logs.",
  },
  {
    role: "ENGINEER",
    summary: "Read tenant & teams, create teams, and update owned teams (ABAC ownership enforced by OPA).",
  },
  {
    role: "VIEWER",
    summary: "Read-only access to tenant metadata, teams, and member directory.",
  },
];

export function MembersPage() {
  const { activeTenant, user } = useAuth();
  const [members, setMembers] = useState<TenantMember[]>([]);
  const [userId, setUserId] = useState("");
  const [email, setEmail] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [role, setRole] = useState<PlatformRole>("ENGINEER");
  const [error, setError] = useState<string | null>(null);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;

  const loadMembers = useCallback(async () => {
    if (!activeTenant) {
      setMembers([]);
      return;
    }
    try {
      const res = await apiFetch<PagedResponse<TenantMember>>(
        `/api/v1/tenants/${activeTenant.id}/members?size=50`
      );
      setMembers(res.items);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load members");
    }
  }, [activeTenant]);

  useEffect(() => {
    void loadMembers();
  }, [loadMembers]);

  async function handleAddMember(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant) return;
    setError(null);
    try {
      await apiFetch<TenantMember>(`/api/v1/tenants/${activeTenant.id}/members`, {
        method: "POST",
        body: JSON.stringify({ userId, email, displayName, role }),
      });
      setUserId("");
      setEmail("");
      setDisplayName("");
      await loadMembers();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to add member");
    }
  }

  async function handleRemove(memberUserId: string) {
    if (!activeTenant) return;
    setError(null);
    try {
      await apiFetch<void>(`/api/v1/tenants/${activeTenant.id}/members/${memberUserId}`, {
        method: "DELETE",
      });
      await loadMembers();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to remove member");
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">Member & Role Management</h2>
        <p className="text-sm text-muted-foreground">
          {activeTenant
            ? `Manage user associations and OPA RBAC roles for ${activeTenant.name}.`
            : "Select a tenant to view and manage members."}
        </p>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {activeTenant && isOrgAdmin && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <UserPlus className="h-4 w-4 text-primary" />
              Add or Update Member
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleAddMember} className="flex flex-wrap items-end gap-3">
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">User ID (OIDC sub)</label>
                <input
                  value={userId}
                  onChange={(e) => setUserId(e.target.value)}
                  placeholder="dev-engineer"
                  required
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Email</label>
                <input
                  type="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="dev@terraprime.local"
                  required
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Display Name</label>
                <input
                  value={displayName}
                  onChange={(e) => setDisplayName(e.target.value)}
                  placeholder="Devon Engineer"
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Role</label>
                <select
                  value={role}
                  onChange={(e) => setRole(e.target.value as PlatformRole)}
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                >
                  <option value="ORG_ADMIN">ORG_ADMIN</option>
                  <option value="ENGINEER">ENGINEER</option>
                  <option value="VIEWER">VIEWER</option>
                </select>
              </div>
              <Button type="submit">Save Member</Button>
            </form>
          </CardContent>
        </Card>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Active Tenant Members</CardTitle>
        </CardHeader>
        <CardContent>
          <div className="divide-y divide-border">
            {members.map((m) => (
              <div key={m.id} className="flex items-center justify-between py-2.5 text-sm">
                <div>
                  <p className="font-medium text-foreground">{m.displayName || m.userId}</p>
                  <p className="text-xs text-muted-foreground">{m.email} · {m.userId}</p>
                </div>
                <div className="flex items-center gap-2">
                  <Badge>{m.role}</Badge>
                  {isOrgAdmin && (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => void handleRemove(m.userId)}
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </Button>
                  )}
                </div>
              </div>
            ))}
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <Shield className="h-4 w-4 text-primary" />
            Role & Permission Visibility Matrix (OPA Enforced)
          </CardTitle>
        </CardHeader>
        <CardContent className="space-y-2">
          {ROLE_MATRIX.map((r) => (
            <div key={r.role} className="flex items-start gap-3 text-xs">
              <Badge variant="secondary">{r.role}</Badge>
              <span className="text-muted-foreground">{r.summary}</span>
            </div>
          ))}
        </CardContent>
      </Card>
    </div>
  );
}
