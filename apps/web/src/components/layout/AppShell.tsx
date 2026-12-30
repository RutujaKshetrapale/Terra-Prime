import { NavLink, Outlet } from "react-router-dom";
import {
  Building2,
  Layers,
  Users,
  Shield,
  FileText,
  LogOut,
  AlertTriangle,
  LayoutDashboard,
  Boxes,
  BookOpen,
  GitBranch,
  FolderGit2,
  Play,
} from "lucide-react";
import { useAuth } from "@/features/auth/AuthContext";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";

const navItems = [
  { to: "/", label: "Overview", icon: LayoutDashboard, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/registry", label: "API Registry", icon: BookOpen, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/services", label: "Services", icon: Boxes, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/apis", label: "API Inventory", icon: Layers, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/source-control", label: "Source Control", icon: GitBranch, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/repositories", label: "Repositories", icon: FolderGit2, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/scans", label: "Scan Jobs", icon: Play, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/tenants", label: "Tenants", icon: Building2, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/teams", label: "Teams", icon: Users, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/members", label: "Members & Roles", icon: Shield, roles: ["ORG_ADMIN", "ENGINEER", "VIEWER"] },
  { to: "/audit-logs", label: "Audit Logs", icon: FileText, roles: ["ORG_ADMIN"] },
];

export function AppShell() {
  const { user, tenants, activeTenant, setActiveTenantId, sessionExpired, login, logout } = useAuth();
  const userRoles = user?.roles ?? [];

  return (
    <div className="flex min-h-screen bg-background text-foreground">
      <aside className="flex w-64 flex-col border-r border-border bg-card/50 p-4">
        <div className="flex items-center gap-2.5 px-2 pb-6">
          <Layers className="h-6 w-6 text-primary" />
          <div>
            <h1 className="text-base font-bold tracking-tight">TERRA PRIME</h1>
            <p className="text-[11px] text-muted-foreground">Intelligence Beyond APIs</p>
          </div>
        </div>

        <nav className="flex-1 space-y-1">
          {navItems
            .filter((item) => item.roles.some((r) => userRoles.includes(r)) || userRoles.length === 0)
            .map((item) => {
              const Icon = item.icon;
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end={item.to === "/"}
                  className={({ isActive }) =>
                    cn(
                      "flex items-center gap-2.5 rounded-md px-3 py-2 text-sm font-medium transition-colors",
                      isActive
                        ? "bg-primary/15 text-primary"
                        : "text-muted-foreground hover:bg-secondary/60 hover:text-foreground"
                    )
                  }
                >
                  <Icon className="h-4 w-4" />
                  {item.label}
                </NavLink>
              );
            })}
        </nav>

        <div className="border-t border-border pt-4 text-xs text-muted-foreground">
          <p className="font-medium text-foreground">{user?.displayName}</p>
          <p className="truncate">{user?.email}</p>
          <div className="mt-2 flex flex-wrap gap-1">
            {userRoles.map((r) => (
              <Badge key={r} variant="secondary" className="text-[10px]">
                {r}
              </Badge>
            ))}
          </div>
        </div>
      </aside>

      <div className="flex flex-1 flex-col">
        <header className="flex flex-wrap items-center justify-between gap-4 border-b border-border px-6 py-3">
          <div className="flex items-center gap-3">
            <label htmlFor="tenant-selector" className="text-xs font-medium text-muted-foreground">
              Active Tenant:
            </label>
            <select
              id="tenant-selector"
              aria-label="Active Tenant"
              value={activeTenant?.id ?? ""}
              onChange={(e) => setActiveTenantId(e.target.value)}
              className="rounded-md border border-border bg-secondary px-3 py-1.5 text-sm text-foreground"
            >
              {tenants.length === 0 && <option value="">No tenants joined</option>}
              {tenants.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.name} ({t.slug})
                </option>
              ))}
            </select>
            {activeTenant && <Badge variant="outline">{activeTenant.status}</Badge>}
          </div>

          <div className="flex items-center gap-3">
            <Badge>Stage 4 Source Control</Badge>
            <Button variant="outline" size="sm" onClick={() => void logout()}>
              <LogOut className="mr-1.5 h-3.5 w-3.5" />
              Sign Out
            </Button>
          </div>
        </header>

        {sessionExpired && (
          <div className="flex items-center justify-between border-b border-amber-500/40 bg-amber-500/10 px-6 py-2 text-xs text-amber-200">
            <div className="flex items-center gap-2">
              <AlertTriangle className="h-4 w-4" />
              <span>Your session has expired. Re-authenticate to continue.</span>
            </div>
            <Button size="sm" onClick={login}>
              Re-authenticate
            </Button>
          </div>
        )}

        <main className="flex-1 p-6">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
