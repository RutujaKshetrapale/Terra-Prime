package com.acme.payments;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

public final class PaymentDtos {
    public record CreatePaymentRequest(
            @NotNull UUID orderId,
            @Positive BigDecimal amount,
            @NotBlank String currency
    ) {}

    public record PaymentResponse(
            UUID paymentId,
            UUID orderId,
            BigDecimal amount,
            String status
    ) {}
}
