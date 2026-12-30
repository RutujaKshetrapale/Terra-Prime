export type ConnectorProvider = "GITHUB" | "SAMPLE" | "GITLAB" | "BITBUCKET";
export type InstallationStatus = "PENDING" | "ACTIVE" | "SUSPENDED" | "REVOKED" | "DELETED";
export type RepositoryConnectionStatus =
  | "PENDING"
  | "CONNECTED"
  | "SYNCING"
  | "DISCONNECTED"
  | "ACCESS_REVOKED"
  | "ERROR";
export type RepositoryVisibility = "PUBLIC" | "PRIVATE" | "INTERNAL" | "RESTRICTED";
export type ScanType = "FULL" | "INCREMENTAL";
export type ScanJobStatus = "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED" | "CANCELLED";

export interface GitHubInstallationRecord {
  id: string;
  tenantId: string;
  provider: ConnectorProvider;
  externalInstallationId: number;
  accountLogin: string;
  accountType: string;
  apiBaseUrl: string;
  repositorySelection: "ALL" | "SELECTED";
  permissions: Record<string, string>;
  installationStatus: InstallationStatus;
  createdBy: string;
  suspendedAt: string | null;
  lastSyncedAt: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface GitHubInstallSessionResponse {
  installUrl: string;
  state: string;
  expiresAt: string;
  callbackUrl: string;
  appSlug: string;
  requiredPermissions: Record<string, string>;
}

export interface RemoteRepositoryMetadata {
  externalRepositoryId: number;
  owner: string;
  name: string;
  fullName: string;
  description: string | null;
  defaultBranch: string;
  visibility: RepositoryVisibility;
  archived: boolean;
  htmlUrl: string;
  sample: boolean;
}

export interface RepositoryRecord {
  id: string;
  tenantId: string;
  installationId: string;
  provider: ConnectorProvider;
  externalRepositoryId: number;
  owner: string;
  name: string;
  fullName: string;
  description: string | null;
  defaultBranch: string;
  visibility: RepositoryVisibility;
  archived: boolean;
  htmlUrl: string;
  sample: boolean;
  lastSyncedAt: string | null;
  connectionStatus: RepositoryConnectionStatus;
  lastError: string | null;
  ownerUserId: string;
  ownerTeamId: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface RepositoryBranchRecord {
  id: string;
  tenantId: string;
  repositoryId: string;
  name: string;
  latestCommitSha: string;
  isDefault: boolean;
  updatedAt: string;
}

export interface RemoteCommitMetadata {
  sha: string;
  message: string;
  authorName: string;
  authorEmail: string;
  committedAt: string;
  parentSha: string | null;
}

export interface RepositoryDetailResponse {
  repository: RepositoryRecord;
  branches: RepositoryBranchRecord[];
  recentCommits: RemoteCommitMetadata[];
}

export interface RepositoryScanJobRecord {
  id: string;
  tenantId: string;
  repositoryId: string;
  scanType: ScanType;
  requestedBy: string;
  requestedCommitSha: string;
  baseCommitSha: string | null;
  branch: string;
  prNumber: number | null;
  changedFiles: Array<Record<string, unknown>>;
  idempotencyKey: string | null;
  deliveryId: string | null;
  status: ScanJobStatus;
  priority: number;
  attemptCount: number;
  maxAttempts: number;
  correlationId: string;
  preparationSummary: Record<string, unknown>;
  failureReason: string | null;
  version: number;
  createdAt: string;
  startedAt: string | null;
  completedAt: string | null;
  updatedAt: string;
}

export interface SourceControlOverviewResponse {
  totalInstallations: number;
  activeInstallations: number;
  totalRepositories: number;
  connectedRepositories: number;
  sampleRepositories: number;
  activeScanJobs: number;
  sampleConnectorEnabled: boolean;
  installations: GitHubInstallationRecord[];
  recentSynchronizations: RepositoryRecord[];
  recentScanJobs: RepositoryScanJobRecord[];
}