package dev.terraprime.codeintel.extraction.model;

import java.math.BigDecimal;

public enum ExtractionConfidence {
    HIGH(new BigDecimal("0.85")),
    MEDIUM(new BigDecimal("0.60")),
    LOW(new BigDecimal("0.35"));

    private final BigDecimal score;

    ExtractionConfidence(BigDecimal score) {
        this.score = score;
    }

    public BigDecimal score() {
        return score;
    }
}
