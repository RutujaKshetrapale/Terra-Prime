package dev.terraprime.registry.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum ApiLifecycleStatus {
    DRAFT,
    ACTIVE,
    DEPRECATED,
    SUNSET,
    RETIRED;

    private static final Map<ApiLifecycleStatus, Set<ApiLifecycleStatus>> ALLOWED_TRANSITIONS = Map.of(
            DRAFT, EnumSet.of(ACTIVE, RETIRED),
            ACTIVE, EnumSet.of(DEPRECATED, SUNSET, RETIRED),
            DEPRECATED, EnumSet.of(ACTIVE, SUNSET, RETIRED),
            SUNSET, EnumSet.of(DEPRECATED, RETIRED),
            RETIRED, EnumSet.noneOf(ApiLifecycleStatus.class)
    );

    public boolean canTransitionTo(ApiLifecycleStatus target) {
        return target == this || ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
