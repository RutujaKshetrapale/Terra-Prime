package dev.terraprime.registry.service;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.cache.RegistryCacheService;
import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiType;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.repository.ApiRepository;
import dev.terraprime.registry.repository.ApiVersionRepository;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.repository.ServiceRepository;
import dev.terraprime.registry.security.RegistryAuthorizationService;
import dev.terraprime.registry.web.dto.CreateApiRequest;
import dev.terraprime.registry.web.dto.PagedResponse;
import dev.terraprime.registry.web.dto.RegistryOverviewResponse;
import dev.terraprime.registry.web.dto.UpdateApiRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ApiCatalogService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ServiceRepository serviceRepository;
    private final ApiRepository apiRepository;
    private final ApiVersionRepository apiVersionRepository;
    private final RegistryOutboxRepository outboxRepository;
    private final RegistryAuthorizationService authorizationService;
    private final RegistryCacheService cacheService;

    public ApiCatalogService(
            TenantJdbcExecutor tenantJdbcExecutor,
            ServiceRepository serviceRepository,
            ApiRepository apiRepository,
            ApiVersionRepository apiVersionRepository,
            RegistryOutboxRepository outboxRepository,
            RegistryAuthorizationService authorizationService,
            RegistryCacheService cacheService) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.serviceRepository = serviceRepository;
        this.apiRepository = apiRepository;
        this.apiVersionRepository = apiVersionRepository;
        this.outboxRepository = outboxRepository;
        this.authorizationService = authorizationService;
        this.cacheService = cacheService;
    }

    public ApiRecord createApi(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            CreateApiRequest request,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:create", Map.of(), correlationId);

        ApiType apiType = request.apiType() != null ? request.apiType() : ApiType.REST;
        ApiLifecycleStatus status = request.lifecycleStatus() != null
                ? request.lifecycleStatus()
                : ApiLifecycleStatus.DRAFT;

        ApiRecord created = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            var parentService = serviceRepository.findById(tenantId, request.serviceId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "Target service not found in tenant"));

            String normalizedSlug = request.slug().trim().toLowerCase();
            if (apiRepository.existsBySlug(tenantId, normalizedSlug)) {
                throw new IllegalStateException("API slug already exists in tenant: " + normalizedSlug);
            }
            UUID ownerTeamId = request.ownerTeamId() != null ? request.ownerTeamId() : parentService.ownerTeamId();
            String ownerContact = request.ownerContact() != null
                    ? request.ownerContact().trim()
                    : parentService.ownerContact();

            ApiRecord saved = apiRepository.insert(
                    tenantId,
                    parentService.id(),
                    request.name().trim(),
                    normalizedSlug,
                    request.description(),
                    apiType,
                    status,
                    ownerTeamId,
                    actor.userId(),
                    ownerContact,
                    actor.userId());

            outboxRepository.append(
                    tenantId,
                    "API",
                    saved.id(),
                    "ApiRegistered",
                    correlationId,
                    Map.of(
                            "apiId", saved.id().toString(),
                            "serviceId", saved.serviceId().toString(),
                            "slug", saved.slug(),
                            "apiType", saved.apiType().name(),
                            "lifecycleStatus", saved.lifecycleStatus().name()
                    ));
            return saved;
        });

        cacheService.invalidateApi(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "API_REGISTERED", "API", created.id().toString(),
                Map.of("slug", created.slug(), "serviceId", created.serviceId().toString()));
        return created;
    }

    public PagedResponse<ApiRecord> listApis(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID serviceId,
            String search,
            ApiLifecycleStatus status,
            ApiType apiType,
            String sortBy,
            String sortDir,
            int page,
            int size,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:read", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<ApiRecord> items = apiRepository.findAll(
                    tenantId, serviceId, search, status, apiType, sortBy, sortDir, page, size);
            long total = apiRepository.countAll(tenantId, serviceId, search, status, apiType);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public ApiRecord getApi(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:read",
                Map.of("resource_id", apiId.toString()), correlationId);

        String cacheKey = cacheService.apiKey(tenantId, apiId);
        return cacheService.getOrCompute(cacheKey, new TypeReference<>() {}, () ->
                tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                        apiRepository.findById(tenantId, apiId)
                                .orElseThrow(() -> new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "API not found"))));
    }

    public ApiRecord updateApi(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            UpdateApiRequest request,
            String correlationId) {

        ApiRecord existing = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                apiRepository.findById(tenantId, apiId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "API not found")));

        Map<String, Object> baseAttrs = new LinkedHashMap<>();
        baseAttrs.put("resource_id", existing.id().toString());
        baseAttrs.put("owner_user_id", existing.ownerUserId());
        if (existing.ownerTeamId() != null) {
            baseAttrs.put("owner_team_id", existing.ownerTeamId().toString());
        }

        boolean hasMetadataChange = request.name() != null || request.description() != null
                || request.ownerTeamId() != null || request.ownerContact() != null;
        boolean hasLifecycleChange = request.lifecycleStatus() != null
                && request.lifecycleStatus() != existing.lifecycleStatus();

        if (!hasMetadataChange && !hasLifecycleChange) {
            return existing;
        }

        if (hasMetadataChange) {
            authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:update",
                    baseAttrs, correlationId);
        }
        if (hasLifecycleChange) {
            Map<String, Object> lifecycleAttrs = new LinkedHashMap<>(baseAttrs);
            lifecycleAttrs.put("target_status", request.lifecycleStatus().name());
            authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:lifecycle",
                    lifecycleAttrs, correlationId);
            if (!existing.lifecycleStatus().canTransitionTo(request.lifecycleStatus())) {
                throw new IllegalStateException("Illegal API lifecycle transition from "
                        + existing.lifecycleStatus() + " to " + request.lifecycleStatus());
            }
        }

        ApiRecord updated = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            ApiRecord current = existing;
            long expectedVersion = request.version();

            if (hasMetadataChange) {
                current = apiRepository.updateMetadataWithOptimisticLock(
                        tenantId,
                        apiId,
                        expectedVersion,
                        request.name() != null ? request.name().trim() : null,
                        request.description(),
                        request.ownerTeamId(),
                        request.ownerContact());
                expectedVersion = current.version();
                outboxRepository.append(
                        tenantId,
                        "API",
                        current.id(),
                        "ApiUpdated",
                        correlationId,
                        Map.of(
                                "apiId", current.id().toString(),
                                "slug", current.slug(),
                                "version", current.version()
                        ));
            }

            if (hasLifecycleChange) {
                current = apiRepository.updateLifecycleWithOptimisticLock(
                        tenantId,
                        apiId,
                        expectedVersion,
                        request.lifecycleStatus());
                outboxRepository.append(
                        tenantId,
                        "API",
                        current.id(),
                        "ApiLifecycleChanged",
                        correlationId,
                        Map.of(
                                "apiId", current.id().toString(),
                                "slug", current.slug(),
                                "previousStatus", existing.lifecycleStatus().name(),
                                "newStatus", current.lifecycleStatus().name()
                        ));
            }
            return current;
        });

        cacheService.invalidateApi(tenantId);
        if (hasMetadataChange) {
            authorizationService.auditSuccess(
                    tenantId, bearerToken, correlationId,
                    "API_UPDATED", "API", updated.id().toString(),
                    Map.of("slug", updated.slug(), "version", updated.version()));
        }
        if (hasLifecycleChange) {
            authorizationService.auditSuccess(
                    tenantId, bearerToken, correlationId,
                    "API_LIFECYCLE_CHANGED", "API", updated.id().toString(),
                    Map.of(
                            "previousStatus", existing.lifecycleStatus().name(),
                            "newStatus", updated.lifecycleStatus().name()));
        }
        return updated;
    }

    public void deleteApi(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            Long version,
            String correlationId) {

        ApiRecord existing = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                apiRepository.findById(tenantId, apiId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "API not found")));

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:delete",
                Map.of("resource_id", existing.id().toString(), "owner_user_id", existing.ownerUserId()),
                correlationId);

        long expectedVersion = version != null ? version : existing.version();
        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            if (apiRepository.countVersionsForApi(tenantId, apiId) > 0) {
                throw new IllegalStateException(
                        "Cannot delete API with committed versions; historical specifications are immutable. Transition status to RETIRED instead.");
            }
            apiRepository.deleteById(tenantId, apiId, expectedVersion);
            return null;
        });

        cacheService.invalidateApi(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "API_DELETED", "API", existing.id().toString(),
                Map.of("slug", existing.slug()));
    }

    public RegistryOverviewResponse getOverview(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:api:read", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            long totalServices = serviceRepository.countAll(tenantId, null, null, null);
            long totalApis = apiRepository.countAll(tenantId, null, null, null, null);
            Map<String, Long> lifecycleDistribution = apiRepository.lifecycleCounts(tenantId);
            List<ApiRecord> recentApis = apiRepository.findRecent(tenantId, 5);
            List<ApiVersionRecord> recentUploads = apiVersionRepository.findRecentUploads(tenantId, 5);
            return new RegistryOverviewResponse(
                    totalServices, totalApis, lifecycleDistribution, recentApis, recentUploads);
        });
    }
}
