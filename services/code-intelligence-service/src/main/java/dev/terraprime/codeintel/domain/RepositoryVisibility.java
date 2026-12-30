package dev.terraprime.codeintel.domain;

public enum RepositoryVisibility {
    PUBLIC,
    PRIVATE,
    INTERNAL,
    RESTRICTED;

    public static RepositoryVisibility fromRemote(String rawVisibility, boolean isPrivate) {
        if (rawVisibility != null && !rawVisibility.isBlank()) {
            return switch (rawVisibility.trim().toUpperCase()) {
                case "PUBLIC" -> PUBLIC;
                case "INTERNAL" -> INTERNAL;
                case "RESTRICTED" -> RESTRICTED;
                default -> PRIVATE;
            };
        }
        return isPrivate ? PRIVATE : PUBLIC;
    }
}