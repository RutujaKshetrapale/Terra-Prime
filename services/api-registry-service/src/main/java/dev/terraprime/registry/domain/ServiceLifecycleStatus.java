package dev.terraprime.registry.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum ServiceLifecycleStatus {
    PROVISIONING,
    ACTIVE,
    DEPRECATED,
    RETIRED;

    private static final Map<ServiceLifecycleStatus, Set<ServiceLifecycleStatus>> ALLOWED_TRANSITIONS = Map.of(
            PROVISIONING, EnumSet.of(ACTIVE, RETIRED),
            ACTIVE, EnumSet.of(DEPRECATED, RETIRED),
            DEPRECATED, EnumSet.of(ACTIVE, RETIRED),
            RETIRED, EnumSet.noneOf(ServiceLifecycleStatus.class)
    );

    public boolean canTransitionTo(ServiceLifecycleStatus target) {
        return target == this || ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
