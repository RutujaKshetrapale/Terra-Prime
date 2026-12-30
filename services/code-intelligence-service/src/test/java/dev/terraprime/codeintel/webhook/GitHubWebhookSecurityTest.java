package dev.terraprime.codeintel.webhook;

import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.github.GitHubAppAuthenticator;
import dev.terraprime.codeintel.domain.InstallationStatus;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.domain.WebhookProcessingStatus;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.repository.WebhookDeliveryRepository;
import dev.terraprime.codeintel.security.WebhookTenantExecutor;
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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GitHubWebhookSecurityTest {

    private static final String WEBHOOK_SECRET = "test-webhook-secret-key-for-hmac-sha256";
    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID INSTALL_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID REPO_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WebhookTenantExecutor webhookTenantExecutor;

    @MockitoBean
    private WebhookDeliveryRepository deliveryRepository;

    @MockitoBean
    private GitHubInstallationRepository installationRepository;

    @MockitoBean
    private RepositoryCatalogRepository repositoryCatalogRepository;

    @MockitoBean
    private RepositoryScanJobRepository scanJobRepository;

    @MockitoBean
    private CodeIntelOutboxRepository outboxRepository;

    @MockitoBean
    private GitHubAppAuthenticator authenticator;

    private RepositoryRecord connectedRepo;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(webhookTenantExecutor.executeInWebhookIngestion(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(webhookTenantExecutor.executeInResolvedTenant(any(UUID.class), anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());

        connectedRepo = new RepositoryRecord(
                REPO_ID, TENANT_A, INSTALL_ID, ConnectorProvider.GITHUB, 55501L,
                "acme", "payments-api", "acme/payments-api", "Payments service",
                "main", RepositoryVisibility.PRIVATE, false, "https://github.com/acme/payments-api",
                false, Instant.now(), RepositoryConnectionStatus.CONNECTED, null,
                "admin-a", null, 0L, Instant.now(), Instant.now());

        when(installationRepository.resolveRouting(ConnectorProvider.GITHUB, 88801L))
                .thenReturn(Optional.of(new GitHubInstallationRepository.InstallationRouting(
                        INSTALL_ID, TENANT_A, InstallationStatus.ACTIVE, "https://api.github.com")));
        when(repositoryCatalogRepository.findByExternalId(TENANT_A, ConnectorProvider.GITHUB, 55501L))
                .thenReturn(Optional.of(connectedRepo));
        when(repositoryCatalogRepository.findByInstallationId(TENANT_A, INSTALL_ID))
                .thenReturn(List.of(connectedRepo));
    }

    @Test
    void rejectsMissingInvalidAndTamperedWebhookSignatures() throws Exception {
        String body = "{\"zen\":\"Keep it logically awesome.\"}";
        String validSig = sign(body);

        // Missing signature
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Invalid signature
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        // Tampered body with original signature
        String tampered = "{\"zen\":\"Tampered payload\"}";
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tampered))
                .andExpect(status().isUnauthorized());

        verify(scanJobRepository, never()).insert(any(), any(), any(), any(), any(), any(), any(), any(),
                anyList(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void rejectsOversizedAndMalformedWebhookPayloads() throws Exception {
        // Oversized (> 4096 bytes configured in application-test.yml)
        String oversized = "{\"data\":\"" + "a".repeat(5000) + "\"}";
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", sign(oversized))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversized))
                .andExpect(status().isPayloadTooLarge());

        // Malformed JSON with valid signature
        String malformed = "{not-valid-json";
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", sign(malformed))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(malformed))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifiesPushTriggersIncrementalScanAndPreventsDuplicateReplayDeliveries() throws Exception {
        String deliveryId = UUID.randomUUID().toString();
        // Deliberately include a forged tenant_id in payload to verify it is ignored
        String pushBody = """
                {
                  "tenant_id": "99999999-9999-9999-9999-999999999999",
                  "ref": "refs/heads/main",
                  "before": "1111111111111111111111111111111111111111",
                  "after": "2222222222222222222222222222222222222222",
                  "installation": { "id": 88801 },
                  "repository": { "id": 55501, "full_name": "acme/payments-api" },
                  "commits": [
                    { "modified": ["src/PaymentController.java"], "added": ["openapi.yaml"], "removed": [] }
                  ]
                }
                """;
        String sig = sign(pushBody);

        RepositoryScanJobRecord job = new RepositoryScanJobRecord(
                UUID.randomUUID(), TENANT_A, REPO_ID, ScanType.INCREMENTAL, "github-webhook",
                "2222222222222222222222222222222222222222",
                "1111111111111111111111111111111111111111",
                "main", null, List.of(), "webhook:" + deliveryId, deliveryId,
                ScanJobStatus.QUEUED, 5, 0, 3, "corr-1", Map.of(), null,
                0L, Instant.now(), null, null, Instant.now());

        when(deliveryRepository.tryRecordDelivery(eq(deliveryId), eq("GITHUB"), eq("push"), any(), eq(88801L), anyString()))
                .thenReturn(true)
                .thenReturn(false);
        when(scanJobRepository.findActiveDuplicate(any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(scanJobRepository.insert(eq(TENANT_A), eq(REPO_ID), eq(ScanType.INCREMENTAL),
                eq("github-webhook"), eq("2222222222222222222222222222222222222222"),
                eq("1111111111111111111111111111111111111111"), eq("main"), any(), anyList(),
                eq("webhook:" + deliveryId), eq(deliveryId), anyInt(), anyInt(), anyString()))
                .thenReturn(job);

        // First delivery -> Accepted + scan queued for TENANT_A (NOT forged 9999...)
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pushBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        verify(outboxRepository).append(eq(TENANT_A), eq("SCAN_JOB"), eq(job.id()),
                eq("RepositoryScanRequested"), anyString(), anyMap());

        // Replay / duplicate delivery -> 200 DUPLICATE_IGNORED and no second scan job created
        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pushBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE_IGNORED"));

        verify(scanJobRepository).insert(any(), any(), any(), any(), any(), any(), any(), any(),
                anyList(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void handlesUnsupportedEventInstallationDeletionAndRepositoryRemoval() throws Exception {
        String unsupportedDelivery = UUID.randomUUID().toString();
        String starBody = "{\"action\":\"created\",\"installation\":{\"id\":88801}}";
        when(deliveryRepository.tryRecordDelivery(eq(unsupportedDelivery), anyString(), eq("star"), any(), any(), anyString()))
                .thenReturn(true);

        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "star")
                        .header("X-GitHub-Delivery", unsupportedDelivery)
                        .header("X-Hub-Signature-256", sign(starBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(starBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("IGNORED_UNSUPPORTED"));
        verify(deliveryRepository).updateDeliveryStatus(
                eq(unsupportedDelivery), eq(null), eq(WebhookProcessingStatus.IGNORED_UNSUPPORTED), anyString());

        // Installation deleted event
        String deleteDelivery = UUID.randomUUID().toString();
        String deleteBody = "{\"action\":\"deleted\",\"installation\":{\"id\":88801}}";
        when(deliveryRepository.tryRecordDelivery(eq(deleteDelivery), anyString(), eq("installation"), eq("deleted"), eq(88801L), anyString()))
                .thenReturn(true);

        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "installation")
                        .header("X-GitHub-Delivery", deleteDelivery)
                        .header("X-Hub-Signature-256", sign(deleteBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(deleteBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        verify(authenticator).invalidateInstallationToken("https://api.github.com", 88801L);
        verify(installationRepository).updateStatus(TENANT_A, INSTALL_ID, InstallationStatus.DELETED);
        verify(repositoryCatalogRepository).updateStatusForInstallation(
                eq(TENANT_A), eq(INSTALL_ID), eq(RepositoryConnectionStatus.DISCONNECTED), anyString());
        verify(outboxRepository).append(eq(TENANT_A), eq("INSTALLATION"), eq(INSTALL_ID),
                eq("GitHubInstallationDisconnected"), anyString(), anyMap());

        // Repository removed from installation
        String removedDelivery = UUID.randomUUID().toString();
        String removedBody = "{\"action\":\"removed\",\"installation\":{\"id\":88801},\"repositories_removed\":[{\"id\":55501,\"full_name\":\"acme/payments-api\"}]}";
        when(deliveryRepository.tryRecordDelivery(eq(removedDelivery), anyString(), eq("installation_repositories"), eq("removed"), eq(88801L), anyString()))
                .thenReturn(true);

        mockMvc.perform(post("/webhooks/github")
                        .header("X-GitHub-Event", "installation_repositories")
                        .header("X-GitHub-Delivery", removedDelivery)
                        .header("X-Hub-Signature-256", sign(removedBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(removedBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        verify(repositoryCatalogRepository).updateStatus(
                eq(TENANT_A), eq(REPO_ID), eq(RepositoryConnectionStatus.ACCESS_REVOKED), anyString());
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(digest);
    }
}