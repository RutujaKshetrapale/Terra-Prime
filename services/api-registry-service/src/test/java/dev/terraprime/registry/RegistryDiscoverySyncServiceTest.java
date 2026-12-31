package dev.terraprime.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.cache.RegistryCacheService;
import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiType;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import dev.terraprime.registry.domain.ServiceRecord;
import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;
import dev.terraprime.registry.openapi.OpenApiCanonicalNormalizer;
import dev.terraprime.registry.openapi.OpenApiIngestionPipeline;
import dev.terraprime.registry.openapi.OpenApiRefValidator;
import dev.terraprime.registry.repository.ApiRepository;
import dev.terraprime.registry.repository.ApiVersionRepository;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.repository.ServiceRepository;
import dev.terraprime.registry.service.RegistryDiscoverySyncService;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncRequest;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RegistryDiscoverySyncServiceTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private TenantJdbcExecutor mockTenantJdbcExecutor;

    @Test
    void rejectsInternalDiscoverySyncWithMissingOrInvalidServiceToken() throws Exception {
        String body = """
                {
                  "repositoryId": "33333333-3333-3333-3333-333333333333",
                  "repositoryFullName": "acme/payments",
                  "serviceSlug": "payments",
                  "serviceName": "Payments",
                  "apiSlug": "payments-api",
                  "apiName": "Payments API",
                  "versionLabel": "main-abc12345",
                  "gitCommitSha": "abc12345",
                  "specSource": "EXTRACTED_AST",
                  "specification": "openapi: 3.1.0\\ninfo:\\n  title: Pay\\n  version: 1.0.0\\npaths: {}"
                }
                """;
        mockMvc.perform(post("/internal/v1/registry/discovered-apis")
                        .header("X-Tenant-Id", "11111111-1111-1111-1111-111111111111")
                        .header("X-Internal-Service-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @SuppressWarnings("unchecked")
    void preservesManualMetadataDetectsDuplicatesDeduplicatesAndPublishesApiDiscovered() {
        TenantJdbcExecutor txExec = mock(TenantJdbcExecutor.class);
        when(txExec.executeInTenant(any(UUID.class), anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());

        ServiceRepository serviceRepo = mock(ServiceRepository.class);
        ApiRepository apiRepo = mock(ApiRepository.class);
        ApiVersionRepository versionRepo = mock(ApiVersionRepository.class);
        RegistryOutboxRepository outboxRepo = mock(RegistryOutboxRepository.class);
        RegistryCacheService cacheService = mock(RegistryCacheService.class);

        ObjectMapper om = new ObjectMapper();
        OpenApiIngestionPipeline pipeline = new OpenApiIngestionPipeline(
                om, new OpenApiRefValidator(), new OpenApiCanonicalNormalizer(om), 2_097_152L);

        RegistryDiscoverySyncService syncService = new RegistryDiscoverySyncService(
                txExec, serviceRepo, apiRepo, versionRepo, outboxRepo, pipeline, cacheService);

        UUID tenantId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID apiId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        ServiceRecord manualService = new ServiceRecord(
                serviceId, tenantId, "User Managed Payments", "acme-payments-service",
                "Authoritative manual description", UUID.randomUUID(), "alice", "alice@acme.local",
                CriticalityTier.TIER_1, ServiceLifecycleStatus.ACTIVE, 3L, "alice",
                Instant.now(), Instant.now());

        ApiRecord manualApi = new ApiRecord(
                apiId, tenantId, serviceId, "User Managed Payments", "acme-payments-service",
                "Payments REST API", "acme-payments-service-api", "Manual API description",
                ApiType.REST, ApiLifecycleStatus.ACTIVE, manualService.ownerTeamId(),
                "alice", "alice@acme.local", null, null, 2L, "alice",
                Instant.now(), Instant.now());

        when(serviceRepo.findByRepositoryId(tenantId, repoId)).thenReturn(Optional.empty());
        when(serviceRepo.findBySlug(tenantId, "acme-payments-service")).thenReturn(Optional.of(manualService));
        when(apiRepo.findBySlug(tenantId, "acme-payments-service-api")).thenReturn(Optional.of(manualApi));
        when(versionRepo.findDuplicateEndpointCandidates(eq(tenantId), eq(apiId), anyList()))
                .thenReturn(List.of("POST /api/v1/payments already registered in API 'legacy-payments-api'"));
        when(versionRepo.findLatestByApi(tenantId, apiId)).thenReturn(Optional.empty());
        when(versionRepo.existsByApiAndLabel(tenantId, apiId, "main-a1b2c3d4")).thenReturn(false);

        ApiVersionRecord savedVersion = new ApiVersionRecord(
                versionId, tenantId, apiId, "main-a1b2c3d4", "3.1.0", "3.1.0",
                SpecFormat.JSON, "hash-123", ValidationStatus.VALID, List.of(), 1, true,
                "code-intelligence-service", Instant.now());
        when(versionRepo.insertDiscovered(
                eq(tenantId), eq(apiId), eq("main-a1b2c3d4"), any(),
                eq("a1b2c3d4"), eq("main"), eq("EXTRACTED_AST"), anyList(), eq("code-intelligence-service")))
                .thenReturn(savedVersion);

        String specJson = """
                {
                  "openapi": "3.1.0",
                  "info": { "title": "acme-payments-service", "version": "a1b2c3d4" },
                  "paths": {
                    "/api/v1/payments": {
                      "post": {
                        "operationId": "createPayment",
                        "responses": { "201": { "description": "Created" } }
                      }
                    }
                  }
                }
                """;

        DiscoveredApiSyncRequest req = new DiscoveredApiSyncRequest(
                repoId,
                "terra-prime-samples/acme-payments-service",
                "acme-payments-service",
                "acme-payments-service",
                "JAVA",
                "acme-payments-service-api",
                "acme-payments-service API",
                "main-a1b2c3d4",
                "a1b2c3d4",
                "main",
                "EXTRACTED_AST",
                specJson,
                List.of(Map.of("filePath", "PaymentController.java", "line", 30, "httpMethod", "POST", "path", "/api/v1/payments", "confidence", "HIGH")));

        DiscoveredApiSyncResponse resp = syncService.syncDiscoveredApi(
                tenantId, "code-intelligence-service", req, "corr-1");

        assertThat(resp.serviceId()).isEqualTo(serviceId);
        assertThat(resp.apiId()).isEqualTo(apiId);
        assertThat(resp.versionId()).isEqualTo(versionId);
        assertThat(resp.deduplicated()).isFalse();
        assertThat(resp.endpointCount()).isEqualTo(1);
        assertThat(resp.duplicateCandidates())
                .containsExactly("POST /api/v1/payments already registered in API 'legacy-payments-api'");

        // Manual service and API were preserved (never inserted or overwritten)
        verify(serviceRepo, never()).insertDiscovered(any(), any(), any(), any(), any(), any(), any(), any());
        verify(apiRepo, never()).insertDiscovered(any(), any(), any(), any(), any(), any(), any(), any());
        verify(outboxRepo).append(eq(tenantId), eq("API_VERSION"), eq(versionId), eq("ApiDiscovered"), eq("corr-1"), any());

        // Second sync with identical normalized spec deduplicates cleanly
        ApiVersionRecord matchingLatest = new ApiVersionRecord(
                versionId, tenantId, apiId, "main-a1b2c3d4", "3.1.0", "3.1.0",
                SpecFormat.JSON,
                pipeline.ingest(specJson).contentHash(),
                ValidationStatus.VALID, List.of(), 1, true,
                "code-intelligence-service", Instant.now());
        when(versionRepo.findLatestByApi(tenantId, apiId)).thenReturn(Optional.of(matchingLatest));

        DiscoveredApiSyncResponse dupResp = syncService.syncDiscoveredApi(
                tenantId, "code-intelligence-service", req, "corr-2");
        assertThat(dupResp.deduplicated()).isTrue();
        assertThat(dupResp.versionId()).isEqualTo(versionId);
    }
}
