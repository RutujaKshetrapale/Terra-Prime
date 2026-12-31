package com.acme.payments;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private static final String LEDGER_URL = "https://ledger.internal/api/v1/entries";
    private final RestClient restClient;

    public PaymentController(RestClient restClient) {
        this.restClient = restClient;
    }

    @PostMapping
    public ResponseEntity<PaymentDtos.PaymentResponse> createPayment(
            @RequestBody PaymentDtos.CreatePaymentRequest request) {
        restClient.post().uri(LEDGER_URL).retrieve().toBodilessEntity();
        return ResponseEntity.status(201).body(null);
    }

    @GetMapping("/{paymentId}")
    public PaymentDtos.PaymentResponse getPayment(
            @PathVariable UUID paymentId,
            @RequestParam(required = false) boolean includeLedger) {
        return null;
    }

    @PatchMapping("/{paymentId}/capture")
    public PaymentDtos.PaymentResponse capturePayment(@PathVariable UUID paymentId) {
        return null;
    }

    @DeleteMapping("/{paymentId}")
    public ResponseEntity<Void> voidPayment(@PathVariable UUID paymentId) {
        return ResponseEntity.noContent().build();
    }

    public String helperNotAnEndpoint(UUID id) {
        return id.toString();
    }
}
