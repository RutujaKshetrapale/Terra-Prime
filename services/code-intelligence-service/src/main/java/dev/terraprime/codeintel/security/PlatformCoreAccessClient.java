package dev.terraprime.codeintel.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * REST client communicating with {@code platform-core-service} (ADR-002 compliant:
 * zero cross-schema PostgreSQL reads) while forwarding the caller's verified JWT.
 */
@Component
public class PlatformCoreAccessClient {

    private static final Logger log = LoggerFactory.getLogger(PlatformCoreAccessClient.class);

    private final RestClient restClient;

    public PlatformCoreAccessClient(
            @Value("${app.platform-core.base-url:http://localhost:8081}") String platformCoreBaseUrl) {
        this.restClient = RestClient.builder()
                .baseUrl(platformCoreBaseUrl)
                .build();
    }

    public TenantAccessContext fetchAccessContext(UUID tenantId, String bearerToken, String correlationId) {
        try {
            RestClient.RequestHeadersSpec<?> req = restClient.get()
                    .uri("/api/v1/tenants/{tenantId}/access-context", tenantId);
            applyAuthAndCorrelation(req, bearerToken, correlationId);
            TenantAccessContext context = req.retrieve().body(TenantAccessContext.class);
            if (context == null || !tenantId.equals(context.tenantId())) {
                throw new AccessDeniedException("Invalid tenant access context returned for tenant " + tenantId);
            }
            return context;
        } catch (RestClientResponseException ex) {
            throw new AccessDeniedException("Tenant access denied or tenant not accessible: " + tenantId, ex);
        } catch (AccessDeniedException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Failed to verify tenant access context with platform-core-service: {}", ex.getMessage());
            throw new AccessDeniedException("Unable to verify tenant membership (fail-closed): " + tenantId, ex);
        }
    }

    public void recordAuditEvent(
            UUID tenantId,
            String bearerToken,
            String correlationId,
            String action,
            String resourceType,
            String resourceId,
            String outcome,
            Map<String, Object> metadata) {
        if (bearerToken == null || bearerToken.isBlank()) {
            return;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tenantId", tenantId);
            body.put("action", action);
            body.put("resourceType", resourceType);
            body.put("resourceId", resourceId);
            body.put("outcome", outcome);
            body.put("metadata", metadata != null ? metadata : Map.of());

            RestClient.RequestBodySpec req = restClient.post()
                    .uri("/api/v1/audit-logs/events")
                    .contentType(MediaType.APPLICATION_JSON);
            applyAuthAndCorrelation(req, bearerToken, correlationId);
            req.body(body).retrieve().toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Failed to deliver audit event '{}' for tenant {} to platform-core-service: {}",
                    action, tenantId, ex.getMessage());
        }
    }

    private void applyAuthAndCorrelation(
            RestClient.RequestHeadersSpec<?> req,
            String bearerToken,
            String correlationId) {
        if (bearerToken != null && !bearerToken.isBlank()) {
            req.header("Authorization", "Bearer " + bearerToken);
        }
        if (correlationId != null && !correlationId.isBlank()) {
            req.header("X-Correlation-Id", correlationId);
        }
    }
}