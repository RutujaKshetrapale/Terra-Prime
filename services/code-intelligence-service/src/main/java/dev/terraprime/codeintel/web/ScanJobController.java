package dev.terraprime.codeintel.web;

import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import dev.terraprime.codeintel.service.ScanJobService;
import dev.terraprime.codeintel.web.dto.CreateScanJobRequest;
import dev.terraprime.codeintel.web.dto.PagedResponse;
import dev.terraprime.codeintel.web.dto.ScanExtractionDetailsResponse;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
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
@RequestMapping("/api/v1")
public class ScanJobController {

    private final ScanJobService scanJobService;

    public ScanJobController(ScanJobService scanJobService) {
        this.scanJobService = scanJobService;
    }

    @PostMapping("/repositories/{repositoryId}/scans")
    @ResponseStatus(HttpStatus.CREATED)
    public RepositoryScanJobRecord requestScan(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @PathVariable UUID repositoryId,
            @Valid @RequestBody CreateScanJobRequest request) {
        return scanJobService.requestScan(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                request,
                idempotencyKey,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/repositories/{repositoryId}/scans")
    public PagedResponse<RepositoryScanJobRecord> listRepositoryScans(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId,
            @RequestParam(required = false) ScanJobStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return scanJobService.listRepositoryScans(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                status,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/scans")
    public PagedResponse<RepositoryScanJobRecord> listTenantScans(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(required = false) ScanJobStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return scanJobService.listTenantScans(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                status,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/scans/{scanId}")
    public RepositoryScanJobRecord getScan(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID scanId) {
        return scanJobService.getScan(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                scanId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/scans/{scanId}/cancel")
    public RepositoryScanJobRecord cancelScan(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID scanId) {
        return scanJobService.cancelScan(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                scanId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/scans/{scanId}/retry")
    public RepositoryScanJobRecord retryScan(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID scanId) {
        return scanJobService.retryScan(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                scanId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/scans/{scanId}/extraction")
    public ScanExtractionDetailsResponse getScanExtraction(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID scanId) {
        return scanJobService.getScanExtractionDetails(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                scanId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/repositories/{repositoryId}/symbols")
    public PagedResponse<ExtractedSymbolRecord> listRepositorySymbols(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId,
            @RequestParam(required = false) SymbolKind symbolKind,
            @RequestParam(required = false) SourceLanguage language,
            @RequestParam(required = false) UUID scanJobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return scanJobService.listRepositorySymbols(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                symbolKind,
                language,
                scanJobId,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}