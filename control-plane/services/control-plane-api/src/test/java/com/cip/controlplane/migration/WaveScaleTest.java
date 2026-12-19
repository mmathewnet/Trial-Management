package com.cip.controlplane.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.migration.application.WaveService;
import com.cip.controlplane.migration.application.WaveView;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.application.TenantSchemaVersions;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

/**
 * AC-002-6 at full size: 100 tenants, default batches of 50 and parallelism 5, one forced failure. Tag
 * {@code performance}: run with {@code ./gradlew performanceTest}, not in the normal build (memory, decided 19 Dec 2026).
 *
 * <p>Spec 002, task T10: TS-002-61.
 */
@Tag("performance")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {"cp.jobs.worker-enabled=true", "cp.migration.orchestrator-enabled=true",
        "cp.provisioning.changelog=db/changelog/tenant-test/db.changelog-tenant.yaml"})
class WaveScaleTest extends PostgresIntegrationTest {

    private static final Logger LOG = LoggerFactory.getLogger(WaveScaleTest.class);

    @Autowired
    private WaveService waves;

    @Autowired
    private TenantDdl ddl;

    @Autowired
    private SchemaMigrator migrator;

    @Autowired
    private TenantSchemaVersions versions;

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
    }

    @AfterEach
    void dropTenants() {
        TestDb.dropTenantSchemasAndRoles();
    }

    @Test
    @DisplayName("TS-002-61 a wave over 100 tenants with default batches completes; a forced failure is flagged")
    void hundredTenants() throws Exception {
        List<UUID> tenants = new java.util.ArrayList<>();
        for (char c = 'a'; c <= 'j'; c++) {
            tenants.addAll(new TenantSeeder(ddl, migrator, versions).seed("scale" + c, 10, "ACTIVE"));
        }
        UUID broken = tenants.get(75);   // last batch: canary, then 50, then 49
        String brokenSchema = (String) TestDb.value("SELECT schema_name FROM control.tenants WHERE id = '" + broken + "'");
        TestDb.execute("CREATE TABLE " + brokenSchema + ".force_migration_failure (id int)");

        AtomicLong maxRunning = new AtomicLong();
        AtomicBoolean watching = new AtomicBoolean(true);
        Thread watcher = Thread.ofVirtual().start(() -> {
            while (watching.get()) {
                maxRunning.accumulateAndGet(TestDb.count("control.jobs WHERE type = 'MIGRATE' AND status IN ('QUEUED', 'RUNNING')"), Math::max);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });

        Instant start = Instant.now();
        WaveView wave = waves.start(2, null, null);
        Instant deadline = Instant.now().plusSeconds(900);
        while (!"COMPLETED".equals(TestDb.value("SELECT status FROM control.migration_waves WHERE id = '" + wave.id() + "'"))) {
            assertThat(Instant.now()).as("wave completes within 15 minutes").isBefore(deadline);
            Thread.sleep(500);
        }
        watching.set(false);
        watcher.join();
        LOG.info("TS-002-61 wave over 100 tenants took {} s, max {} migrations at once",
                java.time.Duration.between(start, Instant.now()).toSeconds(), maxRunning.get());

        assertThat(TestDb.count("control.tenant_schema_versions WHERE version = 2 AND status = 'CURRENT'")).isEqualTo(99);
        assertThat(TestDb.rows("SELECT version, status FROM control.tenant_schema_versions WHERE tenant_id = '" + broken + "'"))
                .containsExactly(Map.of("version", 1, "status", "MIGRATION_FAILED"));
        assertThat(TestDb.rows("SELECT batch, count(*) AS n FROM control.migration_wave_tenants WHERE wave_id = '" + wave.id()
                + "' GROUP BY batch ORDER BY batch")).extracting(r -> r.get("batch") + ":" + r.get("n"))
                .containsExactly("0:1", "1:50", "2:49");
        assertThat(maxRunning.get()).isBetween(1L, 5L);
    }
}
