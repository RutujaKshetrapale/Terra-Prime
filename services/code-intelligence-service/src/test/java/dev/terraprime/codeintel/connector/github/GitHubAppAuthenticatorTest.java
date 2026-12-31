package dev.terraprime.codeintel.connector.github;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorAuthenticationException;
import dev.terraprime.codeintel.connector.model.ConnectorAuthContext;
import dev.terraprime.codeintel.secrets.CompositeSecretResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitHubAppAuthenticatorTest {

    private static final String PKCS8_LABEL = String.join(" ", "PRIVATE", "KEY");
    private static final String PKCS1_LABEL = String.join(" ", "RSA", "PRIVATE", "KEY");

    private HttpServer stubServer;

    @AfterEach
    void tearDown() {
        if (stubServer != null) {
            stubServer.stop(0);
        }
    }

    @Test
    void generatesValidRs256AppJwtWithPkcs8Key() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        String pem = toPkcs8Pem(kp);
        Instant fixedNow = Instant.parse("2026-12-30T12:00:00Z");

        GitHubAppProperties props = propsWithKey(pem);
        GitHubAppAuthenticator auth = new GitHubAppAuthenticator(
                props,
                new CompositeSecretResolver(new ObjectMapper()),
                new ObjectMapper(),
                RestClient.builder(),
                Clock.fixed(fixedNow, ZoneOffset.UTC));

        String jwtString = auth.generateAppJwt();
        SignedJWT parsed = SignedJWT.parse(jwtString);

        assertThat(parsed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
        assertThat(parsed.verify(new RSASSAVerifier((RSAPublicKey) kp.getPublic()))).isTrue();
        assertThat(parsed.getJWTClaimsSet().getIssuer()).isEqualTo("424242");
        assertThat(parsed.getJWTClaimsSet().getIssueTime().toInstant()).isEqualTo(fixedNow.minusSeconds(60));
        assertThat(parsed.getJWTClaimsSet().getExpirationTime().toInstant()).isEqualTo(fixedNow.plusSeconds(540));
    }

    @Test
    void generatesValidRs256AppJwtWithPkcs1Key() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        String pem = toPkcs1Pem(kp);
        Instant fixedNow = Instant.parse("2026-12-30T12:00:00Z");

        GitHubAppAuthenticator auth = new GitHubAppAuthenticator(
                propsWithKey(pem),
                new CompositeSecretResolver(new ObjectMapper()),
                new ObjectMapper(),
                RestClient.builder(),
                Clock.fixed(fixedNow, ZoneOffset.UTC));

        String jwtString = auth.generateAppJwt();
        SignedJWT parsed = SignedJWT.parse(jwtString);

        assertThat(parsed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
        assertThat(parsed.verify(new RSASSAVerifier((RSAPublicKey) kp.getPublic()))).isTrue();
        assertThat(parsed.getJWTClaimsSet().getIssuer()).isEqualTo("424242");
        assertThat(parsed.getJWTClaimsSet().getIssueTime().toInstant()).isEqualTo(fixedNow.minusSeconds(60));
        assertThat(parsed.getJWTClaimsSet().getExpirationTime().toInstant()).isEqualTo(fixedNow.plusSeconds(540));
    }

    @Test
    void rejectsInvalidPemFormatInvalidBase64AndMissingSigningKey() {
        GitHubAppAuthenticator unsupportedPemAuth = new GitHubAppAuthenticator(
                propsWithKey("not-a-valid-pem-document"),
                new CompositeSecretResolver(new ObjectMapper()),
                new ObjectMapper());
        assertThatThrownBy(unsupportedPemAuth::generateAppJwt)
                .isInstanceOf(ConnectorAuthenticationException.class)
                .hasMessageContaining("Unsupported PEM key format");

        GitHubAppAuthenticator missingFooterAuth = new GitHubAppAuthenticator(
                propsWithKey(pemBoundary("BEGIN", PKCS8_LABEL) + "\nAQID"),
                new CompositeSecretResolver(new ObjectMapper()),
                new ObjectMapper());
        assertThatThrownBy(missingFooterAuth::generateAppJwt)
                .isInstanceOf(ConnectorAuthenticationException.class)
                .hasMessageContaining("Invalid GitHub App RSA private key");

        GitHubAppProperties badBase64Props = propsWithKey(wrapPem(PKCS8_LABEL, "not-valid-base64"));
        GitHubAppAuthenticator badBase64Auth = new GitHubAppAuthenticator(
                badBase64Props, new CompositeSecretResolver(new ObjectMapper()), new ObjectMapper());
        assertThatThrownBy(badBase64Auth::generateAppJwt)
                .isInstanceOf(ConnectorAuthenticationException.class)
                .hasMessageContaining("Invalid GitHub App RSA private key");

        GitHubAppProperties emptyProps = propsWithKey("");
        GitHubAppAuthenticator emptyAuth = new GitHubAppAuthenticator(
                emptyProps, new CompositeSecretResolver(new ObjectMapper()), new ObjectMapper());
        assertThatThrownBy(emptyAuth::generateAppJwt)
                .isInstanceOf(ConnectorAuthenticationException.class)
                .hasMessageContaining("not configured");

        GitHubAppProperties nullProps = propsWithKey(null);
        GitHubAppAuthenticator nullAuth = new GitHubAppAuthenticator(
                nullProps, new CompositeSecretResolver(new ObjectMapper()), new ObjectMapper());
        assertThatThrownBy(nullAuth::generateAppJwt)
                .isInstanceOf(ConnectorAuthenticationException.class)
                .hasMessageContaining("not configured");
    }

    @Test
    void cachesInstallationTokenRefreshesNearExpiryInvalidatesOnRevocationAndNeverLogsSecrets() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        String pem = toPkcs8Pem(kp);
        String rawPrivateKeyB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        AtomicInteger callCount = new AtomicInteger(0);
        AtomicInteger statusToReturn = new AtomicInteger(201);
        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-30T12:00:00Z"));

        stubServer = HttpServer.create(new InetSocketAddress(0), 0);
        stubServer.createContext("/app/installations/777/access_tokens", exchange -> {
            int count = callCount.incrementAndGet();
            int status = statusToReturn.get();
            if (status != 201) {
                byte[] err = "{\"message\":\"Installation suspended\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, err.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(err);
                }
                return;
            }
            Instant exp = clockRef.get().plusSeconds(3600);
            String body = "{\"token\":\"ghs_secret_token_" + count + "\",\"expires_at\":\"" + exp + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        stubServer.start();

        String baseUrl = "http://localhost:" + stubServer.getAddress().getPort();
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockRef.get();
            }
        };

        Logger authLogger = (Logger) LoggerFactory.getLogger(GitHubAppAuthenticator.class);
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        authLogger.addAppender(logAppender);

        try {
            GitHubAppAuthenticator auth = new GitHubAppAuthenticator(
                    propsWithKey(pem),
                    new CompositeSecretResolver(new ObjectMapper()),
                    new ObjectMapper(),
                    RestClient.builder(),
                    mutableClock);

            String appJwt = auth.generateAppJwt();

            ConnectorAuthContext first = auth.getInstallationAccessToken(baseUrl, 777L);
            assertThat(first.accessToken()).isEqualTo("ghs_secret_token_1");
            assertThat(first.toString()).doesNotContain("ghs_secret_token_1").contains("[REDACTED]");
            assertThat(auth.toString()).doesNotContain(rawPrivateKeyB64).doesNotContain("ghs_secret_token_1");

            // Cached hit within validity window
            ConnectorAuthContext cached = auth.getInstallationAccessToken(baseUrl, 777L);
            assertThat(cached.accessToken()).isEqualTo("ghs_secret_token_1");
            assertThat(callCount.get()).isEqualTo(1);

            // Advance within refresh margin (59 minutes 30 seconds -> 30s remaining < 60s margin)
            clockRef.set(clockRef.get().plusSeconds(3570));
            ConnectorAuthContext refreshed = auth.getInstallationAccessToken(baseUrl, 777L);
            assertThat(refreshed.accessToken()).isEqualTo("ghs_secret_token_2");
            assertThat(callCount.get()).isEqualTo(2);

            // Explicit invalidation + revoked installation response (403)
            auth.invalidateInstallationToken(baseUrl, 777L);
            statusToReturn.set(403);
            assertThatThrownBy(() -> auth.getInstallationAccessToken(baseUrl, 777L))
                    .isInstanceOf(ConnectorAccessRevokedException.class)
                    .hasMessageContaining("suspended, revoked, or missing");

            // Verify zero sensitive values leaked to logs across signing, caching, refresh, and revocation
            for (ILoggingEvent event : logAppender.list) {
                String msg = event.getFormattedMessage();
                assertThat(msg)
                        .doesNotContain(rawPrivateKeyB64)
                        .doesNotContain(appJwt)
                        .doesNotContain("ghs_secret_token_1")
                        .doesNotContain("ghs_secret_token_2");
            }
        } finally {
            authLogger.detachAppender(logAppender);
            logAppender.stop();
        }
    }

    private static GitHubAppProperties propsWithKey(String pem) {
        return new GitHubAppProperties(
                424242L,
                "terra-prime-test",
                pem,
                null,
                "webhook-secret",
                null,
                "https://api.github.com",
                "https://github.com",
                "http://localhost:5173/source-control/github/callback",
                60L,
                5242880L,
                600L);
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private static String toPkcs8Pem(KeyPair kp) {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(kp.getPrivate().getEncoded());
        return wrapPem(PKCS8_LABEL, b64);
    }

    private static String toPkcs1Pem(KeyPair kp) {
        byte[] pkcs1 = extractPkcs1FromPkcs8(kp.getPrivate().getEncoded());
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(pkcs1);
        return wrapPem(PKCS1_LABEL, b64);
    }

    private static byte[] extractPkcs1FromPkcs8(byte[] pkcs8) {
        int[] offset = new int[]{0};
        expectTag(pkcs8, offset, 0x30);
        readDerLength(pkcs8, offset);
        expectTag(pkcs8, offset, 0x02);
        int verLen = readDerLength(pkcs8, offset);
        offset[0] += verLen;
        expectTag(pkcs8, offset, 0x30);
        int algLen = readDerLength(pkcs8, offset);
        offset[0] += algLen;
        expectTag(pkcs8, offset, 0x04);
        int keyLen = readDerLength(pkcs8, offset);
        byte[] pkcs1 = new byte[keyLen];
        System.arraycopy(pkcs8, offset[0], pkcs1, 0, keyLen);
        return pkcs1;
    }

    private static void expectTag(byte[] der, int[] offset, int expectedTag) {
        int actual = der[offset[0]++] & 0xFF;
        if (actual != expectedTag) {
            throw new IllegalArgumentException("Unexpected DER tag: 0x" + Integer.toHexString(actual));
        }
    }

    private static int readDerLength(byte[] der, int[] offset) {
        int first = der[offset[0]++] & 0xFF;
        if ((first & 0x80) == 0) {
            return first;
        }
        int numBytes = first & 0x7F;
        int len = 0;
        for (int i = 0; i < numBytes; i++) {
            len = (len << 8) | (der[offset[0]++] & 0xFF);
        }
        return len;
    }

    private static String wrapPem(String label, String body) {
        return pemBoundary("BEGIN", label) + "\n" + body + "\n" + pemBoundary("END", label);
    }

    private static String pemBoundary(String edge, String label) {
        return "-".repeat(5) + edge + " " + label + "-".repeat(5);
    }
}
