import { apiFetch } from "@/lib/api";
import type { PagedResponse } from "@/types/platform";
import type {
  ConnectorProvider,
  ExtractedSymbolRecord,
  GitHubInstallationRecord,
  GitHubInstallSessionResponse,
  RemoteCommitMetadata,
  RemoteRepositoryMetadata,
  RepositoryBranchRecord,
  RepositoryConnectionStatus,
  RepositoryDetailResponse,
  RepositoryRecord,
  RepositoryScanJobRecord,
  ScanExtractionDetailsResponse,
  ScanJobStatus,
  ScanType,
  SourceControlOverviewResponse,
  SourceLanguage,
  SymbolKind,
} from "@/types/sourceControl";

export async function getSourceControlOverview(tenantId: string): Promise<SourceControlOverviewResponse> {
  return apiFetch<SourceControlOverviewResponse>("/api/v1/source-control/overview", { tenantId });
}

export async function createGitHubInstallSession(
  tenantId: string,
  payload: { apiBaseUrl?: string; webBaseUrl?: string } = {}
): Promise<GitHubInstallSessionResponse> {
  return apiFetch<GitHubInstallSessionResponse>("/api/v1/repositories/connections/github/install-session", {
    method: "POST",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function completeGitHubCallback(
  tenantId: string,
  payload: { installationId: number; setupAction?: string; state: string; autoConnectRepositories?: boolean }
): Promise<GitHubInstallationRecord> {
  return apiFetch<GitHubInstallationRecord>("/api/v1/repositories/connections/github/callback", {
    method: "POST",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function connectInstallation(
  tenantId: string,
  payload: {
    provider: ConnectorProvider;
    externalInstallationId?: number;
    apiBaseUrl?: string;
    autoConnectRepositories?: boolean;
  }
): Promise<GitHubInstallationRecord> {
  return apiFetch<GitHubInstallationRecord>("/api/v1/repositories/connections/github", {
    method: "POST",
    tenantId,
    body: JSON.stringify(payload),
  });
}

export async function listInstallations(
  tenantId: string,
  page = 0,
  size = 20
): Promise<PagedResponse<GitHubInstallationRecord>> {
  return apiFetch<PagedResponse<GitHubInstallationRecord>>(
    `/api/v1/repositories/connections?page=${page}&size=${size}`,
    { tenantId }
  );
}

export async function discoverRemoteRepositories(
  tenantId: string,
  connectionId: string
): Promise<RemoteRepositoryMetadata[]> {
  return apiFetch<RemoteRepositoryMetadata[]>(
    `/api/v1/repositories/connections/${connectionId}/remote-repositories`,
    { tenantId }
  );
}

export async function connectSelectedRepositories(
  tenantId: string,
  connectionId: string,
  externalRepositoryIds: number[]
): Promise<RepositoryRecord[]> {
  return apiFetch<RepositoryRecord[]>(`/api/v1/repositories/connections/${connectionId}/repositories`, {
    method: "POST",
    tenantId,
    body: JSON.stringify({ externalRepositoryIds }),
  });
}

export async function disconnectInstallation(tenantId: string, connectionId: string): Promise<void> {
  await apiFetch<void>(`/api/v1/repositories/connections/${connectionId}`, {
    method: "DELETE",
    tenantId,
  });
}

export async function listRepositories(
  tenantId: string,
  params: {
    search?: string;
    provider?: ConnectorProvider | "";
    status?: RepositoryConnectionStatus | "";
    sample?: boolean;
    page?: number;
    size?: number;
  } = {}
): Promise<PagedResponse<RepositoryRecord>> {
  const qs = new URLSearchParams();
  if (params.search) qs.set("search", params.search);
  if (params.provider) qs.set("provider", params.provider);
  if (params.status) qs.set("status", params.status);
  if (params.sample !== undefined) qs.set("sample", String(params.sample));
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 20));
  return apiFetch<PagedResponse<RepositoryRecord>>(`/api/v1/repositories?${qs.toString()}`, { tenantId });
}

export async function getRepositoryDetail(
  tenantId: string,
  repositoryId: string
): Promise<RepositoryDetailResponse> {
  return apiFetch<RepositoryDetailResponse>(`/api/v1/repositories/${repositoryId}`, { tenantId });
}

export async function listRepositoryBranches(
  tenantId: string,
  repositoryId: string
): Promise<RepositoryBranchRecord[]> {
  return apiFetch<RepositoryBranchRecord[]>(`/api/v1/repositories/${repositoryId}/branches`, { tenantId });
}

export async function listRepositoryCommits(
  tenantId: string,
  repositoryId: string,
  branch?: string
): Promise<RemoteCommitMetadata[]> {
  const qs = branch ? `?branch=${encodeURIComponent(branch)}` : "";
  return apiFetch<RemoteCommitMetadata[]>(`/api/v1/repositories/${repositoryId}/commits${qs}`, { tenantId });
}

export async function syncRepository(tenantId: string, repositoryId: string): Promise<RepositoryRecord> {
  return apiFetch<RepositoryRecord>(`/api/v1/repositories/${repositoryId}/sync`, {
    method: "POST",
    tenantId,
  });
}

export async function disconnectRepository(tenantId: string, repositoryId: string): Promise<void> {
  await apiFetch<void>(`/api/v1/repositories/${repositoryId}/connection`, {
    method: "DELETE",
    tenantId,
  });
}

export async function requestScanJob(
  tenantId: string,
  repositoryId: string,
  payload: {
    scanType: ScanType;
    branch?: string;
    requestedCommitSha?: string;
    baseCommitSha?: string;
    prNumber?: number;
    changedFilePaths?: string[];
  },
  idempotencyKey?: string
): Promise<RepositoryScanJobRecord> {
  return apiFetch<RepositoryScanJobRecord>(`/api/v1/repositories/${repositoryId}/scans`, {
    method: "POST",
    tenantId,
    headers: idempotencyKey ? { "Idempotency-Key": idempotencyKey } : undefined,
    body: JSON.stringify(payload),
  });
}

export async function listRepositoryScans(
  tenantId: string,
  repositoryId: string,
  page = 0,
  size = 20
): Promise<PagedResponse<RepositoryScanJobRecord>> {
  return apiFetch<PagedResponse<RepositoryScanJobRecord>>(
    `/api/v1/repositories/${repositoryId}/scans?page=${page}&size=${size}`,
    { tenantId }
  );
}

export async function listTenantScans(
  tenantId: string,
  params: { status?: ScanJobStatus | ""; page?: number; size?: number } = {}
): Promise<PagedResponse<RepositoryScanJobRecord>> {
  const qs = new URLSearchParams();
  if (params.status) qs.set("status", params.status);
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 20));
  return apiFetch<PagedResponse<RepositoryScanJobRecord>>(`/api/v1/scans?${qs.toString()}`, { tenantId });
}

export async function cancelScanJob(tenantId: string, scanId: string): Promise<RepositoryScanJobRecord> {
  return apiFetch<RepositoryScanJobRecord>(`/api/v1/scans/${scanId}/cancel`, {
    method: "POST",
    tenantId,
  });
}

export async function retryScanJob(tenantId: string, scanId: string): Promise<RepositoryScanJobRecord> {
  return apiFetch<RepositoryScanJobRecord>(`/api/v1/scans/${scanId}/retry`, {
    method: "POST",
    tenantId,
  });
}

export async function getScanExtractionDetails(
  tenantId: string,
  scanId: string
): Promise<ScanExtractionDetailsResponse> {
  return apiFetch<ScanExtractionDetailsResponse>(`/api/v1/scans/${scanId}/extraction`, { tenantId });
}

export async function listRepositorySymbols(
  tenantId: string,
  repositoryId: string,
  params: {
    symbolKind?: SymbolKind | "";
    language?: SourceLanguage | "";
    scanJobId?: string;
    page?: number;
    size?: number;
  } = {}
): Promise<PagedResponse<ExtractedSymbolRecord>> {
  const qs = new URLSearchParams();
  if (params.symbolKind) qs.set("symbolKind", params.symbolKind);
  if (params.language) qs.set("language", params.language);
  if (params.scanJobId) qs.set("scanJobId", params.scanJobId);
  qs.set("page", String(params.page ?? 0));
  qs.set("size", String(params.size ?? 50));
  return apiFetch<PagedResponse<ExtractedSymbolRecord>>(
    `/api/v1/repositories/${repositoryId}/symbols?${qs.toString()}`,
    { tenantId }
  );
}