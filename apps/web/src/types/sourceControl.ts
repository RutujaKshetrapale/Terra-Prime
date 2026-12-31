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
export type ScanJobStatus = "QUEUED" | "RUNNING" | "COMPLETED" | "PARTIAL_FAILURE" | "FAILED" | "CANCELLED";
export type SourceLanguage = "JAVA" | "PYTHON" | "TYPESCRIPT" | "JAVASCRIPT" | "OPENAPI" | "UNKNOWN";
export type FileParseStatus = "PARSED" | "UNSUPPORTED" | "FAILED";
export type SymbolKind = "ENDPOINT" | "DTO_SCHEMA" | "CONSUMER_CALL_SITE" | "WARNING";
export type ExtractionConfidence = "HIGH" | "MEDIUM" | "LOW";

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

export interface ScanFileHashRecord {
  id: string;
  tenantId: string;
  repositoryId: string;
  filePath: string;
  language: SourceLanguage;
  contentSha256: string;
  blobSha: string | null;
  lastCommitSha: string;
  lastScanJobId: string | null;
  parseStatus: FileParseStatus;
  extractedSummaryHash: string;
  updatedAt: string;
}

export interface ExtractedSymbolRecord {
  id: string;
  tenantId: string;
  repositoryId: string;
  scanJobId: string;
  commitSha: string;
  filePath: string;
  language: SourceLanguage;
  symbolKind: SymbolKind;
  symbolName: string;
  httpMethod: string | null;
  routeTemplate: string | null;
  controllerOrRouter: string | null;
  lineNumber: number;
  confidence: ExtractionConfidence;
  confidenceScore: number;
  parserName: string;
  parserVersion: string;
  metadata: Record<string, unknown>;
  symbolFingerprint: string;
  createdAt: string;
  updatedAt: string;
}

export interface ScanExtractionDetailsResponse {
  scanJob: RepositoryScanJobRecord;
  fileHashes: ScanFileHashRecord[];
  symbols: ExtractedSymbolRecord[];
}