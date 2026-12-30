import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { ArrowRight, FolderGit2, GitBranch, Search } from "lucide-react";
import { ApiError } from "@/lib/api";
import { listRepositories } from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type {
  ConnectorProvider,
  RepositoryConnectionStatus,
  RepositoryRecord,
} from "@/types/sourceControl";

export function RepositoriesPage() {
  const { user, activeTenant } = useAuth();
  const [repositories, setRepositories] = useState<RepositoryRecord[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [search, setSearch] = useState("");
  const [provider, setProvider] = useState<ConnectorProvider | "">("");
  const [status, setStatus] = useState<RepositoryConnectionStatus | "">("");
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;

  const fetchRepos = useCallback(async () => {
    if (!activeTenant) return;
    setLoading(true);
    setError(null);
    try {
      const res = await listRepositories(activeTenant.id, {
        search: search || undefined,
        provider,
        status,
        page,
        size: 12,
      });
      setRepositories(res.items);
      setTotalElements(res.totalElements);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load repositories");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, search, provider, status, page]);

  useEffect(() => {
    void fetchRepos();
  }, [fetchRepos]);

  if (!activeTenant) {
    return (
      <Card>
        <CardContent className="p-6 text-sm text-muted-foreground">
          Select an active tenant workspace to browse repositories.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Repository Inventory</h2>
          <p className="text-sm text-muted-foreground">
            Connected GitHub and Sample repositories scoped to <span className="text-foreground">{activeTenant.name}</span>.
          </p>
        </div>
        {isOrgAdmin && (
          <Link to="/source-control/connect" className={buttonVariants()}>
            Connect Source Control
          </Link>
        )}
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-3">
        <div className="relative flex-1 min-w-[220px]">
          <Search className="absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground" />
          <input
            value={search}
            onChange={(e) => {
              setSearch(e.target.value);
              setPage(0);
            }}
            placeholder="Search repositories by owner or name..."
            aria-label="Search repositories"
            className="w-full rounded-md border border-border bg-background pl-9 pr-3 py-1.5 text-sm text-foreground"
          />
        </div>
        <select
          aria-label="Filter by provider"
          value={provider}
          onChange={(e) => {
            setProvider(e.target.value as ConnectorProvider | "");
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Providers</option>
          <option value="GITHUB">GITHUB</option>
          <option value="SAMPLE">SAMPLE</option>
        </select>
        <select
          aria-label="Filter by connection status"
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as RepositoryConnectionStatus | "");
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Statuses</option>
          <option value="CONNECTED">CONNECTED</option>
          <option value="SYNCING">SYNCING</option>
          <option value="ACCESS_REVOKED">ACCESS_REVOKED</option>
          <option value="DISCONNECTED">DISCONNECTED</option>
          <option value="ERROR">ERROR</option>
        </select>
      </div>

      {loading ? (
        <p className="text-sm text-muted-foreground">Loading repositories...</p>
      ) : repositories.length === 0 ? (
        <Card>
          <CardContent className="p-6 text-sm text-muted-foreground">
            No repositories match your filter criteria in this tenant.
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {repositories.map((repo) => (
            <Card key={repo.id} className="flex flex-col justify-between">
              <CardHeader className="space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <CardTitle className="flex items-center gap-2 text-base">
                    <FolderGit2 className="h-4 w-4 text-primary shrink-0" />
                    <span className="truncate">{repo.fullName}</span>
                  </CardTitle>
                  {repo.sample && <Badge variant="secondary">SAMPLE DATA</Badge>}
                </div>
                <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                  <Badge variant="outline">{repo.provider}</Badge>
                  <Badge variant={repo.connectionStatus === "CONNECTED" ? "default" : "destructive"}>
                    {repo.connectionStatus}
                  </Badge>
                  <Badge variant="outline">{repo.visibility}</Badge>
                </div>
              </CardHeader>
              <CardContent className="space-y-3 text-xs text-muted-foreground">
                {repo.description && <p className="line-clamp-2">{repo.description}</p>}
                <div className="flex items-center justify-between">
                  <span className="flex items-center gap-1">
                    <GitBranch className="h-3.5 w-3.5" />
                    <code>{repo.defaultBranch}</code>
                  </span>
                  <span>
                    Synced: {repo.lastSyncedAt ? new Date(repo.lastSyncedAt).toLocaleString() : "Never"}
                  </span>
                </div>
                <Link
                  to={`/repositories/${repo.id}`}
                  className={buttonVariants({ variant: "outline", size: "sm", className: "w-full" })}
                >
                  Open Repository <ArrowRight className="ml-1.5 h-3.5 w-3.5" />
                </Link>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      {totalElements > 12 && (
        <div className="flex items-center justify-between text-xs text-muted-foreground">
          <span>
            Showing page {page + 1} ({totalElements} total repositories)
          </span>
          <div className="flex gap-2">
            <button
              type="button"
              disabled={page === 0}
              onClick={() => setPage((p) => Math.max(p - 1, 0))}
              className="rounded border border-border px-2.5 py-1 disabled:opacity-40"
            >
              Previous
            </button>
            <button
              type="button"
              disabled={(page + 1) * 12 >= totalElements}
              onClick={() => setPage((p) => p + 1)}
              className="rounded border border-border px-2.5 py-1 disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}