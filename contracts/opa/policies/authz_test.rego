package terraprime.authz_test

import data.terraprime.authz
import rego.v1

test_denies_cross_tenant_even_for_org_admin if {
	not authz.allow with input as {
		"actor": {"tenant_id": "tenant-a", "roles": ["ORG_ADMIN"]},
		"action": "system:read",
		"resource": {"tenant_id": "tenant-b"},
	}
}

test_allows_same_tenant_viewer_read if {
	authz.allow with input as {
		"actor": {"tenant_id": "tenant-a", "roles": ["VIEWER"]},
		"action": "system:read",
		"resource": {"tenant_id": "tenant-a"},
	}
}
