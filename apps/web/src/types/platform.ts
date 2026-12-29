export type TenantStatus = "PROVISIONING" | "ACTIVE" | "SUSPENDED" | "DEACTIVATED";
export type PlatformRole = "ORG_ADMIN" | "ENGINEER" | "VIEWER";

export interface AuthUser {
  authenticated: boolean;
  userId: string;
  email: string;
  displayName: string;
  roles: string[];
}

export interface Tenant {
  id: string;
  slug: string;
  name: string;
  status: TenantStatus;
  planTier: string;
  config: Record<string, unknown>;
  createdBy: string;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface TenantMember {
  id: string;
  tenantId: string;
  userId: string;
  email: string;
  displayName: string;
  role: PlatformRole;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface Team {
  id: string;
  tenantId: string;
  slug: string;
  name: string;
  description: string | null;
  ownerUserId: string;
  createdAt: string;
  updatedAt: string;
}

export interface AuditLog {
  id: string;
  tenantId: string;
  actorId: string;
  actorType: string;
  action: string;
  resourceType: string;
  resourceId: string;
  outcome: string;
  correlationId: string;
  metadata: Record<string, unknown>;
  recordedAt: string;
}

export interface PagedResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
