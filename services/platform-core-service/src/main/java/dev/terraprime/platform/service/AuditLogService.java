package dev.terraprime.platform.service;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.platform.domain.AuditLogRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.repository.AuditLogRepository;
import dev.terraprime.platform.repository.TenantRepository;
import dev.terraprime.platform.web.dto.AuthAuditEventRequest;
import dev.terraprime.platform.web.dto.DomainAuditEventRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AuditLogService {

    public static final UUID PLATFORM_SYSTEM_TENANT_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final TenantService tenantService;
    private final TenantRepository tenantRepository;
    private final AuditLogRepository auditLogRepository;

    public AuditLogService(
            TenantJdbcExecutor tenantJdbcExecutor,
            TenantService tenantService,
            TenantRepository tenantRepository,
            AuditLogRepository auditLogRepository) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.tenantService = tenantService;
        this.tenantRepository = tenantRepository;
        this.auditLogRepository = auditLogRepository;
    }

    public PagedResponse<AuditLogRecord> listAuditLogs(
            ActorPrincipal actor,
            UUID tenantId,
            int page,
            int size,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            tenantService.loadAndAuthorize(actor, tenantId, "audit:read", Map.of(), correlationId);
            List<AuditLogRecord> items = auditLogRepository.findByTenant(tenantId, page, size);
            long total = auditLogRepository.countByTenant(tenantId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public void recordAuthEvent(ActorPrincipal actor, AuthAuditEventRequest request, String correlationId) {
        UUID targetTenantId = request.tenantId();
        if (targetTenantId == null) {
            List<TenantRecord> ownTenants = tenantJdbcExecutor.executeAsUser(
                    actor.userId(),
                    () -> tenantRepository.findMyTenants(actor.userId(), 0, 1));
            targetTenantId = ownTenants.isEmpty() ? PLATFORM_SYSTEM_TENANT_ID : ownTenants.get(0).id();
        }
        final UUID resolvedTenantId = targetTenantId;
        tenantJdbcExecutor.executeInTenant(resolvedTenantId, actor.userId(), () -> {
            auditLogRepository.append(
                    resolvedTenantId,
                    actor.userId(),
                    "HUMAN",
                    request.action(),
                    "AUTH_SESSION",
                    actor.userId(),
                    request.outcome(),
                    correlationId,
                    request.metadata() != null ? request.metadata() : Map.of("email", actor.email()));
            return null;
        });
    }

    public void recordDomainEvent(ActorPrincipal actor, DomainAuditEventRequest request, String correlationId) {
        tenantJdbcExecutor.executeInTenant(request.tenantId(), actor.userId(), () -> {
            tenantService.loadAndAuthorize(actor, request.tenantId(), "audit:write", Map.of(), correlationId);
            auditLogRepository.append(
                    request.tenantId(),
                    actor.userId(),
                    "HUMAN",
                    request.action(),
                    request.resourceType(),
                    request.resourceId(),
                    request.outcome(),
                    correlationId != null && !correlationId.isBlank() ? correlationId : "system",
                    request.metadata() != null ? request.metadata() : Map.of());
            return null;
        });
    }
}
