package dev.terraprime.common.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.info.Info;

/**
 * Shared OpenAPI 3.1 metadata builder for TERRA PRIME services.
 */
public final class OpenApiCommonSupport {

    private OpenApiCommonSupport() {
    }

    public static OpenAPI createOpenApi(String serviceTitle, String description) {
        return new OpenAPI(SpecVersion.V31)
                .info(new Info()
                        .title(serviceTitle)
                        .version("0.1.0-stage1")
                        .description(description));
    }
}
