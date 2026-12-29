package dev.terraprime.platform.security;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.platform.domain.TenantMemberRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.repository.AuditLogRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class OpaAuthorizationService {

    private final OpaClient opaClient;
    private final AuditLogRepository auditLogRepository;

    public OpaAuthorizationService(OpaClient opaClient, AuditLogRepository auditLogRepository) {
        this.opaClient = opaClient;
        this.auditLogRepository = auditLogRepository;
    }

    public void authorizePlatformAction(ActorPrincipal actor, String action) {
        Map<String, Object> input = Map.of(
                "actor", Map.of(
                        "user_id", actor.userId(),
                        "global_roles", actor.roles()
                ),
                "action", action,
                "resource", Map.of(),
                "tenant", Map.of()
        );
        if (!opaClient.isAllowed(input)) {
            throw new AccessDeniedException("Policy denied action: " + action);
        }
    }

    public void authorizeTenantAction(
            ActorPrincipal actor,
            TenantRecord tenant,
            TenantMemberRecord membership,
            String action,
            Map<String, Object> resourceAttributes,
            String correlationId) {

        Map<String, Object> actorMap = new LinkedHashMap<>();
        actorMap.put("user_id", actor.userId());
        actorMap.put("global_roles", actor.roles());
        actorMap.put("tenant_role", membership != null ? membership.role().name() : "");

        Map<String, Object> resourceMap = new LinkedHashMap<>();
        resourceMap.put("tenant_id", tenant.id().toString());
        if (resourceAttributes != null) {
            resourceMap.putAll(resourceAttributes);
        }

        Map<String, Object> input = Map.of(
                "actor", actorMap,
                "action", action,
                "resource", resourceMap,
                "tenant", Map.of(
                        "id", tenant.id().toString(),
                        "status", tenant.status().name()
                )
        );

        if (!opaClient.isAllowed(input)) {
            auditLogRepository.append(
                    tenant.id(),
                    actor.userId(),
                    "HUMAN",
                    action,
                    "POLICY_DECISION",
                    tenant.id().toString(),
                    "DENIED",
                    correlationId,
                    Map.of("tenantStatus", tenant.status().name())
            );
            throw new AccessDeniedException("Policy denied action '" + action + "' on tenant " + tenant.id());
        }
    }
}
