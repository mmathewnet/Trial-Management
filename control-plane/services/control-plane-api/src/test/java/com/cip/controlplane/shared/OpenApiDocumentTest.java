package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.TestApi;

/**
 * The OpenAPI 3.1 document generated from the code equals the committed {@code openapi.yaml} (spec 010 FR-010-7).
 * After an intended API change, regenerate it with {@code ./gradlew test -PopenapiUpdate} and commit the file.
 *
 * <p>Spec 001, task T16: TS-001-62.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiDocumentTest extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Test
    @DisplayName("TS-001-62 the generated OpenAPI document equals the committed openapi.yaml")
    void documentMatchesCommittedFile() throws IOException {
        Path committed = Path.of(System.getProperty("ctms.openapiFile", "openapi.yaml"));
        String generated;
        try (TestApi api = new TestApi(port)) {
            HttpResponse<String> response = api.get("/v3/api-docs.yaml", null);
            assertThat(response.statusCode()).isEqualTo(200);
            generated = normalise(response.body());
        }
        assertThat(generated).contains("openapi: 3.1", "/api/v1/tenants", "/internal/v1/tenant-directory/{slug}")
                .doesNotContain("test-probe", "test-only");

        if (Boolean.getBoolean("ctms.openapiUpdate")) {
            Files.writeString(committed, generated, StandardCharsets.UTF_8);
            return;
        }
        assertThat(committed).as("committed openapi.yaml; generate it with -PopenapiUpdate").exists();
        assertThat(generated).as("generated document differs from %s; regenerate with -PopenapiUpdate", committed)
                .isEqualTo(normalise(Files.readString(committed, StandardCharsets.UTF_8)));
    }

    private static String normalise(String yaml) {
        return yaml.replace("\r\n", "\n").strip() + "\n";
    }
}
