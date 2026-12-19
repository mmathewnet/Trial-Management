package com.cip.controlplane.shared.web;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;

/**
 * OpenAPI 3.1 description generated from the code (spec 010 FR-010-7). The committed {@code openapi.yaml} must
 * equal it (TS-001-62). The document endpoint is off in production ({@code springdoc.api-docs.enabled}).
 */
@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI controlPlaneOpenApi() {
        return new OpenAPI()
                .info(new Info().title("CTMS Control Plane API").version("v1")
                        .description("Tenant registry and lifecycle (spec 001). Errors are RFC 9457 problem details; "
                                + "every response carries X-Request-Id."))
                // Relative, so the document does not depend on the host or port it was generated on.
                .servers(List.of(new Server().url("/")))
                .components(new Components().addSecuritySchemes("bearer", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                        .description("Access token from Keycloak realm platform")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}
