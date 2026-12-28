package dev.terraprime.platform;

import dev.terraprime.common.openapi.OpenApiCommonSupport;
import dev.terraprime.common.security.BaseServiceSecurityConfig;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.common.web.GlobalProblemExceptionHandler;
import io.swagger.v3.oas.models.OpenAPI;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({CorrelationIdFilter.class, GlobalProblemExceptionHandler.class})
public class PlatformCoreApplication extends BaseServiceSecurityConfig {

    public static void main(String[] args) {
        SpringApplication.run(PlatformCoreApplication.class, args);
    }

    @Bean
    public OpenAPI platformCoreOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME Platform Core Service",
                "Stage 1 foundation for tenant, team, approval, notification, and audit governance.");
    }
}
