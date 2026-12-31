package dev.terraprime.codeintel.extraction.model;

import java.util.List;

public record DtoProperty(
        String name,
        String type,
        boolean required,
        List<String> constraints
) {
}
