package dev.terraprime.release;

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
public class ReleaseGovernanceApplication extends BaseServiceSecurityConfig {

    public static void main(String[] args) {
        SpringApplication.run(ReleaseGovernanceApplication.class, args);
    }

    @Bean
    public OpenAPI releaseGovernanceOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME Release Governance Service",
                "Stage 1 foundation for release risk assessments and test execution tracking.");
    }
}
