package com.cip.controlplane.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.cip.controlplane.job.application.JobAdministration;
import com.cip.controlplane.migration.application.WaveService;
import com.cip.controlplane.migration.application.WaveView;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.application.TenantSchemaVersions;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Migration waves with the worker and the orchestrator running, against the test changelog (v2 adds a column; a
 * marker table forces a tenant to fail). 10 tenants, small batches (decided 19 Dec 2026, to limit memory).
 *
 * <p>Spec 002, task T07: TS-002-06 (AC-002-6), TS-002-07 (AC-002-7), TS-002-18, TS-002-19, TS-002-27 (part).
 */
@Tag("acceptance")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {"cp.jobs.worker-enabled=true", "cp.migration.orchestrator-enabled=true",
        "cp.provisioning.changelog=db/changelog/tenant-test/db.changelog-tenant.yaml"})
class WaveTest extends PostgresIntegrationTest {

    @Autowired
    private WaveService waves;

    @Autowired
    private JobAdministration jobs;

    @Autowired
    private TenantDdl ddl;

    @Autowired
    private SchemaMigrator migrator;

    @Autowired
    private TenantSchemaVersions versions;

    @Autowired
    private MeterRegistry meters;

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
    }

    @AfterEach
    void dropTenants() {
        TestDb.dropTenantSchemasAndRoles();
    }

    // ----- TS-002-06 -----

    @Test
    @DisplayName("TS-002-06 a wave migrates every tenant; a forced failure is flagged without stopping the others")
    void waveCompletes() throws Exception {
        List<UUID> tenants = seed(10, "ACTIVE");
        UUID broken = tenants.get(8);   // in the last batch: canary, then batches of 3, 3, 3
        forceFailure(broken);

        AtomicLong maxRunning = new AtomicLong();
        AtomicBoolean watching = new AtomicBoolean(true);
        Thread watcher = Thread.ofVirtual().start(() -> {
            while (watching.get()) {
                long n = TestDb.count("control.jobs WHERE type = 'MIGRATE' AND status IN ('QUEUED', 'RUNNING')");
                maxRunning.accumulateAndGet(n, Math::max);
                sleep(20);
            }
        });

        WaveView wave = waves.start(2, 3, 2);
        await(() -> "COMPLETED".equals(status(wave.id())), "wave COMPLETED");
        watching.set(false);
        watcher.join();

        for (UUID t : tenants) {
            String schema = schema(t);
            Map<String, Object> v = TestDb.rows("SELECT version, status FROM control.tenant_schema_versions WHERE tenant_id = '" + t + "'").get(0);
            if (t.equals(broken)) {
                assertThat(v).containsEntry("version", 1).containsEntry("status", "MIGRATION_FAILED");
                assertThat(hasNoteColumn(schema)).as("failed tenant unchanged").isFalse();
                readAsTenant(schema);   // still usable on its old version
            } else {
                assertThat(v).as(schema).containsEntry("version", 2).containsEntry("status", "CURRENT");
                assertThat(hasNoteColumn(schema)).isTrue();
            }
        }
        List<Map<String, Object>> items = TestDb.rows("SELECT batch, count(*) AS n FROM control.migration_wave_tenants "
                + "WHERE wave_id = '" + wave.id() + "' GROUP BY batch ORDER BY batch");
        assertThat(items).extracting(r -> r.get("batch") + ":" + r.get("n")).containsExactly("0:1", "1:3", "2:3", "3:3");
        assertThat(maxRunning.get()).as("parallelism 2").isBetween(1L, 2L);
    }

    // ----- TS-002-07 -----

    @Test
    @DisplayName("TS-002-07 failures above 5 % of a batch pause the wave and raise the alert; resume completes it")
    void wavePausesAndResumes(CapturedOutput output) {
        List<UUID> tenants = seed(10, "ACTIVE");
        UUID broken = tenants.get(2);   // batch 1 of canary, 4, 4, 1
        forceFailure(broken);

        WaveView wave = waves.start(2, 4, 2);
        await(() -> "PAUSED".equals(status(wave.id())), "wave PAUSED");

        assertThat(TestDb.value("SELECT pause_reason FROM control.migration_waves WHERE id = '" + wave.id() + "'"))
                .isEqualTo("failure threshold exceeded");
        assertThat(TestDb.count("control.migration_wave_tenants WHERE wave_id = '" + wave.id() + "' AND batch = 2 AND job_id IS NOT NULL"))
                .as("batch 2 not started").isZero();
        assertThat(meters.find("cp.migration.waves.paused").gauge().value()).isEqualTo(1.0);
        assertThat(output.getOut()).contains("Migration wave " + wave.id() + " paused after batch 1");

        clearFailure(broken);
        UUID failedJob = (UUID) TestDb.value("SELECT job_id FROM control.migration_wave_tenants WHERE tenant_id = '" + broken + "'");
        jobs.retry(failedJob);
        await(() -> "SUCCEEDED".equals(TestDb.value("SELECT result FROM control.migration_wave_tenants WHERE tenant_id = '" + broken + "'")),
                "retried tenant migrated");
        waves.resume(wave.id());
        await(() -> "COMPLETED".equals(status(wave.id())), "wave COMPLETED after resume");

        assertThat(TestDb.count("control.tenant_schema_versions WHERE version = 2 AND status = 'CURRENT'")).isEqualTo(10);
        assertThat(meters.find("cp.migration.waves.paused").gauge().value()).isZero();
        assertThat(TestDb.rows("SELECT action FROM control.audit_events WHERE target = 'wave/" + wave.id() + "' ORDER BY occurred_at"))
                .extracting(r -> r.get("action")).containsExactly("migration.wave.start", "migration.wave.resume");
    }

    // ----- TS-002-18, TS-002-19 -----

    @Test
    @DisplayName("TS-002-18 a failed canary pauses the wave before any batch starts")
    void canaryFailurePauses() {
        List<UUID> tenants = seed(4, "ACTIVE");
        forceFailure(tenants.get(0));

        WaveView wave = waves.start(2, 2, 2);
        await(() -> "PAUSED".equals(status(wave.id())), "wave PAUSED");

        assertThat(TestDb.value("SELECT pause_reason FROM control.migration_waves WHERE id = '" + wave.id() + "'")).isEqualTo("canary failed");
        assertThat(TestDb.count("control.migration_wave_tenants WHERE wave_id = '" + wave.id() + "' AND batch > 0 AND job_id IS NOT NULL")).isZero();
    }

    @Test
    @DisplayName("TS-002-19 only ACTIVE and SUSPENDED tenants are in a wave")
    void selection() {
        List<UUID> live = new ArrayList<>(seed(2, "ACTIVE"));
        live.addAll(seedWithPrefix("sus", 1, "SUSPENDED"));
        seedWithPrefix("req", 1, "REQUESTED");
        seedWithPrefix("pro", 1, "PROVISIONING");
        seedWithPrefix("fai", 1, "FAILED");

        WaveView wave = waves.start(2, 50, 5);
        await(() -> "COMPLETED".equals(status(wave.id())), "wave COMPLETED");

        assertThat(TestDb.rows("SELECT tenant_id FROM control.migration_wave_tenants WHERE wave_id = '" + wave.id() + "'"))
                .extracting(r -> (UUID) r.get("tenant_id")).containsExactlyInAnyOrderElementsOf(live);
    }

    // ----- helpers -----

    private List<UUID> seed(int count, String status) {
        return seedWithPrefix("wave", count, status);
    }

    /** Tenants at version 1 with their schema and role, created directly (no provisioning job). */
    private List<UUID> seedWithPrefix(String prefix, int count, String status) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String slug = prefix + "-" + (char) ('a' + i) + "x";
            String schema = "tenant_" + slug.replace('-', '_');
            UUID id = UUID.randomUUID();
            TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                    + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + id + "', '"
                    + slug + "', 'Wave', 'growth', 'w@example.test', '" + status + "', '" + schema + "', '" + schema + "_rw', 't-"
                    + slug + "', '" + slug + "', clock_timestamp(), 'test', now())");
            ddl.createSchema(schema);
            ddl.createRoleAndGrants(schema, schema + "_rw");
            migrator.migrate(schema, 1);
            ddl.protectChangelog(schema, schema + "_rw");
            versions.recordCurrent(id, 1, null);
            ids.add(id);
        }
        return ids;
    }

    private static void forceFailure(UUID tenant) {
        TestDb.execute("CREATE TABLE " + schema(tenant) + ".force_migration_failure (id int)");
    }

    private static void clearFailure(UUID tenant) {
        TestDb.execute("DROP TABLE " + schema(tenant) + ".force_migration_failure");
    }

    private static String schema(UUID tenant) {
        return (String) TestDb.value("SELECT schema_name FROM control.tenants WHERE id = '" + tenant + "'");
    }

    private static String status(UUID wave) {
        return (String) TestDb.value("SELECT status FROM control.migration_waves WHERE id = '" + wave + "'");
    }

    private static boolean hasNoteColumn(String schema) {
        return TestDb.count("information_schema.columns WHERE table_schema = '" + schema
                + "' AND table_name = 'tenant_schema_info' AND column_name = 'note'") == 1;
    }

    private static void readAsTenant(String schema) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs("dp_app")) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute("SET LOCAL ROLE " + schema + "_rw");
                s.execute("SELECT * FROM " + schema + ".tenant_schema_info");
            } finally {
                c.rollback();
            }
        }
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(90);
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
