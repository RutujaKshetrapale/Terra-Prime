package dev.terraprime.dependency;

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
public class DependencyGraphApplication extends BaseServiceSecurityConfig {

    public static void main(String[] args) {
        SpringApplication.run(DependencyGraphApplication.class, args);
    }

    @Bean
    public OpenAPI dependencyGraphOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME Dependency Graph Service",
                "Stage 1 foundation for Neo4j static/runtime dependency graph intelligence.");
    }
}
