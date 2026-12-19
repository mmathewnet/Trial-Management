package com.cip.controlplane.provisioning.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.provisioning.application.SchemaMigrationException;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.tenantschema.TenantChangelog;

/**
 * Per-tenant Liquibase runs as cp_provisioner (FR-002-5, plan 002 D4, D5, D9).
 *
 * <p>Spec 002, task T03: TS-002-14, TS-002-22, TS-002-28, part of TS-002-21.
 */
@SpringBootTest
class SchemaMigratorTest extends PostgresIntegrationTest {

    private static final String A = "tenant_mig_alpha";
    private static final String B = "tenant_mig_beta";

    @Autowired
    private SchemaMigrator migrator;

    @Autowired
    private ProvisioningDatabase database;

    @Autowired
    private ProvisioningProperties properties;

    @AfterEach
    void dropSchemas() {
        TestDb.execute("DROP SCHEMA IF EXISTS " + A + " CASCADE");
        TestDb.execute("DROP SCHEMA IF EXISTS " + B + " CASCADE");
    }

    @Test
    @DisplayName("TS-002-14 each tenant schema keeps its own changelog; the control changelog is untouched")
    void ownChangelogPerSchema() throws SQLException {
        createSchema(A);
        createSchema(B);

        migrator.migrate(A, 1);
        migrator.migrate(B, 1);

        for (String schema : List.of(A, B)) {
            assertThat(TestDb.rows("SELECT id FROM " + schema + ".databasechangelog ORDER BY orderexecuted"))
                    .extracting(r -> r.get("id")).containsExactly("v0001-tenant-schema-info", "v0001-tag");
            assertThat(TestDb.rows("SELECT tag FROM " + schema + ".databasechangelog WHERE tag IS NOT NULL"))
                    .extracting(r -> r.get("tag")).containsExactly("v1");
            assertThat(TestDb.rows("SELECT tableowner FROM pg_tables WHERE schemaname = '" + schema
                    + "' AND tablename = 'tenant_schema_info'").get(0)).containsEntry("tableowner", "cp_provisioner");
        }
        assertThat(TestDb.count("control.databasechangelog WHERE id LIKE 'v0001%'")).isZero();
    }

    @Test
    @DisplayName("002-T03 the production changelog's latest version is known; unknown versions are refused")
    void versions() throws SQLException {
        createSchema(A);

        assertThat(migrator.latestVersion()).isEqualTo(1);
        assertThat(migrator.hasVersion(1)).isTrue();
        assertThatThrownBy(() -> migrator.migrate(A, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("002-T03 an invalid schema name is refused before any SQL runs")
    void invalidSchemaName() {
        assertThatThrownBy(() -> migrator.migrate("tenant_x; DROP SCHEMA control", 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> migrator.migrate("Tenant_Upper", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("002-T03 reference data runs only in its own step")
    void referenceContext() throws SQLException {
        createSchema(A);
        SchemaMigrator test = testMigrator(Duration.ofSeconds(5));

        test.migrate(A, 2);
        assertThat(TestDb.count(A + ".tenant_schema_info")).isZero();

        test.loadReferenceData(A, 2);
        assertThat(TestDb.rows("SELECT note FROM " + A + ".tenant_schema_info").get(0)).containsEntry("note", "reference");
    }

    @Test
    @DisplayName("TS-002-22 a migration waiting for a lock fails after the lock timeout and succeeds once the lock is gone")
    void lockTimeout() throws Exception {
        createSchema(A);
        SchemaMigrator test = testMigrator(Duration.ofSeconds(1));
        test.migrate(A, 1);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> {
            try (Connection c = PostgresTestDatabase.connectAsSuperuser()) {
                c.setAutoCommit(false);
                try (Statement s = c.createStatement()) {
                    s.execute("LOCK TABLE " + A + ".tenant_schema_info IN ACCESS EXCLUSIVE MODE");
                }
                locked.countDown();
                release.await();
                c.rollback();
            }
            return null;
        });
        try {
            locked.await();
            Instant start = Instant.now();
            assertThatThrownBy(() -> test.migrate(A, 2))
                    .isInstanceOf(SchemaMigrationException.class)
                    .satisfies(e -> assertThat(sqlStates(e)).contains("55P03"));
            assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
        } finally {
            release.countDown();
            holder.get();
            pool.shutdown();
        }

        test.migrate(A, 2);
        assertThat(TestDb.count("information_schema.columns WHERE table_schema = '" + A
                + "' AND table_name = 'tenant_schema_info' AND column_name = 'note'")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-002-28 a Liquibase lock left by a crashed run is released and the migration completes")
    void staleLockReleased() throws SQLException {
        createSchema(A);
        SchemaMigrator test = testMigrator(Duration.ofSeconds(5));
        test.migrate(A, 1);
        TestDb.execute("UPDATE " + A + ".databasechangeloglock SET locked = true, lockedby = 'crashed worker', "
                + "lockgranted = localtimestamp - interval '10 minutes'");

        test.migrate(A, 2);

        assertThat(TestDb.rows("SELECT locked FROM " + A + ".databasechangeloglock").get(0)).containsEntry("locked", false);
        assertThat(TestDb.count(A + ".databasechangelog WHERE tag = 'v2'")).isEqualTo(1);
    }

    @Test
    @DisplayName("TS-002-21 (part) production timeouts: lock 5 s, statement 15 min")
    void productionTimeouts() {
        assertThat(properties.lockTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.statementTimeout()).isEqualTo(Duration.ofMinutes(15));
    }

    // ----- helpers -----

    private SchemaMigrator testMigrator(Duration lockTimeout) {
        return new LiquibaseSchemaMigrator(database, new TenantChangelog("db/changelog/tenant-test/db.changelog-tenant.yaml"),
                lockTimeout, Duration.ofMinutes(15), Duration.ofMinutes(2));
    }

    private void createSchema(String schema) throws SQLException {
        try (Connection c = database.connect(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + schema);
        }
    }

    private static List<String> sqlStates(Throwable e) {
        List<String> states = new java.util.ArrayList<>();
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                states.add(sql.getSQLState());
            }
        }
        return states;
    }
}
