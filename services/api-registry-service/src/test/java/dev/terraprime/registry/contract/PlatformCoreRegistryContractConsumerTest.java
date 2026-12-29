package dev.terraprime.registry.contract;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import dev.terraprime.registry.security.PlatformCoreAccessClient;
import dev.terraprime.registry.security.TenantAccessContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "platform-core-service", pactVersion = PactSpecVersion.V4)
class PlatformCoreRegistryContractConsumerTest {

    private static final String TENANT_ID = "11111111-1111-1111-1111-111111111111";

    @Pact(consumer = "api-registry-service")
    public V4Pact accessContextPact(PactDslWithProvider builder) {
        return builder
                .given("active tenant member requests access context")
                .uponReceiving("GET tenant access context from api-registry-service")
                .path("/api/v1/tenants/" + TENANT_ID + "/access-context")
                .method("GET")
                .headers(Map.of("X-Correlation-Id", "corr-reg-pact-001"))
                .willRespondWith()
                .status(200)
                .headers(Map.of("Content-Type", "application/json"))
                .body("""
                        {
                          "tenantId": "11111111-1111-1111-1111-111111111111",
                          "tenantSlug": "acme",
                          "tenantStatus": "ACTIVE",
                          "userId": "user-123",
                          "tenantRole": "ENGINEER",
                          "teamIds": []
                        }
                        """)
                .toPact(V4Pact.class);
    }

    @Pact(consumer = "api-registry-service")
    public V4Pact domainAuditPact(PactDslWithProvider builder) {
        return builder
                .given("authenticated caller records domain audit event")
                .uponReceiving("POST domain audit event from api-registry-service")
                .path("/api/v1/audit-logs/events")
                .method("POST")
                .headers(Map.of(
                        "Content-Type", "application/json",
                        "X-Correlation-Id", "corr-reg-pact-002"
                ))
                .body("""
                        {
                          "tenantId": "11111111-1111-1111-1111-111111111111",
                          "action": "SERVICE_REGISTERED",
                          "resourceType": "SERVICE",
                          "resourceId": "22222222-2222-2222-2222-222222222222",
                          "outcome": "SUCCESS",
                          "metadata": {
                            "slug": "payments-service"
                          }
                        }
                        """)
                .willRespondWith()
                .status(202)
                .toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "accessContextPact")
    void registryCanFetchTenantAccessContext(MockServer mockServer) {
        PlatformCoreAccessClient client = new PlatformCoreAccessClient(mockServer.getUrl());
        TenantAccessContext ctx = client.fetchAccessContext(
                UUID.fromString(TENANT_ID), "jwt-placeholder", "corr-reg-pact-001");

        assertThat(ctx.tenantId().toString()).isEqualTo(TENANT_ID);
        assertThat(ctx.tenantStatus()).isEqualTo("ACTIVE");
        assertThat(ctx.tenantRole()).isEqualTo("ENGINEER");
    }

    @Test
    @PactTestFor(pactMethod = "domainAuditPact")
    void registryCanSubmitDomainAuditEvent(MockServer mockServer) {
        PlatformCoreAccessClient client = new PlatformCoreAccessClient(mockServer.getUrl());
        client.recordAuditEvent(
                UUID.fromString(TENANT_ID),
                "jwt-placeholder",
                "corr-reg-pact-002",
                "SERVICE_REGISTERED",
                "SERVICE",
                "22222222-2222-2222-2222-222222222222",
                "SUCCESS",
                Map.of("slug", "payments-service"));
    }
}
