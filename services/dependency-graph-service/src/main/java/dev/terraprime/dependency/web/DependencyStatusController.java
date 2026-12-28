package dev.terraprime.dependency.web;

import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.common.web.SystemStatusResponse;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/dependencies")
public class DependencyStatusController {

    @GetMapping("/status")
    public SystemStatusResponse status() {
        return new SystemStatusResponse(
                "dependency-graph-service",
                "UP",
                "stage-1-foundation",
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY),
                Instant.now());
    }
}
