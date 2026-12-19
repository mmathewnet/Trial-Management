package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.ErrorProbeController;
import com.cip.controlplane.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every error is an RFC 9457 problem with a type under /problems/, and never leaks internals.
 * Every response carries X-Request-Id.
 *
 * <p>Spec 001, task T06: TS-001-35, TS-001-37 (on a test endpoint until T11).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProblemDetailsTest extends PostgresIntegrationTest {

    private static final String PROBLEM_JSON = "application/problem+json";

    /** Fragments that reveal implementation details (TS-001-35). */
    private static final List<String> FORBIDDEN_FRAGMENTS = List.of(
            "SELECT", "control.tenants", "db-internal", "first_admin_email", "Exception", "java.", "tools.jackson",
            "com.cip", "org.springframework", "trace", "\tat ", "localhost");

    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    private HttpClient client;

    @BeforeEach
    void openClient() {
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    // ----- TS-001-37 -----

    @Test
    @DisplayName("TS-001-37 malformed and unknown ids both return the same 404")
    void malformedAndUnknownIdGiveSame404() throws Exception {
        String unknownId = UUID.randomUUID().toString();
        HttpResponse<String> unknown = get("/test-only/things/" + unknownId);
        HttpResponse<String> malformed = get("/test-only/things/not-a-uuid");

        for (HttpResponse<String> response : List.of(unknown, malformed)) {
            assertProblem(response, 404, "not-found");
        }
        JsonNode a = json.readTree(unknown.body());
        JsonNode b = json.readTree(malformed.body());
        for (String field : List.of("type", "title", "status", "detail")) {
            assertThat(b.get(field)).as(field).isEqualTo(a.get(field));
        }
        assertThat(a.get("detail").asString()).doesNotContain(unknownId);
        assertThat(b.get("detail").asString()).doesNotContain("not-a-uuid");
    }

    // ----- TS-001-35 -----

    @Test
    @DisplayName("TS-001-35 a forced 500 reveals no stack trace, SQL, class name or host name")
    void internalErrorRevealsNothing() throws Exception {
        HttpResponse<String> response = get("/test-only/boom");

        assertProblem(response, 500, "internal-error");
        assertNoInternals(response);
    }

    @Test
    @DisplayName("TS-001-35 a forced 409 reveals nothing from its cause")
    void conflictRevealsNothing() throws Exception {
        HttpResponse<String> response = get("/test-only/conflict");

        assertProblem(response, 409, "slug-taken");
        assertThat(json.readTree(response.body()).get("detail").asString()).isEqualTo("The slug is already in use.");
        assertNoInternals(response);
    }

    @Test
    @DisplayName("TS-001-35 a forced 422 lists the invalid fields and reveals nothing else")
    void validationErrorRevealsNothing() throws Exception {
        HttpResponse<String> response = post("/test-only/things", "{\"name\":\"far-too-long-name\"}");

        assertProblem(response, 422, "validation-error");
        JsonNode errors = json.readTree(response.body()).get("errors");
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).get("field").asString()).isEqualTo("name");
        assertThat(errors.get(0).get("message").asString()).isNotBlank();
        assertThat(response.body()).doesNotContain("far-too-long-name");
        assertNoInternals(response);
    }

    @ParameterizedTest(name = "TS-001-35 unreadable body {0} gives a clean 422")
    @ValueSource(strings = {"{not json", "[1,2,3]", "{\"name\": {\"nested\": true}}", ""})
    @DisplayName("TS-001-35 unreadable request bodies give a clean 422")
    void unreadableBodyRevealsNothing(String body) throws Exception {
        HttpResponse<String> response = post("/test-only/things", body);

        assertProblem(response, 422, "validation-error");
        assertNoInternals(response);
    }

    @Test
    @DisplayName("T06 errors raised outside a controller still give a clean problem")
    void errorPageIsAProblem() throws Exception {
        HttpResponse<String> notFound = get("/test-only/send-error/404");
        HttpResponse<String> serverError = get("/test-only/send-error/500");

        assertProblem(notFound, 404, "not-found");
        assertProblem(serverError, 500, "internal-error");
        assertNoInternals(notFound);
        assertNoInternals(serverError);
    }

    @Test
    @DisplayName("T06 unknown path gives a not-found problem")
    void unknownPath() throws Exception {
        assertProblem(get("/test-only/no/such/path"), 404, "not-found");
    }

    @Test
    @DisplayName("T06 wrong method gives a method-not-allowed problem")
    void wrongMethod() throws Exception {
        assertProblem(post("/test-only/boom", "{}"), 405, "method-not-allowed");
    }

    @Test
    @DisplayName("T06 wrong content type gives an unsupported-media-type problem")
    void wrongContentType() throws Exception {
        HttpRequest request = request("/test-only/things")
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("name=x"))
                .build();
        assertProblem(client.send(request, HttpResponse.BodyHandlers.ofString()), 415, "unsupported-media-type");
    }

    // ----- X-Request-Id -----

    @Test
    @DisplayName("T06 a valid X-Request-Id is echoed and appears in the problem body")
    void requestIdEchoed() throws Exception {
        HttpRequest request = request("/test-only/boom").header("X-Request-Id", "req-123_abc.Z").GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("req-123_abc.Z");
        assertThat(json.readTree(response.body()).get("requestId").asString()).isEqualTo("req-123_abc.Z");
    }

    @Test
    @DisplayName("T06 a missing X-Request-Id is generated")
    void requestIdGenerated() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        String id = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(UUID.fromString(id)).isNotNull();
    }

    @ParameterizedTest(name = "T06 unsafe X-Request-Id \"{0}\" is replaced")
    @ValueSource(strings = {"has space", "semi;colon", "quote\"", "<script>",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    @DisplayName("T06 an unsafe X-Request-Id is replaced by a generated one")
    void unsafeRequestIdReplaced(String unsafe) throws Exception {
        HttpRequest request = request("/test-only/boom").header("X-Request-Id", unsafe).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        String id = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(id).isNotEqualTo(unsafe);
        assertThat(UUID.fromString(id)).isNotNull();
        assertThat(json.readTree(response.body()).get("requestId").asString()).isEqualTo(id);
    }

    // ----- helpers -----

    private void assertProblem(HttpResponse<String> response, int status, String type) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith(PROBLEM_JSON));
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("type").asString()).isEqualTo("/problems/" + type);
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("title").asString()).isNotBlank();
        assertThat(body.get("detail").asString()).isNotBlank();
        assertThat(body.get("requestId").asString())
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    private static void assertNoInternals(HttpResponse<String> response) {
        for (String fragment : FORBIDDEN_FRAGMENTS) {
            assertThat(response.body()).as("response body must not contain %s", fragment).doesNotContain(fragment);
        }
        assertThat(response.body()).doesNotContain(ErrorProbeController.INTERNAL_DETAIL);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }
}
