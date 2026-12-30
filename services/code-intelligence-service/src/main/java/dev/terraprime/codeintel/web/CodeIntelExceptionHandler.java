package dev.terraprime.codeintel.web;

import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorAuthenticationException;
import dev.terraprime.codeintel.connector.exception.ConnectorException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.webhook.WebhookException;
import dev.terraprime.common.web.CorrelationIdFilter;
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
public class CodeIntelExceptionHandler {

    private static final String BASE_URI = "https://terraprime.dev/errors/";

    @ExceptionHandler(WebhookException.class)
    public ProblemDetail handleWebhook(WebhookException ex, HttpServletRequest request) {
        return buildProblem(ex.getStatus(), "webhook-rejected",
                "Webhook Validation Failed", ex.getMessage(), request);
    }

    @ExceptionHandler(ConnectorAccessRevokedException.class)
    public ProblemDetail handleConnectorRevoked(ConnectorAccessRevokedException ex, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "scm-access-revoked",
                "Source Control Access Revoked", ex.getMessage(), request);
    }

    @ExceptionHandler(ConnectorAuthenticationException.class)
    public ProblemDetail handleConnectorAuth(ConnectorAuthenticationException ex, HttpServletRequest request) {
        return buildProblem(HttpStatus.BAD_GATEWAY, "scm-authentication-failed",
                "Source Control Authentication Failed", ex.getMessage(), request);
    }

    @ExceptionHandler(ConnectorNotFoundException.class)
    public ProblemDetail handleConnectorNotFound(ConnectorNotFoundException ex, HttpServletRequest request) {
        return buildProblem(HttpStatus.NOT_FOUND, "scm-resource-not-found",
                "Source Control Resource Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(ConnectorTransientException.class)
    public ProblemDetail handleConnectorTransient(ConnectorTransientException ex, HttpServletRequest request) {
        return buildProblem(HttpStatus.BAD_GATEWAY, "scm-upstream-unavailable",
                "Source Control Provider Unavailable", ex.getMessage(), request);
    }

    @ExceptionHandler(ConnectorException.class)
    public ProblemDetail handleConnectorGeneric(ConnectorException ex, HttpServletRequest request) {
        return buildProblem(HttpStatus.BAD_REQUEST, "scm-connector-error",
                "Source Control Connector Error", ex.getMessage(), request);
    }

    private ProblemDetail buildProblem(
            HttpStatus status,
            String slug,
            String title,
            String detail,
            HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(BASE_URI + slug));
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now().toString());
        String correlationId = MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}