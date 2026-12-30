import { useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { CheckCircle2, ExternalLink, FlaskConical, Github, ShieldAlert } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  completeGitHubCallback,
  connectInstallation,
  createGitHubInstallSession,
} from "@/lib/sourceControlApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { GitHubInstallationRecord, GitHubInstallSessionResponse } from "@/types/sourceControl";

export function ConnectGitHubPage() {
  const { user, activeTenant } = useAuth();
  const [searchParams] = useSearchParams();

  const [apiBaseUrl, setApiBaseUrl] = useState("");
  const [webBaseUrl, setWebBaseUrl] = useState("");
  const [manualInstallationId, setManualInstallationId] = useState("");
  const [session, setSession] = useState<GitHubInstallSessionResponse | null>(null);
  const [connected, setConnected] = useState<GitHubInstallationRecord | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;

  const cbInstallationId = searchParams.get("installation_id");
  const cbSetupAction = searchParams.get("setup_action");
  const cbState = searchParams.get("state");

  useEffect(() => {
    if (!activeTenant || !isOrgAdmin || !cbInstallationId || !cbState) {
      return;
    }
    const parsedId = Number(cbInstallationId);
    if (!Number.isFinite(parsedId) || parsedId <= 0) {
      setError("Invalid GitHub installation_id received in callback.");
      return;
    }
    setLoading(true);
    setError(null);
    void completeGitHubCallback(activeTenant.id, {
      installationId: parsedId,
      setupAction: cbSetupAction ?? undefined,
      state: cbState,
      autoConnectRepositories: true,
    })
      .then((res) => setConnected(res))
      .catch((err) => setError(err instanceof ApiError ? err.message : "GitHub callback verification failed"))
      .finally(() => setLoading(false));
  }, [activeTenant, isOrgAdmin, cbInstallationId, cbSetupAction, cbState]);

  async function handleStartGitHubInstall(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant) return;
    setError(null);
    setLoading(true);
    try {
      const res = await createGitHubInstallSession(activeTenant.id, {
        apiBaseUrl: apiBaseUrl || undefined,
        webBaseUrl: webBaseUrl || undefined,
      });
      setSession(res);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to initialize GitHub App install session");
    } finally {
      setLoading(false);
    }
  }

  async function handleManualGitHubConnect(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant) return;
    const parsed = Number(manualInstallationId);
    if (!Number.isFinite(parsed) || parsed <= 0) {
      setError("Installation ID must be a positive number.");
      return;
    }
    setError(null);
    setLoading(true);
    try {
      const res = await connectInstallation(activeTenant.id, {
        provider: "GITHUB",
        externalInstallationId: parsed,
        apiBaseUrl: apiBaseUrl || undefined,
        autoConnectRepositories: true,
      });
      setConnected(res);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to connect GitHub installation");
    } finally {
      setLoading(false);
    }
  }

  async function handleConnectSample() {
    if (!activeTenant) return;
    setError(null);
    setLoading(true);
    try {
      const res = await connectInstallation(activeTenant.id, {
        provider: "SAMPLE",
        autoConnectRepositories: true,
      });
      setConnected(res);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to connect Sample repository connector");
    } finally {
      setLoading(false);
    }
  }

  if (!activeTenant) {
    return (
      <Card>
        <CardContent className="p-6 text-sm text-muted-foreground">
          Select an active tenant workspace before connecting GitHub.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">Connect Source Control</h2>
          <p className="text-sm text-muted-foreground">
            Authorize the TERRA PRIME GitHub App using least-privilege permissions or enable the deterministic Sample Connector for local/CI validation.
          </p>
        </div>
        <Link to="/source-control/installations" className={buttonVariants({ variant: "outline" })}>
          Manage Installations
        </Link>
      </div>

      {!isOrgAdmin && (
        <div className="flex items-center gap-2 rounded-md border border-amber-500/40 bg-amber-500/10 p-3 text-sm text-amber-200">
          <ShieldAlert className="h-4 w-4 shrink-0" />
          <span>ORG_ADMIN role is required to connect or disconnect tenant source-control installations.</span>
        </div>
      )}

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {connected && (
        <Card className="border-emerald-500/40 bg-emerald-500/5">
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base text-emerald-300">
              <CheckCircle2 className="h-4 w-4" />
              Installation Connected: {connected.accountLogin}
            </CardTitle>
          </CardHeader>
          <CardContent className="flex flex-wrap items-center justify-between gap-4 text-sm">
            <div className="flex flex-wrap items-center gap-2 text-muted-foreground">
              <span>
                Provider: <span className="text-foreground">{connected.provider}</span> · External ID #
                {connected.externalInstallationId} · Status:
              </span>
              <Badge>{connected.installationStatus}</Badge>
            </div>
            <div className="flex gap-2">
              <Link to="/source-control/installations" className={buttonVariants({ variant: "outline" })}>
                Select Repositories
              </Link>
              <Link to="/repositories" className={buttonVariants()}>
                Browse Inventory
              </Link>
            </div>
          </CardContent>
        </Card>
      )}

      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <Github className="h-4 w-4 text-primary" />
              GitHub App Installation (GitHub.com / GHEC / Cloud GHES)
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-4 text-sm">
            <div className="rounded-md border border-border bg-secondary/30 p-3">
              <p className="font-medium text-foreground">Least-Privilege App Permissions</p>
              <ul className="mt-2 list-disc space-y-1 pl-5 text-xs text-muted-foreground">
                <li>
                  <strong>Contents (Read-only):</strong> Fetch repository metadata, branches, and commits.
                </li>
                <li>
                  <strong>Metadata (Read-only):</strong> List installation repositories.
                </li>
                <li>
                  <strong>Pull Requests & Checks (Read & Write):</strong> Advisory PR checks and comments.
                </li>
                <li>
                  <strong>Authentication:</strong> RS256 App JWT exchanged for short-lived installation tokens (no PATs).
                </li>
              </ul>
            </div>

            <form onSubmit={handleStartGitHubInstall} className="space-y-3">
              <div className="grid gap-3 md:grid-cols-2">
                <div>
                  <label htmlFor="gh-api-url" className="mb-1 block text-xs text-muted-foreground">
                    GitHub API Base URL (optional, for GHEC/GHES)
                  </label>
                  <input
                    id="gh-api-url"
                    value={apiBaseUrl}
                    onChange={(e) => setApiBaseUrl(e.target.value)}
                    placeholder="https://api.github.com"
                    disabled={!isOrgAdmin}
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label htmlFor="gh-web-url" className="mb-1 block text-xs text-muted-foreground">
                    GitHub Web Base URL (optional)
                  </label>
                  <input
                    id="gh-web-url"
                    value={webBaseUrl}
                    onChange={(e) => setWebBaseUrl(e.target.value)}
                    placeholder="https://github.com"
                    disabled={!isOrgAdmin}
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                  />
                </div>
              </div>
              <Button type="submit" disabled={!isOrgAdmin || loading}>
                {loading ? "Preparing..." : "Initiate GitHub App Installation"}
              </Button>
            </form>

            {session && (
              <div className="space-y-2 rounded-md border border-primary/40 bg-primary/5 p-3 text-xs">
                <p className="font-medium text-foreground">Signed installation state generated</p>
                <p className="text-muted-foreground">
                  Callback URL: <code>{session.callbackUrl}</code> · Expires {new Date(session.expiresAt).toLocaleString()}
                </p>
                <a
                  href={session.installUrl}
                  target="_blank"
                  rel="noreferrer"
                  className={buttonVariants({ size: "sm" })}
                >
                  Continue to GitHub App Install <ExternalLink className="ml-1.5 h-3.5 w-3.5" />
                </a>
              </div>
            )}

            <form onSubmit={handleManualGitHubConnect} className="border-t border-border pt-4 space-y-2">
              <label htmlFor="manual-install-id" className="block text-xs font-medium text-muted-foreground">
                Or link an existing GitHub App Installation ID
              </label>
              <div className="flex gap-2">
                <input
                  id="manual-install-id"
                  type="number"
                  min={1}
                  value={manualInstallationId}
                  onChange={(e) => setManualInstallationId(e.target.value)}
                  placeholder="e.g. 12345678"
                  disabled={!isOrgAdmin}
                  className="flex-1 rounded-md border border-border bg-background px-3 py-1.5 text-sm"
                />
                <Button type="submit" variant="outline" disabled={!isOrgAdmin || loading}>
                  Link Installation
                </Button>
              </div>
            </form>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <FlaskConical className="h-4 w-4 text-primary" />
              Sample Repository Connector
              <Badge variant="secondary">SAMPLE DATA</Badge>
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-4 text-sm">
            <p className="text-muted-foreground">
              Exercises repository discovery, synchronization, and full/incremental scan job orchestration using committed deterministic fixtures without requiring live GitHub App credentials.
            </p>
            <div className="rounded-md border border-border bg-secondary/30 p-3 text-xs text-muted-foreground space-y-1">
              <p>Included deterministic sample repositories:</p>
              <p>• <code>terra-prime-samples/acme-payments-service</code> (Java / OpenAPI)</p>
              <p>• <code>terra-prime-samples/acme-billing-python</code> (Python / FastAPI)</p>
              <p>• <code>terra-prime-samples/acme-checkout-web-ts</code> (TypeScript / Restricted visibility)</p>
            </div>
            <Button
              type="button"
              variant="secondary"
              disabled={!isOrgAdmin || loading}
              onClick={() => void handleConnectSample()}
            >
              Connect Sample Repository Connector
            </Button>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}