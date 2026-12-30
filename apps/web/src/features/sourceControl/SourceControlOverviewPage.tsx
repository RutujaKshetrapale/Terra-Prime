import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import {
  ArrowRight,
  FolderGit2,
  GitBranch,
  Play,
  PlugZap,
  RefreshCw,
  ShieldCheck,
} from "lucide-react";
import { ApiError } from "@/lib/api";
import { getSourceControlOverview } from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { SourceControlOverviewResponse } from "@/types/sourceControl";

export function SourceControlOverviewPage() {
  const { user, activeTenant } = useAuth();
  const [overview, setOverview] = useState<SourceControlOverviewResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;

  useEffect(() => {
    if (!activeTenant) {
      setOverview(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    void getSourceControlOverview(activeTenant.id)
      .then((res) => {
        if (!cancelled) setOverview(res);
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err instanceof ApiError ? err.message : "Failed to load source control overview");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [activeTenant]);

  if (!activeTenant) {
    return (
      <Card>
        <CardContent className="p-6 text-sm text-muted-foreground">
          Select or create an active tenant workspace to configure GitHub connections and repository scans.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Source Control & Discovery</h2>
          <p className="text-sm text-muted-foreground">
            Manage GitHub App installations, repository discovery, synchronization, and Stage 4 scan orchestration for{" "}
            <span className="text-foreground">{activeTenant.name}</span>.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Link to="/source-control/installations" className={buttonVariants({ variant: "outline" })}>
            Installations
          </Link>
          <Link to="/repositories" className={buttonVariants({ variant: "outline" })}>
            Repositories
          </Link>
          <Link to="/scans" className={buttonVariants({ variant: "outline" })}>
            Scan Jobs
          </Link>
          {isOrgAdmin && (
            <Link to="/source-control/connect" className={buttonVariants()}>
              Connect GitHub
            </Link>
          )}
        </div>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {loading && <p className="text-sm text-muted-foreground">Loading source control summary...</p>}

      {overview && (
        <>
          <div className="grid gap-4 md:grid-cols-4">
            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <PlugZap className="h-4 w-4 text-primary" />
                  Installations
                </CardTitle>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold">{overview.activeInstallations}</p>
                <p className="mt-1 text-xs text-muted-foreground">
                  Active of {overview.totalInstallations} total connections
                </p>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <FolderGit2 className="h-4 w-4 text-primary" />
                  Connected Repos
                </CardTitle>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold">{overview.connectedRepositories}</p>
                <p className="mt-1 text-xs text-muted-foreground">
                  {overview.totalRepositories} total · {overview.sampleRepositories} sample fixtures
                </p>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <Play className="h-4 w-4 text-primary" />
                  Active Scan Jobs
                </CardTitle>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold">{overview.activeScanJobs}</p>
                <p className="mt-1 text-xs text-muted-foreground">Queued or preparing via Pub/Sub</p>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <ShieldCheck className="h-4 w-4 text-primary" />
                  Providers Enabled
                </CardTitle>
              </CardHeader>
              <CardContent className="flex flex-wrap gap-2">
                <Badge>GITHUB</Badge>
                {overview.sampleConnectorEnabled && <Badge variant="secondary">SAMPLE (Local/CI)</Badge>}
              </CardContent>
            </Card>
          </div>

          <div className="grid gap-6 lg:grid-cols-2">
            <Card>
              <CardHeader>
                <CardTitle className="flex items-center justify-between text-base">
                  <span>Connected Installations</span>
                  <Link to="/source-control/installations" className="text-xs text-primary underline">
                    Manage
                  </Link>
                </CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {overview.installations.length === 0 ? (
                  <p className="text-sm text-muted-foreground">
                    No source-control installations connected yet.{" "}
                    {isOrgAdmin ? (
                      <Link to="/source-control/connect" className="text-primary underline">
                        Connect GitHub App or Sample Connector
                      </Link>
                    ) : (
                      "Ask an ORG_ADMIN to connect a GitHub App installation."
                    )}
                  </p>
                ) : (
                  overview.installations.map((inst) => (
                    <div
                      key={inst.id}
                      className="flex items-center justify-between rounded-md border border-border p-3"
                    >
                      <div>
                        <div className="flex items-center gap-1.5 font-medium text-foreground">
                          <span>{inst.accountLogin}</span>
                          {inst.provider === "SAMPLE" && (
                            <Badge variant="secondary" className="text-[10px]">
                              SAMPLE
                            </Badge>
                          )}
                        </div>
                        <p className="text-xs text-muted-foreground">
                          {inst.provider} · ID #{inst.externalInstallationId} · {inst.repositorySelection}
                        </p>
                      </div>
                      <Badge variant={inst.installationStatus === "ACTIVE" ? "default" : "outline"}>
                        {inst.installationStatus}
                      </Badge>
                    </div>
                  ))
                )}
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center justify-between text-base">
                  <span className="flex items-center gap-2">
                    <RefreshCw className="h-4 w-4 text-primary" />
                    Recent Repository Activity
                  </span>
                  <Link to="/repositories" className="text-xs text-primary underline">
                    View all
                  </Link>
                </CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {overview.recentSynchronizations.length === 0 ? (
                  <p className="text-sm text-muted-foreground">
                    No repositories discovered yet. Connect an installation and select repositories to synchronize.
                  </p>
                ) : (
                  overview.recentSynchronizations.map((repo) => (
                    <Link
                      key={repo.id}
                      to={`/repositories/${repo.id}`}
                      className="flex items-center justify-between rounded-md border border-border p-3 transition-colors hover:bg-secondary/40"
                    >
                      <div>
                        <div className="flex items-center gap-2 font-medium text-foreground">
                          <span>{repo.fullName}</span>
                          {repo.sample && (
                            <Badge variant="secondary" className="text-[10px]">
                              SAMPLE DATA
                            </Badge>
                          )}
                        </div>
                        <p className="flex items-center gap-2 text-xs text-muted-foreground">
                          <GitBranch className="h-3 w-3" /> {repo.defaultBranch} · {repo.visibility}
                        </p>
                      </div>
                      <div className="flex items-center gap-2">
                        <Badge variant="outline">{repo.connectionStatus}</Badge>
                        <ArrowRight className="h-4 w-4 text-muted-foreground" />
                      </div>
                    </Link>
                  ))
                )}
              </CardContent>
            </Card>
          </div>

          <Card>
            <CardHeader>
              <CardTitle className="flex items-center justify-between text-base">
                <span>Recent Scan Jobs (Stage 4 Preparation)</span>
                <Link to="/scans" className="text-xs text-primary underline">
                  Open Scan Jobs
                </Link>
              </CardTitle>
            </CardHeader>
            <CardContent className="space-y-2">
              {overview.recentScanJobs.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No scan jobs requested yet. Open a connected repository or Scan Jobs to initiate a FULL or INCREMENTAL scan.
                </p>
              ) : (
                overview.recentScanJobs.map((job) => (
                  <div
                    key={job.id}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-sm"
                  >
                    <div>
                      <p className="font-medium text-foreground">
                        {job.scanType} scan on <code>{job.branch}</code>
                      </p>
                      <p className="text-xs text-muted-foreground">
                        Commit <code>{job.requestedCommitSha.slice(0, 10)}</code> · Requested by {job.requestedBy}
                      </p>
                    </div>
                    <Badge variant={job.status === "COMPLETED" ? "default" : "secondary"}>{job.status}</Badge>
                  </div>
                ))
              )}
            </CardContent>
          </Card>
        </>
      )}
    </div>
  );
}