package dev.terraprime.codeintel.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum ScanJobStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    PARTIAL_FAILURE,
    FAILED,
    CANCELLED;

    private static final Map<ScanJobStatus, Set<ScanJobStatus>> ALLOWED_TRANSITIONS = Map.of(
            QUEUED, EnumSet.of(RUNNING, FAILED, CANCELLED),
            RUNNING, EnumSet.of(COMPLETED, PARTIAL_FAILURE, FAILED, CANCELLED),
            COMPLETED, EnumSet.noneOf(ScanJobStatus.class),
            PARTIAL_FAILURE, EnumSet.of(QUEUED),
            FAILED, EnumSet.of(QUEUED),
            CANCELLED, EnumSet.noneOf(ScanJobStatus.class)
    );

    public boolean canTransitionTo(ScanJobStatus target) {
        return target != null && ALLOWED_TRANSITIONS.getOrDefault(this, EnumSet.noneOf(ScanJobStatus.class)).contains(target);
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }
}