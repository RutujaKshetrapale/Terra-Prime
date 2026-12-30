package dev.terraprime.codeintel.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum RepositoryConnectionStatus {
    PENDING,
    CONNECTED,
    SYNCING,
    DISCONNECTED,
    ACCESS_REVOKED,
    ERROR;

    private static final Map<RepositoryConnectionStatus, Set<RepositoryConnectionStatus>> ALLOWED_TRANSITIONS = Map.of(
            PENDING, EnumSet.of(CONNECTED, SYNCING, DISCONNECTED, ACCESS_REVOKED, ERROR),
            CONNECTED, EnumSet.of(CONNECTED, SYNCING, DISCONNECTED, ACCESS_REVOKED, ERROR),
            SYNCING, EnumSet.of(CONNECTED, DISCONNECTED, ACCESS_REVOKED, ERROR),
            DISCONNECTED, EnumSet.of(PENDING, CONNECTED, SYNCING),
            ACCESS_REVOKED, EnumSet.of(CONNECTED, SYNCING, DISCONNECTED, ERROR),
            ERROR, EnumSet.of(CONNECTED, SYNCING, DISCONNECTED, ACCESS_REVOKED, ERROR)
    );

    public boolean canTransitionTo(RepositoryConnectionStatus target) {
        if (target == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, EnumSet.noneOf(RepositoryConnectionStatus.class)).contains(target);
    }
}