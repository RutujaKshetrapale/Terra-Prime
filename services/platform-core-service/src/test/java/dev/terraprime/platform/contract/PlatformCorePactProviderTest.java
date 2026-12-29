package dev.terraprime.platform.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.junit5.PactVerificationSpringProvider;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.platform.repository.AuditLogRepository;
import dev.terraprime.platform.repository.TeamRepository;
import dev.terraprime.platform.repository.TenantMemberRepository;
import dev.terraprime.platform.repository.TenantRepository;
import org.apache.hc.core5.http.HttpRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@Provider("platform-core-service")
@PactFolder("../api-gateway/target/pacts")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PlatformCorePactProviderTest {

    @LocalServerPort
    private int port;

    @MockitoBean
    private TenantJdbcExecutor tenantJdbcExecutor;

    @MockitoBean
    private TenantRepository tenantRepository;

    @MockitoBean
    private TenantMemberRepository tenantMemberRepository;

    @MockitoBean
    private TeamRepository teamRepository;

    @MockitoBean
    private AuditLogRepository auditLogRepository;

    @TestConfiguration
    static class PactJwtConfig {
        @Bean
        @Primary
        JwtDecoder pactJwtDecoder() {
            return token -> Jwt.withTokenValue(token)
                    .header("alg", "none")
                    .subject("user-123")
                    .claim("email", "admin@acme.local")
                    .claim("roles", List.of("ORG_ADMIN"))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(300))
                    .build();
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup(PactVerificationContext context) {
        context.setTarget(new HttpTestTarget("localhost", port));
        when(tenantJdbcExecutor.executeInTenant(any(UUID.class), any(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
        when(tenantJdbcExecutor.executeAsUser(anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
        when(tenantRepository.findMyTenants(anyString(), anyInt(), anyInt())).thenReturn(List.of());
    }

    @State("authenticated caller records auth audit event")
    void authAuditState() {
        // Provider ready with verified JWT and mocked persistence layer
    }

    @TestTemplate
    @ExtendWith(PactVerificationSpringProvider.class)
    void verifyPact(PactVerificationContext context, HttpRequest request) {
        request.addHeader("Authorization", "Bearer pact-verified-token");
        context.verifyInteraction();
    }
}
