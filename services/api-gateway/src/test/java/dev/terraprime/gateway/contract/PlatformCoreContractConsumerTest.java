package dev.terraprime.gateway.contract;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "platform-core-service", pactVersion = PactSpecVersion.V4)
class PlatformCoreContractConsumerTest {

    @Pact(consumer = "api-gateway")
    public V4Pact authAuditEventPact(PactDslWithProvider builder) {
        return builder
                .given("authenticated caller records auth audit event")
                .uponReceiving("POST auth audit event from BFF gateway")
                .path("/api/v1/audit-logs/auth-events")
                .method("POST")
                .headers(Map.of(
                        "Content-Type", "application/json",
                        "X-Correlation-Id", "corr-pact-001"
                ))
                .body("""
                        {
                          "action": "AUTH_LOGOUT",
                          "outcome": "SUCCESS",
                          "actorId": "user-123"
                        }
                        """)
                .willRespondWith()
                .status(202)
                .toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "authAuditEventPact")
    void gatewayCanSendAuthAuditEventToPlatformCore(MockServer mockServer) {
        var response = RestClient.create(mockServer.getUrl())
                .post()
                .uri("/api/v1/audit-logs/auth-events")
                .header("X-Correlation-Id", "corr-pact-001")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "action", "AUTH_LOGOUT",
                        "outcome", "SUCCESS",
                        "actorId", "user-123"
                ))
                .retrieve()
                .toBodilessEntity();

        assertThat(response.getStatusCode().value()).isEqualTo(202);
    }
}
