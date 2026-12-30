import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { CheckSquare, PlugZap, RefreshCw, Trash2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  connectSelectedRepositories,
  disconnectInstallation,
  discoverRemoteRepositories,
  listInstallations,
} from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { GitHubInstallationRecord, RemoteRepositoryMetadata } from "@/types/sourceControl";

export function InstallationsPage() {
  const { user, activeTenant } = useAuth();
  const [installations, setInstallations] = useState<GitHubInstallationRecord[]>([]);
  const [selectedInstallId, setSelectedInstallId] = useState<string | null>(null);
  const [remoteRepos, setRemoteRepos] = useState<RemoteRepositoryMetadata[]>([]);
  const [checkedRepoIds, setCheckedRepoIds] = useState<Set<number>>(new Set());
  const [loading, setLoading] = useState(false);
  const [discovering, setDiscovering] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;
  const canConnectRepos = isOrgAdmin || (user?.roles.includes("ENGINEER") ?? false);

  const fetchInstallations = useCallback(async () => {
    if (!activeTenant) return;
    setLoading(true);
    setError(null);
    try {
      const page = await listInstallations(activeTenant.id, 0, 50);
      setInstallations(page.items);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load installations");
    } finally {
      setLoading(false);
    }
  }, [activeTenant]);

  useEffect(() => {
    void fetchInstallations();
  }, [fetchInstallations]);

  async function handleDiscover(connectionId: string) {
    if (!activeTenant) return;
    setError(null);
    setStatusMessage(null);
    setDiscovering(true);
    setSelectedInstallId(connectionId);
    try {
      const repos = await discoverRemoteRepositories(activeTenant.id, connectionId);
      setRemoteRepos(repos);
      setCheckedRepoIds(new Set(repos.map((r) => r.externalRepositoryId)));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to discover remote repositories");
      setRemoteRepos([]);
    } finally {
      setDiscovering(false);
    }
  }

  function toggleRepoSelection(extId: number) {
    setCheckedRepoIds((prev) => {
      const next = new Set(prev);
      if (next.has(extId)) {
        next.delete(extId);
      } else {
        next.add(extId);
      }
      return next;
    });
  }

  async function handleConnectSelected() {
    if (!activeTenant || !selectedInstallId || checkedRepoIds.size === 0) return;
    setError(null);
    setStatusMessage(null);
    try {
      const saved = await connectSelectedRepositories(
        activeTenant.id,
        selectedInstallId,
        Array.from(checkedRepoIds)
      );
      setStatusMessage(`Connected ${saved.length} repository(s) to tenant inventory.`);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to connect selected repositories");
    }
  }

  async function handleDisconnect(inst: GitHubInstallationRecord) {
    if (!activeTenant) return;
    if (
      !window.confirm(
        `Disconnect installation "${inst.accountLogin}" (${inst.provider})? All linked repositories will be marked DISCONNECTED.`
      )
    ) {
      return;
    }
    setError(null);
    try {
      await disconnectInstallation(activeTenant.id, inst.id);
      if (selectedInstallId === inst.id) {
        setSelectedInstallId(null);
        setRemoteRepos([]);
      }
      await fetchInstallations();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to disconnect installation");
    }
  }

  if (!activeTenant) {
    return (
      <Card>
        <CardContent className="p-6 text-sm text-muted-foreground">
          Select an active tenant workspace to manage installations.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Installation Management</h2>
          <p className="text-sm text-muted-foreground">
            Inspect connected accounts, permissions, revocation state, and select repositories to onboard.
          </p>
        </div>
        {isOrgAdmin && (
          <Link to="/source-control/connect" className={buttonVariants()}>
            Connect New Installation
          </Link>
        )}
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {statusMessage && (
        <div className="rounded-md border border-emerald-500/40 bg-emerald-500/10 p-3 text-sm text-emerald-300">
          {statusMessage}{" "}
          <Link to="/repositories" className="underline">
            View Repositories
          </Link>
        </div>
      )}

      {loading ? (
        <p className="text-sm text-muted-foreground">Loading installations...</p>
      ) : installations.length === 0 ? (
        <Card>
          <CardContent className="p-6 text-sm text-muted-foreground">
            No source-control installations found in this tenant.
          </CardContent>
        </Card>
      ) : (
        <div className="space-y-4">
          {installations.map((inst) => (
            <Card key={inst.id}>
              <CardHeader>
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <CardTitle className="flex items-center gap-2 text-base">
                      <PlugZap className="h-4 w-4 text-primary" />
                      {inst.accountLogin}
                      <Badge variant={inst.provider === "SAMPLE" ? "secondary" : "outline"}>
                        {inst.provider}
                      </Badge>
                      <Badge variant={inst.installationStatus === "ACTIVE" ? "default" : "destructive"}>
                        {inst.installationStatus}
                      </Badge>
                    </CardTitle>
                    <p className="mt-1 text-xs text-muted-foreground">
                      Account Type: {inst.accountType} · External ID #{inst.externalInstallationId} · Selection:{" "}
                      {inst.repositorySelection}
                    </p>
                  </div>
                  <div className="flex flex-wrap gap-2">
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={inst.installationStatus !== "ACTIVE" || discovering}
                      onClick={() => void handleDiscover(inst.id)}
                    >
                      <RefreshCw className="mr-1.5 h-3.5 w-3.5" />
                      Discover Repositories
                    </Button>
                    {isOrgAdmin && inst.installationStatus !== "DELETED" && (
                      <Button
                        size="sm"
                        variant="destructive"
                        onClick={() => void handleDisconnect(inst)}
                      >
                        <Trash2 className="mr-1.5 h-3.5 w-3.5" />
                        Disconnect
                      </Button>
                    )}
                  </div>
                </div>
              </CardHeader>
              <CardContent>
                <div className="flex flex-wrap gap-1.5">
                  {Object.entries(inst.permissions).map(([perm, level]) => (
                    <Badge key={perm} variant="secondary" className="text-[11px]">
                      {perm}: {level}
                    </Badge>
                  ))}
                </div>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      {selectedInstallId && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center justify-between text-base">
              <span className="flex items-center gap-2">
                <CheckSquare className="h-4 w-4 text-primary" />
                Discovered Accessible Repositories
              </span>
              {canConnectRepos && remoteRepos.length > 0 && (
                <Button
                  size="sm"
                  disabled={checkedRepoIds.size === 0}
                  onClick={() => void handleConnectSelected()}
                >
                  Connect Selected ({checkedRepoIds.size})
                </Button>
              )}
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-2">
            {discovering ? (
              <p className="text-sm text-muted-foreground">Querying connector...</p>
            ) : remoteRepos.length === 0 ? (
              <p className="text-sm text-muted-foreground">No accessible repositories returned by connector.</p>
            ) : (
              remoteRepos.map((repo) => (
                <label
                  key={repo.externalRepositoryId}
                  className="flex cursor-pointer items-center justify-between rounded-md border border-border p-3 hover:bg-secondary/40"
                >
                  <div className="flex items-center gap-3">
                    <input
                      type="checkbox"
                      checked={checkedRepoIds.has(repo.externalRepositoryId)}
                      onChange={() => toggleRepoSelection(repo.externalRepositoryId)}
                    />
                    <div>
                      <div className="flex items-center gap-2 text-sm font-medium text-foreground">
                        <span>{repo.fullName}</span>
                        {repo.sample && (
                          <Badge variant="secondary" className="text-[10px]">
                            SAMPLE DATA
                          </Badge>
                        )}
                      </div>
                      <p className="text-xs text-muted-foreground">
                        Default branch: <code>{repo.defaultBranch}</code> · {repo.visibility}
                      </p>
                    </div>
                  </div>
                </label>
              ))
            )}
          </CardContent>
        </Card>
      )}
    </div>
  );
}