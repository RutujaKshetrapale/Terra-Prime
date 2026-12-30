package dev.terraprime.codeintel.domain;

public enum WebhookProcessingStatus {
    RECEIVED,
    PROCESSED,
    IGNORED_UNSUPPORTED,
    IGNORED_UNKNOWN_INSTALLATION,
    FAILED
}