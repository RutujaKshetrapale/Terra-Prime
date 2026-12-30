package terraprime.authz

import rego.v1

# Fail-closed default deny for all RBAC + ABAC decisions
default allow := false

valid_actor if {
	input.actor.user_id != ""
}

same_tenant if {
	valid_actor
	input.tenant.id != ""
	input.resource.tenant_id != ""
	input.tenant.id == input.resource.tenant_id
}

active_member if {
	same_tenant
	input.actor.tenant_role in {"ORG_ADMIN", "ENGINEER", "VIEWER"}
}

tenant_active if {
	input.tenant.status == "ACTIVE"
}

# Platform-level actions (creating a tenant or listing own tenants)
allow if {
	valid_actor
	input.action == "tenant:create"
	"ORG_ADMIN" in input.actor.global_roles
}

allow if {
	valid_actor
	input.action == "tenant:list_own"
}

# Tenant lifecycle & metadata reads (allowed across PROVISIONING, ACTIVE, SUSPENDED, DEACTIVATED for active members)
allow if {
	active_member
	input.action == "tenant:read"
}

# Only ORG_ADMIN of the tenant can activate a PROVISIONING or SUSPENDED tenant
allow if {
	active_member
	input.actor.tenant_role == "ORG_ADMIN"
	input.action == "tenant:activate"
	input.tenant.status in {"PROVISIONING", "SUSPENDED"}
}

# Only ORG_ADMIN of an ACTIVE tenant can suspend it or update tenant config
allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ORG_ADMIN"
	input.action in {"tenant:suspend", "tenant:update"}
}

# Audit logs: ORG_ADMIN can read audit logs even when tenant is SUSPENDED or DEACTIVATED
allow if {
	active_member
	input.actor.tenant_role == "ORG_ADMIN"
	input.action == "audit:read"
}

# Team reads: allowed for all active members when tenant is ACTIVE
allow if {
	active_member
	tenant_active
	input.action == "team:read"
}

# Team creation: ORG_ADMIN or ENGINEER in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role in {"ORG_ADMIN", "ENGINEER"}
	input.action == "team:create"
}

# Team update: ORG_ADMIN or the owning ENGINEER (ABAC resource ownership)
allow if {
	active_member
	tenant_active
	input.action == "team:update"
	input.actor.tenant_role == "ORG_ADMIN"
}

allow if {
	active_member
	tenant_active
	input.action == "team:update"
	input.actor.tenant_role == "ENGINEER"
	input.resource.owner_user_id == input.actor.user_id
}

# Membership reads: allowed for all active members when tenant is ACTIVE
allow if {
	active_member
	tenant_active
	input.action == "member:list"
}

# Membership mutations (add / remove): strictly ORG_ADMIN in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ORG_ADMIN"
	input.action == "member:add"
	input.resource.target_role in {"ORG_ADMIN", "ENGINEER", "VIEWER"}
}

allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ORG_ADMIN"
	input.action == "member:remove"
}

# ==============================================================================
# Stage 3: API Registry RBAC + ABAC Rules
# ==============================================================================

# Internal/domain audit event ingestion authenticated by tenant membership
allow if {
	active_member
	input.action == "audit:write"
}

# Read-only Registry access for all active tenant members (VIEWER, ENGINEER, ORG_ADMIN) when tenant is ACTIVE
allow if {
	active_member
	tenant_active
	input.action in {
		"registry:service:read",
		"registry:api:read",
		"registry:version:read",
		"registry:endpoint:read",
	}
}

# Service & API registration + version uploads: ORG_ADMIN or ENGINEER in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role in {"ORG_ADMIN", "ENGINEER"}
	input.action in {
		"registry:service:create",
		"registry:api:create",
		"registry:version:create",
	}
}

# Updates and lifecycle changes: ORG_ADMIN has full control in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ORG_ADMIN"
	input.action in {
		"registry:service:update",
		"registry:service:delete",
		"registry:api:update",
		"registry:api:delete",
		"registry:api:lifecycle",
	}
}

# ABAC ownership: ENGINEER may update owned services/APIs or transition non-RETIRED lifecycle states
allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ENGINEER"
	input.action in {"registry:service:update", "registry:api:update"}
	engineer_owns_resource
}

allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ENGINEER"
	input.action == "registry:api:lifecycle"
	engineer_owns_resource
	input.resource.target_status != "RETIRED"
}

engineer_owns_resource if {
	input.resource.owner_user_id != ""
	input.resource.owner_user_id == input.actor.user_id
}

engineer_owns_resource if {
	input.resource.owner_team_id != ""
	input.resource.owner_team_id in input.actor.team_ids
}

# ==============================================================================
# Stage 4: Source Control, Repository Discovery & Scan Job RBAC + ABAC Rules
# ==============================================================================

# Installations: viewing allowed for all active members in ACTIVE tenant;
# connecting/disconnecting installations strictly ORG_ADMIN (tenant-level integration control).
allow if {
	active_member
	tenant_active
	input.action == "scm:installation:read"
}

allow if {
	active_member
	tenant_active
	input.actor.tenant_role == "ORG_ADMIN"
	input.action in {
		"scm:installation:connect",
		"scm:installation:disconnect",
	}
}

# Repository reads: allowed for active members unless RESTRICTED visibility requires team ownership or ORG_ADMIN
allow if {
	active_member
	tenant_active
	input.action == "scm:repository:read"
	not restricted_repository
}

allow if {
	active_member
	tenant_active
	input.action == "scm:repository:read"
	restricted_repository
	input.actor.tenant_role == "ORG_ADMIN"
}

allow if {
	active_member
	tenant_active
	input.action == "scm:repository:read"
	restricted_repository
	engineer_owns_resource
}

restricted_repository if {
	input.resource.visibility == "RESTRICTED"
}

# Repository connection & sync: ORG_ADMIN or ENGINEER in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role in {"ORG_ADMIN", "ENGINEER"}
	input.action in {
		"scm:repository:connect",
		"scm:repository:sync",
	}
}

# Repository disconnect: ORG_ADMIN or owning ENGINEER in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.action == "scm:repository:disconnect"
	input.actor.tenant_role == "ORG_ADMIN"
}

allow if {
	active_member
	tenant_active
	input.action == "scm:repository:disconnect"
	input.actor.tenant_role == "ENGINEER"
	engineer_owns_resource
}

# Scan reads: all active tenant members (respecting non-restricted or owned restricted repo)
allow if {
	active_member
	tenant_active
	input.action == "scm:scan:read"
	not restricted_repository
}

allow if {
	active_member
	tenant_active
	input.action == "scm:scan:read"
	restricted_repository
	input.actor.tenant_role == "ORG_ADMIN"
}

allow if {
	active_member
	tenant_active
	input.action == "scm:scan:read"
	restricted_repository
	engineer_owns_resource
}

# Scan requests (full / incremental): ORG_ADMIN or ENGINEER in ACTIVE tenant
allow if {
	active_member
	tenant_active
	input.actor.tenant_role in {"ORG_ADMIN", "ENGINEER"}
	input.action in {
		"scm:scan:full",
		"scm:scan:incremental",
	}
}

# Scan cancellation: ORG_ADMIN, or ENGINEER who requested the scan or owns the repository
allow if {
	active_member
	tenant_active
	input.action == "scm:scan:cancel"
	input.actor.tenant_role == "ORG_ADMIN"
}

allow if {
	active_member
	tenant_active
	input.action == "scm:scan:cancel"
	input.actor.tenant_role == "ENGINEER"
	scan_requester_or_owner
}

scan_requester_or_owner if {
	input.resource.requested_by != ""
	input.resource.requested_by == input.actor.user_id
}

scan_requester_or_owner if {
	engineer_owns_resource
}
