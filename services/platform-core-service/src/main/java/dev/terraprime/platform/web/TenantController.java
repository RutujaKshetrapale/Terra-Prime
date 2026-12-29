package dev.terraprime.platform.web;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.platform.domain.TenantMemberRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.security.PrincipalExtractor;
import dev.terraprime.platform.service.TenantService;
import dev.terraprime.platform.web.dto.AddMemberRequest;
import dev.terraprime.platform.web.dto.CreateTenantRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
import dev.terraprime.platform.web.dto.TenantAccessContextResponse;
import dev.terraprime.platform.web.dto.UpdateTenantRequest;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants")
public class TenantController {

    private final TenantService tenantService;
    private final PrincipalExtractor principalExtractor;

    public TenantController(TenantService tenantService, PrincipalExtractor principalExtractor) {
        this.tenantService = tenantService;
        this.principalExtractor = principalExtractor;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantRecord createTenant(
            Authentication authentication,
            @Valid @RequestBody CreateTenantRequest request) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.createTenant(actor, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping
    public PagedResponse<TenantRecord> listMyTenants(
            Authentication authentication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return tenantService.listMyTenants(actor, Math.max(page, 0), boundedSize);
    }

    @GetMapping("/{tenantId}")
    public TenantRecord getTenant(
            Authentication authentication,
            @PathVariable UUID tenantId) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.getTenant(actor, tenantId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{tenantId}/access-context")
    public TenantAccessContextResponse getAccessContext(
            Authentication authentication,
            @PathVariable UUID tenantId) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.getAccessContext(actor, tenantId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PatchMapping("/{tenantId}")
    public TenantRecord updateTenant(
            Authentication authentication,
            @PathVariable UUID tenantId,
            @Valid @RequestBody UpdateTenantRequest request) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.updateTenant(actor, tenantId, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/{tenantId}/suspend")
    public TenantRecord suspendTenant(
            Authentication authentication,
            @PathVariable UUID tenantId) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.suspendTenant(actor, tenantId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/{tenantId}/activate")
    public TenantRecord activateTenant(
            Authentication authentication,
            @PathVariable UUID tenantId) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.activateTenant(actor, tenantId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/{tenantId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public TenantMemberRecord addMember(
            Authentication authentication,
            @PathVariable UUID tenantId,
            @Valid @RequestBody AddMemberRequest request) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return tenantService.addMember(actor, tenantId, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{tenantId}/members")
    public PagedResponse<TenantMemberRecord> listMembers(
            Authentication authentication,
            @PathVariable UUID tenantId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return tenantService.listMembers(actor, tenantId, Math.max(page, 0), boundedSize,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @DeleteMapping("/{tenantId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(
            Authentication authentication,
            @PathVariable UUID tenantId,
            @PathVariable String userId) {
        ActorPrincipal actor = principalExtractor.extract(authentication);
        tenantService.removeMember(actor, tenantId, userId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}
