package io.dagrion;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.*;
import org.springframework.context.annotation.*;

@Configuration
public class OpenApi {
  @Bean
  org.springdoc.core.models.GroupedOpenApi integrationApi() {
    return org.springdoc.core.models.GroupedOpenApi.builder().group("integration").pathsToMatch("/api/**").pathsToExclude("/api/internal/**","/api/auth/oauth2/**").build();
  }
  @Bean
  org.springdoc.core.models.GroupedOpenApi workerApi() {
    return org.springdoc.core.models.GroupedOpenApi.builder().group("internal-workers").pathsToMatch("/api/internal/**").build();
  }
  @Bean
  OpenAPI documentation() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Dagrion API")
                .version("1.0.0")
                .description(
                    "Durable DAG execution. At-least-once delivery; external effects require"
                        + " idempotency. Worker routes require the WorkerSecret scheme; project"
                        + " routes require JWT or a scoped API key."))
        .components(
            new Components()
                .addSecuritySchemes(
                    "JWT",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT"))
                .addSecuritySchemes(
                    "ApiKey",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-API-Key"))
                .addSecuritySchemes(
                    "WorkerSecret",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-Worker-Secret")))
        .addSecurityItem(new SecurityRequirement().addList("JWT"))
        .addSecurityItem(new SecurityRequirement().addList("ApiKey"));
  }
}
