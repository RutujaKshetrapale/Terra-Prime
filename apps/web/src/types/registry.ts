export type CriticalityTier = "TIER_1" | "TIER_2" | "TIER_3";
export type ServiceLifecycleStatus = "PROVISIONING" | "ACTIVE" | "DEPRECATED" | "RETIRED";
export type ApiLifecycleStatus = "DRAFT" | "ACTIVE" | "DEPRECATED" | "SUNSET" | "RETIRED";
export type ApiType = "REST";
export type ValidationStatus = "VALID" | "VALID_WITH_WARNINGS";

export interface ServiceRecord {
  id: string;
  tenantId: string;
  name: string;
  slug: string;
  description: string | null;
  ownerTeamId: string | null;
  ownerUserId: string;
  ownerContact: string | null;
  criticalityTier: CriticalityTier;
  lifecycleStatus: ServiceLifecycleStatus;
  version: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface ApiRecord {
  id: string;
  tenantId: string;
  serviceId: string;
  serviceName: string;
  serviceSlug: string;
  name: string;
  slug: string;
  description: string | null;
  apiType: ApiType;
  lifecycleStatus: ApiLifecycleStatus;
  ownerTeamId: string | null;
  ownerUserId: string;
  ownerContact: string | null;
  latestVersionId: string | null;
  latestVersionLabel: string | null;
  version: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface ApiVersionRecord {
  id: string;
  tenantId: string;
  apiId: string;
  versionLabel: string;
  sourceOpenApiVersion: string;
  canonicalOpenApiVersion: string;
  sourceFormat: "JSON" | "YAML";
  contentHash: string;
  validationStatus: ValidationStatus;
  validationWarnings: string[];
  endpointCount: number;
  latest: boolean;
  createdBy: string;
  createdAt: string;
}

export interface ApiEndpointRecord {
  id: string;
  tenantId: string;
  apiId: string;
  apiVersionId: string;
  path: string;
  httpMethod: string;
  operationId: string | null;
  summary: string | null;
  description: string | null;
  tags: string[];
  deprecated: boolean;
  createdAt: string;
}

export interface ApiSpecificationResponse {
  apiId: string;
  versionId: string;
  versionLabel: string;
  sourceOpenApiVersion: string;
  canonicalOpenApiVersion: string;
  sourceFormat: "JSON" | "YAML";
  contentHash: string;
  canonicalSpecification: string;
  sourceSpecification: string | null;
}

export interface RegistryOverviewResponse {
  totalServices: number;
  totalApis: number;
  lifecycleDistribution: Record<string, number>;
  recentlyUpdatedApis: ApiRecord[];
  recentSpecificationUploads: ApiVersionRecord[];
}
