package terraprime.authz_test

import data.terraprime.authz
import rego.v1

test_allows_org_admin_create_tenant if {
	authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"]},
		"action": "tenant:create",
		"resource": {},
		"tenant": {},
	}
}

test_denies_viewer_create_tenant if {
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["VIEWER"]},
		"action": "tenant:create",
		"resource": {},
		"tenant": {},
	}
}

test_denies_cross_tenant_access_even_for_org_admin if {
	not authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "team:read",
		"resource": {"tenant_id": "tenant-b"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_mutations_on_suspended_tenant if {
	not authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "team:create",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "SUSPENDED"},
	}
}

test_allows_org_admin_reactivate_suspended_tenant if {
	authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "tenant:activate",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "SUSPENDED"},
	}
}

test_denies_engineer_adding_admin_member_role_escalation if {
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "member:add",
		"resource": {"tenant_id": "tenant-a", "target_role": "ORG_ADMIN"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_allows_engineer_update_owned_team_abac if {
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "team:update",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-2"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_engineer_update_unowned_team_abac if {
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "team:update",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-99"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_viewer_audit_read if {
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "audit:read",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_allows_viewer_registry_reads if {
	authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "registry:api:read",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_viewer_registry_service_create if {
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "registry:service:create",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_allows_engineer_update_owned_api_by_team_abac if {
	authz.allow with input as {
		"actor": {
			"user_id": "u-2",
			"global_roles": ["ENGINEER"],
			"tenant_role": "ENGINEER",
			"team_ids": ["team-payments"],
		},
		"action": "registry:api:update",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-99", "owner_team_id": "team-payments"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_engineer_retire_or_delete_api if {
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "registry:api:lifecycle",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-2", "target_status": "RETIRED"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "registry:api:delete",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-2"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_registry_mutations_when_tenant_suspended if {
	not authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "registry:version:create",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "SUSPENDED"},
	}
}

# Stage 4: Source Control & Scan Job OPA Tests

test_allows_org_admin_connect_and_disconnect_installation if {
	authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "scm:installation:connect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "scm:installation:disconnect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_engineer_and_viewer_installation_management if {
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:installation:connect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:installation:disconnect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:installation:connect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_allows_viewer_read_installations_repositories_and_scans if {
	authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:installation:read",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:repository:read",
		"resource": {"tenant_id": "tenant-a", "visibility": "PRIVATE"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:scan:read",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_viewer_mutations_on_repositories_and_scans if {
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:repository:connect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:repository:sync",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:scan:full",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:scan:incremental",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-3", "global_roles": ["VIEWER"], "tenant_role": "VIEWER"},
		"action": "scm:scan:cancel",
		"resource": {"tenant_id": "tenant-a", "requested_by": "u-3"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_allows_engineer_connect_sync_and_scan_repositories if {
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:repository:connect",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:repository:sync",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:scan:full",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER"},
		"action": "scm:scan:incremental",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_enforces_abac_for_cancel_scan_disconnect_repo_and_restricted_visibility if {
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER", "team_ids": []},
		"action": "scm:scan:cancel",
		"resource": {"tenant_id": "tenant-a", "requested_by": "u-2", "owner_user_id": "u-99"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER", "team_ids": []},
		"action": "scm:scan:cancel",
		"resource": {"tenant_id": "tenant-a", "requested_by": "u-99", "owner_user_id": "u-99"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER", "team_ids": []},
		"action": "scm:repository:disconnect",
		"resource": {"tenant_id": "tenant-a", "owner_user_id": "u-99"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER", "team_ids": []},
		"action": "scm:repository:read",
		"resource": {"tenant_id": "tenant-a", "visibility": "RESTRICTED", "owner_user_id": "u-99"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	authz.allow with input as {
		"actor": {"user_id": "u-2", "global_roles": ["ENGINEER"], "tenant_role": "ENGINEER", "team_ids": ["team-sec"]},
		"action": "scm:repository:read",
		"resource": {"tenant_id": "tenant-a", "visibility": "RESTRICTED", "owner_team_id": "team-sec"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
}

test_denies_cross_tenant_scm_access_and_suspended_tenant if {
	not authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "scm:repository:read",
		"resource": {"tenant_id": "tenant-b"},
		"tenant": {"id": "tenant-a", "status": "ACTIVE"},
	}
	not authz.allow with input as {
		"actor": {"user_id": "u-1", "global_roles": ["ORG_ADMIN"], "tenant_role": "ORG_ADMIN"},
		"action": "scm:scan:full",
		"resource": {"tenant_id": "tenant-a"},
		"tenant": {"id": "tenant-a", "status": "SUSPENDED"},
	}
}
