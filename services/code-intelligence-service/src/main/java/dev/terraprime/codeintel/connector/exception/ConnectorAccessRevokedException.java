package dev.terraprime.codeintel.connector.exception;

public class ConnectorAccessRevokedException extends ConnectorException {
    public ConnectorAccessRevokedException(String message) {
        super(message);
    }

    public ConnectorAccessRevokedException(String message, Throwable cause) {
        super(message, cause);
    }
}