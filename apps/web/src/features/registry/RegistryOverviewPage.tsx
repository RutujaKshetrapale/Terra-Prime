import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { Boxes, FileCode2, GitBranch, Layers, ArrowRight } from "lucide-react";
import { ApiError } from "@/lib/api";
import { getRegistryOverview } from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { RegistryOverviewResponse } from "@/types/registry";

export function RegistryOverviewPage() {
  const { activeTenant } = useAuth();
  const [overview, setOverview] = useState<RegistryOverviewResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!activeTenant) {
      setOverview(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    void getRegistryOverview(activeTenant.id)
      .then((res) => {
        if (!cancelled) setOverview(res);
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err instanceof ApiError ? err.message : "Failed to load API Registry overview");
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
          Select or create an active tenant workspace to browse the API Registry.
        </CardContent>
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="text-2xl font-semibold tracking-tight">API Registry Overview</h2>
          <p className="text-sm text-muted-foreground">
            Centralized service catalog, canonical OpenAPI 3.1 specifications, and version lineage for{" "}
            <span className="text-foreground">{activeTenant.name}</span>.
          </p>
        </div>
        <div className="flex gap-2">
          <Link to="/services" className={buttonVariants({ variant: "outline" })}>
            Manage Services
          </Link>
          <Link to="/apis" className={buttonVariants()}>
            Browse APIs
          </Link>
        </div>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {loading && <p className="text-sm text-muted-foreground">Loading registry inventory...</p>}

      {overview && (
        <>
          <div className="grid gap-4 md:grid-cols-3">
            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <Boxes className="h-4 w-4 text-primary" />
                  Registered Services
                </CardTitle>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold">{overview.totalServices}</p>
                <p className="mt-1 text-xs text-muted-foreground">Logical microservices & domain owners</p>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <Layers className="h-4 w-4 text-primary" />
                  Registered APIs
                </CardTitle>
              </CardHeader>
              <CardContent>
                <p className="text-3xl font-bold">{overview.totalApis}</p>
                <p className="mt-1 text-xs text-muted-foreground">Governed REST contracts in tenant</p>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <GitBranch className="h-4 w-4 text-primary" />
                  Lifecycle Distribution
                </CardTitle>
              </CardHeader>
              <CardContent className="flex flex-wrap gap-2">
                {Object.entries(overview.lifecycleDistribution).map(([status, count]) => (
                  <Badge key={status} variant={count > 0 ? "default" : "secondary"}>
                    {status}: {count}
                  </Badge>
                ))}
              </CardContent>
            </Card>
          </div>

          <div className="grid gap-6 lg:grid-cols-2">
            <Card>
              <CardHeader>
                <CardTitle className="text-base">Recently Updated APIs</CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {overview.recentlyUpdatedApis.length === 0 ? (
                  <div className="text-sm text-muted-foreground">
                    No APIs registered yet.{" "}
                    <Link to="/apis" className="text-primary underline">
                      Register your first API
                    </Link>
                    .
                  </div>
                ) : (
                  overview.recentlyUpdatedApis.map((api) => (
                    <Link
                      key={api.id}
                      to={`/apis/${api.id}`}
                      className="flex items-center justify-between rounded-md border border-border p-3 transition-colors hover:bg-secondary/40"
                    >
                      <div>
                        <p className="font-medium text-foreground">{api.name}</p>
                        <p className="text-xs text-muted-foreground">
                          {api.serviceName} · <code>{api.slug}</code>
                          {api.latestVersionLabel ? ` · v${api.latestVersionLabel}` : ""}
                        </p>
                      </div>
                      <div className="flex items-center gap-2">
                        <Badge variant="outline">{api.lifecycleStatus}</Badge>
                        <ArrowRight className="h-4 w-4 text-muted-foreground" />
                      </div>
                    </Link>
                  ))
                )}
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                  <FileCode2 className="h-4 w-4 text-primary" />
                  Recent Specification Uploads
                </CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                {overview.recentSpecificationUploads.length === 0 ? (
                  <p className="text-sm text-muted-foreground">
                    No OpenAPI specifications uploaded yet. Open any API detail view to upload YAML or JSON specs.
                  </p>
                ) : (
                  overview.recentSpecificationUploads.map((ver) => (
                    <Link
                      key={ver.id}
                      to={`/apis/${ver.apiId}/versions/${ver.id}`}
                      className="flex items-center justify-between rounded-md border border-border p-3 transition-colors hover:bg-secondary/40"
                    >
                      <div>
                        <p className="font-medium text-foreground">
                          Version {ver.versionLabel} ({ver.sourceFormat})
                        </p>
                        <p className="text-xs text-muted-foreground">
                          OAS {ver.sourceOpenApiVersion} → {ver.canonicalOpenApiVersion} · {ver.endpointCount} endpoints
                        </p>
                      </div>
                      <Badge variant={ver.validationStatus === "VALID" ? "default" : "secondary"}>
                        {ver.validationStatus}
                      </Badge>
                    </Link>
                  ))
                )}
              </CardContent>
            </Card>
          </div>
        </>
      )}
    </div>
  );
}
