package dev.terraprime.platform.service;

import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.platform.domain.TeamRecord;
import dev.terraprime.platform.repository.AuditLogRepository;
import dev.terraprime.platform.repository.TeamRepository;
import dev.terraprime.platform.web.dto.CreateTeamRequest;
import dev.terraprime.platform.web.dto.PagedResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TeamService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final TenantService tenantService;
    private final TeamRepository teamRepository;
    private final AuditLogRepository auditLogRepository;

    public TeamService(
            TenantJdbcExecutor tenantJdbcExecutor,
            TenantService tenantService,
            TeamRepository teamRepository,
            AuditLogRepository auditLogRepository) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.tenantService = tenantService;
        this.teamRepository = teamRepository;
        this.auditLogRepository = auditLogRepository;
    }

    public TeamRecord createTeam(
            ActorPrincipal actor,
            UUID tenantId,
            CreateTeamRequest request,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            tenantService.loadAndAuthorize(actor, tenantId, "team:create", Map.of(), correlationId);
            if (teamRepository.existsBySlug(tenantId, request.slug())) {
                throw new IllegalStateException("Team slug already exists in tenant: " + request.slug());
            }
            TeamRecord team = teamRepository.insert(
                    tenantId,
                    request.slug().trim(),
                    request.name().trim(),
                    request.description(),
                    actor.userId());
            auditLogRepository.append(
                    tenantId,
                    actor.userId(),
                    "HUMAN",
                    "TEAM_CREATED",
                    "TEAM",
                    team.id().toString(),
                    "SUCCESS",
                    correlationId,
                    Map.of("slug", team.slug(), "name", team.name()));
            return team;
        });
    }

    public PagedResponse<TeamRecord> listTeams(
            ActorPrincipal actor,
            UUID tenantId,
            int page,
            int size,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            tenantService.loadAndAuthorize(actor, tenantId, "team:read", Map.of(), correlationId);
            List<TeamRecord> items = teamRepository.findByTenant(tenantId, page, size);
            long total = teamRepository.countByTenant(tenantId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public TeamRecord getTeam(
            ActorPrincipal actor,
            UUID tenantId,
            UUID teamId,
            String correlationId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            tenantService.loadAndAuthorize(actor, tenantId, "team:read", Map.of(), correlationId);
            return teamRepository.findById(tenantId, teamId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Team not found"));
        });
    }
}
