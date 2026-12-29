import { apiFetch } from "@/lib/api";
import type { PagedResponse } from "@/types/platform";
import type {
  ApiEndpointRecord,
  ApiLifecycleStatus,
  ApiRecord,
  ApiSpecificationResponse,
  ApiType,
  ApiVersionRecord,
  CriticalityTier,
  RegistryOverviewResponse,
  ServiceLifecycleStatus,
  ServiceRecord,
} from "@/types/registry";

export async function getRegistryOverview(tenantId: string): Promise<RegistryOverviewResponse> {
  return apiFetch<RegistryOverviewResponse>("/api/v1/registry/overview", { tenantId });
}

export async function listServices(
  tenantId: string,
  params: { search?: string; status?: string; tier?: string; page?: number; size?: number } = {}
): Promise<PagedResponse<ServiceRecord>> {
  const qs = new URLSearchParams();
  if (params.search) qs.set("search", params.search);
  if (params.status) qs.set("status", params.status);
  if (params.tier) qs.set("tier", params.tier);
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 20));
  return apiFetch<PagedResponse<ServiceRecord>>(`/api/v1/services?${qs.toString()}`, { tenantId });
}

export async function getService(tenantId: string, serviceId: string): Promise<ServiceRecord> {
  return apiFetch<ServiceRecord>(`/api/v1/services/${serviceId}`, { tenantId });
}

export async function createService(
  tenantId: string,
  payload: {
    name: string;
    slug: string;
    description?: string;
    ownerTeamId?: string | null;
    ownerContact?: string;
    criticalityTier?: CriticalityTier;
    lifecycleStatus?: ServiceLifecycleStatus;
  }
): Promise<ServiceRecord> {
  return apiFetch<ServiceRecord>("/api/v1/services", {
    method: "POST",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function updateService(
  tenantId: string,
  serviceId: string,
  payload: {
    name?: string;
    description?: string;
    ownerContact?: string;
    criticalityTier?: CriticalityTier;
    lifecycleStatus?: ServiceLifecycleStatus;
    version: number;
  }
): Promise<ServiceRecord> {
  return apiFetch<ServiceRecord>(`/api/v1/services/${serviceId}`, {
    method: "PATCH",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function deleteService(tenantId: string, serviceId: string, version: number): Promise<void> {
  await apiFetch<void>(`/api/v1/services/${serviceId}?version=${version}`, {
    method: "DELETE",
    tenantId,
  });
}

export async function listApis(
  tenantId: string,
  params: {
    serviceId?: string;
    search?: string;
    lifecycleStatus?: string;
    apiType?: ApiType;
    sortBy?: string;
    sortDir?: string;
    page?: number;
    size?: number;
  } = {}
): Promise<PagedResponse<ApiRecord>> {
  const qs = new URLSearchParams();
  if (params.serviceId) qs.set("serviceId", params.serviceId);
  if (params.search) qs.set("search", params.search);
  if (params.lifecycleStatus) qs.set("lifecycleStatus", params.lifecycleStatus);
  if (params.apiType) qs.set("apiType", params.apiType);
  if (params.sortBy) qs.set("sortBy", params.sortBy);
  if (params.sortDir) qs.set("sortDir", params.sortDir);
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 20));
  return apiFetch<PagedResponse<ApiRecord>>(`/api/v1/apis?${qs.toString()}`, { tenantId });
}

export async function getApi(tenantId: string, apiId: string): Promise<ApiRecord> {
  return apiFetch<ApiRecord>(`/api/v1/apis/${apiId}`, { tenantId });
}

export async function createApi(
  tenantId: string,
  payload: {
    serviceId: string;
    name: string;
    slug: string;
    description?: string;
    apiType?: ApiType;
    lifecycleStatus?: ApiLifecycleStatus;
    ownerTeamId?: string | null;
    ownerContact?: string;
  }
): Promise<ApiRecord> {
  return apiFetch<ApiRecord>("/api/v1/apis", {
    method: "POST",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function updateApi(
  tenantId: string,
  apiId: string,
  payload: {
    name?: string;
    description?: string;
    ownerContact?: string;
    lifecycleStatus?: ApiLifecycleStatus;
    version: number;
  }
): Promise<ApiRecord> {
  return apiFetch<ApiRecord>(`/api/v1/apis/${apiId}`, {
    method: "PATCH",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function deleteApi(tenantId: string, apiId: string, version: number): Promise<void> {
  await apiFetch<void>(`/api/v1/apis/${apiId}?version=${version}`, {
    method: "DELETE",
    tenantId,
  });
}

export async function uploadApiVersionJson(
  tenantId: string,
  apiId: string,
  versionLabel: string,
  specification: string
): Promise<ApiVersionRecord> {
  return apiFetch<ApiVersionRecord>(`/api/v1/apis/${apiId}/versions`, {
    method: "POST",
    tenantId,
    body: JSON.stringify({ versionLabel, specification }),
  });
}

export async function uploadApiVersionFile(
  tenantId: string,
  apiId: string,
  versionLabel: string,
  file: File
): Promise<ApiVersionRecord> {
  const formData = new FormData();
  formData.append("versionLabel", versionLabel);
  formData.append("file", file);
  return apiFetch<ApiVersionRecord>(`/api/v1/apis/${apiId}/versions`, {
    method: "POST",
    tenantId,
    body: formData,
  });
}

export async function listApiVersions(
  tenantId: string,
  apiId: string,
  page = 0,
  size = 20
): Promise<PagedResponse<ApiVersionRecord>> {
  return apiFetch<PagedResponse<ApiVersionRecord>>(
    `/api/v1/apis/${apiId}/versions?page=${page}&size=${size}`,
    { tenantId }
  );
}

export async function getApiVersion(
  tenantId: string,
  apiId: string,
  versionId: string
): Promise<ApiVersionRecord> {
  return apiFetch<ApiVersionRecord>(`/api/v1/apis/${apiId}/versions/${versionId}`, { tenantId });
}

export async function getApiSpecification(
  tenantId: string,
  apiId: string,
  versionId: string,
  includeRaw = true
): Promise<ApiSpecificationResponse> {
  return apiFetch<ApiSpecificationResponse>(
    `/api/v1/apis/${apiId}/versions/${versionId}/specification?includeRaw=${includeRaw}`,
    { tenantId }
  );
}

export async function listVersionEndpoints(
  tenantId: string,
  apiId: string,
  versionId: string,
  params: { search?: string; method?: string; page?: number; size?: number } = {}
): Promise<PagedResponse<ApiEndpointRecord>> {
  const qs = new URLSearchParams();
  if (params.search) qs.set("search", params.search);
  if (params.method) qs.set("method", params.method);
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 50));
  return apiFetch<PagedResponse<ApiEndpointRecord>>(
    `/api/v1/apis/${apiId}/versions/${versionId}/endpoints?${qs.toString()}`,
    { tenantId }
  );
}
