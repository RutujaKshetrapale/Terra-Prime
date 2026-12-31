import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, Code2, GitBranch, GitCommit, Play, RefreshCw, Trash2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  disconnectRepository,
  getRepositoryDetail,
  listRepositoryScans,
  listRepositorySymbols,
  requestScanJob,
  syncRepository,
} from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type {
  ExtractedSymbolRecord,
  RepositoryDetailResponse,
  RepositoryScanJobRecord,
  ScanType,
  SymbolKind,
} from "@/types/sourceControl";

export function RepositoryDetailPage() {
  const { repositoryId } = useParams<{ repositoryId: string }>();
  const navigate = useNavigate();
  const { user, activeTenant } = useAuth();

  const [detail, setDetail] = useState<RepositoryDetailResponse | null>(null);
  const [scans, setScans] = useState<RepositoryScanJobRecord[]>([]);
  const [symbols, setSymbols] = useState<ExtractedSymbolRecord[]>([]);
  const [symbolFilter, setSymbolFilter] = useState<SymbolKind | "">("");
  const [loading, setLoading] = useState(true);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [scanType, setScanType] = useState<ScanType>("FULL");
  const [branch, setBranch] = useState("");
  const [requestedCommitSha, setRequestedCommitSha] = useState("");
  const [baseCommitSha, setBaseCommitSha] = useState("");
  const [creatingScan, setCreatingScan] = useState(false);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;
  const canMutate = isOrgAdmin || (user?.roles.includes("ENGINEER") ?? false);
  const canDisconnect =
    isOrgAdmin || (user?.roles.includes("ENGINEER") && detail?.repository.ownerUserId === user?.userId);

  const loadAll = useCallback(async () => {
    if (!activeTenant || !repositoryId) return;
    setLoading(true);
    setError(null);
    try {
      const [repoDetail, scanPage, symbolPage] = await Promise.all([
        getRepositoryDetail(activeTenant.id, repositoryId),
        listRepositoryScans(activeTenant.id, repositoryId, 0, 20),
        listRepositorySymbols(activeTenant.id, repositoryId, {
          symbolKind: symbolFilter,
          page: 0,
          size: 50,
        }).catch(() => ({ items: [], page: 0, size: 50, totalElements: 0, totalPages: 0 })),
      ]);
      setDetail(repoDetail);
      setScans(scanPage.items);
      setSymbols(symbolPage.items);
      if (!branch) {
        setBranch(repoDetail.repository.defaultBranch);
      }
      if (!requestedCommitSha && repoDetail.recentCommits.length > 0) {
        setRequestedCommitSha(repoDetail.recentCommits[0].sha);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load repository details");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, repositoryId, branch, requestedCommitSha, symbolFilter]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  async function handleSync() {
    if (!activeTenant || !repositoryId) return;
    setError(null);
    setSyncing(true);
    try {
      await syncRepository(activeTenant.id, repositoryId);
      await loadAll();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Synchronization failed");
    } finally {
      setSyncing(false);
    }
  }

  async function handleDisconnect() {
    if (!activeTenant || !detail) return;
    if (!window.confirm(`Disconnect repository "${detail.repository.fullName}"?`)) return;
    setError(null);
    try {
      await disconnectRepository(activeTenant.id, detail.repository.id);
      navigate("/repositories");
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to disconnect repository");
    }
  }

  async function handleCreateScan(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant || !repositoryId) return;
    setError(null);
    setCreatingScan(true);
    try {
      await requestScanJob(activeTenant.id, repositoryId, {
        scanType,
        branch: branch || undefined,
        requestedCommitSha: requestedCommitSha || undefined,
        baseCommitSha: scanType === "INCREMENTAL" && baseCommitSha ? baseCommitSha : undefined,
      });
      await loadAll();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to queue scan job");
    } finally {
      setCreatingScan(false);
    }
  }

  if (loading && !detail) {
    return <p className="text-sm text-muted-foreground">Loading repository...</p>;
  }

  if (!detail) {
    return (
      <div className="space-y-4">
        <Link to="/repositories" className="inline-flex items-center gap-1 text-sm text-primary underline">
          <ArrowLeft className="h-4 w-4" /> Back to Repositories
        </Link>
        {error && (
          <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
            {error}
          </div>
        )}
      </div>
    );
  }

  const repo = detail.repository;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <Link to="/repositories" className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
            <ArrowLeft className="h-3.5 w-3.5" /> Repository Inventory
          </Link>
          <div className="mt-1 flex flex-wrap items-center gap-2">
            <h2 className="text-2xl font-semibold tracking-tight">{repo.fullName}</h2>
            <Badge variant="outline">{repo.provider}</Badge>
            <Badge variant={repo.connectionStatus === "CONNECTED" ? "default" : "destructive"}>
              {repo.connectionStatus}
            </Badge>
            {repo.sample && <Badge variant="secondary">SAMPLE DATA</Badge>}
          </div>
          <p className="mt-1 text-sm text-muted-foreground">{repo.description || "No description provided."}</p>
        </div>

        <div className="flex gap-2">
          {canMutate && (
            <Button variant="outline" disabled={syncing} onClick={() => void handleSync()}>
              <RefreshCw className="mr-1.5 h-3.5 w-3.5" />
              {syncing ? "Syncing..." : "Sync Now"}
            </Button>
          )}
          {canDisconnect && repo.connectionStatus !== "DISCONNECTED" && (
            <Button variant="destructive" onClick={() => void handleDisconnect()}>
              <Trash2 className="mr-1.5 h-3.5 w-3.5" />
              Disconnect
            </Button>
          )}
        </div>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {canMutate ? (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <Play className="h-4 w-4 text-primary" />
              Initiate Code Intelligence Scan (Stage 5 Extraction)
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleCreateScan} className="grid gap-3 md:grid-cols-2 lg:grid-cols-5">
              <div>
                <label htmlFor="detail-scan-type" className="mb-1 block text-xs text-muted-foreground">
                  Scan Type
                </label>
                <select
                  id="detail-scan-type"
                  value={scanType}
                  onChange={(e) => setScanType(e.target.value as ScanType)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                >
                  <option value="FULL">FULL</option>
                  <option value="INCREMENTAL">INCREMENTAL</option>
                </select>
              </div>
              <div>
                <label htmlFor="detail-scan-branch" className="mb-1 block text-xs text-muted-foreground">
                  Branch
                </label>
                <input
                  id="detail-scan-branch"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  placeholder={repo.defaultBranch}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                />
              </div>
              <div>
                <label htmlFor="detail-scan-commit" className="mb-1 block text-xs text-muted-foreground">
                  Head Commit SHA
                </label>
                <input
                  id="detail-scan-commit"
                  value={requestedCommitSha}
                  onChange={(e) => setRequestedCommitSha(e.target.value)}
                  placeholder="Optional for FULL"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                />
              </div>
              <div>
                <label htmlFor="detail-scan-base" className="mb-1 block text-xs text-muted-foreground">
                  Base Commit SHA (Incremental)
                </label>
                <input
                  id="detail-scan-base"
                  value={baseCommitSha}
                  onChange={(e) => setBaseCommitSha(e.target.value)}
                  disabled={scanType !== "INCREMENTAL"}
                  placeholder={scanType === "INCREMENTAL" ? "Required base SHA" : "N/A for FULL"}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm disabled:opacity-40"
                />
              </div>
              <div className="flex items-end">
                <Button type="submit" disabled={creatingScan} className="w-full">
                  {creatingScan ? "Queueing..." : "Queue Scan Job"}
                </Button>
              </div>
            </form>
          </CardContent>
        </Card>
      ) : (
        <div className="rounded-md border border-border bg-secondary/30 p-3 text-xs text-muted-foreground">
          Read-only access: VIEWER role cannot synchronize repositories or trigger scan jobs.
        </div>
      )}

      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <GitBranch className="h-4 w-4 text-primary" />
              Branches ({detail.branches.length})
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-2">
            {detail.branches.length === 0 ? (
              <p className="text-sm text-muted-foreground">No synchronized branches yet.</p>
            ) : (
              detail.branches.map((b) => (
                <div key={b.id} className="flex items-center justify-between rounded border border-border p-2.5 text-xs">
                  <div className="flex items-center gap-2">
                    <code className="text-foreground">{b.name}</code>
                    {b.isDefault && <Badge variant="secondary">default</Badge>}
                  </div>
                  <code className="text-muted-foreground">{b.latestCommitSha.slice(0, 12)}</code>
                </div>
              ))
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <GitCommit className="h-4 w-4 text-primary" />
              Recent Commits ({detail.recentCommits.length})
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-2">
            {detail.recentCommits.length === 0 ? (
              <p className="text-sm text-muted-foreground">No commits loaded from connector.</p>
            ) : (
              detail.recentCommits.map((c) => (
                <div key={c.sha} className="rounded border border-border p-2.5 text-xs">
                  <div className="flex items-center justify-between">
                    <code className="text-primary">{c.sha.slice(0, 12)}</code>
                    <span className="text-muted-foreground">{new Date(c.committedAt).toLocaleString()}</span>
                  </div>
                  <p className="mt-1 font-medium text-foreground">{c.message}</p>
                  <p className="text-muted-foreground">{c.authorName}</p>
                </div>
              ))
            )}
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-2">
          <CardTitle className="flex items-center gap-2 text-base">
            <Code2 className="h-4 w-4 text-primary" />
            Extracted APIs, DTOs &amp; Consumer Call Sites ({symbols.length})
          </CardTitle>
          <select
            aria-label="Filter extracted symbols"
            value={symbolFilter}
            onChange={(e) => setSymbolFilter(e.target.value as SymbolKind | "")}
            className="rounded-md border border-border bg-background px-2.5 py-1 text-xs"
          >
            <option value="">All Symbols</option>
            <option value="ENDPOINT">Endpoints</option>
            <option value="DTO_SCHEMA">DTO Schemas</option>
            <option value="CONSUMER_CALL_SITE">Consumer Call Sites</option>
            <option value="WARNING">Warnings</option>
          </select>
        </CardHeader>
        <CardContent className="space-y-2">
          {symbols.length === 0 ? (
            <p className="text-sm text-muted-foreground">
              No extracted symbols yet. Queue a FULL or INCREMENTAL scan above to extract endpoints, DTOs, and call sites.
            </p>
          ) : (
            symbols.map((sym) => (
              <div key={sym.id} className="flex flex-wrap items-center justify-between gap-2 rounded border border-border p-2.5 text-xs">
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge variant="outline">{sym.symbolKind}</Badge>
                    <Badge variant="secondary">{sym.language}</Badge>
                    {sym.httpMethod && <Badge>{sym.httpMethod}</Badge>}
                    <code className="font-medium text-foreground">{sym.routeTemplate || sym.symbolName}</code>
                  </div>
                  <p className="text-muted-foreground">
                    <code>{sym.filePath}:{sym.lineNumber}</code>
                    {sym.controllerOrRouter ? ` · ${sym.controllerOrRouter}` : ""}
                    {sym.metadata?.message ? ` · ${String(sym.metadata.message)}` : ""}
                  </p>
                </div>
                <Badge variant={sym.confidence === "HIGH" ? "default" : "secondary"}>
                  {sym.confidence} ({sym.confidenceScore})
                </Badge>
              </div>
            ))
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Repository Scan History</CardTitle>
        </CardHeader>
        <CardContent className="space-y-2">
          {scans.length === 0 ? (
            <p className="text-sm text-muted-foreground">No scan jobs recorded for this repository yet.</p>
          ) : (
            scans.map((scan) => (
              <div key={scan.id} className="flex flex-wrap items-center justify-between gap-2 rounded border border-border p-3 text-xs">
                <div>
                  <p className="font-medium text-foreground">
                    {scan.scanType} · <code>{scan.branch}</code> · <code>{scan.requestedCommitSha.slice(0, 12)}</code>
                  </p>
                  <p className="text-muted-foreground">
                    Requested by {scan.requestedBy} · Attempts: {scan.attemptCount}/{scan.maxAttempts}
                  </p>
                  {scan.failureReason && <p className="text-red-300">{scan.failureReason}</p>}
                </div>
                <Badge variant={scan.status === "COMPLETED" ? "default" : "secondary"}>{scan.status}</Badge>
              </div>
            ))
          )}
        </CardContent>
      </Card>
    </div>
  );
}