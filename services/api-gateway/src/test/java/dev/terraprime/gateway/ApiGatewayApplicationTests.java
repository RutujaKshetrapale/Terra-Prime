package dev.terraprime.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;
import java.util.List;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.csrf;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;

@SpringBootTest
@ActiveProfiles("test")
class ApiGatewayApplicationTests {

    @Autowired
    private ApplicationContext context;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        this.webTestClient = WebTestClient
                .bindToApplicationContext(context)
                .apply(springSecurity())
                .configureClient()
                .responseTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Test
    void healthAndGatewayStatusAreAccessibleAndEmitCsrfCookie() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();

        webTestClient.get().uri("/api/v1/gateway/status")
                .exchange()
                .expectStatus().isOk()
                .expectCookie().exists("XSRF-TOKEN")
                .expectBody()
                .jsonPath("$.service").isEqualTo("api-gateway")
                .jsonPath("$.stage").isEqualTo("stage-1-foundation");
    }

    @Test
    void unauthenticatedAuthMeAndProtectedRoutesReturnUnauthorized() {
        webTestClient.get().uri("/api/v1/auth/me")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get().uri("/api/v1/tenants")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void authenticatedJwtReturnsUserProfileWithoutExposingTokens() {
        webTestClient.mutateWith(mockJwt().jwt(jwt -> jwt
                        .subject("user-123")
                        .claim("email", "admin@acme.local")
                        .claim("preferred_username", "org-admin")
                        .claim("roles", List.of("ORG_ADMIN"))))
                .get().uri("/api/v1/auth/me")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.authenticated").isEqualTo(true)
                .jsonPath("$.userId").isEqualTo("user-123")
                .jsonPath("$.email").isEqualTo("admin@acme.local")
                .jsonPath("$.accessToken").doesNotExist()
                .jsonPath("$.refreshToken").doesNotExist();
    }

    @Test
    void logoutRequiresCsrfTokenAndInvalidatesSession() {
        webTestClient.mutateWith(mockJwt().jwt(jwt -> jwt.subject("user-123")))
                .post().uri("/api/v1/auth/logout")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.mutateWith(mockJwt().jwt(jwt -> jwt.subject("user-123")))
                .mutateWith(csrf())
                .post().uri("/api/v1/auth/logout")
                .exchange()
                .expectStatus().isOk()
                .expectCookie().maxAge("SESSION", Duration.ZERO)
                .expectBody()
                .jsonPath("$.loggedOut").isEqualTo(true);
    }

    @Test
    void pkceAuthorizationRedirectTargetsKeycloakWithCodeChallenge() {
        webTestClient.get().uri("/oauth2/authorization/keycloak")
                .exchange()
                .expectStatus().is3xxRedirection()
                .expectHeader().value("Location", loc -> {
                    org.assertj.core.api.Assertions.assertThat(loc)
                            .contains("code_challenge=")
                            .contains("code_challenge_method=S256")
                            .contains("response_type=code");
                });
    }

    @Test
    void repositoryAndScanRoutesRequireAuthenticationWhileGitHubWebhookBypassesOidcAndCsrf() {
        webTestClient.get().uri("/api/v1/repositories")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get().uri("/api/v1/scans")
                .exchange()
                .expectStatus().isUnauthorized();

        // /webhooks/github bypasses OIDC & CSRF (downstream HMAC-SHA256 authenticates it);
        // with no backend running on 8083 during Gateway unit tests, gateway attempts to proxy (5xx/502) rather than returning 401/403.
        webTestClient.post().uri("/webhooks/github")
                .bodyValue("{}")
                .exchange()
                .expectStatus().is5xxServerError();
    }
}
