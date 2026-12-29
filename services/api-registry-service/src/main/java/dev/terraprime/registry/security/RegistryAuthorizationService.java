package dev.terraprime.registry.security;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.security.OpaClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Coordinates tenant membership verification (via {@link PlatformCoreAccessClient})
 * with fail-closed OPA RBAC/ABAC policy evaluation.
 */
@Service
public class RegistryAuthorizationService {

    private final PlatformCoreAccessClient platformCoreClient;
    private final OpaClient opaClient;

    public RegistryAuthorizationService(PlatformCoreAccessClient platformCoreClient, OpaClient opaClient) {
        this.platformCoreClient = platformCoreClient;
        this.opaClient = opaClient;
    }

    public TenantAccessContext authorize(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            String action,
            Map<String, Object> resourceAttributes,
            String correlationId) {

        TenantAccessContext ctx = platformCoreClient.fetchAccessContext(tenantId, bearerToken, correlationId);
        List<String> teamIdStrings = ctx.teamIds() == null
                ? List.of()
                : ctx.teamIds().stream().map(UUID::toString).toList();

        Map<String, Object> actorMap = new LinkedHashMap<>();
        actorMap.put("user_id", actor.userId());
        actorMap.put("global_roles", actor.roles());
        actorMap.put("tenant_role", ctx.tenantRole());
        actorMap.put("team_ids", teamIdStrings);

        Map<String, Object> resourceMap = new LinkedHashMap<>();
        resourceMap.put("tenant_id", ctx.tenantId().toString());
        if (resourceAttributes != null) {
            resourceMap.putAll(resourceAttributes);
        }

        Map<String, Object> input = Map.of(
                "actor", actorMap,
                "action", action,
                "resource", resourceMap,
                "tenant", Map.of(
                        "id", ctx.tenantId().toString(),
                        "status", ctx.tenantStatus()
                )
        );

        if (!opaClient.isAllowed(input)) {
            platformCoreClient.recordAuditEvent(
                    tenantId,
                    bearerToken,
                    correlationId,
                    action,
                    "POLICY_DECISION",
                    resourceMap.getOrDefault("resource_id", tenantId.toString()).toString(),
                    "DENIED",
                    Map.of("tenantStatus", ctx.tenantStatus(), "tenantRole", ctx.tenantRole()));
            throw new AccessDeniedException("Policy denied action '" + action + "' for tenant " + tenantId);
        }

        return ctx;
    }

    public void auditSuccess(
            UUID tenantId,
            String bearerToken,
            String correlationId,
            String action,
            String resourceType,
            String resourceId,
            Map<String, Object> metadata) {
        platformCoreClient.recordAuditEvent(
                tenantId,
                bearerToken,
                correlationId,
                action,
                resourceType,
                resourceId,
                "SUCCESS",
                metadata);
    }
}
