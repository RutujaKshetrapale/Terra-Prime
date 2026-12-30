package dev.terraprime.codeintel.secrets;

import java.util.Optional;

/**
 * Resolves sensitive credentials (GitHub App private keys, webhook secrets)
 * from local environment configuration in development or Google Secret Manager in production.
 */
public interface SecretResolver {

    Optional<String> resolveSecret(String inlineValue, String secretRef);
}