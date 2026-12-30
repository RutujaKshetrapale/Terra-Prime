package dev.terraprime.codeintel.web;

import dev.terraprime.codeintel.service.SourceControlService;
import dev.terraprime.codeintel.web.dto.SourceControlOverviewResponse;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/source-control")
public class SourceControlController {

    private final SourceControlService sourceControlService;

    public SourceControlController(SourceControlService sourceControlService) {
        this.sourceControlService = sourceControlService;
    }

    @GetMapping("/overview")
    public SourceControlOverviewResponse overview(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId) {
        return sourceControlService.getOverview(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}