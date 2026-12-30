package dev.terraprime.codeintel.webhook;

import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.web.dto.WebhookAckResponse;
import dev.terraprime.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

@RestController
@RequestMapping("/webhooks/github")
public class GitHubWebhookController {

    private final GitHubWebhookService webhookService;
    private final GitHubAppProperties properties;

    public GitHubWebhookController(GitHubWebhookService webhookService, GitHubAppProperties properties) {
        this.webhookService = webhookService;
        this.properties = properties;
    }

    @PostMapping
    public ResponseEntity<WebhookAckResponse> receiveWebhook(
            HttpServletRequest request,
            @RequestHeader(value = "X-GitHub-Event", required = false) String eventType,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature256) throws IOException {

        byte[] rawBody = readBoundedBody(request.getInputStream(), properties.maxWebhookBodyBytes());
        GitHubWebhookService.WebhookResult result = webhookService.processWebhook(
                eventType,
                deliveryId,
                signature256,
                rawBody,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
        return ResponseEntity.status(result.status()).body(result.body());
    }

    private static byte[] readBoundedBody(InputStream inputStream, long maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        long total = 0;
        int read;
        while ((read = inputStream.read(chunk)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new WebhookException(HttpStatus.PAYLOAD_TOO_LARGE,
                        "Webhook payload exceeds maximum allowed size of " + maxBytes + " bytes.");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }
}