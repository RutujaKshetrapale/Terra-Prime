export interface ProblemDetail {
  type?: string;
  title: string;
  status: number;
  detail?: string;
  correlationId?: string;
  errors?: Record<string, string>;
}

export class ApiError extends Error {
  readonly status: number;
  readonly problem: ProblemDetail;

  constructor(status: number, problem: ProblemDetail) {
    super(problem.detail || problem.title);
    this.status = status;
    this.problem = problem;
  }
}

function getCookieValue(name: string): string | null {
  if (typeof document === "undefined") {
    return null;
  }
  const match = document.cookie
    .split("; ")
    .find((row) => row.startsWith(`${name}=`));
  return match ? decodeURIComponent(match.split("=").slice(1).join("=")) : null;
}

type SessionExpiredHandler = () => void;
let onSessionExpired: SessionExpiredHandler | null = null;

export function registerSessionExpiredHandler(handler: SessionExpiredHandler | null) {
  onSessionExpired = handler;
}

export interface ApiFetchOptions extends RequestInit {
  tenantId?: string | null;
  skipUnauthorizedHandler?: boolean;
}

export async function apiFetch<T>(path: string, options: ApiFetchOptions = {}): Promise<T> {
  const method = (options.method || "GET").toUpperCase();
  const headers = new Headers(options.headers || {});

  if (!headers.has("Content-Type") && options.body && typeof options.body === "string") {
    headers.set("Content-Type", "application/json");
  }

  if (options.tenantId) {
    headers.set("X-Tenant-Id", options.tenantId);
  }

  if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
    const xsrf = getCookieValue("XSRF-TOKEN");
    if (xsrf) {
      headers.set("X-XSRF-TOKEN", xsrf);
    }
  }

  const response = await fetch(path, {
    ...options,
    method,
    headers,
    credentials: "include",
  });

  if (response.status === 401 && !options.skipUnauthorizedHandler && onSessionExpired) {
    onSessionExpired();
  }

  if (!response.ok) {
    let problem: ProblemDetail = {
      title: response.statusText || "Request failed",
      status: response.status,
    };
    try {
      const parsed = await response.json();
      if (parsed && typeof parsed === "object") {
        problem = { ...problem, ...parsed };
      }
    } catch {
      // Non-JSON error body
    }
    throw new ApiError(response.status, problem);
  }

  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}
