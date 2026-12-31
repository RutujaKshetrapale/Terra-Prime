package dev.terraprime.codeintel.extraction.model;

public record EndpointParameter(
        String name,
        String location,
        String type,
        boolean required
) {
}
