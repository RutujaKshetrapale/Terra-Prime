package dev.terraprime.codeintel.events;

public final class PubSubTopicMapper {

    public static final String TOPIC_INSTALLATION = "tp.codeintel.installation";
    public static final String TOPIC_REPOSITORY = "tp.codeintel.repo";
    public static final String TOPIC_SCAN_CMD = "tp.codeintel.scan-cmd";
    public static final String TOPIC_SCAN_CMD_DLQ = "tp.codeintel.scan-cmd.dlq";
    public static final String TOPIC_SCAN_EVT = "tp.codeintel.scan-evt";
    public static final String SUB_SCAN_WORKER = "tp.codeintel.scan-cmd.worker-sub";

    private PubSubTopicMapper() {
    }

    public static String topicForEventType(String eventType) {
        return switch (eventType) {
            case "GitHubInstallationConnected", "GitHubInstallationDisconnected" -> TOPIC_INSTALLATION;
            case "RepositoryConnected", "RepositoryUpdated", "RepositoryDisconnected" -> TOPIC_REPOSITORY;
            case "RepositoryScanRequested" -> TOPIC_SCAN_CMD;
            case "RepositoryScanStarted", "RepositoryScanCompleted", "RepositoryScanFailed",
                    "ExtractionStarted", "ExtractionCompleted", "ExtractionFailed" -> TOPIC_SCAN_EVT;
            default -> TOPIC_SCAN_EVT;
        };
    }
}