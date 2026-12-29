package dev.terraprime.platform.security;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

@Component
public class PrincipalExtractor {

    public ActorPrincipal extract(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            return KeycloakJwtAuthenticationConverter.toActorPrincipal(jwtAuth.getToken());
        }
        Set<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a)
                .collect(Collectors.toSet());
        String name = authentication.getName();
        return new ActorPrincipal(name, name, name, roles);
    }
}
