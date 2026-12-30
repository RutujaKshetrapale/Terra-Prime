package dev.terraprime.platform.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.junit5.PactVerificationSpringProvider;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.platform.domain.PlatformRole;
import dev.terraprime.platform.domain.TenantMemberRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.domain.TenantStatus;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@Provider("platform-core-service")
@PactFolder("../code-intelligence-service/target/pacts")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CodeIntelToPlatformCorePactProviderTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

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

    @MockitoBean
    private OpaClient opaClient;

    @TestConfiguration
    static class PactJwtConfig {
        @Bean
        @Primary
        JwtDecoder pactCodeIntelJwtDecoder() {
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
        when(opaClient.isAllowed(anyMap())).thenReturn(true);

        TenantRecord tenant = new TenantRecord(
                TENANT_ID, "acme", "Acme Corp", TenantStatus.ACTIVE, "MVP_PRO",
                Map.of(), "admin-1", 0L, Instant.now(), Instant.now());
        TenantMemberRecord member = new TenantMemberRecord(
                UUID.randomUUID(), TENANT_ID, "user-123", "admin@acme.local", "Org Admin",
                PlatformRole.ORG_ADMIN, "ACTIVE", Instant.now(), Instant.now());

        when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.findActiveMembership(TENANT_ID, "user-123")).thenReturn(Optional.of(member));
        when(teamRepository.findUserTeamIds(TENANT_ID, "user-123")).thenReturn(List.of());
    }

    @State("active tenant admin requests access context from code-intelligence-service")
    void accessContextState() {
    }

    @State("authenticated caller records code-intel domain audit event")
    void domainAuditState() {
    }

    @TestTemplate
    @ExtendWith(PactVerificationSpringProvider.class)
    void verifyPact(PactVerificationContext context, HttpRequest request) {
        request.addHeader("Authorization", "Bearer pact-verified-token");
        context.verifyInteraction();
    }
}