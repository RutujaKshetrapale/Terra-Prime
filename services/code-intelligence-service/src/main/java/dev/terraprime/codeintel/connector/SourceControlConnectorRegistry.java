package dev.terraprime.codeintel.connector;

import dev.terraprime.codeintel.connector.exception.ConnectorException;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the exact {@link SourceControlConnector} for a given {@link ConnectorProvider}.
 * Never falls back silently from a live provider (e.g. GITHUB) to SAMPLE.
 */
@Component
public class SourceControlConnectorRegistry {

    private final Map<ConnectorProvider, SourceControlConnector> connectors = new EnumMap<>(ConnectorProvider.class);

    public SourceControlConnectorRegistry(List<SourceControlConnector> connectorBeans) {
        for (SourceControlConnector connector : connectorBeans) {
            connectors.put(connector.provider(), connector);
        }
    }

    public SourceControlConnector requireConnector(ConnectorProvider provider) {
        if (provider == null) {
            throw new ConnectorException("Source control provider must not be null");
        }
        SourceControlConnector connector = connectors.get(provider);
        if (connector == null) {
            throw new ConnectorException("No source control connector is enabled for provider " + provider);
        }
        return connector;
    }

    public boolean isSupported(ConnectorProvider provider) {
        return provider != null && connectors.containsKey(provider);
    }
}