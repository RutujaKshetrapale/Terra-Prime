import { useCallback, useEffect, useState } from "react";
import { FileText } from "lucide-react";
import { apiFetch, ApiError } from "@/lib/api";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import type { AuditLog, PagedResponse } from "@/types/platform";

export function AuditLogsPage() {
  const { activeTenant } = useAuth();
  const [logs, setLogs] = useState<AuditLog[]>([]);
  const [error, setError] = useState<string | null>(null);

  const loadLogs = useCallback(async () => {
    if (!activeTenant) {
      setLogs([]);
      return;
    }
    try {
      const res = await apiFetch<PagedResponse<AuditLog>>("/api/v1/audit-logs?size=50", {
        tenantId: activeTenant.id,
      });
      setLogs(res.items);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Failed to load audit logs");
    }
  }, [activeTenant]);

  useEffect(() => {
    void loadLogs();
  }, [loadLogs]);

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-semibold tracking-tight">Immutable Audit Trail</h2>
        <p className="text-sm text-muted-foreground">
          Append-only compliance ledger for authentication, membership, lifecycle, and policy events.
        </p>
      </div>

      {error && (
        <div className="rounded-md border border-red-500/40 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <FileText className="h-4 w-4 text-primary" />
            Recent Audit Events ({logs.length})
          </CardTitle>
        </CardHeader>
        <CardContent>
          <div className="divide-y divide-border text-xs">
            {logs.map((entry) => (
              <div key={entry.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <div>
                  <span className="font-semibold text-foreground">{entry.action}</span>{" "}
                  <span>on {entry.resourceType} ({entry.resourceId})</span>
                  <p className="text-muted-foreground">
                    Actor: {entry.actorId} · Correlation: {entry.correlationId}
                  </p>
                </div>
                <div className="flex items-center gap-2">
                  <Badge variant={entry.outcome === "SUCCESS" ? "default" : "secondary"}>
                    {entry.outcome}
                  </Badge>
                  <span>{new Date(entry.recordedAt).toLocaleString()}</span>
                </div>
              </div>
            ))}
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
