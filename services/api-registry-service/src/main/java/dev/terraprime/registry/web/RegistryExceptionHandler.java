package dev.terraprime.registry.web;

import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.registry.openapi.OpenApiValidationException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.time.Instant;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RegistryExceptionHandler {

    @ExceptionHandler(OpenApiValidationException.class)
    public ProblemDetail handleOpenApiValidation(
            OpenApiValidationException ex,
            HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setType(URI.create("https://terraprime.dev/errors/openapi-validation-failed"));
        problem.setTitle("OpenAPI Validation Failed");
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("errors", ex.getErrors());
        String correlationId = MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}
