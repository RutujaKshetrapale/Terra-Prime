package dev.terraprime.platform.web;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.platform.domain.TeamRecord;
import dev.terraprime.platform.security.PrincipalExtractor;
import dev.terraprime.platform.service.TeamService;
import dev.terraprime.platform.web.dto.CreateTeamRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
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
@RequestMapping("/api/v1/teams")
public class TeamController {

    private final TeamService teamService;
    private final PrincipalExtractor principalExtractor;

    public TeamController(TeamService teamService, PrincipalExtractor principalExtractor) {
        this.teamService = teamService;
        this.principalExtractor = principalExtractor;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TeamRecord createTeam(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody CreateTeamRequest request) {
        UUID tenantId = resolveTenantId(headerTenantId, queryTenantId);
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return teamService.createTeam(actor, tenantId, request, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping
    public PagedResponse<TeamRecord> listTeams(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        UUID tenantId = resolveTenantId(headerTenantId, queryTenantId);
        ActorPrincipal actor = principalExtractor.extract(authentication);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return teamService.listTeams(actor, tenantId, Math.max(page, 0), boundedSize,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{teamId}")
    public TeamRecord getTeam(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID teamId) {
        UUID tenantId = resolveTenantId(headerTenantId, queryTenantId);
        ActorPrincipal actor = principalExtractor.extract(authentication);
        return teamService.getTeam(actor, tenantId, teamId, MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    private UUID resolveTenantId(UUID headerTenantId, UUID queryTenantId) {
        UUID resolved = queryTenantId != null ? queryTenantId : headerTenantId;
        if (resolved == null) {
            throw new IllegalArgumentException("Tenant ID must be provided via X-Tenant-Id header or tenantId parameter");
        }
        return resolved;
    }
}
