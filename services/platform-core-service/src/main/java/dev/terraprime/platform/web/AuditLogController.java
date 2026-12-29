package dev.terraprime.platform.web;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.platform.domain.AuditLogRecord;
import dev.terraprime.platform.security.PrincipalExtractor;
import dev.terraprime.platform.service.AuditLogService;
import dev.terraprime.platform.web.dto.AuthAuditEventRequest;
import dev.terraprime.platform.web.dto.DomainAuditEventRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit-logs")
public class AuditLogController {

    private final AuditLogService auditLogService;
    private final PrincipalExtractor principalExtractor;

    public AuditLogController(AuditLogService auditLogService, PrincipalExtractor principalExtractor) {
        this.auditLogService = auditLogService;
        this.principalExtractor = principalExtractor;
    }

    @GetMapping
    public PagedResponse<AuditLogRecord> listAuditLogs(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        UUID tenantId = queryTenantId != null ? queryTenantId : headerTenantId;
        if (tenantId == null) {
            throw new IllegalArgumentException("Tenant ID must be provided via X-Tenant-Id header or tenantId parameter");
        }
        ActorPrincipal actor = principalExtractor.extract(authentication);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return auditLogService.listAuditLogs(actor, tenantId, Math.max(page, 0), boundedSize,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/auth-events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void recordAuthEvent(
            Authentication authentication,
            @Valid @RequestBody AuthAuditEventRequest request) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        auditLogService.recordAuthEvent(actor, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void recordDomainEvent(
            Authentication authentication,
            @Valid @RequestBody DomainAuditEventRequest request) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        auditLogService.recordDomainEvent(actor, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}
