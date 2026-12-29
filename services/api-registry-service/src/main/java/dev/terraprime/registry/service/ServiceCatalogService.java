package dev.terraprime.registry.service;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.cache.RegistryCacheService;
import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import dev.terraprime.registry.domain.ServiceRecord;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.repository.ServiceRepository;
import dev.terraprime.registry.security.RegistryAuthorizationService;
import dev.terraprime.registry.web.dto.CreateServiceRequest;
import dev.terraprime.registry.web.dto.PagedResponse;
import dev.terraprime.registry.web.dto.UpdateServiceRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ServiceCatalogService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ServiceRepository serviceRepository;
    private final RegistryOutboxRepository outboxRepository;
    private final RegistryAuthorizationService authorizationService;
    private final RegistryCacheService cacheService;

    public ServiceCatalogService(
            TenantJdbcExecutor tenantJdbcExecutor,
            ServiceRepository serviceRepository,
            RegistryOutboxRepository outboxRepository,
            RegistryAuthorizationService authorizationService,
            RegistryCacheService cacheService) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.serviceRepository = serviceRepository;
        this.outboxRepository = outboxRepository;
        this.authorizationService = authorizationService;
        this.cacheService = cacheService;
    }

    public ServiceRecord createService(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            CreateServiceRequest request,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:service:create", Map.of(), correlationId);

        CriticalityTier tier = request.criticalityTier() != null ? request.criticalityTier() : CriticalityTier.TIER_2;
        ServiceLifecycleStatus status = request.lifecycleStatus() != null
                ? request.lifecycleStatus()
                : ServiceLifecycleStatus.ACTIVE;

        ServiceRecord created = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            String normalizedSlug = request.slug().trim().toLowerCase();
            if (serviceRepository.existsBySlug(tenantId, normalizedSlug)) {
                throw new IllegalStateException("Service slug already exists in tenant: " + normalizedSlug);
            }
            ServiceRecord saved = serviceRepository.insert(
                    tenantId,
                    request.name().trim(),
                    normalizedSlug,
                    request.description(),
                    request.ownerTeamId(),
                    actor.userId(),
                    request.ownerContact() != null ? request.ownerContact().trim() : actor.email(),
                    tier,
                    status,
                    actor.userId());

            outboxRepository.append(
                    tenantId,
                    "SERVICE",
                    saved.id(),
                    "ServiceRegistered",
                    correlationId,
                    Map.of(
                            "serviceId", saved.id().toString(),
                            "slug", saved.slug(),
                            "name", saved.name(),
                            "criticalityTier", saved.criticalityTier().name(),
                            "lifecycleStatus", saved.lifecycleStatus().name()
                    ));
            return saved;
        });

        cacheService.invalidateService(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SERVICE_REGISTERED", "SERVICE", created.id().toString(),
                Map.of("slug", created.slug(), "criticalityTier", created.criticalityTier().name()));
        return created;
    }

    public PagedResponse<ServiceRecord> listServices(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            String search,
            ServiceLifecycleStatus status,
            CriticalityTier tier,
            int page,
            int size,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:service:read", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<ServiceRecord> items = serviceRepository.findAll(tenantId, search, status, tier, page, size);
            long total = serviceRepository.countAll(tenantId, search, status, tier);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public ServiceRecord getService(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID serviceId,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:service:read",
                Map.of("resource_id", serviceId.toString()), correlationId);

        String cacheKey = cacheService.serviceKey(tenantId, serviceId);
        return cacheService.getOrCompute(cacheKey, new TypeReference<>() {}, () ->
                tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                        serviceRepository.findById(tenantId, serviceId)
                                .orElseThrow(() -> new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "Service not found"))));
    }

    public ServiceRecord updateService(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID serviceId,
            UpdateServiceRequest request,
            String correlationId) {

        ServiceRecord existing = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                serviceRepository.findById(tenantId, serviceId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found")));

        Map<String, Object> resourceAttrs = new LinkedHashMap<>();
        resourceAttrs.put("resource_id", existing.id().toString());
        resourceAttrs.put("owner_user_id", existing.ownerUserId());
        if (existing.ownerTeamId() != null) {
            resourceAttrs.put("owner_team_id", existing.ownerTeamId().toString());
        }
        authorizationService.authorize(actor, bearerToken, tenantId, "registry:service:update",
                resourceAttrs, correlationId);

        if (request.lifecycleStatus() != null
                && !existing.lifecycleStatus().canTransitionTo(request.lifecycleStatus())) {
            throw new IllegalStateException("Illegal service lifecycle transition from "
                    + existing.lifecycleStatus() + " to " + request.lifecycleStatus());
        }

        ServiceRecord updated = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            ServiceRecord saved = serviceRepository.updateWithOptimisticLock(
                    tenantId,
                    serviceId,
                    request.version(),
                    request.name() != null ? request.name().trim() : null,
                    request.description(),
                    request.ownerTeamId(),
                    request.ownerContact(),
                    request.criticalityTier(),
                    request.lifecycleStatus());

            outboxRepository.append(
                    tenantId,
                    "SERVICE",
                    saved.id(),
                    "ServiceUpdated",
                    correlationId,
                    Map.of(
                            "serviceId", saved.id().toString(),
                            "slug", saved.slug(),
                            "lifecycleStatus", saved.lifecycleStatus().name(),
                            "version", saved.version()
                    ));
            return saved;
        });

        cacheService.invalidateService(tenantId);
        cacheService.invalidateApi(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SERVICE_UPDATED", "SERVICE", updated.id().toString(),
                Map.of("slug", updated.slug(), "lifecycleStatus", updated.lifecycleStatus().name()));
        return updated;
    }

    public void deleteService(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID serviceId,
            Long version,
            String correlationId) {

        ServiceRecord existing = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                serviceRepository.findById(tenantId, serviceId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found")));

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:service:delete",
                Map.of("resource_id", existing.id().toString(), "owner_user_id", existing.ownerUserId()),
                correlationId);

        long expectedVersion = version != null ? version : existing.version();
        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            if (serviceRepository.countApisForService(tenantId, serviceId) > 0) {
                throw new IllegalStateException(
                        "Cannot delete service while APIs are registered under it. Retire or remove APIs first.");
            }
            serviceRepository.deleteById(tenantId, serviceId, expectedVersion);
            return null;
        });

        cacheService.invalidateService(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SERVICE_DELETED", "SERVICE", existing.id().toString(),
                Map.of("slug", existing.slug()));
    }
}
