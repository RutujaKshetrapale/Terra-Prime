package terraprime.authz

import rego.v1

# Stage 1 baseline: fail-closed default deny with mandatory tenant isolation check.
default allow := false

allow if {
	input.actor.tenant_id != ""
	input.actor.tenant_id == input.resource.tenant_id
	"ORG_ADMIN" in input.actor.roles
}

allow if {
	input.actor.tenant_id != ""
	input.actor.tenant_id == input.resource.tenant_id
	input.action == "system:read"
	"VIEWER" in input.actor.roles
}
