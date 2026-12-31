package dev.terraprime.registry.web;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.registry.config.RegistryInternalSyncProperties;
import dev.terraprime.registry.security.RegistryAuthorizationService;
import dev.terraprime.registry.service.RegistryDiscoverySyncService;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncRequest;
import dev.terraprime.registry.web.dto.DiscoveredApiSyncResponse;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

@RestController
public class DiscoverySyncController {

    private final RegistryDiscoverySyncService discoverySyncService;
    private final RegistryAuthorizationService authorizationService;
    private final RegistryInternalSyncProperties internalSyncProperties;

    public DiscoverySyncController(
            RegistryDiscoverySyncService discoverySyncService,
            RegistryAuthorizationService authorizationService,
            RegistryInternalSyncProperties internalSyncProperties) {
        this.discoverySyncService = discoverySyncService;
        this.authorizationService = authorizationService;
        this.internalSyncProperties = internalSyncProperties;
    }

    @PostMapping("/api/v1/registry/discovered-apis")
    public DiscoveredApiSyncResponse syncDiscoveredApiAuthenticated(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody DiscoveredApiSyncRequest request) {
        UUID tenantId = TenantHeaderResolver.resolve(headerTenantId, queryTenantId);
        ActorPrincipal actor = KeycloakJwtAuthenticationConverter.fromAuthentication(authentication);
        String bearer = KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY);

        authorizationService.authorize(actor, bearer, tenantId, "registry:version:create",
                Map.of("repository_id", request.repositoryId().toString()), correlationId);

        return discoverySyncService.syncDiscoveredApi(tenantId, actor.userId(), request, correlationId);
    }

    @PostMapping("/internal/v1/registry/discovered-apis")
    public DiscoveredApiSyncResponse syncDiscoveredApiInternal(
            @RequestHeader(value = "X-Internal-Service-Token", required = false) String serviceToken,
            @RequestHeader(value = "X-Service-Id", required = false) String serviceId,
            @RequestHeader(value = "X-Tenant-Id") UUID tenantId,
            @Valid @RequestBody DiscoveredApiSyncRequest request) {
        if (!isValidServiceToken(serviceToken)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid internal service token");
        }
        String actorId = (serviceId != null && !serviceId.isBlank())
                ? serviceId.trim()
                : "code-intelligence-service";
        return discoverySyncService.syncDiscoveredApi(
                tenantId,
                actorId,
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    private boolean isValidServiceToken(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        byte[] expected = internalSyncProperties.internalSyncToken().getBytes(StandardCharsets.UTF_8);
        byte[] actual = candidate.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }
}
