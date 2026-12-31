package com.acme.payments;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@FeignClient(name = "fraud-service", url = "https://fraud.internal")
@RequestMapping("/api/v1/fraud")
public interface FraudClient {
    @GetMapping("/checks/{orderId}")
    String checkOrder(@PathVariable String orderId);
}
