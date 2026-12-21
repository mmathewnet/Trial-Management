package com.cip.controlplane.identity.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;

import com.cip.controlplane.shared.security.SecurityProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keycloak Admin REST API as {@code cp-identity} (plan 003 D2): a user with role {@code create-realm} only, signing in
 * through {@code admin-cli}. JDK HTTP client and Jackson, no Keycloak library. Errors carry the status and path, never
 * the response body (it can echo personal data).
 */
@Component
public class KeycloakAdminClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final IdentityProperties properties;
    private final String baseUrl;
    private final Clock clock;
    private final Tracer tracer;
    private final MeterRegistry meters;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final JsonMapper json = JsonMapper.builder().build();

    private String token;
    private Instant tokenRefreshAt = Instant.MIN;

    public KeycloakAdminClient(IdentityProperties properties, SecurityProperties security, Clock clock, Tracer tracer,
            MeterRegistry meters) {
        this.properties = properties;
        this.baseUrl = security.keycloakUrl();
        this.clock = clock;
        this.tracer = tracer;
        this.meters = meters;
    }

    /**
     * The path without realm name, ids or query, for spans, metrics and errors (plan 003 section 9): for example
     * {@code /admin/realms/{realm}/users/{id}/role-mappings/realm}.
     */
    static String template(String path) {
        return path.replaceAll("\\?.*$", "")
                .replaceAll("^/admin/realms/[^/]+", "/admin/realms/{realm}")
                .replaceAll("/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "/{id}");
    }

    /** A failed call: HTTP status and the path template, nothing from the response body. */
    public static class KeycloakException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final int status;

        KeycloakException(String method, String path, int status) {
            super("Keycloak " + method + " " + path + " returned " + status);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public Optional<JsonNode> get(String path) {
        HttpResponse<String> response = send("GET", path, null);
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        check("GET", path, response);
        return Optional.of(json.readTree(response.body()));
    }

    /** POST; returns the id from the {@code Location} header if Keycloak sends one. */
    public Optional<String> post(String path, Object body) {
        HttpResponse<String> response = send("POST", path, body);
        check("POST", path, response);
        return response.headers().firstValue("Location").map(l -> l.substring(l.lastIndexOf('/') + 1));
    }

    public void put(String path, Object body) {
        check("PUT", path, send("PUT", path, body));
    }

    public void delete(String path) {
        HttpResponse<String> response = send("DELETE", path, null);
        if (response.statusCode() != 404) {
            check("DELETE", path, response);
        }
    }

    /** Path segment, URL-encoded. */
    public static String seg(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** One span {@code identity.keycloak} and one {@code cp.identity.calls} count per call (TS-003-40). */
    @SuppressWarnings("try") // the scope only puts the span in context
    private HttpResponse<String> send(String method, String path, Object body) {
        String template = template(path);
        Span span = tracer.nextSpan().name("identity.keycloak").tag("http.method", method).tag("path", template).start();
        String result = "failure";
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            HttpResponse<String> response = call(method, path, body);
            int status = response.statusCode();
            result = status < 300 ? "success" : status == 404 ? "not_found" : "failure";
            span.tag("http.status_code", String.valueOf(status));
            return response;
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
            Counter.builder("cp.identity.calls").description("Keycloak Admin API calls")
                    .tag("operation", method + " " + template).tag("result", result).register(meters).increment();
        }
    }

    private HttpResponse<String> call(String method, String path, Object body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token());
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted calling Keycloak", e);
        } catch (IOException e) {
            throw new IllegalStateException("Keycloak unreachable", e);
        }
    }

    private static void check(String method, String path, HttpResponse<String> response) {
        if (response.statusCode() >= 300) {
            throw new KeycloakException(method, template(path), response.statusCode());
        }
    }

    /** Admin token through admin-cli, reused until 30 seconds before it expires. */
    private synchronized String token() {
        Instant now = clock.instant();
        if (token == null || !now.isBefore(tokenRefreshAt)) {
            String form = "grant_type=password&client_id=admin-cli&username=" + enc(properties.adminUsername())
                    + "&password=" + enc(properties.adminPassword());
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/realms/" + properties.adminRealm()
                            + "/protocol/openid-connect/token"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    throw new KeycloakException("POST", "/realms/{admin}/protocol/openid-connect/token", response.statusCode());
                }
                JsonNode body = json.readTree(response.body());
                token = body.get("access_token").asString();
                tokenRefreshAt = now.plusSeconds(body.get("expires_in").asLong()).minusSeconds(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted getting a Keycloak admin token", e);
            } catch (IOException e) {
                throw new IllegalStateException("Keycloak unreachable", e);
            }
        }
        return token;
    }

    /** Forces a new token, for example after creating a realm (the new realm's rights come with a new token). */
    public synchronized void refreshToken() {
        token = null;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
