package dev.terraprime.codeintel.connector.model;

import dev.terraprime.codeintel.connector.ConnectorProvider;

import java.time.Instant;

/**
 * Short-lived provider authorization context.
 * Token value is intentionally masked in {@link #toString()} and must never be logged or serialized to clients.
 */
public record ConnectorAuthContext(
        ConnectorProvider provider,
        long externalInstallationId,
        String accessToken,
        Instant expiresAt
) {
    @Override
    public String toString() {
        return "ConnectorAuthContext[provider=" + provider
                + ", externalInstallationId=" + externalInstallationId
                + ", accessToken=[REDACTED], expiresAt=" + expiresAt + "]";
    }
}