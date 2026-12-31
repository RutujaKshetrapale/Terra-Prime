package dev.terraprime.registry.service;

import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.cache.RegistryCacheService;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.domain.ServiceRecord;
import dev.terraprime.registry.openapi.OpenApiIngestionPipeline;
import dev.terraprime.registry.openapi.OpenApiIngestionResult;
import dev.terraprime.registry.repository.ApiRepository;
import dev.terraprime.registry.repository.ApiVersionRepository;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.repository.ServiceRepository;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncRequest;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Synchronizes deterministically extracted repository API contracts into {@code registry.*}.
 * Preserves manually registered service/API metadata, converts specifications to canonical
 * OpenAPI 3.1 IR, tracks source-code provenance, detects duplicate endpoint candidates,
 * and publishes {@code ApiDiscovered} through the transactional outbox.
 */
@Service
public class RegistryDiscoverySyncService {

    private static final Set<String> VALID_SPEC_SOURCES = Set.of(
            "EXTRACTED_AST", "REPO_OPENAPI", "MANUAL_UPLOAD");

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ServiceRepository serviceRepository;
    private final ApiRepository apiRepository;
    private final ApiVersionRepository versionRepository;
    private final RegistryOutboxRepository outboxRepository;
    private final OpenApiIngestionPipeline ingestionPipeline;
    private final RegistryCacheService cacheService;

    public RegistryDiscoverySyncService(
            TenantJdbcExecutor tenantJdbcExecutor,
            ServiceRepository serviceRepository,
            ApiRepository apiRepository,
            ApiVersionRepository versionRepository,
            RegistryOutboxRepository outboxRepository,
            OpenApiIngestionPipeline ingestionPipeline,
            RegistryCacheService cacheService) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.serviceRepository = serviceRepository;
        this.apiRepository = apiRepository;
        this.versionRepository = versionRepository;
        this.outboxRepository = outboxRepository;
        this.ingestionPipeline = ingestionPipeline;
        this.cacheService = cacheService;
    }

    public DiscoveredApiSyncResponse syncDiscoveredApi(
            UUID tenantId,
            String actorId,
            DiscoveredApiSyncRequest request,
            String correlationId) {

        String specSource = VALID_SPEC_SOURCES.contains(request.specSource())
                ? request.specSource()
                : "EXTRACTED_AST";

        OpenApiIngestionResult ingestion = ingestionPipeline.ingest(request.specification());

        DiscoveredApiSyncResponse response = tenantJdbcExecutor.executeInTenant(tenantId, actorId, () -> {
            // Preserve existing manually registered service if found by repositoryId or slug
            ServiceRecord service = serviceRepository.findByRepositoryId(tenantId, request.repositoryId())
                    .or(() -> serviceRepository.findBySlug(tenantId, request.serviceSlug()))
                    .orElseGet(() -> serviceRepository.insertDiscovered(
                            tenantId,
                            request.repositoryId(),
                            request.primaryLanguage(),
                            request.serviceName().trim(),
                            request.serviceSlug().trim().toLowerCase(),
                            "Discovered from repository " + request.repositoryFullName(),
                            actorId,
                            actorId));

            // Preserve existing manually registered API if found by slug
            ApiRecord api = apiRepository.findBySlug(tenantId, request.apiSlug())
                    .orElseGet(() -> apiRepository.insertDiscovered(
                            tenantId,
                            service.id(),
                            request.repositoryId(),
                            request.apiName().trim(),
                            request.apiSlug().trim().toLowerCase(),
                            "Discovered via Code Intelligence (" + specSource + ")",
                            actorId,
                            actorId));

            List<String> duplicateCandidates = versionRepository.findDuplicateEndpointCandidates(
                    tenantId, api.id(), ingestion.endpoints());
            List<String> warnings = new ArrayList<>(ingestion.warnings());
            for (String dup : duplicateCandidates) {
                warnings.add("DUPLICATE_CANDIDATE: " + dup);
            }

            Optional<ApiVersionRecord> latest = versionRepository.findLatestByApi(tenantId, api.id());
            if (latest.isPresent() && ingestion.contentHash().equals(latest.get().contentHash())) {
                return new DiscoveredApiSyncResponse(
                        service.id(),
                        api.id(),
                        latest.get().id(),
                        true,
                        latest.get().endpointCount(),
                        duplicateCandidates,
                        warnings);
            }

            String effectiveLabel = request.versionLabel().trim();
            if (versionRepository.existsByApiAndLabel(tenantId, api.id(), effectiveLabel)) {
                String suffix = "-" + ingestion.contentHash().substring(0, 8);
                int maxPrefix = Math.max(1, 80 - suffix.length());
                effectiveLabel = (effectiveLabel.length() > maxPrefix
                        ? effectiveLabel.substring(0, maxPrefix)
                        : effectiveLabel) + suffix;
            }

            ApiVersionRecord savedVersion = versionRepository.insertDiscovered(
                    tenantId,
                    api.id(),
                    effectiveLabel,
                    ingestion,
                    request.gitCommitSha(),
                    request.gitBranch(),
                    specSource,
                    request.sourceEvidence(),
                    actorId);
            apiRepository.updateLatestVersionPointer(tenantId, api.id(), savedVersion.id(), savedVersion.versionLabel());

            Map<String, Object> discoveredPayload = new LinkedHashMap<>();
            discoveredPayload.put("serviceId", service.id().toString());
            discoveredPayload.put("apiId", api.id().toString());
            discoveredPayload.put("versionId", savedVersion.id().toString());
            discoveredPayload.put("versionLabel", savedVersion.versionLabel());
            discoveredPayload.put("repositoryId", request.repositoryId().toString());
            discoveredPayload.put("gitCommitSha", request.gitCommitSha());
            discoveredPayload.put("specSource", specSource);
            discoveredPayload.put("contentHash", savedVersion.contentHash());
            discoveredPayload.put("endpointCount", savedVersion.endpointCount());
            discoveredPayload.put("duplicateCandidateCount", duplicateCandidates.size());

            outboxRepository.append(
                    tenantId,
                    "API_VERSION",
                    savedVersion.id(),
                    "ApiDiscovered",
                    correlationId,
                    discoveredPayload);

            return new DiscoveredApiSyncResponse(
                    service.id(),
                    api.id(),
                    savedVersion.id(),
                    false,
                    savedVersion.endpointCount(),
                    duplicateCandidates,
                    warnings);
        });

        cacheService.invalidateService(tenantId);
        cacheService.invalidateApi(tenantId);
        return response;
    }
}
