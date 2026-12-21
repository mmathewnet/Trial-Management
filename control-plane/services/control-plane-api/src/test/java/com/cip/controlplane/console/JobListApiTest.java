package com.cip.controlplane.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

import tools.jackson.databind.JsonNode;

/**
 * {@code GET /api/v1/jobs} (spec 010 plan D7): newest first, filters, cursor paging.
 *
 * <p>Spec 010, task T02: TS-010-12.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JobListApiTest extends KeycloakIntegrationTest {

    private static final String JOBS = "/api/v1/jobs";
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Value("${local.server.port}")
    private int port;

    private TestApi api;
    private String support;
    private UUID alpha;
    private UUID beta;
    /** Ids in creation order (oldest first). */
    private final List<UUID> created = new ArrayList<>();

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        support = KeycloakTestServer.platformUserToken("ps-user");
        alpha = TestDb.seedTenant("jobs-alpha", "ACTIVE");
        beta = TestDb.seedTenant("jobs-beta", "ACTIVE");
        // 30 jobs, one a minute: alternate tenants; every third a MIGRATE; every fifth FAILED with a redacted error.
        for (int i = 0; i < 30; i++) {
            UUID id = UUID.randomUUID();
            String type = i % 3 == 0 ? "MIGRATE" : "PROVISION";
            String status = i % 5 == 0 ? "FAILED" : "SUCCEEDED";
            TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, attempts, last_error, run_after, created_at) VALUES ('"
                    + id + "', '" + type + "', '" + (i % 2 == 0 ? alpha : beta) + "', '" + status + "', 1, "
                    + (status.equals("FAILED") ? "'step create-schema failed on <schema>'" : "NULL") + ", '" + T0 + "', '"
                    + T0.plus(i, ChronoUnit.MINUTES) + "')");
            created.add(id);
        }
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    @Test
    @DisplayName("TS-010-12 newest first, 25 by default, then the rest through the cursor")
    void pagesNewestFirst() {
        JsonNode first = ok(Map.of());
        assertThat(ids(first)).hasSize(25).first().isEqualTo(created.get(29));
        assertThat(ids(first).get(24)).isEqualTo(created.get(5));

        JsonNode second = ok(Map.of("page[after]", first.get("page").get("next").asString()));
        assertThat(ids(second)).containsExactly(created.get(4), created.get(3), created.get(2), created.get(1), created.get(0));
        assertThat(second.get("page").get("next").isNull()).isTrue();
    }

    @Test
    @DisplayName("TS-010-12 filters tenantId, type and status, alone and combined, with a page size")
    void filters() {
        assertThat(ids(ok(Map.of("tenantId", alpha.toString())))).hasSize(15)
                .allSatisfy(id -> assertThat(created.indexOf(id) % 2).isZero());
        assertThat(ids(ok(Map.of("type", "MIGRATE")))).hasSize(10);
        assertThat(ids(ok(Map.of("status", "FAILED")))).hasSize(6);
        // alpha (even i), MIGRATE (i % 3 == 0), FAILED (i % 5 == 0): i = 0
        assertThat(ids(ok(Map.of("tenantId", alpha.toString(), "type", "MIGRATE", "status", "FAILED"))))
                .containsExactly(created.get(0));
        JsonNode small = ok(Map.of("type", "PROVISION", "page[size]", "3"));
        assertThat(ids(small)).containsExactly(created.get(29), created.get(28), created.get(26));
        assertThat(small.get("page").get("next").isNull()).isFalse();
    }

    @Test
    @DisplayName("TS-010-12 items: no steps, a redacted last error, nothing internal")
    void itemShape() {
        JsonNode failed = ok(Map.of("status", "FAILED", "page[size]", "1")).get("items").get(0);

        assertThat(failed.has("steps")).isFalse();
        assertThat(failed.get("lastError").asString()).contains("<schema>");
        assertThat(failed.get("type").asString()).isNotBlank();
        assertThat(failed.toString()).doesNotContain("tenant_jobs", "t-jobs", "_rw");
    }

    @Test
    @DisplayName("TS-010-12 invalid filters or cursor → 422 validation-error with every field error")
    void invalid() {
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("tenantId", "not-a-uuid");
        bad.put("type", "NOPE");
        bad.put("status", "DONE");
        bad.put("page[size]", "101");
        bad.put("page[after]", "%%%");
        HttpResponse<String> response = api.get(JOBS, bad, support);

        api.assertProblem(response, 422, "validation-error");
        List<String> fields = new ArrayList<>();
        api.body(response).get("errors").forEach(e -> fields.add(e.get("field").asString()));
        assertThat(fields).containsExactlyInAnyOrder("tenantId", "type", "status", "page[size]", "page[after]");
    }

    private JsonNode ok(Map<String, String> query) {
        HttpResponse<String> response = api.get(JOBS, query, support);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return api.body(response);
    }

    private static List<UUID> ids(JsonNode page) {
        List<UUID> out = new ArrayList<>();
        page.get("items").forEach(item -> out.add(UUID.fromString(item.get("id").asString())));
        return out;
    }
}
