package dev.terraprime.codeintel.webhook;

import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.secrets.SecretResolver;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Verifies GitHub {@code X-Hub-Signature-256} headers using HMAC-SHA256 and
 * constant-time byte array comparison ({@link MessageDigest#isEqual(byte[], byte[])}).
 */
@Component
public class WebhookSignatureVerifier {

    private static final String PREFIX = "sha256=";
    private static final HexFormat HEX = HexFormat.of();

    private final GitHubAppProperties properties;
    private final SecretResolver secretResolver;

    public WebhookSignatureVerifier(GitHubAppProperties properties, SecretResolver secretResolver) {
        this.properties = properties;
        this.secretResolver = secretResolver;
    }

    public boolean verifySignature(byte[] rawBody, String signatureHeader) {
        if (rawBody == null || signatureHeader == null || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }
        String hexDigest = signatureHeader.substring(PREFIX.length()).trim();
        if (hexDigest.length() != 64) {
            return false;
        }
        byte[] providedBytes;
        try {
            providedBytes = HEX.parseHex(hexDigest);
        } catch (IllegalArgumentException ex) {
            return false;
        }

        String secret = secretResolver.resolveSecret(properties.webhookSecret(), properties.webhookSecretRef())
                .orElse(null);
        if (secret == null || secret.isBlank()) {
            return false;
        }

        byte[] expectedBytes = computeHmacSha256(secret.getBytes(StandardCharsets.UTF_8), rawBody);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    public String computePayloadSha256Hex(byte[] rawBody) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(md.digest(rawBody != null ? rawBody : new byte[0]));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 digest unavailable", ex);
        }
    }

    private static byte[] computeHmacSha256(byte[] secretBytes, byte[] payloadBytes) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            return mac.doFinal(payloadBytes);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HmacSHA256", ex);
        }
    }
}