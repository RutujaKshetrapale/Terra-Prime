package com.acme.payments;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class PaymentDtos {

    public record CreatePaymentRequest(
            @NotNull UUID orderId,
            @Positive BigDecimal amount,
            @NotBlank String currency,
            String idempotencyKey
    ) {
    }

    public record PaymentResponse(
            UUID paymentId,
            UUID orderId,
            BigDecimal amount,
            String currency,
            String status,
            Instant createdAt
    ) {
    }

    public record RefundPaymentRequest(
            @NotBlank String reason,
            @Positive BigDecimal amount
    ) {
    }
}
