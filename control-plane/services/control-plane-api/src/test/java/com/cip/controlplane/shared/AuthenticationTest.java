package com.cip.controlplane.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.support.SecuredProbeController;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Authentication and permissions against a real Keycloak (constitution 7.4).
 *
 * <p>Spec 001, task T07: TS-001-30, TS-001-31, TS-001-32, plus the permission check on test-only endpoints (the
 * full matrix on the real endpoints is TS-001-33, task T16).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationTest extends KeycloakIntegrationTest {

    private static final String READ = SecuredProbeController.BASE + "/read";
    private static final String CREATE = SecuredProbeController.BASE + "/create";
    private static final String DIRECTORY = "/internal/v1/test-probe/directory";

    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private HttpClient client;

    @BeforeEach
    void openClient() {
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    // ----- TS-001-30 -----

    @Test
    @DisplayName("TS-001-30 every endpoint without a token returns 401 problem details")
    void everyEndpointNeedsAToken() throws Exception {
        List<String[]> endpoints = protectedEndpoints();
        assertThat(endpoints).isNotEmpty();
        for (String[] endpoint : endpoints) {
            HttpResponse<String> response = call(endpoint[0], endpoint[1], null);
            assertProblem(response, 401, "unauthenticated", endpoint[0] + " " + endpoint[1]);
            assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
        }
    }

    @ParameterizedTest(name = "TS-001-30 Authorization \"{0}\" returns 401")
    @ValueSource(strings = {"Bearer not-a-jwt", "Bearer ", "Basic cGEtdXNlcjpzZWNyZXQ=", "Token abc"})
    @DisplayName("TS-001-30 a malformed Authorization header returns 401")
    void malformedAuthorizationHeader(String header) throws Exception {
        HttpRequest request = request(READ).header("Authorization", header).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertProblem(response, 401, "unauthenticated", header);
    }

    // ----- TS-001-31 -----

    @Test
    @DisplayName("TS-001-31 an expired token returns 401")
    void expiredToken() throws Exception {
        String token = KeycloakTestServer.clientToken(KeycloakTestServer.SHORT_LIVED_CLIENT);
        assertThat(call("GET", READ, token).statusCode()).as("fresh token works").isEqualTo(200);

        // Lifetime 5 s, clock skew 0 s in tests (KeycloakIntegrationTest).
        Thread.sleep(6_500);

        HttpResponse<String> response = call("GET", READ, token);
        assertProblem(response, 401, "unauthenticated", "expired");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer error=\"invalid_token\"");
        assertThat(response.body()).doesNotContainIgnoringCase("expired");
    }

    @Test
    @DisplayName("TS-001-31 a token with a wrong signature returns 401")
    void wrongSignature() throws Exception {
        String valid = KeycloakTestServer.platformUserToken("pa-user");
        String[] parts = valid.split("\\.");
        SignedJWT original = SignedJWT.parse(valid);
        SignedJWT forged = new SignedJWT(original.getHeader(), original.getJWTClaimsSet());
        forged.sign(new RSASSASigner(newRsaKey().getPrivate()));
        String tampered = parts[0] + "." + parts[1] + "." + forged.serialize().split("\\.")[2];

        assertProblem(call("GET", READ, tampered), 401, "unauthenticated", "wrong signature");
    }

    @Test
    @DisplayName("TS-001-31 a token from an unknown issuer returns 401")
    void unknownIssuer() throws Exception {
        String token = selfSignedToken("https://attacker.example/realms/platform");

        assertProblem(call("GET", READ, token), 401, "unauthenticated", "unknown issuer");
    }

    @Test
    @DisplayName("TS-001-31 a self-signed token naming the trusted issuer returns 401")
    void selfSignedTokenWithTrustedIssuer() throws Exception {
        String token = selfSignedToken(KeycloakTestServer.issuer(KeycloakTestServer.PLATFORM));

        assertProblem(call("GET", READ, token), 401, "unauthenticated", "self-signed");
    }

    @Test
    @DisplayName("TS-001-31 a token from Keycloak's master realm returns 401")
    void masterRealmToken() throws Exception {
        assertProblem(call("GET", READ, KeycloakTestServer.masterAdminToken()), 401, "unauthenticated", "master");
    }

    // ----- TS-001-32 -----

    @Test
    @DisplayName("TS-001-32 a tenant-realm token, even a tenant admin's, gets 403 on the Platform API")
    void tenantRealmTokenForbidden() throws Exception {
        TestDb.seedTenant("acme-labs", "ACTIVE");
        String token = KeycloakTestServer.tenantUserToken("acme-labs");
        List<String[]> platformEndpoints = protectedEndpoints().stream()
                .filter(e -> e[1].startsWith("/api/v1/tenants") || e[1].startsWith("/internal/"))
                .toList();
        assertThat(platformEndpoints).isNotEmpty();

        for (String[] endpoint : platformEndpoints) {
            assertProblem(call(endpoint[0], endpoint[1], token), 403, "forbidden", endpoint[0] + " " + endpoint[1]);
        }
    }

    // ----- Permissions (preview of TS-001-33 on test-only endpoints) -----

    @ParameterizedTest(name = "{0} on {1} {2} → {3}")
    @CsvSource({
            "pa-user,        GET,  " + READ + ",       200",
            "pa-user,        POST, " + CREATE + ",     200",
            "pa-user,        POST, " + SecuredProbeController.BASE + "/suspend,    200",
            "pa-user,        POST, " + SecuredProbeController.BASE + "/reactivate, 200",
            "pa-user,        GET,  " + DIRECTORY + ",  403",
            "ps-user,        GET,  " + READ + ",       200",
            "ps-user,        POST, " + CREATE + ",     403",
            "ps-user,        POST, " + SecuredProbeController.BASE + "/suspend,    403",
            "ps-user,        POST, " + SecuredProbeController.BASE + "/reactivate, 403",
            "crm-writer,     POST, " + CREATE + ",     200",
            "crm-writer,     GET,  " + READ + ",       403",
            "crm-reader,     GET,  " + READ + ",       200",
            "crm-reader,     POST, " + CREATE + ",     403",
            "dp-service,     GET,  " + DIRECTORY + ",  200",
            "dp-service,     GET,  " + READ + ",       403",
            "dp-service,     POST, " + CREATE + ",     403"})
    @DisplayName("T07 roles and scopes grant exactly their permissions")
    void permissions(String caller, String method, String path, int expected) throws Exception {
        String token = caller.endsWith("-user")
                ? KeycloakTestServer.platformUserToken(caller)
                : KeycloakTestServer.clientToken(caller);

        HttpResponse<String> response = call(method, path, token);

        if (expected == 200) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        } else {
            assertProblem(response, 403, "forbidden", caller + " " + path);
        }
    }

    @Test
    @DisplayName("T07 an /api endpoint without @RequiresPermission is refused even for a Platform admin")
    void unannotatedEndpointRefused() throws Exception {
        HttpResponse<String> response = call("GET", SecuredProbeController.BASE + "/unannotated",
                KeycloakTestServer.platformUserToken("pa-user"));

        assertProblem(response, 403, "forbidden", "unannotated");
    }

    @Test
    @DisplayName("T07 the health check needs no token")
    void healthIsPublic() throws Exception {
        assertThat(call("GET", "/actuator/health", null).statusCode()).isEqualTo(200);
    }

    // ----- helpers -----

    /** Every controller endpoint except test-only ones, the error page and API docs, with path variables filled in. */
    private List<String[]> protectedEndpoints() {
        List<String[]> endpoints = new ArrayList<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            for (String pattern : info.getPatternValues()) {
                // Test-only error probes, the error page, and the OpenAPI document (public in tests, off in production).
                if (pattern.startsWith("/test-only") || pattern.equals("/error") || pattern.startsWith("/v3/api-docs")) {
                    continue;
                }
                String path = pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                var methods = info.getMethodsCondition().getMethods();
                for (RequestMethod method : methods.isEmpty() ? List.of(RequestMethod.GET) : methods) {
                    endpoints.add(new String[] {method.name(), path});
                }
            }
        }
        return endpoints;
    }

    private HttpResponse<String> call(String method, String path, String token) throws Exception {
        HttpRequest.Builder builder = request(path);
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        HttpRequest request = method.equals("GET")
                ? builder.GET().build()
                : builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString("{}")).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private void assertProblem(HttpResponse<String> response, int status, String type, String context) throws Exception {
        assertThat(response.statusCode()).as("%s: %s", context, response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("type").asString()).isEqualTo("/problems/" + type);
        assertThat(body.get("requestId").asString())
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    private static String selfSignedToken(String issuer) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("realm_access", Map.of("roles", List.of("platform-admin")))
                .claim("scope", "tenants:write tenants:read directory:read")
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).keyID("forged").build(), claims);
        jwt.sign(new RSASSASigner(newRsaKey().getPrivate()));
        return jwt.serialize();
    }

    private static KeyPair newRsaKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }
}
