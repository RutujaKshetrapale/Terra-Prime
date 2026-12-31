import { useCallback, useEffect, useState } from "react";
import { AlertTriangle, Ban, ChevronDown, ChevronUp, FileCode2, Play, RefreshCw, RotateCcw } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  cancelScanJob,
  getScanExtractionDetails,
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
  ScanExtractionDetailsResponse,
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
  const [expandedScanId, setExpandedScanId] = useState<string | null>(null);
  const [extractionByScanId, setExtractionByScanId] = useState<Record<string, ScanExtractionDetailsResponse>>({});
  const [loadingExtractionId, setLoadingExtractionId] = useState<string | null>(null);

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

  async function handleToggleExtraction(scanId: string) {
    if (!activeTenant) return;
    if (expandedScanId === scanId) {
      setExpandedScanId(null);
      return;
    }
    setExpandedScanId(scanId);
    if (extractionByScanId[scanId]) {
      return;
    }
    setLoadingExtractionId(scanId);
    try {
      const details = await getScanExtractionDetails(activeTenant.id, scanId);
      setExtractionByScanId((prev) => ({ ...prev, [scanId]: details }));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load extraction details");
    } finally {
      setLoadingExtractionId(null);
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
            Orchestrate FULL and INCREMENTAL code extraction scans via Pub/Sub, incremental hash caching, and API Registry sync.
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
          <option value="PARTIAL_FAILURE">PARTIAL_FAILURE</option>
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
              canMutate &&
              (scan.status === "FAILED" || scan.status === "PARTIAL_FAILURE") &&
              scan.attemptCount < scan.maxAttempts;
            const summary = scan.preparationSummary ?? {};
            const isStage5 = summary.stage === "stage-5-extraction" || summary.filesScanned !== undefined;
            const stages = (summary.stages as Record<string, string> | undefined) ?? undefined;
            const isExpanded = expandedScanId === scan.id;
            const extraction = extractionByScanId[scan.id];

            return (
              <Card key={scan.id}>
                <CardContent className="space-y-3 p-4">
                  <div className="flex flex-wrap items-center justify-between gap-4">
                    <div className="space-y-1 text-xs">
                      <div className="flex flex-wrap items-center gap-2 text-sm">
                        <Badge>{scan.scanType}</Badge>
                        <Badge
                          variant={
                            scan.status === "COMPLETED"
                              ? "default"
                              : scan.status === "FAILED"
                                ? "destructive"
                                : "secondary"
                          }
                        >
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
                      {summary.stage === "stage-4-preparation-only" && (
                        <p className="text-emerald-300">
                          Stage 4 preparation complete (AST parsing deferred to Stage 5).
                        </p>
                      )}
                      {isStage5 && (
                        <div className="flex flex-wrap items-center gap-2 pt-1">
                          <span className="rounded bg-secondary px-2 py-0.5 text-foreground">
                            Files Scanned: {String(summary.filesScanned ?? 0)}
                          </span>
                          <span className="rounded bg-secondary px-2 py-0.5 text-muted-foreground">
                            Skipped (Cached): {String(summary.filesSkipped ?? 0)}
                          </span>
                          <span className="rounded bg-secondary px-2 py-0.5 text-emerald-300">
                            APIs Discovered: {String(summary.endpointsDiscovered ?? 0)}
                          </span>
                          <span className="rounded bg-secondary px-2 py-0.5 text-sky-300">
                            Call Sites: {String(summary.callSitesDiscovered ?? 0)}
                          </span>
                          {Number(summary.filesUnsupported ?? 0) > 0 && (
                            <span className="rounded bg-secondary px-2 py-0.5 text-amber-300">
                              Unsupported: {String(summary.filesUnsupported)}
                            </span>
                          )}
                          {Number(summary.warningCount ?? 0) > 0 && (
                            <span className="rounded bg-amber-500/15 px-2 py-0.5 text-amber-300">
                              Warnings: {String(summary.warningCount)}
                            </span>
                          )}
                          {Number(summary.filesFailed ?? 0) > 0 && (
                            <span className="rounded bg-red-500/15 px-2 py-0.5 text-red-300">
                              Failed Files: {String(summary.filesFailed)}
                            </span>
                          )}
                        </div>
                      )}
                      {stages && (
                        <p className="text-muted-foreground">
                          Stages: Discovery ({stages.discovery ?? "—"}) → Extraction ({stages.extraction ?? "—"}) → Registry Sync ({stages.registrySync ?? "—"})
                        </p>
                      )}
                      {scan.failureReason && <p className="text-red-300">Reason: {scan.failureReason}</p>}
                    </div>
                    <div className="flex flex-wrap gap-2">
                      {(scan.status === "COMPLETED" || scan.status === "PARTIAL_FAILURE" || scan.status === "FAILED") && (
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => void handleToggleExtraction(scan.id)}
                        >
                          <FileCode2 className="mr-1.5 h-3.5 w-3.5" />
                          {isExpanded ? "Hide Details" : "Extraction Details"}
                          {isExpanded ? <ChevronUp className="ml-1 h-3.5 w-3.5" /> : <ChevronDown className="ml-1 h-3.5 w-3.5" />}
                        </Button>
                      )}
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
                  </div>

                  {isExpanded && (
                    <div className="space-y-3 border-t border-border pt-3 text-xs">
                      {loadingExtractionId === scan.id ? (
                        <p className="text-muted-foreground">Loading extraction details...</p>
                      ) : !extraction ? (
                        <p className="text-muted-foreground">No extraction payload recorded for this scan job.</p>
                      ) : (
                        <>
                          <div className="grid gap-3 md:grid-cols-2">
                            <div className="space-y-1.5">
                              <p className="font-medium text-foreground">
                                Extracted Endpoints &amp; Call Sites ({extraction.symbols.filter((s) => s.symbolKind === "ENDPOINT" || s.symbolKind === "CONSUMER_CALL_SITE").length})
                              </p>
                              <div className="max-h-48 space-y-1 overflow-y-auto">
                                {extraction.symbols
                                  .filter((s) => s.symbolKind === "ENDPOINT" || s.symbolKind === "CONSUMER_CALL_SITE")
                                  .map((sym) => (
                                    <div key={sym.id} className="rounded border border-border p-2">
                                      <div className="flex flex-wrap items-center gap-1.5">
                                        <Badge variant="outline">{sym.symbolKind}</Badge>
                                        {sym.httpMethod && <Badge>{sym.httpMethod}</Badge>}
                                        <code className="text-foreground">{sym.routeTemplate || sym.symbolName}</code>
                                        <Badge variant="secondary">{sym.confidence}</Badge>
                                      </div>
                                      <p className="mt-1 text-muted-foreground">
                                        <code>{sym.filePath}:{sym.lineNumber}</code> · {sym.parserName}
                                      </p>
                                    </div>
                                  ))}
                                {extraction.symbols.filter((s) => s.symbolKind === "ENDPOINT" || s.symbolKind === "CONSUMER_CALL_SITE").length === 0 && (
                                  <p className="text-muted-foreground">No endpoints or outbound call sites extracted.</p>
                                )}
                              </div>
                            </div>

                            <div className="space-y-1.5">
                              <p className="flex items-center gap-1 font-medium text-foreground">
                                <AlertTriangle className="h-3.5 w-3.5 text-amber-400" />
                                Warnings &amp; File Statuses ({extraction.fileHashes.length} cached files)
                              </p>
                              <div className="max-h-48 space-y-1 overflow-y-auto">
                                {extraction.symbols
                                  .filter((s) => s.symbolKind === "WARNING")
                                  .map((warn) => (
                                    <div key={warn.id} className="rounded border border-amber-500/30 bg-amber-500/10 p-2 text-amber-200">
                                      <p className="font-medium">
                                        {warn.symbolName} · <code>{warn.filePath}:{warn.lineNumber}</code>
                                      </p>
                                      <p>{String(warn.metadata?.message ?? "")}</p>
                                    </div>
                                  ))}
                                {extraction.fileHashes.map((fh) => (
                                  <div key={fh.id} className="flex items-center justify-between rounded border border-border px-2 py-1">
                                    <code className="truncate text-foreground">{fh.filePath}</code>
                                    <Badge variant={fh.parseStatus === "FAILED" ? "destructive" : "secondary"}>
                                      {fh.parseStatus}
                                    </Badge>
                                  </div>
                                ))}
                              </div>
                            </div>
                          </div>
                        </>
                      )}
                    </div>
                  )}
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}
    </div>
  );
}