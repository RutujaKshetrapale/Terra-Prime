package dev.terraprime.registry.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenApiIngestionPipelineTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OpenApiIngestionPipeline pipeline = new OpenApiIngestionPipeline(
            objectMapper,
            new OpenApiRefValidator(),
            new OpenApiCanonicalNormalizer(objectMapper),
            2_097_152L
    );

    @Test
    void normalizesOpenApi30YamlIntoCanonical31AndExtractsEndpoints() throws Exception {
        String yaml = readFixture("fixtures/payments-v1-openapi-3.0.yaml");
        OpenApiIngestionResult result = pipeline.ingest(yaml);

        assertThat(result.sourceFormat()).isEqualTo(SpecFormat.YAML);
        assertThat(result.sourceOpenApiVersion()).isEqualTo("3.0.3");
        assertThat(result.canonicalOpenApiVersion()).isEqualTo("3.1.0");
        assertThat(result.contentHash()).hasSize(64);
        assertThat(result.validationStatus()).isIn(ValidationStatus.VALID, ValidationStatus.VALID_WITH_WARNINGS);
        assertThat(result.endpoints()).hasSize(3);
        assertThat(result.endpoints())
                .extracting(ExtractedEndpoint::operationId)
                .containsExactly("createPayment", "getLegacyPaymentStatus", "getPaymentById");
        assertThat(result.endpoints().get(1).deprecated()).isTrue();

        JsonNode canonical = objectMapper.readTree(result.canonicalJson());
        assertThat(canonical.get("openapi").asText()).isEqualTo("3.1.0");
        assertThat(canonical.get("jsonSchemaDialect").asText())
                .isEqualTo("https://spec.openapis.org/oas/3.1/dialect/base");
        JsonNode failureNoteType = canonical.at("/components/schemas/CreatePaymentRequest/properties/failureNote/type");
        assertThat(failureNoteType.isArray()).isTrue();
        assertThat(failureNoteType.toString()).contains("string", "null");
        assertThat(canonical.at("/components/schemas/CreatePaymentRequest/properties/amountMinor/exclusiveMinimum").asInt())
                .isZero();
        assertThat(canonical.at("/components/schemas/PaymentReceipt/properties/reversalRef/anyOf").isArray()).isTrue();
    }

    @Test
    void producesIdenticalCanonicalJsonAndHashForEquivalentYamlAndJsonSpecs() throws Exception {
        String yaml = readFixture("fixtures/payments-v1-openapi-3.0.yaml");
        String json = readFixture("fixtures/payments-v1-openapi-3.0.json");

        OpenApiIngestionResult fromYaml = pipeline.ingest(yaml);
        OpenApiIngestionResult fromJson = pipeline.ingest(json);

        assertThat(fromJson.sourceFormat()).isEqualTo(SpecFormat.JSON);
        assertThat(fromJson.canonicalJson()).isEqualTo(fromYaml.canonicalJson());
        assertThat(fromJson.contentHash()).isEqualTo(fromYaml.contentHash());
    }

    @Test
    void validatesAndIngestsOpenApi31Yaml() throws Exception {
        String yaml = readFixture("fixtures/ledger-v2-openapi-3.1.yaml");
        OpenApiIngestionResult result = pipeline.ingest(yaml);

        assertThat(result.sourceFormat()).isEqualTo(SpecFormat.YAML);
        assertThat(result.sourceOpenApiVersion()).isEqualTo("3.1.0");
        assertThat(result.canonicalOpenApiVersion()).isEqualTo("3.1.0");
        assertThat(result.endpoints()).hasSize(2);
        assertThat(result.endpoints())
                .extracting(ExtractedEndpoint::httpMethod)
                .containsExactly("GET", "POST");
    }

    @Test
    void rejectsExternalRemoteRefWithoutNetworkAccess() throws Exception {
        String yaml = readFixture("fixtures/invalid-external-ref.yaml");

        assertThatThrownBy(() -> pipeline.ingest(yaml))
                .isInstanceOf(OpenApiValidationException.class)
                .satisfies(ex -> assertThat(((OpenApiValidationException) ex).getErrors().values().toString())
                        .contains("External or non-local $ref is prohibited"));
    }

    @Test
    void rejectsUnresolvedInternalRef() {
        String yaml = """
                openapi: 3.1.0
                info:
                  title: Broken Ref API
                  version: 1.0.0
                paths:
                  /broken:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                $ref: "#/components/schemas/DoesNotExist"
                """;
        assertThatThrownBy(() -> pipeline.ingest(yaml))
                .isInstanceOf(OpenApiValidationException.class)
                .satisfies(ex -> assertThat(((OpenApiValidationException) ex).getErrors().values().toString())
                        .contains("Unresolved internal $ref target"));
    }

    @Test
    void rejectsMalformedYamlAndJsonAndUnsupportedVersions() {
        assertThatThrownBy(() -> pipeline.ingest("openapi: [unclosed"))
                .isInstanceOf(OpenApiValidationException.class);
        assertThatThrownBy(() -> pipeline.ingest("{\"openapi\": \"3.1.0\", "))
                .isInstanceOf(OpenApiValidationException.class);
        assertThatThrownBy(() -> pipeline.ingest("{\"swagger\": \"2.0\", \"info\": {\"title\": \"Old\", \"version\": \"1\"}}"))
                .isInstanceOf(OpenApiValidationException.class)
                .satisfies(ex -> assertThat(((OpenApiValidationException) ex).getErrors()).containsKey("swagger"));
        assertThatThrownBy(() -> pipeline.ingest("openapi: 4.0.0\ninfo:\n  title: Future\n  version: 1.0\npaths: {}"))
                .isInstanceOf(OpenApiValidationException.class)
                .satisfies(ex -> assertThat(((OpenApiValidationException) ex).getErrors()).containsKey("openapi"));
    }

    @Test
    void rejectsOversizedPayloadAboveConfiguredLimit() {
        OpenApiIngestionPipeline tinyPipeline = new OpenApiIngestionPipeline(
                objectMapper,
                new OpenApiRefValidator(),
                new OpenApiCanonicalNormalizer(objectMapper),
                64L);
        assertThatThrownBy(() -> tinyPipeline.ingest("openapi: 3.1.0\ninfo:\n  title: Too Large Spec Title Exceeding Limit\n  version: 1.0.0\npaths: {}"))
                .isInstanceOf(ResponseStatusException.class);
    }

    private String readFixture(String path) throws Exception {
        return new String(new ClassPathResource(path).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
