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
