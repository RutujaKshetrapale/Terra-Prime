import { useCallback, useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { ArrowRight, Layers, Plus, Search } from "lucide-react";
import { ApiError } from "@/lib/api";
import { createApi, listApis, listServices } from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { ApiRecord, ServiceRecord } from "@/types/registry";

export function ApisPage() {
  const { user, activeTenant } = useAuth();
  const [searchParams] = useSearchParams();
  const initialServiceId = searchParams.get("serviceId") || "";

  const [apis, setApis] = useState<ApiRecord[]>([]);
  const [services, setServices] = useState<ServiceRecord[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [serviceFilter, setServiceFilter] = useState(initialServiceId);
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [sortBy, setSortBy] = useState("updatedAt");
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [selectedServiceId, setSelectedServiceId] = useState(initialServiceId);
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [ownerContact, setOwnerContact] = useState("");
  const [description, setDescription] = useState("");
  const [submitting, setSubmitting] = useState(false);

  const canMutate =
    (user?.roles.includes("ORG_ADMIN") || user?.roles.includes("ENGINEER")) ?? false;

  const loadServices = useCallback(async () => {
    if (!activeTenant) return;
    try {
      const res = await listServices(activeTenant.id, { page: 0, size: 100 });
      setServices(res.items);
      if (!selectedServiceId && res.items.length > 0) {
        setSelectedServiceId(res.items[0].id);
      }
    } catch {
      // Errors surfaced when loading inventory
    }
  }, [activeTenant, selectedServiceId]);

  const fetchApis = useCallback(async () => {
    if (!activeTenant) return;
    setLoading(true);
    setError(null);
    try {
      const res = await listApis(activeTenant.id, {
        serviceId: serviceFilter || undefined,
        search: search || undefined,
        lifecycleStatus: statusFilter || undefined,
        sortBy,
        sortDir: sortBy === "name" ? "asc" : "desc",
        page,
        size: 15,
      });
      setApis(res.items);
      setTotalElements(res.totalElements);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load API inventory");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, serviceFilter, search, statusFilter, sortBy, page]);

  useEffect(() => {
    void loadServices();
  }, [loadServices]);

  useEffect(() => {
    void fetchApis();
  }, [fetchApis]);

  async function handleRegisterApi(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant || !selectedServiceId) return;
    setError(null);
    setSubmitting(true);
    try {
      await createApi(activeTenant.id, {
        serviceId: selectedServiceId,
        name,
        slug,
        description: description || undefined,
        ownerContact: ownerContact || undefined,
      });
      setName("");
      setSlug("");
      setDescription("");
      setOwnerContact("");
      await fetchApis();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to register API");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">API Inventory</h2>
        <p className="text-sm text-muted-foreground">
          Discover and govern APIs across services, inspect lifecycle state, and jump to canonical OpenAPI 3.1 specifications.
        </p>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      {canMutate && (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <Plus className="h-4 w-4 text-primary" />
              Register API
            </CardTitle>
          </CardHeader>
          <CardContent>
            {services.length === 0 ? (
              <p className="text-sm text-muted-foreground">
                Register a parent service first on the{" "}
                <Link to="/services" className="text-primary underline">
                  Services page
                </Link>{" "}
                before registering an API.
              </p>
            ) : (
              <form onSubmit={handleRegisterApi} className="grid gap-3 md:grid-cols-2 lg:grid-cols-5">
                <div>
                  <label htmlFor="api-service" className="mb-1 block text-xs text-muted-foreground">
                    Parent Service
                  </label>
                  <select
                    id="api-service"
                    value={selectedServiceId}
                    onChange={(e) => setSelectedServiceId(e.target.value)}
                    required
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  >
                    {services.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.name} ({s.slug})
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label htmlFor="api-name" className="mb-1 block text-xs text-muted-foreground">
                    API Name
                  </label>
                  <input
                    id="api-name"
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                    placeholder="Payments REST API"
                    required
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  />
                </div>
                <div>
                  <label htmlFor="api-slug" className="mb-1 block text-xs text-muted-foreground">
                    Slug
                  </label>
                  <input
                    id="api-slug"
                    value={slug}
                    onChange={(e) => setSlug(e.target.value)}
                    placeholder="payments-rest"
                    required
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  />
                </div>
                <div>
                  <label htmlFor="api-contact" className="mb-1 block text-xs text-muted-foreground">
                    Owner Contact
                  </label>
                  <input
                    id="api-contact"
                    value={ownerContact}
                    onChange={(e) => setOwnerContact(e.target.value)}
                    placeholder="api-owners@acme.local"
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  />
                </div>
                <div className="flex items-end">
                  <Button type="submit" disabled={submitting} className="w-full">
                    {submitting ? "Registering..." : "Register API"}
                  </Button>
                </div>
                <div className="md:col-span-2 lg:col-span-5">
                  <input
                    value={description}
                    onChange={(e) => setDescription(e.target.value)}
                    placeholder="API contract scope and external consumers summary (optional)"
                    className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                  />
                </div>
              </form>
            )}
          </CardContent>
        </Card>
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
            placeholder="Search APIs by name or slug..."
            aria-label="Search APIs"
            className="w-full rounded-md border border-border bg-background pl-9 pr-3 py-1.5 text-sm text-foreground"
          />
        </div>
        <select
          aria-label="Filter by service"
          value={serviceFilter}
          onChange={(e) => {
            setServiceFilter(e.target.value);
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Services</option>
          {services.map((s) => (
            <option key={s.id} value={s.id}>
              {s.name}
            </option>
          ))}
        </select>
        <select
          aria-label="Filter API lifecycle status"
          value={statusFilter}
          onChange={(e) => {
            setStatusFilter(e.target.value);
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Lifecycles</option>
          <option value="DRAFT">DRAFT</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="DEPRECATED">DEPRECATED</option>
          <option value="SUNSET">SUNSET</option>
          <option value="RETIRED">RETIRED</option>
        </select>
        <select
          aria-label="Sort APIs"
          value={sortBy}
          onChange={(e) => setSortBy(e.target.value)}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="updatedAt">Recently Updated</option>
          <option value="name">Name (A-Z)</option>
          <option value="lifecycleStatus">Lifecycle</option>
        </select>
      </div>

      {loading ? (
        <p className="text-sm text-muted-foreground">Loading API inventory...</p>
      ) : apis.length === 0 ? (
        <Card>
          <CardContent className="p-6 text-sm text-muted-foreground">
            No APIs registered matching your filter criteria.
          </CardContent>
        </Card>
      ) : (
        <div className="space-y-2">
          {apis.map((api) => (
            <Card key={api.id}>
              <CardContent className="flex flex-wrap items-center justify-between gap-4 p-4">
                <div className="space-y-1">
                  <div className="flex items-center gap-2">
                    <Layers className="h-4 w-4 text-primary" />
                    <Link to={`/apis/${api.id}`} className="font-semibold text-foreground hover:underline">
                      {api.name}
                    </Link>
                    <Badge variant="outline">{api.apiType}</Badge>
                    <Badge>{api.lifecycleStatus}</Badge>
                    {api.latestVersionLabel && (
                      <Badge variant="secondary">v{api.latestVersionLabel}</Badge>
                    )}
                  </div>
                  <p className="text-xs text-muted-foreground">
                    Service: <Link to={`/services/${api.serviceId}`} className="underline">{api.serviceName}</Link> ·
                    Slug: <code>{api.slug}</code> · Owner: {api.ownerContact || api.ownerUserId}
                  </p>
                </div>

                <Link
                  to={`/apis/${api.id}`}
                  className={buttonVariants({ variant: "secondary", size: "sm" })}
                >
                  Open API & Versions
                  <ArrowRight className="ml-1.5 h-3.5 w-3.5" />
                </Link>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      {totalElements > 15 && (
        <div className="flex items-center justify-between text-xs text-muted-foreground">
          <span>Showing page {page + 1} ({totalElements} total APIs)</span>
          <div className="flex gap-2">
            <Button size="sm" variant="outline" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
              Previous
            </Button>
            <Button
              size="sm"
              variant="outline"
              disabled={(page + 1) * 15 >= totalElements}
              onClick={() => setPage((p) => p + 1)}
            >
              Next
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
