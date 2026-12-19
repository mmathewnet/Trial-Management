package com.cip.controlplane.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.application.TenantSchemaVersions;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

import tools.jackson.databind.JsonNode;

/**
 * Migration API (plan 002 section 7, D10, D11), with the worker and orchestrator running against the test changelog.
 *
 * <p>Spec 002, task T08: TS-002-17, TS-002-20, TS-002-26, TS-002-27 (part), TS-002-36 (part).
 */
// Closed after the class: its job worker / orchestrator must not keep running during other tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"cp.jobs.worker-enabled=true",
        "cp.migration.orchestrator-enabled=true", "cp.provisioning.changelog=db/changelog/tenant-test/db.changelog-tenant.yaml"})
class MigrationApiTest extends KeycloakIntegrationTest {

    private static final String WAVES = "/api/v1/migrations/waves";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantDdl ddl;

    @Autowired
    private SchemaMigrator migrator;

    @Autowired
    private TenantSchemaVersions versions;

    private TestApi api;
    private String admin;
    private TenantSeeder seeder;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        api = new TestApi(port);
        admin = KeycloakTestServer.platformUserToken("pa-user");
        seeder = new TenantSeeder(ddl, migrator, versions);
    }

    @AfterEach
    void tearDown() {
        api.close();
        TestDb.dropTenantSchemasAndRoles();
    }

    // ----- TS-002-17 -----

    @Test
    @DisplayName("TS-002-17 a wave while a tenant is more than one version behind returns 409 tenants-behind")
    void tenantsBehind() {
        List<UUID> tenants = seeder.seed("behind", 2, "ACTIVE");
        TestDb.execute("UPDATE control.tenant_schema_versions SET version = 0 WHERE tenant_id = '" + tenants.get(0) + "'");

        api.assertProblem(api.post(WAVES, admin, Map.of("targetVersion", 2)), 409, "tenants-behind");
        assertThat(TestDb.count("control.migration_waves")).isZero();
    }

    @Test
    @DisplayName("TS-002-17 a second wave while one is running or paused returns 409 wave-in-progress")
    void waveInProgress() {
        TestDb.execute("INSERT INTO control.migration_waves (id, target_version, status, created_by, created_at) VALUES ('"
                + UUID.randomUUID() + "', 2, 'PAUSED', 'test', now())");

        api.assertProblem(api.post(WAVES, admin, Map.of("targetVersion", 2)), 409, "wave-in-progress");
    }

    @Test
    @DisplayName("TS-002-17 an unknown version, a missing version or out-of-range limits return 422")
    void invalidWave() {
        api.assertProblem(api.post(WAVES, admin, Map.of("targetVersion", 99)), 422, "validation-error");
        api.assertProblem(api.post(WAVES, admin, Map.of()), 422, "validation-error");
        api.assertProblem(api.post(WAVES, admin, Map.of("targetVersion", 2, "batchSize", 0)), 422, "validation-error");
        api.assertProblem(api.post(WAVES, admin, Map.of("targetVersion", 2, "parallelism", 6)), 422, "validation-error");
    }

    // ----- TS-002-20 -----

    @Test
    @DisplayName("TS-002-20 pause stops new batches, resume continues; pausing a completed wave returns 409")
    void pauseAndResume() {
        seeder.seed("pause", 4, "ACTIVE");
        HttpResponse<String> started = api.post(WAVES, admin, Map.of("targetVersion", 2, "batchSize", 1, "parallelism", 1));
        assertThat(started.statusCode()).as(started.body()).isEqualTo(202);
        String id = api.body(started).get("id").asString();

        HttpResponse<String> paused = api.post(WAVES + "/" + id + ":pause", admin, "{}");
        assertThat(paused.statusCode()).as(paused.body()).isEqualTo(200);
        assertThat(api.body(paused).get("status").asString()).isEqualTo("PAUSED");
        long started1 = TestDb.count("control.migration_wave_tenants WHERE wave_id = '" + id + "' AND job_id IS NOT NULL");
        sleep(1500);
        assertThat(TestDb.count("control.migration_wave_tenants WHERE wave_id = '" + id + "' AND job_id IS NOT NULL"))
                .as("no new batch while paused").isEqualTo(started1);

        assertThat(api.post(WAVES + "/" + id + ":resume", admin, "{}").statusCode()).isEqualTo(200);
        await(() -> "COMPLETED".equals(TestDb.value("SELECT status FROM control.migration_waves WHERE id = '" + id + "'")), "wave COMPLETED");

        HttpResponse<String> late = api.post(WAVES + "/" + id + ":pause", admin, "{}");
        api.assertProblem(late, 409, "invalid-wave-state");
        assertThat(api.body(late).get("currentStatus").asString()).isEqualTo("COMPLETED");
        assertThat(TestDb.rows("SELECT action FROM control.audit_events WHERE target = 'wave/" + id + "' ORDER BY occurred_at"))
                .extracting(r -> r.get("action")).containsExactly("migration.wave.start", "migration.wave.pause", "migration.wave.resume");
    }

    @Test
    @DisplayName("002-T08 GET /migrations/waves/{id} shows counts per batch; unknown id → 404")
    void waveView() {
        seeder.seed("view", 3, "ACTIVE");
        String id = api.body(api.post(WAVES, admin, Map.of("targetVersion", 2, "batchSize", 2))).get("id").asString();
        await(() -> "COMPLETED".equals(TestDb.value("SELECT status FROM control.migration_waves WHERE id = '" + id + "'")), "wave COMPLETED");

        JsonNode wave = api.body(api.get(WAVES + "/" + id, KeycloakTestServer.platformUserToken("ps-user")));
        assertThat(wave.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(wave.get("batches")).hasSize(2);
        assertThat(wave.get("batches").get(0).get("succeeded").asInt()).isEqualTo(1);
        assertThat(wave.get("batches").get(1).get("succeeded").asInt()).isEqualTo(2);
        api.assertProblem(api.get(WAVES + "/" + UUID.randomUUID(), admin), 404, "not-found");
    }

    // ----- TS-002-26, TS-002-36 -----

    @Test
    @DisplayName("TS-002-26 migration status: latest version, count per version, paged items, filters")
    void status() {
        List<UUID> tenants = seeder.seed("stat", 3, "ACTIVE");
        TestDb.execute("UPDATE control.tenant_schema_versions SET status = 'MIGRATION_FAILED' WHERE tenant_id = '" + tenants.get(1) + "'");

        JsonNode all = api.body(api.get("/api/v1/migrations/status", Map.of("page[size]", "2"),
                KeycloakTestServer.platformUserToken("ps-user")));
        assertThat(all.get("latestVersion").asInt()).isEqualTo(2);
        assertThat(all.get("counts").get("1").asLong()).isEqualTo(3);
        assertThat(all.get("items")).hasSize(2);
        String next = all.get("page").get("next").asString();
        JsonNode second = api.body(api.get("/api/v1/migrations/status", Map.of("page[size]", "2", "page[after]", next), admin));
        assertThat(second.get("items")).hasSize(1);
        assertThat(second.get("page").get("next").isNull()).isTrue();

        List<String> slugs = new ArrayList<>();
        all.get("items").forEach(i -> slugs.add(i.get("slug").asString()));
        second.get("items").forEach(i -> slugs.add(i.get("slug").asString()));
        assertThat(slugs).containsExactly("stat-ax", "stat-bx", "stat-cx");

        JsonNode failed = api.body(api.get("/api/v1/migrations/status", Map.of("status", "MIGRATION_FAILED"), admin));
        assertThat(failed.get("items")).hasSize(1);
        assertThat(failed.get("items").get(0).get("tenantId").asString()).isEqualTo(tenants.get(1).toString());
        api.assertProblem(api.get("/api/v1/migrations/status", Map.of("status", "BROKEN"), admin), 422, "validation-error");

        // TS-002-36: slugs only, never schema or role names.
        assertThat(api.get("/api/v1/migrations/status", admin).body()).doesNotContain("tenant_stat", "_rw");
    }

    @Test
    @DisplayName("002-T08 Platform support can read migrations but not start, pause or resume a wave")
    void permissions() {
        String support = KeycloakTestServer.platformUserToken("ps-user");

        assertThat(api.get("/api/v1/migrations/status", support).statusCode()).isEqualTo(200);
        api.assertProblem(api.post(WAVES, support, Map.of("targetVersion", 2)), 403, "forbidden");
        api.assertProblem(api.post(WAVES + "/" + UUID.randomUUID() + ":pause", support, "{}"), 403, "forbidden");
        api.assertProblem(api.get("/api/v1/migrations/status", KeycloakTestServer.clientToken("crm-reader")), 403, "forbidden");
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(60);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            sleep(100);
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
