package dev.terraprime.registry.web;

import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.registry.domain.ApiEndpointRecord;
import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiType;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.service.ApiCatalogService;
import dev.terraprime.registry.service.ApiVersionService;
import dev.terraprime.registry.web.dto.ApiSpecificationResponse;
import dev.terraprime.registry.web.dto.CreateApiRequest;
import dev.terraprime.registry.web.dto.CreateApiVersionRequest;
import dev.terraprime.registry.web.dto.PagedResponse;
import dev.terraprime.registry.web.dto.UpdateApiRequest;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/apis")
public class ApiCatalogController {

    private final ApiCatalogService apiCatalogService;
    private final ApiVersionService apiVersionService;
    private final long maxSpecBytes;

    public ApiCatalogController(
            ApiCatalogService apiCatalogService,
            ApiVersionService apiVersionService,
            @Value("${app.registry.max-spec-bytes:2097152}") long maxSpecBytes) {
        this.apiCatalogService = apiCatalogService;
        this.apiVersionService = apiVersionService;
        this.maxSpecBytes = maxSpecBytes;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiRecord createApi(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody CreateApiRequest request) {
        return apiCatalogService.createApi(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping
    public PagedResponse<ApiRecord> listApis(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) ApiLifecycleStatus lifecycleStatus,
            @RequestParam(required = false) ApiType apiType,
            @RequestParam(defaultValue = "updatedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return apiCatalogService.listApis(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                serviceId,
                search,
                lifecycleStatus,
                apiType,
                sortBy,
                sortDir,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{apiId}")
    public ApiRecord getApi(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId) {
        return apiCatalogService.getApi(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PatchMapping("/{apiId}")
    public ApiRecord updateApi(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @Valid @RequestBody UpdateApiRequest request) {
        return apiCatalogService.updateApi(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @DeleteMapping("/{apiId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteApi(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @RequestParam(required = false) Long version) {
        apiCatalogService.deleteApi(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                version,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping(value = "/{apiId}/versions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiVersionRecord createVersionJson(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @Valid @RequestBody CreateApiVersionRequest request) {
        return apiVersionService.createVersion(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                request.versionLabel(),
                request.specification(),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping(value = "/{apiId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiVersionRecord createVersionMultipart(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @RequestParam("versionLabel") String versionLabel,
            @RequestPart("file") MultipartFile file) {
        if (versionLabel == null || !versionLabel.trim().matches("^[a-zA-Z0-9._+-]{1,80}$")) {
            throw new IllegalArgumentException(
                    "versionLabel is required and may contain letters, numbers, '.', '-', '_', and '+' (max 80 chars).");
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded OpenAPI file must not be empty.");
        }
        if (file.getSize() > maxSpecBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Specification exceeds maximum allowed size of " + maxSpecBytes + " bytes.");
        }
        String content;
        try {
            content = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Unable to read uploaded OpenAPI specification file.");
        }
        return apiVersionService.createVersion(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                versionLabel,
                content,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{apiId}/versions")
    public PagedResponse<ApiVersionRecord> listVersions(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return apiVersionService.listVersions(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{apiId}/versions/{versionId}")
    public ApiVersionRecord getVersion(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @PathVariable UUID versionId) {
        return apiVersionService.getVersion(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                versionId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{apiId}/versions/{versionId}/specification")
    public ApiSpecificationResponse getSpecification(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @PathVariable UUID versionId,
            @RequestParam(defaultValue = "false") boolean includeRaw) {
        return apiVersionService.getSpecification(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                versionId,
                includeRaw,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{apiId}/versions/{versionId}/endpoints")
    public PagedResponse<ApiEndpointRecord> listEndpoints(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID apiId,
            @PathVariable UUID versionId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String method,
            @RequestParam(required = false) Boolean deprecated,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return apiVersionService.listEndpoints(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                apiId,
                versionId,
                search,
                method,
                deprecated,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}
