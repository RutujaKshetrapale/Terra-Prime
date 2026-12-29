import { useCallback, useEffect, useState } from "react";
import { Users, Plus } from "lucide-react";
import { apiFetch, ApiError } from "@/lib/api";
import { useAuth } from "@/features/auth/AuthContext";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { PagedResponse, Team } from "@/types/platform";

export function TeamsPage() {
  const { activeTenant, user } = useAuth();
  const [teams, setTeams] = useState<Team[]>([]);
  const [slug, setSlug] = useState("");
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [error, setError] = useState<string | null>(null);

  const canCreateTeam =
    user?.roles.includes("ORG_ADMIN") || user?.roles.includes("ENGINEER");

  const loadTeams = useCallback(async () => {
    if (!activeTenant) {
      setTeams([]);
      return;
    }
    try {
      const res = await apiFetch<PagedResponse<Team>>("/api/v1/teams?size=50", {
        tenantId: activeTenant.id,
      });
      setTeams(res.items);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load teams");
    }
  }, [activeTenant]);

  useEffect(() => {
    void loadTeams();
  }, [loadTeams]);

  async function handleCreateTeam(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant) return;
    setError(null);
    try {
      await apiFetch<Team>("/api/v1/teams", {
        method: "POST",
        tenantId: activeTenant.id,
        body: JSON.stringify({ slug, name, description }),
      });
      setSlug("");
      setName("");
      setDescription("");
      await loadTeams();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to create team");
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">Team Management</h2>
        <p className="text-sm text-muted-foreground">
          {activeTenant
            ? `Engineering teams inside ${activeTenant.name} (${activeTenant.status})`
            : "Select or create a tenant to manage teams."}
        </p>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {activeTenant && canCreateTeam && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Plus className="h-4 w-4 text-primary" />
              Create Team
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleCreateTeam} className="flex flex-wrap items-end gap-3">
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Team Slug</label>
                <input
                  value={slug}
                  onChange={(e) => setSlug(e.target.value)}
                  placeholder="payments-core"
                  required
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Team Name</label>
                <input
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Payments Core"
                  required
                  className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div className="flex-1 min-w-[200px]">
                <label className="mb-1 block text-xs text-muted-foreground">Description</label>
                <input
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  placeholder="Owns payment settlement APIs"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <Button type="submit">Add Team</Button>
            </form>
          </CardContent>
        </Card>
      )}

      <div className="grid gap-4 md:grid-cols-2">
        {teams.map((team) => (
          <Card key={team.id}>
            <CardHeader>
              <CardTitle className="flex items-center gap-2">
                <Users className="h-4 w-4 text-primary" />
                {team.name}
              </CardTitle>
            </CardHeader>
            <CardContent className="space-y-1 text-xs">
              <p>Slug: <code className="text-foreground">{team.slug}</code></p>
              <p>Owner: <span className="text-foreground">{team.ownerUserId}</span></p>
              {team.description && <p className="pt-1">{team.description}</p>}
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}
