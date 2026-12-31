package com.acme.payments;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private static final String LEDGER_NOTIFY_URL = "https://ledger.internal/api/v1/ledger/entries";
    private final RestClient restClient;

    public PaymentController(RestClient restClient) {
        this.restClient = restClient;
    }

    @PostMapping
    public ResponseEntity<PaymentDtos.PaymentResponse> createPayment(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PaymentDtos.CreatePaymentRequest request) {
        restClient.post().uri(LEDGER_NOTIFY_URL).retrieve().toBodilessEntity();
        return ResponseEntity.status(201).body(null);
    }

    @GetMapping("/{paymentId}")
    public PaymentDtos.PaymentResponse getPayment(@PathVariable UUID paymentId) {
        return null;
    }

    @GetMapping
    public List<PaymentDtos.PaymentResponse> listPayments(
            @RequestParam(required = false) String status) {
        return List.of();
    }

    @PutMapping("/{paymentId}/refund")
    public PaymentDtos.PaymentResponse refundPayment(
            @PathVariable UUID paymentId,
            @RequestBody PaymentDtos.RefundPaymentRequest request) {
        return null;
    }

    @DeleteMapping("/{paymentId}")
    public ResponseEntity<Void> cancelPayment(@PathVariable UUID paymentId) {
        return ResponseEntity.noContent().build();
    }

    private String internalAuditHelper(UUID paymentId) {
        return paymentId.toString();
    }
}
