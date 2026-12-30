package dev.terraprime.codeintel.secrets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves secrets from Google Secret Manager when a {@code sm://projects/.../secrets/.../versions/...}
 * reference is configured, or falls back to safe environment-injected configuration for local dev.
 * Secret values are never logged.
 */
@Component
public class CompositeSecretResolver implements SecretResolver {

    private static final Logger log = LoggerFactory.getLogger(CompositeSecretResolver.class);
    private static final Pattern SM_URI_PATTERN = Pattern.compile(
            "^sm://projects/([^/]+)/secrets/([^/]+)/versions/([^/]+)$");

    private final RestClient secretManagerClient;
    private final RestClient metadataClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public CompositeSecretResolver(ObjectMapper objectMapper) {
        this(
                RestClient.builder().baseUrl("https://secretmanager.googleapis.com").build(),
                RestClient.builder().baseUrl("http://metadata.google.internal").build(),
                objectMapper);
    }

    CompositeSecretResolver(
            RestClient secretManagerClient,
            RestClient metadataClient,
            ObjectMapper objectMapper) {
        this.secretManagerClient = secretManagerClient;
        this.metadataClient = metadataClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<String> resolveSecret(String inlineValue, String secretRef) {
        if (secretRef != null && !secretRef.isBlank()) {
            String trimmedRef = secretRef.trim();
            if (trimmedRef.startsWith("sm://")) {
                return fetchFromGcpSecretManager(trimmedRef);
            }
            if (trimmedRef.startsWith("env://")) {
                String envName = trimmedRef.substring("env://".length());
                String envVal = System.getenv(envName);
                if (envVal != null && !envVal.isBlank()) {
                    return Optional.of(normalizePemEscapes(envVal));
                }
            }
        }
        if (inlineValue != null && !inlineValue.isBlank()) {
            return Optional.of(normalizePemEscapes(inlineValue.trim()));
        }
        return Optional.empty();
    }

    private Optional<String> fetchFromGcpSecretManager(String secretRef) {
        Matcher matcher = SM_URI_PATTERN.matcher(secretRef);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid Secret Manager reference format; expected sm://projects/{project}/secrets/{secret}/versions/{version}");
        }
        String project = matcher.group(1);
        String secret = matcher.group(2);
        String version = matcher.group(3);
        try {
            String accessToken = resolveGcpAccessToken();
            String body = secretManagerClient.get()
                    .uri("/v1/projects/{project}/secrets/{secret}/versions/{version}:access",
                            project, secret, version)
                    .header("Authorization", "Bearer " + accessToken)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(body);
            String encoded = root.path("payload").path("data").asText("");
            if (encoded.isBlank()) {
                return Optional.empty();
            }
            String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            return Optional.of(normalizePemEscapes(decoded.trim()));
        } catch (Exception ex) {
            log.error("Failed to fetch secret reference {}/{}/{}", project, secret, version);
            throw new IllegalStateException("Unable to resolve secret from Google Secret Manager", ex);
        }
    }

    private String resolveGcpAccessToken() throws Exception {
        String envToken = System.getenv("GCP_ACCESS_TOKEN");
        if (envToken != null && !envToken.isBlank()) {
            return envToken.trim();
        }
        String tokenJson = metadataClient.get()
                .uri("/computeMetadata/v1/instance/service-accounts/default/token")
                .header("Metadata-Flavor", "Google")
                .retrieve()
                .body(String.class);
        JsonNode node = objectMapper.readTree(tokenJson);
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw new IllegalStateException("Missing access_token in GCP metadata server response");
        }
        return token;
    }

    private static String normalizePemEscapes(String value) {
        return value.replace("\\n", "\n");
    }
}