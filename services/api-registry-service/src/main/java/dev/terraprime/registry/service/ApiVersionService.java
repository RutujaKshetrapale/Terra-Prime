package dev.terraprime.registry.service;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.cache.RegistryCacheService;
import dev.terraprime.registry.domain.ApiEndpointRecord;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.openapi.OpenApiIngestionPipeline;
import dev.terraprime.registry.openapi.OpenApiIngestionResult;
import dev.terraprime.registry.openapi.OpenApiValidationException;
import dev.terraprime.registry.repository.ApiRepository;
import dev.terraprime.registry.repository.ApiVersionRepository;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.security.PlatformCoreAccessClient;
import dev.terraprime.registry.security.RegistryAuthorizationService;
import dev.terraprime.registry.web.dto.ApiSpecificationResponse;
import dev.terraprime.registry.web.dto.PagedResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@Service
public class ApiVersionService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ApiRepository apiRepository;
    private final ApiVersionRepository versionRepository;
    private final RegistryOutboxRepository outboxRepository;
    private final OpenApiIngestionPipeline ingestionPipeline;
    private final RegistryAuthorizationService authorizationService;
    private final PlatformCoreAccessClient platformCoreClient;
    private final RegistryCacheService cacheService;

    public ApiVersionService(
            TenantJdbcExecutor tenantJdbcExecutor,
            ApiRepository apiRepository,
            ApiVersionRepository versionRepository,
            RegistryOutboxRepository outboxRepository,
            OpenApiIngestionPipeline ingestionPipeline,
            RegistryAuthorizationService authorizationService,
            PlatformCoreAccessClient platformCoreClient,
            RegistryCacheService cacheService) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.apiRepository = apiRepository;
        this.versionRepository = versionRepository;
        this.outboxRepository = outboxRepository;
        this.ingestionPipeline = ingestionPipeline;
        this.authorizationService = authorizationService;
        this.platformCoreClient = platformCoreClient;
        this.cacheService = cacheService;
    }

    public ApiVersionRecord createVersion(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            String versionLabel,
            String rawSpecification,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:version:create",
                Map.of("resource_id", apiId.toString()), correlationId);

        String trimmedLabel = versionLabel.trim();
        OpenApiIngestionResult ingestion;
        try {
            ingestion = ingestionPipeline.ingest(rawSpecification);
        } catch (OpenApiValidationException ex) {
            platformCoreClient.recordAuditEvent(
                    tenantId, bearerToken, correlationId,
                    "API_VERSION_VALIDATION_FAILED", "API", apiId.toString(),
                    "FAILURE", Map.of("versionLabel", trimmedLabel, "errorCount", ex.getErrors().size()));
            throw ex;
        }

        ApiVersionRecord created = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            ApiRecord api = apiRepository.findById(tenantId, apiId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "API not found"));
            if (versionRepository.existsByApiAndLabel(tenantId, api.id(), trimmedLabel)) {
                throw new IllegalStateException(
                        "Version label '" + trimmedLabel + "' already exists for this API. Versions are immutable.");
            }
            ApiVersionRecord saved = versionRepository.insert(
                    tenantId, api.id(), trimmedLabel, ingestion, actor.userId());
            apiRepository.updateLatestVersionPointer(tenantId, api.id(), saved.id(), saved.versionLabel());

            outboxRepository.append(
                    tenantId,
                    "API_VERSION",
                    saved.id(),
                    "ApiVersionCreated",
                    correlationId,
                    Map.of(
                            "apiId", api.id().toString(),
                            "versionId", saved.id().toString(),
                            "versionLabel", saved.versionLabel(),
                            "sourceOpenApiVersion", saved.sourceOpenApiVersion(),
                            "canonicalOpenApiVersion", saved.canonicalOpenApiVersion(),
                            "contentHash", saved.contentHash(),
                            "endpointCount", saved.endpointCount()
                    ));
            return saved;
        });

        cacheService.invalidateApi(tenantId);
        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "API_VERSION_CREATED", "API_VERSION", created.id().toString(),
                Map.of(
                        "apiId", apiId.toString(),
                        "versionLabel", created.versionLabel(),
                        "sourceOpenApiVersion", created.sourceOpenApiVersion(),
                        "validationStatus", created.validationStatus().name(),
                        "contentHash", created.contentHash(),
                        "endpointCount", created.endpointCount()));
        return created;
    }

    public PagedResponse<ApiVersionRecord> listVersions(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            int page,
            int size,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:version:read",
                Map.of("resource_id", apiId.toString()), correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            if (apiRepository.findById(tenantId, apiId).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "API not found");
            }
            var items = versionRepository.findByApi(tenantId, apiId, page, size);
            long total = versionRepository.countByApi(tenantId, apiId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public ApiVersionRecord getVersion(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:version:read",
                Map.of("resource_id", versionId.toString()), correlationId);

        String cacheKey = cacheService.versionKey(tenantId, apiId, versionId);
        return cacheService.getOrCompute(cacheKey, new TypeReference<>() {}, () ->
                tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                        versionRepository.findById(tenantId, apiId, versionId)
                                .orElseThrow(() -> new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "API version not found"))));
    }

    public ApiSpecificationResponse getSpecification(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            boolean includeRaw,
            String correlationId) {

        ApiVersionRecord meta = getVersion(actor, bearerToken, tenantId, apiId, versionId, correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            String canonical = versionRepository.findSpecification(tenantId, apiId, versionId, false)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Specification not found"));
            String rawSource = includeRaw
                    ? versionRepository.findSpecification(tenantId, apiId, versionId, true).orElse(null)
                    : null;
            return new ApiSpecificationResponse(
                    meta.apiId(),
                    meta.id(),
                    meta.versionLabel(),
                    meta.sourceOpenApiVersion(),
                    meta.canonicalOpenApiVersion(),
                    meta.sourceFormat(),
                    meta.contentHash(),
                    canonical,
                    rawSource
            );
        });
    }

    public PagedResponse<ApiEndpointRecord> listEndpoints(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            String search,
            String method,
            Boolean deprecated,
            int page,
            int size,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "registry:endpoint:read",
                Map.of("resource_id", versionId.toString()), correlationId);

        String cacheKey = cacheService.endpointsKey(tenantId, apiId, versionId, search, method, deprecated, page, size);
        return cacheService.getOrCompute(cacheKey, new TypeReference<>() {}, () ->
                tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                    if (versionRepository.findById(tenantId, apiId, versionId).isEmpty()) {
                        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "API version not found");
                    }
                    var items = versionRepository.findEndpoints(
                            tenantId, apiId, versionId, search, method, deprecated, page, size);
                    long total = versionRepository.countEndpoints(
                            tenantId, apiId, versionId, search, method, deprecated);
                    return PagedResponse.of(items, page, size, total);
                }));
    }
}
