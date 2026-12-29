package dev.terraprime.platform.service;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.platform.domain.PlatformRole;
import dev.terraprime.platform.domain.TenantMemberRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.domain.TenantStatus;
import dev.terraprime.platform.repository.AuditLogRepository;
import dev.terraprime.platform.repository.TeamRepository;
import dev.terraprime.platform.repository.TenantMemberRepository;
import dev.terraprime.platform.repository.TenantRepository;
import dev.terraprime.platform.security.OpaAuthorizationService;
import dev.terraprime.platform.web.dto.AddMemberRequest;
import dev.terraprime.platform.web.dto.CreateTenantRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
import dev.terraprime.platform.web.dto.TenantAccessContextResponse;
import dev.terraprime.platform.web.dto.UpdateTenantRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TenantService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final TenantRepository tenantRepository;
    private final TenantMemberRepository memberRepository;
    private final TeamRepository teamRepository;
    private final AuditLogRepository auditLogRepository;
    private final OpaAuthorizationService opaAuthorizationService;

    public TenantService(
            TenantJdbcExecutor tenantJdbcExecutor,
            TenantRepository tenantRepository,
            TenantMemberRepository memberRepository,
            TeamRepository teamRepository,
            AuditLogRepository auditLogRepository,
            OpaAuthorizationService opaAuthorizationService) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.tenantRepository = tenantRepository;
        this.memberRepository = memberRepository;
        this.teamRepository = teamRepository;
        this.auditLogRepository = auditLogRepository;
        this.opaAuthorizationService = opaAuthorizationService;
    }

    public TenantRecord createTenant(ActorPrincipal actor, CreateTenantRequest request, String correlationId) {
        opaAuthorizationService.authorizePlatformAction(actor, "tenant:create");
        UUID newTenantId = UUID.randomUUID();
        TenantStatus initialStatus = Boolean.TRUE.equals(request.startInProvisioning())
                ? TenantStatus.PROVISIONING
                : TenantStatus.ACTIVE;

        return tenantJdbcExecutor.executeInTenant(newTenantId, actor.userId(), () -> {
            if (tenantRepository.existsBySlug(request.slug())) {
                throw new IllegalStateException("Tenant slug already exists: " + request.slug());
            }
            String planTier = (request.planTier() != null && !request.planTier().isBlank())
                    ? request.planTier().trim()
                    : "MVP_PRO";
            TenantRecord created = tenantRepository.insert(
                    newTenantId,
                    request.slug().trim(),
                    request.name().trim(),
                    initialStatus,
                    planTier,
                    request.config(),
                    actor.userId());
            memberRepository.upsert(
                    newTenantId,
                    actor.userId(),
                    actor.email(),
                    actor.displayName(),
                    PlatformRole.ORG_ADMIN);
            auditLogRepository.append(
                    newTenantId,
                    actor.userId(),
                    "HUMAN",
                    "TENANT_CREATED",
                    "TENANT",
                    newTenantId.toString(),
                    "SUCCESS",
                    correlationId,
                    Map.of("slug", created.slug(), "status", created.status().name()));
            return created;
        });
    }

    public PagedResponse<TenantRecord> listMyTenants(ActorPrincipal actor, int page, int size) {
        opaAuthorizationService.authorizePlatformAction(actor, "tenant:list_own");
        return tenantJdbcExecutor.executeAsUser(actor.userId(), () -> {
            List<TenantRecord> items = tenantRepository.findMyTenants(actor.userId(), page, size);
            long total = tenantRepository.countMyTenants(actor.userId());
            return PagedResponse.of(items, page, size, total);
        });
    }

    public TenantRecord getTenant(ActorPrincipal actor, UUID tenantId, String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            TenantContextBundle bundle = loadAndAuthorize(actor, tenantId, "tenant:read", Map.of(), correlationId);
            return bundle.tenant();
        });
    }

    public TenantRecord updateTenant(
            ActorPrincipal actor,
            UUID tenantId,
            UpdateTenantRequest request,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            loadAndAuthorize(actor, tenantId, "tenant:update", Map.of(), correlationId);
            TenantRecord updated = tenantRepository.update(tenantId, request.name(), request.planTier(), request.config());
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    "TENANT_UPDATED",
                    "TENANT",
                    tenantId.toString(),
                    "SUCCESS",
                    correlationId,
                    Map.of("name", updated.name(), "planTier", updated.planTier()));
            return updated;
        });
    }

    public TenantRecord suspendTenant(ActorPrincipal actor, UUID tenantId, String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            TenantContextBundle bundle = loadAndAuthorize(actor, tenantId, "tenant:suspend", Map.of(), correlationId);
            if (bundle.tenant().status() != TenantStatus.ACTIVE) {
                throw new IllegalStateException("Only ACTIVE tenants can be suspended");
            }
            TenantRecord updated = tenantRepository.updateStatus(tenantId, TenantStatus.SUSPENDED);
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    "TENANT_SUSPENDED",
                    "TENANT",
                    tenantId.toString(),
                    "SUCCESS",
                    correlationId,
                    Map.of("previousStatus", bundle.tenant().status().name()));
            return updated;
        });
    }

    public TenantRecord activateTenant(ActorPrincipal actor, UUID tenantId, String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            TenantContextBundle bundle = loadAndAuthorize(actor, tenantId, "tenant:activate", Map.of(), correlationId);
            if (bundle.tenant().status() == TenantStatus.DEACTIVATED) {
                throw new IllegalStateException("DEACTIVATED tenants cannot be reactivated");
            }
            TenantRecord updated = tenantRepository.updateStatus(tenantId, TenantStatus.ACTIVE);
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    "TENANT_ACTIVATED",
                    "TENANT",
                    tenantId.toString(),
                    "SUCCESS",
                    correlationId,
                    Map.of("previousStatus", bundle.tenant().status().name()));
            return updated;
        });
    }

    public TenantMemberRecord addMember(
            ActorPrincipal actor,
            UUID tenantId,
            AddMemberRequest request,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            loadAndAuthorize(
                    actor,
                    tenantId,
                    "member:add",
                    Map.of("target_role", request.role().name()),
                    correlationId);
            var existing = memberRepository.findActiveMembership(tenantId, request.userId());
            TenantMemberRecord saved = memberRepository.upsert(
                    tenantId,
                    request.userId().trim(),
                    request.email().trim(),
                    request.displayName() != null ? request.displayName().trim() : request.email().trim(),
                    request.role());
            String auditAction = existing.isPresent() ? "MEMBER_ROLE_CHANGED" : "MEMBER_ADDED";
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    auditAction,
                    "TENANT_MEMBER",
                    saved.userId(),
                    "SUCCESS",
                    correlationId,
                    Map.of("role", saved.role().name(), "email", saved.email()));
            return saved;
        });
    }

    public PagedResponse<TenantMemberRecord> listMembers(
            ActorPrincipal actor,
            UUID tenantId,
            int page,
            int size,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            loadAndAuthorize(actor, tenantId, "member:list", Map.of(), correlationId);
            List<TenantMemberRecord> items = memberRepository.findActiveMembers(tenantId, page, size);
            long total = memberRepository.countActiveMembers(tenantId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public void removeMember(
            ActorPrincipal actor,
            UUID tenantId,
            String targetUserId,
            String correlationId) {
        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            loadAndAuthorize(actor, tenantId, "member:remove", Map.of(), correlationId);
            TenantMemberRecord target = memberRepository.findActiveMembership(tenantId, targetUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
            if (target.role() == PlatformRole.ORG_ADMIN && memberRepository.countActiveAdmins(tenantId) <= 1) {
                throw new IllegalStateException("Cannot remove the last ORG_ADMIN of a tenant");
            }
            memberRepository.markRemoved(tenantId, targetUserId);
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    "MEMBER_REMOVED",
                    "TENANT_MEMBER",
                    targetUserId,
                    "SUCCESS",
                    correlationId,
                    Map.of("previousRole", target.role().name()));
            return null;
        });
    }

    public TenantContextBundle loadAndAuthorize(
            ActorPrincipal actor,
            UUID tenantId,
            String action,
            Map<String, Object> resourceAttributes,
            String correlationId) {
        TenantRecord tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new AccessDeniedException("Tenant not accessible or does not exist"));
        TenantMemberRecord membership = memberRepository.findActiveMembership(tenantId, actor.userId())
                .orElseThrow(() -> new AccessDeniedException("Actor is not an active member of this tenant"));
        opaAuthorizationService.authorizeTenantAction(actor, tenant, membership, action, resourceAttributes, correlationId);
        return new TenantContextBundle(tenant, membership);
    }

    public TenantAccessContextResponse getAccessContext(ActorPrincipal actor, UUID tenantId, String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            TenantContextBundle bundle = loadAndAuthorize(actor, tenantId, "tenant:read", Map.of(), correlationId);
            List<UUID> teamIds = teamRepository.findUserTeamIds(tenantId, actor.userId());
            return new TenantAccessContextResponse(
                    bundle.tenant().id(),
                    bundle.tenant().slug(),
                    bundle.tenant().status().name(),
                    actor.userId(),
                    bundle.membership().role().name(),
                    teamIds != null ? teamIds : List.of());
        });
    }

    public record TenantContextBundle(TenantRecord tenant, TenantMemberRecord membership) {
    }
}
