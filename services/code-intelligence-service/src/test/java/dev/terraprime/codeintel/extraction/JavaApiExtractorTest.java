package dev.terraprime.codeintel.extraction;

import dev.terraprime.codeintel.extraction.model.ExtractedCallSite;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class JavaApiExtractorTest {

    private final JavaApiExtractor extractor = new JavaApiExtractor(new TreeSitterJavaScanner());

    @Test
    void extractsSpringRestControllerEndpointsDtosAndOutboundClients() throws Exception {
        Path fixtureRoot = resolveFixturesRoot().resolve("java-payments-api");

        String dtosSrc = Files.readString(fixtureRoot.resolve("src/main/java/com/acme/payments/PaymentDtos.java"));
        FileExtractionResult dtoRes = extractor.extract(
                "src/main/java/com/acme/payments/PaymentDtos.java", "blob-1", dtosSrc);
        assertThat(dtoRes.status()).isEqualTo(FileParseStatus.PARSED);
        assertThat(dtoRes.dtos()).extracting("name")
                .containsExactlyInAnyOrder("CreatePaymentRequest", "PaymentResponse");

        String ctrlSrc = Files.readString(fixtureRoot.resolve("src/main/java/com/acme/payments/PaymentController.java"));
        FileExtractionResult ctrlRes = extractor.extract(
                "src/main/java/com/acme/payments/PaymentController.java", "blob-2", ctrlSrc);
        assertThat(ctrlRes.status()).isEqualTo(FileParseStatus.PARSED);
        assertThat(ctrlRes.language()).isEqualTo(SourceLanguage.JAVA);
        assertThat(ctrlRes.endpoints()).hasSize(4);
        assertThat(ctrlRes.endpoints())
                .extracting(e -> e.httpMethod() + " " + e.routeTemplate())
                .containsExactlyInAnyOrder(
                        "POST /api/v1/payments",
                        "GET /api/v1/payments/{paymentId}",
                        "PATCH /api/v1/payments/{paymentId}/capture",
                        "DELETE /api/v1/payments/{paymentId}");
        // helperNotAnEndpoint must NOT be exposed as an API endpoint
        assertThat(ctrlRes.endpoints())
                .extracting(ExtractedEndpoint::symbolName)
                .doesNotContain("helperNotAnEndpoint");

        ExtractedEndpoint postEp = ctrlRes.endpoints().stream()
                .filter(e -> "POST".equals(e.httpMethod()))
                .findFirst().orElseThrow();
        assertThat(postEp.requestDto()).contains("CreatePaymentRequest");
        assertThat(postEp.responseDto()).contains("PaymentResponse");

        assertThat(ctrlRes.callSites()).hasSize(1);
        ExtractedCallSite restCall = ctrlRes.callSites().getFirst();
        assertThat(restCall.clientLibrary()).isEqualTo("restclient");
        assertThat(restCall.httpMethod()).isEqualTo("POST");
        assertThat(restCall.targetUrlOrPath()).isEqualTo("https://ledger.internal/api/v1/entries");

        String feignSrc = Files.readString(fixtureRoot.resolve("src/main/java/com/acme/payments/FraudClient.java"));
        FileExtractionResult feignRes = extractor.extract(
                "src/main/java/com/acme/payments/FraudClient.java", "blob-3", feignSrc);
        assertThat(feignRes.callSites()).hasSize(1);
        assertThat(feignRes.callSites().getFirst().clientLibrary()).isEqualTo("openfeign");
        assertThat(feignRes.callSites().getFirst().targetUrlOrPath())
                .isEqualTo("https://fraud.internal/api/v1/fraud/checks/{orderId}");
    }

    @Test
    void skipsMvcControllerViewMethodsWithoutResponseBodyAndHandlesMalformedJavaSafely() throws Exception {
        String mvcSource = """
                package com.acme.portal;
                import org.springframework.stereotype.Controller;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RequestMapping;
                import org.springframework.web.bind.annotation.ResponseBody;

                @Controller
                @RequestMapping("/portal")
                public class PortalController {
                    @GetMapping("/home")
                    public String homeView() {
                        return "index";
                    }

                    @GetMapping("/status")
                    @ResponseBody
                    public String statusJson() {
                        return "ok";
                    }
                }
                """;
        FileExtractionResult mvcRes = extractor.extract("PortalController.java", "blob-mvc", mvcSource);
        assertThat(mvcRes.status()).isEqualTo(FileParseStatus.PARSED);
        assertThat(mvcRes.endpoints()).hasSize(1);
        assertThat(mvcRes.endpoints().getFirst().routeTemplate()).isEqualTo("/portal/status");
        assertThat(mvcRes.warnings()).anyMatch(w -> "MVC_VIEW_METHOD_SKIPPED".equals(w.code()));

        Path brokenPath = resolveFixturesRoot().resolve("java-payments-api/src/main/java/com/acme/payments/BrokenSyntax.java");
        FileExtractionResult brokenRes = extractor.extract("BrokenSyntax.java", "blob-bad", Files.readString(brokenPath));
        assertThat(brokenRes.status()).isEqualTo(FileParseStatus.FAILED);
        assertThat(brokenRes.warnings()).anyMatch(w -> "JAVA_SYNTAX_ERROR".equals(w.code()));
    }

    private static Path resolveFixturesRoot() {
        for (Path candidate : new Path[]{
                Path.of("tests", "fixtures"),
                Path.of("..", "..", "tests", "fixtures")
        }) {
            if (Files.isDirectory(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        throw new IllegalStateException("Unable to locate tests/fixtures directory");
    }
}
