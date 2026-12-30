package dev.terraprime.codeintel.contract;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import dev.terraprime.codeintel.security.PlatformCoreAccessClient;
import dev.terraprime.codeintel.security.TenantAccessContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "platform-core-service", pactVersion = PactSpecVersion.V4)
class PlatformCoreCodeIntelContractConsumerTest {

    private static final String TENANT_ID = "11111111-1111-1111-1111-111111111111";

    @Pact(consumer = "code-intelligence-service")
    public V4Pact accessContextPact(PactDslWithProvider builder) {
        return builder
                .given("active tenant admin requests access context from code-intelligence-service")
                .uponReceiving("GET tenant access context from code-intelligence-service")
                .path("/api/v1/tenants/" + TENANT_ID + "/access-context")
                .method("GET")
                .headers(Map.of("X-Correlation-Id", "corr-ci-pact-001"))
                .willRespondWith()
                .status(200)
                .headers(Map.of("Content-Type", "application/json"))
                .body("""
                        {
                          "tenantId": "11111111-1111-1111-1111-111111111111",
                          "tenantSlug": "acme",
                          "tenantStatus": "ACTIVE",
                          "userId": "user-123",
                          "tenantRole": "ORG_ADMIN",
                          "teamIds": []
                        }
                        """)
                .toPact(V4Pact.class);
    }

    @Pact(consumer = "code-intelligence-service")
    public V4Pact domainAuditPact(PactDslWithProvider builder) {
        return builder
                .given("authenticated caller records code-intel domain audit event")
                .uponReceiving("POST domain audit event from code-intelligence-service")
                .path("/api/v1/audit-logs/events")
                .method("POST")
                .headers(Map.of(
                        "Content-Type", "application/json",
                        "X-Correlation-Id", "corr-ci-pact-002"
                ))
                .body("""
                        {
                          "tenantId": "11111111-1111-1111-1111-111111111111",
                          "action": "SCAN_JOB_REQUESTED",
                          "resourceType": "SCAN_JOB",
                          "resourceId": "22222222-2222-2222-2222-222222222222",
                          "outcome": "SUCCESS",
                          "metadata": {
                            "scanType": "FULL"
                          }
                        }
                        """)
                .willRespondWith()
                .status(202)
                .toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "accessContextPact")
    void codeIntelCanFetchTenantAccessContext(MockServer mockServer) {
        PlatformCoreAccessClient client = new PlatformCoreAccessClient(mockServer.getUrl());
        TenantAccessContext ctx = client.fetchAccessContext(
                UUID.fromString(TENANT_ID), "jwt-placeholder", "corr-ci-pact-001");

        assertThat(ctx.tenantId().toString()).isEqualTo(TENANT_ID);
        assertThat(ctx.tenantStatus()).isEqualTo("ACTIVE");
        assertThat(ctx.tenantRole()).isEqualTo("ORG_ADMIN");
    }

    @Test
    @PactTestFor(pactMethod = "domainAuditPact")
    void codeIntelCanSubmitDomainAuditEvent(MockServer mockServer) {
        PlatformCoreAccessClient client = new PlatformCoreAccessClient(mockServer.getUrl());
        client.recordAuditEvent(
                UUID.fromString(TENANT_ID),
                "jwt-placeholder",
                "corr-ci-pact-002",
                "SCAN_JOB_REQUESTED",
                "SCAN_JOB",
                "22222222-2222-2222-2222-222222222222",
                "SUCCESS",
                Map.of("scanType", "FULL"));
    }
}