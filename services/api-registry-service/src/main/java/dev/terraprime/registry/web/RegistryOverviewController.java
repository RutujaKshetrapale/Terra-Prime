package dev.terraprime.registry.web;

import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.registry.service.ApiCatalogService;
import dev.terraprime.registry.web.dto.RegistryOverviewResponse;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/registry")
public class RegistryOverviewController {

    private final ApiCatalogService apiCatalogService;

    public RegistryOverviewController(ApiCatalogService apiCatalogService) {
        this.apiCatalogService = apiCatalogService;
    }

    @GetMapping("/overview")
    public RegistryOverviewResponse overview(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId) {
        return apiCatalogService.getOverview(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}
