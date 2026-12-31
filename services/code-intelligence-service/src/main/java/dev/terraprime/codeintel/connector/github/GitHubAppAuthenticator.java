package dev.terraprime.codeintel.connector.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorAuthenticationException;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.connector.model.ConnectorAuthContext;
import dev.terraprime.codeintel.secrets.SecretResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.ByteArrayOutputStream;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generates RS256 GitHub App JWTs and exchanges them for short-lived installation access tokens.
 * Caches installation tokens in memory only until shortly before their GitHub expiry and supports
 * explicit invalidation upon revocation, suspension, or 401/403/404 responses.
 * Private keys, JWTs, and installation access tokens are never logged.
 */
@Component
public class GitHubAppAuthenticator {

    private static final Logger log = LoggerFactory.getLogger(GitHubAppAuthenticator.class);
    private static final String PEM_BOUNDARY_DASHES = "-".repeat(5);
    private static final String PKCS8_KEY_LABEL = String.join(" ", "PRIVATE", "KEY");
    private static final String PKCS1_KEY_LABEL = String.join(" ", "RSA", "PRIVATE", "KEY");
    private static final String PKCS8_HEADER = pemMarker("BEGIN", PKCS8_KEY_LABEL);
    private static final String PKCS8_FOOTER = pemMarker("END", PKCS8_KEY_LABEL);
    private static final String PKCS1_HEADER = pemMarker("BEGIN", PKCS1_KEY_LABEL);
    private static final String PKCS1_FOOTER = pemMarker("END", PKCS1_KEY_LABEL);

    private final GitHubAppProperties properties;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper;
    private final RestClient.Builder restClientBuilder;
    private final Clock clock;
    private final Map<TokenCacheKey, ConnectorAuthContext> tokenCache = new ConcurrentHashMap<>();

    @Autowired
    public GitHubAppAuthenticator(
            GitHubAppProperties properties,
            SecretResolver secretResolver,
            ObjectMapper objectMapper) {
        this(properties, secretResolver, objectMapper, RestClient.builder(), Clock.systemUTC());
    }

    GitHubAppAuthenticator(
            GitHubAppProperties properties,
            SecretResolver secretResolver,
            ObjectMapper objectMapper,
            RestClient.Builder restClientBuilder,
            Clock clock) {
        this.properties = properties;
        this.secretResolver = secretResolver;
        this.objectMapper = objectMapper;
        this.restClientBuilder = restClientBuilder;
        this.clock = clock;
    }

    /**
     * Generates a short-lived RS256 GitHub App JWT valid for up to 9 minutes (within GitHub's 10-minute ceiling).
     */
    public String generateAppJwt() {
        if (properties.appId() <= 0) {
            throw new ConnectorAuthenticationException("GITHUB_APP_ID must be configured with a positive integer");
        }
        String pem = secretResolver.resolveSecret(properties.privateKeyPem(), properties.privateKeySecretRef())
                .orElseThrow(() -> new ConnectorAuthenticationException(
                        "GitHub App private key is not configured. Provide via Secret Manager or local environment."));
        RSAPrivateKey privateKey = parseRsaPrivateKey(pem);

        Instant now = clock.instant();
        Instant issuedAt = now.minusSeconds(60);
        Instant expiresAt = now.plusSeconds(540);

        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .type(JOSEObjectType.JWT)
                    .build();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(String.valueOf(properties.appId()))
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(expiresAt))
                    .build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new ConnectorAuthenticationException("Failed to sign GitHub App JWT", ex);
        }
    }

    /**
     * Returns a valid installation access token, minting a new one if missing or near expiration.
     */
    public ConnectorAuthContext getInstallationAccessToken(String apiBaseUrl, long externalInstallationId) {
        String normalizedBase = normalizeBaseUrl(apiBaseUrl);
        TokenCacheKey key = new TokenCacheKey(normalizedBase, externalInstallationId);
        Instant now = clock.instant();
        ConnectorAuthContext cached = tokenCache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now.plusSeconds(properties.tokenRefreshMarginSeconds()))) {
            return cached;
        }

        ConnectorAuthContext minted = exchangeInstallationToken(normalizedBase, externalInstallationId);
        tokenCache.put(key, minted);
        return minted;
    }

    public void invalidateInstallationToken(String apiBaseUrl, long externalInstallationId) {
        tokenCache.remove(new TokenCacheKey(normalizeBaseUrl(apiBaseUrl), externalInstallationId));
    }

    public void clearCache() {
        tokenCache.clear();
    }

    private ConnectorAuthContext exchangeInstallationToken(String apiBaseUrl, long externalInstallationId) {
        String appJwt = generateAppJwt();
        try {
            String responseBody = restClientBuilder.clone()
                    .baseUrl(apiBaseUrl)
                    .build()
                    .post()
                    .uri("/app/installations/{installationId}/access_tokens", externalInstallationId)
                    .header("Authorization", "Bearer " + appJwt)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .retrieve()
                    .body(String.class);

            if (responseBody == null || responseBody.isBlank()) {
                throw new ConnectorAuthenticationException("Empty response from GitHub installation token endpoint");
            }
            JsonNode root = objectMapper.readTree(responseBody);
            String token = root.path("token").asText("");
            String expiresAtRaw = root.path("expires_at").asText("");
            if (token.isBlank()) {
                throw new ConnectorAuthenticationException("Missing installation access token in GitHub response");
            }
            Instant expiresAt = expiresAtRaw.isBlank()
                    ? clock.instant().plusSeconds(3600)
                    : Instant.parse(expiresAtRaw);
            return new ConnectorAuthContext(ConnectorProvider.GITHUB, externalInstallationId, token, expiresAt);
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == 401) {
                throw new ConnectorAuthenticationException(
                        "GitHub App JWT rejected by GitHub API (HTTP 401)", ex);
            }
            if (code == 403 || code == 404 || code == 422) {
                invalidateInstallationToken(apiBaseUrl, externalInstallationId);
                throw new ConnectorAccessRevokedException(
                        "GitHub installation " + externalInstallationId + " is suspended, revoked, or missing (HTTP " + code + ")",
                        ex);
            }
            if (code == 429 || code >= 500) {
                throw new ConnectorTransientException(
                        "Transient GitHub error exchanging installation token (HTTP " + code + ")", ex);
            }
            throw new ConnectorAuthenticationException(
                    "Unexpected GitHub response exchanging installation token (HTTP " + code + ")", ex);
        } catch (ConnectorAuthenticationException | ConnectorAccessRevokedException | ConnectorTransientException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Failed to parse or retrieve GitHub installation token for installation {}: {}",
                    externalInstallationId, ex.getMessage());
            throw new ConnectorTransientException("Failed to communicate with GitHub API for installation token", ex);
        }
    }

    static RSAPrivateKey parseRsaPrivateKey(String pem) {
        if (pem == null || pem.isBlank()) {
            throw new ConnectorAuthenticationException("GitHub App private key is empty");
        }
        try {
            String normalized = pem.replace("\r", "").trim();
            byte[] pkcs8Bytes;
            if (normalized.contains(PKCS8_HEADER)) {
                String base64 = extractPemBody(normalized, PKCS8_HEADER, PKCS8_FOOTER);
                pkcs8Bytes = Base64.getDecoder().decode(base64);
            } else if (normalized.contains(PKCS1_HEADER)) {
                String base64 = extractPemBody(normalized, PKCS1_HEADER, PKCS1_FOOTER);
                byte[] pkcs1Bytes = Base64.getDecoder().decode(base64);
                pkcs8Bytes = wrapPkcs1ToPkcs8(pkcs1Bytes);
            } else {
                throw new ConnectorAuthenticationException("Unsupported PEM key format; expected PKCS#8 or PKCS#1 RSA private key");
            }
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return (RSAPrivateKey) keyFactory.generatePrivate(new PKCS8EncodedKeySpec(pkcs8Bytes));
        } catch (ConnectorAuthenticationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ConnectorAuthenticationException("Invalid GitHub App RSA private key", ex);
        }
    }

    private static String extractPemBody(String normalized, String header, String footer) {
        int headerStart = normalized.indexOf(header);
        int bodyStart = headerStart + header.length();
        int footerStart = normalized.indexOf(footer, bodyStart);
        if (headerStart < 0 || footerStart < 0) {
            throw new ConnectorAuthenticationException("Invalid GitHub App RSA private key: missing PEM footer");
        }
        return normalized.substring(bodyStart, footerStart).replaceAll("\\s+", "");
    }

    private static String pemMarker(String boundary, String label) {
        return PEM_BOUNDARY_DASHES + boundary + " " + label + PEM_BOUNDARY_DASHES;
    }

    private static byte[] wrapPkcs1ToPkcs8(byte[] pkcs1Bytes) throws Exception {
        byte[] pkcs8VersionAndAlg = new byte[]{
                0x02, 0x01, 0x00, // INTEGER 0
                0x30, 0x0d, // SEQUENCE (13 bytes)
                0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, // rsaEncryption OID
                0x05, 0x00 // NULL
        };
        byte[] octetStringHeader = derLengthHeader((byte) 0x04, pkcs1Bytes.length);
        int innerTotalLen = pkcs8VersionAndAlg.length + octetStringHeader.length + pkcs1Bytes.length;
        byte[] seqHeader = derLengthHeader((byte) 0x30, innerTotalLen);

        ByteArrayOutputStream out = new ByteArrayOutputStream(seqHeader.length + innerTotalLen);
        out.write(seqHeader);
        out.write(pkcs8VersionAndAlg);
        out.write(octetStringHeader);
        out.write(pkcs1Bytes);
        return out.toByteArray();
    }

    private static byte[] derLengthHeader(byte tag, int length) {
        if (length < 128) {
            return new byte[]{tag, (byte) length};
        }
        int numBytes = 0;
        int tmp = length;
        while (tmp > 0) {
            numBytes++;
            tmp >>= 8;
        }
        byte[] header = new byte[2 + numBytes];
        header[0] = tag;
        header[1] = (byte) (0x80 | numBytes);
        for (int i = 0; i < numBytes; i++) {
            header[2 + numBytes - 1 - i] = (byte) ((length >> (8 * i)) & 0xFF);
        }
        return header;
    }

    private String normalizeBaseUrl(String apiBaseUrl) {
        String resolved = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? properties.apiBaseUrl() : apiBaseUrl.trim();
        return resolved.endsWith("/") ? resolved.substring(0, resolved.length() - 1) : resolved;
    }

    private record TokenCacheKey(String apiBaseUrl, long externalInstallationId) {
    }
}