package dev.terraprime.common.web;

import dev.terraprime.common.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Propagates correlation ID and trusted gateway tenant header into SLF4J MDC
 * and guarantees cleanup on thread exit.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String TENANT_HEADER = "X-Tenant-Id";
    public static final String MDC_CORRELATION_KEY = "correlationId";
    public static final String MDC_TENANT_KEY = "tenantId";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String correlationId = request.getHeader(CORRELATION_HEADER);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        String tenantId = request.getHeader(TENANT_HEADER);

        MDC.put(MDC_CORRELATION_KEY, correlationId);
        if (tenantId != null && !tenantId.isBlank()) {
            MDC.put(MDC_TENANT_KEY, tenantId.trim());
        }
        response.setHeader(CORRELATION_HEADER, correlationId);

        try (TenantContext.Scope ignored = TenantContext.openScope(tenantId)) {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_CORRELATION_KEY);
            MDC.remove(MDC_TENANT_KEY);
        }
    }
}
