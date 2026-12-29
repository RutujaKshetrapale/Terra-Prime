package dev.terraprime.common.security;

import java.util.Set;

/**
 * Verified authenticated caller identity extracted from OIDC JWT claims.
 */
public record ActorPrincipal(
        String userId,
        String email,
        String displayName,
        Set<String> roles
) {
}
