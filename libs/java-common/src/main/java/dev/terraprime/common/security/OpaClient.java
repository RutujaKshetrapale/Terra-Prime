package dev.terraprime.common.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Fail-closed Open Policy Agent (OPA) REST decision client.
 * Any network failure, invalid response, or missing allow field evaluates to false (DENY).
 */
public class OpaClient {

    private static final Logger log = LoggerFactory.getLogger(OpaClient.class);

    private final RestClient restClient;
    private final String policyPath;

    public OpaClient(String opaBaseUrl, String policyPath) {
        this.restClient = RestClient.builder()
                .baseUrl(opaBaseUrl)
                .build();
        this.policyPath = policyPath;
    }

    public boolean isAllowed(Map<String, Object> input) {
        try {
            OpaResponse response = restClient.post()
                    .uri(policyPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("input", input))
                    .retrieve()
                    .body(OpaResponse.class);
            return response != null && Boolean.TRUE.equals(response.result());
        } catch (Exception ex) {
            log.warn("OPA authorization evaluation failed; failing closed (DENY): {}", ex.getMessage());
            return false;
        }
    }

    public record OpaResponse(Boolean result) {
    }
}
