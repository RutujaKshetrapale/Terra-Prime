import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, CheckCircle2, FileUp, GitBranch, Layers, Trash2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import {
  deleteApi,
  getApi,
  listApiVersions,
  listVersionEndpoints,
  updateApi,
  uploadApiVersionFile,
  uploadApiVersionJson,
} from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type {
  ApiEndpointRecord,
  ApiLifecycleStatus,
  ApiRecord,
  ApiVersionRecord,
} from "@/types/registry";

const NEXT_LIFECYCLE_OPTIONS: Record<ApiLifecycleStatus, ApiLifecycleStatus[]> = {
  DRAFT: ["ACTIVE", "RETIRED"],
  ACTIVE: ["DEPRECATED", "SUNSET", "RETIRED"],
  DEPRECATED: ["ACTIVE", "SUNSET", "RETIRED"],
  SUNSET: ["DEPRECATED", "RETIRED"],
  RETIRED: [],
};

function detectPreviewVersion(text: string): string | null {
  const match = text.match(/["']?openapi["']?\s*:\s*["']?([0-9]+\.[0-9]+\.[0-9]+)["']?/i);
  return match ? match[1] : null;
}

export function ApiDetailPage() {
  const { apiId } = useParams<{ apiId: string }>();
  const navigate = useNavigate();
  const { user, activeTenant } = useAuth();

  const [api, setApi] = useState<ApiRecord | null>(null);
  const [versions, setVersions] = useState<ApiVersionRecord[]>([]);
  const [endpoints, setEndpoints] = useState<ApiEndpointRecord[]>([]);
  const [endpointMethod, setEndpointMethod] = useState("");
  const [endpointSearch, setEndpointSearch] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [validationErrors, setValidationErrors] = useState<Record<string, string>>({});
  const [uploadSuccess, setUploadSuccess] = useState<ApiVersionRecord | null>(null);

  const [versionLabel, setVersionLabel] = useState("");
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [specText, setSpecText] = useState("");
  const [detectedOpenApi, setDetectedOpenApi] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;
  const canUpload =
    isOrgAdmin || (user?.roles.includes("ENGINEER") ?? false);
  const canEditLifecycle =
    isOrgAdmin || (user?.roles.includes("ENGINEER") && api?.ownerUserId === user?.userId);

  const loadApiData = useCallback(async () => {
    if (!activeTenant || !apiId) return;
    setLoading(true);
    setError(null);
    try {
      const [apiDetail, verPage] = await Promise.all([
        getApi(activeTenant.id, apiId),
        listApiVersions(activeTenant.id, apiId, 0, 30),
      ]);
      setApi(apiDetail);
      setVersions(verPage.items);

      if (apiDetail.latestVersionId) {
        const epPage = await listVersionEndpoints(
          activeTenant.id,
          apiDetail.id,
          apiDetail.latestVersionId,
          { search: endpointSearch || undefined, method: endpointMethod || undefined, size: 100 }
        );
        setEndpoints(epPage.items);
      } else {
        setEndpoints([]);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load API details");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, apiId, endpointMethod, endpointSearch]);

  useEffect(() => {
    void loadApiData();
  }, [loadApiData]);

  function handleFileChange(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0] ?? null;
    setSelectedFile(file);
    setValidationErrors({});
    if (file) {
      void file.text().then((content) => {
        setSpecText(content);
        setDetectedOpenApi(detectPreviewVersion(content));
      });
    }
  }

  async function handleUploadVersion(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant || !api) return;
    setError(null);
    setValidationErrors({});
    setUploadSuccess(null);
    setUploading(true);
    try {
      const created = selectedFile
        ? await uploadApiVersionFile(activeTenant.id, api.id, versionLabel, selectedFile)
        : await uploadApiVersionJson(activeTenant.id, api.id, versionLabel, specText);
      setUploadSuccess(created);
      setVersionLabel("");
      setSelectedFile(null);
      setSpecText("");
      setDetectedOpenApi(null);
      await loadApiData();
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
        if (err.problem.errors) {
          setValidationErrors(err.problem.errors);
        }
      } else {
        setError("OpenAPI upload failed");
      }
    } finally {
      setUploading(false);
    }
  }

  async function handleLifecycleTransition(targetStatus: ApiLifecycleStatus) {
    if (!activeTenant || !api) return;
    if (
      ["DEPRECATED", "SUNSET", "RETIRED"].includes(targetStatus) &&
      !window.confirm(`Transition API "${api.name}" from ${api.lifecycleStatus} to ${targetStatus}?`)
    ) {
      return;
    }
    setError(null);
    try {
      const updated = await updateApi(activeTenant.id, api.id, {
        lifecycleStatus: targetStatus,
        version: api.version,
      });
      setApi(updated);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to update lifecycle");
    }
  }

  async function handleDeleteApi() {
    if (!activeTenant || !api) return;
    if (!window.confirm(`Delete API "${api.name}"?`)) return;
    setError(null);
    try {
      await deleteApi(activeTenant.id, api.id, api.version);
      navigate("/apis");
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to delete API");
    }
  }

  if (loading && !api) {
    return <p className="text-sm text-muted-foreground">Loading API details...</p>;
  }

  if (!api) {
    return (
      <div className="space-y-4">
        <Link to="/apis" className="inline-flex items-center gap-1 text-sm text-primary underline">
          <ArrowLeft className="h-4 w-4" /> Back to API Inventory
        </Link>
        {error && (
          <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
            {error}
          </div>
        )}
      </div>
    );
  }

  const transitions = NEXT_LIFECYCLE_OPTIONS[api.lifecycleStatus] ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <Link to="/apis" className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
            <ArrowLeft className="h-3.5 w-3.5" /> API Inventory
          </Link>
          <div className="mt-1 flex flex-wrap items-center gap-2.5">
            <Layers className="h-5 w-5 text-primary" />
            <h2 className="text-2xl font-semibold tracking-tight">{api.name}</h2>
            <Badge>{api.lifecycleStatus}</Badge>
            <Badge variant="outline">{api.apiType}</Badge>
            {api.latestVersionLabel && <Badge variant="secondary">Latest: v{api.latestVersionLabel}</Badge>}
          </div>
          <p className="mt-1 text-xs text-muted-foreground">
            Service: <Link to={`/services/${api.serviceId}`} className="underline">{api.serviceName}</Link> ·
            Slug: <code>{api.slug}</code> · Owner: {api.ownerContact || api.ownerUserId}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {canEditLifecycle &&
            transitions
              .filter((st) => isOrgAdmin || st !== "RETIRED")
              .map((target) => (
                <Button
                  key={target}
                  size="sm"
                  variant={target === "RETIRED" || target === "SUNSET" ? "outline" : "secondary"}
                  onClick={() => void handleLifecycleTransition(target)}
                >
                  Move to {target}
                </Button>
              ))}
          {isOrgAdmin && (
            <Button size="sm" variant="destructive" onClick={() => void handleDeleteApi()}>
              <Trash2 className="mr-1.5 h-3.5 w-3.5" /> Delete API
            </Button>
          )}
        </div>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          <p className="font-medium">{error}</p>
          {Object.keys(validationErrors).length > 0 && (
            <ul className="mt-2 list-disc pl-5 text-xs">
              {Object.entries(validationErrors).map(([field, msg]) => (
                <li key={field}>
                  <code>{field}</code>: {msg}
                </li>
              ))}
            </ul>
          )}
        </div>
      )}

      {uploadSuccess && (
        <div className="rounded-md border border-emerald-500/40 bg-emerald-500/10 p-3 text-sm text-emerald-300">
          <div className="flex items-center gap-2 font-medium">
            <CheckCircle2 className="h-4 w-4" />
            Published immutable version v{uploadSuccess.versionLabel}
          </div>
          <p className="mt-1 text-xs">
            Normalized OAS {uploadSuccess.sourceOpenApiVersion} → Canonical {uploadSuccess.canonicalOpenApiVersion} ·{" "}
            {uploadSuccess.endpointCount} endpoints extracted · SHA-256:{" "}
            <code>{uploadSuccess.contentHash.slice(0, 16)}...</code>
          </p>
        </div>
      )}

      {canUpload && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <FileUp className="h-4 w-4 text-primary" />
              Upload OpenAPI 3.0 / 3.1 Specification
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleUploadVersion} className="space-y-3">
              <div className="grid gap-3 md:grid-cols-3">
                <div>
                  <label htmlFor="version-label" className="mb-1 block text-xs text-muted-foreground">
                    Confirm Version Label
                  </label>
                  <input
                    id="version-label"
                    value={versionLabel}
                    onChange={(e) => setVersionLabel(e.target.value)}
                    placeholder="1.0.0"
                    required
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  />
                </div>
                <div className="md:col-span-2">
                  <label htmlFor="openapi-file" className="mb-1 block text-xs text-muted-foreground">
                    OpenAPI YAML or JSON File
                  </label>
                  <input
                    id="openapi-file"
                    type="file"
                    accept=".yaml,.yml,.json,application/json,application/yaml"
                    onChange={handleFileChange}
                    className="w-full rounded-md border border-border bg-background px-3 py-1 text-sm text-foreground"
                  />
                  {(selectedFile || detectedOpenApi) && (
                    <p className="mt-1 text-xs text-muted-foreground">
                      {selectedFile ? `${selectedFile.name} (${selectedFile.size} bytes)` : "Inline spec"}{" "}
                      {detectedOpenApi ? `· Detected OpenAPI ${detectedOpenApi}` : ""}
                    </p>
                  )}
                </div>
              </div>

              <div>
                <label htmlFor="openapi-text" className="mb-1 block text-xs text-muted-foreground">
                  Or Paste OpenAPI YAML / JSON Directly
                </label>
                <textarea
                  id="openapi-text"
                  rows={6}
                  value={specText}
                  onChange={(e) => {
                    setSpecText(e.target.value);
                    setSelectedFile(null);
                    setDetectedOpenApi(detectPreviewVersion(e.target.value));
                  }}
                  placeholder="openapi: 3.1.0&#10;info:&#10;  title: Payments API&#10;  version: 1.0.0"
                  className="w-full rounded-md border border-border bg-background p-2.5 font-mono text-xs text-foreground"
                />
              </div>

              <Button type="submit" disabled={uploading || (!selectedFile && !specText.trim())}>
                {uploading ? "Validating & Normalizing to 3.1 IR..." : "Validate & Save Version"}
              </Button>
            </form>
          </CardContent>
        </Card>
      )}

      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <GitBranch className="h-4 w-4 text-primary" />
              Immutable Version History ({versions.length})
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-2">
            {versions.length === 0 ? (
              <p className="text-sm text-muted-foreground">No specification versions uploaded yet.</p>
            ) : (
              versions.map((ver) => (
                <Link
                  key={ver.id}
                  to={`/apis/${api.id}/versions/${ver.id}`}
                  className="flex items-center justify-between rounded-md border border-border p-3 hover:bg-secondary/40"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-medium text-foreground">v{ver.versionLabel}</span>
                      {ver.latest && <Badge>LATEST</Badge>}
                      <Badge variant="outline">{ver.sourceFormat}</Badge>
                    </div>
                    <p className="mt-1 text-xs text-muted-foreground">
                      OAS {ver.sourceOpenApiVersion} → {ver.canonicalOpenApiVersion} · {ver.endpointCount} endpoints ·{" "}
                      <code>{ver.contentHash.slice(0, 12)}</code>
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

        <Card>
          <CardHeader>
            <CardTitle className="text-base">
              Endpoint Explorer {api.latestVersionLabel ? `(v${api.latestVersionLabel})` : ""}
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            <div className="flex gap-2">
              <input
                value={endpointSearch}
                onChange={(e) => setEndpointSearch(e.target.value)}
                placeholder="Filter endpoints by path or operationId..."
                className="flex-1 rounded-md border border-border bg-background px-3 py-1 text-xs text-foreground"
              />
              <select
                aria-label="Filter HTTP method"
                value={endpointMethod}
                onChange={(e) => setEndpointMethod(e.target.value)}
                className="rounded-md border border-border bg-background px-2 py-1 text-xs text-foreground"
              >
                <option value="">All Methods</option>
                <option value="GET">GET</option>
                <option value="POST">POST</option>
                <option value="PUT">PUT</option>
                <option value="PATCH">PATCH</option>
                <option value="DELETE">DELETE</option>
              </select>
            </div>
            {endpoints.length === 0 ? (
              <p className="text-sm text-muted-foreground">
                {api.latestVersionId
                  ? "No endpoints match the current filter."
                  : "Upload an OpenAPI specification to extract endpoints."}
              </p>
            ) : (
              <div className="space-y-2 max-h-96 overflow-y-auto">
                {endpoints.map((ep) => (
                  <div key={ep.id} className="rounded-md border border-border p-2.5 text-xs">
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        <Badge variant="outline">{ep.httpMethod}</Badge>
                        <code className="font-semibold text-foreground">{ep.path}</code>
                      </div>
                      {ep.deprecated && <Badge variant="destructive">DEPRECATED</Badge>}
                    </div>
                    <p className="mt-1 text-muted-foreground">
                      {ep.operationId ? `op: ${ep.operationId}` : ""} {ep.summary ? `· ${ep.summary}` : ""}
                    </p>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
