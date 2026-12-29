import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, ArrowRight, Boxes, Trash2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import { deleteService, getService, listApis, updateService } from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { ApiRecord, ServiceLifecycleStatus, ServiceRecord } from "@/types/registry";

export function ServiceDetailPage() {
  const { serviceId } = useParams<{ serviceId: string }>();
  const navigate = useNavigate();
  const { user, activeTenant } = useAuth();
  const [service, setService] = useState<ServiceRecord | null>(null);
  const [apis, setApis] = useState<ApiRecord[]>([]);
  const [lifecycleStatus, setLifecycleStatus] = useState<ServiceLifecycleStatus>("ACTIVE");
  const [ownerContact, setOwnerContact] = useState("");
  const [description, setDescription] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const isOrgAdmin = user?.roles.includes("ORG_ADMIN") ?? false;
  const canMutate =
    isOrgAdmin || (user?.roles.includes("ENGINEER") && service?.ownerUserId === user?.userId);

  const loadData = useCallback(async () => {
    if (!activeTenant || !serviceId) return;
    setLoading(true);
    setError(null);
    try {
      const [svc, apiPage] = await Promise.all([
        getService(activeTenant.id, serviceId),
        listApis(activeTenant.id, { serviceId, size: 50 }),
      ]);
      setService(svc);
      setLifecycleStatus(svc.lifecycleStatus);
      setOwnerContact(svc.ownerContact ?? "");
      setDescription(svc.description ?? "");
      setApis(apiPage.items);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load service details");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, serviceId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  async function handleSave(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant || !service) return;
    setError(null);
    setNotice(null);
    try {
      const updated = await updateService(activeTenant.id, service.id, {
        description,
        ownerContact,
        lifecycleStatus,
        version: service.version,
      });
      setService(updated);
      setNotice("Service metadata updated.");
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to update service");
    }
  }

  async function handleDelete() {
    if (!activeTenant || !service) return;
    if (!window.confirm(`Delete service "${service.name}"? This cannot be undone.`)) return;
    setError(null);
    try {
      await deleteService(activeTenant.id, service.id, service.version);
      navigate("/services");
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to delete service");
    }
  }

  if (loading) {
    return <p className="text-sm text-muted-foreground">Loading service...</p>;
  }

  if (!service) {
    return (
      <div className="space-y-4">
        <Link to="/services" className="inline-flex items-center gap-1 text-sm text-primary underline">
          <ArrowLeft className="h-4 w-4" /> Back to Services
        </Link>
        {error && (
          <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
            {error}
          </div>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <Link to="/services" className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
            <ArrowLeft className="h-3.5 w-3.5" /> Services
          </Link>
          <div className="mt-1 flex items-center gap-3">
            <Boxes className="h-5 w-5 text-primary" />
            <h2 className="text-2xl font-semibold tracking-tight">{service.name}</h2>
            <Badge>{service.lifecycleStatus}</Badge>
            <Badge variant="outline">{service.criticalityTier}</Badge>
          </div>
          <p className="text-xs text-muted-foreground">
            Slug: <code>{service.slug}</code> · Owner: {service.ownerContact || service.ownerUserId} · Optimistic version: {service.version}
          </p>
        </div>

        <div className="flex gap-2">
          <Link to={`/apis?serviceId=${service.id}`} className={buttonVariants({ variant: "outline" })}>
            Register API under Service
          </Link>
          {isOrgAdmin && (
            <Button variant="destructive" size="sm" onClick={() => void handleDelete()}>
              <Trash2 className="mr-1.5 h-3.5 w-3.5" />
              Delete Service
            </Button>
          )}
        </div>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}
      {notice && (
        <div className="rounded-md border border-emerald-500/40 bg-emerald-500/10 p-3 text-sm text-emerald-300">
          {notice}
        </div>
      )}

      {canMutate && (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Update Service Metadata & Lifecycle</CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleSave} className="grid gap-3 md:grid-cols-3">
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Owner Contact</label>
                <input
                  value={ownerContact}
                  onChange={(e) => setOwnerContact(e.target.value)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label className="mb-1 block text-xs text-muted-foreground">Lifecycle Status</label>
                <select
                  value={lifecycleStatus}
                  onChange={(e) => setLifecycleStatus(e.target.value as ServiceLifecycleStatus)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                >
                  <option value="PROVISIONING">PROVISIONING</option>
                  <option value="ACTIVE">ACTIVE</option>
                  <option value="DEPRECATED">DEPRECATED</option>
                  <option value="RETIRED">RETIRED</option>
                </select>
              </div>
              <div className="flex items-end">
                <Button type="submit">Save Changes</Button>
              </div>
              <div className="md:col-span-3">
                <label className="mb-1 block text-xs text-muted-foreground">Description</label>
                <input
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
            </form>
          </CardContent>
        </Card>
      )}

      <Card>
        <CardHeader>
          <CardTitle className="text-base">APIs Owned by {service.name} ({apis.length})</CardTitle>
        </CardHeader>
        <CardContent className="space-y-2">
          {apis.length === 0 ? (
            <p className="text-sm text-muted-foreground">No APIs registered for this service yet.</p>
          ) : (
            apis.map((api) => (
              <Link
                key={api.id}
                to={`/apis/${api.id}`}
                className="flex items-center justify-between rounded-md border border-border p-3 hover:bg-secondary/40"
              >
                <div>
                  <p className="font-medium text-foreground">{api.name}</p>
                  <p className="text-xs text-muted-foreground">
                    <code>{api.slug}</code> · {api.apiType}
                    {api.latestVersionLabel ? ` · Latest: ${api.latestVersionLabel}` : " · No versions uploaded"}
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
    </div>
  );
}
