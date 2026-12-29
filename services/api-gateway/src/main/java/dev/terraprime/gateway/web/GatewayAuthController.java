package dev.terraprime.gateway.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * BFF session endpoints for the React SPA.
 * Never returns raw OAuth2 access or refresh tokens to the browser.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class GatewayAuthController {

    private final WebClient webClient;
    private final ServerOAuth2AuthorizedClientRepository authorizedClientRepository;
    private final String keycloakLogoutEndpoint;
    private final String frontendUrl;
    private final boolean cookieSecure;

    public GatewayAuthController(
            ServerOAuth2AuthorizedClientRepository authorizedClientRepository,
            @Value("${PLATFORM_CORE_URL:http://localhost:8081}") String platformCoreUrl,
            @Value("${KEYCLOAK_LOGOUT_URI:http://localhost:8180/realms/terra-prime-local/protocol/openid-connect/logout}") String keycloakLogoutEndpoint,
            @Value("${app.frontend-url:http://localhost:5173}") String frontendUrl,
            @Value("${COOKIE_SECURE:false}") boolean cookieSecure) {
        this.authorizedClientRepository = authorizedClientRepository;
        this.webClient = WebClient.builder().baseUrl(platformCoreUrl).build();
        this.keycloakLogoutEndpoint = keycloakLogoutEndpoint;
        this.frontendUrl = frontendUrl;
        this.cookieSecure = cookieSecure;
    }

    @GetMapping("/me")
    public Mono<ResponseEntity<AuthUserResponse>> me(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
        }
        if (authentication instanceof OAuth2AuthenticationToken oauth2 && oauth2.getPrincipal() instanceof OidcUser oidc) {
            return Mono.just(ResponseEntity.ok(new AuthUserResponse(
                    true,
                    oidc.getSubject(),
                    oidc.getEmail() != null ? oidc.getEmail() : oidc.getPreferredUsername(),
                    oidc.getFullName() != null ? oidc.getFullName() : oidc.getPreferredUsername(),
                    extractRoles(oidc.getClaims())
            )));
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            var jwt = jwtAuth.getToken();
            return Mono.just(ResponseEntity.ok(new AuthUserResponse(
                    true,
                    jwt.getSubject(),
                    jwt.getClaimAsString("email"),
                    jwt.getClaimAsString("preferred_username"),
                    extractRoles(jwt.getClaims())
            )));
        }
        return Mono.just(ResponseEntity.ok(new AuthUserResponse(
                true,
                authentication.getName(),
                authentication.getName(),
                authentication.getName(),
                Set.of()
        )));
    }

    @PostMapping("/logout")
    public Mono<ResponseEntity<Map<String, Object>>> logout(
            ServerWebExchange exchange,
            Authentication authentication) {

        String correlationId = exchange.getRequest().getHeaders().getFirst("X-Correlation-Id");

        Mono<OAuth2AuthorizedClient> clientMono = authentication instanceof OAuth2AuthenticationToken
                ? authorizedClientRepository.loadAuthorizedClient("keycloak", authentication, exchange)
                : Mono.empty();

        Mono<Void> auditCall = clientMono
                .flatMap(client -> webClient.post()
                        .uri("/api/v1/audit-logs/auth-events")
                        .headers(h -> {
                            h.setBearerAuth(client.getAccessToken().getTokenValue());
                            if (correlationId != null) {
                                h.set("X-Correlation-Id", correlationId);
                            }
                        })
                        .bodyValue(Map.of(
                                "action", "AUTH_LOGOUT",
                                "outcome", "SUCCESS",
                                "actorId", authentication != null ? authentication.getName() : "unknown"
                        ))
                        .retrieve()
                        .toBodilessEntity()
                        .then())
                .onErrorResume(err -> Mono.empty());

        return auditCall
                .then(exchange.getSession().flatMap(org.springframework.web.server.WebSession::invalidate))
                .then(Mono.fromSupplier(() -> {
                    exchange.getResponse().addCookie(ResponseCookie.from("SESSION", "")
                            .path("/")
                            .httpOnly(true)
                            .secure(cookieSecure)
                            .sameSite("Lax")
                            .maxAge(0)
                            .build());
                    return ResponseEntity.ok(Map.of(
                            "loggedOut", true,
                            "keycloakLogoutUrl", keycloakLogoutEndpoint + "?post_logout_redirect_uri=" + frontendUrl + "/"
                    ));
                }));
    }

    private Set<String> extractRoles(Map<String, Object> claims) {
        Set<String> roles = new LinkedHashSet<>();
        Object rawRoles = claims.get("roles");
        if (rawRoles instanceof Collection<?> col) {
            col.forEach(item -> roles.add(String.valueOf(item)));
        }
        Object realmAccess = claims.get("realm_access");
        if (realmAccess instanceof Map<?, ?> map && map.get("roles") instanceof Collection<?> col) {
            col.forEach(item -> roles.add(String.valueOf(item)));
        }
        return roles;
    }

    public record AuthUserResponse(
            boolean authenticated,
            String userId,
            String email,
            String displayName,
            Set<String> roles
    ) {
    }
}
