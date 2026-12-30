package dev.terraprime.codeintel.connector.exception;

public class ConnectorTransientException extends ConnectorException {
    public ConnectorTransientException(String message) {
        super(message);
    }

    public ConnectorTransientException(String message, Throwable cause) {
        super(message, cause);
    }
}