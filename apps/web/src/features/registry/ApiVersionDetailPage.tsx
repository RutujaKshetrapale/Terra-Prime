import { useEffect, useState } from "react";
import { Link, useParams } from "react-router-dom";
import { ArrowLeft, FileCode2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import { getApiSpecification, getApiVersion, listVersionEndpoints } from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { ApiEndpointRecord, ApiSpecificationResponse, ApiVersionRecord } from "@/types/registry";

export function ApiVersionDetailPage() {
  const { apiId, versionId } = useParams<{ apiId: string; versionId: string }>();
  const { activeTenant } = useAuth();

  const [versionMeta, setVersionMeta] = useState<ApiVersionRecord | null>(null);
  const [spec, setSpec] = useState<ApiSpecificationResponse | null>(null);
  const [endpoints, setEndpoints] = useState<ApiEndpointRecord[]>([]);
  const [viewMode, setViewMode] = useState<"canonical" | "source">("canonical");
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (!activeTenant || !apiId || !versionId) return;
    let cancelled = false;
    setLoading(true);
    setError(null);
    void Promise.all([
      getApiVersion(activeTenant.id, apiId, versionId),
      getApiSpecification(activeTenant.id, apiId, versionId, true),
      listVersionEndpoints(activeTenant.id, apiId, versionId, { size: 100 }),
    ])
      .then(([ver, specRes, epPage]) => {
        if (!cancelled) {
          setVersionMeta(ver);
          setSpec(specRes);
          setEndpoints(epPage.items);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setError(err instanceof ApiError ? err.message : "Failed to load API version details");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [activeTenant, apiId, versionId]);

  if (loading) {
    return <p className="text-sm text-muted-foreground">Loading version specification...</p>;
  }

  if (!versionMeta || !spec) {
    return (
      <div className="space-y-4">
        <Link to={`/apis/${apiId}`} className="inline-flex items-center gap-1 text-sm text-primary underline">
          <ArrowLeft className="h-4 w-4" /> Back to API
        </Link>
        {error && (
          <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
            {error}
          </div>
        )}
      </div>
    );
  }

  let formattedCanonical = spec.canonicalSpecification;
  try {
    formattedCanonical = JSON.stringify(JSON.parse(spec.canonicalSpecification), null, 2);
  } catch {
    // Keep raw text if parse fails
  }

  return (
    <div className="space-y-6">
      <div>
        <Link to={`/apis/${apiId}`} className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
          <ArrowLeft className="h-3.5 w-3.5" /> API Detail
        </Link>
        <div className="mt-1 flex flex-wrap items-center gap-2.5">
          <FileCode2 className="h-5 w-5 text-primary" />
          <h2 className="text-2xl font-semibold tracking-tight">Version v{versionMeta.versionLabel}</h2>
          {versionMeta.latest && <Badge>LATEST</Badge>}
          <Badge variant={versionMeta.validationStatus === "VALID" ? "default" : "secondary"}>
            {versionMeta.validationStatus}
          </Badge>
        </div>
        <p className="mt-1 text-xs text-muted-foreground">
          Source OAS {versionMeta.sourceOpenApiVersion} ({versionMeta.sourceFormat}) → Canonical OpenAPI{" "}
          {versionMeta.canonicalOpenApiVersion} · Content SHA-256: <code>{versionMeta.contentHash}</code>
        </p>
      </div>

      {versionMeta.validationWarnings.length > 0 && (
        <div className="rounded-md border border-amber-500/40 bg-amber-500/10 p-3 text-xs text-amber-200">
          <p className="font-medium">Normalization Warnings</p>
          <ul className="mt-1 list-disc pl-5">
            {versionMeta.validationWarnings.map((w) => (
              <li key={w}>{w}</li>
            ))}
          </ul>
        </div>
      )}

      <Card>
        <CardHeader className="flex flex-row items-center justify-between space-y-0">
          <CardTitle className="text-base">Extracted Endpoints ({endpoints.length})</CardTitle>
        </CardHeader>
        <CardContent className="space-y-2">
          {endpoints.map((ep) => (
            <div key={ep.id} className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-2.5 text-xs">
              <div className="flex items-center gap-2">
                <Badge variant="outline">{ep.httpMethod}</Badge>
                <code className="font-semibold text-foreground">{ep.path}</code>
                {ep.operationId && <span className="text-muted-foreground">({ep.operationId})</span>}
              </div>
              <div className="flex items-center gap-1.5">
                {ep.tags.map((tag) => (
                  <Badge key={tag} variant="secondary">
                    {tag}
                  </Badge>
                ))}
                {ep.deprecated && <Badge variant="destructive">DEPRECATED</Badge>}
              </div>
            </div>
          ))}
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-wrap flex-row items-center justify-between gap-2 space-y-0">
          <CardTitle className="text-base">Immutable Specification Document</CardTitle>
          <div className="flex gap-2">
            <Button
              size="sm"
              variant={viewMode === "canonical" ? "default" : "outline"}
              onClick={() => setViewMode("canonical")}
            >
              Canonical OpenAPI 3.1 IR
            </Button>
            {spec.sourceSpecification && (
              <Button
                size="sm"
                variant={viewMode === "source" ? "default" : "outline"}
                onClick={() => setViewMode("source")}
              >
                Original Source ({spec.sourceFormat})
              </Button>
            )}
          </div>
        </CardHeader>
        <CardContent>
          <pre className="max-h-[480px] overflow-auto rounded-md border border-border bg-secondary/40 p-4 font-mono text-xs text-foreground">
            {viewMode === "canonical" ? formattedCanonical : spec.sourceSpecification}
          </pre>
        </CardContent>
      </Card>
    </div>
  );
}
