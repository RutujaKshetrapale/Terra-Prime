package dev.terraprime.common.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Converts Keycloak JWT claims (realm_access.roles and top-level roles)
 * into Spring Security ROLE_ authorities.
 */
public class KeycloakJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Set<String> roles = extractRoles(jwt);
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        for (String role : roles) {
            String normalized = role.startsWith("ROLE_") ? role : "ROLE_" + role;
            authorities.add(new SimpleGrantedAuthority(normalized));
        }
        String principalName = jwt.getSubject();
        if (principalName == null || principalName.isBlank()) {
            principalName = jwt.getClaimAsString("preferred_username");
        }
        return new JwtAuthenticationToken(jwt, authorities, principalName);
    }

    public static Set<String> extractRoles(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> map) {
            Object rawRoles = map.get("roles");
            if (rawRoles instanceof Collection<?> col) {
                col.forEach(item -> roles.add(String.valueOf(item)));
            }
        }
        Object topLevelRoles = jwt.getClaims().get("roles");
        if (topLevelRoles instanceof Collection<?> col) {
            col.forEach(item -> roles.add(String.valueOf(item)));
        }
        return roles;
    }

    public static ActorPrincipal toActorPrincipal(Jwt jwt) {
        String userId = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        String displayName = jwt.getClaimAsString("name");
        if (displayName == null || displayName.isBlank()) {
            displayName = jwt.getClaimAsString("preferred_username");
        }
        if (email == null || email.isBlank()) {
            email = userId;
        }
        return new ActorPrincipal(userId, email, displayName != null ? displayName : userId, extractRoles(jwt));
    }

    public static ActorPrincipal fromAuthentication(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            return toActorPrincipal(jwtAuth.getToken());
        }
        Set<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a)
                .collect(Collectors.toSet());
        String name = authentication.getName();
        return new ActorPrincipal(name, name, name, roles);
    }

    public static String bearerTokenValue(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getTokenValue();
        }
        return null;
    }
}
