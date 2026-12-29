package dev.terraprime.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Strips client-supplied internal identity headers and guarantees
 * an X-Correlation-Id header on all gateway requests and responses.
 * Note: X-Tenant-Id may be passed by the SPA as a requested workspace selector,
 * and is verified downstream against database membership and OPA.
 */
@Component
public class CorrelationAndSanitizationFilter implements GlobalFilter, Ordered {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incomingCorr = exchange.getRequest().getHeaders().getFirst(CORRELATION_HEADER);
        String correlationId = (incomingCorr == null || incomingCorr.isBlank())
                ? UUID.randomUUID().toString()
                : incomingCorr.trim();

        ServerHttpRequest sanitized = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove("X-Actor-Id");
                    headers.remove("X-Actor-Roles");
                    headers.remove("X-Internal-Trust");
                    headers.set(CORRELATION_HEADER, correlationId);
                })
                .build();

        exchange.getResponse().getHeaders().set(CORRELATION_HEADER, correlationId);
        return chain.filter(exchange.mutate().request(sanitized).build());
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
