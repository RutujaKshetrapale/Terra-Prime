package dev.terraprime.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiType;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import dev.terraprime.registry.domain.ServiceRecord;
import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;
import dev.terraprime.registry.openapi.OpenApiIngestionResult;
import dev.terraprime.registry.repository.ApiRepository;
import dev.terraprime.registry.repository.ApiVersionRepository;
import dev.terraprime.registry.repository.RegistryOutboxRepository;
import dev.terraprime.registry.repository.ServiceRepository;
import dev.terraprime.registry.security.PlatformCoreAccessClient;
import dev.terraprime.registry.security.TenantAccessContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RegistryControllersAndServicesTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private TenantJdbcExecutor tenantJdbcExecutor;

    @MockitoBean
    private ServiceRepository serviceRepository;

    @MockitoBean
    private ApiRepository apiRepository;

    @MockitoBean
    private ApiVersionRepository apiVersionRepository;

    @MockitoBean
    private RegistryOutboxRepository outboxRepository;

    @MockitoBean
    private PlatformCoreAccessClient platformCoreClient;

    @MockitoBean
    private OpaClient opaClient;

    private UUID tenantId;
    private UUID serviceId;
    private UUID apiId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        tenantId = UUID.randomUUID();
        serviceId = UUID.randomUUID();
        apiId = UUID.randomUUID();

        when(tenantJdbcExecutor.executeInTenant(any(UUID.class), anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
        when(opaClient.isAllowed(anyMap())).thenReturn(true);
        when(platformCoreClient.fetchAccessContext(eq(tenantId), any(), any()))
                .thenReturn(new TenantAccessContext(tenantId, "acme", "ACTIVE", "eng-1", "ENGINEER", List.of()));
    }

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/services").header("X-Tenant-Id", tenantId.toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createServicePersistsOutboxAndRecordsAudit() throws Exception {
        ServiceRecord created = new ServiceRecord(
                serviceId, tenantId, "Payments Service", "payments-service", "Core ledger",
                null, "eng-1", "eng@acme.local", CriticalityTier.TIER_1, ServiceLifecycleStatus.ACTIVE,
                0L, "eng-1", Instant.now(), Instant.now());

        when(serviceRepository.existsBySlug(tenantId, "payments-service")).thenReturn(false);
        when(serviceRepository.insert(eq(tenantId), eq("Payments Service"), eq("payments-service"),
                any(), any(), eq("eng-1"), eq("eng@acme.local"), eq(CriticalityTier.TIER_1),
                eq(ServiceLifecycleStatus.ACTIVE), eq("eng-1"))).thenReturn(created);

        mockMvc.perform(post("/api/v1/services")
                        .with(jwt().jwt(j -> j.subject("eng-1").claim("email", "eng@acme.local"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", tenantId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Payments Service",
                                  "slug": "payments-service",
                                  "description": "Core ledger",
                                  "criticalityTier": "TIER_1"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("payments-service"))
                .andExpect(jsonPath("$.criticalityTier").value("TIER_1"));

        verify(outboxRepository).append(eq(tenantId), eq("SERVICE"), eq(serviceId),
                eq("ServiceRegistered"), any(), anyMap());
        verify(platformCoreClient).recordAuditEvent(eq(tenantId), any(), any(),
                eq("SERVICE_REGISTERED"), eq("SERVICE"), eq(serviceId.toString()), eq("SUCCESS"), anyMap());
    }

    @Test
    void rejectsDuplicateServiceSlugAndDeleteWhenApisExist() throws Exception {
        when(serviceRepository.existsBySlug(tenantId, "dup-svc")).thenReturn(true);
        mockMvc.perform(post("/api/v1/services")
                        .with(jwt().jwt(j -> j.subject("eng-1")).authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", tenantId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Dup", "slug": "dup-svc" }
                                """))
                .andExpect(status().isConflict());

        ServiceRecord existing = new ServiceRecord(
                serviceId, tenantId, "Payments", "payments", null,
                null, "admin-1", "admin@acme.local", CriticalityTier.TIER_1, ServiceLifecycleStatus.ACTIVE,
                0L, "admin-1", Instant.now(), Instant.now());
        when(serviceRepository.findById(tenantId, serviceId)).thenReturn(Optional.of(existing));
        when(serviceRepository.countApisForService(tenantId, serviceId)).thenReturn(1L);

        mockMvc.perform(delete("/api/v1/services/{serviceId}", serviceId)
                        .with(jwt().jwt(j -> j.subject("admin-1")).authorities(new SimpleGrantedAuthority("ROLE_ORG_ADMIN")))
                        .header("X-Tenant-Id", tenantId.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Operation Conflict"));
    }

    @Test
    void rejectsIllegalApiLifecycleTransitionWithProblemDetails() throws Exception {
        ApiRecord current = new ApiRecord(
                apiId, tenantId, serviceId, "Payments", "payments", "Payments REST", "payments-api",
                "desc", ApiType.REST, ApiLifecycleStatus.DRAFT, null, "eng-1", "eng@acme.local",
                null, null, 0L, "eng-1", Instant.now(), Instant.now());
        when(apiRepository.findById(tenantId, apiId)).thenReturn(Optional.of(current));

        mockMvc.perform(patch("/api/v1/apis/{apiId}", apiId)
                        .with(jwt().jwt(j -> j.subject("eng-1")).authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", tenantId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "lifecycleStatus": "DEPRECATED",
                                  "version": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Illegal API lifecycle transition from DRAFT to DEPRECATED"));
    }

    @Test
    void multipartOpenApiUploadNormalizesExtractsAndPublishesOutbox() throws Exception {
        ApiRecord current = new ApiRecord(
                apiId, tenantId, serviceId, "Payments", "payments", "Payments REST", "payments-api",
                "desc", ApiType.REST, ApiLifecycleStatus.ACTIVE, null, "eng-1", "eng@acme.local",
                null, null, 0L, "eng-1", Instant.now(), Instant.now());
        when(apiRepository.findById(tenantId, apiId)).thenReturn(Optional.of(current));
        when(apiVersionRepository.existsByApiAndLabel(tenantId, apiId, "1.0.0")).thenReturn(false);

        UUID versionId = UUID.randomUUID();
        when(apiVersionRepository.insert(eq(tenantId), eq(apiId), eq("1.0.0"), any(OpenApiIngestionResult.class), eq("eng-1")))
                .thenAnswer(inv -> {
                    OpenApiIngestionResult res = inv.getArgument(3);
                    return new ApiVersionRecord(
                            versionId, tenantId, apiId, "1.0.0",
                            res.sourceOpenApiVersion(), res.canonicalOpenApiVersion(),
                            res.sourceFormat(), res.contentHash(), res.validationStatus(),
                            res.warnings(), res.endpoints().size(), true, "eng-1", Instant.now());
                });

        byte[] yamlBytes = new ClassPathResource("fixtures/payments-v1-openapi-3.0.yaml")
                .getInputStream().readAllBytes();
        MockMultipartFile file = new MockMultipartFile(
                "file", "payments.yaml", "application/yaml", yamlBytes);

        mockMvc.perform(multipart("/api/v1/apis/{apiId}/versions", apiId)
                        .file(file)
                        .param("versionLabel", "1.0.0")
                        .with(jwt().jwt(j -> j.subject("eng-1")).authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", tenantId.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionLabel").value("1.0.0"))
                .andExpect(jsonPath("$.sourceOpenApiVersion").value("3.0.3"))
                .andExpect(jsonPath("$.canonicalOpenApiVersion").value("3.1.0"))
                .andExpect(jsonPath("$.endpointCount").value(3))
                .andExpect(jsonPath("$.latest").value(true));

        verify(apiRepository).updateLatestVersionPointer(tenantId, apiId, versionId, "1.0.0");
        verify(outboxRepository).append(eq(tenantId), eq("API_VERSION"), eq(versionId),
                eq("ApiVersionCreated"), any(), anyMap());
    }

    @Test
    void viewerDeniedOnCreateAndAuditedByAuthorizationService() throws Exception {
        when(platformCoreClient.fetchAccessContext(eq(tenantId), any(), any()))
                .thenReturn(new TenantAccessContext(tenantId, "acme", "ACTIVE", "viewer-1", "VIEWER", List.of()));
        when(opaClient.isAllowed(anyMap())).thenReturn(false);

        mockMvc.perform(post("/api/v1/services")
                        .with(jwt().jwt(j -> j.subject("viewer-1")).authorities(new SimpleGrantedAuthority("ROLE_VIEWER")))
                        .header("X-Tenant-Id", tenantId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Blocked Service", "slug": "blocked-svc" }
                                """))
                .andExpect(status().isForbidden());

        verify(platformCoreClient).recordAuditEvent(eq(tenantId), any(), any(),
                eq("registry:service:create"), eq("POLICY_DECISION"), anyString(), eq("DENIED"), anyMap());
    }

    @Test
    void forgedTenantHeaderRejectedWhenPlatformCoreDeniesMembership() throws Exception {
        UUID otherTenant = UUID.randomUUID();
        when(platformCoreClient.fetchAccessContext(eq(otherTenant), any(), any()))
                .thenThrow(new AccessDeniedException("Actor is not an active member of tenant"));

        mockMvc.perform(get("/api/v1/apis")
                        .with(jwt().jwt(j -> j.subject("eng-1")).authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", otherTenant.toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateVersionLabelIsRejectedWithConflict() throws Exception {
        ApiRecord current = new ApiRecord(
                apiId, tenantId, serviceId, "Payments", "payments", "Payments REST", "payments-api",
                "desc", ApiType.REST, ApiLifecycleStatus.ACTIVE, null, "eng-1", "eng@acme.local",
                null, null, 0L, "eng-1", Instant.now(), Instant.now());
        when(apiRepository.findById(tenantId, apiId)).thenReturn(Optional.of(current));
        when(apiVersionRepository.existsByApiAndLabel(tenantId, apiId, "1.0.0")).thenReturn(true);

        String spec = new String(new ClassPathResource("fixtures/ledger-v2-openapi-3.1.yaml")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/v1/apis/{apiId}/versions", apiId)
                        .with(jwt().jwt(j -> j.subject("eng-1")).authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))
                        .header("X-Tenant-Id", tenantId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "versionLabel", "1.0.0",
                                "specification", spec))))
                .andExpect(status().isConflict());
    }
}
