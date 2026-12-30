package dev.terraprime.codeintel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.codeintel.sample-connector")
public record SampleConnectorProperties(
        boolean enabled,
        String fixturePath
) {
    public SampleConnectorProperties {
        if (fixturePath == null || fixturePath.isBlank()) {
            fixturePath = "classpath:fixtures/sample-scm/sample-repositories.json";
        }
    }
}