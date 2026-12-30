package dev.terraprime.codeintel;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.InstallationStatus;
import dev.terraprime.codeintel.domain.RepositoryBranchRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.events.CodeIntelOutboxPoller;
import dev.terraprime.codeintel.events.PubSubTopicMapper;
import dev.terraprime.codeintel.events.PubSubTransport;
import dev.terraprime.codeintel.events.ScanCommandPubSubConsumer;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.ProcessedEventRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.security.PlatformCoreAccessClient;
import dev.terraprime.codeintel.security.TenantAccessContext;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CodeIntelControllersAndServicesTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID INSTALL_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID REPO_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID SCAN_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CodeIntelOutboxPoller outboxPoller;

    @Autowired
    private ScanCommandPubSubConsumer scanConsumer;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private TenantJdbcExecutor tenantJdbcExecutor;

    @MockitoBean
    private GitHubInstallationRepository installationRepository;

    @MockitoBean
    private RepositoryCatalogRepository repositoryCatalogRepository;

    @MockitoBean
    private RepositoryScanJobRepository scanJobRepository;

    @MockitoBean
    private CodeIntelOutboxRepository outboxRepository;

    @MockitoBean
    private ProcessedEventRepository processedEventRepository;

    @MockitoBean
    private PlatformCoreAccessClient platformCoreAccessClient;

    @MockitoBean
    private OpaClient opaClient;

    @MockitoBean
    private PubSubTransport pubSubTransport;

    private GitHubInstallationRecord sampleInstall;
    private RepositoryRecord sampleRepo;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tenantJdbcExecutor.executeInTenant(any(UUID.class), any(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());

        sampleInstall = new GitHubInstallationRecord(
                INSTALL_ID, TENANT_A, ConnectorProvider.SAMPLE, 990001L,
                "terra-prime-samples", "SAMPLE_ORG", "sample://local-fixtures",
                "ALL", Map.of("contents", "read"), InstallationStatus.ACTIVE,
                "admin-a", null, Instant.now(), 0L, Instant.now(), Instant.now());

        sampleRepo = new RepositoryRecord(
                REPO_ID, TENANT_A, INSTALL_ID, ConnectorProvider.SAMPLE, 9001001L,
                "terra-prime-samples", "acme-payments-service", "terra-prime-samples/acme-payments-service",
                "Sample payments service", "main", RepositoryVisibility.PRIVATE, false,
                "https://sample.terraprime.local/terra-prime-samples/acme-payments-service",
                true, Instant.now(), RepositoryConnectionStatus.CONNECTED, null,
                "admin-a", null, 0L, Instant.now(), Instant.now());

        when(platformCoreAccessClient.fetchAccessContext(eq(TENANT_A), any(), any()))
                .thenReturn(new TenantAccessContext(
                        TENANT_A, "acme", "ACTIVE", "admin-a", "ORG_ADMIN", List.of()));
        when(opaClient.isAllowed(anyMap())).thenReturn(true);
    }

    @Test
    void connectsSampleInstallationDiscoversRepositoriesSyncsAndDisconnects() throws Exception {
        when(installationRepository.isClaimedByOtherTenant(ConnectorProvider.SAMPLE, 990001L, TENANT_A))
                .thenReturn(false);
        when(installationRepository.upsert(eq(TENANT_A), eq(ConnectorProvider.SAMPLE), eq(990001L),
                anyString(), anyString(), anyString(), anyString(), anyMap(), eq(InstallationStatus.ACTIVE), eq("admin-a")))
                .thenReturn(sampleInstall);
        when(repositoryCatalogRepository.upsert(eq(TENANT_A), eq(INSTALL_ID), eq(ConnectorProvider.SAMPLE),
                any(), eq(RepositoryConnectionStatus.CONNECTED), eq("admin-a"), any()))
                .thenReturn(sampleRepo);

        mockMvc.perform(post("/api/v1/repositories/connections/github")
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"SAMPLE\",\"autoConnectRepositories\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.provider").value("SAMPLE"))
                .andExpect(jsonPath("$.accountLogin").value("terra-prime-samples"));

        verify(outboxRepository).append(eq(TENANT_A), eq("INSTALLATION"), eq(INSTALL_ID),
                eq("GitHubInstallationConnected"), any(), anyMap());

        // Sync repository
        when(repositoryCatalogRepository.findById(TENANT_A, REPO_ID)).thenReturn(Optional.of(sampleRepo));
        when(installationRepository.findById(TENANT_A, INSTALL_ID)).thenReturn(Optional.of(sampleInstall));
        when(repositoryCatalogRepository.updateAfterSync(eq(TENANT_A), eq(REPO_ID), any()))
                .thenReturn(Optional.of(sampleRepo));

        mockMvc.perform(post("/api/v1/repositories/{id}/sync", REPO_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sample").value(true))
                .andExpect(jsonPath("$.connectionStatus").value("CONNECTED"));

        // Disconnect repository
        mockMvc.perform(delete("/api/v1/repositories/{id}/connection", REPO_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN")))))
                .andExpect(status().isNoContent());

        verify(repositoryCatalogRepository).updateStatus(
                eq(TENANT_A), eq(REPO_ID), eq(RepositoryConnectionStatus.DISCONNECTED), anyString());
    }

    @Test
    void enforcesOpaDenyAndCrossTenantInstallationClaimRejection() throws Exception {
        // OPA denies VIEWER mutation
        when(opaClient.isAllowed(anyMap())).thenReturn(false);

        mockMvc.perform(post("/api/v1/repositories/connections/github")
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("viewer-a").claim("roles", List.of("VIEWER"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"SAMPLE\"}"))
                .andExpect(status().isForbidden());

        // Cross-tenant GitHub installation claim conflict (409)
        when(opaClient.isAllowed(anyMap())).thenReturn(true);
        when(installationRepository.isClaimedByOtherTenant(ConnectorProvider.GITHUB, 777001L, TENANT_A))
                .thenReturn(true);

        mockMvc.perform(post("/api/v1/repositories/connections/github")
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"GITHUB\",\"externalInstallationId\":777001}"))
                .andExpect(status().isConflict());
    }

    @Test
    void createsFullAndIncrementalScansValidatesCommitRangeHandlesIdempotencyAndCancellation() throws Exception {
        when(repositoryCatalogRepository.findById(TENANT_A, REPO_ID)).thenReturn(Optional.of(sampleRepo));
        when(installationRepository.findById(TENANT_A, INSTALL_ID)).thenReturn(Optional.of(sampleInstall));

        RepositoryScanJobRecord fullJob = new RepositoryScanJobRecord(
                SCAN_ID, TENANT_A, REPO_ID, ScanType.FULL, "admin-a",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001", null, "main", null,
                List.of(), "idem-1", null, ScanJobStatus.QUEUED, 5, 0, 3, "corr-scan",
                Map.of(), null, 0L, Instant.now(), null, null, Instant.now());

        when(scanJobRepository.findByIdempotencyKey(TENANT_A, "idem-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(fullJob));
        when(scanJobRepository.findActiveDuplicate(any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(scanJobRepository.insert(eq(TENANT_A), eq(REPO_ID), eq(ScanType.FULL),
                eq("admin-a"), eq("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001"), eq(null),
                eq("main"), eq(null), anyList(), eq("idem-1"), eq(null), eq(5), eq(3), any()))
                .thenReturn(fullJob);

        // 1. Full scan created
        mockMvc.perform(post("/api/v1/repositories/{id}/scans", REPO_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .header("Idempotency-Key", "idem-1")
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scanType\":\"FULL\",\"branch\":\"main\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(SCAN_ID.toString()))
                .andExpect(jsonPath("$.scanType").value("FULL"))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        // 2. Idempotent replay returns existing job without creating duplicate
        mockMvc.perform(post("/api/v1/repositories/{id}/scans", REPO_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .header("Idempotency-Key", "idem-1")
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scanType\":\"FULL\",\"branch\":\"main\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(SCAN_ID.toString()));

        verify(scanJobRepository, times(1)).insert(any(), any(), any(), any(), any(), any(), any(),
                any(), anyList(), any(), any(), anyInt(), anyInt(), any());

        // 3. Invalid commit range for incremental scan rejected (400)
        mockMvc.perform(post("/api/v1/repositories/{id}/scans", REPO_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scanType": "INCREMENTAL",
                                  "branch": "feat/idempotency-headers",
                                  "baseCommitSha": "invalid-sha",
                                  "requestedCommitSha": "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60002"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // 4. Cancel QUEUED scan job
        RepositoryScanJobRecord cancelled = new RepositoryScanJobRecord(
                SCAN_ID, TENANT_A, REPO_ID, ScanType.FULL, "admin-a",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001", null, "main", null,
                List.of(), "idem-1", null, ScanJobStatus.CANCELLED, 5, 0, 3, "corr-scan",
                Map.of(), "Cancelled by user admin-a", 1L, Instant.now(), null, Instant.now(), Instant.now());

        when(scanJobRepository.findById(TENANT_A, SCAN_ID)).thenReturn(Optional.of(fullJob));
        when(scanJobRepository.markCancelled(eq(TENANT_A), eq(SCAN_ID), anyString()))
                .thenReturn(Optional.of(cancelled));

        mockMvc.perform(post("/api/v1/scans/{scanId}/cancel", SCAN_ID)
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void outboxPollerAndScanConsumerProcessOnceIdempotently() throws Exception {
        UUID eventId = UUID.randomUUID();
        String envelope = objectMapper.writeValueAsString(Map.of(
                "eventId", eventId.toString(),
                "eventType", "RepositoryScanRequested",
                "eventVersion", "1.0",
                "occurredAt", Instant.now().toString(),
                "tenantId", TENANT_A.toString(),
                "correlationId", "corr-pubsub-1",
                "producer", "code-intelligence-service",
                "payload", Map.of("scanJobId", SCAN_ID.toString())
        ));

        when(outboxRepository.fetchUnpublished(25)).thenReturn(List.of(
                new CodeIntelOutboxRepository.OutboxEventRow(
                        eventId, TENANT_A, "SCAN_JOB", SCAN_ID, "RepositoryScanRequested",
                        envelope, "corr-pubsub-1", 0)));

        int published = outboxPoller.relayBatch(25);
        assertThat(published).isEqualTo(1);
        verify(pubSubTransport).publish(eq(PubSubTopicMapper.TOPIC_SCAN_CMD), anyString(), eq(envelope), anyMap());
        verify(outboxRepository).markPublished(TENANT_A, eventId);

        // Consumer first delivery vs duplicate delivery
        RepositoryScanJobRecord queued = new RepositoryScanJobRecord(
                SCAN_ID, TENANT_A, REPO_ID, ScanType.FULL, "admin-a",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001", null, "main", null,
                List.of(), null, null, ScanJobStatus.QUEUED, 5, 0, 3, "corr-pubsub-1",
                Map.of(), null, 0L, Instant.now(), null, null, Instant.now());
        RepositoryScanJobRecord running = new RepositoryScanJobRecord(
                SCAN_ID, TENANT_A, REPO_ID, ScanType.FULL, "admin-a",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001", null, "main", null,
                List.of(), null, null, ScanJobStatus.RUNNING, 5, 1, 3, "corr-pubsub-1",
                Map.of(), null, 1L, Instant.now(), Instant.now(), null, Instant.now());
        RepositoryScanJobRecord completed = new RepositoryScanJobRecord(
                SCAN_ID, TENANT_A, REPO_ID, ScanType.FULL, "admin-a",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001", null, "main", null,
                List.of(), null, null, ScanJobStatus.COMPLETED, 5, 1, 3, "corr-pubsub-1",
                Map.of("stage", "stage-4-preparation-only", "astParsingImplemented", false),
                null, 2L, Instant.now(), Instant.now(), Instant.now(), Instant.now());

        when(processedEventRepository.tryMarkProcessed(eventId))
                .thenReturn(true)
                .thenReturn(false);
        when(scanJobRepository.findById(TENANT_A, SCAN_ID)).thenReturn(Optional.of(queued));
        when(scanJobRepository.transitionToRunning(TENANT_A, SCAN_ID)).thenReturn(Optional.of(running));
        when(repositoryCatalogRepository.findById(TENANT_A, REPO_ID)).thenReturn(Optional.of(sampleRepo));
        when(installationRepository.findById(TENANT_A, INSTALL_ID)).thenReturn(Optional.of(sampleInstall));
        when(scanJobRepository.markCompleted(eq(TENANT_A), eq(SCAN_ID), anyMap())).thenReturn(Optional.of(completed));

        assertThat(scanConsumer.processEnvelope(envelope)).isTrue();
        // Second delivery of same eventId must be skipped idempotently
        assertThat(scanConsumer.processEnvelope(envelope)).isFalse();
        verify(scanJobRepository, times(1)).transitionToRunning(TENANT_A, SCAN_ID);
    }

    @Test
    void rejectsForgedInstallCallbackState() throws Exception {
        when(installationRepository.consumeInstallState(TENANT_A, "bad-state", "admin-a"))
                .thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/repositories/connections/github/callback")
                        .header("X-Tenant-Id", TENANT_A.toString())
                        .with(jwt().jwt(j -> j.subject("admin-a").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"installationId\":88801,\"setupAction\":\"install\",\"state\":\"bad-state\"}"))
                .andExpect(status().isBadRequest());
    }
}