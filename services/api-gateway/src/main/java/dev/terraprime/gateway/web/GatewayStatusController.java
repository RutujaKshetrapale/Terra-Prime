package dev.terraprime.gateway.web;

import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/gateway")
public class GatewayStatusController {

    @GetMapping("/status")
    public Mono<Map<String, Object>> status(ServerHttpRequest request) {
        String corr = request.getHeaders().getFirst("X-Correlation-Id");
        return Mono.just(Map.of(
                "service", "api-gateway",
                "status", "UP",
                "stage", "stage-1-foundation",
                "correlationId", corr != null ? corr : UUID.randomUUID().toString(),
                "timestamp", Instant.now().toString()
        ));
    }
}
