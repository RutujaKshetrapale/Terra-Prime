import { ShieldCheck, Lock, ArrowRight, AlertTriangle } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Badge } from "@/components/ui/badge";
import { useAuth } from "./AuthContext";
import { Navigate } from "react-router-dom";

export function LoginPage() {
  const { user, sessionExpired, login } = useAuth();

  if (user?.authenticated) {
    return <Navigate to="/" replace />;
  }

  return (
    <div className="flex min-h-screen items-center justify-center bg-background px-4">
      <Card className="w-full max-w-md">
        <CardHeader className="space-y-2">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <ShieldCheck className="h-6 w-6 text-primary" />
              <span className="text-lg font-bold tracking-tight">TERRA PRIME</span>
            </div>
            <Badge>OIDC + PKCE BFF</Badge>
          </div>
          <CardTitle className="text-xl">Enterprise Engineering Sign-In</CardTitle>
        </CardHeader>
        <CardContent className="space-y-4">
          {sessionExpired && (
            <div className="flex items-start gap-2 rounded-md border border-amber-500/40 bg-amber-500/10 p-3 text-xs text-amber-200">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              <span>Your session expired or was signed out. Please authenticate again with Keycloak.</span>
            </div>
          )}
          <p className="text-sm text-muted-foreground">
            Authentication is handled server-side via Keycloak OAuth 2.0 Authorization Code Flow with PKCE and
            HTTP-only secure BFF session cookies. Tokens are never stored in browser storage.
          </p>
          <Button className="w-full" onClick={login}>
            <Lock className="mr-2 h-4 w-4" />
            Sign in with Keycloak
            <ArrowRight className="ml-2 h-4 w-4" />
          </Button>
        </CardContent>
      </Card>
    </div>
  );
}
