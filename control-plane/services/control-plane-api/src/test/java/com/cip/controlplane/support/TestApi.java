package com.cip.controlplane.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Small HTTP client for API tests against the running service. Close it after each test. */
public final class TestApi implements AutoCloseable {

    public static final String TENANTS = "/api/v1/tenants";

    private final int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    public TestApi(int port) {
        this.port = port;
    }

    public JsonMapper json() {
        return json;
    }

    public HttpResponse<String> get(String path, String token) {
        return send(request(path, token).GET().build());
    }

    /** GET with query parameters, URL-encoded (names such as {@code page[size]} included). */
    public HttpResponse<String> get(String path, Map<String, String> query, String token) {
        String encoded = query.entrySet().stream()
                .map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                .collect(Collectors.joining("&"));
        return get(encoded.isEmpty() ? path : path + "?" + encoded, token);
    }

    /** POST with extra headers, for example {@code If-Match} or {@code Idempotency-Key}. */
    public HttpResponse<String> post(String path, String token, Object body, Map<String, String> headers) {
        HttpRequest.Builder builder = request(path, token).header("Content-Type", "application/json");
        headers.forEach(builder::header);
        return send(builder.POST(HttpRequest.BodyPublishers.ofString(body instanceof String s ? s : json.writeValueAsString(body)))
                .build());
    }

    public HttpResponse<String> post(String path, String token, Object body) {
        return send(request(path, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body instanceof String s ? s : json.writeValueAsString(body)))
                .build());
    }

    public JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    /** Creates a tenant as {@code crm-writer} and returns its id. */
    public UUID createTenant(String slug, String displayName, String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("slug", slug);
        body.put("displayName", displayName);
        body.put("planCode", "growth");
        body.put("firstAdminEmail", email);
        HttpResponse<String> response = post(TENANTS, KeycloakTestServer.clientToken("crm-writer"), body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        return UUID.fromString(body(response).get("tenantId").asString());
    }

    public void assertProblem(HttpResponse<String> response, int status, String type) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(body(response).get("type").asString()).isEqualTo("/problems/" + type);
    }

    private HttpRequest.Builder request(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        client.close();
    }
}
