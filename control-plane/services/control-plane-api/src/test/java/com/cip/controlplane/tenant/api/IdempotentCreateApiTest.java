package com.cip.controlplane.tenant.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.shared.idempotency.IdempotencyCleanup;
import com.cip.controlplane.shared.idempotency.IdempotentRequests;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code Idempotency-Key} on create (FR-001-8, plan section 7 and D7).
 *
 * <p>Spec 001, task T10: TS-001-06, TS-001-16, TS-001-17, TS-001-18.
 */
@Tag("acceptance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdempotentCreateApiTest extends KeycloakIntegrationTest {

    private static final String TENANTS = "/api/v1/tenants";

    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private IdempotencyCleanup cleanup;

    private HttpClient client;
    private String writer;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        client = HttpClient.newHttpClient();
        writer = KeycloakTestServer.clientToken("crm-writer");
    }

    @AfterEach
    void tearDown() {
        client.close();
    }

    // ----- TS-001-06 -----

    @Test
    @DisplayName("TS-001-06 the same Idempotency-Key twice creates one tenant and replays the first answer")
    void sameKeyTwice() throws Exception {
        HttpResponse<String> first = create(writer, "key-001", body("acme-labs"));
        HttpResponse<String> second = create(writer, "key-001", body("acme-labs"));

        assertThat(first.statusCode()).as(first.body()).isEqualTo(202);
        assertThat(second.statusCode()).as(second.body()).isEqualTo(202);
        assertThat(json.readTree(second.body())).isEqualTo(json.readTree(first.body()));
        assertThat(second.headers().firstValue("Location")).isEqualTo(first.headers().firstValue("Location"));
        assertThat(second.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(first.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(count("control.tenants")).isEqualTo(1);
        assertThat(count("control.jobs")).isEqualTo(1);
        assertThat(count("control.audit_events")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-001-06 a refused create is replayed too, with its original problem")
    void clientErrorReplayed() throws Exception {
        HttpResponse<String> first = create(writer, "key-reserved", body("platform"));
        HttpResponse<String> second = create(writer, "key-reserved", body("platform"));

        assertThat(first.statusCode()).isEqualTo(422);
        assertThat(second.statusCode()).isEqualTo(422);
        assertThat(json.readTree(second.body()).get("type").asString()).isEqualTo("/problems/slug-reserved");
        assertThat(second.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(second.headers().firstValue("Idempotent-Replayed")).hasValue("true");
    }

    @Test
    @DisplayName("TS-001-06 without a key, each request is handled on its own")
    void noKey() throws Exception {
        assertThat(create(writer, null, body("acme-labs")).statusCode()).isEqualTo(202);
        assertThat(create(writer, null, body("acme-labs")).statusCode()).isEqualTo(409);
        assertThat(count("control.idempotency_keys")).isZero();
    }

    @Test
    @DisplayName("TS-001-06 the key's response is saved in the create transaction")
    void keyStoredAsDone() throws Exception {
        create(writer, "key-002", body("acme-labs"));

        Map<String, Object> row = row("SELECT caller, state, response_status FROM control.idempotency_keys");
        assertThat(row).containsEntry("caller", "client:crm-writer").containsEntry("state", "DONE")
                .containsEntry("response_status", 202);
    }

    // ----- TS-001-16 -----

    @Test
    @DisplayName("TS-001-16 the same key with a different body returns 422 idempotency-key-reused, no second tenant")
    void sameKeyDifferentBody() throws Exception {
        assertThat(create(writer, "key-003", body("acme-labs")).statusCode()).isEqualTo(202);

        HttpResponse<String> response = create(writer, "key-003", body("other-labs"));

        assertProblem(response, 422, "idempotency-key-reused");
        assertThat(count("control.tenants")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-001-16 property order and whitespace do not change the request hash")
    void canonicalBody() throws Exception {
        String a = "{\"slug\":\"acme-labs\",\"displayName\":\"Acme Labs\",\"planCode\":\"growth\",\"firstAdminEmail\":\"admin@acme.example\"}";
        String b = "{ \"firstAdminEmail\" : \"admin@acme.example\", \"planCode\":\"growth\",\n \"displayName\":\"Acme Labs\", \"slug\":\"acme-labs\" }";

        assertThat(createRaw(writer, "key-004", a).statusCode()).isEqualTo(202);
        HttpResponse<String> second = createRaw(writer, "key-004", b);

        assertThat(second.statusCode()).as(second.body()).isEqualTo(202);
        assertThat(second.headers().firstValue("Idempotent-Replayed")).hasValue("true");
    }

    @ParameterizedTest(name = "TS-001-16 malformed key \"{0}\" returns 422")
    @ValueSource(strings = {"has space", "semi;colon", "dot.not.allowed",
            "kkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk"})
    @DisplayName("TS-001-16 a malformed key returns 422 and creates nothing")
    void malformedKey(String key) throws Exception {
        HttpResponse<String> response = create(writer, key, body("acme-labs"));

        assertProblem(response, 422, "validation-error");
        assertThat(json.readTree(response.body()).get("errors").get(0).get("field").asString()).isEqualTo("Idempotency-Key");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("TS-001-16 a request whose first attempt is still running returns 409 request-in-progress")
    void inProgress() throws Exception {
        insertKey("client:crm-writer", "key-005", requestHash(body("acme-labs")), "IN_PROGRESS",
                OffsetDateTime.now(), OffsetDateTime.now().plusHours(24));

        assertProblem(create(writer, "key-005", body("acme-labs")), 409, "request-in-progress");
        assertThat(count("control.tenants")).isZero();
    }

    @Test
    @DisplayName("T10 a key left IN_PROGRESS for over 5 minutes is treated as abandoned and can be used again")
    void abandonedInProgress() throws Exception {
        insertKey("client:crm-writer", "key-006", requestHash(body("acme-labs")), "IN_PROGRESS",
                OffsetDateTime.now().minusMinutes(6), OffsetDateTime.now().plusHours(23));

        assertThat(create(writer, "key-006", body("acme-labs")).statusCode()).isEqualTo(202);
    }

    // ----- TS-001-17 -----

    @Test
    @DisplayName("TS-001-17 concurrent requests with the same key create exactly one tenant")
    void concurrentSameKey() throws Exception {
        int parallel = 8;
        ExecutorService pool = Executors.newFixedThreadPool(parallel);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < parallel; i++) {
                Callable<HttpResponse<String>> call = () -> {
                    start.await();
                    return create(writer, "key-race", body("acme-labs"));
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            String tenantId = null;
            for (Future<HttpResponse<String>> future : futures) {
                HttpResponse<String> response = future.get();
                statuses.add(response.statusCode());
                if (response.statusCode() == 202) {
                    String id = json.readTree(response.body()).get("tenantId").asString();
                    assertThat(tenantId == null || tenantId.equals(id)).as("every 202 names the same tenant").isTrue();
                    tenantId = id;
                }
            }
            assertThat(statuses).allMatch(s -> s == 202 || s == 409).contains(202);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("control.tenants")).isEqualTo(1);
        assertThat(count("control.jobs")).isEqualTo(1);
    }

    // ----- TS-001-18 -----

    @Test
    @DisplayName("TS-001-18 keys are per caller: another caller's identical key creates its own tenant")
    void keysPerCaller() throws Exception {
        assertThat(create(writer, "shared-key", body("acme-labs")).statusCode()).isEqualTo(202);

        HttpResponse<String> other = create(KeycloakTestServer.platformUserToken("pa-user"), "shared-key", body("beta-labs"));

        assertThat(other.statusCode()).as(other.body()).isEqualTo(202);
        assertThat(other.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(count("control.tenants")).isEqualTo(2);
        assertThat(count("control.idempotency_keys")).isEqualTo(2);
    }

    @Test
    @DisplayName("TS-001-18 the cleanup task deletes keys older than 24 hours and keeps the rest")
    void cleanupDeletesExpiredKeys() throws Exception {
        insertKey("client:crm-writer", "old", "a".repeat(64), "DONE",
                OffsetDateTime.now().minusHours(25), OffsetDateTime.now().minusHours(1));
        insertKey("client:crm-writer", "fresh", "b".repeat(64), "DONE",
                OffsetDateTime.now().minusHours(1), OffsetDateTime.now().plusHours(23));

        int deleted = cleanup.deleteExpired();

        assertThat(deleted).isEqualTo(1);
        assertThat(row("SELECT key FROM control.idempotency_keys")).containsEntry("key", "fresh");
    }

    @Test
    @DisplayName("TS-001-18 an expired key can be used again for a new request")
    void expiredKeyReusable() throws Exception {
        insertKey("client:crm-writer", "key-007", "c".repeat(64), "DONE",
                OffsetDateTime.now().minusHours(25), OffsetDateTime.now().minusHours(1));

        HttpResponse<String> response = create(writer, "key-007", body("acme-labs"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
    }

    // ----- helpers -----

    private static Map<String, Object> body(String slug) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("slug", slug);
        body.put("displayName", "Acme Labs");
        body.put("planCode", "growth");
        body.put("firstAdminEmail", "admin@acme.example");
        return body;
    }

    private String requestHash(Map<String, Object> body) {
        return IdempotentRequests.requestHash("POST", TENANTS, body, json);
    }

    private HttpResponse<String> create(String token, String key, Map<String, Object> body) throws Exception {
        return createRaw(token, key, json.writeValueAsString(body));
    }

    private HttpResponse<String> createRaw(String token, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + TENANTS))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json");
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.get("type").asString()).isEqualTo("/problems/" + type);
    }

    private static void insertKey(String caller, String key, String hash, String state, OffsetDateTime createdAt,
            OffsetDateTime expiresAt) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                PreparedStatement ps = c.prepareStatement("INSERT INTO control.idempotency_keys "
                        + "(caller, key, request_hash, state, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, caller);
            ps.setString(2, key);
            ps.setString(3, hash);
            ps.setString(4, state);
            ps.setObject(5, createdAt);
            ps.setObject(6, expiresAt);
            ps.executeUpdate();
        }
    }

    private static Map<String, Object> row(String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                row.put(rs.getMetaData().getColumnName(i), rs.getObject(i));
            }
            assertThat(rs.next()).isFalse();
            return row;
        }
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
