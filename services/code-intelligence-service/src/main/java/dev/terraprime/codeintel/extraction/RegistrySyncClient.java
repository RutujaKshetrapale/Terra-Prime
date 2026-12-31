package dev.terraprime.codeintel.extraction;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.RegistrySyncProperties;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Synchronizes discovered API contracts into {@code api-registry-service} over its internal
 * service boundary (ADR-002 compliant: zero cross-schema SQL writes).
 * Failures propagate so scan jobs are never silently marked successful when registry sync fails.
 */
@Component
public class RegistrySyncClient {

    private final RegistrySyncProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    @Autowired
    public RegistrySyncClient(RegistrySyncProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, RestClient.builder().baseUrl(properties.baseUrl()).build());
    }

    RegistrySyncClient(
            RegistrySyncProperties properties,
            ObjectMapper objectMapper,
            RestClient restClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    public boolean isSyncEnabled() {
        return properties.syncEnabled();
    }

    public RegistrySyncResult syncDiscoveredApi(
            UUID tenantId,
            String correlationId,
            RepositoryRecord repository,
            String commitSha,
            String branch,
            String primaryLanguage,
            String specSource,
            String specification,
            List<Map<String, Object>> sourceEvidence) {
        String slugBase = toSlug(repository.name());
        String versionLabel = buildVersionLabel(branch, commitSha);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("repositoryId", repository.id().toString());
        payload.put("repositoryFullName", repository.fullName());
        payload.put("serviceSlug", slugBase);
        payload.put("serviceName", repository.name());
        payload.put("primaryLanguage", primaryLanguage);
        payload.put("apiSlug", slugBase + "-api");
        payload.put("apiName", repository.name() + " API");
        payload.put("versionLabel", versionLabel);
        payload.put("gitCommitSha", commitSha);
        payload.put("gitBranch", branch);
        payload.put("specSource", specSource);
        payload.put("specification", specification);
        payload.put("sourceEvidence", sourceEvidence != null ? sourceEvidence : List.of());

        try {
            RestClient.RequestBodySpec req = restClient.post()
                    .uri("/internal/v1/registry/discovered-apis")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Tenant-Id", tenantId.toString())
                    .header("X-Internal-Service-Token", properties.internalSyncToken())
                    .header("X-Service-Id", "code-intelligence-service");
            if (correlationId != null && !correlationId.isBlank()) {
                req.header("X-Correlation-Id", correlationId);
            }
            String body = req.body(payload).retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                throw new ConnectorTransientException("Empty response from api-registry-service discovery sync");
            }
            JsonNode root = objectMapper.readTree(body);
            UUID serviceId = parseUuidOrNull(root.path("serviceId").asText(null));
            UUID apiId = parseUuidOrNull(root.path("apiId").asText(null));
            UUID versionId = parseUuidOrNull(root.path("versionId").asText(null));
            boolean deduplicated = root.path("deduplicated").asBoolean(false);
            List<String> duplicates = root.has("duplicateCandidates")
                    ? objectMapper.convertValue(root.get("duplicateCandidates"), new TypeReference<>() {})
                    : List.of();
            List<String> warnings = root.has("warnings")
                    ? objectMapper.convertValue(root.get("warnings"), new TypeReference<>() {})
                    : List.of();
            return new RegistrySyncResult(true, serviceId, apiId, versionId, deduplicated, duplicates, warnings);
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == 429 || code >= 500) {
                throw new ConnectorTransientException(
                        "Transient api-registry-service sync error (HTTP " + code + ")", ex);
            }
            throw new IllegalStateException(
                    "api-registry-service rejected discovered API sync (HTTP " + code + "): "
                            + SourceSanitizer.sanitizeText(ex.getResponseBodyAsString(), 240), ex);
        } catch (ConnectorTransientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ConnectorTransientException("Failed to sync discovered APIs to api-registry-service", ex);
        }
    }

    private static String buildVersionLabel(String branch, String commitSha) {
        String cleanBranch = (branch != null ? branch : "main")
                .replaceAll("[^a-zA-Z0-9._-]", "-")
                .replaceAll("-{2,}", "-");
        String shortSha = commitSha != null && commitSha.length() > 8
                ? commitSha.substring(0, 8)
                : (commitSha != null ? commitSha : "unknown");
        String label = cleanBranch + "-" + shortSha;
        return label.length() > 80 ? label.substring(0, 80) : label;
    }

    private static String toSlug(String raw) {
        String slug = (raw == null ? "service" : raw.toLowerCase(Locale.ROOT))
                .replaceAll("[^a-z0-9-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            slug = "service";
        }
        return slug.length() > 80 ? slug.substring(0, 80) : slug;
    }

    private static UUID parseUuidOrNull(String val) {
        if (val == null || val.isBlank()) {
            return null;
        }
        return UUID.fromString(val);
    }

    public record RegistrySyncResult(
            boolean synced,
            UUID serviceId,
            UUID apiId,
            UUID versionId,
            boolean deduplicated,
            List<String> duplicateCandidates,
            List<String> warnings
    ) {
        public Map<String, Object> toSummaryMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("synced", synced);
            if (serviceId != null) {
                map.put("serviceId", serviceId.toString());
            }
            if (apiId != null) {
                map.put("apiId", apiId.toString());
            }
            if (versionId != null) {
                map.put("versionId", versionId.toString());
            }
            map.put("deduplicated", deduplicated);
            map.put("duplicateCandidates", duplicateCandidates != null ? duplicateCandidates : List.of());
            map.put("warnings", warnings != null ? warnings : List.of());
            return map;
        }
    }
}
