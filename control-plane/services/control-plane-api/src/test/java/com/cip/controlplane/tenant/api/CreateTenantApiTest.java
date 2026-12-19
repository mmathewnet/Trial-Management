package com.cip.controlplane.tenant.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /api/v1/tenants} (FR-001-1, -2, -4; plan section 6).
 *
 * <p>Spec 001, task T09: TS-001-01, TS-001-02, TS-001-19, TS-001-25, TS-001-36 (slug and display name; the search
 * part of TS-001-36 comes with search in T11).
 */
@Tag("acceptance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CreateTenantApiTest extends KeycloakIntegrationTest {

    private static final String TENANTS = "/api/v1/tenants";
    private static final List<String> WRITTEN_TABLES =
            List.of("control.tenants", "control.tenant_status_history", "control.jobs", "control.audit_events");

    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    private HttpClient client;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        client.close();
    }

    // ----- TS-001-01 -----

    @Test
    @DisplayName("TS-001-01 create returns 202 with REQUESTED and a job id, and writes tenant, history, audit and job")
    void createTenant() throws Exception {
        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), validBody("acme-labs"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        JsonNode body = json.readTree(response.body());
        UUID tenantId = UUID.fromString(body.get("tenantId").asString());
        UUID jobId = UUID.fromString(body.get("jobId").asString());
        assertThat(body.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(response.headers().firstValue("Location")).hasValue(TENANTS + "/" + tenantId);

        Map<String, Object> tenant = row("SELECT * FROM control.tenants WHERE id = '" + tenantId + "'");
        assertThat(tenant).containsEntry("slug", "acme-labs")
                .containsEntry("status", "REQUESTED")
                .containsEntry("display_name", "Acme Labs")
                .containsEntry("plan_code", "growth")
                .containsEntry("first_admin_email", "admin@acme.example")
                .containsEntry("schema_name", "tenant_acme_labs")
                .containsEntry("db_role", "tenant_acme_labs_rw")
                .containsEntry("realm_name", "t-acme-labs")
                .containsEntry("subdomain", "acme-labs")
                .containsEntry("created_by", "client:crm-writer");

        Map<String, Object> job = row("SELECT * FROM control.jobs WHERE tenant_id = '" + tenantId + "'");
        assertThat(job).containsEntry("id", jobId).containsEntry("type", "PROVISION").containsEntry("status", "QUEUED");

        Map<String, Object> history = row("SELECT * FROM control.tenant_status_history WHERE tenant_id = '" + tenantId + "'");
        assertThat(history).containsEntry("from_status", null).containsEntry("to_status", "REQUESTED")
                .containsEntry("actor", "client:crm-writer");
        assertThat(history.get("request_id")).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());

        Map<String, Object> audit = row("SELECT * FROM control.audit_events WHERE tenant_id = '" + tenantId + "'");
        assertThat(audit).containsEntry("action", "tenant.create").containsEntry("result", "SUCCESS")
                .containsEntry("actor", "client:crm-writer").containsEntry("actor_realm", "platform")
                .containsEntry("target", "tenant/" + tenantId);
        assertThat((String) audit.get("after")).contains("\"slug\": \"acme-labs\"").doesNotContain("admin@acme.example");

        assertThat(count("control.tenants")).isEqualTo(1);
        assertThat(count("control.jobs")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-001-01 the email is stored lower-cased and the display name trimmed")
    void normalisesInput() throws Exception {
        Map<String, Object> body = validBody("acme-labs");
        body.put("firstAdminEmail", "Admin@ACME.example");
        body.put("displayName", "  Acme Labs  ");

        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), body);

        assertThat(response.statusCode()).isEqualTo(202);
        assertThat(row("SELECT first_admin_email, display_name FROM control.tenants"))
                .containsEntry("first_admin_email", "admin@acme.example").containsEntry("display_name", "Acme Labs");
    }

    // ----- TS-001-02 -----

    @Test
    @DisplayName("TS-001-02 a duplicate slug returns 409 slug-taken and writes nothing")
    void duplicateSlug() throws Exception {
        String token = KeycloakTestServer.clientToken("crm-writer");
        assertThat(create(token, validBody("acme-labs")).statusCode()).isEqualTo(202);
        Map<String, Long> before = counts();

        HttpResponse<String> response = create(token, validBody("acme-labs"));

        assertProblem(response, 409, "slug-taken");
        assertThat(counts()).isEqualTo(before);
    }

    @ParameterizedTest(name = "TS-001-02 reserved slug \"{0}\" returns 422 slug-reserved")
    @ValueSource(strings = {"platform", "admin", "api", "www", "app", "control", "public", "keycloak"})
    @DisplayName("TS-001-02 a reserved slug returns 422 slug-reserved and writes nothing")
    void reservedSlug(String slug) throws Exception {
        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), validBody(slug));

        assertProblem(response, 422, "slug-reserved");
        assertThat(counts()).allSatisfy((table, n) -> assertThat(n).as(table).isZero());
    }

    // ----- TS-001-19 -----

    @Test
    @DisplayName("TS-001-19 after create, the tenant detail shows the PROVISION job as current job")
    void detailShowsCurrentJob() throws Exception {
        JsonNode created = json.readTree(create(KeycloakTestServer.clientToken("crm-writer"), validBody("acme-labs")).body());
        String tenantId = created.get("tenantId").asString();

        HttpResponse<String> response = get(TENANTS + "/" + tenantId, KeycloakTestServer.platformUserToken("ps-user"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode detail = json.readTree(response.body());
        assertThat(detail.get("id").asString()).isEqualTo(tenantId);
        assertThat(detail.get("slug").asString()).isEqualTo("acme-labs");
        assertThat(detail.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(detail.get("subdomain").asString()).isEqualTo("acme-labs");
        assertThat(detail.get("currentJob").get("id").asString()).isEqualTo(created.get("jobId").asString());
        assertThat(detail.get("currentJob").get("type").asString()).isEqualTo("PROVISION");
        assertThat(detail.get("currentJob").get("status").asString()).isEqualTo("QUEUED");
        // Infrastructure names never appear in the public API (plan section 9, TS-001-34).
        assertThat(detail.has("schemaName")).isFalse();
        assertThat(detail.has("dbRole")).isFalse();
        assertThat(detail.has("realmName")).isFalse();
    }

    // ----- TS-001-25 -----

    static List<Arguments> invalidBodies() {
        return List.of(
                Arguments.of("missing slug", without("slug"), "slug"),
                Arguments.of("missing displayName", without("displayName"), "displayName"),
                Arguments.of("missing planCode", without("planCode"), "planCode"),
                Arguments.of("missing firstAdminEmail", without("firstAdminEmail"), "firstAdminEmail"),
                Arguments.of("blank displayName", with("displayName", "   "), "displayName"),
                Arguments.of("displayName over 200", with("displayName", "x".repeat(201)), "displayName"),
                Arguments.of("slug too short", with("slug", "ab"), "slug"),
                Arguments.of("slug too long", with("slug", "a".repeat(32)), "slug"),
                Arguments.of("slug uppercase", with("slug", "Acme"), "slug"),
                Arguments.of("slug double hyphen", with("slug", "ac--me"), "slug"),
                Arguments.of("bad email", with("firstAdminEmail", "not-an-email"), "firstAdminEmail"),
                Arguments.of("email over 320", with("firstAdminEmail", "a".repeat(310) + "@example.test"), "firstAdminEmail"),
                Arguments.of("unknown plan code", with("planCode", "platinum"), "planCode"),
                Arguments.of("unknown property", with("isAdmin", true), "isAdmin"));
    }

    @ParameterizedTest(name = "TS-001-25 {0} returns 422 naming {2}")
    @MethodSource("invalidBodies")
    @DisplayName("TS-001-25 an invalid body returns 422 with field-level problem details and writes nothing")
    void invalidBody(String name, Map<String, Object> body, String field) throws Exception {
        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), body);

        assertProblem(response, 422, "validation-error");
        JsonNode errors = json.readTree(response.body()).get("errors");
        assertThat(errors).as(response.body()).isNotNull();
        assertThat(errors.valueStream().map(e -> e.get("field").asString())).contains(field);
        assertThat(counts()).allSatisfy((table, n) -> assertThat(n).as(table).isZero());
    }

    @Test
    @DisplayName("TS-001-25 a body over 16 KB returns 413")
    void bodyTooLarge() throws Exception {
        Map<String, Object> body = validBody("acme-labs");
        body.put("displayName", "x".repeat(17 * 1024));

        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), body);

        assertProblem(response, 413, "payload-too-large");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("TS-001-25 a chunked body over 16 KB returns 413")
    void chunkedBodyTooLarge() throws Exception {
        byte[] bytes = json.writeValueAsBytes(Map.of("slug", "acme-labs", "displayName", "x".repeat(17 * 1024),
                "planCode", "growth", "firstAdminEmail", "admin@acme.example"));
        HttpRequest request = request(TENANTS, KeycloakTestServer.clientToken("crm-writer"))
                .header("Content-Type", "application/json")
                // No length known in advance: the client streams the body in chunks.
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(bytes)))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertProblem(response, 413, "payload-too-large");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("TS-001-25 errors never echo the submitted email")
    void errorsDoNotEchoEmail() throws Exception {
        Map<String, Object> body = validBody("Bad Slug");
        body.put("firstAdminEmail", "secret.person@acme.example");

        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), body);

        assertThat(response.statusCode()).isEqualTo(422);
        assertThat(response.body()).doesNotContain("secret.person");
    }

    // ----- TS-001-36 -----

    @ParameterizedTest(name = "TS-001-36 slug \"{0}\" is refused")
    @ValueSource(strings = {"'; DROP TABLE control.tenants; --", "tenant_x; SET ROLE cp_migrator", "acme' OR '1'='1",
            "\u0430cme-labs", "acme\u2010labs", "acme labs"})
    @DisplayName("TS-001-36 injection and look-alike slugs are refused with 422, no SQL error")
    void injectionSlugsRefused(String slug) throws Exception {
        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), validBody(slug));

        assertProblem(response, 422, "validation-error");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("TS-001-36 SQL in the display name is stored as plain text")
    void injectionDisplayNameIsPlainText() throws Exception {
        String displayName = "Robert'); DROP TABLE control.tenants; --";
        Map<String, Object> body = validBody("acme-labs");
        body.put("displayName", displayName);

        HttpResponse<String> response = create(KeycloakTestServer.clientToken("crm-writer"), body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        assertThat(row("SELECT display_name FROM control.tenants")).containsEntry("display_name", displayName);
    }

    // ----- permissions -----

    @Test
    @DisplayName("T09 Platform support cannot create a tenant")
    void supportCannotCreate() throws Exception {
        assertProblem(create(KeycloakTestServer.platformUserToken("ps-user"), validBody("acme-labs")), 403, "forbidden");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("T09 a Platform admin can create a tenant")
    void adminCanCreate() throws Exception {
        HttpResponse<String> response = create(KeycloakTestServer.platformUserToken("pa-user"), validBody("acme-labs"));

        assertThat(response.statusCode()).isEqualTo(202);
        assertThat((String) row("SELECT created_by FROM control.tenants").get("created_by")).startsWith("user:");
    }

    // ----- helpers -----

    static Map<String, Object> validBody(String slug) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("slug", slug);
        body.put("displayName", "Acme Labs");
        body.put("planCode", "growth");
        body.put("firstAdminEmail", "admin@acme.example");
        return body;
    }

    private static Map<String, Object> without(String field) {
        Map<String, Object> body = validBody("acme-labs");
        body.remove(field);
        return body;
    }

    private static Map<String, Object> with(String field, Object value) {
        Map<String, Object> body = validBody("acme-labs");
        body.put(field, value);
        return body;
    }

    private HttpResponse<String> create(String token, Map<String, Object> body) throws Exception {
        HttpRequest request = request(TENANTS, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return client.send(request(path, token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path, String token) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token);
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("type").asString()).isEqualTo("/problems/" + type);
    }

    private static Map<String, Object> row(String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            assertThat(rs.next()).as("row for: " + sql).isTrue();
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                Object value = rs.getObject(i);
                // jsonb comes back as the driver's PGobject, whose toString() is the JSON text.
                boolean json = value != null && value.getClass().getSimpleName().equals("PGobject");
                row.put(rs.getMetaData().getColumnName(i), json ? value.toString() : value);
            }
            assertThat(rs.next()).as("exactly one row for: " + sql).isFalse();
            return row;
        }
    }

    private static Map<String, Long> counts() throws SQLException {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : WRITTEN_TABLES) {
            counts.put(table, count(table));
        }
        return counts;
    }

    private static long count(String table) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT count(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
