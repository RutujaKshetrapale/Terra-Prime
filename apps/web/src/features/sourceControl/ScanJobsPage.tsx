import { useCallback, useEffect, useState } from "react";
import { Ban, Play, RefreshCw, RotateCcw } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  cancelScanJob,
  listRepositories,
  listTenantScans,
  requestScanJob,
  retryScanJob,
} from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type {
  RepositoryRecord,
  RepositoryScanJobRecord,
  ScanJobStatus,
  ScanType,
} from "@/types/sourceControl";

export function ScanJobsPage() {
  const { user, activeTenant } = useAuth();
  const [scans, setScans] = useState<RepositoryScanJobRecord[]>([]);
  const [repositories, setRepositories] = useState<RepositoryRecord[]>([]);
  const [statusFilter, setStatusFilter] = useState<ScanJobStatus | "">("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [selectedRepoId, setSelectedRepoId] = useState("");
  const [scanType, setScanType] = useState<ScanType>("FULL");
  const [branch, setBranch] = useState("");
  const [requestedCommitSha, setRequestedCommitSha] = useState("");
  const [baseCommitSha, setBaseCommitSha] = useState("");
  const [creating, setCreating] = useState(false);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;
  const canMutate = isOrgAdmin || (user?.roles.includes("ENGINEER") ?? false);

  const fetchData = useCallback(async () => {
    if (!activeTenant) return;
    setLoading(true);
    setError(null);
    try {
      const [scansPage, reposPage] = await Promise.all([
        listTenantScans(activeTenant.id, { status: statusFilter, page: 0, size: 30 }),
        listRepositories(activeTenant.id, { status: "CONNECTED", page: 0, size: 50 }),
      ]);
      setScans(scansPage.items);
      setRepositories(reposPage.items);
      if (!selectedRepoId && reposPage.items.length > 0) {
        setSelectedRepoId(reposPage.items[0].id);
        setBranch(reposPage.items[0].defaultBranch);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load scan jobs");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, statusFilter, selectedRepoId]);

  useEffect(() => {
    void fetchData();
  }, [fetchData]);

  async function handleCreateScan(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant || !selectedRepoId) return;
    setError(null);
    setCreating(true);
    try {
      await requestScanJob(activeTenant.id, selectedRepoId, {
        scanType,
        branch: branch || undefined,
        requestedCommitSha: requestedCommitSha || undefined,
        baseCommitSha: scanType === "INCREMENTAL" && baseCommitSha ? baseCommitSha : undefined,
      });
      setRequestedCommitSha("");
      setBaseCommitSha("");
      await fetchData();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to queue scan job");
    } finally {
      setCreating(false);
    }
  }

  async function handleCancel(scan: RepositoryScanJobRecord) {
    if (!activeTenant) return;
    if (!window.confirm(`Cancel scan job ${scan.id}?`)) return;
    setError(null);
    try {
      await cancelScanJob(activeTenant.id, scan.id);
      await fetchData();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to cancel scan job");
    }
  }

  async function handleRetry(scan: RepositoryScanJobRecord) {
    if (!activeTenant) return;
    setError(null);
    try {
      await retryScanJob(activeTenant.id, scan.id);
      await fetchData();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to retry scan job");
    }
  }

  if (!activeTenant) {
    return (
      <Card>
        <CardContent className="p-6 text-sm text-muted-foreground">
          Select an active tenant workspace to inspect and queue scan jobs.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Scan Jobs</h2>
          <p className="text-sm text-muted-foreground">
            Orchestrate FULL and INCREMENTAL scan preparation jobs via Pub/Sub. AST parsing and API extraction execute in Stage 5.
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void fetchData()}>
          <RefreshCw className="mr-1.5 h-3.5 w-3.5" />
          Refresh
        </Button>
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
              Request Scan Job
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleCreateScan} className="grid gap-3 md:grid-cols-2 lg:grid-cols-6">
              <div className="lg:col-span-2">
                <label htmlFor="scan-repo" className="mb-1 block text-xs text-muted-foreground">
                  Repository
                </label>
                <select
                  id="scan-repo"
                  value={selectedRepoId}
                  onChange={(e) => setSelectedRepoId(e.target.value)}
                  required
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                >
                  {repositories.length === 0 && <option value="">No connected repositories</option>}
                  {repositories.map((repo) => (
                    <option key={repo.id} value={repo.id}>
                      {repo.fullName} {repo.sample ? "[SAMPLE]" : ""}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="scan-type" className="mb-1 block text-xs text-muted-foreground">
                  Scan Type
                </label>
                <select
                  id="scan-type"
                  value={scanType}
                  onChange={(e) => setScanType(e.target.value as ScanType)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                >
                  <option value="FULL">FULL</option>
                  <option value="INCREMENTAL">INCREMENTAL</option>
                </select>
              </div>
              <div>
                <label htmlFor="scan-branch" className="mb-1 block text-xs text-muted-foreground">
                  Branch
                </label>
                <input
                  id="scan-branch"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  placeholder="main"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                />
              </div>
              <div>
                <label htmlFor="scan-commit" className="mb-1 block text-xs text-muted-foreground">
                  Commit SHA
                </label>
                <input
                  id="scan-commit"
                  value={requestedCommitSha}
                  onChange={(e) => setRequestedCommitSha(e.target.value)}
                  placeholder="Optional for FULL"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                />
              </div>
              <div className="flex items-end">
                <Button type="submit" disabled={creating || !selectedRepoId} className="w-full">
                  {creating ? "Queueing..." : "Queue Scan"}
                </Button>
              </div>
              {scanType === "INCREMENTAL" && (
                <div className="md:col-span-2 lg:col-span-6">
                  <label htmlFor="scan-base-commit" className="mb-1 block text-xs text-muted-foreground">
                    Base Commit SHA (required for incremental range diff)
                  </label>
                  <input
                    id="scan-base-commit"
                    value={baseCommitSha}
                    onChange={(e) => setBaseCommitSha(e.target.value)}
                    placeholder="Base commit SHA"
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                  />
                </div>
              )}
            </form>
          </CardContent>
        </Card>
      ) : (
        <div className="rounded-md border border-border bg-secondary/30 p-3 text-xs text-muted-foreground">
          Read-only access: VIEWER role cannot request, retry, or cancel scan jobs.
        </div>
      )}

      <div className="flex items-center gap-3">
        <select
          aria-label="Filter scan jobs by status"
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value as ScanJobStatus | "")}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm"
        >
          <option value="">All Job Statuses</option>
          <option value="QUEUED">QUEUED</option>
          <option value="RUNNING">RUNNING</option>
          <option value="COMPLETED">COMPLETED</option>
          <option value="FAILED">FAILED</option>
          <option value="CANCELLED">CANCELLED</option>
        </select>
      </div>

      {loading ? (
        <p className="text-sm text-muted-foreground">Loading scan jobs...</p>
      ) : scans.length === 0 ? (
        <Card>
          <CardContent className="p-6 text-sm text-muted-foreground">
            No scan jobs found for this tenant.
          </CardContent>
        </Card>
      ) : (
        <div className="space-y-3">
          {scans.map((scan) => {
            const canCancel =
              canMutate &&
              (isOrgAdmin || scan.requestedBy === user?.userId) &&
              (scan.status === "QUEUED" || scan.status === "RUNNING");
            const canRetry =
              canMutate && scan.status === "FAILED" && scan.attemptCount < scan.maxAttempts;

            return (
              <Card key={scan.id}>
                <CardContent className="flex flex-wrap items-center justify-between gap-4 p-4">
                  <div className="space-y-1 text-xs">
                    <div className="flex flex-wrap items-center gap-2 text-sm">
                      <Badge>{scan.scanType}</Badge>
                      <Badge variant={scan.status === "COMPLETED" ? "default" : "secondary"}>
                        {scan.status}
                      </Badge>
                      <code className="text-foreground">{scan.branch}</code>
                      <span className="text-muted-foreground">
                        Commit <code>{scan.requestedCommitSha.slice(0, 12)}</code>
                        {scan.baseCommitSha ? ` (base ${scan.baseCommitSha.slice(0, 12)})` : ""}
                      </span>
                    </div>
                    <p className="text-muted-foreground">
                      Requested by {scan.requestedBy} · Attempts {scan.attemptCount}/{scan.maxAttempts} · Created{" "}
                      {new Date(scan.createdAt).toLocaleString()}
                      {scan.completedAt ? ` · Completed ${new Date(scan.completedAt).toLocaleString()}` : ""}
                    </p>
                    {scan.preparationSummary && scan.preparationSummary.stage === "stage-4-preparation-only" && (
                      <p className="text-emerald-300">
                        Stage 4 preparation complete (AST parsing deferred to Stage 5).
                      </p>
                    )}
                    {scan.failureReason && <p className="text-red-300">Reason: {scan.failureReason}</p>}
                  </div>
                  <div className="flex gap-2">
                    {canRetry && (
                      <Button size="sm" variant="outline" onClick={() => void handleRetry(scan)}>
                        <RotateCcw className="mr-1.5 h-3.5 w-3.5" />
                        Retry
                      </Button>
                    )}
                    {canCancel && (
                      <Button size="sm" variant="destructive" onClick={() => void handleCancel(scan)}>
                        <Ban className="mr-1.5 h-3.5 w-3.5" />
                        Cancel
                      </Button>
                    )}
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}
    </div>
  );
}