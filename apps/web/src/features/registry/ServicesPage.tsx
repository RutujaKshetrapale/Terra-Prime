import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { Boxes, Plus, Search, ArrowRight } from "lucide-react";
import { ApiError } from "@/lib/api";
import { createService, listServices } from "@/lib/registryApi";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { CriticalityTier, ServiceRecord } from "@/types/registry";

export function ServicesPage() {
  const { user, activeTenant } = useAuth();
  const [services, setServices] = useState<ServiceRecord[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [tierFilter, setTierFilter] = useState("");
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [description, setDescription] = useState("");
  const [ownerContact, setOwnerContact] = useState("");
  const [criticalityTier, setCriticalityTier] = useState<CriticalityTier>("TIER_2");
  const [creating, setCreating] = useState(false);

  const canMutate =
    (user?.roles.includes("ORG_ADMIN") || user?.roles.includes("ENGINEER")) ?? false;

  const fetchServices = useCallback(async () => {
    if (!activeTenant) return;
    setLoading(true);
    setError(null);
    try {
      const res = await listServices(activeTenant.id, {
        search: search || undefined,
        status: statusFilter || undefined,
        tier: tierFilter || undefined,
        page,
        size: 12,
      });
      setServices(res.items);
      setTotalElements(res.totalElements);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load services");
    } finally {
      setLoading(false);
    }
  }, [activeTenant, search, statusFilter, tierFilter, page]);

  useEffect(() => {
    void fetchServices();
  }, [fetchServices]);

  async function handleCreate(e: React.FormEvent) {
    e.preventDefault();
    if (!activeTenant) return;
    setError(null);
    setCreating(true);
    try {
      await createService(activeTenant.id, {
        name,
        slug,
        description: description || undefined,
        ownerContact: ownerContact || undefined,
        criticalityTier,
      });
      setName("");
      setSlug("");
      setDescription("");
      setOwnerContact("");
      await fetchServices();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to register service");
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">Service Catalog</h2>
        <p className="text-sm text-muted-foreground">
          Register microservices, assign ownership metadata and criticality tiers, and drill into exposed APIs.
        </p>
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
              <Plus className="h-4 w-4 text-primary" />
              Register Service
            </CardTitle>
          </CardHeader>
          <CardContent>
            <form onSubmit={handleCreate} className="grid gap-3 md:grid-cols-2 lg:grid-cols-5">
              <div>
                <label htmlFor="svc-name" className="mb-1 block text-xs text-muted-foreground">
                  Service Name
                </label>
                <input
                  id="svc-name"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Payments Core"
                  required
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label htmlFor="svc-slug" className="mb-1 block text-xs text-muted-foreground">
                  Slug
                </label>
                <input
                  id="svc-slug"
                  value={slug}
                  onChange={(e) => setSlug(e.target.value)}
                  placeholder="payments-core"
                  required
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label htmlFor="svc-contact" className="mb-1 block text-xs text-muted-foreground">
                  Owner Contact
                </label>
                <input
                  id="svc-contact"
                  value={ownerContact}
                  onChange={(e) => setOwnerContact(e.target.value)}
                  placeholder="payments-team@acme.local"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
              <div>
                <label htmlFor="svc-tier" className="mb-1 block text-xs text-muted-foreground">
                  Criticality Tier
                </label>
                <select
                  id="svc-tier"
                  value={criticalityTier}
                  onChange={(e) => setCriticalityTier(e.target.value as CriticalityTier)}
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                >
                  <option value="TIER_1">TIER_1 (Mission Critical)</option>
                  <option value="TIER_2">TIER_2 (Core)</option>
                  <option value="TIER_3">TIER_3 (Supporting)</option>
                </select>
              </div>
              <div className="flex items-end">
                <Button type="submit" disabled={creating || !activeTenant} className="w-full">
                  {creating ? "Saving..." : "Register Service"}
                </Button>
              </div>
              <div className="md:col-span-2 lg:col-span-5">
                <input
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  placeholder="Service responsibility & bounded context description (optional)"
                  className="w-full rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
                />
              </div>
            </form>
          </CardContent>
        </Card>
      ) : (
        <div className="rounded-md border border-border bg-secondary/30 p-3 text-xs text-muted-foreground">
          Read-only access: VIEWER role cannot register or modify services.
        </div>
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
            placeholder="Search services by name or slug..."
            aria-label="Search services"
            className="w-full rounded-md border border-border bg-background pl-9 pr-3 py-1.5 text-sm text-foreground"
          />
        </div>
        <select
          aria-label="Filter by lifecycle status"
          value={statusFilter}
          onChange={(e) => {
            setStatusFilter(e.target.value);
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Statuses</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="PROVISIONING">PROVISIONING</option>
          <option value="DEPRECATED">DEPRECATED</option>
          <option value="RETIRED">RETIRED</option>
        </select>
        <select
          aria-label="Filter by criticality tier"
          value={tierFilter}
          onChange={(e) => {
            setTierFilter(e.target.value);
            setPage(0);
          }}
          className="rounded-md border border-border bg-background px-3 py-1.5 text-sm text-foreground"
        >
          <option value="">All Tiers</option>
          <option value="TIER_1">TIER_1</option>
          <option value="TIER_2">TIER_2</option>
          <option value="TIER_3">TIER_3</option>
        </select>
      </div>

      {loading ? (
        <p className="text-sm text-muted-foreground">Loading services...</p>
      ) : services.length === 0 ? (
        <Card>
          <CardContent className="p-6 text-sm text-muted-foreground">
            No services match your filter criteria in this tenant.
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {services.map((svc) => (
            <Card key={svc.id} className="flex flex-col justify-between">
              <CardHeader className="space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <CardTitle className="flex items-center gap-2 text-base">
                    <Boxes className="h-4 w-4 text-primary" />
                    {svc.name}
                  </CardTitle>
                  <Badge variant="outline">{svc.criticalityTier}</Badge>
                </div>
                <div className="flex items-center gap-2 text-xs text-muted-foreground">
                  <code>{svc.slug}</code>
                  <Badge>{svc.lifecycleStatus}</Badge>
                </div>
              </CardHeader>
              <CardContent className="space-y-3 text-xs text-muted-foreground">
                <p>{svc.description || "No description provided."}</p>
                <p>Owner: {svc.ownerContact || svc.ownerUserId}</p>
                <Link
                  to={`/services/${svc.id}`}
                  className={buttonVariants({ variant: "secondary", size: "sm", className: "w-full" })}
                >
                  View Service & APIs
                  <ArrowRight className="ml-1.5 h-3.5 w-3.5" />
                </Link>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      {totalElements > 12 && (
        <div className="flex items-center justify-between text-xs text-muted-foreground">
          <span>Showing page {page + 1} ({totalElements} total services)</span>
          <div className="flex gap-2">
            <Button size="sm" variant="outline" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
              Previous
            </Button>
            <Button
              size="sm"
              variant="outline"
              disabled={(page + 1) * 12 >= totalElements}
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
