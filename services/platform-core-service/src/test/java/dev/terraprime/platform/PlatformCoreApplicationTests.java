package dev.terraprime.platform;

import dev.terraprime.platform.domain.PlatformRole;
import dev.terraprime.platform.domain.TenantMemberRecord;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.domain.TenantStatus;
import dev.terraprime.platform.repository.AuditLogRepository;
import dev.terraprime.platform.repository.TeamRepository;
import dev.terraprime.platform.repository.TenantMemberRepository;
import dev.terraprime.platform.repository.TenantRepository;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlatformCoreApplicationTests {

    @Autowired
    private MockMvc mockMvc;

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

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUpExecutor() {
        when(opaClient.isAllowed(any())).thenReturn(true);
        when(tenantJdbcExecutor.executeInTenant(any(UUID.class), any(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
        when(tenantJdbcExecutor.executeAsUser(anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
    }

    @Test
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Correlation-Id"));
    }

    @Test
    void protectedEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/platform/status"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/tenants"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "dev-user")
    void authenticatedStatusReturnsFoundationMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/platform/status")
                        .header("X-Correlation-Id", "test-corr-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", "test-corr-123"))
                .andExpect(jsonPath("$.service").value("platform-core-service"))
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void listMyTenantsReturnsPagedTenantsForAuthenticatedUser() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TenantRecord tenant = new TenantRecord(
                tenantId, "acme-corp", "Acme Corp", TenantStatus.ACTIVE,
                "MVP_PRO", Map.of(), "user-1", 0, Instant.now(), Instant.now());
        when(tenantRepository.findMyTenants(eq("user-1"), anyInt(), anyInt())).thenReturn(List.of(tenant));
        when(tenantRepository.countMyTenants("user-1")).thenReturn(1L);

        mockMvc.perform(get("/api/v1/tenants")
                        .with(jwt().jwt(j -> j.subject("user-1").claim("roles", List.of("VIEWER")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].slug").value("acme-corp"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void nonMemberCannotAccessOtherTenantEvenWithForgedHeader() throws Exception {
        UUID tenantB = UUID.randomUUID();
        TenantRecord tenantBRecord = new TenantRecord(
                tenantB, "globex", "Globex", TenantStatus.ACTIVE,
                "MVP_PRO", Map.of(), "bob", 0, Instant.now(), Instant.now());
        when(tenantRepository.findById(tenantB)).thenReturn(Optional.of(tenantBRecord));
        when(tenantMemberRepository.findActiveMembership(tenantB, "user-a")).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/tenants/" + tenantB)
                        .header("X-Tenant-Id", tenantB.toString())
                        .with(jwt().jwt(j -> j.subject("user-a").claim("roles", List.of("ORG_ADMIN")))))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidTenantSlugReturnsProblemDetailValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/tenants")
                        .with(jwt().jwt(j -> j.subject("admin-1").claim("roles", List.of("ORG_ADMIN"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"slug": "INVALID SLUG!", "name": "Bad"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Request validation failed"))
                .andExpect(jsonPath("$.errors.slug").exists());
    }
}
