package dev.terraprime.registry.web;

import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import dev.terraprime.registry.domain.ServiceRecord;
import dev.terraprime.registry.service.ServiceCatalogService;
import dev.terraprime.registry.web.dto.CreateServiceRequest;
import dev.terraprime.registry.web.dto.PagedResponse;
import dev.terraprime.registry.web.dto.UpdateServiceRequest;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/services")
public class ServiceController {

    private final ServiceCatalogService serviceCatalogService;

    public ServiceController(ServiceCatalogService serviceCatalogService) {
        this.serviceCatalogService = serviceCatalogService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ServiceRecord createService(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody CreateServiceRequest request) {
        return serviceCatalogService.createService(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping
    public PagedResponse<ServiceRecord> listServices(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) ServiceLifecycleStatus status,
            @RequestParam(required = false) CriticalityTier tier,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return serviceCatalogService.listServices(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                search,
                status,
                tier,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{serviceId}")
    public ServiceRecord getService(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID serviceId) {
        return serviceCatalogService.getService(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                serviceId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PatchMapping("/{serviceId}")
    public ServiceRecord updateService(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID serviceId,
            @Valid @RequestBody UpdateServiceRequest request) {
        return serviceCatalogService.updateService(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                serviceId,
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @DeleteMapping("/{serviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteService(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID serviceId,
            @RequestParam(required = false) Long version) {
        serviceCatalogService.deleteService(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                serviceId,
                version,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}
