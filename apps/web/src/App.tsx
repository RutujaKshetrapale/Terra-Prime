import { useState } from "react";
import { Activity, ShieldCheck, Layers, Cpu } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";

interface ServiceHealthState {
  gateway: string;
  ai: string;
}

export function App() {
  const [health, setHealth] = useState<ServiceHealthState>({
    gateway: "Not probed",
    ai: "Not probed",
  });
  const [probing, setProbing] = useState(false);

  async function probeFoundation() {
    setProbing(true);
    try {
      const [gwRes, aiRes] = await Promise.allSettled([
        fetch("/api/v1/gateway/status", { credentials: "include" }),
        fetch("/api/v1/ai/status", { credentials: "include" }),
      ]);
      setHealth({
        gateway:
          gwRes.status === "fulfilled" && gwRes.value.ok ? "UP (Stage 1)" : "Offline / Unreachable",
        ai:
          aiRes.status === "fulfilled" && aiRes.value.ok
            ? "UP (Mock AI Mode)"
            : "Offline / Unreachable",
      });
    } finally {
      setProbing(false);
    }
  }

  return (
    <div className="min-h-screen bg-background text-foreground">
      <header className="border-b border-border px-6 py-4">
        <div className="mx-auto flex max-w-6xl items-center justify-between">
          <div className="flex items-center gap-3">
            <Layers className="h-6 w-6 text-primary" />
            <div>
              <h1 className="text-lg font-bold tracking-tight">TERRA PRIME</h1>
              <p className="text-xs text-muted-foreground">Intelligence Beyond APIs</p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <Badge>Stage 1 Foundation</Badge>
            <Badge variant="outline">BFF Cookie + PKCE Planned (Stage 2)</Badge>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-6xl space-y-6 px-6 py-8">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="text-2xl font-semibold tracking-tight">
              Platform Foundation Workspace
            </h2>
            <p className="mt-1 text-sm text-muted-foreground">
              Monorepo infrastructure, service health probes, and local development readiness.
            </p>
          </div>
          <Button onClick={probeFoundation} disabled={probing}>
            <Activity className="mr-2 h-4 w-4" />
            {probing ? "Probing Services..." : "Probe Local Services"}
          </Button>
        </div>

        <div className="grid gap-4 md:grid-cols-3">
          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2">
                <ShieldCheck className="h-4 w-4 text-primary" />
                Edge & Core Services
              </CardTitle>
            </CardHeader>
            <CardContent className="space-y-1">
              <p>Java 21 + Spring Boot 3.4 + Flyway</p>
              <p className="text-xs text-foreground">Gateway Status: {health.gateway}</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2">
                <Cpu className="h-4 w-4 text-primary" />
                AI Orchestrator
              </CardTitle>
            </CardHeader>
            <CardContent className="space-y-1">
              <p>Python 3.12+ FastAPI (Mock Mode Default)</p>
              <p className="text-xs text-foreground">AI Status: {health.ai}</p>
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2">
                <Layers className="h-4 w-4 text-primary" />
                Local Data & Policy Stack
              </CardTitle>
            </CardHeader>
            <CardContent className="space-y-1">
              <p>PostgreSQL (pgvector) · Neo4j · Redis</p>
              <p className="text-xs text-foreground">Keycloak · OPA · Pub/Sub Emulator</p>
            </CardContent>
          </Card>
        </div>
      </main>
    </div>
  );
}

export default App;
